package me.rerere.rikkahub.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliDynamicParsingTest {

    @Test
    fun `parses dynamic opus article and short link inputs`() {
        assertEquals(
            BilibiliContentTarget.Dynamic("1146955756390580230"),
            parseBilibiliContentTarget("1146955756390580230"),
        )
        assertEquals(
            BilibiliContentTarget.Dynamic("1146955756390580230"),
            parseBilibiliContentTarget("https://t.bilibili.com/1146955756390580230?spm=1"),
        )
        assertEquals(
            BilibiliContentTarget.Dynamic("1141038446833303554", opusHint = true),
            parseBilibiliContentTarget("https://www.bilibili.com/opus/1141038446833303554"),
        )
        assertEquals(
            BilibiliContentTarget.Article("20549907"),
            parseBilibiliContentTarget("https://www.bilibili.com/read/cv20549907/"),
        )
        assertEquals(BilibiliContentTarget.Article("53834065"), parseBilibiliContentTarget("cv53834065"))
        assertEquals(
            BilibiliContentTarget.ShortLink("https://b23.tv/abc123"),
            parseBilibiliContentTarget("https://b23.tv/abc123"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            parseBilibiliContentTarget("http://t.bilibili.com/1146955756390580230")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseBilibiliContentTarget("https://www.bilibili.com/video/BV1xx411c7mD")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseBilibiliContentTarget("https://evil.example/opus/1141038446833303554")
        }
        assertTrue(isAllowedBilibiliRedirect("https://www.bilibili.com/opus/1"))
        assertFalse(isAllowedBilibiliRedirect("http://www.bilibili.com/opus/1"))
        assertFalse(isAllowedBilibiliRedirect("https://evil.example/opus/1"))
    }

    @Test
    fun `parses forward dynamic with original draw images in order`() {
        val body = Json.parseToJsonElement(FORWARD_DYNAMIC_JSON).jsonObject
        val parsed = parseDynamicDetailResponse(
            body = body,
            requestedUrl = "https://t.bilibili.com/1146955756390580230",
            fallbackId = "1146955756390580230",
        )
        assertNotNull(parsed)
        parsed!!
        val post = parsed.post
        assertEquals("1146955756390580230", post.id)
        assertEquals("转发", post.typeLabel)
        assertEquals("美菱电器", post.authorName)
        assertEquals(1024366005L, post.authorMid)
        assertEquals(1765884847L, post.publishedAt)
        assertEquals(890L, post.stats.like)
        assertEquals(1956L, post.stats.comment)
        assertEquals(1555L, post.stats.forward)
        assertTrue(post.text.contains("互动抽奖"))
        assertEquals(listOf("互动抽奖", "转发奖"), post.topics)
        assertEquals(listOf("全棉时代"), post.mentions)
        val original = post.forwardedFrom
        assertNotNull(original)
        assertEquals("全棉时代", original!!.authorName)
        assertEquals("图文", original.typeLabel)
        assertEquals(2, original.images.size)
        assertEquals(2, parsed.images.size)
        assertEquals(listOf(1, 2), parsed.images.map { it.index })
        assertEquals(
            listOf(
                "https://i0.hdslb.com/bfs/a.jpg",
                "https://i0.hdslb.com/bfs/b.jpg",
            ),
            parsed.images.map { it.url },
        )
        assertEquals(968, parsed.images[0].width)
        assertEquals(3694, parsed.images[0].height)
        assertEquals(1619L * 1024, parsed.images[0].sizeBytes)
        assertEquals(listOf("forward_original", "forward_original"), parsed.images.map { it.group })
        assertEquals(listOf(1), original.blocks.first { it.type == "image" }.imageIndexes)
        assertTrue(post.combinedText.orEmpty().contains("原动态配图 2 张"))
        assertEquals(17, parsed.commentType)
        assertEquals("1146955756390580230", parsed.commentOid)
    }

    @Test
    fun `parses opus page initial state text images topics and stats`() {
        val parsed = parseOpusHtmlPage(
            html = OPUS_HTML,
            requestedUrl = "https://www.bilibili.com/opus/740328817300602960",
            fallbackId = "740328817300602960",
        )
        assertNotNull(parsed)
        parsed!!
        assertEquals("740328817300602960", parsed.post.id)
        assertEquals("专栏", parsed.post.typeLabel)
        assertEquals("德煌重工", parsed.post.authorName)
        assertEquals(29537178L, parsed.post.authorMid)
        assertEquals(1671209635L, parsed.post.publishedAt)
        assertEquals("测试专栏标题", parsed.post.title)
        assertEquals(listOf("抽卡"), parsed.post.topics)
        assertEquals(10L, parsed.post.stats.like)
        assertEquals(2L, parsed.post.stats.comment)
        assertEquals(3L, parsed.post.stats.forward)
        assertTrue(parsed.post.text.contains("第一段"))
        assertTrue(parsed.post.text.contains("网页链接 (https://www.bilibili.com/opus/1)"))
        assertTrue(parsed.post.text.contains("第二段"))
        val image = parsed.images.single()
        assertEquals(1, image.index)
        assertEquals("https://i0.hdslb.com/bfs/a.png", image.url)
        assertEquals(1200, image.width)
        assertEquals("图注A", image.caption)
        assertEquals(listOf("text", "image", "text"), parsed.post.blocks.map { it.type })
        assertEquals(listOf(1), parsed.post.blocks[1].imageIndexes)
        assertEquals("740328817300602960", parsed.commentOid)
        assertEquals(17, parsed.commentType)
    }

    @Test
    fun `extracts initial state containing braces and escaped quotes`() {
        val html = """<script>window.__INITIAL_STATE__={"detail":{"id_str":"1","x":"a } \"b\""}};var trailing=true;</script>"""
        val state = extractInitialState(html)
        assertNotNull(state)
        assertEquals("1", state!!["detail"]!!.jsonObject["id_str"]!!.jsonObjectOrNullString())
        assertEquals("a } \"b\"", state["detail"]!!.jsonObject["x"]!!.jsonObjectOrNullString())
    }

    @Test
    fun `parses article view response with opus paragraphs and image urls`() {
        val body = Json.parseToJsonElement(ARTICLE_VIEW_JSON).jsonObject
        val parsed = parseArticleViewResponse(body, "53834065")
        assertNotNull(parsed)
        parsed!!
        assertEquals("7.3卡池抽卡建议", parsed.post.title)
        assertEquals("专栏", parsed.post.typeLabel)
        assertEquals("幻梦", parsed.post.authorName)
        assertEquals(1700000000L, parsed.post.publishedAt)
        assertEquals(484L, parsed.post.stats.like)
        assertEquals(1310L, parsed.post.stats.comment)
        assertEquals(1L, parsed.post.stats.forward)
        assertEquals(99L, parsed.post.stats.coin)
        assertEquals(645L, parsed.post.stats.favorite)
        assertEquals("正文一段", parsed.post.text)
        assertEquals(2, parsed.images.size)
        assertEquals("https://i0.hdslb.com/bfs/new_dyn/x.png", parsed.images[0].url)
        assertEquals("图注", parsed.images[0].caption)
        assertEquals("https://i0.hdslb.com/bfs/extra.jpg", parsed.images[1].url)
        assertEquals(listOf(1, 2), parsed.images.map { it.index })
        assertEquals("1268714097789108241", parsed.post.id)
        assertEquals(17, parsed.commentType)
        assertEquals("1268714097789108241", parsed.commentOid)
    }

    @Test
    fun `parses legacy article html content and images in order`() {
        val body = Json.parseToJsonElement(ARTICLE_HTML_VIEW_JSON).jsonObject
        val parsed = parseArticleViewResponse(body, "20549907")
        assertNotNull(parsed)
        parsed!!
        assertTrue(parsed.post.text.contains("第一段"))
        assertTrue(parsed.post.text.contains("第二段"))
        assertEquals(
            listOf("https://i0.hdslb.com/bfs/article/db75225.png", "https://i0.hdslb.com/bfs/article/abc.png"),
            parsed.images.map { it.url },
        )
        assertEquals(12, parsed.commentType)
        assertEquals("20549907", parsed.commentOid)
    }

    @Test
    fun `parses dynamic comments with replies totals and closed state`() {
        val body = Json.parseToJsonElement(COMMENTS_JSON).jsonObject
        val comments = parseDynamicCommentsResponse(
            body = body,
            dynamicId = "1146955756390580230",
            sort = "hot",
            page = 1,
            pageSize = 20,
            fetchedAt = "2026-12-17T00:00:00Z",
        )
        assertEquals("OK", comments.state)
        assertEquals(1956, comments.total)
        assertTrue(comments.hasMore)
        val first = comments.items.first()
        assertEquals("287845204176", first.id)
        assertEquals("那就不去明知山", first.user)
        assertEquals(1L, first.like)
        assertEquals(1, first.replies.size)
        assertEquals("回复内容", first.replies.single().message)
        assertTrue(first.repliesTruncated.not())
        val closed = parseDynamicCommentsResponse(
            body = Json.parseToJsonElement("""{"code":12002,"message":"评论区已关闭"}""").jsonObject,
            dynamicId = "1",
            sort = "hot",
            page = 1,
            pageSize = 20,
            fetchedAt = "now",
        )
        assertEquals("COMMENTS_CLOSED", closed.state)
        assertEquals("评论区已关闭", closed.reason)
    }

    @Test
    fun `normalizes image urls and rejects non Bilibili hosts`() {
        assertEquals(
            "https://i0.hdslb.com/bfs/a.jpg",
            normalizeBilibiliImageUrl("http://i0.hdslb.com/bfs/a.jpg"),
        )
        assertEquals(
            "https://i0.hdslb.com/bfs/a.jpg",
            normalizeBilibiliImageUrl("//i0.hdslb.com/bfs/a.jpg"),
        )
        assertEquals(
            "https://archive.biliimg.com/bfs/a.png",
            normalizeBilibiliImageUrl("https://archive.biliimg.com/bfs/a.png"),
        )
        assertNull(normalizeBilibiliImageUrl("https://evil.example/a.jpg"))
        assertNull(normalizeBilibiliImageUrl("http://evil.example/a.jpg"))
        assertNull(normalizeBilibiliImageUrl("file:///tmp/a.jpg"))
    }

    private fun kotlinx.serialization.json.JsonElement.jsonObjectOrNullString(): String? =
        (this as? kotlinx.serialization.json.JsonPrimitive)?.content

    companion object {
        val FORWARD_DYNAMIC_JSON = """
        {
          "code": 0,
          "data": {
            "item": {
              "id_str": "1146955756390580230",
              "type": "DYNAMIC_TYPE_FORWARD",
              "modules": {
                "module_author": {
                  "name": "美菱电器",
                  "mid": 1024366005,
                  "pub_ts": "1765884847",
                  "pub_time": "2025年12月16日 19:34"
                },
                "module_dynamic": {
                  "desc": {
                    "text": "#互动抽奖# 关注@全棉时代 并转发 #转发奖#",
                    "rich_text_nodes": [
                      {"type":"RICH_TEXT_NODE_TYPE_TOPIC","text":"#互动抽奖#","orig_text":"#互动抽奖#"},
                      {"type":"RICH_TEXT_NODE_TYPE_TEXT","text":" 关注"},
                      {"type":"RICH_TEXT_NODE_TYPE_AT","text":"@全棉时代 ","orig_text":"@全棉时代 ","rid":"2038413965"},
                      {"type":"RICH_TEXT_NODE_TYPE_TEXT","text":" 并转发 "},
                      {"type":"RICH_TEXT_NODE_TYPE_TOPIC","text":"#转发奖#","orig_text":"#转发奖#"}
                    ]
                  },
                  "major": null
                },
                "module_stat": {
                  "like": {"count": 890},
                  "comment": {"count": 1956},
                  "forward": {"count": 1555}
                }
              },
              "orig": {
                "id_str": "1145447359620055088",
                "type": "DYNAMIC_TYPE_DRAW",
                "modules": {
                  "module_author": {
                    "name": "全棉时代",
                    "mid": 2038413965,
                    "pub_ts": "1765533646"
                  },
                  "module_dynamic": {
                    "desc": null,
                    "major": {
                      "type": "MAJOR_TYPE_DRAW",
                      "draw": {
                        "items": [
                          {"src":"http://i0.hdslb.com/bfs/a.jpg","width":"968","height":"3694","size":"1619"},
                          {"src":"http://i0.hdslb.com/bfs/b.jpg","width":"968","height":"3356","size":"1266"}
                        ]
                      }
                    }
                  },
                  "module_stat": {"like": {"count": 1751}}
                }
              }
            }
          }
        }
        """.trimIndent()

        val OPUS_HTML = """
        <html><head><title>测试专栏</title></head><body>
        <script>window.__INITIAL_STATE__={"detail":{"id_str":"740328817300602960","type":0,"modules":[
          {"module_type":"MODULE_TYPE_AUTHOR","module_author":{"name":"德煌重工","mid":29537178,"pub_ts":"1671209635","pub_time":"2022-12-17"}},
          {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"测试专栏标题"}},
          {"module_type":"MODULE_TYPE_TOPIC","module_topic":{"name":"抽卡"}},
          {"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[
            {"para_type":1,"text":{"nodes":[
              {"node_type":1,"word":{"words":"第一段 "}},
              {"type":"TEXT_NODE_TYPE_RICH","rich":{"type":"RICH_TEXT_NODE_TYPE_WEB","text":"网页链接","orig_text":"https://www.bilibili.com/opus/1"}}
            ]}},
            {"para_type":2,"pic":{"pics":[{"url":"http://i0.hdslb.com/bfs/a.png","width":1200,"height":1200,"size":200,"comment":"图注A"}]}},
            {"para_type":1,"text":{"nodes":[{"node_type":1,"word":{"words":"第二段"}}]}}
          ]}},
          {"module_type":"MODULE_TYPE_STAT","module_stat":{"like":{"count":10},"comment":{"count":2},"forward":{"count":3}}}
        ]}};var trailing=true;</script>
        </body></html>
        """.trimIndent()

        val ARTICLE_VIEW_JSON = """
        {
          "code": 0,
          "data": {
            "title": "7.3卡池抽卡建议",
            "author": {"mid": 42, "name": "幻梦"},
            "publish_time": 1700000000,
            "stats": {"like": 484, "reply": 1310, "share": 1, "coin": 99, "favorite": 645},
            "dyn_id_str": "1268714097789108241",
            "opus": {
              "opus_id": 1268714097789108241,
              "title": "7.3卡池抽卡建议",
              "content": {
                "paragraphs": [
                  {"para_type": 1, "text": {}},
                  {"para_type": 2, "pic": {"pics": [
                    {"url":"http://i0.hdslb.com/bfs/new_dyn/x.png","width":2250,"height":2250,"size":3492.6,"comment":"图注"}
                  ]}},
                  {"para_type": 1, "text": {"nodes": [{"node_type": 1, "word": {"words": "正文一段"}}]}}
                ]
              }
            },
            "image_urls": ["https://i0.hdslb.com/bfs/extra.jpg"]
          }
        }
        """.trimIndent()

        val ARTICLE_HTML_VIEW_JSON = """
        {
          "code": 0,
          "data": {
            "title": "旧专栏",
            "author": {"mid": 7, "name": "作者"},
            "publish_time": 1671209635,
            "stats": {"like": 42, "reply": 9, "share": 0},
            "content": "<p>第一段</p><figure><img src=\"//i0.hdslb.com/bfs/article/db75225.png\"/></figure><p>第二段</p><img src=\"https://i0.hdslb.com/bfs/article/abc.png\"/>"
          }
        }
        """.trimIndent()

        val COMMENTS_JSON = """
        {
          "code": 0,
          "data": {
            "page": {"num": 1, "size": 20, "count": 1956},
            "replies": [
              {
                "rpid_str": "287845204176",
                "like": 1,
                "rcount": 1,
                "member": {"uname": "那就不去明知山"},
                "content": {"message": "这次武汉的展示活动挺有意思的"},
                "replies": [
                  {
                    "rpid_str": "287845204177",
                    "like": 2,
                    "member": {"uname": "回复者"},
                    "content": {"message": "回复内容"}
                  }
                ]
              }
            ]
          }
        }
        """.trimIndent()
    }
}
