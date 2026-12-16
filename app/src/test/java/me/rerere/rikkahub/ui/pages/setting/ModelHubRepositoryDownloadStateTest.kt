package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager.Phase
import me.rerere.rikkahub.data.localmodels.LocalModelEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [pickRepositoryDownloadStates] 的换键规则。
 *
 * 存在的原因：「发现」列表卡片的 key 是远端仓库名（`summary.id`），而下载管理器用 entry id
 * 记录状态（从「发现」下载时形如 `remote-<safeName>-<sha 前 12 位>`）。两者永不相等，
 * 卡片内联进度条因此从不渲染。换键逻辑放在纯函数里单测，不靠 UI 手测。
 */
class ModelHubRepositoryDownloadStateTest {

    private fun state(
        downloading: Boolean = false,
        downloaded: Long = 0L,
        total: Long = 0L,
        error: String? = null,
        phase: Phase = Phase.IDLE,
        supportsResume: Boolean = false,
    ) = LocalModelDownloadManager.DownloadState(
        downloading = downloading,
        downloadedBytes = downloaded,
        totalBytes = total,
        error = error,
        phase = phase,
        supportsResume = supportsResume,
    )

    private fun entry(id: String, repository: String) = LocalModelEntry(
        id = id,
        displayName = id,
        description = "",
        repository = repository,
        revision = "main",
        fileName = "$id.gguf",
        sha256 = "0".repeat(64),
        byteSize = 1024L,
        license = "unknown",
        languages = emptyList(),
        tags = emptyList(),
    )

    @Test
    fun `remote summary id finds state through repository`() {
        // 「发现」下载：entry id 是 remote-*，summary.id 是仓库名，必须靠 repository 接上。
        val repository = "handy-computer/Qwen3-ASR-0.6B-gguf"
        val entry = entry("remote-qwen3-asr-0-6b-q4-k-m-abc123456789", repository)
        val downloading = state(downloading = true, downloaded = 512L, total = 1024L, phase = Phase.DOWNLOADING)

        val picked = pickRepositoryDownloadStates(
            states = mapOf(entry.id to downloading),
            entries = mapOf(entry.id to entry),
        )

        assertEquals(mapOf(repository to downloading), picked)
        assertEquals(downloading, picked[repository])
    }

    @Test
    fun `downloading wins over paused for the same repository`() {
        // 同一仓库两个量化各自下载：卡片只能显示一条，进行中的那条优先。
        val repository = "org/model-gguf"
        val pausedEntry = entry("remote-model-q4-paused", repository)
        val downloadingEntry = entry("remote-model-q8-active", repository)
        val paused = state(downloaded = 900L, total = 1024L, phase = Phase.PAUSED, supportsResume = true)
        val downloading = state(downloading = true, downloaded = 100L, total = 1024L, phase = Phase.DOWNLOADING)

        val picked = pickRepositoryDownloadStates(
            states = mapOf(pausedEntry.id to paused, downloadingEntry.id to downloading),
            entries = mapOf(pausedEntry.id to pausedEntry, downloadingEntry.id to downloadingEntry),
        )

        assertEquals(mapOf(repository to downloading), picked)
    }

    @Test
    fun `paused wins over failed for the same repository`() {
        // 已暂停的还能续传，比彻底失败的更值得展示。
        val repository = "org/model-gguf"
        val pausedEntry = entry("remote-model-q4-paused", repository)
        val failedEntry = entry("remote-model-q8-failed", repository)
        val paused = state(downloaded = 10L, total = 1024L, phase = Phase.PAUSED, supportsResume = true)
        val failed = state(error = "boom", phase = Phase.FAILED)

        val picked = pickRepositoryDownloadStates(
            states = mapOf(failedEntry.id to failed, pausedEntry.id to paused),
            entries = mapOf(failedEntry.id to failedEntry, pausedEntry.id to pausedEntry),
        )

        assertEquals(mapOf(repository to paused), picked)
    }

    @Test
    fun `verifying wins over paused for the same repository`() {
        // VERIFYING 是下载完成后正在校验，比暂停更靠后，优先展示。
        val repository = "org/model-gguf"
        val verifyingEntry = entry("remote-model-q4-verifying", repository)
        val pausedEntry = entry("remote-model-q8-paused", repository)
        val verifying = state(downloading = true, downloaded = 1024L, total = 1024L, phase = Phase.VERIFYING)
        val paused = state(downloaded = 512L, total = 1024L, phase = Phase.PAUSED, supportsResume = true)

        val picked = pickRepositoryDownloadStates(
            states = mapOf(pausedEntry.id to paused, verifyingEntry.id to verifying),
            entries = mapOf(pausedEntry.id to pausedEntry, verifyingEntry.id to verifyingEntry),
        )

        assertEquals(mapOf(repository to verifying), picked)
    }

    @Test
    fun `same phase keeps the larger downloaded bytes`() {
        // 同 phase 时进度更靠前的那个胜出。
        val repository = "org/model-gguf"
        val behindEntry = entry("remote-model-q4-behind", repository)
        val aheadEntry = entry("remote-model-q8-ahead", repository)
        val behind = state(downloading = true, downloaded = 100L, total = 2048L, phase = Phase.DOWNLOADING)
        val ahead = state(downloading = true, downloaded = 800L, total = 2048L, phase = Phase.DOWNLOADING)

        val picked = pickRepositoryDownloadStates(
            states = mapOf(behindEntry.id to behind, aheadEntry.id to ahead),
            entries = mapOf(behindEntry.id to behindEntry, aheadEntry.id to aheadEntry),
        )

        assertEquals(mapOf(repository to ahead), picked)
    }

    @Test
    fun `equal phase and bytes pick is stable regardless of map order`() {
        // 完全并列时不能依赖 Map 遍历顺序，否则状态会随每次 recomposition 跳动。
        val repository = "org/model-gguf"
        val first = entry("remote-model-a", repository)
        val second = entry("remote-model-b", repository)
        val firstState = state(downloading = true, downloaded = 500L, total = 1024L, phase = Phase.DOWNLOADING)
        val secondState = state(downloading = true, downloaded = 500L, total = 1024L, phase = Phase.DOWNLOADING)

        val forward = pickRepositoryDownloadStates(
            states = linkedMapOf(first.id to firstState, second.id to secondState),
            entries = mapOf(first.id to first, second.id to second),
        )
        val backward = pickRepositoryDownloadStates(
            states = linkedMapOf(second.id to secondState, first.id to firstState),
            entries = mapOf(first.id to first, second.id to second),
        )

        assertEquals(forward, backward)
        assertEquals(mapOf(repository to firstState), forward)
    }

    @Test
    fun `unknown entry ids are dropped without phantom keys`() {
        // 状态表里可能有 catalog 还没收录的 id：直接丢弃，不能造出空仓库名的 key。
        val picked = pickRepositoryDownloadStates(
            states = mapOf("ghost-id" to state(downloading = true, phase = Phase.DOWNLOADING)),
            entries = emptyMap(),
        )

        assertTrue(picked.isEmpty())
        assertNull(picked["ghost-id"])
        assertNull(picked[""])
    }

    @Test
    fun `blank repository is dropped`() {
        // 仓库名为空的条目无法对应任何远端 summary，不能产生空串 key。
        val blank = entry("remote-blank", "")
        val picked = pickRepositoryDownloadStates(
            states = mapOf(blank.id to state(downloading = true, phase = Phase.DOWNLOADING)),
            entries = mapOf(blank.id to blank),
        )

        assertTrue(picked.isEmpty())
    }

    @Test
    fun `installed and idle states still map by repository`() {
        // 换键只看 repository，不因为 phase 是终态就丢掉：卡片自己决定怎么渲染。
        val repository = "org/model-gguf"
        val installed = entry("catalog-model-q4", repository)
        val installedState = state(downloaded = 1024L, total = 1024L, phase = Phase.INSTALLED)

        val picked = pickRepositoryDownloadStates(
            states = mapOf(installed.id to installedState),
            entries = mapOf(installed.id to installed),
        )

        assertEquals(mapOf(repository to installedState), picked)
    }

    @Test
    fun `different repositories stay separate`() {
        // 换键不能把不同仓库合并到一起。
        val firstRepository = "org/alpha-gguf"
        val secondRepository = "org/beta-gguf"
        val alpha = entry("remote-alpha-q4", firstRepository)
        val beta = entry("remote-beta-q4", secondRepository)
        val alphaState = state(downloading = true, downloaded = 10L, total = 1024L, phase = Phase.DOWNLOADING)
        val betaState = state(downloaded = 20L, total = 1024L, phase = Phase.PAUSED, supportsResume = true)

        val picked = pickRepositoryDownloadStates(
            states = mapOf(alpha.id to alphaState, beta.id to betaState),
            entries = mapOf(alpha.id to alpha, beta.id to beta),
        )

        assertEquals(mapOf(firstRepository to alphaState, secondRepository to betaState), picked)
    }
}
