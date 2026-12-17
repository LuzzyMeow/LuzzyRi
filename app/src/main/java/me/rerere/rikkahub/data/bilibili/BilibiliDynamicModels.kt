package me.rerere.rikkahub.data.bilibili

import kotlinx.serialization.Serializable

@Serializable
data class BilibiliDynamicBundle(
    val state: String = "OK",
    val reason: String? = null,
    val requested: String,
    val resolvedUrl: String? = null,
    val resolvedKind: String? = null,
    val post: BilibiliDynamicPost? = null,
    val images: List<BilibiliDynamicImage> = emptyList(),
    val comments: BilibiliDynamicComments? = null,
    val fetchedAt: String,
    val warnings: List<String> = emptyList(),
    val untrustedContent: Boolean = true,
    val readOnly: Boolean = true,
    val commentType: Int? = null,
    val commentOid: String? = null,
)

@Serializable
data class BilibiliDynamicPost(
    val id: String,
    val type: String? = null,
    val typeLabel: String,
    val authorName: String? = null,
    val authorMid: Long? = null,
    val publishedAt: Long? = null,
    val publishedAtText: String? = null,
    val title: String? = null,
    val text: String,
    val combinedText: String? = null,
    val topics: List<String> = emptyList(),
    val mentions: List<String> = emptyList(),
    val stats: BilibiliDynamicStats = BilibiliDynamicStats(),
    val images: List<BilibiliDynamicImage> = emptyList(),
    val blocks: List<BilibiliDynamicBlock> = emptyList(),
    val canonicalUrl: String? = null,
    val forwardedFrom: BilibiliDynamicPost? = null,
    val majorType: String? = null,
    val extra: BilibiliDynamicExtra? = null,
    val sourceGroup: String = "main",
)

@Serializable
data class BilibiliDynamicStats(
    val like: Long = 0,
    val comment: Long = 0,
    val forward: Long = 0,
    val coin: Long? = null,
    val favorite: Long? = null,
)

@Serializable
data class BilibiliDynamicImage(
    val index: Int,
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
    val sizeBytes: Long? = null,
    val caption: String? = null,
    val group: String = "main",
    val liveUrl: String? = null,
    val localPath: String? = null,
    val localFileName: String? = null,
    val mimeType: String? = null,
    val included: Boolean = false,
    val error: String? = null,
)

@Serializable
data class BilibiliDynamicBlock(
    val type: String,
    val text: String? = null,
    val imageIndexes: List<Int> = emptyList(),
)

@Serializable
data class BilibiliDynamicExtra(
    val videoBvid: String? = null,
    val videoAid: Long? = null,
    val videoTitle: String? = null,
    val videoUrl: String? = null,
    val articleTitle: String? = null,
    val articleUrl: String? = null,
)

@Serializable
data class BilibiliDynamicComments(
    val dynamicId: String,
    val sort: String,
    val page: Int,
    val pageSize: Int,
    val total: Int? = null,
    val hasMore: Boolean = false,
    val items: List<BilibiliComment> = emptyList(),
    val state: String = "OK",
    val reason: String? = null,
    val fetchedAt: String,
    val untrustedContent: Boolean = true,
)
