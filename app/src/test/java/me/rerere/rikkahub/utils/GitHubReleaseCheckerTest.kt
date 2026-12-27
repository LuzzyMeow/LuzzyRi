package me.rerere.rikkahub.utils

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * 用假 Interceptor 代替真实网络，验证 GitHub releases 的解析、版本提取、镜像轮换与回退。
 */
class GitHubReleaseCheckerTest {

    @Test
    fun `parses release fields and assets`() {
        val releases = GitHubReleaseChecker.parseReleases(
            releasesJson(
                release(
                    tag = "v2.0.6.8",
                    body = "更新说明",
                    publishedAt = "2024-05-01T10:00:00Z",
                    assets = arrayOf("LuzzyRi-1.0.47-debug.apk" to 85407316L),
                )
            )
        )

        assertEquals(1, releases.size)
        val release = releases.first()
        assertEquals("v2.0.6.8", release.tagName)
        assertEquals("更新说明", release.body)
        assertEquals("2024-05-01T10:00:00Z", release.publishedAt)
        assertEquals(1, release.assets.size)
        assertEquals("LuzzyRi-1.0.47-debug.apk", release.assets.first().name)
        assertEquals(85407316L, release.assets.first().size)
        assertTrue(
            release.assets.first().browserDownloadUrl
                .endsWith("/releases/download/v2.0.6.8/LuzzyRi-1.0.47-debug.apk")
        )
    }

    @Test
    fun `ignores unknown keys and missing fields`() {
        val releases = GitHubReleaseChecker.parseReleases(
            """[{"id":1,"tag_name":"v9","extra":{"a":true},"assets":[]}]"""
        )

        assertEquals("v9", releases.single().tagName)
        assertEquals("", releases.single().body)
        assertTrue(releases.single().assets.isEmpty())
    }

    @Test
    fun `extracts app version from LuzzyRi asset name`() {
        assertEquals("1.0.47", GitHubReleaseChecker.extractAppVersion("LuzzyRi-1.0.47-debug.apk"))
        assertEquals("1.2.0", GitHubReleaseChecker.extractAppVersion("LuzzyRi-1.2.0-debug.apk"))
        assertNull(GitHubReleaseChecker.extractAppVersion("app-github-universal-debug.apk"))
        assertNull(GitHubReleaseChecker.extractAppVersion("LuzzyRi-release-debug.apk"))
        assertEquals("1.0.47", GitHubReleaseChecker.extractAppVersion("LuzzyRi-1.0.47.apk"))
        assertNull(GitHubReleaseChecker.extractAppVersion(""))
    }

    @Test
    fun `compares app version instead of release tag`() {
        // tag 是产品版本（v2.0.6.8），比 app 1.2.0 高，但资产版本 1.0.47 更低
        val releases = GitHubReleaseChecker.parseReleases(
            releasesJson(
                release("v2.0.6.8", assets = arrayOf("LuzzyRi-1.0.47-debug.apk" to 100L)),
            )
        )

        assertNull(GitHubReleaseChecker.findLatestAppUpdate(releases, "1.2.0"))
    }

    @Test
    fun `picks the highest asset version across releases`() {
        val releases = GitHubReleaseChecker.parseReleases(
            releasesJson(
                release("v2.0.6.8", assets = arrayOf("LuzzyRi-1.0.47-debug.apk" to 100L)),
                release("v2.0.9.0", assets = arrayOf("LuzzyRi-1.1.28-debug.apk" to 200L)),
                release("v2.1.0.0", assets = arrayOf("LuzzyRi-1.0.9-debug.apk" to 300L)),
            )
        )

        val update = GitHubReleaseChecker.findLatestAppUpdate(releases, "1.0.47")

        assertEquals("1.1.28", update?.version)
        assertEquals("LuzzyRi-1.1.28-debug.apk", update?.asset?.name)
        assertEquals(200L, update?.asset?.size)
    }

    @Test
    fun `no update when latest is equal or lower`() {
        val releases = GitHubReleaseChecker.parseReleases(
            releasesJson(
                release("v2.0.6.8", assets = arrayOf("LuzzyRi-1.2.0-debug.apk" to 100L)),
            )
        )

        assertNull(GitHubReleaseChecker.findLatestAppUpdate(releases, "1.2.0"))
        assertNull(GitHubReleaseChecker.findLatestAppUpdate(releases, "1.3.0"))
        assertNull(GitHubReleaseChecker.findLatestAppUpdate(emptyList(), "1.0.0"))
    }

    @Test
    fun `skips drafts, verification prereleases and releases without LuzzyRi assets`() {
        val releases = GitHubReleaseChecker.parseReleases(
            releasesJson(
                release("v2.1.0.0", assets = arrayOf("app-github-universal-debug.apk" to 100L)),
                release("v2.6.2-verify", prerelease = true, assets = arrayOf("LuzzyRi-2.6.2.apk" to 100L)),
                release("v2.2.0.0", draft = true, assets = arrayOf("LuzzyRi-9.9.9-debug.apk" to 100L)),
                release("v2.3.0.0", assets = arrayOf("LuzzyRi-1.2.1-debug.apk" to 100L)),
            )
        )

        assertEquals("1.2.1", GitHubReleaseChecker.findLatestAppUpdate(releases, "1.2.0")?.version)
    }

    @Test
    fun `mirror rotation starts at gh-proxy and falls back to direct api`() {
        val urls = GitHubReleaseChecker.releaseApiUrls()

        assertEquals(6, urls.size)
        assertEquals("https://gh-proxy.com/${GitHubReleaseChecker.RELEASES_API_URL}", urls.first())
        assertEquals("https://hk.gh-proxy.com/${GitHubReleaseChecker.RELEASES_API_URL}", urls[1])
        assertEquals("https://ghfast.top/${GitHubReleaseChecker.RELEASES_API_URL}", urls[2])
        assertEquals("https://ghproxy.net/${GitHubReleaseChecker.RELEASES_API_URL}", urls[3])
        assertEquals("https://gh.llkk.cc/${GitHubReleaseChecker.RELEASES_API_URL}", urls[4])
        assertEquals(GitHubReleaseChecker.RELEASES_API_URL, urls.last())
    }

    @Test
    fun `rotation offset changes the starting mirror but keeps direct api last`() {
        val urls = GitHubReleaseChecker.releaseApiUrls(2)

        assertEquals("https://ghfast.top/${GitHubReleaseChecker.RELEASES_API_URL}", urls.first())
        assertEquals(GitHubReleaseChecker.RELEASES_API_URL, urls.last())
        assertEquals(6, urls.size)
    }

    @Test
    fun `download urls mirror the github url and end with the direct url`() {
        val raw = "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.0.6.8/LuzzyRi-1.2.0-debug.apk"
        val urls = GitHubReleaseChecker.downloadUrls(raw)

        assertEquals("https://gh-proxy.com/$raw", urls.first())
        assertEquals(raw, urls.last())
        assertEquals(6, urls.size)
    }

    @Test
    fun `fetch falls back to the next mirror when the first fails`() = runBlocking {
        val requested = mutableListOf<String>()
        val body = releasesJson(
            release("v2.0.9.0", assets = arrayOf("LuzzyRi-1.2.0-debug.apk" to 100L))
        )
        val checker = GitHubReleaseChecker(
            fakeClient(requested) { url, _ ->
                if (url.startsWith("https://gh-proxy.com/")) 500 to "" else 200 to body
            }
        )

        val update = checker.latestAppUpdate("1.1.28")

        assertEquals("1.2.0", update?.version)
        assertTrue(requested.first().endsWith(GitHubReleaseChecker.RELEASES_API_URL))
        assertTrue(requested[0].startsWith("GET https://gh-proxy.com/"))
        assertTrue(requested[1].startsWith("GET https://hk.gh-proxy.com/"))
    }

    @Test
    fun `fetch falls back to direct api only when every mirror fails`() = runBlocking {
        val requested = mutableListOf<String>()
        val body = releasesJson(
            release("v2.0.9.0", assets = arrayOf("LuzzyRi-1.2.0-debug.apk" to 100L))
        )
        val checker = GitHubReleaseChecker(
            fakeClient(requested) { url, _ ->
                if (url == GitHubReleaseChecker.RELEASES_API_URL) 200 to body else 500 to ""
            }
        )

        val update = checker.latestAppUpdate("1.1.28")

        assertEquals("1.2.0", update?.version)
        assertEquals(6, requested.size)
        assertTrue(requested.all { it.startsWith("GET ") })
        assertEquals("GET ${GitHubReleaseChecker.RELEASES_API_URL}", requested.last())
    }

    @Test
    fun `fetch throws when every mirror and the direct api fail`() = runBlocking {
        val checker = GitHubReleaseChecker(fakeClient(mutableListOf()) { _, _ -> 502 to "" })

        val error = runCatching { checker.fetchReleases() }.exceptionOrNull()

        assertTrue(error is IOException)
    }

    @Test
    fun `download url uses the first mirror that answers with 200 or 302`() = runBlocking {
        val requested = mutableListOf<String>()
        val raw = "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.0.6.8/LuzzyRi-1.2.0-debug.apk"
        val checker = GitHubReleaseChecker(
            fakeClient(requested) { url, _ ->
                when {
                    url.startsWith("https://gh-proxy.com/") -> 503 to ""
                    url.startsWith("https://hk.gh-proxy.com/") -> 302 to ""
                    else -> 200 to ""
                }
            }
        )

        val resolved = checker.resolveDownloadUrl(raw)

        assertEquals("https://hk.gh-proxy.com/$raw", resolved)
        assertEquals("HEAD https://gh-proxy.com/$raw", requested.first())
        assertEquals("HEAD https://hk.gh-proxy.com/$raw", requested.last())
    }

    @Test
    fun `download url falls back to direct github when no mirror is available`() = runBlocking {
        val raw = "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.0.6.8/LuzzyRi-1.2.0-debug.apk"
        val checker = GitHubReleaseChecker(
            fakeClient(mutableListOf()) { url, _ ->
                if (url == raw) 200 to "" else 500 to ""
            }
        )

        assertEquals(raw, checker.resolveDownloadUrl(raw))
    }

    @Test
    fun `no update found leaves the dialog untriggered`() = runBlocking {
        val body = releasesJson(
            release("v2.0.6.8", assets = arrayOf("LuzzyRi-1.0.47-debug.apk" to 100L))
        )
        val checker = GitHubReleaseChecker(fakeClient(mutableListOf()) { _, _ -> 200 to body })

        assertNull(checker.latestAppUpdate("1.0.47"))
        assertNull(checker.latestAppUpdate("1.2.0"))
    }

    // region helpers

    private fun fakeClient(
        requests: MutableList<String>,
        respond: (url: String, method: String) -> Pair<Int, String>,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += "${request.method} $url"
            val (code, text) = respond(url, request.method)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake")
                .body(text.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    private fun releasesJson(vararg releases: String): String =
        releases.joinToString(prefix = "[", postfix = "]", separator = ",")

    private fun release(
        tag: String,
        body: String = "notes",
        publishedAt: String = "2024-05-01T10:00:00Z",
        draft: Boolean = false,
        prerelease: Boolean = false,
        assets: Array<Pair<String, Long>> = emptyArray(),
    ): String {
        val assetJson = assets.joinToString(separator = ",") { (name, size) ->
            """
            {
              "name": "$name",
              "browser_download_url": "https://github.com/LuzzyMeow/LuzzyRi/releases/download/$tag/$name",
              "size": $size
            }
            """.trimIndent()
        }
        return """
        {
          "tag_name": "$tag",
          "name": "$tag",
          "body": "$body",
          "published_at": "$publishedAt",
          "draft": $draft,
          "prerelease": $prerelease,
          "assets": [$assetJson]
        }
        """.trimIndent()
    }

    // endregion
}
