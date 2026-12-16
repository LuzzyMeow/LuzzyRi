package me.rerere.rikkahub.data.localmodels

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 编译进 App 的 llama.cpp 版本。
 *
 * **单一事实来源**是仓库里的 `ai/src/main/cpp/UPSTREAM.md`（子模块固定 commit + tag 的 peeled commit）。
 * 这里只是它的只读镜像：`LlamaCppEngineVersionTest` 会断言两者一致，改子模块时测试会失败提醒同步。
 *
 * 为什么还要在 App 里存一份：APK 里没有 `UPSTREAM.md`，而版本信息必须能离线展示。
 * 为什么不能热更新：llama.cpp 由 CMake `add_subdirectory` + `BUILD_SHARED_LIBS OFF` 静态编进
 * `libllamacpp_jni.so`，引擎与应用原生库是同一个二进制；App 内没有任何替换它的途径，
 * 升级只能由开发者更新子模块后重新发布 App。UI 文案必须如实说明这一点，不得出现假升级。
 */
object LlamaCppEngineVersion {
    /** 与 `UPSTREAM.md` 的 Release tag 一致。 */
    const val TAG: String = "v1.1.1"

    /** 与 `UPSTREAM.md` 的 Fixed checkout commit 一致。 */
    const val COMMIT: String = "1579b02545274244eb159d204218d8dfab37baf0"

    /**
     * 匿名镜像（GitCode）。官方 GitHub 在获取该子模块时不可达（见 UPSTREAM.md），
     * 检查更新也只走镜像，不依赖 github.com。
     */
    const val MIRROR_REPO: String = "https://gitcode.com/gh_mirrors/ll/llama.cpp"

    /** tag 的 peeled commit 的前 12 位，UI 展示用。 */
    val shortCommit: String get() = COMMIT.take(12)
}

/** GitCode 镜像上的一个 tag（`ls-refs` 解析结果）。 */
data class LlamaCppRemoteTag(
    /** 形如 `v1.1.1`（已去掉 `refs/tags/` 前缀）。 */
    val name: String,
    /** tag 对象自身的 SHA（轻量 tag 时与 [commit] 相同）。 */
    val objectId: String,
    /** peel 后的 commit SHA（`peeled:` 字段；没有该字段时取 [objectId]）。 */
    val commit: String,
)

/** 引擎更新检查结果。失败必须区别于「已是最新」，否则网络挂了会被误报成最新。 */
sealed interface LlamaCppUpdateStatus {
    /** 镜像可解析且最高 tag 就是当前内置版本，commit 也一致。 */
    data class UpToDate(val latestTag: String) : LlamaCppUpdateStatus

    /** 镜像有更新版本，或同名 tag 被重打到了别的 commit。 */
    data class UpdateAvailable(
        val latestTag: String,
        val latestCommit: String,
        /** true = 同名 tag 的 commit 变了（被重打）；false = 版本号更高。 */
        val tagRepointed: Boolean,
    ) : LlamaCppUpdateStatus

    /** 网络/解析失败，或无法判断。 */
    data class Failed(val message: String) : LlamaCppUpdateStatus
}

/** 仅保留 `v<主>.<次>.<修>` 形式的正式 release tag；排除 `v1.0.0-b12359-b1b770d`、`gguf-vX` 等。 */
private val RELEASE_TAG_REGEX = Regex("""^v(\d+)\.(\d+)\.(\d+)$""")

internal fun releaseVersionParts(tag: String): List<Int>? =
    RELEASE_TAG_REGEX.matchEntire(tag)?.groupValues?.drop(1)?.mapNotNull { it.toIntOrNull() }

private fun compareVersionParts(a: List<Int>, b: List<Int>): Int {
    for (index in 0 until maxOf(a.size, b.size)) {
        val diff = (a.getOrNull(index) ?: 0) - (b.getOrNull(index) ?: 0)
        if (diff != 0) return diff
    }
    return 0
}

/**
 * 取镜像上最新的正式 release tag：先比版本号，版本号相同再取名字字典序较大者（确定性）。
 * 没有任何合法 release tag 时返回 null。
 */
fun pickLatestLlamaCppTag(tags: List<LlamaCppRemoteTag>): LlamaCppRemoteTag? = tags
    .filter { releaseVersionParts(it.name) != null }
    .sortedWith(Comparator { left, right ->
        val byVersion = compareVersionParts(releaseVersionParts(right.name)!!, releaseVersionParts(left.name)!!)
        if (byVersion != 0) byVersion else right.name.compareTo(left.name)
    })
    .firstOrNull()

/**
 * 比对内置版本与镜像 tags。同时比对 tag 与 commit：
 * - 镜像最高 tag 版本更高 → 有更新；
 * - 版本相同但 peeled commit 不同 → tag 被重打，也需要重新构建；
 * - 版本相同且 commit 相同 → 已是最新。
 */
fun evaluateLlamaCppUpdate(
    installedTag: String,
    installedCommit: String,
    tags: List<LlamaCppRemoteTag>,
): LlamaCppUpdateStatus {
    val installedParts = releaseVersionParts(installedTag)
        ?: return LlamaCppUpdateStatus.Failed("内置版本号无法解析：$installedTag")
    val latest = pickLatestLlamaCppTag(tags)
        ?: return LlamaCppUpdateStatus.Failed("镜像没有可识别的发布 tag")
    val latestParts = releaseVersionParts(latest.name)!!
    val diff = compareVersionParts(latestParts, installedParts)
    return when {
        diff > 0 -> LlamaCppUpdateStatus.UpdateAvailable(
            latestTag = latest.name,
            latestCommit = latest.commit,
            tagRepointed = false,
        )
        diff < 0 -> LlamaCppUpdateStatus.UpToDate(latestTag = latest.name)
        latest.commit.equals(installedCommit, ignoreCase = true) ->
            LlamaCppUpdateStatus.UpToDate(latestTag = latest.name)
        else -> LlamaCppUpdateStatus.UpdateAvailable(
            latestTag = latest.name,
            latestCommit = latest.commit,
            tagRepointed = true,
        )
    }
}

/**
 * 解析 git 协议 v2 `ls-refs` 响应（pkt-line）。
 *
 * 实测（2026-12，GitCode 镜像）：请求体带 `command=ls-refs` + `peel` + `ref-prefix refs/tags/v` 时，
 * 响应约 1.7 KB、0.3 秒返回，每条形如：
 * `006e<tagObjSha> refs/tags/v1.1.1 peeled:<commitSha>\n`
 * 轻量 tag 没有 `peeled:`，此时 SHA 本身就是 commit。
 * 同一 SHA 可能同时出现在 `refs/tags/x` 与 `refs/tags/x^{}` 两行（dumb info/refs 格式），这里也兼容。
 */
fun parseLlamaCppTags(response: String): List<LlamaCppRemoteTag> {
    // 行形态：`<tagObjSha> refs/tags/v1.1.1 peeled:<commitSha>`（协议 v2，带 peel）
    // 或 `refs/tags/v1.1.1^{}` 的独立行（dumb info/refs，注释 tag）。
    val direct = LinkedHashMap<String, Pair<String, String?>>()
    val peeledLines = HashMap<String, String>()
    REF_LINE.findAll(response).forEach { match ->
        val sha = match.groupValues[1]
        val rawName = match.groupValues[2]
        val peeled = match.groupValues[3].takeIf { it.isNotEmpty() }
        if (rawName.endsWith("^{}")) {
            peeledLines[rawName.removeSuffix("^{}")] = sha
        } else {
            direct[rawName] = sha to peeled
        }
    }
    return direct.map { (rawName, pair) ->
        val (objectId, peeled) = pair
        LlamaCppRemoteTag(
            name = rawName.removePrefix("refs/tags/"),
            objectId = objectId,
            commit = peeled ?: peeledLines[rawName] ?: objectId,
        )
    }
}

private val REF_LINE = Regex("""([0-9a-f]{40}) (refs/tags/[^\s]+)(?: peeled:([0-9a-f]{40}))?""")

/** 构造 git v2 `ls-refs` 请求体（pkt-line）。仅请求 v 开头的 tag，响应很小。 */
internal fun llamaCppLsRefsRequestBody(agent: String = "LuzzyRi"): String = buildString {
    append(pktLine("command=ls-refs\n"))
    append(pktLine("agent=git/2.47.0\n"))
    append("0001")
    append(pktLine("peel\n"))
    append(pktLine("ref-prefix refs/tags/v\n"))
    append("0000")
}

private fun pktLine(payload: String): String {
    val length = payload.toByteArray(Charsets.UTF_8).size + 4
    return "%04x%s".format(length, payload)
}

/**
 * llama.cpp 引擎更新检查器。
 *
 * 请求 GitCode 镜像的 git-upload-pack（协议 v2 `ls-refs`，只拉 `refs/tags/v` 前缀，响应约 1.7 KB）。
 * 超时上限 8 秒（连接/读/整体），失败返回 [LlamaCppUpdateStatus.Failed]，绝不冒充「已是最新」。
 * 检查结果只用于提示：引擎无法在 App 内替换，见 [LlamaCppEngineVersion]。
 */
class LlamaCppReleaseChecker(client: OkHttpClient) {
    private val http = client.newBuilder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun check(): LlamaCppUpdateStatus = withContext(Dispatchers.IO) {
        try {
            val tags = fetchTags()
            evaluateLlamaCppUpdate(LlamaCppEngineVersion.TAG, LlamaCppEngineVersion.COMMIT, tags)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            LlamaCppUpdateStatus.Failed(error.message ?: error.javaClass.simpleName)
        }
    }

    /** 仅取镜像的 tags；失败抛出 IOException（由 [check] 转成 Failed）。 */
    suspend fun fetchTags(): List<LlamaCppRemoteTag> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${LlamaCppEngineVersion.MIRROR_REPO}.git/git-upload-pack")
            .header("User-Agent", "LuzzyRi")
            .header("Git-Protocol", "version=2")
            .post(llamaCppLsRefsRequestBody().toByteArray(Charsets.UTF_8).toRequestBody(UPLOAD_PACK_MEDIA_TYPE))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val tags = parseLlamaCppTags(response.body.string())
            if (tags.isEmpty()) throw IOException("镜像响应里没有 tag")
            tags
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 8L
        val UPLOAD_PACK_MEDIA_TYPE = "application/x-git-upload-pack-request".toMediaType()
    }
}
