package me.rerere.ai.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.uuid.Uuid

/**
 * 多密钥轮换语义：游标记录「上次成功分配的 Key ID」，扫描顺序始终基于完整 keyEntries 配置顺序。
 */
class ProviderKeyRotationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val providerId = Uuid.parse("3de58b04-7ac6-4f25-8880-2e2638aeb1d6")

    private fun key(
        suffix: String,
        enabled: Boolean = true,
        maxConcurrency: Int = 0,
        spendLimit: Double = 0.0,
    ) = ProviderKeyEntry(
        id = Uuid.random(),
        key = "sk-$suffix",
        maxConcurrency = maxConcurrency,
        spendLimit = spendLimit,
        enabled = enabled,
    )

    private fun scheduler(overBudget: Set<Uuid> = emptySet()) = ProviderKeyScheduler { _, entry ->
        entry.id in overBudget
    }

    private fun ProviderKeyScheduler.grantedKey(candidates: List<ProviderKeyEntry>): Uuid {
        val result = tryClaim("provider", candidates)
        assertTrue("expected a lease, got $result", result is ClaimResult.Granted)
        return (result as ClaimResult.Granted).entry.id
    }

    private fun runtime(
        acquireTimeoutMs: Long = 2_000L,
        acquirePollMs: Long = 20L,
        usageSeed: Map<String, ProviderKeyUsage> = emptyMap(),
    ): ProviderKeyRuntime {
        val file = File(tempFolder.newFolder(), "provider-key-runtime.json")
        if (usageSeed.isNotEmpty()) {
            file.writeText(Json.encodeToString(usageSeed))
        }
        return ProviderKeyRuntime(
            file = file,
            client = OkHttpClient(),
            acquireTimeoutMs = acquireTimeoutMs,
            acquirePollMs = acquirePollMs,
        )
    }

    // ---- 调度器：顺序、跳过与游标推进 ----

    @Test
    fun `rotates strictly in configured order and wraps around`() {
        val a = key("a")
        val b = key("b")
        val c = key("c")
        val entries = listOf(a, b, c)
        val scheduler = scheduler()

        assertEquals(
            listOf(a.id, b.id, c.id, a.id, b.id),
            (0 until 5).map { scheduler.grantedKey(entries) },
        )
    }

    @Test
    fun `over-budget key is skipped and does not advance the cursor`() {
        val a = key("a", spendLimit = 1.0)
        val b = key("b", spendLimit = 1.0)
        val c = key("c", spendLimit = 1.0)
        val entries = listOf(a, b, c)
        val scheduler = scheduler(overBudget = setOf(b.id))

        // B 一直超预算：A → C → A → C，游标只在真正分配成功时推进
        assertEquals(
            listOf(a.id, c.id, a.id, c.id),
            (0 until 4).map { scheduler.grantedKey(entries) },
        )
    }

    @Test
    fun `all keys over budget is reported instead of busy`() {
        val entries = listOf(key("a", spendLimit = 1.0), key("b", spendLimit = 1.0))
        val scheduler = scheduler(overBudget = entries.map { it.id }.toSet())

        assertEquals(ClaimResult.AllOverBudget, scheduler.tryClaim("provider", entries))
    }

    @Test
    fun `busy key is skipped without advancing the cursor`() {
        val a = key("a", maxConcurrency = 1)
        val b = key("b", maxConcurrency = 1)
        val entries = listOf(a, b)
        val scheduler = scheduler()

        val first = scheduler.tryClaim("provider", entries) as ClaimResult.Granted
        assertEquals(a.id, first.entry.id)
        // A 的槽已占满：这一轮必须跳到 B，游标停在 B
        val second = scheduler.tryClaim("provider", entries) as ClaimResult.Granted
        assertEquals(b.id, second.entry.id)
        assertEquals(ClaimResult.AllBusy, scheduler.tryClaim("provider", entries))

        first.gate?.release()
        val third = scheduler.tryClaim("provider", entries) as ClaimResult.Granted
        assertEquals(a.id, third.entry.id)
    }

    @Test
    fun `candidate subset change continues after the last successful key`() {
        val a = key("a")
        val b = key("b")
        val c = key("c")
        val scheduler = scheduler()

        assertEquals(a.id, scheduler.grantedKey(listOf(a, b, c)))
        assertEquals(b.id, scheduler.grantedKey(listOf(a, b, c)))
        // 协议过滤后 B 不再是候选：游标记的是 B 的 ID，沿原顺序找到 C 而不是退回 A
        assertEquals(c.id, scheduler.grantedKey(listOf(a, c)))
        assertEquals(a.id, scheduler.grantedKey(listOf(a, c)))
    }

    @Test
    fun `reordered list is scanned in the new configured order`() {
        val a = key("a")
        val b = key("b")
        val c = key("c")
        val scheduler = scheduler()

        assertEquals(a.id, scheduler.grantedKey(listOf(a, b, c)))
        // 拖拽排序成 C, A, B 后，从上次成功的 A 的下一个（B）继续；
        // 若游标存的是旧下标 1，则在新顺序里会错选 A（重复命中刚用过的 Key）。
        assertEquals(b.id, scheduler.grantedKey(listOf(c, a, b)))
        // 继续按新顺序走：B 之后回到 C
        assertEquals(c.id, scheduler.grantedKey(listOf(c, a, b)))
    }

    @Test
    fun `concurrent claims never exceed a key's concurrency limit`() = runBlocking {
        val entries = listOf(key("a", maxConcurrency = 3))
        val scheduler = scheduler()
        val start = CountDownLatch(1)

        val results = (1..12).map {
            async(Dispatchers.Default) {
                start.await()
                scheduler.tryClaim("provider", entries)
            }
        }
        start.countDown()
        val claims = results.awaitAll()

        assertEquals(3, claims.count { it is ClaimResult.Granted })
        assertEquals(9, claims.count { it == ClaimResult.AllBusy })
    }

    @Test
    fun `concurrency limit change keeps a single gate and never overshoots`() {
        val gate = ConcurrencyGate()
        gate.updateLimit(1)

        assertTrue(gate.tryAcquire())
        assertFalse("second request must not pass a limit of 1", gate.tryAcquire())

        // 调高限额时复用同一个闸门，已占用的许可继续计入
        gate.updateLimit(3)
        assertTrue(gate.tryAcquire())
        assertTrue(gate.tryAcquire())
        assertFalse(gate.tryAcquire())

        gate.release()
        gate.release()
        gate.release()
        assertTrue(gate.tryAcquire())
    }

    // ---- ProviderKeyRuntime.acquire() 端到端语义 ----

    @Test
    fun `acquire hands out keys in order and releases the slot on close`() = runBlocking {
        val a = key("a", maxConcurrency = 1)
        val b = key("b", maxConcurrency = 1)
        val runtime = runtime()

        assertEquals(a.id, runtime.acquire(providerId, listOf(a, b)).also { it.close() }.entry.id)
        assertEquals(b.id, runtime.acquire(providerId, listOf(a, b)).also { it.close() }.entry.id)
        assertEquals(a.id, runtime.acquire(providerId, listOf(a, b)).also { it.close() }.entry.id)
    }

    @Test
    fun `acquire skips disabled and blank keys`() = runBlocking {
        val a = key("a")
        val disabled = key("b", enabled = false)
        val blank = ProviderKeyEntry(id = Uuid.random(), key = "   ")
        val c = key("c")
        val runtime = runtime()

        val assigned = (0 until 3).map {
            runtime.acquire(providerId, listOf(a, disabled, blank, c)).also { lease -> lease.close() }.entry.id
        }

        assertEquals(listOf(a.id, c.id, a.id), assigned)
    }

    @Test
    fun `acquire rejects a provider without any enabled key`() = runBlocking {
        val runtime = runtime()
        val failure = runCatching {
            runtime.acquire(providerId, listOf(key("a", enabled = false), key("b", enabled = false)))
        }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals("No enabled API keys", failure?.message)
    }

    @Test
    fun `acquire reports spend limit when every key is over budget`() = runBlocking {
        val a = key("a", spendLimit = 1.0)
        val b = key("b", spendLimit = 2.0)
        val runtime = runtime(
            usageSeed = mapOf(
                providerId.toString() + "/" + a.id to ProviderKeyUsage(spentCnyMicros = 1_500_000),
                providerId.toString() + "/" + b.id to ProviderKeyUsage(spentCnyMicros = 2_000_000),
            )
        )

        val failure = runCatching { runtime.acquire(providerId, listOf(a, b)) }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals("All API keys reached the configured spend limit", failure?.message)
    }

    @Test
    fun `acquire times out as busy when every key is at its concurrency limit`() = runBlocking {
        val a = key("a", maxConcurrency = 1)
        val runtime = runtime(acquireTimeoutMs = 200L, acquirePollMs = 20L)

        val held = runtime.acquire(providerId, listOf(a))
        val failure = runCatching { runtime.acquire(providerId, listOf(a)) }.exceptionOrNull()
        held.close()

        assertNotNull(failure)
        assertEquals("All API keys are busy; try again later", failure?.message)
        // 超时/忙等都没有推进游标，关闭后仍从同一个 Key 开始
        assertEquals(a.id, runtime.acquire(providerId, listOf(a)).also { it.close() }.entry.id)
    }

    @Test
    fun `acquire keeps rotating while another key is busy`() = runBlocking {
        val a = key("a", maxConcurrency = 1)
        val b = key("b", maxConcurrency = 1)
        val runtime = runtime()

        val held = runtime.acquire(providerId, listOf(a, b))
        assertEquals(a.id, held.entry.id)

        val second = runtime.acquire(providerId, listOf(a, b))
        assertEquals(b.id, second.entry.id)
        second.close()
        held.close()

        assertEquals(a.id, runtime.acquire(providerId, listOf(a, b)).also { it.close() }.entry.id)
    }

    @Test
    fun `lease close is idempotent`() = runBlocking {
        val a = key("a", maxConcurrency = 1)
        val b = key("b", maxConcurrency = 1)
        val runtime = runtime()

        val lease = runtime.acquire(providerId, listOf(a, b))
        assertEquals(a.id, lease.entry.id)
        lease.close()
        lease.close()

        // 重复 close 不能多释放一个槽，否则并发上限会被悄悄放宽
        assertEquals(b.id, runtime.acquire(providerId, listOf(a, b)).also { it.close() }.entry.id)
        assertEquals(a.id, runtime.acquire(providerId, listOf(a, b)).also { it.close() }.entry.id)
    }

    @Test
    fun `unlimited key never blocks and cursor still advances`() = runBlocking {
        val a = key("a")
        val b = key("b")
        val runtime = runtime()

        val first = runtime.acquire(providerId, listOf(a, b))
        val second = runtime.acquire(providerId, listOf(a, b))

        assertEquals(a.id, first.entry.id)
        assertEquals(b.id, second.entry.id)
        assertEquals(0.0, runtime.usageOf(providerId, a.id).legacySpentUsd, 0.0)
    }
}
