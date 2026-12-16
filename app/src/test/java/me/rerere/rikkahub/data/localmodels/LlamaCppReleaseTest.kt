package me.rerere.rikkahub.data.localmodels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * llama.cpp 引擎版本与更新检查（需求 13）。
 *
 * 这里只测纯逻辑与「版本常量不漂移」：不联网、不加载 native。
 */
class LlamaCppReleaseTest {
    /** 实测响应片段（GitCode 镜像 `ls-refs`，ref-prefix refs/tags/v，约 1.7 KB）。 */
    private val lsRefsFixture = buildString {
        append("006e4e77ed9550393508c5aa1546df651c6b6980e07f refs/tags/v0.1.0 peeled:7c35571e5dd2e577eddaca7e0ffa7cf46a54fcf2\n")
        append("006ea6d1a74dbebce3a16f4f2ceddbf38c21a08d8674 refs/tags/v1.0.0 peeled:b1b770d90d94cad9e9ea5b993bdbc383a522fb28\n")
        append("004db1b770d90d94cad9e9ea5b993bdbc383a522fb28 refs/tags/v1.0.0-b12359-b1b770d\n")
        append("006ebdda03620c7355b4779afa8f78cb86129e9bf408 refs/tags/v1.1.0 peeled:171527522610996f5f0acf12334e185156ca8f44\n")
        append("006e731c011799cf4944c5655e333ff055c5b6a29902 refs/tags/v1.1.1 peeled:1579b02545274244eb159d204218d8dfab37baf0\n")
        append("0000")
    }

    @Test
    fun parsesPktLineLsRefsIntoTagObjectAndPeeledCommit() {
        val tags = parseLlamaCppTags(lsRefsFixture)
        assertEquals(5, tags.size)
        val latest = tags.first { it.name == "v1.1.1" }
        // tag 对象与 peeled commit 是两回事：712... 是 tag object，1579... 才是 commit。
        assertEquals("731c011799cf4944c5655e333ff055c5b6a29902", latest.objectId)
        assertEquals("1579b02545274244eb159d204218d8dfab37baf0", latest.commit)
        // 轻量 tag 没有 peeled:，commit 回落到自身 SHA。
        val lightweight = tags.first { it.name == "v1.0.0-b12359-b1b770d" }
        assertEquals("b1b770d90d94cad9e9ea5b993bdbc383a522fb28", lightweight.commit)
        assertEquals(lightweight.objectId, lightweight.commit)
    }

    @Test
    fun alsoAcceptsDumbInfoRefsPeeledLines() {
        val dumb = buildString {
            append("00d1731c011799cf4944c5655e333ff055c5b6a29902 refs/tags/v1.1.1\n")
            append("00d11579b02545274244eb159d204218d8dfab37baf0 refs/tags/v1.1.1^{}\n")
            append("0000")
        }
        val tag = parseLlamaCppTags(dumb).single()
        assertEquals("v1.1.1", tag.name)
        assertEquals("731c011799cf4944c5655e333ff055c5b6a29902", tag.objectId)
        assertEquals("1579b02545274244eb159d204218d8dfab37baf0", tag.commit)
    }

    @Test
    fun picksLatestStableReleaseTagAndIgnoresSuffixedTags() {
        val tags = parseLlamaCppTags(lsRefsFixture)
        assertEquals("v1.1.1", pickLatestLlamaCppTag(tags)!!.name)
        // 带后缀的 tag（v1.0.0-b12359-...）与 gguf-vX 都不是正式发布版本。
        val noise = listOf(
            LlamaCppRemoteTag("v1.0.0-b12359-b1b770d", "b1b770d", "b1b770d"),
            LlamaCppRemoteTag("gguf-v0.99.0", "abc", "abc"),
        )
        assertEquals(null, pickLatestLlamaCppTag(noise))
    }

    @Test
    fun sameTagAndCommitIsUpToDate() {
        val tags = parseLlamaCppTags(lsRefsFixture)
        val status = evaluateLlamaCppUpdate(
            LlamaCppEngineVersion.TAG,
            LlamaCppEngineVersion.COMMIT,
            tags,
        )
        assertEquals(LlamaCppUpdateStatus.UpToDate("v1.1.1"), status)
    }

    @Test
    fun newerTagOnMirrorReportsUpdateAvailable() {
        val tags = parseLlamaCppTags(lsRefsFixture) + LlamaCppRemoteTag(
            name = "v1.2.0",
            objectId = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            commit = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
        )
        val status = evaluateLlamaCppUpdate(LlamaCppEngineVersion.TAG, LlamaCppEngineVersion.COMMIT, tags)
        assertEquals(
            LlamaCppUpdateStatus.UpdateAvailable("v1.2.0", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", tagRepointed = false),
            status,
        )
    }

    @Test
    fun sameTagMovedToAnotherCommitIsReportedAsRepointed() {
        val tags = parseLlamaCppTags(lsRefsFixture).map { tag ->
            if (tag.name == "v1.1.1") tag.copy(commit = "cccccccccccccccccccccccccccccccccccccccc") else tag
        }
        val status = evaluateLlamaCppUpdate(LlamaCppEngineVersion.TAG, LlamaCppEngineVersion.COMMIT, tags)
        assertEquals(
            LlamaCppUpdateStatus.UpdateAvailable("v1.1.1", "cccccccccccccccccccccccccccccccccccccccc", tagRepointed = true),
            status,
        )
    }

    @Test
    fun unparseableInputsAreFailedNotEmptyOrUpToDate() {
        assertTrue(evaluateLlamaCppUpdate(LlamaCppEngineVersion.TAG, LlamaCppEngineVersion.COMMIT, emptyList()) is LlamaCppUpdateStatus.Failed)
        assertTrue(evaluateLlamaCppUpdate("not-a-version", LlamaCppEngineVersion.COMMIT, parseLlamaCppTags(lsRefsFixture)) is LlamaCppUpdateStatus.Failed)
    }

    @Test
    fun lsRefsRequestBodyRequestsOnlyVersionTagsWithPeel() {
        val body = llamaCppLsRefsRequestBody()
        assertTrue(body.contains("command=ls-refs"))
        assertTrue(body.contains("peel"))
        assertTrue(body.contains("ref-prefix refs/tags/v"))
        assertTrue(body.endsWith("0000"))
    }

    // ------------------------------------------------------------ 版本常量防漂移

    private fun repoFile(relative: String): File? =
        listOf(File(relative), File("../$relative")).firstOrNull { it.exists() }

    @Test
    fun versionConstantsMatchUpstreamRecord() {
        val upstream = repoFile("ai/src/main/cpp/UPSTREAM.md")
        assertNotNull("找不到 ai/src/main/cpp/UPSTREAM.md（测试工作目录：${File(".").absolutePath}）", upstream)
        val text = upstream!!.readText()
        val tag = Regex("""Release tag:\s*`([^`]+)`""").find(text)?.groupValues?.get(1)
        val commit = Regex("""Fixed checkout commit:\s*`([0-9a-f]{40})`""").find(text)?.groupValues?.get(1)
        assertEquals("UPSTREAM.md 的 tag 与 LlamaCppEngineVersion.TAG 不一致", LlamaCppEngineVersion.TAG, tag)
        assertEquals("UPSTREAM.md 的 commit 与 LlamaCppEngineVersion.COMMIT 不一致", LlamaCppEngineVersion.COMMIT, commit)
        // peeled 引用必须指向同一个 commit（tag 与 commit 的对应关系是 UPSTREAM.md 的验收项）。
        assertTrue(text.contains("refs/tags/${LlamaCppEngineVersion.TAG}^{}"))
        assertTrue(text.contains(LlamaCppEngineVersion.COMMIT))
    }

    @Test
    fun versionConstantsMatchSubmoduleCmakeVersion() {
        val cmake = repoFile("ai/src/main/cpp/third_party/llama.cpp/CMakeLists.txt") ?: return
        val text = cmake.readText()
        fun part(name: String): String? = Regex("""set\(LLAMA_VERSION_$name\s+(\d+)\)""").find(text)?.groupValues?.get(1)
        val version = "v${part("MAJOR")}.${part("MINOR")}.${part("PATCH")}"
        assertEquals("子模块 CMake 版本与 LlamaCppEngineVersion.TAG 不一致", LlamaCppEngineVersion.TAG, version)
    }
}
