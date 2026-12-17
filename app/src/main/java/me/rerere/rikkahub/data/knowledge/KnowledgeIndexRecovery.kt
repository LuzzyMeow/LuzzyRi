package me.rerere.rikkahub.data.knowledge

import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseDao
import me.rerere.rikkahub.data.db.dao.KnowledgeIndexRunDao
import me.rerere.rikkahub.data.db.dao.KnowledgeItemDao
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 崩溃恢复（`docs/knowledge-base-design.md` §8.2）。
 *
 * 进程被杀时条目会停在 `parsing` / `chunking` / `embedding` 这类中间态。启动时把它们统一改成
 * `failed` + `indexing_interrupted`，用户看到的是「索引中断，可重试」，而不是永远转圈。
 *
 * 幂等：没有中间态条目时什么都不做，重复调用结果一致。
 *
 * 两个入口的分工：
 * - [markInterrupted] 收 `KnowledgeRepository`，只用它的公开 API（`basesFlow` / `itemsFlow`），
 *   适合已经持有 Repository 的调用方与单测；
 * - [markInterrupted] 收 `AppDatabase`，走 `listByStatus` 一次按状态查，启动钩子用这个
 *   （`KnowledgeRepository` 与知识库 DAO 都没有注册进 DI，启动时手上只有 `AppDatabase`）。
 */
object KnowledgeIndexRecovery : KoinComponent {
    private val context: Context by inject()

    private const val TAG = "KnowledgeIndexRecovery"

    /** 索引进度通知渠道（与 `KnowledgeIndexWorker.setForeground` 共用）。 */
    const val NOTIFICATION_CHANNEL_ID = "knowledge_index"

    /** §8.2 列出的三个中间态。 */
    val INTERRUPTED_STATUSES: List<String> = listOf(
        KnowledgeItemEntity.STATUS_PARSING,
        KnowledgeItemEntity.STATUS_CHUNKING,
        KnowledgeItemEntity.STATUS_EMBEDDING,
    )

    private const val INTERRUPTED_MESSAGE = "索引中断，可重试"

    private const val BASE_INTERRUPTED_MESSAGE = "索引进程被中断，请重建索引"

    /**
     * 把 `status in (parsing, chunking, embedding)` 的条目改成 `failed` + `indexing_interrupted`。
     *
     * 只用 Repository 的公开 API：按库遍历目录树（`itemsFlow(baseId, parentId)` 逐层下钻），
     * 收集中间态条目后逐条 `updateItem`。
     *
     * @return 实际改动的条目数。
     */
    suspend fun markInterrupted(repository: KnowledgeRepository): Int {
        val baseIds = runCatching { repository.basesFlow().first().map { it.id } }
            .onFailure { Logging.log(TAG, "读取知识库列表失败：${it.message}") }
            .getOrDefault(emptyList())
        if (baseIds.isEmpty()) return 0

        var touched = 0
        baseIds.forEach { baseId ->
            runCatching {
                val interrupted = collectInterrupted(repository, baseId)
                interrupted.forEach { item -> markFailed(repository, item) }
                touched += interrupted.size
            }.onFailure {
                Logging.log(TAG, "恢复知识库 $baseId 失败：${it.message}")
            }
        }
        if (touched > 0) {
            Logging.log(TAG, "$touched 个条目从中间态恢复为失败（indexing_interrupted）")
        }
        return touched
    }

    /**
     * 启动钩子入口：一次按状态查，不必遍历整棵目录树。
     *
     * @return 实际改动的条目数。
     */
    suspend fun markInterrupted(db: AppDatabase): Int {
        val baseDao = db.knowledgeBaseDao()
        val itemDao = db.knowledgeItemDao()
        val runDao = db.knowledgeIndexRunDao()
        val bases = runCatching { baseDao.listFlow().first() }
            .onFailure { Logging.log(TAG, "读取知识库列表失败：${it.message}") }
            .getOrDefault(emptyList())
        if (bases.isEmpty()) return 0

        var touched = 0
        bases.forEach { base ->
            runCatching {
                val work = WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWorkFlow(KnowledgeIndexWorker.uniqueWorkName(base.id)).first()
                if (work.any { !it.state.isFinished }) return@runCatching
                touched += markInterruptedInBase(itemDao, base.id)
                touched += markBaseInterrupted(baseDao, runDao, base)
            }.onFailure {
                Logging.log(TAG, "恢复知识库 ${base.id} 失败：${it.message}")
            }
        }
        if (touched > 0) {
            Logging.log(TAG, "$touched 个条目/库从中间态恢复为失败（indexing_interrupted）")
        }
        return touched
    }

    /**
     * 清理已不存在的角色留下的知识库绑定。
     *
     * 角色存在 DataStore 的 `Settings.assistants` 里，删除角色只改 JSON，不会触发
     * `knowledge_base_assistant` 的任何外键，所以启动时按当前角色列表兜一次。幂等。
     *
     * @return 实际删除的绑定行数（拿不到删除计数时返回 0，不伪造）。
     */
    suspend fun pruneAssistantBindings(db: AppDatabase, assistantIds: Collection<String>): Int {
        val dao = db.knowledgeBaseAssistantDao()
        return runCatching {
            val before = dao.listAllFlow().first().size
            dao.deleteNotInAssistants(assistantIds.toList())
            val after = dao.listAllFlow().first().size
            (before - after).coerceAtLeast(0)
        }.onFailure {
            Logging.log(TAG, "清理知识库角色绑定失败：${it.message}")
        }.getOrDefault(0)
    }

    /**
     * 库级残留自愈：进程被 FGS 异常杀死时 `abort()` 来不及执行，`knowledge_base.status`
     * 会永久停在 `indexing`。应用启动时没有索引 Worker 在跑，这种状态只能是上次进程死亡留下的：
     * 改成 `failed`，并给未结束的 run 写上可读的 error_message（详情页的库级失败横幅读
     * `listIndexRuns().firstOrNull()` 的 error_message）。
     *
     * 幂等：已不是 `indexing` 的库不做任何事。
     *
     * @return 实际改动的库数。
     */
    private suspend fun markBaseInterrupted(
        baseDao: KnowledgeBaseDao,
        runDao: KnowledgeIndexRunDao,
        base: KnowledgeBaseEntity,
    ): Int {
        val openRuns = runDao.listByBase(base.id).filter { it.finishedAt == null }
        if (base.status != KnowledgeBaseEntity.STATUS_INDEXING && openRuns.isEmpty()) return 0
        val now = System.currentTimeMillis()
        if (openRuns.isNotEmpty()) {
            openRuns.forEach { run ->
                runDao.upsert(
                    run.copy(
                        finishedAt = now,
                        errorMessage = BASE_INTERRUPTED_MESSAGE,
                    )
                )
            }
        } else {
            // 没有可结算的 run（异常数据）也补一条已结束记录，保证横幅有可读原因。
            runDao.upsert(
                KnowledgeIndexRunEntity(
                    id = "recovery-${base.id}-$now",
                    baseId = base.id,
                    generation = base.generation,
                    phase = KnowledgeIndexRunEntity.PHASE_COMMIT,
                    startedAt = now,
                    finishedAt = now,
                    errorMessage = BASE_INTERRUPTED_MESSAGE,
                )
            )
        }
        baseDao.updateStatus(base.id, KnowledgeBaseEntity.STATUS_FAILED, now)
        return 1
    }

    /** 单库恢复（DAO 路径）。 */
    suspend fun markInterrupted(itemDao: KnowledgeItemDao, baseId: String): Int =
        markInterruptedInBase(itemDao, baseId)

    private suspend fun markInterruptedInBase(itemDao: KnowledgeItemDao, baseId: String): Int {
        val interrupted = itemDao.listByStatus(baseId, INTERRUPTED_STATUSES)
        if (interrupted.isEmpty()) return 0
        val now = System.currentTimeMillis()
        interrupted.forEach { item ->
            itemDao.updateProgress(
                id = item.id,
                status = KnowledgeItemEntity.STATUS_FAILED,
                chunkCount = item.chunkCount,
                indexedGeneration = item.indexedGeneration,
                errorCode = KnowledgeErrorCode.INDEXING_INTERRUPTED.code,
                errorMessage = INTERRUPTED_MESSAGE,
                updatedAt = now,
            )
        }
        return interrupted.size
    }

    /** 逐层下钻目录树，收集中间态条目（`itemsFlow` 只按 `parentId` 取一层）。 */
    private suspend fun collectInterrupted(
        repository: KnowledgeRepository,
        baseId: String,
    ): List<KnowledgeItemEntity> {
        val result = ArrayList<KnowledgeItemEntity>()
        val pendingParents = ArrayDeque<String?>()
        pendingParents.addLast(null)
        var guard = 0
        while (pendingParents.isNotEmpty() && guard < MAX_TREE_WALK) {
            guard += 1
            val parentId = pendingParents.removeFirst()
            val level = runCatching { repository.itemsFlow(baseId, parentId).first() }
                .getOrDefault(emptyList())
            level.forEach { item ->
                if (item.status in INTERRUPTED_STATUSES) result += item
                // 目录与普通条目都可能带子项，统一下钻。
                pendingParents.addLast(item.id)
            }
        }
        return result
    }

    private suspend fun markFailed(repository: KnowledgeRepository, item: KnowledgeItemEntity) {
        repository.updateItem(
            item.copy(
                status = KnowledgeItemEntity.STATUS_FAILED,
                errorCode = KnowledgeErrorCode.INDEXING_INTERRUPTED.code,
                errorMessage = INTERRUPTED_MESSAGE,
            )
        )
    }

    /** 索引 Worker 进前台前需要渠道存在，否则通知会被系统静默丢弃。 */
    fun ensureNotificationChannel(context: Context) {
        runCatching {
            val channel = NotificationChannelCompat
                .Builder(NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("知识库索引")
                .setDescription("知识库建立索引时的进度通知")
                .setShowBadge(false)
                .build()
            NotificationManagerCompat.from(context).createNotificationChannel(channel)
        }.onFailure {
            Logging.log(TAG, "创建索引通知渠道失败：${it.message}")
        }
    }

    /** 目录树遍历的兜底上限，防止脏数据里的环导致死循环。 */
    private const val MAX_TREE_WALK = 20_000
}
