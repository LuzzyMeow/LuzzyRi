package me.rerere.rikkahub.data.bilibili

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliRepositoryDynamicTest {

    private fun repository(http: BilibiliHttp) = BilibiliRepository(
        http = http,
        wbi = BilibiliWbi(nowSeconds = { 1_700_000_000 }),
        cookies = DynamicFakeCookieStore(),
        now = { java.time.Instant.parse("2026-12-17T00:00:00Z") },
    )

    @Test
    fun `loads forward dynamic with capped images in order and comments`() = runBlocking {
        val http = DynamicFakeHttp(
            detailById = mapOf("1146955756390580230" to BilibiliDynamicParsingTest.FORWARD_DYNAMIC_JSON),
            commentsByOid = mapOf("1146955756390580230" to BilibiliDynamicParsingTest.COMMENTS_JSON),
        )
        val saved = mutableListOf<Triple<String, String, Int>>()
        val result = repository(http).loadDynamic(
            input = "https://t.bilibili.com/1146955756390580230",
            includeImages = true,
            maxImages = 1,
            includeComments = true,
            commentsPage = 1,
            commentsPageSize = 20,
            commentsSort = "hot",
        ) { fileName, mimeType, bytes ->
            saved += Triple(fileName, mimeType, bytes.size)
            "file:///saved/$fileName"
        }
        assertEquals("OK", result.state)
        assertEquals("dynamic", result.resolvedKind)
        assertEquals("https://t.bilibili.com/1146955756390580230", result.resolvedUrl)
        assertTrue(result.untrustedContent)
        assertTrue(result.readOnly)
        assertEquals(2, result.images.size)
        assertEquals(listOf(1, 2), result.images.map { it.index })
        assertTrue(result.images[0].included)
        assertEquals("file:///saved/bilibili_dynamic_1146955756390580230_1.jpg", result.images[0].localPath)
        assertEquals("bilibili_dynamic_1146955756390580230_1.jpg", result.images[0].localFileName)
        assertEquals("image/jpeg", result.images[0].mimeType)
        assertFalse(result.images[1].included)
        assertNull(result.images[1].localPath)
        assertTrue(result.warnings.any { it.contains("配图共 2 张") })
        assertEquals(1, saved.size)
        assertEquals("bilibili_dynamic_1146955756390580230_1.jpg", saved.single().first)
        assertEquals(listOf("https://i0.hdslb.com/bfs/a.jpg"), http.byteRequests)
        // The nested post image list reflects the downloaded metadata too.
        val forwardedImage = result.post!!.forwardedFrom!!.images.first()
        assertEquals(result.images.first().localPath, forwardedImage.localPath)
        assertNotNull(result.comments)
        assertEquals("OK", result.comments!!.state)
        assertEquals(1956, result.comments!!.total)
        assertEquals(1, result.comments!!.items.size)
        assertEquals(17, result.commentType)
        assertEquals("1146955756390580230", result.commentOid)
    }

    @Test
    fun `resolves b23 short link before reading dynamic`() = runBlocking {
        val http = DynamicFakeHttp(
            detailById = mapOf("1146955756390580230" to BilibiliDynamicParsingTest.FORWARD_DYNAMIC_JSON),
            redirects = mapOf(
                "https://b23.tv/test" to "https://t.bilibili.com/1146955756390580230"
            ),
        )
        val result = repository(http).loadDynamic("https://b23.tv/test")
        assertEquals("OK", result.state)
        assertEquals("https://t.bilibili.com/1146955756390580230", result.resolvedUrl)
        assertEquals("1146955756390580230", result.post!!.id)
        assertEquals("dynamic", result.resolvedKind)
    }

    @Test
    fun `falls back to opus page when dynamic API has no text`() = runBlocking {
        val http = DynamicFakeHttp(
            detailById = mapOf("740328817300602960" to """{"code":0,"data":{"item":{"id_str":"740328817300602960","type":"DYNAMIC_TYPE_DRAW","modules":{"module_author":{"name":"德煌重工","mid":29537178},"module_dynamic":{"desc":null,"major":{"type":"MAJOR_TYPE_DRAW","draw":{"items":[{"src":"http://i0.hdslb.com/bfs/a.png","width":"1200","height":"1200"}]}}}}}}}"""),
            opusById = mapOf("740328817300602960" to BilibiliDynamicParsingTest.OPUS_HTML),
        )
        val result = repository(http).loadDynamic("https://www.bilibili.com/opus/740328817300602960")
        assertEquals("OK", result.state)
        assertEquals("opus", result.resolvedKind)
        assertEquals("测试专栏标题", result.post!!.title)
        assertTrue(result.post!!.text.contains("第一段"))
        assertEquals("图注A", result.post!!.images.single().caption)
        assertTrue(http.requests.any { it.endsWith("/x/polymer/web-dynamic/v1/detail") })
        assertTrue(http.requests.any { it.contains("/opus/740328817300602960") })
    }

    @Test
    fun `loads article view response and preserves comment target`() = runBlocking {
        val http = DynamicFakeHttp(
            articleByCv = mapOf("53834065" to BilibiliDynamicParsingTest.ARTICLE_VIEW_JSON),
        )
        val result = repository(http).loadDynamic("https://www.bilibili.com/read/cv53834065/")
        assertEquals("OK", result.state)
        assertEquals("article", result.resolvedKind)
        assertEquals("7.3卡池抽卡建议", result.post!!.title)
        assertEquals("正文一段", result.post!!.text)
        assertEquals(2, result.images.size)
        assertEquals(17, result.commentType)
        assertEquals("1268714097789108241", result.commentOid)
    }

    @Test
    fun `thin article view falls back through read redirect to opus html`() = runBlocking {
        val http = DynamicFakeHttp(
            articleByCv = mapOf(
                "20549907" to """{"code":0,"data":{"title":"旧专栏","summary":"短摘要","content":""}}"""
            ),
            redirects = mapOf(
                "https://www.bilibili.com/read/cv20549907/" to "https://www.bilibili.com/opus/740328817300602960"
            ),
            opusById = mapOf("740328817300602960" to BilibiliDynamicParsingTest.OPUS_HTML),
        )
        val result = repository(http).loadDynamic("https://www.bilibili.com/read/cv20549907/")
        assertEquals("OK", result.state)
        assertEquals("https://www.bilibili.com/opus/740328817300602960", result.resolvedUrl)
        assertEquals("测试专栏标题", result.post!!.title)
        assertEquals("740328817300602960", result.post!!.id)
    }

    @Test
    fun `image download failure is recorded without a blank local path`() = runBlocking {
        val http = DynamicFakeHttp(
            detailById = mapOf("1146955756390580230" to BilibiliDynamicParsingTest.FORWARD_DYNAMIC_JSON),
            failBytes = setOf("https://i0.hdslb.com/bfs/a.jpg"),
        )
        val result = repository(http).loadDynamic(
            input = "https://t.bilibili.com/1146955756390580230",
            includeImages = true,
            maxImages = 2,
        ) { fileName, _, _ -> "file:///saved/$fileName" }
        assertEquals("OK", result.state)
        assertFalse(result.images[0].included)
        assertNull(result.images[0].localPath)
        assertNotNull(result.images[0].error)
        assertTrue(result.warnings.any { it.contains("配图下载失败") })
        assertTrue(result.images[1].included)
        assertEquals("file:///saved/bilibili_dynamic_1146955756390580230_2.jpg", result.images[1].localPath)
    }

    @Test
    fun `invalid dynamic input returns readable invalid argument state`() = runBlocking {
        val result = repository(DynamicFakeHttp()).loadDynamic("https://www.bilibili.com/video/BV1xx411c7mD")
        assertEquals("INVALID_ARGUMENT", result.state)
        assertTrue(result.reason.orEmpty().contains("视频链接"))
        assertNull(result.post)
    }
}

private class DynamicFakeCookieStore : BilibiliCookieStore {
    override suspend fun cookieHeader(): String = ""
    override suspend fun snapshot(): BilibiliCookieSnapshot = BilibiliCookieSnapshot("", false)
    override suspend fun flush() = Unit
    override suspend fun clearAuthCookies() = Unit
}

private class DynamicFakeHttp(
    private val detailById: Map<String, String> = emptyMap(),
    private val opusById: Map<String, String> = emptyMap(),
    private val articleByCv: Map<String, String> = emptyMap(),
    private val commentsByOid: Map<String, String> = emptyMap(),
    private val redirects: Map<String, String> = emptyMap(),
    private val failBytes: Set<String> = emptySet(),
) : BilibiliHttp {
    val requests = mutableListOf<String>()
    val byteRequests = mutableListOf<String>()

    override suspend fun getJson(url: String, params: Map<String, String>, cookie: String): JsonObject {
        requests += url
        val body = when {
            url.endsWith("/x/polymer/web-dynamic/v1/detail") ->
                detailById[params["id"]] ?: """{"code":-404,"message":"啥都木有"}"""
            url.endsWith("/x/article/view") ->
                articleByCv[params["id"]] ?: """{"code":-404,"message":"not found"}"""
            url.endsWith("/x/v2/reply") ->
                commentsByOid[params["oid"]] ?: """{"code":0,"data":{"page":{"count":0},"replies":[]}}"""
            else -> error("Unexpected JSON request: $url")
        }
        return Json.parseToJsonElement(body).jsonObject
    }

    override suspend fun getText(url: String, cookie: String): String {
        requests += url
        return when {
            url.startsWith("https://www.bilibili.com/opus/") -> {
                val id = url.substringAfterLast('/')
                opusById[id] ?: error("No opus html for $id")
            }
            else -> error("Unexpected text request: $url")
        }
    }

    override suspend fun resolveRedirect(url: String): String? = redirects[url]

    override suspend fun getBytes(url: String, maxBytes: Long, cookie: String): ByteArray {
        byteRequests += url
        if (url in failBytes) throw IOException("network down")
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
    }
}
