package me.rerere.rikkahub.data.bilibili

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class BilibiliTarget(
    val bvid: String? = null,
    val aid: Long? = null,
    val pageHint: Int? = null,
) {
    init {
        require(bvid != null || aid != null)
    }
}

/** Target kinds supported by the dynamic / opus / article reader. */
internal sealed interface BilibiliContentTarget {
    data class Dynamic(val id: String, val opusHint: Boolean = false) : BilibiliContentTarget
    data class Article(val cvId: String) : BilibiliContentTarget
    data class ShortLink(val url: String) : BilibiliContentTarget
}

private val BvPattern = Regex("""BV[0-9A-Za-z]{10}""")
private val AvPattern = Regex("""(?i)^av(\d+)""")
private val BilibiliVideoHosts = setOf("www.bilibili.com", "bilibili.com", "m.bilibili.com")
private val BilibiliContentHosts = setOf("www.bilibili.com", "bilibili.com", "m.bilibili.com", "t.bilibili.com")
private val BilibiliShortHosts = setOf("b23.tv")
private val NumericIdPattern = Regex("""^\d{5,30}$""")
private val CvPattern = Regex("""(?i)^cv(\d{1,20})$""")

internal fun parseBilibiliTarget(input: String): BilibiliTarget {
    val value = input.trim()
    if (value.startsWith("BV", ignoreCase = false) && BvPattern.matches(value)) {
        return BilibiliTarget(bvid = value)
    }
    AvPattern.matchEntire(value)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        return BilibiliTarget(aid = it)
    }

    val url = value.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("需要 BV 号、av 号或包含它们的完整 B 站视频 URL")
    require(url.isHttps && url.host in BilibiliVideoHosts) {
        "仅支持 HTTPS 的 B 站视频链接"
    }
    val segments = url.pathSegments
    require(segments.size >= 2 && segments[0] == "video") {
        "B 站视频链接路径无效"
    }
    val videoId = segments[1]
    val pageHint = url.queryParameter("p")?.toIntOrNull()?.takeIf { it > 0 }
    if (BvPattern.matches(videoId)) {
        return BilibiliTarget(bvid = videoId, pageHint = pageHint)
    }
    AvPattern.matchEntire(videoId)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        return BilibiliTarget(aid = it, pageHint = pageHint)
    }
    throw IllegalArgumentException("需要 BV 号、av 号或包含它们的完整 B 站视频 URL")
}

/**
 * Parse a dynamic / opus / article input. Unlike [parseBilibiliTarget] this also accepts
 * t.bilibili.com, /opus/<id>, /read/cv<id> and b23.tv short links. Short links are returned as
 * [BilibiliContentTarget.ShortLink] and must be resolved through HTTPS redirects by the caller.
 */
internal fun parseBilibiliContentTarget(input: String): BilibiliContentTarget {
    val value = input.trim()
    require(value.isNotEmpty()) { "需要动态 ID、Opus ID、专栏链接或 B 站动态链接" }
    if (NumericIdPattern.matches(value)) {
        return BilibiliContentTarget.Dynamic(id = value)
    }
    CvPattern.matchEntire(value)?.groupValues?.getOrNull(1)?.let { cv ->
        return BilibiliContentTarget.Article(cvId = cv)
    }
    val normalized = normalizeBilibiliContentInput(value)
    val url = normalized.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("输入不是有效的 B 站动态 / Opus / 专栏链接")
    require(url.isHttps) { "仅支持 HTTPS 的 B 站链接" }
    val host = url.host.lowercase()
    if (host in BilibiliShortHosts) {
        require(url.encodedPath.length > 1) { "b23.tv 短链缺少路径" }
        return BilibiliContentTarget.ShortLink(url.toString())
    }
    require(host in BilibiliContentHosts) { "仅支持 B 站动态、Opus、专栏或 b23.tv 短链" }
    val segments = url.pathSegments.filter { it.isNotEmpty() }
    if (host == "t.bilibili.com") {
        val id = segments.firstOrNull()
        require(id != null && NumericIdPattern.matches(id)) { "t.bilibili.com 链接缺少有效动态 ID" }
        return BilibiliContentTarget.Dynamic(id = id)
    }
    if (segments.size >= 2 && segments[0] == "opus" && NumericIdPattern.matches(segments[1])) {
        return BilibiliContentTarget.Dynamic(id = segments[1], opusHint = true)
    }
    if (segments.size >= 2 && segments[0] == "dynamic" && NumericIdPattern.matches(segments[1])) {
        return BilibiliContentTarget.Dynamic(id = segments[1])
    }
    if (segments.size >= 2 && segments[0] == "read") {
        CvPattern.matchEntire(segments[1])?.groupValues?.getOrNull(1)?.let { cv ->
            return BilibiliContentTarget.Article(cvId = cv)
        }
    }
    if (segments.firstOrNull() == "video") {
        throw IllegalArgumentException("这是视频链接，请改用 bilibili_video / bilibili_video_get")
    }
    throw IllegalArgumentException("链接路径不是支持的动态、Opus 或专栏地址: $value")
}

private fun normalizeBilibiliContentInput(value: String): String {
    if (value.startsWith("https://", ignoreCase = true)) return value
    if (value.startsWith("http://", ignoreCase = true)) {
        throw IllegalArgumentException("仅支持 HTTPS 的 B 站链接")
    }
    if (value.startsWith("//")) return "https:$value"
    val lower = value.lowercase()
    if (lower.startsWith("b23.tv/") ||
        lower.startsWith("bilibili.com/") ||
        lower.startsWith("www.bilibili.com/") ||
        lower.startsWith("m.bilibili.com/") ||
        lower.startsWith("t.bilibili.com/")
    ) {
        return "https://$value"
    }
    if (lower.startsWith("opus/") || lower.startsWith("read/") || lower.startsWith("dynamic/")) {
        return "https://www.bilibili.com/$value"
    }
    throw IllegalArgumentException(
        "需要动态 ID、Opus ID、t.bilibili.com/<id>、bilibili.com/opus/<id>、read/cv<id> 或 b23.tv 短链"
    )
}

/** Validate a redirect hop from a short link or read/cv URL. */
internal fun isAllowedBilibiliRedirect(url: String): Boolean {
    val parsed = url.toHttpUrlOrNull() ?: return false
    if (!parsed.isHttps) return false
    val host = parsed.host.lowercase()
    return host in BilibiliShortHosts || host in BilibiliContentHosts
}
