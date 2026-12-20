package me.rerere.rikkahub

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.runtime.Composer
import androidx.compose.runtime.tooling.ComposeStackTraceMode
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.common.android.appTempFolder
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexRecovery
import me.rerere.rikkahub.data.knowledge.WorldbookKnowledgeMigration
import me.rerere.rikkahub.data.remote.ModelsDevUpdater
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.DefaultAssistantInitializer
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.sync.BackupManager
import me.rerere.rikkahub.data.sync.RestoreFailedException
import me.rerere.rikkahub.di.appModule
import me.rerere.rikkahub.di.dataSourceModule
import me.rerere.rikkahub.di.repositoryModule
import me.rerere.rikkahub.di.viewModelModule
import me.rerere.rikkahub.service.WebServerService
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.DatabaseUtil
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.workspace.WorkspaceManager
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.context.startKoin
import java.io.File

private const val TAG = "RikkaHubApp"

const val CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID = "chat_completed"
const val CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID = "chat_live_update"
const val WEB_SERVER_NOTIFICATION_CHANNEL_ID = "web_server"
const val MEMORY_DREAM_NOTIFICATION_CHANNEL_ID = "memory_dream"

class RikkaHubApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Restore files and settings before eager Koin singletons or workers can access them.
        try {
            val restored = runBlocking(Dispatchers.IO) {
                BackupManager.applyPendingRestore(this@RikkaHubApp, JsonInstant)
            }
            if (restored) {
                Toast.makeText(this, R.string.backup_page_restore_success, Toast.LENGTH_LONG).show()
            }
        } catch (e: RestoreFailedException) {
            Log.e(TAG, "Backup restore rolled back", e)
            Toast.makeText(this, "备份恢复失败，已保留原数据。请重新导入备份。", Toast.LENGTH_LONG).show()
        }
        startKoin {
            androidLogger()
            androidContext(this@RikkaHubApp)
            workManagerFactory()
            modules(appModule, viewModelModule, dataSourceModule, repositoryModule)
        }
        this.createNotificationChannel()

        // set cursor window size to 32MB
        DatabaseUtil.setCursorWindowSize(32 * 1024 * 1024)

        // install crash handler
        CrashHandler.install(this)

        // delete temp files
        deleteTempFiles()

        // cleanup stale tool output files
        cleanupToolOutputs()

        // cleanup workspace temp dirs (proot + rootfs /tmp)
        cleanupWorkspaceTempDirs()

        // check workspace integrity (mark workspaces with missing files as broken after backup restore)
        checkWorkspaceIntegrity()

        // sync upload files to DB
        syncManagedFiles()

        // Extract builtin skills from assets after install/update
        extractBuiltinSkills()

        // Ensure the built-in default assistant and its workspace exist
        ensureDefaultAssistant()

        // 把旧版 upload/ 下的头像与角色卡图片迁移到受保护目录
        migrateProtectedMedia()

        // 旧角色记忆模式一次性幂等迁移（必须在角色记忆页读取前完成）
        migrateMemoryModes()

        // Load models.dev data for model capability matching, then refresh it in background
        updateModelsDev()

        // Start WebServer if enabled in settings
        startWebServerIfEnabled()

        resumeMemoryConsolidation()
        // 群聊运行态：上次进程中断时仍在 running 的群聊 run 标为 cancelled，用户可在聊天页继续
        resumeGroupRuns()

        // Mark knowledge-base items left mid-index by the last process death as interrupted
        resumeKnowledgeIndexing()
        // 幂等合并旧知识库到世界书，并把旧绑定迁入 settings.assistants.lorebookIds
        migrateWorldbookKnowledge()

        // Increment launch count
        incrementLaunchCount()

        // Composer.setDiagnosticStackTraceMode(ComposeStackTraceMode.Auto)
    }

    /**
     * 知识库索引的崩溃恢复（`docs/knowledge-base-design.md` §8.2）：把上次进程被杀时停在
     * `parsing` / `chunking` / `embedding` 的条目改成 `failed` + `indexing_interrupted`。
     *
     * 幂等，且只在后台线程做一次数据库更新，不阻塞启动。
     */
    private fun resumeKnowledgeIndexing() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                KnowledgeIndexRecovery.ensureNotificationChannel(this@RikkaHubApp)
                KnowledgeIndexRecovery.markInterrupted(get<AppDatabase>())
            }.onFailure {
                Log.e(TAG, "resumeKnowledgeIndexing failed", it)
            }
            // 角色存在 DataStore 的 JSON 里，删角色不会触发数据库外键，
            // 这里按当前角色列表清一次孤儿绑定（知识库 ↔ 角色）。
            runCatching {
                KnowledgeIndexRecovery.pruneAssistantBindings(
                    db = get<AppDatabase>(),
                    assistantIds = get<SettingsStore>().settingsFlow.value.assistants.map { it.id.toString() },
                )
            }.onFailure {
                Log.e(TAG, "pruneKnowledgeAssistantBindings failed", it)
            }
        }
    }

    private fun resumeGroupRuns() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val dao = get<AppDatabase>().groupChatRunDao()
                dao.listRunning().forEach { run ->
                    dao.updateStatus(run.id, me.rerere.rikkahub.data.groups.GroupRunStatus.CANCELLED, "process_interrupted")
                }
            }.onFailure {
                Log.e(TAG, "resumeGroupRuns failed", it)
            }
        }
    }

    private fun resumeMemoryConsolidation() {
        // 应用被切走后进程随时可能被冻结，等不到空闲计时结束，这时直接开始整理
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) get<MemoryConsolidationScheduler>().onAppHidden()
            }
        )
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<MemoryConsolidationScheduler>().resumePending()
            }.onFailure {
                Log.e(TAG, "resumeMemoryConsolidation failed", it)
            }
        }
    }

    /**
     * 世界书与知识库合并的启动迁移。
     *
     * 不在主线程执行，失败只记日志、不阻塞启动；可重复调用。
     */
    private fun migrateWorldbookKnowledge() {
        get<AppScope>().launch(Dispatchers.IO) {
            runWorldbookKnowledgeMigration()
        }
    }

    private suspend fun runWorldbookKnowledgeMigration() {
        runCatching {
            val db = get<AppDatabase>()
            val bases = db.knowledgeBaseDao().listFlow().first()
            val bindingRows = db.knowledgeBaseAssistantDao().listAll()
            val store = get<SettingsStore>()
            val settings = store.awaitLoaded()
            WorldbookKnowledgeMigration.run(
                bases = bases,
                bindings = bindingRows.map { it.assistantId to it.baseId },
                lorebooks = settings.lorebooks,
                assistants = settings.assistants,
                updateLorebooks = { lorebooks ->
                    store.update { latest ->
                        val existingIds = latest.lorebooks.mapTo(mutableSetOf()) { it.id }
                        latest.copy(
                            lorebooks = latest.lorebooks + lorebooks.filter { it.id !in existingIds }
                        )
                    }
                },
                updateAssistants = { assistants ->
                    val mergedById = assistants.associateBy { it.id }
                    store.update { latest ->
                        latest.copy(
                            assistants = latest.assistants.map { current ->
                                val updated = mergedById[current.id] ?: return@map current
                                current.copy(lorebookIds = current.lorebookIds + updated.lorebookIds)
                            }
                        )
                    }
                },
            )
            KnowledgeIndexRecovery.pruneAssistantBindings(
                db = db,
                assistantIds = store.settingsFlow.value.assistants.map { it.id.toString() },
            )
            // 旧绑定只需要迁移一次；此后世界书绑定由世界书设置页 / 工具单独维护。
            db.knowledgeBaseAssistantDao().clearAll()
        }.onFailure {
            Log.e(TAG, "migrateWorldbookKnowledge failed", it)
        }
    }

    private fun incrementLaunchCount() {
        get<AppScope>().launch {
            runCatching {
                val count = get<SettingsStore>().incrementLaunchCount()
                Log.i(TAG, "incrementLaunchCount: $count")
            }.onFailure {
                Log.e(TAG, "incrementLaunchCount failed", it)
            }
        }
    }

    private fun cleanupWorkspaceTempDirs() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceManager>().cleanupAllTempDirs()
            }.onFailure {
                Log.e(TAG, "cleanupWorkspaceTempDirs failed", it)
            }
        }
    }

    private fun checkWorkspaceIntegrity() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceRepository>().checkIntegrity()
            }.onFailure {
                Log.e(TAG, "checkWorkspaceIntegrity failed", it)
            }
        }
    }

    private fun deleteTempFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            val dir = appTempFolder
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    private fun cleanupToolOutputs() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val dir = File(filesDir, FileFolders.TOOL_OUTPUTS)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            }
        }
    }

    private fun extractBuiltinSkills() {
        get<AppScope>().launch(Dispatchers.IO) {
            get<SkillManager>().ensureBuiltinSkillsExtracted()
        }
    }

    private fun ensureDefaultAssistant() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<DefaultAssistantInitializer>().ensure()
            }.onFailure {
                Log.e(TAG, "ensureDefaultAssistant failed", it)
            }
            // 内置鹿溪由初始化器创建，创建后再跑一次幂等迁移，补上旧知识库绑定。
            runWorldbookKnowledgeMigration()
        }
    }

    private fun migrateProtectedMedia() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<me.rerere.rikkahub.data.files.ProtectedMediaMigration>().run()
            }.onFailure {
                Log.e(TAG, "migrateProtectedMedia failed", it)
            }
        }
    }

    private fun migrateMemoryModes() {
        try {
            runBlocking(Dispatchers.IO) {
                get<me.rerere.rikkahub.data.ai.MemoryModeMigration>().run()
            }
        } catch (e: Throwable) {
            Log.e(TAG, "migrateMemoryModes failed", e)
        }
    }

    private fun updateModelsDev() {
        get<AppScope>().launch {
            get<ModelsDevUpdater>().start()
        }
    }

    private fun syncManagedFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<FilesManager>().syncFolder()
            }.onFailure {
                Log.e(TAG, "syncManagedFiles failed", it)
            }
        }
    }

    private fun startWebServerIfEnabled() {
        get<AppScope>().launch {
            runCatching {
                delay(500)
                val settings = get<SettingsStore>().awaitLoaded()
                if (settings.webServerEnabled) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@RikkaHubApp,
                            android.Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        Log.w(TAG, "startWebServerIfEnabled: notification permission not granted, skipping")
                        return@launch
                    }
                    if (Build.VERSION.SDK_INT >= 37 &&
                        !settings.webServerLocalhostOnly &&
                        ContextCompat.checkSelfPermission(
                            this@RikkaHubApp,
                            android.Manifest.permission.ACCESS_LOCAL_NETWORK
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        Log.w(TAG, "startWebServerIfEnabled: local network permission not granted, skipping")
                        return@launch
                    }
                    val intent = Intent(this@RikkaHubApp, WebServerService::class.java).apply {
                        action = WebServerService.ACTION_START
                        putExtra(WebServerService.EXTRA_PORT, settings.webServerPort)
                        putExtra(WebServerService.EXTRA_LOCALHOST_ONLY, settings.webServerLocalhostOnly)
                    }
                    startForegroundService(intent)
                }
            }.onFailure {
                Log.e(TAG, "startWebServerIfEnabled failed", it)
            }
        }
    }

    private fun createNotificationChannel() {
        val notificationManager = NotificationManagerCompat.from(this)
        val chatCompletedChannel = NotificationChannelCompat
            .Builder(
                CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_HIGH
            )
            .setName(getString(R.string.notification_channel_chat_completed))
            .setVibrationEnabled(true)
            .build()
        notificationManager.createNotificationChannel(chatCompletedChannel)

        val chatLiveUpdateChannel = NotificationChannelCompat
            .Builder(
                CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_LOW
            )
            .setName(getString(R.string.notification_channel_chat_live_update))
            .setVibrationEnabled(false)
            .build()
        notificationManager.createNotificationChannel(chatLiveUpdateChannel)

        val webServerChannel = NotificationChannelCompat
            .Builder(WEB_SERVER_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.notification_channel_web_server))
            .setVibrationEnabled(false)
            .setShowBadge(false)
            .build()
        notificationManager.createNotificationChannel(webServerChannel)

        val memoryDreamChannel = NotificationChannelCompat
            .Builder(MEMORY_DREAM_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.memory_dream_title))
            .setVibrationEnabled(false)
            .setShowBadge(false)
            .build()
        notificationManager.createNotificationChannel(memoryDreamChannel)
    }

    override fun onTerminate() {
        super.onTerminate()
        get<AppScope>().cancel()
        stopService(Intent(this, WebServerService::class.java))
    }
}

class AppScope : CoroutineScope by CoroutineScope(
    SupervisorJob() +
        Dispatchers.Main +
        CoroutineName("AppScope") +
        CoroutineExceptionHandler { _, e ->
            Log.e(TAG, "AppScope exception", e)
        }
)
