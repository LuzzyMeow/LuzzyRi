package me.rerere.rikkahub.data.localmodels

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class RemoteModelSummary(
    val id: String,
    val author: String,
    val name: String,
    val downloads: Long,
    val likes: Long,
    val tags: List<String>,
    val updatedAt: String?,
    val pipelineTag: String?,
    /** 仓库当前提交 SHA；列表接口可能不提供，缺失时为 null。 */
    val revision: String? = null,
    /** 这条结果来自哪个源；UI 据此在详情/下载时沿用同一源。 */
    val source: LocalModelSource = LocalModelSource.HF_MIRROR,
    /**
     * 结果自带的作者头像地址。目前只有 ModelScope 提供（`Avatar` 字段，主机是
     * `resouces.modelscope.cn`，注意域名少一个 r）；HF 的列表接口不给头像，保持 null。
     */
    val avatarUrl: String? = null,
)

data class RemoteModelFile(
    val fileName: String,
    val byteSize: Long?,
    val sha256: String?,
    val quantLabel: String?,
)

data class RemoteModelDetail(
    val id: String,
    val author: String,
    val name: String,
    val description: String,
    val tags: List<String>,
    val license: String?,
    val downloads: Long,
    val likes: Long,
    val createdAt: String?,
    val lastModified: String?,
    val ggufFiles: List<RemoteModelFile>,
    /** 仓库提交 SHA（HF 详情根对象的 sha）；用于拼 resolve URL，不是文件哈希。 */
    val revision: String? = null,
    /** 详情来自哪个源。 */
    val source: LocalModelSource = LocalModelSource.HF_MIRROR,
    /** 详情响应自带的作者头像地址；只有 ModelScope 提供，见 [RemoteModelSummary.avatarUrl]。 */
    val avatarUrl: String? = null,
)

/**
 * 搜索/详情的结果类型。
 *
 * 必须区分三件事，否则 UI 无法给出正确反馈：
 * - [Ready] 且 `items` 为空 = 该源能搜，但确实没有匹配；
 * - [SourceUnsupported] = 该源没有等价的搜索 API（当前所有已接入的源都支持搜索，保留该分支作扩展位）；
 * - [Failed] = 该源能搜，但这次请求失败（网络/HTTP/解析），可以重试。
 */
sealed interface RemoteSearchResult {
    data class Ready(val items: List<RemoteModelSummary>) : RemoteSearchResult

    /** 该源没有等价的搜索 API。ModelScope 已有 PUT 搜索接口，当前不会再返回该分支。 */
    data object SourceUnsupported : RemoteSearchResult

    data class Failed(val message: String?) : RemoteSearchResult
}

/**
 * 远端模型目录访问（hf-mirror / huggingface.co / modelscope）。
 *
 * 实测结论（2026-12，用于决定各源能力）：
 * - `https://hf-mirror.com/api/models?search=…&filter=gguf` 与 `https://huggingface.co/api/models?search=…` 均可用；
 * - ModelScope 的搜索接口是 **`PUT https://modelscope.cn/api/v1/dolphin/models`**（GET 返回 404，
 *   这是此前误判「ModelScope 没有搜索接口」的原因）。请求体 `{"PageSize":n,"PageNumber":p,"Name":"…"}`，
 *   响应 `Data.Model.Models[]` + `Data.Model.TotalCount`，见 [modelScopeSearch]；
 *   `https://modelscope.cn/api/v1/models/{repo}` 与 `/repo/files?Revision=master&Recursive=true`
 *   仍用于按 id 取详情；
 * - 头像：`/api/organizations/{owner}/avatar`、`/api/users/{owner}/avatar`、`/api/users/{owner}/overview`
 *   在两个 HF 主机上都返回 JSON（`avatarUrl` 字段），但 `avatarUrl` 一律指向
 *   `cdn-avatars.huggingface.co`，该主机国内不可达，因此 [expandAvatarCandidates] 会把同一路径
 *   改写到 `cdn-avatars.hf-mirror.com` 并排在候选首位；[authorAvatarCandidates] 返回展开后的候选供 UI 依次尝试。
 *   ModelScope 的结果自带 `Avatar` 字段（`resouces.modelscope.cn`，域名拼写就是少一个 r），
 *   国内可直连，不走镜像展开。
 *
 * 网络与解析错误不会抛出：搜索返回 [RemoteSearchResult.Failed]，详情返回 null，头像返回 null。
 */
class RemoteModelCatalog(
    private val client: OkHttpClient,
    /** 测试可注入时钟，用于验证失败缓存的 TTL。 */
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val modelScopeAvailability = ConcurrentHashMap<String, Boolean>()

    /**
     * 头像专用的派生 client：短连接/读超时。
     *
     * 共享 client（`DataSourceModule`）是给模型列表、下载这类真正需要长超时的请求用的
     * （`connectTimeout = 20s`、`readTimeout = 10min`）。头像只是装饰信息，绝不能占用 20 秒的连接
     * 超时：`huggingface.co` 在国内常被重置，每个失败请求都要等满 20–23 秒，最坏情况下 3 个接口
     * 就是约 60 秒的空白等待。派生 client 把最坏情况压到约 10 秒（[AVATAR_CALL_TIMEOUT_MS]）。
     *
     * 用 [OkHttpClient.newBuilder] 而不是从零新建：这样连接池、调度器和全部拦截器
     * （含代理与 `Accept-Language`）都被继承，只覆盖三个超时值。
     */
    internal val avatarClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(AVATAR_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(AVATAR_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(AVATAR_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * 头像缓存。成功长期有效（[Long.MAX_VALUE] 过期），失败只挡住 [AVATAR_FAILURE_TTL_MS]，
     * 这样一次网络抖动不会让某个作者的头像永久不可用。
     */
    private val authorAvatars = ConcurrentHashMap<String, AvatarCacheEntry>()

    private data class AvatarCacheEntry(val url: String?, val expiresAtMillis: Long) {
        fun isValid(now: Long) = now < expiresAtMillis
    }

    // ---------------------------------------------------------------- 搜索

    /**
     * 兼容旧调用方的搜索：只返回条目列表，无法区分“没搜到”和“该源不支持搜索”。
     * 新代码请用 [searchResult]。
     */
    fun search(
        query: String,
        sort: String = "downloads",
        source: LocalModelSource = LocalModelSource.HF_MIRROR,
    ): List<RemoteModelSummary> = when (val result = searchResult(query, sort, source)) {
        is RemoteSearchResult.Ready -> result.items
        else -> emptyList()
    }

    /**
     * 搜索 GGUF 模型，返回能区分「没结果 / 该源不支持搜索 / 请求失败」的结果。
     *
     * - HF 两个主机：`GET /api/models?search=…&filter=gguf`；
     * - ModelScope：`PUT /api/v1/dolphin/models`，见 [modelScopeSearch]。
     */
    fun searchResult(
        query: String,
        sort: String = "downloads",
        source: LocalModelSource = LocalModelSource.HF_MIRROR,
    ): RemoteSearchResult {
        if (source == LocalModelSource.MODEL_SCOPE) return modelScopeSearch(query, sort)
        val safeSort = sort.takeIf { it in setOf("downloads", "likes", "lastModified") } ?: "downloads"
        val url = "${hostOf(source)}/api/models".toHttpUrl().newBuilder()
            .addQueryParameter("search", query)
            .addQueryParameter("filter", "gguf")
            .addQueryParameter("sort", safeSort)
            .addQueryParameter("direction", "-1")
            .addQueryParameter("limit", "30")
            .build()
        val body = get(url.toString()) ?: return RemoteSearchResult.Failed("Request failed: $url")
        val items = runCatching {
            json.parseToJsonElement(body).jsonArray.mapNotNull { it.asObject()?.toSummary(source) }
        }.getOrElse { return RemoteSearchResult.Failed(it.message) }
        return RemoteSearchResult.Ready(items)
    }

    // ---------------------------------------------------------------- ModelScope 搜索

    /**
     * 魔搭社区（ModelScope）搜索。
     *
     * 接口（2026-12 实测）：**`PUT https://modelscope.cn/api/v1/dolphin/models`**，
     * `Content-Type: application/json`，请求体 `{"PageSize":n,"PageNumber":p,"Name":"…"}`；
     * 响应 `Data.Model.Models[]` + `Data.Model.TotalCount`，每个模型用 `Path`（作者/组织）、
     * `Name`（仓库名）、`Downloads`、`Stars`、`LastUpdatedTime`（Unix 秒）、`Avatar`、`Tags`、
     * `Libraries`、`Revision` 等字段。
     *
     * 三个实测得到的约束（都不是猜测，改动前请先复测）：
     * 1. **GET 会 404，只有 PUT 可用**——这是之前误判「ModelScope 没有搜索接口」的直接原因。
     * 2. **没有 HF 的 `filter=gguf` 等价参数**：`Criterion` / `Tags` / `Libraries` / `Filter`
     *    等服务端筛选字段都被忽略（`TotalCount` 不变）。但 `Name` 是「按词匹配」且会命中 tags，
     *    所以把 `gguf` 作为词追加进查询（`"qwen3-embedding"` → `"qwen3-embedding gguf"`）
     *    能把命中率从约 1/3 提到接近 100%；再在客户端按「名字/tags/libraries 含 gguf」过滤一次兜底。
     * 3. **排序键是 `SortBy`**，合法值只有 `Default` / `DownloadsCount` / `StarsCount` /
     *    `GmtModified`（`Downloads`、`Stars`、`lastModified` 都返回 HTTP 400）。
     *
     * 空查询返回 `Name:"gguf"` 的热门 GGUF 列表，与 HF 侧 `filter=gguf` 的空搜索行为对齐。
     */
    private fun modelScopeSearch(query: String, sort: String): RemoteSearchResult {
        val keyword = modelScopeKeyword(query)
        val body = buildString {
            append('{')
            append("\"PageSize\":").append(MODEL_SCOPE_PAGE_SIZE).append(',')
            append("\"PageNumber\":1,")
            append("\"Name\":").append(jsonString(keyword)).append(',')
            append("\"SortBy\":").append(jsonString(modelScopeSort(sort)))
            append('}')
        }
        val url = "$MODEL_SCOPE_API/models"
        val raw = putJson(url, body) ?: return RemoteSearchResult.Failed("Request failed: $url")
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return RemoteSearchResult.Failed("Invalid JSON from ModelScope")
        val code = root.long("Code")
        if (code != null && code != 200L) {
            return RemoteSearchResult.Failed("ModelScope error: Code=$code")
        }
        val models = root.obj("Data")?.obj("Model")?.get("Models").asArray()
            ?: return RemoteSearchResult.Failed("ModelScope response missing Data.Model.Models")
        val items = models.mapNotNull { element ->
            element.asObject()?.toModelScopeSummary()
        }.filter { it.isGgufLike() }
        return RemoteSearchResult.Ready(items)
    }

    /**
     * 把用户输入变成 ModelScope 的 `Name` 查询词：补一个 `gguf` 词（已写就不重复），
     * 空输入直接用 `gguf` 浏览热门 GGUF。
     *
     * 先把首尾 trim，再把**词间连续空白折叠成单个空格**（含制表符、换行、不换行空格与全角空格
     * U+3000）——服务端按词匹配，多空格虽然大多能容忍，但会原样回显在查询里，且让「是否已写
     * gguf」的分词判断失真。折叠后空输入（含纯空白）仍返回 `gguf`。
     */
    internal fun modelScopeKeyword(query: String): String {
        val compact = WHITESPACE_RUN.replace(query.trim(), " ")
        if (compact.isEmpty()) return "gguf"
        return if (compact.split(' ').any { it.equals("gguf", ignoreCase = true) }) {
            compact
        } else {
            "$compact gguf"
        }
    }

    internal fun modelScopeSort(sort: String): String = when (sort) {
        "likes" -> "StarsCount"
        "lastModified" -> "GmtModified"
        else -> "DownloadsCount"
    }

    private fun JsonObject.toModelScopeSummary(): RemoteModelSummary? {
        val path = string("Path")?.trim().orEmpty()
        val name = string("Name")?.trim().orEmpty()
        if (path.isEmpty() || name.isEmpty()) return null
        return RemoteModelSummary(
            id = "$path/$name",
            author = path,
            name = name,
            downloads = long("Downloads") ?: 0L,
            likes = long("Stars") ?: 0L,
            tags = stringList("Tags") + stringList("Libraries"),
            updatedAt = epochSeconds("LastUpdatedTime"),
            pipelineTag = null,
            // ModelScope 的 "Revision" 是默认分支名（实测恒为 "master"），不是 commit SHA；
            // 但详情接口同样把它作为 revision 返回，这里保持一致以便详情/下载沿用。
            revision = string("Revision"),
            source = LocalModelSource.MODEL_SCOPE,
            avatarUrl = string("Avatar")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** 名字、tags 或 libraries 任一含 `gguf` 才认为可下载（ModelScope 没有服务端 GGUF 过滤）。 */
    private fun RemoteModelSummary.isGgufLike(): Boolean =
        name.contains("gguf", ignoreCase = true) ||
            tags.any { it.equals("gguf", ignoreCase = true) }

    /** 针对 ModelScope 响应的 JSON 字符串转义（只处理引号、反斜杠与控制字符）。 */
    private fun jsonString(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }

    /** 带 JSON 请求体的 PUT；ModelScope 的搜索接口只接受 PUT（GET 返回 404）。 */
    private fun putJson(url: String, body: String): String? = runCatching {
        client.newCall(
            Request.Builder().url(url)
                .header("User-Agent", "LuzzyRi")
                .put(body.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        ).execute().use { response ->
            if (response.isSuccessful) response.body.string() else null
        }
    }.getOrNull()

    // ---------------------------------------------------------------- 详情

    /**
     * 按 id 取详情。HF 两个主机走 `/api/models/{id}?blobs=true`；
     * ModelScope 走 `/api/v1/models/{repo}` + `/repo/files`（两处字段都在 `Data` 下）。
     */
    fun detail(
        id: String,
        source: LocalModelSource = LocalModelSource.HF_MIRROR,
    ): RemoteModelDetail? = when (source) {
        LocalModelSource.MODEL_SCOPE -> modelScopeDetail(id)
        else -> huggingFaceDetail(id, source)
    }

    private fun huggingFaceDetail(id: String, source: LocalModelSource): RemoteModelDetail? {
        val host = hostOf(source)
        val url = "$host/api/models/$id".toHttpUrl().newBuilder()
            .addQueryParameter("blobs", "true").build()
        val body = get(url.toString()) ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val modelId = root.string("id") ?: root.string("modelId") ?: id
        val readme = root.string("readme") ?: root.obj("cardData")?.string("readme") ?: run {
            val author = root.string("author") ?: modelId.substringBefore('/')
            val name = modelId.substringAfter('/', modelId)
            get("$host/$author/$name/resolve/main/README.md").orEmpty()
        }
        val files = root["siblings"]?.asArray().orEmpty().mapNotNull { element ->
            val sibling = element.asObject() ?: return@mapNotNull null
            val fileName = sibling.string("rfilename") ?: return@mapNotNull null
            if (!fileName.endsWith(".gguf", ignoreCase = true)) return@mapNotNull null
            val lfs = sibling.obj("lfs")
            // hf-mirror 的 LFS 对象用 sha256；部分旧响应/测试 fixture 仍用 oid，两者都接受。
            val sha = (lfs?.string("sha256") ?: lfs?.string("oid") ?: sibling.string("sha"))
                ?.takeIf { it.matches(Regex("(?i)[0-9a-f]{64}")) }
            RemoteModelFile(fileName, sibling.long("size") ?: lfs?.long("size"), sha, quantLabel(fileName))
        }
        return RemoteModelDetail(
            id = modelId,
            author = root.string("author") ?: modelId.substringBefore('/'),
            name = modelId.substringAfter('/', modelId),
            description = readme,
            tags = root.stringList("tags"),
            license = root.obj("cardData")?.string("license") ?: root.string("license"),
            downloads = root.long("downloads") ?: 0L,
            likes = root.long("likes") ?: 0L,
            createdAt = root.string("createdAt"),
            lastModified = root.string("lastModified"),
            ggufFiles = files,
            revision = root.string("sha"),
            source = source,
        )
    }

    private fun modelScopeDetail(id: String): RemoteModelDetail? {
        val repo = id.trim().trim('/').takeIf { it.isNotBlank() } ?: return null
        val infoBody = get("https://modelscope.cn/api/v1/models/$repo") ?: return null
        val data = runCatching {
            json.parseToJsonElement(infoBody).jsonObject.obj("Data")
        }.getOrNull() ?: return null
        val filesUrl = "https://modelscope.cn/api/v1/models/$repo/repo/files".toHttpUrl().newBuilder()
            .addQueryParameter("Revision", "master")
            .addQueryParameter("Recursive", "true")
            .build()
        val filesBody = get(filesUrl.toString())
        val files = filesBody?.let { body ->
            runCatching {
                json.parseToJsonElement(body).jsonObject.obj("Data")?.get("Files")?.asArray().orEmpty()
                    .mapNotNull { element ->
                        val file = element.asObject() ?: return@mapNotNull null
                        // ModelScope 的 Files 用 Name/Path，实测两者对单层目录一致。
                        val fileName = file.string("Path") ?: file.string("Name") ?: return@mapNotNull null
                        if (!fileName.endsWith(".gguf", ignoreCase = true)) return@mapNotNull null
                        val sha = file.string("Sha256")?.takeIf { it.matches(Regex("(?i)[0-9a-f]{64}")) }
                        RemoteModelFile(fileName, file.long("Size"), sha, quantLabel(fileName))
                    }
            }.getOrDefault(emptyList())
        }.orEmpty()
        val path = data.string("Path") ?: repo.substringBefore('/')
        val name = data.string("Name") ?: repo.substringAfter('/', repo)
        return RemoteModelDetail(
            id = "$path/$name",
            author = path,
            name = name,
            description = data.string("ReadMeContent").orEmpty(),
            tags = data.stringList("Tags"),
            license = data.string("License"),
            downloads = data.long("Downloads") ?: 0L,
            likes = data.long("Stars") ?: 0L,
            createdAt = data.epochSeconds("CreatedTime"),
            lastModified = data.epochSeconds("LastUpdatedTime"),
            ggufFiles = files,
            // ModelScope 的 revision 是分支名（实测 "master"），不是 HF 的 commit SHA。
            revision = data.string("Revision"),
            source = LocalModelSource.MODEL_SCOPE,
            avatarUrl = data.string("Avatar")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    // ---------------------------------------------------------------- 头像

    /**
     * 作者头像：按 [AVATAR_PATHS] 顺序询问（org avatar → user avatar → user overview），
     * 命中第一个可用接口即停（见 [resolveAvatars]）。
     *
     * 成功结果长期缓存；失败只缓存 [AVATAR_FAILURE_TTL_MS]，过期后自动重试（原来的实现永久缓存空串，
     * 一次抖动就让该作者再也没头像）。取不到时返回 null，由 UI 回退到首字母圆章。
     */
    fun authorAvatarUrl(author: String): String? {
        val owner = ownerOf(author) ?: return null
        val now = nowMillis()
        authorAvatars[owner]?.takeIf { it.isValid(now) }?.let { return it.url }
        val resolved = resolveAvatars(owner).firstOrNull()
        cacheAvatar(owner, resolved, now)
        return resolved
    }

    /**
     * 多个候选头像 URL，供 UI 依次尝试（第一个加载失败就试下一个，全失败再回退首字母圆章）。
     *
     * 只问到**第一个**能解析出 `avatarUrl` 的接口就停止（见 [resolveAvatars]）。
     * 理由是镜像展开已经提供了跨主机兜底：[expandAvatarCandidates] 把 `cdn-avatars.huggingface.co`
     * 改写成「镜像在前、原 CDN 在后」两条候选，UI 的第一条就能命中；继续问剩下的接口只会增加延迟，
     * 而 `huggingface.co` 在国内常不可达（每个请求约 20 秒才 `Connection reset`）。
     * 实测：旧实现阻塞约 45–65 秒才返回，列表头像要等一分钟才出现。
     *
     * 相对路径按应答主机补全，因此候选可能与镜像基址不同主机。
     */
    fun authorAvatarCandidates(author: String): List<String> {
        val owner = ownerOf(author) ?: return emptyList()
        val now = nowMillis()
        // 成功缓存长期有效；失败缓存（url == null）同样要在 TTL 内生效，否则每次重组都会把
        // 6 个接口重跑一遍（原实现只处理了成功分支，失败分支会直接穿透到网络）。
        authorAvatars[owner]?.takeIf { it.isValid(now) }?.let { cached ->
            return cached.url?.let { listOf(it) } ?: emptyList()
        }
        val candidates = resolveAvatars(owner)
        cacheAvatar(owner, candidates.firstOrNull(), now)
        return candidates
    }

    /** 丢弃该作者的头像缓存（例如 UI 上“重试头像”），下次调用会重新请求。 */
    fun invalidateAvatar(author: String) {
        val owner = ownerOf(author) ?: return
        authorAvatars.remove(owner)
    }

    private fun ownerOf(author: String): String? =
        author.trim().substringBefore('/').takeIf { it.isNotBlank() }

    private fun cacheAvatar(owner: String, url: String?, now: Long) {
        val expiresAt = if (url != null) Long.MAX_VALUE else now + AVATAR_FAILURE_TTL_MS
        authorAvatars[owner] = AvatarCacheEntry(url, expiresAt)
    }

    /**
     * 依次询问 [AVATAR_PATHS]，**拿到第一个能解析出 `avatarUrl` 的接口就停**。
     *
     * 单个接口 404 / 异常继续试下一个（`bartowski` 只有 user avatar、`unsloth` 只有 org avatar、
     * `audio-cpp` 的 org 返回 404 但 user overview 有），所以“停”发生在成功之后，不是第一次尝试之后。
     *
     * 拿到的那一个 `avatarUrl` 经 [expandAvatarCandidates] 展开成「镜像在前、原 CDN 在后」的候选，
     * 再用 [LinkedHashSet] 保持首次出现顺序去重，所以 [authorAvatarUrl] 的 `firstOrNull()`
     * 与 [authorAvatarCandidates] 的第一个元素都是镜像地址。
     *
     * 请求走 [avatarClient]（短超时）：即使 hf-mirror 的三个接口全部失败、必须回落到
     * `huggingface.co`，最坏等待也被压到约 [AVATAR_CALL_TIMEOUT_MS] × 3，而不是共享 client 的
     * 20 秒连接超时 × 3。
     */
    private fun resolveAvatars(owner: String): List<String> {
        val found = LinkedHashSet<String>()
        for ((host, path) in AVATAR_PATHS) {
            val url = "$host$path".replace("{owner}", owner)
            val body = getAvatarJson(url) ?: continue
            val avatar = parseAvatarUrl(body, host) ?: continue
            found += expandAvatarCandidates(avatar)
            // 镜像展开已经是跨主机兜底，问剩余接口只会增加延迟。
            break
        }
        return found.toList()
    }

    // ---------------------------------------------------------------- 源能力

    fun probeModelScope(repo: String): Boolean = modelScopeAvailability.getOrPut(repo) {
        val url = "https://modelscope.cn/api/v1/models/$repo/repo/files".toHttpUrl().newBuilder()
            .addQueryParameter("Revision", "master")
            .addQueryParameter("Recursive", "true")
            .build()
        runCatching {
            client.newCall(Request.Builder().url(url).header("User-Agent", "LuzzyRi").build()).execute().use { result ->
                if (!result.isSuccessful) false else {
                    val root = json.parseToJsonElement(result.body.string()).asObject()
                    root?.obj("Data")?.get("Files")?.let { it is JsonArray || it is JsonObject } == true
                }
            }
        }.getOrDefault(false)
    }

    /** HF 与其镜像暴露同一批仓库对象，两个主机都可用。 */
    fun isHuggingFaceAvailable(@Suppress("UNUSED_PARAMETER") repo: String): Boolean = true

    /** 该源是否支持搜索。三个源都可用：HF 两个主机走 GET，ModelScope 走 PUT。 */
    fun supportsSearch(@Suppress("UNUSED_PARAMETER") source: LocalModelSource): Boolean = true

    private fun hostOf(source: LocalModelSource): String = when (source) {
        LocalModelSource.HUGGINGFACE -> "https://huggingface.co"
        // ModelScope 的搜索走自己的 [modelScopeSearch]，不会到这里；留同值只为保持 when 穷尽。
        LocalModelSource.MODEL_SCOPE, LocalModelSource.HF_MIRROR -> "https://hf-mirror.com"
    }

    private fun get(url: String): String? = runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", "LuzzyRi").build()).execute().use { response ->
            if (response.isSuccessful) response.body.string() else null
        }
    }.getOrNull()

    /**
     * 头像接口的 GET：与 [get] 相同，但走 [avatarClient] 的短超时。
     *
     * 头像缺失只影响装饰，不值得占用共享 client 的长超时；见 [avatarClient] 的注释。
     */
    private fun getAvatarJson(url: String): String? = runCatching {
        avatarClient.newCall(Request.Builder().url(url).header("User-Agent", "LuzzyRi").build()).execute().use { response ->
            if (response.isSuccessful) response.body.string() else null
        }
    }.getOrNull()

    private fun JsonObject.toSummary(source: LocalModelSource): RemoteModelSummary? {
        val id = string("id") ?: string("modelId") ?: return null
        return RemoteModelSummary(
            id = id,
            author = string("author") ?: id.substringBefore('/'),
            name = id.substringAfter('/', id),
            downloads = long("downloads") ?: 0,
            likes = long("likes") ?: 0,
            tags = stringList("tags"),
            updatedAt = string("lastModified") ?: string("createdAt"),
            pipelineTag = string("pipeline_tag"),
            revision = string("sha"),
            source = source,
        )
    }

    /** 头像 URL 可能是绝对地址，也可能是相对该主机的路径，按应答主机补全。 */
    private fun parseAvatarUrl(body: String, host: String): String? {
        val raw = runCatching {
            json.parseToJsonElement(body).jsonObject.string("avatarUrl")
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            raw.startsWith("https://") || raw.startsWith("http://") -> raw
            raw.startsWith("/") -> "$host$raw"
            !raw.contains("://") -> "$host/$raw"
            else -> null
        }
    }

    /**
     * 把一个 HF 头像 URL 展开成「可依次尝试」的候选列表。
     *
     * 为什么必须镜像（实测 2026-12，不是猜测）：HF 的 6 个头像 JSON 接口返回的 `avatarUrl`
     * 一律是 `https://cdn-avatars.huggingface.co/v1/production/uploads/<userId>/<file>`，
     * 而 `cdn-avatars.huggingface.co` 在国内网络不可达——emulator 的 WebView 打开同一 URL 报
     * `net::ERR_CONNECTION_RESET`，本机 curl 超时（HTTP 000）。把**同样的 path+query** 换到
     * `cdn-avatars.hf-mirror.com` 则可用：8 个常用作者（unsloth / bartowski / Qwen / TheBloke /
     * microsoft / google / meta-llama / lmstudio-community）全部返回 `200 image/webp`。
     * 因此镜像必须排在前面，原 CDN 只作兜底（境外网络下仍可能更快）。
     *
     * 约束：
     * - 只改写 host 为 [HF_AVATAR_CDN_HOST] 的 https URL；其它 host 原样返回，不做任何改写。
     * - 路径与 query 逐字符保留（用 [okhttp3.HttpUrl] 的 `encodedPath` / `encodedQuery`，
     *   不再二次 URL-encode），避免 `<userId>` 里的字符被转义成不可用的地址。
     * - 无法解析的 URL 原样返回，交给 UI 的加载失败回退处理。
     */
    internal fun expandAvatarCandidates(url: String): List<String> {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parsed = trimmed.toHttpUrlOrNull() ?: return listOf(trimmed)
        if (!parsed.isHttps || !parsed.host.equals(HF_AVATAR_CDN_HOST, ignoreCase = true)) {
            return listOf(trimmed)
        }
        val suffix = buildString {
            append(parsed.encodedPath)
            parsed.encodedQuery?.let { append('?').append(it) }
        }
        val mirror = "$HF_AVATAR_MIRROR_BASE$suffix"
        return if (mirror == trimmed) listOf(mirror) else listOf(mirror, trimmed)
    }

    private fun quantLabel(fileName: String): String? {
        val patterns = listOf(Regex("(?i)(?:^|[-_.])(UD-Q[0-9]+_[A-Z0-9]+(?:_[A-Z0-9]+)?)(?=[-_.]|$)"), Regex("(?i)(?:^|[-_.])(IQ[0-9]+_[A-Z0-9]+)(?=[-_.]|$)"), Regex("(?i)(?:^|[-_.])(Q[0-9]+_[A-Z0-9]+(?:_[A-Z0-9]+)?)(?=[-_.]|$)"))
        return patterns.firstNotNullOfOrNull { it.find(fileName)?.groupValues?.get(1)?.uppercase() }
    }

    private fun JsonElement?.asObject() = (this as? JsonObject)
    private fun JsonElement?.asArray() = (this as? JsonArray)?.toList()
    private fun JsonObject.obj(key: String) = this[key].asObject()
    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
    private fun JsonObject.stringList(key: String) = this[key].asArray().orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    /** ModelScope 的时间戳是 epoch 秒；转成与 HF 一致的 ISO-8601 UTC 字符串。 */
    private fun JsonObject.epochSeconds(key: String): String? =
        long(key)?.takeIf { it > 0L }?.let { runCatching { Instant.ofEpochSecond(it).toString() }.getOrNull() }

    companion object {
        /** ModelScope API 根；搜索是 `PUT $MODEL_SCOPE_API/models`（GET 404）。 */
        private const val MODEL_SCOPE_API = "https://modelscope.cn/api/v1/dolphin"

        /** 匹配任意连续空白：`\s` 覆盖 ASCII 空白（含制表符/换行），`\p{Z}` 覆盖 Unicode 分隔符（含全角空格 U+3000、不换行空格 U+00A0）。 */
        private val WHITESPACE_RUN = Regex("[\\s\\p{Z}]+")

        /**
         * ModelScope 单页条数。服务端接受 100，但先补 `gguf` 词再客户端过滤后 40 条已足够
         * 填满一屏，响应体也更小（实测 40 条约 60 KB）。
         */
        private const val MODEL_SCOPE_PAGE_SIZE = 40

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** 头像解析失败后的重试间隔（10 分钟）。 */
        const val AVATAR_FAILURE_TTL_MS: Long = 10L * 60 * 1000

        /**
         * 头像请求的超时（毫秒）。共享 client 的 `connectTimeout` 是 20 秒，那是给模型列表/下载用的；
         * 头像作为装饰信息必须更快放弃，见 [avatarClient]。
         */
        private const val AVATAR_CONNECT_TIMEOUT_MS: Long = 6_000
        private const val AVATAR_READ_TIMEOUT_MS: Long = 8_000

        /** 单个头像接口的整体上限（连接 + 读 + 重定向），保证最坏情况不会拖到一分钟。 */
        private const val AVATAR_CALL_TIMEOUT_MS: Long = 10_000

        /** HF 头像实际存放的 CDN 主机（国内不可达，见 [expandAvatarCandidates]）。 */
        private const val HF_AVATAR_CDN_HOST = "cdn-avatars.huggingface.co"

        /** 镜像 CDN 的基址：与 HF 同路径同 query 即可命中同一张图。 */
        private const val HF_AVATAR_MIRROR_BASE = "https://cdn-avatars.hf-mirror.com"

        /**
         * 组织 avatar → 用户 avatar → 用户 overview，两个 HF 主机各一套。
         *
         * **顺序是有意的**：`hf-mirror.com` 的三个接口必须排在 `huggingface.co` 之前，先问可达主机。
         * `huggingface.co` 在国内常不可达（每个请求约 20 秒才 `Connection reset`），所以它只作兜底；
         * 又不能删——其它网络环境下它仍可能可用，且 hf-mirror 全部失败时还需要它。
         */
        private val AVATAR_PATHS = listOf(
            "https://hf-mirror.com" to "/api/organizations/{owner}/avatar",
            "https://hf-mirror.com" to "/api/users/{owner}/avatar",
            "https://hf-mirror.com" to "/api/users/{owner}/overview",
            "https://huggingface.co" to "/api/organizations/{owner}/avatar",
            "https://huggingface.co" to "/api/users/{owner}/avatar",
            "https://huggingface.co" to "/api/users/{owner}/overview",
        )
    }
}
