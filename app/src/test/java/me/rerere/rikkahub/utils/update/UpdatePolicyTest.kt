package me.rerere.rikkahub.utils.update

import me.rerere.rikkahub.utils.GitHubReleaseAsset
import me.rerere.rikkahub.utils.GitHubRelease
import me.rerere.rikkahub.utils.ReleaseFetch
import me.rerere.rikkahub.utils.UpdateCheckRunner
import me.rerere.rikkahub.utils.UpdateCheckStatus
import me.rerere.rikkahub.utils.UpdateDownload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
    @Test
    fun notificationProgressLeavesRoomForImmediateTerminalUpdates() {
        var last = -1L
        val posts = (0L..1900L step 100L).filter { now ->
            val due = me.rerere.rikkahub.service.notificationProgressDelay(last, now) == 0L
            if (due) last = now
            due
        }
        assertEquals(listOf(0L, 500L, 1000L, 1500L), posts)
        assertEquals(100L, me.rerere.rikkahub.service.notificationProgressDelay(last, 1900L))
    }

    @Test
    fun installRequiresBothReleaseSizeAndSha256() {
        val file = java.io.File.createTempFile("update-check", ".part")
        try {
            file.writeText("abc")
            val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            val valid = UpdateVerification.verify(file, 3, digest.uppercase())
            assertTrue(valid.ok && valid.sha256Verified && valid.sizeVerified)
            assertFalse(UpdateVerification.verify(file, 0, digest).ok)
            assertFalse(UpdateVerification.verify(file, 4, digest).ok)
            assertFalse(UpdateVerification.verify(file, 3, null).ok)
            assertFalse(UpdateVerification.verify(file, 3, "not-a-digest").ok)
            file.writeText("xyz")
            assertFalse(UpdateVerification.verify(file, 3, digest).ok)
        } finally {
            file.delete()
        }
    }

    private val asset = GitHubReleaseAsset(
        name = "LuzzyRi-2.3.0+204-debug.apk",
        browserDownloadUrl = "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.3.0/LuzzyRi-2.3.0+204-debug.apk",
        size = 1234L,
    )

    @Test
    fun `remote version name or version code must be strictly higher`() {
        assertTrue(UpdateVersionPolicy.isRemoteNewer("2.3.0", 204, "2.2.0", 203))
        assertTrue(UpdateVersionPolicy.isRemoteNewer("2.2.0", 204, "2.2.0", 203))
        assertFalse(UpdateVersionPolicy.isRemoteNewer("2.2.0", 203, "2.2.0", 203))
        assertFalse(UpdateVersionPolicy.isRemoteNewer("2.2.0", null, "2.2.0", 203))
    }

    @Test
    fun `ignored version only suppresses that exact build`() {
        assertFalse(
            UpdateVersionPolicy.shouldPrompt("2.3.0", 204, "2.2.0", 203, "2.3.0", 204),
        )
        assertTrue(
            UpdateVersionPolicy.shouldPrompt("2.3.1", 205, "2.2.0", 203, "2.3.0", 204),
        )
        assertTrue(
            UpdateVersionPolicy.shouldPrompt("2.3.0", 205, "2.2.0", 203, "2.3.0", 204),
        )
        assertTrue(
            UpdateVersionPolicy.shouldPrompt("2.3.0", 204, "2.2.0", 203, null, null),
        )
    }

    @Test
    fun `runner fetches on every check without caching`() = runBlocking {
        val storage = MemoryUpdateStore()
        val store = UpdateStateStore(storage)
        var fetches = 0
        val runner = UpdateCheckRunner(store) {
            fetches++
            if (fetches == 1) releaseFetch("2.5.0", 207) else releaseFetch("2.6.0", 208)
        }

        val first = runner.check("2.4.1", 206)
        val second = runner.check("2.4.1", 206)

        assertEquals(UpdateCheckStatus.UPDATE_AVAILABLE, first.status)
        assertEquals("2.5.0", first.update?.version)
        assertEquals(UpdateCheckStatus.UPDATE_AVAILABLE, second.status)
        assertEquals("2.6.0", second.update?.version)
        assertEquals(2, fetches)
        assertTrue(storage.values.isEmpty())
    }

    @Test
    fun `ignored version stays suppressed until a higher version appears`() = runBlocking {
        val storage = MemoryUpdateStore()
        val store = UpdateStateStore(storage)
        store.writeIgnored("2.5.0", 207)
        var remote = "2.5.0" to 207
        var fetches = 0
        val runner = UpdateCheckRunner(store) {
            fetches++
            val (version, versionCode) = remote
            releaseFetch(version, versionCode)
        }

        val ignored = runner.check("2.4.1", 206)

        assertEquals(UpdateCheckStatus.IGNORED, ignored.status)
        assertFalse(ignored.hasUpdate)
        assertNull(ignored.update)
        assertEquals(1, fetches)
        assertEquals(setOf(UpdateStateStore.KEY_IGNORED), storage.values.keys)

        remote = "2.6.0" to 208
        val higher = runner.check("2.4.1", 206)

        assertEquals(UpdateCheckStatus.UPDATE_AVAILABLE, higher.status)
        assertTrue(higher.hasUpdate)
        assertEquals("2.6.0", higher.update?.version)
        assertEquals(2, fetches)
    }

    @Test
    fun `manual check bypasses ignored version`() = runBlocking {
        val storage = MemoryUpdateStore()
        val store = UpdateStateStore(storage)
        store.writeIgnored("2.5.0", 207)
        var fetches = 0
        val runner = UpdateCheckRunner(store) {
            fetches++
            releaseFetch("2.5.0", 207)
        }

        val ignored = runner.check("2.4.1", 206)
        val manual = runner.check(
            currentVersion = "2.4.1",
            currentVersionCode = 206,
            bypassIgnored = true,
        )

        assertEquals(UpdateCheckStatus.IGNORED, ignored.status)
        assertFalse(ignored.hasUpdate)
        assertEquals(UpdateCheckStatus.UPDATE_AVAILABLE, manual.status)
        assertTrue(manual.hasUpdate)
        assertEquals("2.5.0", manual.update?.version)
        assertEquals(2, fetches)
    }

    @Test
    fun `state store preserves ignored version and download state`() {
        val storage = MemoryUpdateStore()
        val now = 1_700_000_000_000L
        val store = UpdateStateStore(storage) { now }
        store.writeIgnored("2.5.0", 207)
        val ignored = store.readIgnored()
        assertNotNull(ignored)
        assertEquals("2.5.0", ignored?.versionName)
        assertEquals(207, ignored?.versionCode)
        assertEquals(now, ignored?.ignoredAtEpochMillis)
        assertEquals(setOf(UpdateStateStore.KEY_IGNORED), storage.values.keys)

        val download = UpdateDownload(
            name = "LuzzyRi-2.5.0.apk",
            url = "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.5.0/LuzzyRi-2.5.0.apk",
            size = "1.0 KB",
            sizeBytes = 1024L,
            versionName = "2.5.0",
            versionCode = 207,
        )
        val record = UpdateDownloadRecord(
            update = download,
            status = UpdateDownloadRecord.STATUS_PAUSED,
            bytesDownloaded = 256L,
            totalBytes = 1024L,
            source = "gh-proxy.com",
            updatedAtEpochMillis = now,
        )
        val decoded = UpdateStateCodec.decodeDownload(
            UpdateStateCodec.encodeDownload(record)
        )
        assertNotNull(decoded)
        assertEquals(download, decoded?.update)
        assertEquals(256L, decoded?.bytesDownloaded)
        assertEquals(1024L, decoded?.totalBytes)
        assertEquals(UpdateDownloadRecord.STATUS_PAUSED, decoded?.status)
        assertEquals(now, decoded?.updatedAtEpochMillis)
    }

    @Test
    fun `runner distinguishes up to date failed missing package and play store`() = runBlocking {
        val storage = MemoryUpdateStore()
        val now = 1_700_000_000_000L

        val upToDate = UpdateCheckRunner(UpdateStateStore(storage) { now }) {
            releaseFetch("2.4.1", 206)
        }.check("2.4.1", 206)
        assertEquals(UpdateCheckStatus.UP_TO_DATE, upToDate.status)
        assertFalse(upToDate.hasUpdate)
        assertNull(upToDate.update)
        assertNull(upToDate.errorMessage)

        val failed = UpdateCheckRunner(UpdateStateStore(storage) { now }) {
            throw IllegalStateException("network down")
        }.check("2.4.1", 206)
        assertEquals(UpdateCheckStatus.CHECK_FAILED, failed.status)
        assertFalse(failed.hasUpdate)
        assertNull(failed.update)
        assertEquals("network down", failed.errorMessage)

        val noPackage = UpdateCheckRunner(UpdateStateStore(storage) { now }) {
            ReleaseFetch(
                releases = listOf(GitHubRelease(tagName = "v2.5.0", assets = emptyList())),
                source = "github",
                sourceUrl = "https://api.github.com/repos/LuzzyMeow/LuzzyRi/releases?per_page=10",
            )
        }.check("2.4.1", 206)
        assertEquals(UpdateCheckStatus.NO_PACKAGE, noPackage.status)
        assertFalse(noPackage.hasUpdate)
        assertNull(noPackage.update)

        var playFetches = 0
        val play = UpdateCheckRunner(UpdateStateStore(storage) { now }) {
            playFetches++
            releaseFetch("2.6.0", 208)
        }.check(
            currentVersion = "2.4.1",
            currentVersionCode = 206,
            bypassIgnored = true,
            isPlayStore = true,
        )
        assertEquals(UpdateCheckStatus.PLAY_STORE, play.status)
        assertFalse(play.hasUpdate)
        assertNull(play.update)
        assertEquals(0, playFetches)
    }

    @Test
    fun `download urls stay inside the configured repository and mirrors`() {
        assertTrue(UpdateUrlPolicy.isAllowedRawDownloadUrl(asset.browserDownloadUrl))
        assertFalse(
            UpdateUrlPolicy.isAllowedRawDownloadUrl(
                "https://github.com/other/repo/releases/download/v1/LuzzyRi-1.0.0.apk",
            ),
        )
        assertFalse(
            UpdateUrlPolicy.isAllowedRawDownloadUrl(
                "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.3.0/LuzzyRi-2.3.0.apk?token=1",
            ),
        )
        assertTrue(
            UpdateUrlPolicy.isAllowedDownloadRequestUrl(
                "https://gh-proxy.com/${asset.browserDownloadUrl}",
            ),
        )
        assertTrue(
            UpdateUrlPolicy.isAllowedOfficialAssetRedirectUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/1/x.apk",
            ),
        )
        assertFalse(
            UpdateUrlPolicy.isAllowedOfficialAssetRedirectUrl(
                "https://release-assets.githubusercontent.com.evil.test/x.apk",
            ),
        )
        assertEquals(6, UpdateUrlPolicy.releaseApiUrls().size)
    }

    @Test
    fun `release metadata reads asset name version code and body digest`() {
        assertEquals("2.3.0", ReleaseMetadata.extractVersionName(asset.name))
        assertEquals(204, ReleaseMetadata.extractVersionCode(asset.name))
        assertEquals(207, ReleaseMetadata.parseBodyVersionCode("\nversionCode: 207\n"))
        assertEquals(
            "b7697f9eda3fd40eaf834f32eea0e249a0d0161e0e507ae8d7bee46bd7dc7815",
            ReleaseMetadata.parseBodySha256(
                "sha256: b7697f9eda3fd40eaf834f32eea0e249a0d0161e0e507ae8d7bee46bd7dc7815",
            ),
        )
        assertTrue(
            ReleaseMetadata.parseAssetDigest(
                "sha256:B7697F9EDA3FD40EAF834F32EEA0E249A0D0161E0E507AE8D7BEE46BD7DC7815",
            ) is ReleaseMetadata.AssetDigest.Sha256,
        )
    }

    @Test
    fun `partial responses require a matching content range before append`() {
        val range = UpdateResumeProtocol.ContentRange(start = 100L, end = 199L, total = 200L)
        assertEquals(
            UpdateResumeProtocol.ResumeDecision.Append,
            UpdateResumeProtocol.decide(206, 100L, range, 200L),
        )
        assertEquals(
            UpdateResumeProtocol.ResumeDecision.Restart,
            UpdateResumeProtocol.decide(206, 100L, null, 200L),
        )
        assertEquals(
            UpdateResumeProtocol.ResumeDecision.Restart,
            UpdateResumeProtocol.decide(206, 101L, range, 200L),
        )
    }

    @Test
    fun `release notes keep markdown and convert release page html images`() {
        val raw = """
            <p align="center">
              <img src="https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.1/LuzzyRi-2.4.1-hero.png" alt="LuzzyRi 2.4.1 &amp; More" width="100%">
            </p>

            # LuzzyRi 2.4.1

            **Bold** and <em>em</em>.

            | 项目 | 内容 |
            | --- | --- |
            | 版本 | 2.4.1 |

            ```markdown
            ![代码中的图片不应被拆段](https://example.com/a.png)
            ```

            <script>alert('x')</script>
        """.trimIndent()

        val markdown = ReleaseNotesFormatter.toMarkdown(raw)
        assertTrue(
            markdown.contains(
                "![LuzzyRi 2.4.1 & More](https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.1/LuzzyRi-2.4.1-hero.png)",
            ),
        )
        assertTrue(markdown.contains("# LuzzyRi 2.4.1"))
        assertTrue(markdown.contains("**Bold** and *em*."))
        assertTrue(markdown.contains("| 版本 | 2.4.1 |"))
        assertFalse(markdown.contains("<script"))
        assertFalse(markdown.contains("alert('x')"))

        val segments = ReleaseNotesFormatter.splitSegments(markdown)
        assertTrue(segments.first() is ReleaseNotesFormatter.Segment.Image)
        assertEquals(
            "LuzzyRi 2.4.1 & More",
            (segments.first() as ReleaseNotesFormatter.Segment.Image).alt,
        )
        assertTrue(segments.none {
            it is ReleaseNotesFormatter.Segment.Image && it.url.contains("example.com")
        })
        val markdownSegments = segments.filterIsInstance<ReleaseNotesFormatter.Segment.Markdown>()
        assertTrue(markdownSegments.any { it.content.contains("![代码中的图片不应被拆段]") })
    }

    @Test
    fun `release note image candidates rotate through mirrors then fall back to github`() {
        val raw =
            "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.1/LuzzyRi-2.4.1-hero.png"
        val candidates = UpdateUrlPolicy.releaseNoteImageCandidates(raw)
        assertEquals(UpdateUrlPolicy.MIRROR_PREFIXES.size + 1, candidates.size)
        assertTrue(candidates.first().startsWith(UpdateUrlPolicy.MIRROR_PREFIXES.first()))
        assertEquals(raw, candidates.last())
        assertTrue(
            UpdateUrlPolicy.releaseNoteImageCandidates(
                "https://github.com/other/repo/releases/download/v1/hero.png",
            ).isEmpty(),
        )
        assertTrue(
            UpdateUrlPolicy.releaseNoteImageCandidates("https://example.com/hero.png").isEmpty(),
        )
    }

    private fun releaseFetch(version: String, versionCode: Int): ReleaseFetch {
        val tag = "v$version"
        val assetName = "LuzzyRi-$version-c$versionCode.apk"
        return ReleaseFetch(
            releases = listOf(
                GitHubRelease(
                    tagName = tag,
                    name = tag,
                    body = "notes",
                    publishedAt = "2026-12-21T00:00:00Z",
                    assets = listOf(
                        GitHubReleaseAsset(
                            name = assetName,
                            browserDownloadUrl =
                                "https://github.com/LuzzyMeow/LuzzyRi/releases/download/$tag/$assetName",
                            size = 1024L,
                        )
                    ),
                )
            ),
            source = "gh-proxy.com",
            sourceUrl = "https://gh-proxy.com/https://api.github.com/repos/LuzzyMeow/LuzzyRi/releases?per_page=10",
        )
    }
}

private class MemoryUpdateStore : UpdateKeyValueStore {
    val values = mutableMapOf<String, String>()

    override fun get(key: String): String? = values[key]

    override fun put(key: String, value: String) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}
