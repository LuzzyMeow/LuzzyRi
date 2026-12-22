package me.rerere.ai.provider

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.core.TokenUsage
import okhttp3.OkHttpClient
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.uuid.Uuid

@Serializable
data class ProviderKeyUsage(
    @SerialName("spentUsd") val legacySpentUsd: Double = 0.0,
    val spentCnyMicros: Long = 0,
    val requests: Long = 0,
    val pricedRequests: Long = 0,
    val unpricedRequests: Long = 0,
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val cachedTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
) {
    @Deprecated("Use legacySpentUsd for the old USD field or spentCnyMicros for current accounting.")
    val spentUsd: Double
        get() = legacySpentUsd
}

/**
 * 多密钥轮换的并发与消费运行时。
 *
 * - 请求按密钥列表配置顺序轮换，选中的密钥会独占一个并发槽直到流结束；
 * - 游标记录「上次成功分配出去的 Key ID」，不用候选列表下标（候选子集随协议/工具过滤变化会错位）；
 * - 消费金额按请求模型价格在本机以 CNY 估算，并用于停用超预算密钥；
 * - 运行数据独立持久化，不写入设置，也不与 LuzzyRP 同步。
 *
 * 主构造器接受运行数据文件，便于在不依赖 Android Context 的单元测试中验证轮换语义。
 */
class ProviderKeyRuntime internal constructor(
    private val file: File,
    @Suppress("UNUSED_PARAMETER") client: OkHttpClient,
    private val acquireTimeoutMs: Long = ACQUIRE_TIMEOUT_MS,
    private val acquirePollMs: Long = ACQUIRE_POLL_MS,
) {
    constructor(context: Context, client: OkHttpClient) : this(
        file = File(context.filesDir, RUNTIME_FILE_NAME),
        client = client,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val scheduler = ProviderKeyScheduler { providerId, entry -> isOverBudget(providerId, entry) }
    private val modelFailures = ConcurrentHashMap<ModelFailureKey, CachedModelFailure>()
    private val _usage = MutableStateFlow(loadUsage())

    val usage: StateFlow<Map<String, ProviderKeyUsage>> = _usage.asStateFlow()

    fun usageOf(providerId: Uuid, keyId: Uuid): ProviderKeyUsage =
        _usage.value[runtimeKey(providerId, keyId)] ?: ProviderKeyUsage()

    /**
     * Move recently failing keys behind keys that have not failed this model. If every remaining key is cached,
     * allow them all as a liveness probe so permission changes are observed immediately on a later request.
     */
    internal fun candidatesForModel(
        providerId: Uuid,
        modelId: String,
        entries: List<ProviderKeyEntry>,
        excludedKeyIds: Set<Uuid> = emptySet(),
    ): List<ProviderKeyEntry> {
        val candidates = entries.filterNot { it.id in excludedKeyIds }
        if (candidates.isEmpty()) return emptyList()

        val now = System.currentTimeMillis()
        pruneExpiredModelFailures(now)
        val available = candidates.filter { entry ->
            val key = ModelFailureKey(providerId, modelId, entry.id)
            val failure = modelFailures[key] ?: return@filter true
            when {
                failure.expiresAt <= now || failure.signature != failureSignature(entry) -> {
                    modelFailures.remove(key, failure)
                    true
                }

                else -> false
            }
        }
        return available.ifEmpty { candidates }
    }

    internal fun recordModelFailure(providerId: Uuid, modelId: String, entry: ProviderKeyEntry) {
        val now = System.currentTimeMillis()
        pruneExpiredModelFailures(now)
        modelFailures[ModelFailureKey(providerId, modelId, entry.id)] =
            CachedModelFailure(
                signature = failureSignature(entry),
                expiresAt = now + MODEL_FAILURE_TTL_MS,
            )
    }

    internal fun clearModelFailure(providerId: Uuid, modelId: String, entry: ProviderKeyEntry) {
        modelFailures.remove(ModelFailureKey(providerId, modelId, entry.id))
    }

    private fun failureSignature(entry: ProviderKeyEntry): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(entry.key.toByteArray(Charsets.UTF_8))
        val keyFingerprint = digest.joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        return entry.protocol.name + ":" + keyFingerprint
    }

    private fun pruneExpiredModelFailures(now: Long) {
        modelFailures.forEach { (key, failure) ->
            if (failure.expiresAt <= now) modelFailures.remove(key, failure)
        }
    }

    /**
     * 取得一个密钥租约。
     *
     * 扫描、预算/并发槽检查、占槽与游标推进都在 [ProviderKeyScheduler.tryClaim] 的同一个短临界区里完成，
     * 因此不会出现「两个请求同时选中同一个 Key」或「游标回写互相覆盖」；
     * 网络请求与等待都在临界区之外。失败或忙等不推进游标，忙等每轮都从当前游标重新扫描。
     */
    suspend fun acquire(providerId: Uuid, entries: List<ProviderKeyEntry>): Lease {
        val usable = entries.filter { it.enabled && it.key.isNotBlank() }
        require(usable.isNotEmpty()) { "No enabled API keys" }
        val providerKey = providerId.toString()
        val deadline = System.currentTimeMillis() + acquireTimeoutMs
        while (true) {
            when (val result = scheduler.tryClaim(providerKey, usable)) {
                is ClaimResult.Granted -> return Lease(providerId, result.entry, result.gate)

                ClaimResult.AllOverBudget ->
                    error("All API keys reached the configured spend limit")

                ClaimResult.AllBusy -> {
                    if (System.currentTimeMillis() >= deadline) {
                        error("All API keys are busy; try again later")
                    }
                    delay(acquirePollMs)
                }
            }
        }
    }

    suspend fun record(
        providerId: Uuid,
        keyId: Uuid,
        usage: TokenUsage,
        priceConfig: ModelPriceConfig?,
    ) {
        val hasUsage = usage.promptTokens > 0 ||
            usage.completionTokens > 0 ||
            usage.cachedTokens > 0 ||
            usage.cacheWriteTokens > 0 ||
            usage.totalTokens > 0 ||
            usage.cacheWriteTtlTokens.values.any { it > 0 }
        if (!hasUsage) return

        val pricing = ModelPricingCalculator.calculate(priceConfig, usage)
        mutex.withLock {
            val key = runtimeKey(providerId, keyId)
            val current = _usage.value[key] ?: ProviderKeyUsage()
            val priced = pricing as? ModelPricingResult.Priced
            val next = current.copy(
                spentCnyMicros = priced?.let { saturatingAdd(current.spentCnyMicros, it.microCny) }
                    ?: current.spentCnyMicros,
                requests = current.requests + 1,
                pricedRequests = current.pricedRequests + if (priced == null) 0 else 1,
                unpricedRequests = current.unpricedRequests + if (priced == null) 1 else 0,
                promptTokens = current.promptTokens + usage.promptTokens.coerceAtLeast(0),
                completionTokens = current.completionTokens + usage.completionTokens.coerceAtLeast(0),
                cachedTokens = current.cachedTokens + usage.cachedTokens.coerceAtLeast(0),
                cacheWriteTokens = current.cacheWriteTokens + usage.cacheWriteTokens.coerceAtLeast(0),
            )
            val updated = _usage.value + (key to next)
            _usage.value = updated
            withContext(Dispatchers.IO) { persist(updated) }
        }
    }

    suspend fun reset(providerId: Uuid, keyId: Uuid? = null) = mutex.withLock {
        val prefix = "${providerId}/"
        val updated = _usage.value.filterNot { (key, _) ->
            if (keyId == null) key.startsWith(prefix) else key == runtimeKey(providerId, keyId)
        }
        _usage.value = updated
        withContext(Dispatchers.IO) { persist(updated) }
    }

    private fun isOverBudget(providerId: String, entry: ProviderKeyEntry): Boolean {
        if (entry.spendLimit <= 0.0) return false
        val spent = _usage.value[providerId + "/" + entry.id]?.spentCnyMicros ?: 0L
        val limitMicros = runCatching {
            BigDecimal.valueOf(entry.spendLimit)
                .multiply(BigDecimal("1000000"))
                .setScale(0, RoundingMode.HALF_UP)
        }.getOrNull() ?: return false
        return BigDecimal.valueOf(spent) >= limitMicros
    }

    private fun saturatingAdd(current: Long, amount: Long): Long {
        val nonnegativeCurrent = current.coerceAtLeast(0)
        return if (amount > Long.MAX_VALUE - nonnegativeCurrent) {
            Long.MAX_VALUE
        } else {
            nonnegativeCurrent + amount
        }
    }

    private fun loadUsage(): Map<String, ProviderKeyUsage> = runCatching {
        if (!file.isFile) return emptyMap()
        json.decodeFromString<Map<String, ProviderKeyUsage>>(file.readText())
    }.getOrDefault(emptyMap())

    private fun persist(usage: Map<String, ProviderKeyUsage>) {
        runCatching {
            file.parentFile?.mkdirs()
            val staging = File(file.parentFile, "${file.name}.tmp")
            staging.writeText(json.encodeToString(usage))
            if (!staging.renameTo(file)) {
                staging.copyTo(file, overwrite = true)
                staging.delete()
            }
        }
    }

    inner class Lease internal constructor(
        private val providerId: Uuid,
        val entry: ProviderKeyEntry,
        private val gate: ConcurrencyGate?,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (closed.compareAndSet(false, true)) gate?.release()
        }
    }

    private data class ModelFailureKey(val providerId: Uuid, val modelId: String, val keyId: Uuid)

    private data class CachedModelFailure(val signature: String, val expiresAt: Long)

    private fun runtimeKey(providerId: Uuid, keyId: Uuid): String = "$providerId/$keyId"

    private companion object {
        const val RUNTIME_FILE_NAME = "provider-key-runtime.json"
        const val ACQUIRE_TIMEOUT_MS = 30_000L
        const val ACQUIRE_POLL_MS = 80L
        const val MODEL_FAILURE_TTL_MS = 5 * 60 * 1000L
    }
}

internal sealed interface ClaimResult {
    data class Granted(val entry: ProviderKeyEntry, val gate: ConcurrencyGate?) : ClaimResult

    /** 所有候选 Key 都超过了本机配置的消费上限。 */
    data object AllOverBudget : ClaimResult

    /** 仍有在预算内的候选 Key，但并发槽都占满了。 */
    data object AllBusy : ClaimResult
}

/**
 * 轮换与并发槽的纯内存逻辑，不依赖 Android、网络与协程调度，便于单元测试。
 *
 * 游标记的是「上次成功分配出去的 Key ID」：
 * 候选列表是 keyEntries 按协议/内置工具过滤后的子集，子集变化时下标会错位，
 * 而 Key ID 是稳定的。下一次扫描从该 Key 在**当前**候选顺序里的下一个开始；
 * 如果它已不在当前候选里，就沿着上次候选顺序找到第一个仍在当前候选中的后继 Key。
 */
internal class ProviderKeyScheduler(
    private val isOverBudget: (providerId: String, entry: ProviderKeyEntry) -> Boolean,
) {
    private data class Cursor(val lastKeyId: Uuid, val order: List<Uuid>)

    private val cursors = HashMap<String, Cursor>()
    private val gates = HashMap<String, ConcurrencyGate>()

    /**
     * 在同一个短临界区里完成：定位起点 → 预算检查 → 占并发槽 → 推进游标。
     * 全部是内存操作（不含 HTTP、价格查询、delay），所以可以安全地用同步锁保护。
     */
    @Synchronized
    fun tryClaim(providerId: String, candidates: List<ProviderKeyEntry>): ClaimResult {
        require(candidates.isNotEmpty()) { "No enabled API keys" }
        val start = startIndex(providerId, candidates)
        var anyWithinBudget = false
        for (offset in candidates.indices) {
            val entry = candidates[(start + offset) % candidates.size]
            if (isOverBudget(providerId, entry)) continue
            anyWithinBudget = true
            val gate = gateFor(providerId, entry)
            if (gate == null || gate.tryAcquire()) {
                cursors[providerId] = Cursor(entry.id, candidates.map { it.id })
                return ClaimResult.Granted(entry, gate)
            }
        }
        return if (anyWithinBudget) ClaimResult.AllBusy else ClaimResult.AllOverBudget
    }

    private fun startIndex(providerId: String, candidates: List<ProviderKeyEntry>): Int {
        val cursor = cursors[providerId] ?: return 0
        val direct = candidates.indexOfFirst { it.id == cursor.lastKeyId }
        if (direct >= 0) return (direct + 1) % candidates.size
        val lastPosition = cursor.order.indexOf(cursor.lastKeyId)
        if (lastPosition >= 0) {
            for (offset in 1..cursor.order.size) {
                val successorId = cursor.order[(lastPosition + offset) % cursor.order.size]
                val index = candidates.indexOfFirst { it.id == successorId }
                if (index >= 0) return index
            }
        }
        return 0
    }

    /**
     * 同一个 (providerId, keyId) 永远只有这一个闸门实例，限额变化就地调整。
     *
     * 边界：调低限额不会中断已经在飞行中的请求，只拒绝新请求，
     * 因此调低的那一刻在飞数量可能短暂高于新限额，等这些请求结束后才真正回落。
     */
    private fun gateFor(providerId: String, entry: ProviderKeyEntry): ConcurrencyGate? {
        if (entry.maxConcurrency <= 0) return null
        val gate = gates.getOrPut("$providerId/${entry.id}") { ConcurrencyGate() }
        gate.updateLimit(entry.maxConcurrency)
        return gate
    }
}

/**
 * 单个 (providerId, keyId) 的可变并发闸门，替代原来「限额一变就换一个 Semaphore」的做法。
 *
 * 旧 Semaphore 换新时，已经在旧 Semaphore 上拿到许可的请求仍会放行，
 * 新旧两批许可并存就会超过新的并发上限；这里用单一实例 + 计数避免这个问题。
 */
internal class ConcurrencyGate {
    private var limit = 0
    private var inFlight = 0

    @Synchronized
    fun updateLimit(newLimit: Int) {
        limit = newLimit.coerceAtLeast(0)
    }

    @Synchronized
    fun tryAcquire(): Boolean {
        if (limit > 0 && inFlight >= limit) return false
        inFlight++
        return true
    }

    @Synchronized
    fun release() {
        if (inFlight > 0) inFlight--
    }
}
