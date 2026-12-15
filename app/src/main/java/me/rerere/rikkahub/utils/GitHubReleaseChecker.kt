package me.rerere.rikkahub.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.common.http.await
import me.rerere.rikkahub.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * GitHub release 里的一个产物。
 */
@Serializable
data class GitHubReleaseAsset(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    val size: Long = 0L,
)

/**
 * GitHub release。tag 是产品版本（v2.x 体系），不能当作应用版本使用，
 * 应用版本只能从 LuzzyRi 资产名里取（见 [GitHubReleaseChecker.extractAppVersion]）。
 */
@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val assets: List<GitHubReleaseAsset> = emptyList(),
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

/**
 * 从 release 资产里挑出的 LuzzyRi 安装包。
 *
 * [version] 来自资产名而不是 tag；[asset] 是命中的安装包。
 */
data class AppUpdate(
    val version: String,
    val publishedAt: String,
    val changelog: String,
    val asset: GitHubReleaseAsset,
)

/**
 * 通过 GitHub releases 检查 LuzzyRi 的更新。
 *
 * 请求走国内镜像轮换，每次检测都从轮换起点开始；单个请求超时 8 秒，全部镜像失败才回退直连。
 */
class GitHubReleaseChecker(
    client: OkHttpClient,
) {
    private val httpClient = client.newBuilder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** 按镜像轮换顺序拉取 releases 列表，全部失败抛出最后一次异常。 */
    suspend fun fetchReleases(): List<GitHubRelease> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        var releases: List<GitHubRelease>? = null
        for (url in releaseApiUrls()) {
            try {
                releases = fetchReleasesFrom(url)
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        releases ?: throw IOException(
            "检查更新失败：${lastError?.message ?: "没有可用的更新地址"}",
            lastError,
        )
    }

    /** 当前版本需要更新时返回最高版本的 LuzzyRi 安装包，否则返回 null。 */
    suspend fun latestAppUpdate(currentVersion: String = BuildConfig.VERSION_NAME): AppUpdate? =
        findLatestAppUpdate(fetchReleases(), currentVersion)

    /**
     * 解析下载地址：逐个镜像 HEAD 探测，取第一个可用（200/302）的地址；
     * 全部不可用（或全部出错）时回退直连 github.com 的 [browserDownloadUrl]。
     */
    suspend fun resolveDownloadUrl(browserDownloadUrl: String): String = withContext(Dispatchers.IO) {
        val candidates = downloadUrls(browserDownloadUrl)
        var resolved: String? = null
        for (url in candidates) {
            val available = try {
                probe(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }
            if (available) {
                resolved = url
                break
            }
        }
        // 全部镜像探测失败时不阻断下载，直接交给直连地址
        resolved ?: candidates.last()
    }

    private suspend fun fetchReleasesFrom(url: String): List<GitHubRelease> {
        val response = httpClient.newCall(
            Request.Builder()
                .url(url)
                .get()
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader(
                    "User-Agent",
                    "LuzzyRi ${BuildConfig.VERSION_NAME} #${BuildConfig.VERSION_CODE}"
                )
                .build()
        ).await()
        return response.use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} ($url)")
            parseReleases(resp.body.string())
        }
    }

    private suspend fun probe(url: String): Boolean {
        val response = httpClient.newCall(
            Request.Builder()
                .url(url)
                .head()
                .addHeader("User-Agent", "LuzzyRi ${BuildConfig.VERSION_NAME}")
                .build()
        ).await()
        return response.use { it.code == 200 || it.code == 302 }
    }

    companion object {
        /** GitHub releases API（新仓库 LuzzyMeow/LuzzyRi）：一次取最近 10 个 release。 */
        const val RELEASES_API_URL =
            "https://api.github.com/repos/LuzzyMeow/LuzzyRi/releases?per_page=10"

        /** 镜像前缀按实测可用性排序，地址形式为 `<mirror>/<github 原始 URL>`。 */
        val MIRROR_PREFIXES: List<String> = listOf(
            "https://gh-proxy.com/",
            "https://hk.gh-proxy.com/",
            "https://ghfast.top/",
            "https://ghproxy.net/",
            "https://gh.llkk.cc/",
        )

        /** 资产名里的应用版本：LuzzyRi-1.0.47-debug.apk → 1.0.47 */
        private val ASSET_VERSION_REGEX = Regex("""LuzzyRi-(\d[\w.\-]*)-debug\.apk""")

        private const val TIMEOUT_SECONDS = 8L

        private val json = Json { ignoreUnknownKeys = true }

        /** 每次检测都从轮换起点开始，起点固定为列表首个镜像。 */
        fun rotationStartIndex(): Int = 0

        /** releases API 的候选地址：镜像轮换在前，直连 api.github.com 兜底。 */
        fun releaseApiUrls(startIndex: Int = rotationStartIndex()): List<String> =
            rotate(MIRROR_PREFIXES, startIndex).map { it + RELEASES_API_URL } + RELEASES_API_URL

        /** 资产下载的候选地址：镜像轮换在前，直连 github.com 兜底。 */
        fun downloadUrls(
            browserDownloadUrl: String,
            startIndex: Int = rotationStartIndex()
        ): List<String> = rotate(MIRROR_PREFIXES, startIndex).map { it + browserDownloadUrl } +
            browserDownloadUrl

        /** 按起点把列表旋转一次，用于轮换。 */
        fun rotate(list: List<String>, startIndex: Int): List<String> {
            if (list.isEmpty()) return list
            val start = ((startIndex % list.size) + list.size) % list.size
            return list.drop(start) + list.take(start)
        }

        fun parseReleases(body: String): List<GitHubRelease> =
            json.decodeFromString<List<GitHubRelease>>(body)

        /** 从资产名提取应用版本，非 LuzzyRi 的 debug 安装包返回 null。 */
        fun extractAppVersion(assetName: String): String? =
            ASSET_VERSION_REGEX.find(assetName)?.groupValues?.getOrNull(1)

        /**
         * 在所有 release 的资产里取应用版本最高的一个；只有严格高于 [currentVersion] 才算有更新。
         * 不使用 release tag 比较，避免产品版本与 app 版本误判。
         */
        fun findLatestAppUpdate(
            releases: List<GitHubRelease>,
            currentVersion: String,
        ): AppUpdate? {
            var best: AppUpdate? = null
            for (release in releases) {
                if (release.draft) continue
                for (asset in release.assets) {
                    val version = extractAppVersion(asset.name) ?: continue
                    if (best == null || Version(version) > Version(best.version)) {
                        best = AppUpdate(
                            version = version,
                            publishedAt = release.publishedAt,
                            changelog = release.body,
                            asset = asset,
                        )
                    }
                }
            }
            val latest = best ?: return null
            return latest.takeIf { Version(it.version) > Version(currentVersion) }
        }
    }
}
