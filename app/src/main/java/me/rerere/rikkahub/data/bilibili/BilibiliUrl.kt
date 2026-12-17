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

private val BvPattern = Regex("""BV[0-9A-Za-z]{10}""")
private val AvPattern = Regex("""(?i)^av(\d+)""")
private val BilibiliVideoHosts = setOf("www.bilibili.com", "bilibili.com", "m.bilibili.com")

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
