package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.data.craft.CraftAdapter
import me.rerere.rikkahub.data.craft.CraftApp
import me.rerere.rikkahub.data.craft.CraftAsset
import me.rerere.rikkahub.data.craft.CraftScriptMode
import me.rerere.rikkahub.data.craft.InstalledCraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「一键下载全部」的组件口径测试：只统计非 experimental 且当前 ABI 有安装包的工具，
 * Python 运行时永远计入总数，已安装的工具不计入待下载数量与体积。
 */
class CraftBatchPlanTest {

    private val abi = "arm64-v8a"

    private fun app(
        id: String,
        version: String = "1.0.0",
        experimental: Boolean = false,
        abis: List<String> = listOf(abi),
        size: Long = 10L * 1024 * 1024,
    ) = CraftApp(
        id = id,
        name = id,
        adapter = CraftAdapter.Grid,
        scriptMode = CraftScriptMode.JsonlEq,
        cli = "$id-cli",
        archiveEntry = "$id-cli",
        version = version,
        experimental = experimental,
        assets = abis.associateWith { CraftAsset(url = "https://example.com/$id.tgz", sha256 = "0".repeat(64), size = size) },
    )

    private fun installed(version: String) = InstalledCraft(
        version = version,
        abi = abi,
        installedAt = 0L,
        sizeBytes = 1L,
    )

    @Test
    fun pending_counts_python_and_supported_apps() {
        val plan = planCraftBatch(
            apps = listOf(app("a"), app("b")),
            installed = emptyMap(),
            abi = abi,
            pythonInstalled = false,
        )

        assertEquals(listOf("a", "b"), plan.targetAppIds)
        assertEquals(3, plan.totalCount)
        assertEquals(0, plan.readyCount)
        assertEquals(3, plan.pendingCount)
        assertEquals(2 * 10L * 1024 * 1024 + 18L * 1024 * 1024, plan.pendingBytes)
        assertTrue(plan.includePython)
        assertTrue(plan.hasWork)
    }

    @Test
    fun installed_and_python_ready_leave_no_work() {
        val plan = planCraftBatch(
            apps = listOf(app("a"), app("b")),
            installed = mapOf("a" to installed("1.0.0"), "b" to installed("1.0.0")),
            abi = abi,
            pythonInstalled = true,
        )

        assertTrue(plan.targetAppIds.isEmpty())
        assertEquals(3, plan.totalCount)
        assertEquals(3, plan.readyCount)
        assertEquals(0, plan.pendingCount)
        assertEquals(0L, plan.pendingBytes)
        assertFalse(plan.includePython)
        assertFalse(plan.hasWork)
        assertTrue(plan.components.all { it.ready })
    }

    @Test
    fun experimental_and_unsupported_apps_are_excluded() {
        val plan = planCraftBatch(
            apps = listOf(
                app("normal"),
                app("experimental", experimental = true),
                app("other-abi", abis = listOf("x86_64")),
            ),
            installed = emptyMap(),
            abi = abi,
            pythonInstalled = false,
        )

        assertEquals(listOf("normal"), plan.targetAppIds)
        // Python + 唯一受支持的工具
        assertEquals(2, plan.totalCount)
        assertEquals(2, plan.pendingCount)
        assertEquals(listOf(null, "normal"), plan.components.map { it.appId })
    }

    @Test
    fun newer_version_counts_as_pending_update() {
        val plan = planCraftBatch(
            apps = listOf(app("a", version = "2.0.0"), app("b", version = "1.0.0")),
            installed = mapOf("a" to installed("1.9.9"), "b" to installed("1.0.0")),
            abi = abi,
            pythonInstalled = true,
        )

        assertEquals(listOf("a"), plan.targetAppIds)
        assertEquals(1, plan.pendingCount)
        // Python 与 b 已就绪，只有 a 需要更新
        assertEquals(2, plan.readyCount)
        assertEquals(3, plan.totalCount)
        assertEquals(10L * 1024 * 1024, plan.pendingBytes)
    }
}
