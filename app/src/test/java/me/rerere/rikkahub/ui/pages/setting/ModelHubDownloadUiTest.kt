package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DownloadState] → 界面阶段的映射。
 *
 * 这层纯函数存在的原因：`phase` 与 `downloading` 可能短暂不一致（下载刚发布时 phase 还是 IDLE），
 * 界面必须能兜底，否则点了下载没有任何反馈。所以映射规则要单测，不靠 UI 手测。
 */
class ModelHubDownloadUiTest {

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

    @Test
    fun `idle but downloading renders as downloading`() {
        // 数据层刚发布状态时 phase 还没跟上，界面必须按下载中渲染。
        val ui = downloadUiState(state(downloading = true, downloaded = 1024L, total = 4096L, phase = Phase.IDLE))

        assertEquals(HubDownloadPhase.DOWNLOADING, ui.phase)
        assertTrue(ui.isActive)
        assertTrue(ui.canPause)
        assertFalse(ui.canResume)
        assertEquals(0.25f, ui.progress ?: 0f, 0.0001f)
    }

    @Test
    fun `null state is idle without actions`() {
        val ui = downloadUiState(null)

        assertEquals(HubDownloadPhase.IDLE, ui.phase)
        assertFalse(ui.isActive)
        assertFalse(ui.canPause)
        assertFalse(ui.canResume)
        assertFalse(ui.showError)
        assertNull(ui.progress)
    }

    @Test
    fun `verifying uses indeterminate progress`() {
        val ui = downloadUiState(state(downloading = true, downloaded = 100L, total = 100L, phase = Phase.VERIFYING))

        assertEquals(HubDownloadPhase.VERIFYING, ui.phase)
        // 校验中不知道还剩多久：progress 必须是 null（不确定进度条），不能画成 100%。
        assertNull(ui.progress)
        assertTrue(ui.isActive)
        assertFalse(ui.canPause)
    }

    @Test
    fun `paused keeps bytes and offers resume`() {
        val ui = downloadUiState(
            state(downloaded = 512L, total = 1024L, phase = Phase.PAUSED, supportsResume = true)
        )

        assertEquals(HubDownloadPhase.PAUSED, ui.phase)
        assertTrue(ui.isActive)
        assertTrue(ui.canResume)
        assertFalse(ui.canPause)
        assertTrue(ui.canDelete)
        assertTrue(ui.supportsResume)
        assertEquals(0.5f, ui.progress ?: 0f, 0.0001f)
    }

    @Test
    fun `failed surfaces error and retry`() {
        val ui = downloadUiState(state(error = "boom", phase = Phase.FAILED))

        assertEquals(HubDownloadPhase.FAILED, ui.phase)
        assertTrue(ui.showError)
        assertTrue(ui.canDelete)
        assertFalse(ui.isActive)
        assertFalse(ui.canPause)
    }

    @Test
    fun `installed is terminal`() {
        val ui = downloadUiState(state(phase = Phase.INSTALLED))

        assertEquals(HubDownloadPhase.INSTALLED, ui.phase)
        assertFalse(ui.isActive)
        assertFalse(ui.canPause)
        assertFalse(ui.canResume)
        assertFalse(ui.showError)
        assertNull(ui.progress)
    }

    @Test
    fun `unknown total size reports indeterminate progress`() {
        val ui = downloadUiState(state(downloading = true, downloaded = 100L, total = 0L, phase = Phase.DOWNLOADING))

        assertEquals(HubDownloadPhase.DOWNLOADING, ui.phase)
        assertNull(ui.progress)
    }

    @Test
    fun `progress is clamped to one`() {
        // 服务端有时给的总量偏小；进度条不能超过 100%。
        val ui = downloadUiState(state(downloading = true, downloaded = 200L, total = 100L, phase = Phase.DOWNLOADING))

        assertEquals(1f, ui.progress ?: 0f, 0.0001f)
        assertEquals(100, hubProgressPercent(ui.progress))
    }

    @Test
    fun `percent is null for indeterminate progress`() {
        assertNull(hubProgressPercent(null))
        assertEquals(0, hubProgressPercent(0f))
        assertEquals(42, hubProgressPercent(0.42f))
    }

    @Test
    fun `all three sources support search and download`() {
        // 搜索源即下载源：三个源都有搜索接口（ModelScope 走 PUT /api/v1/dolphin/models），全部可选。
        assertTrue(searchSourceSupported(me.rerere.rikkahub.data.localmodels.LocalModelSource.HF_MIRROR))
        assertTrue(searchSourceSupported(me.rerere.rikkahub.data.localmodels.LocalModelSource.HUGGINGFACE))
        assertTrue(searchSourceSupported(me.rerere.rikkahub.data.localmodels.LocalModelSource.MODEL_SCOPE))
    }
}
