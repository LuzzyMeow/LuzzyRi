package me.rerere.rikkahub.utils.update

import me.rerere.rikkahub.utils.AppUpdate
import me.rerere.rikkahub.utils.GitHubReleaseAsset
import me.rerere.rikkahub.utils.GitHubRelease
import me.rerere.rikkahub.utils.ReleaseFetch
import me.rerere.rikkahub.utils.UpdateCheckRunner
import me.rerere.rikkahub.utils.UpdateCheckStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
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
    fun `cache requires same local version and unexpired ttl`() {
        val now = 1_700_000_000_000L
        val record = UpdateCacheRecord(
            localVersionName = "2.2.0",
            localVersionCode = 203,
            source = "github",
            candidate = AppUpdate(
                version = "2.3.0",
                publishedAt = "2026-12-19T00:00:00Z",
                changelog = "notes",
                asset = asset,
                versionCode = 204,
            ),
            fetchedAtEpochMillis = now - 1_000L,
        )
        assertTrue(
            UpdateCachePolicy.isValid(record, now, 6 * 60 * 60 * 1000L, "2.2.0", 203),
        )
        assertFalse(
            UpdateCachePolicy.isValid(record, now, 500L, "2.2.0", 203),
        )
        assertFalse(
            UpdateCachePolicy.isValid(record, now, 6 * 60 * 60 * 1000L, "2.2.1", 203),
        )
        val tampered = record.copy(
            candidate = record.candidate?.copy(
                asset = asset.copy(
                    browserDownloadUrl = "https://evil.example/LuzzyRi-2.3.0.apk",
                ),
            ),
        )
        assertFalse(
            UpdateCachePolicy.isValid(tampered, now, 6 * 60 * 60 * 1000L, "2.2.0", 203),
        )
    }

    @Test
    fun `cache never reuses a candidate that is not newer than local`() {
        val now = 1_700_000_000_000L
        val currentAsset = asset.copy(
            name = "LuzzyRi-2.4.0.apk",
            browserDownloadUrl =
                "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.0/LuzzyRi-2.4.0.apk",
        )
        val record = UpdateCacheRecord(
            localVersionName = "2.4.0",
            localVersionCode = 205,
            source = "gh-proxy.com",
            candidate = AppUpdate(
                version = "2.4.0",
                publishedAt = "2026-12-20T00:27:17Z",
                changelog = "old release",
                asset = currentAsset,
                versionCode = 205,
            ),
            fetchedAtEpochMillis = now - 1_000L,
        )
        val ttl = 6 * 60 * 60 * 1000L
        // 本地 2.4.0 读到“最新仍是 2.4.0”或更旧候选时，缓存必须失效以重新拉取。
        assertFalse(UpdateCachePolicy.isValid(record, now, ttl, "2.4.0", 205))
        assertFalse(
            UpdateCachePolicy.isValid(
                record.copy(localVersionName = "2.4.1", localVersionCode = 206),
                now,
                ttl,
                "2.4.1",
                206,
            )
        )
        assertTrue(
            UpdateCachePolicy.isValid(
                record.copy(localVersionName = "2.3.0", localVersionCode = 204),
                now,
                ttl,
                "2.3.0",
                204,
            )
        )
    }

    @Test
    fun `negative cache is removed and ignoring a version clears positive cache`() {
        val storage = object : UpdateKeyValueStore {
            val values = mutableMapOf<String, String>()
            override fun get(key: String): String? = values[key]
            override fun put(key: String, value: String) {
                values[key] = value
            }

            override fun remove(key: String) {
                values.remove(key)
            }
        }
        var now = 1_700_000_000_000L
        val store = UpdateStateStore(storage) { now }
        store.writeCache("2.4.0", 205, "gh-proxy.com", null)
        assertFalse(storage.values.containsKey(UpdateStateStore.KEY_CACHE))

        val newer = AppUpdate(
            version = "2.4.1",
            publishedAt = "2026-12-20T07:32:00Z",
            changelog = "new release",
            asset = asset.copy(
                name = "LuzzyRi-2.4.1.apk",
                browserDownloadUrl =
                    "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.4.1/LuzzyRi-2.4.1.apk",
            ),
            versionCode = 206,
        )
        store.writeCache("2.4.0", 205, "gh-proxy.com", newer)
        assertTrue(storage.values.containsKey(UpdateStateStore.KEY_CACHE))
        store.writeIgnored("2.4.1", 206)
        assertFalse(storage.values.containsKey(UpdateStateStore.KEY_CACHE))
        assertFalse(store.readIgnored() == null)
        now += 1L
    }

    @Test
    fun `valid cached candidate is reused without network`() = runBlocking {
        val storage = MemoryUpdateStore()
        val now = 1_700_000_000_000L
        val store = UpdateStateStore(storage) { now }
        store.writeCache("2.4.1", 206, "gh-proxy.com", appUpdate("2.5.0", 207))
        var fetches = 0
        val runner = UpdateCheckRunner(store) {
            fetches++
            releaseFetch("2.6.0", 208)
        }

        val result = runner.check("2.4.1", 206)

        assertEquals(UpdateCheckStatus.UPDATE_AVAILABLE, result.status)
        assertEquals("2.5.0", result.update?.version)
        assertEquals(0, fetches)
    }

    @Test
    fun `ignored cached candidate returns ignored without network or cache rewrite`() = runBlocking {
        val storage = MemoryUpdateStore()
        val now = 1_700_000_000_000L
        val store = UpdateStateStore(storage) { now }
        store.writeCache("2.4.1", 206, "gh-proxy.com", appUpdate("2.5.0", 207))
        store.writeIgnored("2.5.0", 207)
        // 模拟忽略记录存在、同时缓存仍命中仍有效候选（例如手动刷新后留下缓存）。
        store.writeCache("2.4.1", 206, "gh-proxy.com", appUpdate("2.5.0", 207))
        val cacheBefore = storage.values[UpdateStateStore.KEY_CACHE]
        assertNotNull(cacheBefore)
        var fetches = 0
        val runner = UpdateCheckRunner(store) {
            fetches++
            releaseFetch("2.6.0", 208)
        }

        val result = runner.check("2.4.1", 206)

        assertEquals(UpdateCheckStatus.IGNORED, result.status)
        assertFalse(result.hasUpdate)
        assertNull(result.update)
        assertEquals(0, fetches)
        assertEquals(cacheBefore, storage.values[UpdateStateStore.KEY_CACHE])
    }

    @Test
    fun `ignored candidate fetched by auto check is cached and suppresses next network check`() =
        runBlocking {
            val storage = MemoryUpdateStore()
            val now = 1_700_000_000_000L
            val store = UpdateStateStore(storage) { now }
            store.writeIgnored("2.5.0", 207)
            var fetches = 0
            val runner = UpdateCheckRunner(store) {
                fetches++
                releaseFetch("2.5.0", 207)
            }

            val first = runner.check("2.4.1", 206)
            assertEquals(UpdateCheckStatus.IGNORED, first.status)
            assertEquals(1, fetches)
            assertTrue(storage.values.containsKey(UpdateStateStore.KEY_CACHE))

            val second = runner.check("2.4.1", 206)
            assertEquals(UpdateCheckStatus.IGNORED, second.status)
            assertEquals(1, fetches)
        }

    @Test
    fun `manual forced refresh bypasses valid cache and ignored version`() = runBlocking {
        val storage = MemoryUpdateStore()
        val now = 1_700_000_000_000L
        val store = UpdateStateStore(storage) { now }
        store.writeCache("2.4.1", 206, "gh-proxy.com", appUpdate("2.5.0", 207))
        store.writeIgnored("2.5.0", 207)
        store.writeCache("2.4.1", 206, "gh-proxy.com", appUpdate("2.5.0", 207))
        var fetches = 0
        val runner = UpdateCheckRunner(store) {
            fetches++
            releaseFetch("2.6.0", 208)
        }

        val result = runner.check(
            currentVersion = "2.4.1",
            currentVersionCode = 206,
            forceRefresh = true,
            bypassIgnored = true,
        )

        assertEquals(UpdateCheckStatus.UPDATE_AVAILABLE, result.status)
        assertEquals("2.6.0", result.update?.version)
        assertEquals(1, fetches)
        assertTrue(storage.values.containsKey(UpdateStateStore.KEY_CACHE))

        // 手动检查连“忽略的就是最新版本”也要重新展示可用更新。
        store.writeIgnored("2.6.0", 208)
        var fetchForIgnoredLatest = 0
        val ignoredLatestRunner = UpdateCheckRunner(store) {
            fetchForIgnoredLatest++
            releaseFetch("2.6.0", 208)
        }
        val ignoredLatest = ignoredLatestRunner.check(
            currentVersion = "2.4.1",
            currentVersionCode = 206,
            forceRefresh = true,
            bypassIgnored = true,
        )
        assertEquals(UpdateCheckStatus.UPDATE_AVAILABLE, ignoredLatest.status)
        assertEquals("2.6.0", ignoredLatest.update?.version)
        assertEquals(1, fetchForIgnoredLatest)
    }

    @Test
    fun `runner distinguishes up to date failed missing package and play store`() = runBlocking {
        val storage = MemoryUpdateStore()
        val now = 1_700_000_000_000L

        val upToDate = UpdateCheckRunner(UpdateStateStore(storage) { now }) {
            releaseFetch("2.4.1", 206)
        }.check("2.4.1", 206)
        assertEquals(UpdateCheckStatus.UP_TO_DATE, upToDate.status)
        assertNull(upToDate.update)
        assertNull(upToDate.errorMessage)

        val failed = UpdateCheckRunner(UpdateStateStore(storage) { now }) {
            throw IllegalStateException("network down")
        }.check("2.4.1", 206)
        assertEquals(UpdateCheckStatus.CHECK_FAILED, failed.status)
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
        assertNull(noPackage.update)

        var playFetches = 0
        val play = UpdateCheckRunner(UpdateStateStore(storage) { now }) {
            playFetches++
            releaseFetch("2.6.0", 208)
        }.check(
            currentVersion = "2.4.1",
            currentVersionCode = 206,
            forceRefresh = true,
            bypassIgnored = true,
            isPlayStore = true,
        )
        assertEquals(UpdateCheckStatus.PLAY_STORE, play.status)
        assertEquals(0, playFetches)
    }

    @Test
    fun `missing or unusable cache is cleaned when no candidate is available`() = runBlocking {
        val storage = MemoryUpdateStore()
        val now = 1_700_000_000_000L
        val store = UpdateStateStore(storage) { now }
        storage.put(
            UpdateStateStore.KEY_CACHE,
            UpdateStateCodec.encodeCache(
                UpdateCacheRecord(
                    localVersionName = "2.4.1",
                    localVersionCode = 206,
                    source = "gh-proxy.com",
                    candidate = null,
                    fetchedAtEpochMillis = now - 1_000L,
                )
            ),
        )
        assertNull(store.readCache("2.4.1", 206))
        assertFalse(storage.values.containsKey(UpdateStateStore.KEY_CACHE))

        store.writeCache("2.4.1", 206, "gh-proxy.com", appUpdate("2.5.0", 207))
        assertTrue(storage.values.containsKey(UpdateStateStore.KEY_CACHE))
        val noPackage = UpdateCheckRunner(store) {
            ReleaseFetch(emptyList(), "github", "https://api.github.com/repos/LuzzyMeow/LuzzyRi/releases?per_page=10")
        }.check("2.4.1", 206, forceRefresh = true, bypassIgnored = true)
        assertEquals(UpdateCheckStatus.NO_PACKAGE, noPackage.status)
        assertFalse(storage.values.containsKey(UpdateStateStore.KEY_CACHE))

        store.writeCache("2.4.1", 206, "gh-proxy.com", appUpdate("2.5.0", 207))
        val older = UpdateCheckRunner(store) {
            releaseFetch("2.4.1", 206)
        }.check("2.4.1", 206, forceRefresh = true, bypassIgnored = true)
        assertEquals(UpdateCheckStatus.UP_TO_DATE, older.status)
        assertFalse(storage.values.containsKey(UpdateStateStore.KEY_CACHE))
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

    private fun appUpdate(version: String, versionCode: Int): AppUpdate {
        val tag = "v$version"
        val assetName = "LuzzyRi-$version-c$versionCode.apk"
        return AppUpdate(
            version = version,
            publishedAt = "2026-12-21T00:00:00Z",
            changelog = "notes",
            asset = GitHubReleaseAsset(
                name = assetName,
                browserDownloadUrl =
                    "https://github.com/LuzzyMeow/LuzzyRi/releases/download/$tag/$assetName",
                size = 1024L,
            ),
            versionCode = versionCode,
            source = "gh-proxy.com",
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
