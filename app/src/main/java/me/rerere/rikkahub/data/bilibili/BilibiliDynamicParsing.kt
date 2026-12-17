package me.rerere.rikkahub.data.bilibili

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import me.rerere.rikkahub.utils.JsonInstant
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import kotlin.math.roundToLong

internal data class ParsedDynamic(
    val post: BilibiliDynamicPost,
    val images: List<BilibiliDynamicImage>,
    val commentType: Int,
    val commentOid: String,
)

private data class ParsedParagraphs(
    val texts: List<String>,
    val images: List<BilibiliDynamicImage>,
    val blocks: List<BilibiliDynamicBlock>,
)

/**
 * Parse `x/polymer/web-dynamic/v1/detail` payloads.
 *
 * UGC text, topic names, mentions and image captions stay as plain data. All image URLs are
 * normalized to HTTPS and restricted to Bilibili image CDN hosts.
 */
internal fun parseDynamicDetailResponse(
    body: JsonObject,
    requestedUrl: String,
    fallbackId: String,
): ParsedDynamic? {
    if (body.longValue("code") != 0L) return null
    val item = body.objValue("data")?.objValue("item") ?: return null
    val parsed = parseDynamicItem(
        item = item,
        group = "main",
        startIndex = 1,
        depth = 0,
        canonicalUrlHint = requestedUrl,
    )
    return ParsedDynamic(
        post = parsed.post,
        images = parsed.images,
        commentType = 17,
        commentOid = parsed.post.id.ifBlank { fallbackId },
    )
}

private data class ParsedItem(
    val post: BilibiliDynamicPost,
    val images: List<BilibiliDynamicImage>,
)

private fun parseDynamicItem(
    item: JsonObject,
    group: String,
    startIndex: Int,
    depth: Int,
    canonicalUrlHint: String,
): ParsedItem {
    val id = item.stringValue("id_str") ?: item.stringValue("id") ?: ""
    val type = item.stringValue("type")
    val modules = item.objValue("modules")
    val author = modules?.objValue("module_author")
    val dynamic = modules?.objValue("module_dynamic")
    val stat = modules?.objValue("module_stat")
    val desc = dynamic?.objValue("desc")
    val descText = desc?.stringValue("text").orEmpty()
    val richNodes = desc?.arrayValue("rich_text_nodes").orEmpty()

    val topics = mutableListOf<String>()
    val mentions = mutableListOf<String>()
    collectRichMeta(richNodes, topics, mentions)
    if (topics.isEmpty() || mentions.isEmpty()) {
        val descTexts = descText
        if (descTexts.isNotBlank()) {
            Regex("""#([^#\s][^#]{0,48})#""").findAll(descTexts).forEach { match ->
                val topic = match.groupValues[1].trim()
                if (topic.isNotEmpty() && topic !in topics) topics += topic
            }
            Regex("""@([A-Za-z0-9_\-\u4e00-\u9fff]{1,32})""").findAll(descTexts).forEach { match ->
                val mention = match.groupValues[1].trim()
                if (mention.isNotEmpty() && mention !in mentions) mentions += mention
            }
        }
    }

    val textParts = mutableListOf<String>()
    val blocks = mutableListOf<BilibiliDynamicBlock>()
    if (descText.isNotBlank()) {
        textParts += descText
        blocks += BilibiliDynamicBlock(type = "text", text = descText)
    }
    val images = mutableListOf<BilibiliDynamicImage>()
    var nextIndex = startIndex
    var majorType: String? = null
    var majorTitle: String? = null
    var extra: BilibiliDynamicExtra? = null

    val major = dynamic?.objValue("major")
    if (major != null) {
        majorType = major.stringValue("type")
        when (majorType) {
            "MAJOR_TYPE_DRAW" -> {
                val drawItems = major.objValue("draw")?.arrayValue("items").orEmpty()
                drawItems.forEach { element ->
                    val obj = element as? JsonObject ?: return@forEach
                    val image = parseImageObject(obj, nextIndex, group) ?: return@forEach
                    images += image
                    blocks += BilibiliDynamicBlock(type = "image", imageIndexes = listOf(image.index))
                    nextIndex++
                }
            }

            "MAJOR_TYPE_OPUS" -> {
                val opus = major.objValue("opus")
                if (opus != null) {
                    majorTitle = opus.stringValue("title")
                    val paragraphs = opus.objValue("content")?.arrayValue("paragraphs")
                    val summary = opus.objValue("summary")?.stringValue("text")
                        ?: opus.stringValue("summary")
                    if (paragraphs != null && paragraphs.isNotEmpty()) {
                        val parsed = parseOpusParagraphs(paragraphs, group, nextIndex)
                        val parsedText = parsed.texts.joinToString("\n\n")
                        if (parsedText.isNotBlank() && parsedText != descText) {
                            textParts += parsedText
                            blocks += parsed.blocks.filter { it.type == "text" }
                        }
                        images += parsed.images
                        if (parsed.images.isNotEmpty()) {
                            blocks += parsed.blocks.filter { it.type != "text" }
                        }
                        nextIndex += parsed.images.size
                    } else if (!summary.isNullOrBlank() && summary != descText) {
                        textParts += summary
                        blocks += BilibiliDynamicBlock(type = "text", text = summary)
                    }
                    opus.arrayValue("pics").orEmpty().forEach { element ->
                        val obj = element as? JsonObject ?: return@forEach
                        val image = parseImageObject(obj, nextIndex, group) ?: return@forEach
                        images += image
                        blocks += BilibiliDynamicBlock(type = "image", imageIndexes = listOf(image.index))
                        nextIndex++
                    }
                }
            }

            "MAJOR_TYPE_ARTICLE" -> {
                val article = major.objValue("article")
                if (article != null) {
                    majorTitle = article.stringValue("title")
                    val articleDesc = article.stringValue("desc")
                    if (!articleDesc.isNullOrBlank() && articleDesc != descText) {
                        textParts += articleDesc
                        blocks += BilibiliDynamicBlock(type = "text", text = articleDesc)
                    }
                    val covers = article.arrayValue("covers").orEmpty()
                    covers.forEach { element ->
                        val url = (element as? JsonPrimitive)?.contentOrNull ?: return@forEach
                        val normalized = normalizeBilibiliImageUrl(url) ?: return@forEach
                        val image = BilibiliDynamicImage(index = nextIndex, url = normalized, group = group)
                        images += image
                        blocks += BilibiliDynamicBlock(type = "image", imageIndexes = listOf(image.index))
                        nextIndex++
                    }
                }
            }

            "MAJOR_TYPE_ARCHIVE" -> {
                val archive = major.objValue("archive")
                if (archive != null) {
                    val bvid = archive.stringValue("bvid")
                    val aid = archive.longValueOrNull("aid")
                    val title = archive.stringValue("title")
                    val desc = archive.stringValue("desc")
                    extra = BilibiliDynamicExtra(
                        videoBvid = bvid,
                        videoAid = aid,
                        videoTitle = title,
                        videoUrl = bvid?.let { "https://www.bilibili.com/video/$it" }
                            ?: aid?.let { "https://www.bilibili.com/video/av$it" },
                    )
                    val videoText = listOfNotNull(title, desc).joinToString("\n").trim()
                    if (videoText.isNotBlank() && textParts.isEmpty()) {
                        textParts += videoText
                        blocks += BilibiliDynamicBlock(type = "text", text = videoText)
                    }
                    archive.stringValue("cover")?.let { cover ->
                        normalizeBilibiliImageUrl(cover)?.let { normalized ->
                            val image = BilibiliDynamicImage(index = nextIndex, url = normalized, group = group)
                            images += image
                            blocks += BilibiliDynamicBlock(type = "image", imageIndexes = listOf(image.index))
                            nextIndex++
                        }
                    }
                }
            }
        }
    }

    // Opus pages sometimes expose the rich text as topics on the dynamic itself.
    dynamic?.objValue("topic")?.stringValue("name")?.takeIf { it.isNotBlank() }?.let { topic ->
        if (topic !in topics) topics += topic
    }

    var forwardedFrom: BilibiliDynamicPost? = null
    if (depth < 2) {
        val orig = item.objValue("orig")
        if (orig != null) {
            val origId = orig.stringValue("id_str") ?: orig.stringValue("id") ?: ""
            val parsedOrig = parseDynamicItem(
                item = orig,
                group = "forward_original",
                startIndex = nextIndex,
                depth = depth + 1,
                canonicalUrlHint = origId.takeIf { it.isNotBlank() }?.let { "https://t.bilibili.com/$it" } ?: "",
            )
            forwardedFrom = parsedOrig.post
            images += parsedOrig.images
            nextIndex += parsedOrig.images.size
        }
    }

    val text = textParts.joinToString("\n\n").trim()
    val title = majorTitle?.takeIf { it.isNotBlank() }
        ?: extra?.articleTitle?.takeIf { it.isNotBlank() }
    val typeLabel = dynamicTypeLabel(type, images.isNotEmpty(), title != null)
    val canonical = canonicalUrlHint.takeIf { it.startsWith("https://") }
        ?: id.takeIf { it.isNotBlank() }?.let { "https://t.bilibili.com/$it" }
    val combinedText = buildString {
        append(text)
        forwardedFrom?.let { original ->
            if (original.text.isNotBlank() || original.images.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("[转发原动态")
                original.authorName?.takeIf { it.isNotBlank() }?.let { append(" @").append(it) }
                append("]\n")
                if (original.title != null) append(original.title).append('\n')
                append(original.text)
                if (original.images.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append("[原动态配图 ").append(original.images.size).append(" 张]")
                }
            }
        }
    }.trim()
    val stats = parseStats(stat)
    val authorName = author?.stringValue("name")
    val authorMid = author?.longValueOrNull("mid") ?: author?.stringValue("mid")?.toLongOrNull()
    val pubTs = author?.longValueOrNull("pub_ts")
        ?: author?.stringValue("pub_ts")?.toLongOrNull()
    val pubTime = author?.stringValue("pub_time")
    val post = BilibiliDynamicPost(
        id = id.ifBlank { canonical?.substringAfterLast('/').orEmpty() },
        type = type,
        typeLabel = typeLabel,
        authorName = authorName?.takeIf { it.isNotBlank() },
        authorMid = authorMid,
        publishedAt = pubTs,
        publishedAtText = pubTime?.takeIf { it.isNotBlank() },
        title = title,
        text = text,
        combinedText = combinedText,
        topics = topics,
        mentions = mentions,
        stats = stats,
        images = images,
        blocks = blocks,
        canonicalUrl = canonical,
        forwardedFrom = forwardedFrom,
        majorType = majorType,
        extra = extra,
        sourceGroup = group,
    )
    return ParsedItem(post, images)
}

/** Parse `__INITIAL_STATE__.detail` from an opus / cv HTML page. */
internal fun parseOpusHtmlPage(
    html: String,
    requestedUrl: String,
    fallbackId: String,
): ParsedDynamic? {
    val state = extractInitialState(html) ?: return null
    val detail = state.objValue("detail") ?: return null
    val modules = detail.arrayValue("modules") ?: return null
    val id = detail.stringValue("id_str") ?: detail.stringValue("id") ?: fallbackId
    var authorName: String? = null
    var authorMid: Long? = null
    var publishedAt: Long? = null
    var publishedAtText: String? = null
    var title: String? = null
    val topics = mutableListOf<String>()
    var stats = BilibiliDynamicStats()
    val paragraphElements = mutableListOf<JsonElement>()
    var sawContentModule = false
    modules.forEach { element ->
        val module = element as? JsonObject ?: return@forEach
        when (module.stringValue("module_type")) {
            "MODULE_TYPE_AUTHOR" -> {
                val author = module.objValue("module_author")
                authorName = author?.stringValue("name")
                authorMid = author?.longValueOrNull("mid") ?: author?.stringValue("mid")?.toLongOrNull()
                publishedAt = author?.longValueOrNull("pub_ts")
                    ?: author?.stringValue("pub_ts")?.toLongOrNull()
                publishedAtText = author?.stringValue("pub_time")
            }
            "MODULE_TYPE_TITLE" -> {
                title = module.objValue("module_title")?.stringValue("text")
            }
            "MODULE_TYPE_TOPIC" -> {
                module.objValue("module_topic")?.stringValue("name")?.takeIf { it.isNotBlank() }?.let { topic ->
                    if (topic !in topics) topics += topic
                }
            }
            "MODULE_TYPE_STAT" -> {
                stats = parseStats(module.objValue("module_stat"))
            }
            "MODULE_TYPE_CONTENT" -> {
                val paragraphs = module.objValue("module_content")?.arrayValue("paragraphs")
                if (paragraphs != null) {
                    sawContentModule = true
                    paragraphElements.addAll(paragraphs)
                }
            }
        }
    }
    val parsed = if (sawContentModule) {
        parseOpusParagraphs(JsonArray(paragraphElements), "main", 1)
    } else {
        ParsedParagraphs(emptyList(), emptyList(), emptyList())
    }
    val text = parsed.texts.joinToString("\n\n").trim()
    val images = parsed.images
    val typeRaw = detail.stringValue("type")
    val typeLabel = when {
        typeRaw?.startsWith("DYNAMIC_TYPE_") == true -> dynamicTypeLabel(typeRaw, images.isNotEmpty(), title != null)
        title?.isNotBlank() == true -> "专栏"
        images.isNotEmpty() -> "图文"
        text.isNotBlank() -> "纯文字"
        else -> "动态"
    }
    val canonical = requestedUrl.takeIf { it.startsWith("https://") }
        ?: "https://www.bilibili.com/opus/$id"
    val numericId = id.filter { it.isDigit() }.ifBlank { fallbackId }
    val post = BilibiliDynamicPost(
        id = numericId,
        type = typeRaw,
        typeLabel = typeLabel,
        authorName = authorName?.takeIf { it.isNotBlank() },
        authorMid = authorMid,
        publishedAt = publishedAt,
        publishedAtText = publishedAtText?.takeIf { it.isNotBlank() },
        title = title?.takeIf { it.isNotBlank() },
        text = text,
        combinedText = text,
        topics = topics,
        stats = stats,
        images = images,
        blocks = parsed.blocks,
        canonicalUrl = canonical,
        majorType = "OPUS_PAGE",
    )
    return ParsedDynamic(post = post, images = images, commentType = 17, commentOid = numericId)
}

/** Parse `x/article/view` payloads (legacy cv articles and converted opus articles). */
internal fun parseArticleViewResponse(body: JsonObject, cvId: String): ParsedDynamic? {
    if (body.longValue("code") != 0L) return null
    val data = body.objValue("data") ?: return null
    val opus = data.objValue("opus")
    val title = data.stringValue("title")?.takeIf { it.isNotBlank() }
        ?: opus?.stringValue("title")?.takeIf { it.isNotBlank() }
    val author = data.objValue("author")
    val statsRaw = data.objValue("stats")
    val stats = BilibiliDynamicStats(
        like = statsRaw?.longValueOrNull("like") ?: 0,
        comment = statsRaw?.longValueOrNull("reply") ?: 0,
        forward = statsRaw?.longValueOrNull("share") ?: 0,
        coin = statsRaw?.longValueOrNull("coin"),
        favorite = statsRaw?.longValueOrNull("favorite"),
    )
    val paragraphs = opus?.objValue("content")?.arrayValue("paragraphs")
    val images = mutableListOf<BilibiliDynamicImage>()
    val blocks = mutableListOf<BilibiliDynamicBlock>()
    val textParts = mutableListOf<String>()
    var nextIndex = 1
    if (!paragraphs.isNullOrEmpty()) {
        val parsed = parseOpusParagraphs(paragraphs, "main", nextIndex)
        textParts += parsed.texts
        images += parsed.images
        blocks += parsed.blocks
        nextIndex += parsed.images.size
    } else {
        val rawHtml = data.stringValue("content")?.takeIf { it.length > 20 }
            ?: opus?.stringValue("h5_content")
        if (!rawHtml.isNullOrBlank()) {
            val parsed = parseHtmlArticleBody(rawHtml, "main", nextIndex)
            if (parsed.texts.isNotEmpty() || parsed.images.isNotEmpty()) {
                textParts += parsed.texts
                images += parsed.images
                blocks += parsed.blocks
                nextIndex += parsed.images.size
            }
        }
    }
    if (textParts.joinToString("").isBlank()) {
        data.stringValue("summary")?.trim()?.takeIf { it.isNotEmpty() }?.let { summary ->
            textParts += summary
            blocks += BilibiliDynamicBlock(type = "text", text = summary)
        }
    }
    data.arrayValue("image_urls").orEmpty().forEach { element ->
        val raw = (element as? JsonPrimitive)?.contentOrNull ?: return@forEach
        val url = normalizeBilibiliImageUrl(raw) ?: return@forEach
        if (images.none { it.url == url }) {
            val image = BilibiliDynamicImage(index = nextIndex, url = url, group = "main")
            images += image
            blocks += BilibiliDynamicBlock(type = "image", imageIndexes = listOf(image.index))
            nextIndex++
        }
    }
    val text = textParts.filter { it.isNotBlank() }.joinToString("\n\n").trim()
    if (text.isBlank() && images.isEmpty() && title == null) return null
    val dynId = data.stringValue("dyn_id_str")?.takeIf { it.isNotBlank() }
        ?: opus?.let { opusObj ->
            opusObj.stringValue("opus_id") ?: opusObj.longValueOrNull("opus_id")?.toString()
        }?.takeIf { it.isNotBlank() }
    val commentType = if (dynId != null) 17 else 12
    val commentOid = dynId ?: cvId
    val postId = dynId ?: "cv$cvId"
    val publishedAt = data.longValueOrNull("publish_time") ?: data.longValueOrNull("ctime")
    val canonical = "https://www.bilibili.com/read/cv$cvId/"
    val post = BilibiliDynamicPost(
        id = postId,
        type = "DYNAMIC_TYPE_ARTICLE",
        typeLabel = "专栏",
        authorName = author?.stringValue("name")?.takeIf { it.isNotBlank() },
        authorMid = author?.longValueOrNull("mid") ?: author?.stringValue("mid")?.toLongOrNull(),
        publishedAt = publishedAt,
        title = title,
        text = text,
        combinedText = text,
        stats = stats,
        images = images,
        blocks = blocks,
        canonicalUrl = canonical,
        majorType = "ARTICLE",
    )
    return ParsedDynamic(post = post, images = images, commentType = commentType, commentOid = commentOid)
}

/** Best-effort fallback when only an HTML article page is available. */
internal fun parseFallbackArticleHtml(html: String, cvId: String): ParsedDynamic? {
    val document = Jsoup.parse(html)
    val title = document.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        ?: document.title().substringBefore(" - ").trim().takeIf { it.isNotEmpty() }
    val parsed = parseHtmlArticleBody(html, "main", 1)
    val text = parsed.texts.joinToString("\n\n").trim()
    if (title == null && text.isBlank() && parsed.images.isEmpty()) return null
    val canonical = "https://www.bilibili.com/read/cv$cvId/"
    val post = BilibiliDynamicPost(
        id = "cv$cvId",
        type = "DYNAMIC_TYPE_ARTICLE",
        typeLabel = "专栏",
        title = title,
        text = text,
        combinedText = text,
        images = parsed.images,
        blocks = parsed.blocks,
        canonicalUrl = canonical,
        majorType = "ARTICLE_HTML",
    )
    return ParsedDynamic(
        post = post,
        images = parsed.images,
        commentType = 12,
        commentOid = cvId,
    )
}

internal fun parseDynamicCommentsResponse(
    body: JsonObject,
    dynamicId: String,
    sort: String,
    page: Int,
    pageSize: Int,
    fetchedAt: String,
): BilibiliDynamicComments {
    val code = body.longValue("code") ?: -1L
    if (code != 0L) {
        val message = body.stringValue("message") ?: "B 站评论接口返回 code=$code"
        val state = when (code) {
            -404L -> "NOT_FOUND"
            12002L, 12061L -> "COMMENTS_CLOSED"
            else -> "READ_FAILED"
        }
        return BilibiliDynamicComments(
            dynamicId = dynamicId,
            sort = sort,
            page = page,
            pageSize = pageSize,
            state = state,
            reason = message,
            fetchedAt = fetchedAt,
        )
    }
    val data = body.objValue("data")
    val pageInfo = data?.objValue("page")
    val total = pageInfo?.longValueOrNull("count")?.toInt()?.coerceAtLeast(0)
    val roots = (data?.arrayValue("top_replies").orEmpty() + data?.arrayValue("replies").orEmpty())
        .mapNotNull { it as? JsonObject }
        .distinctBy { root -> root.stringValue("rpid_str") ?: root.stringValue("rpid") ?: root.hashCode().toString() }
        .take(pageSize)
    val items = roots.map { root ->
        val rootId = root.stringValue("rpid_str") ?: root.stringValue("rpid") ?: ""
        val replyCount = root.longValueOrNull("rcount")?.toInt()?.coerceAtLeast(0) ?: 0
        val replies = root.arrayValue("replies").orEmpty().mapNotNull { element ->
            val reply = element as? JsonObject ?: return@mapNotNull null
            BilibiliReply(
                id = reply.stringValue("rpid_str") ?: reply.stringValue("rpid") ?: "",
                user = reply.objValue("member")?.stringValue("uname").orEmpty().limitText(),
                like = reply.longValueOrNull("like") ?: 0,
                message = reply.objValue("content")?.stringValue("message").orEmpty().limitText(),
            )
        }.take(2)
        BilibiliComment(
            id = rootId,
            user = root.objValue("member")?.stringValue("uname").orEmpty().limitText(),
            like = root.longValueOrNull("like") ?: 0,
            message = root.objValue("content")?.stringValue("message").orEmpty().limitText(),
            replyCount = replyCount,
            replies = replies,
            repliesTruncated = replyCount > replies.size,
        )
    }
    val hasMore = total?.let { page * pageSize < it } ?: (items.size >= pageSize)
    return BilibiliDynamicComments(
        dynamicId = dynamicId,
        sort = sort,
        page = page,
        pageSize = pageSize,
        total = total,
        hasMore = hasMore,
        items = items,
        fetchedAt = fetchedAt,
    )
}

/** Extract `window.__INITIAL_STATE__` from a Bilibili HTML response using a balanced-brace scan. */
internal fun extractInitialState(html: String): JsonObject? {
    val marker = "__INITIAL_STATE__"
    var searchFrom = 0
    while (true) {
        val index = html.indexOf(marker, searchFrom)
        if (index < 0) return null
        var cursor = index + marker.length
        while (cursor < html.length && html[cursor].isWhitespace()) cursor++
        if (cursor >= html.length || html[cursor] != '=') {
            searchFrom = index + marker.length
            continue
        }
        cursor++
        while (cursor < html.length && html[cursor].isWhitespace()) cursor++
        if (cursor >= html.length || html[cursor] != '{') {
            searchFrom = index + marker.length
            continue
        }
        val raw = extractBalancedObject(html, cursor)
        if (raw == null) {
            searchFrom = index + marker.length
            continue
        }
        val parsed = runCatching { JsonInstant.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        if (parsed != null) return parsed
        searchFrom = index + marker.length
    }
}

private fun extractBalancedObject(text: String, start: Int): String? {
    var depth = 0
    var inString = false
    var escaped = false
    for (index in start until text.length) {
        val ch = text[index]
        if (inString) {
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
            continue
        }
        when (ch) {
            '"' -> inString = true
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) return text.substring(start, index + 1)
            }
        }
    }
    return null
}

private fun parseOpusParagraphs(
    paragraphs: JsonArray,
    group: String,
    startIndex: Int,
): ParsedParagraphs {
    val texts = mutableListOf<String>()
    val images = mutableListOf<BilibiliDynamicImage>()
    val blocks = mutableListOf<BilibiliDynamicBlock>()
    var nextIndex = startIndex
    paragraphs.forEach { element ->
        val paragraph = element as? JsonObject ?: return@forEach
        val pics = mutableListOf<JsonObject>()
        paragraph.objValue("pic")?.arrayValue("pics")?.forEach { item ->
            (item as? JsonObject)?.let { pics += it }
        }
        paragraph.arrayValue("pics")?.forEach { item ->
            (item as? JsonObject)?.let { pics += it }
        }
        paragraph.objValue("pic")?.let { pic ->
            if (pic.stringifyIsImageCandidate()) pics += pic
        }
        val imageIndexes = mutableListOf<Int>()
        pics.forEach { pic ->
            val image = parseImageObject(pic, nextIndex, group) ?: return@forEach
            images += image
            imageIndexes += image.index
            nextIndex++
        }
        if (imageIndexes.isNotEmpty()) {
            blocks += BilibiliDynamicBlock(type = "image", imageIndexes = imageIndexes)
        }

        val text = extractParagraphText(paragraph)
        if (text.isNotBlank()) {
            texts += text
            blocks += BilibiliDynamicBlock(type = "text", text = text)
        }
    }
    return ParsedParagraphs(texts, images, blocks)
}

private fun JsonObject.stringifyIsImageCandidate(): Boolean =
    stringValue("url") != null || stringValue("src") != null || arrayValue("pics") != null

private fun extractParagraphText(paragraph: JsonObject): String {
    val candidates = listOfNotNull(
        paragraph.objValue("text"),
        paragraph.objValue("heading"),
        paragraph.objValue("blockquote"),
        paragraph.objValue("list"),
    )
    val parts = mutableListOf<String>()
    candidates.forEach { value ->
        extractTextFromElement(value)?.takeIf { it.isNotBlank() }?.let { parts += it }
    }
    if (parts.isNotEmpty()) return parts.joinToString("\n").trim()
    paragraph.stringValue("content")?.takeIf { it.isNotBlank() }?.let { return it.trim() }
    paragraph.objValue("code")?.let { code ->
        val raw = code.stringValue("content") ?: code.stringValue("code") ?: code.stringValue("text")
        if (!raw.isNullOrBlank()) return raw.trim()
    }
    return ""
}

private fun extractTextFromElement(element: JsonElement?): String? {
    return when (element) {
        null, is JsonNull -> null
        is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonArray -> element.mapNotNull { extractTextFromElement(it) }
            .joinToString("").takeIf { it.isNotBlank() }
        is JsonObject -> {
            val nodes = element.arrayValue("nodes")
            if (nodes != null) {
                nodes.joinToString("") { node -> extractTextFromNode(node).orEmpty() }
                    .takeIf { it.isNotBlank() }
            } else {
                extractTextFromNode(element)
            }
        }
    }
}

private fun extractTextFromNode(element: JsonElement?): String? {
    val node = element as? JsonObject ?: return (element as? JsonPrimitive)?.contentOrNull
    val word = node.objValue("word")
    if (word != null) {
        word.stringValue("words")?.let { return it }
    }
    node.stringValue("words")?.let { return it }
    val rich = node.objValue("rich")
    if (rich != null) {
        val text = rich.stringValue("text") ?: rich.stringValue("orig_text")
        val orig = rich.stringValue("orig_text")
        if (text != null) {
            val type = rich.stringValue("type").orEmpty()
            if (type.contains("WEB") && orig != null && orig != text && orig.startsWith("http")) {
                return "$text ($orig)"
            }
            return text
        }
    }
    val emoji = node.objValue("emoji")
    if (emoji != null) {
        emoji.stringValue("text")?.let { return it }
    }
    node.stringValue("text")?.let { return it }
    node.arrayValue("nodes")?.let { nodes ->
        val joined = nodes.joinToString("") { extractTextFromNode(it).orEmpty() }
        if (joined.isNotBlank()) return joined
    }
    val formula = node.objValue("formula")
    if (formula != null) {
        formula.stringValue("latex")?.let { return "$it " }
        formula.stringValue("text")?.let { return it }
    }
    return null
}

private fun parseHtmlArticleBody(
    html: String,
    group: String,
    startIndex: Int,
): ParsedParagraphs {
    val document = Jsoup.parse(html)
    val body = document.body()
    val textBlocks = mutableListOf<String>()
    body.select("h1, h2, h3, h4, h5, h6, p, li, blockquote, pre").forEach { element ->
        if (element.tagName() == "li" && element.selectFirst("p") != null) return@forEach
        val value = element.text().trim()
        if (value.isNotEmpty() && value !in textBlocks) textBlocks += value
    }
    if (textBlocks.isEmpty()) {
        val plain = body.text().trim()
        if (plain.isNotEmpty()) textBlocks += plain
    }
    val images = mutableListOf<BilibiliDynamicImage>()
    val blocks = mutableListOf<BilibiliDynamicBlock>()
    textBlocks.forEach { text -> blocks += BilibiliDynamicBlock(type = "text", text = text) }
    var nextIndex = startIndex
    body.select("img").forEach { img ->
        val raw = img.attr("data-src").takeIf { it.isNotBlank() }
            ?: img.attr("src").takeIf { it.isNotBlank() }
            ?: img.attr("data-original").takeIf { it.isNotBlank() }
            ?: return@forEach
        val url = normalizeBilibiliImageUrl(raw) ?: return@forEach
        if (images.any { it.url == url }) return@forEach
        val caption = img.attr("alt").trim().takeIf { it.isNotEmpty() }
        val image = BilibiliDynamicImage(
            index = nextIndex,
            url = url,
            caption = caption,
            group = group,
        )
        images += image
        blocks += BilibiliDynamicBlock(type = "image", imageIndexes = listOf(image.index))
        nextIndex++
    }
    return ParsedParagraphs(textBlocks, images, blocks)
}

private fun parseStats(moduleStat: JsonObject?): BilibiliDynamicStats {
    if (moduleStat == null) return BilibiliDynamicStats()
    fun count(key: String): Long? {
        val value = moduleStat[key] as? JsonObject ?: return null
        return value.longValueOrNull("count")
    }
    return BilibiliDynamicStats(
        like = count("like") ?: 0,
        comment = count("comment") ?: 0,
        forward = count("forward") ?: 0,
        coin = count("coin"),
        favorite = count("favorite"),
    )
}

private fun parseImageObject(
    obj: JsonObject,
    index: Int,
    group: String,
): BilibiliDynamicImage? {
    val rawUrl = obj.stringValue("url")
        ?: obj.stringValue("src")
        ?: obj.stringValue("img_src")
        ?: return null
    val url = normalizeBilibiliImageUrl(rawUrl) ?: return null
    val width = obj.intValueOrNull("width") ?: obj.stringValue("width")?.toIntOrNull()
    val height = obj.intValueOrNull("height") ?: obj.stringValue("height")?.toIntOrNull()
    val sizeRaw = obj.doubleValueOrNull("size") ?: obj.stringValue("size")?.toDoubleOrNull()
    val sizeBytes = sizeRaw?.takeIf { it > 0 && it.isFinite() }?.let { (it * 1024).roundToLong() }
    val caption = obj.stringValue("comment")
        ?: obj.stringValue("caption")
        ?: obj.stringValue("alt")
    return BilibiliDynamicImage(
        index = index,
        url = url,
        width = width?.takeIf { it > 0 },
        height = height?.takeIf { it > 0 },
        sizeBytes = sizeBytes,
        caption = caption?.trim()?.takeIf { it.isNotEmpty() },
        group = group,
        liveUrl = obj.stringValue("live_url")?.let(::normalizeBilibiliImageUrl),
    )
}

private fun collectRichMeta(
    nodes: List<JsonElement>,
    topics: MutableList<String>,
    mentions: MutableList<String>,
) {
    nodes.forEach { element ->
        val node = element as? JsonObject ?: return@forEach
        val type = node.stringValue("type").orEmpty()
        val text = node.stringValue("text") ?: node.stringValue("orig_text") ?: return@forEach
        when {
            type.endsWith("_TOPIC") -> {
                val topic = text.trim().trim('#').trim()
                if (topic.isNotEmpty() && topic !in topics) topics += topic
            }
            type.endsWith("_AT") -> {
                val mention = text.trim().trimStart('@').trim()
                if (mention.isNotEmpty() && mention !in mentions) mentions += mention
            }
        }
    }
}

private fun dynamicTypeLabel(type: String?, hasImages: Boolean, hasTitle: Boolean): String = when (type) {
    "DYNAMIC_TYPE_WORD" -> "纯文字"
    "DYNAMIC_TYPE_DRAW" -> "图文"
    "DYNAMIC_TYPE_FORWARD" -> "转发"
    "DYNAMIC_TYPE_ARTICLE" -> "专栏"
    "DYNAMIC_TYPE_AV" -> "视频投稿"
    "DYNAMIC_TYPE_UGC_SEASON" -> "合集更新"
    "DYNAMIC_TYPE_PGC", "DYNAMIC_TYPE_PGC_UNION", "DYNAMIC_TYPE_MEDIALIST" -> "番剧/媒体"
    "DYNAMIC_TYPE_LIVE", "DYNAMIC_TYPE_LIVE_RCMD" -> "直播"
    "DYNAMIC_TYPE_MUSIC" -> "音频"
    "DYNAMIC_TYPE_COURSES", "DYNAMIC_TYPE_COURSES_SEASON", "DYNAMIC_TYPE_COURSES_BATCH" -> "课程"
    "DYNAMIC_TYPE_COMMON_SQUARE", "DYNAMIC_TYPE_COMMON_VERTICAL" -> "动态"
    else -> when {
        hasTitle -> "专栏"
        hasImages -> "图文"
        else -> "动态"
    }
}

/** Normalize a Bilibili image URL to HTTPS and reject hosts outside the image CDN allowlist. */
internal fun normalizeBilibiliImageUrl(raw: String): String? {
    val value = raw.trim()
    if (value.isEmpty()) return null
    val normalized = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://", ignoreCase = true) -> "https://" + value.substring(7)
        value.startsWith("https://", ignoreCase = true) -> value
        else -> return null
    }
    val url = normalized.toHttpUrlOrNull() ?: return null
    if (!url.isHttps) return null
    val host = url.host.lowercase()
    val allowed = host == "hdslb.com" || host.endsWith(".hdslb.com") ||
        host == "bilibili.com" || host.endsWith(".bilibili.com") ||
        host == "biliimg.com" || host.endsWith(".biliimg.com")
    return if (allowed) url.toString() else null
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.longValue(key: String): Long? =
    (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }

private fun JsonObject.longValueOrNull(key: String): Long? = longValue(key)

private fun JsonObject.intValueOrNull(key: String): Int? =
    (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }

private fun JsonObject.doubleValueOrNull(key: String): Double? =
    (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

private fun JsonObject.objValue(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arrayValue(key: String): JsonArray? = this[key] as? JsonArray

private fun String.limitText(max: Int = 8000): String =
    if (length <= max) this else take(max - 1) + "…"
