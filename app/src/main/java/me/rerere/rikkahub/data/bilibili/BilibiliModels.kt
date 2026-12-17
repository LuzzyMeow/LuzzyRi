package me.rerere.rikkahub.data.bilibili

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.roundToLong

@Serializable
data class BilibiliVideoBundle(
    val video: BilibiliVideo,
    val subtitle: BilibiliSubtitle? = null,
    val subtitleTracks: List<BilibiliSubtitleTrack> = emptyList(),
    val subtitleState: BilibiliSubtitleState,
    val subtitleReason: String? = null,
    val selectedSubtitleIndex: Int? = null,
    val comments: List<BilibiliComment> = emptyList(),
    val fetchedAt: String,
    val warnings: List<String> = emptyList(),
    val untrustedContent: Boolean = true,
    val requestedPage: Int? = null,
)

@Serializable
data class BilibiliVideo(
    val bvid: String,
    val aid: Long,
    val cid: Long,
    val title: String,
    val description: String,
    val durationSeconds: Long,
    val ownerName: String,
    val ownerMid: Long,
    val viewCount: Long,
    val likeCount: Long,
    val replyCount: Long,
    val pageCount: Int,
    val pages: List<BilibiliVideoPage> = emptyList(),
    val canonicalUrl: String,
    val selectedPage: Int = 1,
    val dimensionWidth: Int? = null,
    val dimensionHeight: Int? = null,
    val pubdate: Long? = null,
    val tname: String? = null,
    val playback: BilibiliPlaybackInfo? = null,
    val selectedPageInfo: BilibiliVideoPage? = null,
)

@Serializable
data class BilibiliVideoPage(
    val cid: Long,
    val page: Int,
    val title: String,
    val durationSeconds: Long,
)

@Serializable
data class BilibiliSubtitle(
    val language: String,
    val label: String,
    val type: String = "UNKNOWN",
    val text: String,
    val segments: List<BilibiliSubtitleSegment> = emptyList(),
    val srt: String = "",
    val vtt: String = "",
    val lineCount: Int,
    val truncated: Boolean,
    val exports: BilibiliSubtitleExports? = null,
)

@Serializable
data class BilibiliSubtitleTrack(
    val language: String,
    val label: String,
    val type: String,
    val aiType: Int? = null,
    val aiStatus: Int? = null,
    val locked: Boolean = false,
)

@Serializable
data class BilibiliSubtitleSegment(
    val startSeconds: Double,
    val endSeconds: Double,
    val content: String,
)

@Serializable
data class BilibiliSubtitleExports(
    val srtUri: String? = null,
    val vttUri: String? = null,
)

@Serializable
enum class BilibiliSubtitleState {
    @SerialName("AVAILABLE") AVAILABLE,
    @SerialName("NOT_REQUESTED") NOT_REQUESTED,
    @SerialName("LOGIN_REQUIRED") LOGIN_REQUIRED,
    @SerialName("NO_TRACK") NO_TRACK,
    @SerialName("LANGUAGE_NOT_FOUND") LANGUAGE_NOT_FOUND,
    @SerialName("READ_FAILED") READ_FAILED,
}

@Serializable
data class BilibiliComment(
    val id: String,
    val user: String,
    val like: Long,
    val message: String,
    val replyCount: Int,
    val replies: List<BilibiliReply>,
    val repliesTruncated: Boolean = false,
)

@Serializable
data class BilibiliReply(
    val id: String,
    val user: String,
    val like: Long,
    val message: String,
)

@Serializable
data class BilibiliSearchResult(
    val query: String,
    val type: String,
    val page: Int,
    val pageSize: Int,
    val total: Int,
    val items: List<BilibiliSearchItem>,
    val state: String = "OK",
    val reason: String? = null,
    val fetchedAt: String,
    val untrustedContent: Boolean = true,
    val snapshotNote: String = "搜索结果与计数为抓取时快照，可能随时间变化",
)

@Serializable
data class BilibiliSearchItem(
    val kind: String,
    val id: String,
    val bvid: String? = null,
    val aid: Long? = null,
    val mid: Long? = null,
    val title: String,
    val description: String = "",
    val url: String,
    val author: String? = null,
    val authorId: Long? = null,
    val cover: String? = null,
    val playCount: Long? = null,
    val danmakuCount: Long? = null,
    val durationSeconds: Long? = null,
    val fans: Long? = null,
    val videoCount: Int? = null,
    val pubdate: Long? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
data class BilibiliCommentsResult(
    val videoId: String,
    val sort: String,
    val page: Int,
    val pageSize: Int,
    val keyword: String? = null,
    val rootCommentId: String? = null,
    val items: List<BilibiliComment> = emptyList(),
    val replies: List<BilibiliReply> = emptyList(),
    val total: Int? = null,
    val sourceTotal: Int? = null,
    val hasMore: Boolean = false,
    val sourceHasMore: Boolean = false,
    val fetchedAt: String,
    val state: String = "OK",
    val reason: String? = null,
    val filterScope: String? = null,
    val untrustedContent: Boolean = true,
)

@Serializable
data class BilibiliDanmakuResult(
    val videoId: String,
    val cid: Long,
    val page: Int,
    val fromSeconds: Double? = null,
    val toSeconds: Double? = null,
    val keyword: String? = null,
    val totalInRange: Int = 0,
    val filteredCount: Int = 0,
    val returned: Int = 0,
    val truncated: Boolean = false,
    val items: List<BilibiliDanmakuItem> = emptyList(),
    val fetchedAt: String,
    val state: String = "OK",
    val reason: String? = null,
    val source: String = "public_xml",
    val coverageNote: String = "公开 XML 弹幕池快照；不包含已关闭、删除或受保护历史池",
    val untrustedContent: Boolean = true,
)

@Serializable
data class BilibiliDanmakuItem(
    val timeSeconds: Double,
    val mode: Int,
    val fontSize: Int,
    val colorArgb: Long,
    val sentAtMs: Long? = null,
    val pool: Int,
    val userHash: String,
    val rowId: String? = null,
    val text: String,
    val truncated: Boolean = false,
)

@Serializable
data class BilibiliPlaybackInfo(
    val state: String = "NOT_REQUESTED",
    val reason: String? = null,
    val quality: Int? = null,
    val qualityLabel: String? = null,
    val format: String? = null,
    val durationMs: Long? = null,
    val availableQualities: List<Int> = emptyList(),
    val streams: List<BilibiliPlaybackStream> = emptyList(),
    val urlsAvailable: Boolean = false,
    val snapshotNote: String = "播放地址为临时签名地址，会过期；当前工具只读取公开接口返回的元数据，不提供下载行为",
)

@Serializable
data class BilibiliPlaybackStream(
    val order: Int,
    val lengthMs: Long,
    val sizeBytes: Long,
    val url: String,
)

data class BilibiliLoginState(
    val loggedIn: Boolean,
    val userName: String? = null,
    val mid: Long? = null,
    val error: String? = null,
)

data class BilibiliCookieSnapshot(
    val requestCookie: String,
    val hasSession: Boolean,
)

internal fun List<BilibiliSubtitleSegment>.toSrt(): String =
    mapIndexed { index, segment ->
        buildString {
            append(index + 1)
            append('\n')
            append(segment.startSeconds.toTimestamp(','))
            append(" --> ")
            append(segment.endSeconds.toTimestamp(','))
            append('\n')
            append(segment.content)
            append("\n\n")
        }
    }.joinToString("")

internal fun List<BilibiliSubtitleSegment>.toVtt(): String {
    val segments = this
    return buildString {
        append("WEBVTT\n\n")
        segments.forEach { segment ->
            append(segment.startSeconds.toTimestamp('.'))
            append(" --> ")
            append(segment.endSeconds.toTimestamp('.'))
            append('\n')
            append(segment.content)
            append("\n\n")
        }
    }
}

private fun Double.toTimestamp(millisecondsSeparator: Char): String {
    val totalMilliseconds = (coerceAtLeast(0.0) * 1_000.0).roundToLong()
    val hours = totalMilliseconds / 3_600_000
    val minutes = (totalMilliseconds % 3_600_000) / 60_000
    val seconds = (totalMilliseconds % 60_000) / 1_000
    val milliseconds = totalMilliseconds % 1_000
    return String.format(
        Locale.ROOT,
        "%02d:%02d:%02d%c%03d",
        hours,
        minutes,
        seconds,
        millisecondsSeparator,
        milliseconds,
    )
}
