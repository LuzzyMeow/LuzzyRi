package me.rerere.rikkahub.utils.update

import me.rerere.rikkahub.utils.AppUpdate
import me.rerere.rikkahub.utils.GitHubReleaseAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
