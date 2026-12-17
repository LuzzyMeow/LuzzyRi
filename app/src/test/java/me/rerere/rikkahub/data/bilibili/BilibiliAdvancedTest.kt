package me.rerere.rikkahub.data.bilibili

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliAdvancedTest {
    @Test
    fun `url page query selects the requested part`() = runBlocking {
        val repository = repository(AdvancedFakeHttp())

        val result = repository.loadVideoDetails(
            url = "https://www.bilibili.com/video/BV1xx411c7mD?p=2",
            includeSubtitles = false,
            includeComments = false,
        )

        assertEquals(2, result.video.selectedPage)
        assertEquals(279787L, result.video.cid)
        assertEquals(2, result.requestedPage)
    }

    @Test
    fun `video with more than two hundred pages can select high page`() = runBlocking {
        val repository = repository(AdvancedFakeHttp(pageCount = 205))

        val result = repository.loadVideoDetails(
            url = "BV1xx411c7mD",
            page = 205,
            includeSubtitles = false,
            includeComments = false,
        )

        assertEquals(205, result.video.pageCount)
        assertEquals(205, result.video.pages.size)
        assertEquals(205, result.video.selectedPage)
    }

    @Test
    fun `keyword filtered comments report filtered totals and raw pagination separately`() = runBlocking {
        val repository = repository(AdvancedFakeHttp(rootCount = 4))

        val result = repository.loadComments(
            url = "BV1xx411c7mD",
            page = 1,
            pageSize = 2,
            keyword = "apple",
        )

        assertEquals(1, result.items.size)
        assertEquals(1, result.total)
        assertFalse(result.hasMore)
        assertTrue(result.sourceHasMore)
        assertNull(result.sourceTotal)
        assertEquals("current_page", result.filterScope)
    }

    @Test
    fun `missing requested subtitle language uses language not found state with tracks`() = runBlocking {
        val repository = repository(AdvancedFakeHttp(subtitleTracks = listOf("zh-Hans", "en-US")))

        val result = repository.loadSubtitle("BV1xx411c7mD", language = "fr")

        assertEquals(BilibiliSubtitleState.LANGUAGE_NOT_FOUND, result.subtitleState)
        assertNull(result.subtitle)
        assertEquals(2, result.subtitleTracks.size)
        assertTrue(result.subtitleReason.orEmpty().contains("未找到匹配"))
    }

    @Test
    fun `html error page is not reported as successful empty danmaku`() = runBlocking {
        val repository = repository(AdvancedFakeHttp(danmakuBody = "<html>access denied</html>"))

        val result = repository.loadDanmaku("BV1xx411c7mD")

        assertEquals("READ_FAILED", result.state)
        assertTrue(result.reason.orEmpty().contains("XML"))
    }

    @Test
    fun `empty xml document is a valid empty danmaku snapshot`() = runBlocking {
        val repository = repository(
            AdvancedFakeHttp(danmakuBody = """<?xml version="1.0"?><i><chatid>1</chatid></i>"""),
        )

        val result = repository.loadDanmaku("BV1xx411c7mD")

        assertEquals("OK", result.state)
        assertEquals(0, result.returned)
    }

    @Test
    fun `fallback player response confirming empty result reports no track despite wbi failure`() = runBlocking {
        val repository = repository(AdvancedFakeHttp(failWbiPlayer = true))

        val result = repository.loadSubtitle("BV1xx411c7mD")

        assertEquals(BilibiliSubtitleState.NO_TRACK, result.subtitleState)
        assertTrue(result.subtitleReason.orEmpty().contains("确认视频无字幕"))
    }

    @Test
    fun `danmaku cancellation is propagated instead of converted to read failed`() = runBlocking {
        val repository = repository(
            AdvancedFakeHttp(danmakuFailure = CancellationException("cancelled by user")),
        )

        val thrown = try {
            repository.loadDanmaku("BV1xx411c7mD")
            null
        } catch (error: CancellationException) {
            error
        }

        assertTrue(thrown is CancellationException)
    }

    private fun repository(http: BilibiliHttp) = BilibiliRepository(
        http = http,
        wbi = BilibiliWbi(nowSeconds = { 1_700_000_000 }),
        cookies = AdvancedCookieStore(),
    )
}

private class AdvancedCookieStore : BilibiliCookieStore {
    override suspend fun cookieHeader(): String = "SESSDATA=session"

    override suspend fun snapshot(): BilibiliCookieSnapshot =
        BilibiliCookieSnapshot("SESSDATA=session", hasSession = true)

    override suspend fun flush() = Unit

    override suspend fun clearAuthCookies() = Unit
}

private class AdvancedFakeHttp(
    private val pageCount: Int = 2,
    private val rootCount: Int = 4,
    private val subtitleTracks: List<String> = emptyList(),
    private val danmakuBody: String = "<i><d p=\"1,1,25,16777215,0,0,user,1\">测试弹幕</d></i>",
    private val failWbiPlayer: Boolean = false,
    private val danmakuFailure: Throwable? = null,
) : BilibiliHttp {
    override suspend fun getJson(
        url: String,
        params: Map<String, String>,
        cookie: String,
    ): JsonObject {
        val body = when {
            url.endsWith("/nav") -> """
                {"code":0,"data":{"isLogin":true,"uname":"tester","mid":1,"wbi_img":{
                "img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
                "sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}
            """.trimIndent()
            url.contains("/x/web-interface/wbi/view") -> viewBody()
            url.contains("/x/player/wbi/v2") && failWbiPlayer -> error("wbi player unavailable")
            url.contains("/x/player/wbi/v2") || url.contains("/x/player/v2") -> subtitleBody()
            url.contains("/x/v2/reply/wbi/main") || url.endsWith("/x/v2/reply") -> commentsBody()
            url.contains("/x/v2/reply/reply") -> """{"code":0,"data":{"replies":[],"page":{"count":0}}}"""
            else -> error("unexpected URL: $url")
        }
        return Json.parseToJsonElement(body).jsonObject
    }

    override suspend fun getText(url: String, cookie: String): String {
        danmakuFailure?.let { throw it }
        return danmakuBody
    }

    private fun viewBody(): String {
        val pages = (1..pageCount).joinToString(",") { index ->
            """{"cid":${279785 + index},"page":$index,"part":"第${index}P","duration":60}"""
        }
        return """
            {"code":0,"data":{"bvid":"BV1xx411c7mD","aid":170001,"cid":279786,"title":"测试视频",
            "desc":"简介","duration":123,"owner":{"name":"UP","mid":42},"stat":{"view":1000,"like":100,"reply":20},
            "pages":[$pages]}}
        """.trimIndent()
    }

    private fun subtitleBody(): String {
        val tracks = subtitleTracks.joinToString(",") { language ->
            """{"lan":"$language","lan_doc":"字幕 $language","subtitle_url":"https://aisubtitle.hdslb.com/subtitle.json"}"""
        }
        return """{"code":0,"data":{"subtitle":{"need_login_subtitle":false,"subtitles":[$tracks]}}}"""
    }

    private fun commentsBody(): String {
        val roots = (1..rootCount).joinToString(",") { index ->
            val message = if (index == 1) "Apple review" else "Banana review $index"
            """{"rpid":$index,"rpid_str":"$index","like":$index,"rcount":0,
            "member":{"uname":"user-$index"},"content":{"message":"$message"}}"""
        }
        return """{"code":0,"data":{"top_replies":[],"replies":[$roots]}}"""
    }
}
