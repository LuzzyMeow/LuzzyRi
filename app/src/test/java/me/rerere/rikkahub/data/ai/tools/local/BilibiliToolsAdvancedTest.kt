package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.bilibili.BilibiliComment
import me.rerere.rikkahub.data.bilibili.BilibiliCommentsResult
import me.rerere.rikkahub.data.bilibili.BilibiliDanmakuResult
import me.rerere.rikkahub.data.bilibili.BilibiliDataSource
import me.rerere.rikkahub.data.bilibili.BilibiliLoginState
import me.rerere.rikkahub.data.bilibili.BilibiliSearchResult
import me.rerere.rikkahub.data.bilibili.BilibiliSubtitle
import me.rerere.rikkahub.data.bilibili.BilibiliSubtitleSegment
import me.rerere.rikkahub.data.bilibili.BilibiliSubtitleState
import me.rerere.rikkahub.data.bilibili.BilibiliVideo
import me.rerere.rikkahub.data.bilibili.BilibiliVideoBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliToolsAdvancedTest {
    @Test
    fun `subtitle max chars trims segments and derived exports even when text is short`() = runBlocking {
        val segments = (0 until 100).map { index ->
            BilibiliSubtitleSegment(
                startSeconds = index.toDouble(),
                endSeconds = index + 1.0,
                content = "字".repeat(1000),
            )
        }
        val subtitle = BilibiliSubtitle(
            language = "ai-zh",
            label = "中文",
            text = "short",
            segments = segments,
            srt = segments.toSrtForTest(),
            vtt = segments.toVttForTest(),
            lineCount = segments.size,
            truncated = false,
        )
        val source = FakeSource(
            bundle = baseBundle().copy(
                subtitle = subtitle,
                subtitleState = BilibiliSubtitleState.AVAILABLE,
            ),
        )
        val tool = buildBilibiliTools(source).single { it.name == "bilibili_subtitle_get" }

        val result = tool.execute(
            buildJsonObject {
                put("url", "BV1xx411c7mD")
                put("max_chars", 500)
            },
        ).textJson()

        val returned = result.getValue("subtitle").jsonObject
        val text = returned.getValue("text").jsonPrimitive.content
        val returnedSegments = returned.getValue("segments").jsonArray
        val contentChars = returnedSegments.sumOf { it.jsonObject.getValue("content").jsonPrimitive.content.length }
        assertTrue(text.length <= 500)
        assertTrue(contentChars <= 500)
        assertTrue(returned.getValue("srt").jsonPrimitive.content.length < 5_000)
        assertTrue(returned.getValue("vtt").jsonPrimitive.content.length < 5_000)
        assertTrue(returned.getValue("truncated").jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `fields projection retains snapshot time and untrusted markers`() = runBlocking {
        val source = FakeSource(
            searchResult = BilibiliSearchResult(
                query = "q",
                type = "video",
                page = 1,
                pageSize = 20,
                total = 0,
                items = emptyList(),
                fetchedAt = "2026-12-17T00:00:00Z",
            ),
        )
        val tool = buildBilibiliTools(source).single { it.name == "bilibili_search" }

        val result = tool.execute(
            buildJsonObject {
                put("query", "q")
                put("fields", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("query")) })
            },
        ).textJson()

        assertEquals("q", result.getValue("query").jsonPrimitive.content)
        assertEquals("2026-12-17T00:00:00Z", result.getValue("fetchedAt").jsonPrimitive.content)
        assertTrue(result.getValue("untrustedContent").jsonPrimitive.content.toBoolean())
        assertFalse(result.containsKey("items"))
    }

    @Test
    fun `invalid page returns invalid argument instead of silently using first page`() = runBlocking {
        val tool = buildBilibiliTools(FakeSource()).single { it.name == "bilibili_video_get" }

        val result = tool.execute(
            buildJsonObject {
                put("url", "BV1xx411c7mD")
                put("page", 0)
            },
        ).textJson()

        assertEquals("INVALID_ARGUMENT", result.getValue("state").jsonPrimitive.content)
        assertTrue(result.getValue("reason").jsonPrimitive.content.contains("page"))
    }

    @Test
    fun `comment character limit includes truncation suffix`() = runBlocking {
        val source = FakeSource(
            commentsResult = BilibiliCommentsResult(
                videoId = "BV1xx411c7mD",
                sort = "hot",
                page = 1,
                pageSize = 20,
                items = listOf(
                    BilibiliComment(
                        id = "1",
                        user = "u",
                        like = 1,
                        message = "a".repeat(200),
                        replyCount = 0,
                        replies = emptyList(),
                    ),
                ),
                fetchedAt = "2026-12-17T00:00:00Z",
            ),
        )
        val tool = buildBilibiliTools(source).single { it.name == "bilibili_comments_get" }

        val result = tool.execute(
            buildJsonObject {
                put("url", "BV1xx411c7mD")
                put("max_comment_chars", 50)
            },
        ).textJson()

        val message = result.getValue("items").jsonArray.single().jsonObject.getValue("message").jsonPrimitive.content
        assertEquals(50, message.length)
        assertTrue(message.endsWith("…[truncated]"))
    }

    @Test
    fun `reversed danmaku time range is invalid argument`() = runBlocking {
        val tool = buildBilibiliTools(FakeSource()).single { it.name == "bilibili_danmaku_get" }

        val result = tool.execute(
            buildJsonObject {
                put("url", "BV1xx411c7mD")
                put("from_seconds", 10)
                put("to_seconds", 5)
            },
        ).textJson()

        assertEquals("INVALID_ARGUMENT", result.getValue("state").jsonPrimitive.content)
    }

    private fun List<UIMessagePart>.textJson(): JsonObject =
        Json.parseToJsonElement(filterIsInstance<UIMessagePart.Text>().single().text).jsonObject

    private fun baseBundle() = BilibiliVideoBundle(
        video = BilibiliVideo(
            bvid = "BV1xx411c7mD",
            aid = 170001,
            cid = 279786,
            title = "测试视频",
            description = "简介",
            durationSeconds = 60,
            ownerName = "UP",
            ownerMid = 1,
            viewCount = 1,
            likeCount = 1,
            replyCount = 0,
            pageCount = 1,
            canonicalUrl = "https://www.bilibili.com/video/BV1xx411c7mD",
        ),
        subtitleState = BilibiliSubtitleState.NOT_REQUESTED,
        fetchedAt = "2026-12-17T00:00:00Z",
    )
}

private class FakeSource(
    private val bundle: BilibiliVideoBundle = baseBundleForTest(),
    private val searchResult: BilibiliSearchResult = BilibiliSearchResult(
        query = "",
        type = "video",
        page = 1,
        pageSize = 20,
        total = 0,
        items = emptyList(),
        fetchedAt = "2026-12-17T00:00:00Z",
    ),
    private val commentsResult: BilibiliCommentsResult = BilibiliCommentsResult(
        videoId = "BV1xx411c7mD",
        sort = "hot",
        page = 1,
        pageSize = 20,
        fetchedAt = "2026-12-17T00:00:00Z",
    ),
    private val danmakuResult: BilibiliDanmakuResult = BilibiliDanmakuResult(
        videoId = "BV1xx411c7mD",
        cid = 279786,
        page = 1,
        fetchedAt = "2026-12-17T00:00:00Z",
    ),
) : BilibiliDataSource {
    override suspend fun loadVideo(
        url: String,
        includeSubtitles: Boolean,
        includeComments: Boolean,
    ): BilibiliVideoBundle = bundle

    override suspend fun loadVideoDetails(
        url: String,
        page: Int?,
        subtitleLanguage: String?,
        includeSubtitles: Boolean,
        includeComments: Boolean,
        includePlayback: Boolean,
    ): BilibiliVideoBundle = bundle

    override suspend fun loadSubtitle(url: String, page: Int?, language: String?): BilibiliVideoBundle = bundle

    override suspend fun search(
        query: String,
        type: String,
        page: Int,
        pageSize: Int,
        order: String?,
        duration: String?,
    ): BilibiliSearchResult = searchResult.copy(query = query, type = type, page = page, pageSize = pageSize)

    override suspend fun loadComments(
        url: String,
        page: Int,
        pageSize: Int,
        sort: String,
        keyword: String?,
        rootCommentId: String?,
        repliesPage: Int,
        repliesPageSize: Int,
        repliesPerRoot: Int,
    ): BilibiliCommentsResult = commentsResult

    override suspend fun loadDanmaku(
        url: String,
        page: Int?,
        fromSeconds: Double?,
        toSeconds: Double?,
        keyword: String?,
        limit: Int,
    ): BilibiliDanmakuResult = danmakuResult

    override suspend fun loginState(): BilibiliLoginState = BilibiliLoginState(false)

    override suspend fun flushCookies() = Unit

    override suspend fun logout() = Unit
}

private fun baseBundleForTest() = BilibiliVideoBundle(
    video = BilibiliVideo(
        bvid = "BV1xx411c7mD",
        aid = 170001,
        cid = 279786,
        title = "测试视频",
        description = "简介",
        durationSeconds = 60,
        ownerName = "UP",
        ownerMid = 1,
        viewCount = 1,
        likeCount = 1,
        replyCount = 0,
        pageCount = 1,
        canonicalUrl = "https://www.bilibili.com/video/BV1xx411c7mD",
    ),
    subtitleState = BilibiliSubtitleState.NOT_REQUESTED,
    fetchedAt = "2026-12-17T00:00:00Z",
)

private fun List<BilibiliSubtitleSegment>.toSrtForTest(): String =
    joinToString("") { "${it.startSeconds} --> ${it.endSeconds}\n${it.content}\n\n" }

private fun List<BilibiliSubtitleSegment>.toVttForTest(): String =
    "WEBVTT\n\n" + joinToString("") { "${it.startSeconds} --> ${it.endSeconds}\n${it.content}\n\n" }
