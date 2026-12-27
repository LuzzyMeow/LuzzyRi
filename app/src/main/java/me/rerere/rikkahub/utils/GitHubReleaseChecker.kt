package me.rerere.rikkahub.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.common.http.await
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.utils.update.ReleaseMetadata
import me.rerere.rikkahub.utils.update.UpdateUrlPolicy
import me.rerere.rikkahub.utils.update.UpdateVersionPolicy
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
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
    val digest: String? = null,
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
 * [versionCode] 可来自资产名后缀或正文元数据，旧 release 可能为 null。
 * [source] 只记录镜像主机或 GitHub，不记录账号、Key 等敏感信息。
 */
@Serializable
data class AppUpdate(
    val version: String,
    val publishedAt: String,
    val changelog: String,
    val asset: GitHubReleaseAsset,
    val versionCode: Int? = null,
    val source: String = "",
    val sha256: String? = null,
    val digestUnsupported: String? = null,
)

data class ReleaseFetch(
    val releases: List<GitHubRelease>,
    val source: String,
    val sourceUrl: String,
)

/**
 * 通过 GitHub releases 检查 LuzzyRi 的更新。
 *
 * 请求走国内镜像轮换，每次检测都从轮换起点开始；单个请求超时 8 秒，全部镜像失败才回退直连。
 * 所有 API 与下载地址都必须通过 [UpdateUrlPolicy] 白名单。
 */
class GitHubReleaseChecker(
    client: OkHttpClient,
) {
    private val httpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** 按镜像轮换顺序拉取 releases 列表，全部失败抛出最后一次异常。 */
    suspend fun fetchReleases(): List<GitHubRelease> = fetchReleasesWithSource().releases

    /** 按镜像轮换顺序拉取 releases，并记录实际成功来源。 */
    suspend fun fetchReleasesWithSource(): ReleaseFetch = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (url in releaseApiUrls()) {
            try {
                val releases = fetchReleasesFrom(url)
                return@withContext ReleaseFetch(
                    releases = releases,
                    source = UpdateUrlPolicy.sourceForReleaseApiUrl(url),
                    sourceUrl = url,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        throw IOException(
            "检查更新失败：${lastError?.message ?: "没有可用的更新地址"}",
            lastError,
        )
    }

    /** 当前版本需要更新时返回最高版本的 LuzzyRi 安装包，否则返回 null。 */
    suspend fun latestAppUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int? = null,
    ): AppUpdate? {
        val fetched = fetchReleasesWithSource()
        return findLatestAppUpdate(
            releases = fetched.releases,
            currentVersion = currentVersion,
            currentVersionCode = currentVersionCode,
        )?.copy(source = fetched.source)
    }

    /**
     * 解析下载地址：逐个镜像 HEAD 探测，取第一个可用（200/302/307）的地址；
     * 全部不可用（或全部出错）时回退直连 github.com 的 [browserDownloadUrl]。
     */
    suspend fun resolveDownloadUrl(browserDownloadUrl: String): String = withContext(Dispatchers.IO) {
        if (!UpdateUrlPolicy.isAllowedRawDownloadUrl(browserDownloadUrl)) {
            throw IllegalArgumentException("下载地址不在允许的 LuzzyMeow/LuzzyRi 范围内")
        }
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
        resolved ?: candidates.lastOrNull() ?: browserDownloadUrl
    }

    private suspend fun fetchReleasesFrom(url: String): List<GitHubRelease> {
        if (!UpdateUrlPolicy.isAllowedReleaseApiUrl(url)) {
            throw IOException("更新源不在允许范围")
        }
        val response = executeFollowingRedirects(
            url = url,
            isAllowed = UpdateUrlPolicy::isAllowedReleaseApiUrl,
        ) { currentUrl ->
            Request.Builder()
                .url(currentUrl)
                .get()
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader(
                    "User-Agent",
                    "LuzzyRi ${BuildConfig.VERSION_NAME} #${BuildConfig.VERSION_CODE}"
                )
                .build()
        }
        return response.use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} ($url)")
            parseReleases(resp.body.string())
        }
    }

    private suspend fun executeFollowingRedirects(
        url: String,
        isAllowed: (String) -> Boolean,
        buildRequest: (String) -> Request,
    ): Response {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            if (!isAllowed(current)) throw IOException("URL 不在允许范围")
            val response = httpClient.newCall(buildRequest(current)).await()
            if (response.code in 300..399 && response.code != 304) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) throw IOException("重定向缺少 Location")
                current = UpdateUrlPolicy.resolveRedirect(current, location)
                    ?: throw IOException("重定向地址无效")
            } else {
                return response
            }
        }
        throw IOException("重定向次数过多")
    }

    private suspend fun probe(url: String): Boolean {
        if (!UpdateUrlPolicy.isAllowedDownloadRequestUrl(url)) return false
        val response = httpClient.newCall(
            Request.Builder()
                .url(url)
                .head()
                .addHeader("User-Agent", "LuzzyRi ${BuildConfig.VERSION_NAME}")
                .build()
        ).await()
        return response.use {
            it.code == 200 || it.code == 302 || it.code == 307
        }
    }

    companion object {
        /** GitHub releases API（新仓库 LuzzyMeow/LuzzyRi）：一次取最近 10 个 release。 */
        const val RELEASES_API_URL = UpdateUrlPolicy.RELEASES_API_URL

        /** 镜像前缀按实测可用性排序，地址形式为 `<mirror>/<github 原始 URL>`。 */
        val MIRROR_PREFIXES: List<String> = UpdateUrlPolicy.MIRROR_PREFIXES

        private const val TIMEOUT_SECONDS = 8L
        private const val MAX_REDIRECTS = 5

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** 每次检测都从轮换起点开始，起点固定为列表首个镜像。 */
        fun rotationStartIndex(): Int = 0

        /** releases API 的候选地址：镜像轮换在前，直连 api.github.com 兜底。 */
        fun releaseApiUrls(startIndex: Int = rotationStartIndex()): List<String> =
            UpdateUrlPolicy.releaseApiUrls(startIndex)

        /** 资产下载的候选地址：镜像轮换在前，直连 github.com 兜底。 */
        fun downloadUrls(
            browserDownloadUrl: String,
            startIndex: Int = rotationStartIndex(),
        ): List<String> = UpdateUrlPolicy.downloadCandidates(browserDownloadUrl, startIndex)

        /** 按起点把列表旋转一次，用于轮换。 */
        fun rotate(list: List<String>, startIndex: Int): List<String> =
            UpdateUrlPolicy.rotate(list, startIndex)

        fun parseReleases(body: String): List<GitHubRelease> =
            json.decodeFromString<List<GitHubRelease>>(body)

        /** 从资产名提取应用版本，非 LuzzyRi 安装包返回 null。 */
        fun extractAppVersion(assetName: String): String? =
            ReleaseMetadata.extractVersionName(assetName)

        /** 从资产名后缀提取 versionCode：`+204` / `-c204`。 */
        fun extractVersionCode(assetName: String): Int? =
            ReleaseMetadata.extractVersionCode(assetName)

        /** 从 release 正文单独一行提取 versionCode 元数据。 */
        fun parseVersionCodeFromBody(body: String): Int? =
            ReleaseMetadata.parseBodyVersionCode(body)

        /** 从 release 正文单独一行提取 SHA-256。 */
        fun parseSha256FromBody(body: String): String? =
            ReleaseMetadata.parseBodySha256(body)

        /**
         * 在所有 release 的资产里取版本最高的候选（不要求高于当前版本）。
         * 资产 URL 必须来自 LuzzyMeow/LuzzyRi 的 release 下载路径，否则忽略。
         */
        fun findLatestAppUpdateCandidate(
            releases: List<GitHubRelease>,
            source: String = "",
        ): AppUpdate? {
            var best: AppUpdate? = null
            for (release in releases) {
                if (release.draft || release.prerelease) continue
                for (asset in release.assets) {
                    val version = ReleaseMetadata.extractVersionName(asset.name) ?: continue
                    if (ReleaseMetadata.safeAssetFileName(asset.name) == null) continue
                    if (!UpdateUrlPolicy.isAllowedRawDownloadUrl(asset.browserDownloadUrl)) continue

                    val versionCode =
                        ReleaseMetadata.extractVersionCode(asset.name)
                            ?: ReleaseMetadata.parseBodyVersionCode(release.body)
                    val digest = ReleaseMetadata.parseAssetDigest(asset.digest)
                    val bodySha256 = ReleaseMetadata.parseBodySha256(release.body)
                    val sha256 = when (digest) {
                        is ReleaseMetadata.AssetDigest.Sha256 -> digest.hex
                        is ReleaseMetadata.AssetDigest.None -> bodySha256
                        is ReleaseMetadata.AssetDigest.Unsupported -> bodySha256
                    }
                    val digestUnsupported =
                        (digest as? ReleaseMetadata.AssetDigest.Unsupported)
                            ?.raw
                            ?.takeIf { sha256 == null }

                    val candidate = AppUpdate(
                        version = version,
                        publishedAt = release.publishedAt,
                        changelog = release.body,
                        asset = asset,
                        versionCode = versionCode,
                        source = source,
                        sha256 = sha256,
                        digestUnsupported = digestUnsupported,
                    )
                    if (best == null || UpdateVersionPolicy.compareCandidates(
                            firstVersion = candidate.version,
                            firstVersionCode = candidate.versionCode,
                            secondVersion = best.version,
                            secondVersionCode = best.versionCode,
                        ) > 0
                    ) {
                        best = candidate
                    }
                }
            }
            return best
        }

        /**
         * 只在候选严格高于当前版本时返回。比较规则见 [UpdateVersionPolicy]：
         * versionName 或 versionCode 任一显著更高即视为更新。
         */
        fun findLatestAppUpdate(
            releases: List<GitHubRelease>,
            currentVersion: String,
            currentVersionCode: Int? = null,
        ): AppUpdate? {
            val latest = findLatestAppUpdateCandidate(releases) ?: return null
            return latest.takeIf {
                UpdateVersionPolicy.isRemoteNewer(
                    remoteVersion = it.version,
                    remoteVersionCode = it.versionCode,
                    localVersion = currentVersion,
                    localVersionCode = currentVersionCode,
                )
            }
        }
    }
}
