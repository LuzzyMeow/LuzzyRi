package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.bilibili.BilibiliDataSource
import me.rerere.rikkahub.data.bilibili.BilibiliDynamicBundle
import me.rerere.rikkahub.data.bilibili.BilibiliDynamicImage
import me.rerere.rikkahub.data.bilibili.BilibiliDynamicPost
import me.rerere.rikkahub.data.bilibili.BilibiliLoginState
import me.rerere.rikkahub.data.bilibili.BilibiliVideoBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliDynamicToolTest {

    @Test
    fun `bilibili_dynamic_get is registered and requires url`() {
        val tool = buildBilibiliTools(FakeDynamicSource()).single { it.name == "bilibili_dynamic_get" }
        val schema = tool.parameters() as InputSchema.Obj
        assertEquals(listOf("url"), schema.required)
        assertTrue(schema.properties.containsKey("include_images"))
        assertTrue(schema.properties.containsKey("include_comments"))
        assertTrue(schema.properties.containsKey("max_image_edge"))
    }

    @Test
    fun `returns bundled json and ordered image parts with metadata`() = runBlocking {
        val source = FakeDynamicSource(bundleWithImages())
        val tool = buildBilibiliTools(source).single { it.name == "bilibili_dynamic_get" }
        val parts = tool.execute(
            buildJsonObject {
                put("url", "https://t.bilibili.com/d1")
                put("include_images", true)
                put("max_images", 3)
                put("max_image_edge", 1024)
                put("include_comments", true)
                put("comments_sort", "time")
            }
        )
        val text = parts.filterIsInstance<UIMessagePart.Text>().single().text
        val json = Json.parseToJsonElement(text).jsonObject
        assertEquals("d1", json["post"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(3, json["images"]!!.jsonArray.size)
        assertEquals("1", json["images"]!!.jsonArray[0].jsonObject["index"]!!.jsonPrimitive.content)
        assertEquals("3", json["images"]!!.jsonArray[2].jsonObject["index"]!!.jsonPrimitive.content)
        assertTrue(json["untrusted_content"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(json["read_only"]!!.jsonPrimitive.content.toBoolean())
        assertNotNull(json["snapshot_at"])
        assertEquals(true, source.lastIncludeImages)
        assertEquals(3, source.lastMaxImages)
        assertEquals(1024, source.lastMaxImageEdge)
        assertEquals(true, source.lastIncludeComments)
        assertEquals("time", source.lastCommentsSort)

        val images = parts.filterIsInstance<UIMessagePart.Image>()
        assertEquals(2, images.size)
        assertEquals("file:///saved/a.jpg", images[0].url)
        assertEquals("file:///saved/c.jpg", images[1].url)
        assertEquals("1", images[0].metadata!!["index"]!!.jsonPrimitive.content)
        assertEquals("a.jpg", images[0].metadata!!["file_name"]!!.jsonPrimitive.content)
        assertEquals("B站动态配图 1：图注1", images[0].metadata!!["alt"]!!.jsonPrimitive.content)
        assertEquals("3", images[1].metadata!!["index"]!!.jsonPrimitive.content)
        assertEquals("主图", images[1].metadata!!["caption"]!!.jsonPrimitive.content)
    }

    @Test
    fun `without include_images only metadata is returned`() = runBlocking {
        val source = FakeDynamicSource(bundleWithImages())
        val tool = buildBilibiliTools(source).single { it.name == "bilibili_dynamic_get" }
        val parts = tool.execute(buildJsonObject { put("url", "d1") })
        assertTrue(parts.filterIsInstance<UIMessagePart.Image>().isEmpty())
        assertEquals(false, source.lastIncludeImages)
        assertNull(source.lastSaveImage)
        val json = Json.parseToJsonElement(parts.filterIsInstance<UIMessagePart.Text>().single().text).jsonObject
        assertEquals(3, json["images"]!!.jsonArray.size)
    }

    @Test
    fun `fields projection keeps safety metadata and image parts`() = runBlocking {
        val tool = buildBilibiliTools(FakeDynamicSource(bundleWithImages())).single { it.name == "bilibili_dynamic_get" }
        val parts = tool.execute(
            buildJsonObject {
                put("url", "d1")
                put("include_images", true)
                put("fields", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("post"))
                })
            }
        )
        val json = Json.parseToJsonElement(parts.filterIsInstance<UIMessagePart.Text>().single().text).jsonObject
        assertTrue(json.containsKey("post"))
        assertTrue(json.containsKey("untrusted_content"))
        assertTrue(json.containsKey("fetched_at"))
        assertTrue(!json.containsKey("images"))
        assertEquals(2, parts.filterIsInstance<UIMessagePart.Image>().size)
    }

    @Test
    fun `invalid max_images produces invalid argument state`() = runBlocking {
        val tool = buildBilibiliTools(FakeDynamicSource()).single { it.name == "bilibili_dynamic_get" }
        val parts = tool.execute(
            buildJsonObject {
                put("url", "d1")
                put("max_images", 0)
            }
        )
        val json = Json.parseToJsonElement(parts.filterIsInstance<UIMessagePart.Text>().single().text).jsonObject
        assertEquals("INVALID_ARGUMENT", json["state"]!!.jsonPrimitive.content)
    }

    private fun bundleWithImages() = BilibiliDynamicBundle(
        requested = "d1",
        resolvedUrl = "https://t.bilibili.com/d1",
        resolvedKind = "dynamic",
        post = BilibiliDynamicPost(
            id = "d1",
            typeLabel = "图文",
            authorName = "测试UP",
            text = "正文内容",
            combinedText = "正文内容",
            images = listOf(
                BilibiliDynamicImage(index = 1, url = "https://i0.hdslb.com/a.jpg", caption = "图注1", group = "main"),
                BilibiliDynamicImage(index = 2, url = "https://i0.hdslb.com/b.jpg", group = "main"),
                BilibiliDynamicImage(index = 3, url = "https://i0.hdslb.com/c.jpg", caption = "主图", group = "main"),
            ),
        ),
        images = listOf(
            BilibiliDynamicImage(
                index = 1, url = "https://i0.hdslb.com/a.jpg", caption = "图注1", group = "main",
                localPath = "file:///saved/a.jpg", localFileName = "a.jpg", mimeType = "image/jpeg", included = true,
            ),
            BilibiliDynamicImage(index = 2, url = "https://i0.hdslb.com/b.jpg", group = "main"),
            BilibiliDynamicImage(
                index = 3, url = "https://i0.hdslb.com/c.jpg", caption = "主图", group = "main",
                localPath = "file:///saved/c.jpg", localFileName = "c.jpg", mimeType = "image/jpeg", included = true,
            ),
        ),
        fetchedAt = "2026-12-17T00:00:00Z",
        commentType = 17,
        commentOid = "d1",
    )
}

private class FakeDynamicSource(
    private val dynamic: BilibiliDynamicBundle = BilibiliDynamicBundle(
        requested = "d1",
        fetchedAt = "2026-12-17T00:00:00Z",
        state = "OK",
        post = BilibiliDynamicPost(id = "d1", typeLabel = "纯文字", text = "正文"),
    ),
) : BilibiliDataSource {
    var lastIncludeImages: Boolean? = null
    var lastMaxImages: Int? = null
    var lastMaxImageEdge: Int? = null
    var lastIncludeComments: Boolean? = null
    var lastCommentsSort: String? = null
    var lastSaveImage: Any? = null

    override suspend fun loadVideo(url: String, includeSubtitles: Boolean, includeComments: Boolean): BilibiliVideoBundle =
        error("not used")

    override suspend fun loadDynamic(
        input: String,
        includeImages: Boolean,
        maxImages: Int,
        maxImageEdge: Int,
        includeComments: Boolean,
        commentsPage: Int,
        commentsPageSize: Int,
        commentsSort: String,
        saveImage: (suspend (fileName: String, mimeType: String, bytes: ByteArray) -> String?)?,
    ): BilibiliDynamicBundle {
        lastIncludeImages = includeImages
        lastMaxImages = maxImages
        lastMaxImageEdge = maxImageEdge
        lastIncludeComments = includeComments
        lastCommentsSort = commentsSort
        lastSaveImage = saveImage
        return dynamic
    }

    override suspend fun loginState(): BilibiliLoginState = BilibiliLoginState(false)
    override suspend fun flushCookies() = Unit
    override suspend fun logout() = Unit
}
