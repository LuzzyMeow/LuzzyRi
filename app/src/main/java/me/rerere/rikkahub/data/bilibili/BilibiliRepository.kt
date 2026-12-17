package me.rerere.rikkahub.data.bilibili

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant

interface BilibiliDataSource {
    suspend fun loadVideo(
        url: String,
        includeSubtitles: Boolean = true,
        includeComments: Boolean = true,
    ): BilibiliVideoBundle

    suspend fun loadVideoDetails(
        url: String,
        page: Int? = null,
        subtitleLanguage: String? = null,
        includeSubtitles: Boolean = true,
        includeComments: Boolean = true,
        includePlayback: Boolean = false,
    ): BilibiliVideoBundle = loadVideo(url, includeSubtitles, includeComments)

    suspend fun loadDynamic(
        input: String,
        includeImages: Boolean = false,
        maxImages: Int = 9,
        maxImageEdge: Int = 1280,
        includeComments: Boolean = false,
        commentsPage: Int = 1,
        commentsPageSize: Int = 20,
        commentsSort: String = "hot",
        saveImage: (suspend (fileName: String, mimeType: String, bytes: ByteArray) -> String?)? = null,
    ): BilibiliDynamicBundle = BilibiliDynamicBundle(
        state = "READ_FAILED",
        reason = "当前 B 站数据源未实现动态/图文读取",
        requested = input,
        fetchedAt = Instant.now().toString(),
    )

    suspend fun search(
        query: String,
        type: String = "video",
        page: Int = 1,
        pageSize: Int = 20,
        order: String? = null,
        duration: String? = null,
    ): BilibiliSearchResult = BilibiliSearchResult(
        query = query,
        type = type,
        page = page,
        pageSize = pageSize,
        total = 0,
        items = emptyList(),
        state = "READ_FAILED",
        reason = "当前 B 站数据源未实现站内搜索",
        fetchedAt = Instant.now().toString(),
    )

    suspend fun loadComments(
        url: String,
        page: Int = 1,
        pageSize: Int = 20,
        sort: String = "hot",
        keyword: String? = null,
        rootCommentId: String? = null,
        repliesPage: Int = 1,
        repliesPageSize: Int = 20,
        repliesPerRoot: Int = 2,
    ): BilibiliCommentsResult {
        val bundle = loadVideo(url, includeSubtitles = false, includeComments = true)
        val keywordFilter = keyword?.trim()?.takeIf { it.isNotEmpty() }
        if (rootCommentId != null) {
            val root = bundle.comments.firstOrNull { it.id == rootCommentId }
                ?: return BilibiliCommentsResult(
                    videoId = bundle.video.bvid,
                    sort = sort,
                    page = repliesPage,
                    pageSize = repliesPageSize,
                    rootCommentId = rootCommentId,
                    fetchedAt = bundle.fetchedAt,
                    state = "NOT_FOUND",
                    reason = "当前数据源未返回该评论楼层",
                )
            val filtered = keywordFilter?.let { kw ->
                root.replies.filter { it.message.contains(kw, ignoreCase = true) || it.user.contains(kw, true) }
            } ?: root.replies
            val from = (repliesPage - 1).coerceAtLeast(0) * repliesPageSize
            val pageReplies = filtered.drop(from).take(repliesPageSize)
            return BilibiliCommentsResult(
                videoId = bundle.video.bvid,
                sort = sort,
                page = repliesPage,
                pageSize = repliesPageSize,
                keyword = keywordFilter,
                rootCommentId = rootCommentId,
                replies = pageReplies,
                total = root.replyCount,
                hasMore = from + pageReplies.size < filtered.size,
                fetchedAt = bundle.fetchedAt,
                filterScope = keywordFilter?.let { "current_available_replies" },
            )
        }
        val filtered = if (keywordFilter == null) {
            bundle.comments
        } else {
            bundle.comments.mapNotNull { comment ->
                val rootMatch = comment.message.contains(keywordFilter, true) ||
                    comment.user.contains(keywordFilter, true)
                val matchingReplies = comment.replies.filter {
                    it.message.contains(keywordFilter, true) || it.user.contains(keywordFilter, true)
                }
                when {
                    rootMatch -> comment
                    matchingReplies.isNotEmpty() -> comment.copy(replies = matchingReplies, repliesTruncated = true)
                    else -> null
                }
            }
        }
        val from = (page - 1).coerceAtLeast(0) * pageSize
        val pageItems = filtered.drop(from).take(pageSize)
        return BilibiliCommentsResult(
            videoId = bundle.video.bvid,
            sort = sort,
            page = page,
            pageSize = pageSize,
            keyword = keywordFilter,
            items = pageItems,
            total = bundle.video.replyCount.toInt(),
            hasMore = from + pageItems.size < bundle.video.replyCount,
            fetchedAt = bundle.fetchedAt,
            filterScope = keywordFilter?.let { "current_page" },
        )
    }

    suspend fun loadSubtitle(
        url: String,
        page: Int? = null,
        language: String? = null,
    ): BilibiliVideoBundle = loadVideoDetails(
        url = url,
        page = page,
        subtitleLanguage = language,
        includeSubtitles = true,
        includeComments = false,
        includePlayback = false,
    )

    suspend fun loadDanmaku(
        url: String,
        page: Int? = null,
        fromSeconds: Double? = null,
        toSeconds: Double? = null,
        keyword: String? = null,
        limit: Int = 200,
    ): BilibiliDanmakuResult = BilibiliDanmakuResult(
        videoId = url,
        cid = 0L,
        page = page ?: 1,
        fromSeconds = fromSeconds,
        toSeconds = toSeconds,
        keyword = keyword,
        fetchedAt = Instant.now().toString(),
        state = "READ_FAILED",
        reason = "当前 B 站数据源未实现弹幕读取",
    )

    suspend fun loginState(): BilibiliLoginState
    suspend fun flushCookies()
    suspend fun logout()
}

internal class BilibiliRepository(
    private val http: BilibiliHttp,
    private val wbi: BilibiliWbi,
    private val cookies: BilibiliCookieStore,
    private val now: () -> Instant = { Instant.now() },
) : BilibiliDataSource {
    override suspend fun loadVideo(
        url: String,
        includeSubtitles: Boolean,
        includeComments: Boolean,
    ): BilibiliVideoBundle = loadVideoDetails(
        url = url,
        page = null,
        subtitleLanguage = null,
        includeSubtitles = includeSubtitles,
        includeComments = includeComments,
        includePlayback = false,
    )

    override suspend fun loadVideoDetails(
        url: String,
        page: Int?,
        subtitleLanguage: String?,
        includeSubtitles: Boolean,
        includeComments: Boolean,
        includePlayback: Boolean,
    ): BilibiliVideoBundle {
        val target = parseBilibiliTarget(url)
        val cookie = cookies.snapshot()
        val view = getView(target, cookie.requestCookie)
        val baseVideo = view.toVideo()
        val selectedPageNo = page ?: target.pageHint ?: 1
        val selectedPage = requireVideoPage(baseVideo, selectedPageNo)
        val playback = if (includePlayback) {
            loadPlayback(baseVideo.bvid, selectedPage.cid, cookie.requestCookie)
        } else {
            BilibiliPlaybackInfo(state = "NOT_REQUESTED")
        }
        val video = baseVideo.copy(
            cid = selectedPage.cid,
            selectedPage = selectedPage.page,
            selectedPageInfo = selectedPage,
            playback = playback,
        )
        val comments = if (includeComments) {
            loadCommentsPage(
                video = video,
                cookie = cookie.requestCookie,
                page = 1,
                pageSize = MAX_ROOT_COMMENTS,
                sort = "hot",
                keyword = null,
                rootCommentId = null,
                repliesPage = 1,
                repliesPageSize = MAX_REPLIES_PER_ROOT,
            ).items.map { comment ->
                // 旧版 bundle 每楼最多附带两条回复
                comment.copy(
                    replies = comment.replies.take(MAX_REPLIES_PER_ROOT),
                    repliesTruncated = comment.replyCount > comment.replies.take(MAX_REPLIES_PER_ROOT).size,
                )
            }
        } else {
            emptyList()
        }
        val subtitle = if (includeSubtitles) {
            loadSubtitle(video, cookie, subtitleLanguage)
        } else {
            SubtitleResult(BilibiliSubtitleState.NOT_REQUESTED, null)
        }
        return BilibiliVideoBundle(
            video = video,
            subtitle = subtitle.subtitle,
            subtitleTracks = subtitle.tracks,
            subtitleState = subtitle.state,
            subtitleReason = subtitle.reason,
            selectedSubtitleIndex = subtitle.selectedIndex,
            comments = comments,
            fetchedAt = now().toString(),
            requestedPage = page ?: target.pageHint,
        )
    }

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
        val fetchedAt = now().toString()
        var resolvedUrl: String? = null
        try {
            val value = input.trim()
            require(value.isNotEmpty()) { "url 不能为空" }
            require(maxImages in 1..9) { "max_images 必须在 1-9 之间" }
            require(maxImageEdge in 320..2560) { "max_image_edge 必须在 320-2560 之间" }
            require(commentsPage in 1..1000) { "comments_page 必须在 1-1000 之间" }
            require(commentsPageSize in 1..50) { "comments_page_size 必须在 1-50 之间" }
            val sort = commentsSort.lowercase()
            require(sort in setOf("hot", "time")) { "comments_sort 必须为 hot/time" }

            var current = value
            var target = parseBilibiliContentTarget(current)
            var hops = 0
            while (target is BilibiliContentTarget.ShortLink) {
                if (++hops > MAX_SHORT_REDIRECTS) error("短链重定向次数过多")
                val next = http.resolveRedirect(target.url)
                    ?: error("短链未返回可解析的重定向地址：${target.url}")
                require(isAllowedBilibiliRedirect(next)) { "短链重定向到不受支持的地址" }
                current = next
                target = parseBilibiliContentTarget(next)
            }
            resolvedUrl = current
            val cookie = cookies.snapshot().requestCookie
            val parsed = when (target) {
                is BilibiliContentTarget.Dynamic -> loadDynamicById(
                    id = target.id,
                    requestedUrl = current,
                    cookie = cookie,
                    preferOpusHtml = target.opusHint,
                )
                is BilibiliContentTarget.Article -> loadArticleById(target.cvId, cookie)
                is BilibiliContentTarget.ShortLink -> error("短链未解析完成")
            }
            resolvedUrl = parsed.post.canonicalUrl?.takeIf { it.startsWith("https://") } ?: resolvedUrl
            val warnings = mutableListOf<String>()
            var images = parsed.images
            if (includeImages && images.isNotEmpty()) {
                if (saveImage == null) {
                    warnings += "当前未启用本地图片保存，仅返回配图元数据与原图 URL"
                } else {
                    if (images.size > maxImages) {
                        warnings += "配图共 ${images.size} 张，本次按 max_images=$maxImages 下载前 $maxImages 张；其余图片仍列出原图 URL"
                    }
                    val safeId = parsed.post.id.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
                        .ifBlank { "dynamic" }
                    images = images.map { image ->
                        if (image.index > maxImages) return@map image
                        try {
                            val rawBytes = http.getBytes(image.url, MAX_DYNAMIC_IMAGE_BYTES)
                            val prepared = prepareDynamicImage(rawBytes, image.url, maxImageEdge)
                            val fileName = "bilibili_dynamic_${safeId}_${image.index}.${prepared.extension}"
                            val localPath = saveImage(fileName, prepared.mimeType, prepared.bytes)
                                ?: error("本地保存图片失败")
                            image.copy(
                                localPath = localPath,
                                localFileName = fileName,
                                mimeType = prepared.mimeType,
                                included = true,
                                error = null,
                            )
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            warnings += "第 ${image.index} 张配图下载失败：${safeErrorMessage(error)}"
                            image.copy(included = false, error = safeErrorMessage(error))
                        }
                    }
                }
            }
            val postWithImages = replacePostImages(parsed.post, images.associateBy { it.index })
            val comments = if (includeComments) {
                try {
                    loadDynamicComments(
                        dynamicId = parsed.commentOid,
                        commentType = parsed.commentType,
                        page = commentsPage,
                        pageSize = commentsPageSize,
                        sort = sort,
                        cookie = cookie,
                        fetchedAt = fetchedAt,
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    BilibiliDynamicComments(
                        dynamicId = parsed.commentOid,
                        sort = sort,
                        page = commentsPage,
                        pageSize = commentsPageSize,
                        state = "READ_FAILED",
                        reason = safeErrorMessage(error),
                        fetchedAt = fetchedAt,
                    )
                }
            } else {
                null
            }
            val kind = when (target) {
                is BilibiliContentTarget.Article -> "article"
                is BilibiliContentTarget.Dynamic -> if (target.opusHint) "opus" else "dynamic"
                else -> "dynamic"
            }
            return BilibiliDynamicBundle(
                state = "OK",
                requested = input,
                resolvedUrl = resolvedUrl,
                resolvedKind = kind,
                post = postWithImages,
                images = images,
                comments = comments,
                fetchedAt = fetchedAt,
                warnings = warnings,
                commentType = parsed.commentType,
                commentOid = parsed.commentOid,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return BilibiliDynamicBundle(
                state = if (error is IllegalArgumentException) "INVALID_ARGUMENT" else "READ_FAILED",
                reason = safeErrorMessage(error),
                requested = input,
                resolvedUrl = resolvedUrl,
                fetchedAt = fetchedAt,
            )
        }
    }

    private suspend fun loadDynamicById(
        id: String,
        requestedUrl: String,
        cookie: String,
        preferOpusHtml: Boolean,
    ): ParsedDynamic {
        val detailBody = try {
            http.getJson(DYNAMIC_DETAIL_URL, mapOf("id" to id), cookie)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            null
        }
        val apiParsed = detailBody?.let { parseDynamicDetailResponse(it, requestedUrl, id) }
        val apiIncomplete = apiParsed == null || (
            apiParsed.post.text.isBlank() &&
                apiParsed.post.forwardedFrom == null &&
                (apiParsed.post.type == "DYNAMIC_TYPE_DRAW" ||
                    apiParsed.post.type == "DYNAMIC_TYPE_ARTICLE" ||
                    apiParsed.post.majorType == "MAJOR_TYPE_OPUS")
            )
        if (!preferOpusHtml && !apiIncomplete && apiParsed != null) return apiParsed
        val opusUrl = "https://www.bilibili.com/opus/$id"
        val html = try {
            http.getText(opusUrl, cookie)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            null
        }
        val opusParsed = html?.let { parseOpusHtmlPage(it, opusUrl, id) }
        if (opusParsed != null) {
            return if (apiParsed != null && !preferOpusHtml) {
                mergeOpusAndApi(opusParsed, apiParsed)
            } else if (apiParsed != null) {
                mergeOpusAndApi(opusParsed, apiParsed)
            } else {
                opusParsed
            }
        }
        if (apiParsed != null) return apiParsed
        val detailMessage = detailBody?.get("message")?.jsonPrimitive?.contentOrNull
        error("无法读取动态 $id" + (detailMessage?.let { "：$it" } ?: ""))
    }

    private suspend fun loadArticleById(cvId: String, cookie: String): ParsedDynamic {
        val viewBody = try {
            http.getJson(ARTICLE_VIEW_URL, mapOf("id" to cvId), cookie)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            null
        }
        val fromApi = viewBody?.let { parseArticleViewResponse(it, cvId) }
        if (fromApi != null && (fromApi.post.text.length >= 100 || fromApi.images.isNotEmpty())) {
            return fromApi
        }
        val readUrl = "https://www.bilibili.com/read/cv$cvId/"
        var finalUrl = readUrl
        val redirect = try {
            http.resolveRedirect(readUrl)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            null
        }
        if (!redirect.isNullOrBlank() && isAllowedBilibiliRedirect(redirect)) {
            finalUrl = redirect
            val target = runCatching { parseBilibiliContentTarget(redirect) }.getOrNull()
            if (target is BilibiliContentTarget.Dynamic) {
                return loadDynamicById(target.id, redirect, cookie, preferOpusHtml = true)
            }
        }
        val html = try {
            http.getText(finalUrl, cookie)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val next = try {
                http.resolveRedirect(finalUrl)
            } catch (inner: CancellationException) {
                throw inner
            } catch (inner: Exception) {
                null
            }?.takeIf(::isAllowedBilibiliRedirect)
            if (next != null) {
                val target = runCatching { parseBilibiliContentTarget(next) }.getOrNull()
                if (target is BilibiliContentTarget.Dynamic) {
                    return loadDynamicById(target.id, next, cookie, preferOpusHtml = true)
                }
                http.getText(next, cookie)
            } else {
                throw error
            }
        }
        val parsed = parseOpusHtmlPage(html, finalUrl, cvId)
            ?: parseFallbackArticleHtml(html, cvId)
        return parsed ?: fromApi ?: error("无法解析专栏 cv$cvId")
    }

    private suspend fun loadDynamicComments(
        dynamicId: String,
        commentType: Int,
        page: Int,
        pageSize: Int,
        sort: String,
        cookie: String,
        fetchedAt: String,
    ): BilibiliDynamicComments {
        val sortCode = if (sort == "time") "0" else "2"
        val body = http.getJson(
            DYNAMIC_COMMENT_URL,
            mapOf(
                "type" to commentType.toString(),
                "oid" to dynamicId,
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
                "sort" to sortCode,
            ),
            cookie,
        )
        return parseDynamicCommentsResponse(body, dynamicId, sort, page, pageSize, fetchedAt)
    }

    private fun mergeOpusAndApi(opus: ParsedDynamic, api: ParsedDynamic): ParsedDynamic {
        val images = if (opus.images.isNotEmpty()) opus.images else api.images
        val blocks = if (opus.post.blocks.isNotEmpty()) opus.post.blocks else api.post.blocks
        val post = opus.post.copy(
            authorName = opus.post.authorName ?: api.post.authorName,
            authorMid = opus.post.authorMid ?: api.post.authorMid,
            publishedAt = opus.post.publishedAt ?: api.post.publishedAt,
            publishedAtText = opus.post.publishedAtText ?: api.post.publishedAtText,
            title = opus.post.title ?: api.post.title,
            text = opus.post.text.ifBlank { api.post.text },
            combinedText = opus.post.combinedText?.takeIf { it.isNotBlank() }
                ?: api.post.combinedText?.takeIf { it.isNotBlank() }
                ?: opus.post.text.ifBlank { api.post.text },
            stats = if (opus.post.stats == BilibiliDynamicStats()) api.post.stats else opus.post.stats,
            images = images,
            blocks = blocks,
            forwardedFrom = opus.post.forwardedFrom ?: api.post.forwardedFrom,
            majorType = opus.post.majorType ?: api.post.majorType,
            extra = opus.post.extra ?: api.post.extra,
        )
        return opus.copy(post = post, images = images)
    }

    private fun replacePostImages(
        post: BilibiliDynamicPost,
        imagesByIndex: Map<Int, BilibiliDynamicImage>,
    ): BilibiliDynamicPost = post.copy(
        images = post.images.map { imagesByIndex[it.index] ?: it },
        forwardedFrom = post.forwardedFrom?.let { replacePostImages(it, imagesByIndex) },
    )

    override suspend fun loginState(): BilibiliLoginState {
        val body = try {
            http.getJson(
                NAV_URL,
                cookie = cookies.cookieHeader(),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return BilibiliLoginState(false, error = safeErrorMessage(error))
        }
        if (body["code"]?.jsonPrimitive?.intOrNull == BILI_ACCOUNT_NOT_LOGGED_IN) {
            return BilibiliLoginState(false)
        }
        body.requireOk()
        val data = body["data"]?.jsonObject
        return BilibiliLoginState(
            loggedIn = data?.get("isLogin")?.jsonPrimitive?.contentOrNull == "true",
            userName = data?.get("uname")?.jsonPrimitive?.contentOrNull,
            mid = data?.get("mid")?.jsonPrimitive?.longOrNull,
        )
    }

    override suspend fun flushCookies() = cookies.flush()

    override suspend fun logout() = cookies.clearAuthCookies()

    private suspend fun getView(target: BilibiliTarget, cookie: String): JsonObject {
        val params = if (target.bvid != null) {
            mapOf("bvid" to target.bvid)
        } else {
            mapOf("aid" to requireNotNull(target.aid).toString())
        }
        val body = http.getJson(
            "https://api.bilibili.com/x/web-interface/wbi/view",
            wbi.sign(http, cookie, params),
            cookie,
        )
        body.requireOk()
        return body["data"]?.jsonObject ?: error("B站视频数据为空")
    }

    override suspend fun search(
        query: String,
        type: String,
        page: Int,
        pageSize: Int,
        order: String?,
        duration: String?,
    ): BilibiliSearchResult {
        val keyword = query.trim()
        require(keyword.isNotEmpty()) { "搜索关键词不能为空" }
        val searchType = when (type.lowercase()) {
            "video" -> "video"
            "user", "up", "bili_user" -> "bili_user"
            "live", "live_room", "live_user" -> "live"
            "bangumi", "media_bangumi", "anime" -> "media_bangumi"
            else -> error("不支持的搜索类型：$type")
        }
        require(page in 1..1000) { "page 必须在 1-1000 之间" }
        require(pageSize in 1..50) { "page_size 必须在 1-50 之间" }
        val cookie = cookies.snapshot()
        val params = linkedMapOf(
            "search_type" to searchType,
            "keyword" to keyword,
            "page" to page.toString(),
            "page_size" to pageSize.toString(),
        )
        order?.takeIf { it.isNotBlank() }?.let { params["order"] = it.lowercase() }
        if (searchType == "video") {
            duration?.takeIf { it.isNotBlank() }?.let { params["duration"] = mapSearchDuration(it) }
        }
        val body = http.getJson(
            "https://api.bilibili.com/x/web-interface/wbi/search/type",
            wbi.sign(http, cookie.requestCookie, params),
            cookie.requestCookie,
        )
        body.requireOk()
        val data = body["data"]?.jsonObject ?: error("B站搜索结果为空")
        val items = data.array("result").mapNotNull { it.toSearchItem(searchType) }
        val total = data.long("numResults").toInt().takeIf { it > 0 } ?: items.size
        return BilibiliSearchResult(
            query = keyword,
            type = searchType,
            page = params.getValue("page").toInt(),
            pageSize = params.getValue("page_size").toInt(),
            total = total,
            items = items,
            fetchedAt = now().toString(),
        )
    }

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
    ): BilibiliCommentsResult {
        require(page in 1..1000) { "page 必须在 1-1000 之间" }
        require(pageSize in 1..50) { "page_size 必须在 1-50 之间" }
        require(repliesPage in 1..1000) { "replies_page 必须在 1-1000 之间" }
        require(repliesPageSize in 1..50) { "replies_page_size 必须在 1-50 之间" }
        require(repliesPerRoot in 0..20) { "replies_per_root 必须在 0-20 之间" }
        require(sort.lowercase() in setOf("hot", "time", "replies")) {
            "sort 必须为 hot/time/replies"
        }
        val target = parseBilibiliTarget(url)
        val cookie = cookies.snapshot()
        val view = getView(target, cookie.requestCookie)
        return loadCommentsPage(
            video = view.toVideo(),
            cookie = cookie.requestCookie,
            page = page,
            pageSize = pageSize,
            sort = sort.lowercase(),
            keyword = keyword,
            rootCommentId = rootCommentId,
            repliesPage = repliesPage,
            repliesPageSize = repliesPageSize,
            repliesPerRoot = repliesPerRoot,
        )
    }

    override suspend fun loadDanmaku(
        url: String,
        page: Int?,
        fromSeconds: Double?,
        toSeconds: Double?,
        keyword: String?,
        limit: Int,
    ): BilibiliDanmakuResult {
        require(limit in 1..1000) { "limit 必须在 1-1000 之间" }
        if (page != null) require(page in 1..1000) { "page 必须在 1-1000 之间" }
        if (fromSeconds != null) require(fromSeconds >= 0.0) { "from_seconds 不能小于 0" }
        if (toSeconds != null) require(toSeconds >= 0.0) { "to_seconds 不能小于 0" }
        if (fromSeconds != null && toSeconds != null) {
            require(fromSeconds <= toSeconds) { "from_seconds 不能大于 to_seconds" }
        }
        val target = parseBilibiliTarget(url)
        val cookie = cookies.snapshot()
        val fetchedAt = now().toString()
        val selectedPageNo = page ?: target.pageHint ?: 1
        val baseVideo = getView(target, cookie.requestCookie).toVideo()
        val selected = runCatching { requireVideoPage(baseVideo, selectedPageNo) }.getOrElse { error ->
            return BilibiliDanmakuResult(
                videoId = baseVideo.bvid,
                cid = baseVideo.cid,
                page = selectedPageNo,
                fromSeconds = fromSeconds,
                toSeconds = toSeconds,
                keyword = keyword,
                fetchedAt = fetchedAt,
                state = "INVALID_ARGUMENT",
                reason = safeErrorMessage(error),
            )
        }
        if (fromSeconds != null && toSeconds != null && fromSeconds > toSeconds) {
            return BilibiliDanmakuResult(
                videoId = baseVideo.bvid,
                cid = selected.cid,
                page = selected.page,
                fromSeconds = fromSeconds,
                toSeconds = toSeconds,
                keyword = keyword,
                fetchedAt = fetchedAt,
                state = "INVALID_ARGUMENT",
                reason = "from_seconds 不能大于 to_seconds",
            )
        }
        return try {
            val xml = http.getText("https://comment.bilibili.com/${selected.cid}.xml")
            require(looksLikeDanmakuXml(xml)) {
                "弹幕响应不是有效的 B 站 XML（可能被风控页或错误页替代）"
            }
            val all = parseDanmakuXml(xml)
            val inTime = all.filter { item ->
                (fromSeconds == null || item.timeSeconds >= fromSeconds) &&
                    (toSeconds == null || item.timeSeconds <= toSeconds)
            }
            val keywordFilter = keyword?.trim()?.takeIf { it.isNotEmpty() }
            val filtered = if (keywordFilter == null) {
                inTime
            } else {
                inTime.filter { it.text.contains(keywordFilter, ignoreCase = true) }
            }
            val limited = filtered.take(limit.coerceIn(1, 1000))
            BilibiliDanmakuResult(
                videoId = baseVideo.bvid,
                cid = selected.cid,
                page = selected.page,
                fromSeconds = fromSeconds,
                toSeconds = toSeconds,
                keyword = keywordFilter,
                totalInRange = inTime.size,
                filteredCount = filtered.size,
                returned = limited.size,
                truncated = filtered.size > limited.size,
                items = limited,
                fetchedAt = fetchedAt,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            BilibiliDanmakuResult(
                videoId = baseVideo.bvid,
                cid = selected.cid,
                page = selected.page,
                fromSeconds = fromSeconds,
                toSeconds = toSeconds,
                keyword = keyword,
                fetchedAt = fetchedAt,
                state = "READ_FAILED",
                reason = safeErrorMessage(error),
            )
        }
    }

    private suspend fun loadCommentsPage(
        video: BilibiliVideo,
        cookie: String,
        page: Int,
        pageSize: Int,
        sort: String,
        keyword: String?,
        rootCommentId: String?,
        repliesPage: Int,
        repliesPageSize: Int,
        repliesPerRoot: Int = 2,
    ): BilibiliCommentsResult {
        val keywordFilter = keyword?.trim()?.takeIf { it.isNotEmpty() }
        val fetchedAt = now().toString()
        val videoId = video.bvid.ifBlank { "av${video.aid}" }
        if (rootCommentId != null) {
            val repliesResult = loadRepliesPage(
                aid = video.aid,
                rootId = rootCommentId,
                cookie = cookie,
                page = repliesPage,
                pageSize = repliesPageSize,
            )
            val sourceTotal = repliesResult.second
            val sourceHasMore = sourceTotal?.let { repliesPage * repliesPageSize < it }
                ?: (repliesResult.first.size >= repliesPageSize)
            val filtered = if (keywordFilter == null) {
                repliesResult.first
            } else {
                repliesResult.first.filter {
                    it.message.contains(keywordFilter, true) || it.user.contains(keywordFilter, true)
                }
            }
            return BilibiliCommentsResult(
                videoId = videoId,
                sort = sort,
                page = repliesPage,
                pageSize = repliesPageSize,
                keyword = keywordFilter,
                rootCommentId = rootCommentId,
                replies = filtered,
                total = if (keywordFilter == null) sourceTotal else filtered.size,
                sourceTotal = sourceTotal,
                hasMore = if (keywordFilter == null) sourceHasMore else false,
                sourceHasMore = sourceHasMore,
                fetchedAt = fetchedAt,
                filterScope = keywordFilter?.let { "current_replies_page" },
            )
        }
        val sortCode = when (sort.lowercase()) {
            "time", "new" -> "0"
            "replies", "reply" -> "2"
            else -> "1"
        }
        val params = mapOf(
            "type" to "1",
            "oid" to video.aid.toString(),
            "pn" to page.toString(),
            "ps" to pageSize.toString(),
            "sort" to sortCode,
        )
        var lastError: Throwable? = null
        var body: JsonObject? = null
        try {
            val signed = wbi.sign(http, cookie, params)
            val response = http.getJson(
                "https://api.bilibili.com/x/v2/reply/wbi/main",
                signed,
                cookie,
            )
            response.requireOk()
            body = response
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            lastError = error
        }
        if (body == null) {
            try {
                val response = http.getJson(
                    "https://api.bilibili.com/x/v2/reply",
                    params,
                    cookie,
                )
                response.requireOk()
                body = response
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastError?.addSuppressed(error)
            }
        }
        val response = body ?: throw (lastError ?: error("B站评论接口读取失败"))
        val data = response["data"]?.jsonObject
        val pageInfo = data?.get("page")?.jsonObject
        val total = pageInfo?.long("count")?.toInt()?.coerceAtLeast(0)
        val roots = (data?.array("top_replies").orEmpty() + data?.array("replies").orEmpty())
            .distinctBy { root ->
                root.string("rpid_str") ?: root.long("rpid").toString()
            }
            .take(pageSize)
        val mapped = roots.map { root ->
            val rootId = root.string("rpid_str") ?: root.long("rpid").toString()
            val replyCount = root.long("rcount").toInt().coerceAtLeast(0)
            val replies = if (replyCount > 0 && repliesPerRoot > 0) {
                loadRepliesPage(
                    aid = video.aid,
                    rootId = rootId,
                    cookie = cookie,
                    page = 1,
                    pageSize = repliesPerRoot,
                ).first
            } else {
                emptyList()
            }
            root.toComment(rootId, replyCount, replies)
        }
        val filtered = if (keywordFilter == null) {
            mapped
        } else {
            mapped.mapNotNull { comment ->
                val rootMatches = comment.message.contains(keywordFilter, true) ||
                    comment.user.contains(keywordFilter, true)
                val matchingReplies = comment.replies.filter {
                    it.message.contains(keywordFilter, true) || it.user.contains(keywordFilter, true)
                }
                when {
                    rootMatches -> comment
                    matchingReplies.isNotEmpty() -> comment.copy(
                        replies = matchingReplies,
                        repliesTruncated = true,
                    )
                    else -> null
                }
            }
        }
        val sourceHasMore = total?.let { page * pageSize < it } ?: (roots.size >= pageSize)
        return BilibiliCommentsResult(
            videoId = videoId,
            sort = sort.lowercase(),
            page = page,
            pageSize = pageSize,
            keyword = keywordFilter,
            items = filtered,
            total = if (keywordFilter == null) total else filtered.size,
            sourceTotal = total,
            hasMore = if (keywordFilter == null) sourceHasMore else false,
            sourceHasMore = sourceHasMore,
            fetchedAt = fetchedAt,
            filterScope = keywordFilter?.let { "current_page" },
        )
    }

    private suspend fun loadRepliesPage(
        aid: Long,
        rootId: String,
        cookie: String,
        page: Int,
        pageSize: Int,
    ): Pair<List<BilibiliReply>, Int?> {
        val body = http.getJson(
            "https://api.bilibili.com/x/v2/reply/reply",
            mapOf(
                "type" to "1",
                "oid" to aid.toString(),
                "root" to rootId,
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
            ),
            cookie,
        )
        body.requireOk()
        val data = body["data"]?.jsonObject
        val replies = data?.array("replies").orEmpty().map { reply ->
            BilibiliReply(
                id = reply.string("rpid_str") ?: reply.long("rpid").toString(),
                user = reply["member"]?.jsonObject?.string("uname").orEmpty().limitText(),
                like = reply.long("like"),
                message = reply["content"]?.jsonObject?.string("message").orEmpty().limitText(),
            )
        }
        val total = data?.get("page")?.jsonObject?.long("count")?.toInt()?.takeIf { it > 0 }
        return replies to total
    }

    private suspend fun loadPlayback(
        bvid: String,
        cid: Long,
        cookie: String,
    ): BilibiliPlaybackInfo {
        return try {
            val params = mapOf(
                "bvid" to bvid,
                "cid" to cid.toString(),
                "qn" to "80",
                "fnval" to "1",
                "fourk" to "0",
            )
            val body = http.getJson(
                "https://api.bilibili.com/x/player/playurl",
                wbi.sign(http, cookie, params),
                cookie,
            )
            body.requireOk()
            val data = body["data"]?.jsonObject ?: error("播放信息为空")
            val quality = data.int("quality")
            val acceptQualities = (data["accept_quality"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                .orEmpty()
            val descriptions = (data["accept_description"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            val qualityLabel = quality?.let { q ->
                acceptQualities.indexOf(q).takeIf { it >= 0 }?.let(descriptions::getOrNull)
            }
            val streams = data.array("durl").mapIndexed { index, item ->
                BilibiliPlaybackStream(
                    order = item.int("order") ?: (index + 1),
                    lengthMs = item.long("length"),
                    sizeBytes = item.long("size"),
                    url = item.string("url").orEmpty(),
                )
            }.filter { it.url.isNotBlank() }
            BilibiliPlaybackInfo(
                state = if (streams.isNotEmpty()) "AVAILABLE" else "UNAVAILABLE",
                reason = if (streams.isEmpty()) "接口未返回可直接播放的媒体流（可能需要登录或该清晰度受限）" else null,
                quality = quality,
                qualityLabel = qualityLabel,
                format = data.string("format"),
                durationMs = data.long("timelength").takeIf { it > 0 } ?: data.long("timelimit").takeIf { it > 0 },
                availableQualities = acceptQualities,
                streams = streams,
                urlsAvailable = streams.isNotEmpty(),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = safeErrorMessage(error)
            val authRequired = listOf("-101", "登录", "权限", "unauthorized", "forbidden").any {
                message.contains(it, ignoreCase = true)
            }
            BilibiliPlaybackInfo(
                state = if (authRequired) "LOGIN_REQUIRED" else "READ_FAILED",
                reason = message,
                urlsAvailable = false,
            )
        }
    }

    private data class SubtitleResult(
        val state: BilibiliSubtitleState,
        val subtitle: BilibiliSubtitle?,
        val tracks: List<BilibiliSubtitleTrack> = emptyList(),
        val selectedIndex: Int? = null,
        val reason: String? = null,
    )

    private suspend fun loadSubtitle(
        video: BilibiliVideo,
        cookie: BilibiliCookieSnapshot,
        preferredLanguage: String?,
    ): SubtitleResult {
        val params = mapOf("bvid" to video.bvid, "cid" to video.cid.toString())
        val failures = mutableListOf<String>()
        val attempts = buildList {
            try {
                val signedParams = wbi.sign(http, cookie.requestCookie, params)
                add(
                    SubtitleRequest(
                        url = "https://api.bilibili.com/x/player/wbi/v2",
                        params = signedParams,
                    )
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failures += "player/wbi/v2 签名：${safeErrorMessage(error)}"
            }
            add(
                SubtitleRequest(
                    url = "https://api.bilibili.com/x/player/v2",
                    params = params,
                )
            )
        }
        var confirmedEmptyResponse = false
        var lastNeedLogin = false

        for (request in attempts) {
            val body = try {
                http.getJson(request.url, request.params, cookie.requestCookie)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failures += "${request.url.substringAfterLast('/')}：${safeErrorMessage(error)}"
                continue
            }
            val ok = try {
                body.requireOk()
                Unit
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failures += "${request.url.substringAfterLast('/')}：${safeErrorMessage(error)}"
                continue
            }
            if (ok == Unit) {
                val subtitleData = body["data"]?.jsonObject?.get("subtitle")?.jsonObject
                val rawTracks = subtitleData?.array("subtitles").orEmpty()
                lastNeedLogin = subtitleData?.get("need_login_subtitle")
                    ?.jsonPrimitive?.booleanOrNull == true
                val tracks = rawTracks.mapNotNull { it.toSubtitleTrack() }
                if (rawTracks.isNotEmpty()) {
                    return loadSubtitleContent(
                        tracks = rawTracks,
                        trackMetadata = tracks,
                        cookie = cookie,
                        preferredLanguage = preferredLanguage,
                    )
                }
                confirmedEmptyResponse = true
            }
        }

        if (!cookie.hasSession) {
            return SubtitleResult(
                state = BilibiliSubtitleState.LOGIN_REQUIRED,
                subtitle = null,
                reason = if (lastNeedLogin) {
                    "B 站要求登录后才能读取该视频字幕轨道的详细信息"
                } else {
                    "当前未登录 B 站，未登录请求通常不会返回字幕轨道"
                },
            )
        }
        if (confirmedEmptyResponse) {
            return SubtitleResult(
                state = BilibiliSubtitleState.NO_TRACK,
                subtitle = null,
                reason = "播放器接口确认视频无字幕（未发现人工字幕或 AI 字幕轨道）",
            )
        }
        return SubtitleResult(
            state = BilibiliSubtitleState.READ_FAILED,
            subtitle = null,
            reason = buildString {
                append("无法确认字幕轨道，B 站播放器接口读取失败")
                if (failures.isNotEmpty()) {
                    append("：")
                    append(failures.distinct().joinToString("；"))
                }
            },
        )
    }

    private suspend fun loadSubtitleContent(
        tracks: List<JsonObject>,
        trackMetadata: List<BilibiliSubtitleTrack>,
        cookie: BilibiliCookieSnapshot,
        preferredLanguage: String?,
    ): SubtitleResult {
        val preferred = preferredLanguage?.trim()?.takeIf { it.isNotEmpty() }
        val selectedIndex = if (preferred == null) {
            tracks.indexOfFirst { it.string("lan") == "ai-zh" }
                .takeIf { it >= 0 }
                ?: tracks.indexOfFirst { it.string("lan").orEmpty().startsWith("ai") }.takeIf { it >= 0 }
                ?: 0
        } else {
            val matched = trackMetadata.indexOfFirst { subtitleTrackMatches(it, preferred) }
            if (matched < 0) {
                return SubtitleResult(
                    state = BilibiliSubtitleState.LANGUAGE_NOT_FOUND,
                    subtitle = null,
                    tracks = trackMetadata,
                    reason = buildString {
                        append("未找到匹配的字幕语言/轨道：")
                        append(preferred)
                        append("；可用轨道：")
                        append(
                            trackMetadata.joinToString("、") { track ->
                                "${track.language}(${track.label},${track.type})"
                            }.ifBlank { "无" },
                        )
                    },
                )
            }
            matched
        }
        val track = tracks[selectedIndex]
        val metadata = trackMetadata[selectedIndex]
        return try {
            val subtitleUrl = track.string("subtitle_url").orEmpty().toHttpsSubtitleUrl()
            val raw = http.getText(subtitleUrl, cookie.requestCookie)
            val segments = Json.parseToJsonElement(raw)
                .jsonObject["body"]?.jsonArray.orEmpty()
                .mapNotNull { line ->
                    val item = line as? JsonObject ?: return@mapNotNull null
                    val content = item.string("content").orEmpty().trim()
                    if (content.isBlank()) return@mapNotNull null
                    BilibiliSubtitleSegment(
                        startSeconds = item.double("from"),
                        endSeconds = item.double("to"),
                        content = content,
                    )
                }
            require(segments.isNotEmpty()) { "字幕内容为空" }
            val fullText = segments.joinToString("\n") { it.content }
            SubtitleResult(
                state = BilibiliSubtitleState.AVAILABLE,
                subtitle = BilibiliSubtitle(
                    language = metadata.language,
                    label = metadata.label,
                    type = metadata.type,
                    text = fullText.take(MAX_SUBTITLE_CHARS),
                    segments = segments,
                    srt = segments.toSrt(),
                    vtt = segments.toVtt(),
                    lineCount = segments.size,
                    truncated = fullText.length > MAX_SUBTITLE_CHARS,
                ),
                tracks = trackMetadata,
                selectedIndex = selectedIndex,
                reason = buildString {
                    append("已读取")
                    append(metadata.type)
                    append("字幕")
                    metadata.label.takeIf(String::isNotBlank)?.let {
                        append("（")
                        append(it)
                        append("）")
                    }
                    append("，并可导出 SRT 或 VTT")
                },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            SubtitleResult(
                state = BilibiliSubtitleState.READ_FAILED,
                subtitle = null,
                tracks = trackMetadata,
                selectedIndex = selectedIndex,
                reason = "已发现 ${tracks.size} 条字幕轨道，但下载字幕内容失败：${safeErrorMessage(error)}",
            )
        }
    }
}

private data class SubtitleRequest(
    val url: String,
    val params: Map<String, String>,
)

private fun String.toHttpsSubtitleUrl(): String {
    val normalized = when {
        startsWith("//") -> "https:$this"
        startsWith("http:") -> replaceFirst("http:", "https:")
        else -> this
    }
    val url = normalized.toHttpUrlOrNull() ?: error("B站字幕地址无效")
    require(url.isHttps && isAllowedSubtitleHost(url.host)) {
        "B站字幕地址主机不受支持"
    }
    return url.toString()
}

internal fun isAllowedSubtitleHost(host: String): Boolean =
    host == "aisubtitle.hdslb.com" ||
        host.endsWith(".hdslb.com") ||
        host == "bilibili.com" ||
        host.endsWith(".bilibili.com")

private fun JsonObject.requireOk() {
    val code = this["code"]?.jsonPrimitive?.intOrNull ?: -1
    if (code == -352 || code == -412) {
        error("触发B站风控（code $code），请稍后重试")
    }
    if (code != 0) {
        error("B站接口失败：code=$code message=${this["message"]?.jsonPrimitive?.contentOrNull.orEmpty()}")
    }
}

private fun JsonObject.array(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

private fun JsonObject.string(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.long(key: String): Long =
    this[key]?.jsonPrimitive?.longOrNull ?: 0L

private fun JsonObject.longFlexible(key: String): Long =
    this[key]?.jsonPrimitive?.let { primitive ->
        primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull()
    } ?: 0L

private fun JsonObject.int(key: String): Int? =
    this[key]?.jsonPrimitive?.intOrNull

private fun JsonObject.double(key: String): Double =
    this[key]?.jsonPrimitive?.doubleOrNull ?: 0.0

private fun requireVideoPage(video: BilibiliVideo, page: Int): BilibiliVideoPage {
    require(page >= 1) { "分 P 必须从 1 开始" }
    if (video.pages.isEmpty()) {
        require(page == 1) { "分 P $page 不存在，该视频仅 1 P" }
        return BilibiliVideoPage(
            cid = video.cid,
            page = 1,
            title = video.title,
            durationSeconds = video.durationSeconds,
        )
    }
    return video.pages.firstOrNull { it.page == page }
        ?: error("分 P $page 不存在，该视频共 ${video.pages.size} P")
}

private fun subtitleTrackMatches(track: BilibiliSubtitleTrack, preferred: String): Boolean {
    val wanted = preferred.trim().lowercase()
    val lan = track.language.lowercase()
    val label = track.label.lowercase()
    if (lan == wanted || label == wanted || label.contains(wanted)) return true
    val aliases = when (wanted) {
        "zh", "zh-cn", "zh-hans", "zh-hant", "chinese", "中文", "简体中文", "繁体中文" ->
            setOf("zh", "ai-zh", "中文", "简体", "繁体")
        "ai-zh", "ai_zh" -> setOf("ai-zh", "zh", "中文")
        "en", "en-us", "english", "英文", "英语" -> setOf("en", "ai-en", "英语")
        "ja", "jp", "japanese", "日文", "日语" -> setOf("ja", "ai-ja", "日语")
        "ko", "ko-kr", "korean", "韩文", "韩语" -> setOf("ko", "ai-ko", "韩语")
        else -> setOf(wanted)
    }
    return aliases.any { alias -> lan.contains(alias) || label.contains(alias) }
}

private fun JsonObject.toSubtitleTrack(): BilibiliSubtitleTrack {
    val language = string("lan").orEmpty()
    val label = string("lan_doc").orEmpty()
    val aiType = this["ai_type"]?.jsonPrimitive?.intOrNull
    val aiStatus = this["ai_status"]?.jsonPrimitive?.intOrNull
    val isAi = language.startsWith("ai", ignoreCase = true) || (aiType ?: 0) > 0
    return BilibiliSubtitleTrack(
        language = language,
        label = label,
        type = if (isAi) "AI" else "MANUAL",
        aiType = aiType,
        aiStatus = aiStatus,
        locked = this["is_lock"]?.jsonPrimitive?.booleanOrNull == true,
    )
}

private fun JsonObject.toVideo(): BilibiliVideo {
    val owner = this["owner"]?.jsonObject
    val stat = this["stat"]?.jsonObject
    val dimension = this["dimension"]?.jsonObject
    val pages = array("pages").map { page ->
        BilibiliVideoPage(
            cid = page.long("cid"),
            page = page.long("page").toInt().coerceAtLeast(1),
            title = page.string("part").orEmpty().limitText(),
            durationSeconds = page.long("duration"),
        )
    }
    val bvid = string("bvid").orEmpty()
    return BilibiliVideo(
        bvid = bvid,
        aid = long("aid"),
        cid = long("cid"),
        title = string("title").orEmpty().limitText(),
        description = string("desc").orEmpty().limitText(MAX_DESCRIPTION_CHARS),
        durationSeconds = long("duration"),
        ownerName = owner?.string("name").orEmpty().limitText(),
        ownerMid = owner?.long("mid") ?: 0L,
        viewCount = stat?.long("view") ?: 0L,
        likeCount = stat?.long("like") ?: 0L,
        replyCount = stat?.long("reply") ?: 0L,
        pageCount = pages.size.coerceAtLeast(1),
        pages = pages,
        canonicalUrl = "https://www.bilibili.com/video/$bvid",
        dimensionWidth = dimension?.long("width")?.toInt()?.takeIf { it > 0 },
        dimensionHeight = dimension?.long("height")?.toInt()?.takeIf { it > 0 },
        pubdate = long("pubdate").takeIf { it > 0 },
        tname = string("tname"),
    )
}

private fun JsonObject.toSearchItem(searchType: String): BilibiliSearchItem? {
    fun normalizedCover(raw: String?): String? = raw?.takeIf { it.isNotBlank() }?.let { url ->
        when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("http://") -> url.replaceFirst("http://", "https://")
            else -> url
        }
    }
    return when (searchType) {
        "video" -> {
            val bvid = string("bvid").orEmpty()
            val aid = longFlexible("aid").takeIf { it > 0 }
            if (bvid.isBlank() && aid == null) return null
            val title = stripSearchHtml(string("title").orEmpty()).limitText()
            val author = stripSearchHtml(string("author").orEmpty()).limitText()
            BilibiliSearchItem(
                kind = "video",
                id = bvid.ifBlank { "av$aid" },
                bvid = bvid.takeIf { it.isNotBlank() },
                aid = aid,
                title = title,
                description = stripSearchHtml(string("description").orEmpty()).limitText(2000),
                url = if (bvid.isNotBlank()) "https://www.bilibili.com/video/$bvid" else "https://www.bilibili.com/video/av$aid",
                author = author,
                authorId = longFlexible("mid").takeIf { it > 0 },
                cover = normalizedCover(string("pic")),
                playCount = longFlexible("play").takeIf { it > 0 },
                danmakuCount = longFlexible("video_review").takeIf { it > 0 },
                durationSeconds = parseSearchDuration(string("duration")),
                pubdate = longFlexible("pubdate").takeIf { it > 0 },
                tags = string("tag").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
            )
        }
        "bili_user" -> {
            val mid = longFlexible("mid").takeIf { it > 0 } ?: return null
            val uname = stripSearchHtml(string("uname").orEmpty()).limitText()
            BilibiliSearchItem(
                kind = "user",
                id = mid.toString(),
                mid = mid,
                title = uname,
                description = stripSearchHtml(string("usign").orEmpty()).limitText(2000),
                url = "https://space.bilibili.com/$mid",
                author = uname,
                authorId = mid,
                cover = normalizedCover(string("upic")),
                fans = longFlexible("fans").takeIf { it > 0 },
                videoCount = longFlexible("videos").toInt().takeIf { it > 0 },
                tags = listOfNotNull(string("official_verify")?.let(::stripSearchHtml)?.takeIf { it.isNotBlank() }),
            )
        }
        "live" -> {
            val roomId = longFlexible("roomid").takeIf { it > 0 } ?: return null
            val uname = stripSearchHtml(string("uname").orEmpty()).limitText()
            BilibiliSearchItem(
                kind = "live",
                id = roomId.toString(),
                mid = longFlexible("uid").takeIf { it > 0 },
                title = stripSearchHtml(string("title").orEmpty()).limitText(),
                description = stripSearchHtml(string("desc").orEmpty()).limitText(2000),
                url = "https://live.bilibili.com/$roomId",
                author = uname,
                authorId = longFlexible("uid").takeIf { it > 0 },
                cover = normalizedCover(string("cover") ?: string("user_cover")),
                playCount = longFlexible("online").takeIf { it > 0 },
                tags = string("tag").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
            )
        }
        "media_bangumi" -> {
            val seasonId = longFlexible("season_id").takeIf { it > 0 } ?: return null
            BilibiliSearchItem(
                kind = "bangumi",
                id = seasonId.toString(),
                title = stripSearchHtml(string("title").orEmpty()).limitText(),
                description = stripSearchHtml(string("desc").orEmpty()).limitText(2000),
                url = "https://www.bilibili.com/bangumi/play/ss$seasonId",
                author = stripSearchHtml(string("staff").orEmpty()).takeIf { it.isNotBlank() },
                cover = normalizedCover(string("cover")),
                playCount = longFlexible("play").takeIf { it > 0 },
                pubdate = longFlexible("pubdate").takeIf { it > 0 },
                tags = string("styles").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
            )
        }
        else -> null
    }
}

private fun mapSearchDuration(raw: String): String = when (raw.trim().lowercase()) {
    "all", "0" -> "0"
    "lt10", "<10", "short", "1" -> "1"
    "10_30", "10-30", "medium", "2" -> "2"
    "30_60", "30-60", "long", "3" -> "3"
    "gt60", ">60", "very_long", "4" -> "4"
    else -> error("duration 必须为 all/lt10/10_30/30_60/gt60 或 0-4")
}

private fun parseSearchDuration(raw: String?): Long? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    if (value.all(Char::isDigit)) return value.toLongOrNull()
    val parts = value.split(':').mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        2 -> parts[0] * 60 + parts[1]
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        else -> null
    }
}

private fun stripSearchHtml(raw: String): String =
    decodeXmlEntities(raw.replace(Regex("<[^>]+>"), "")).trim()

private fun decodeXmlEntities(raw: String): String {
    var text = raw
    text = Regex("&#(x?[0-9A-Fa-f]+);").replace(text) { match ->
        val token = match.groupValues[1]
        val codePoint = if (token.startsWith("x", ignoreCase = true)) {
            token.drop(1).toIntOrNull(16)
        } else {
            token.toIntOrNull(10)
        }
        codePoint?.takeIf { Character.isValidCodePoint(it) }
            ?.let { String(Character.toChars(it)) }
            ?: match.value
    }
    return text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
}

private fun parseDanmakuXml(xml: String): List<BilibiliDanmakuItem> {
    val regex = Regex("""<d\s+p="([^"]*)"[^>]*>(.*?)</d>""", setOf(RegexOption.DOT_MATCHES_ALL))
    return regex.findAll(xml).mapNotNull { match ->
        val p = match.groupValues[1].split(',')
        if (p.size < 4) return@mapNotNull null
        val rawText = decodeXmlEntities(match.groupValues[2]).trim()
        if (rawText.isEmpty()) return@mapNotNull null
        val color = p.getOrNull(3)?.toLongOrNull()?.coerceIn(0L, 0xFFFFFFL) ?: 0xFFFFFFL
        BilibiliDanmakuItem(
            timeSeconds = p[0].toDoubleOrNull()?.coerceAtLeast(0.0) ?: return@mapNotNull null,
            mode = p.getOrNull(1)?.toIntOrNull() ?: 1,
            fontSize = p.getOrNull(2)?.toIntOrNull() ?: 25,
            colorArgb = 0xFF000000L or color,
            sentAtMs = p.getOrNull(4)?.toLongOrNull()?.takeIf { it > 0 }?.times(1000),
            pool = p.getOrNull(5)?.toIntOrNull() ?: 0,
            userHash = p.getOrNull(6).orEmpty(),
            rowId = p.getOrNull(7)?.takeIf { it.isNotBlank() },
            text = rawText.limitText(MAX_DANMAKU_CHARS),
            truncated = rawText.length > MAX_DANMAKU_CHARS,
        )
    }.toList()
}

private fun looksLikeDanmakuXml(xml: String): Boolean {
    val trimmed = xml.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    if (trimmed.isEmpty()) return false
    val lower = trimmed.take(512).lowercase()
    if (lower.contains("<html") || lower.contains("<!doctype html") || lower.contains("{")) return false
    return trimmed.startsWith("<?xml", ignoreCase = true) ||
        Regex("""<\s*i(?:\s|>)""").containsMatchIn(trimmed) ||
        Regex("""<\s*d(?:\s|>)""").containsMatchIn(trimmed)
}

private fun JsonObject.toComment(
    rootId: String,
    replyCount: Int,
    replies: List<BilibiliReply>,
): BilibiliComment = BilibiliComment(
    id = rootId,
    user = this["member"]?.jsonObject?.string("uname").orEmpty().limitText(),
    like = long("like"),
    message = this["content"]?.jsonObject?.string("message").orEmpty().limitText(),
    replyCount = replyCount,
    replies = replies,
    repliesTruncated = replyCount > replies.size,
)

private fun String.limitText(maxChars: Int = MAX_COMMENT_CHARS): String = when {
    length <= maxChars -> this
    maxChars <= 12 -> take(maxChars.coerceAtLeast(0))
    else -> take(maxChars - 12) + "…[truncated]"
}

private fun safeErrorMessage(error: Throwable): String =
    error.message.orEmpty()
        .replace(Regex("Cookie:[^\\r\\n]*", RegexOption.IGNORE_CASE), "[redacted]")
        .ifBlank { error.javaClass.simpleName }

private const val NAV_URL = "https://api.bilibili.com/x/web-interface/nav"
private const val BILI_ACCOUNT_NOT_LOGGED_IN = -101
private const val MAX_ROOT_COMMENTS = 20
private const val MAX_REPLIES_PER_ROOT = 2
private const val MAX_COMMENT_CHARS = 4_000
private const val MAX_DESCRIPTION_CHARS = 20_000
private const val MAX_SUBTITLE_CHARS = 24_000
private const val MAX_DANMAKU_CHARS = 300
private const val DYNAMIC_DETAIL_URL = "https://api.bilibili.com/x/polymer/web-dynamic/v1/detail"
private const val ARTICLE_VIEW_URL = "https://api.bilibili.com/x/article/view"
private const val DYNAMIC_COMMENT_URL = "https://api.bilibili.com/x/v2/reply"
private const val MAX_SHORT_REDIRECTS = 5
private const val MAX_DYNAMIC_IMAGE_BYTES = 12L * 1024 * 1024
