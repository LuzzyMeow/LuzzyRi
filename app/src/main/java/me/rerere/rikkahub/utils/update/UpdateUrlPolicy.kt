package me.rerere.rikkahub.utils.update

import java.net.URI

/**
 * 更新源与下载地址白名单。
 *
 * 只允许 LuzzyMeow/LuzzyRi 仓库、配置的 GitHub 镜像前缀，以及 GitHub 官方 release
 * 资产重定向域名。任何来自 release JSON 的地址在进入下载队列前都要经过这里。
 */
object UpdateUrlPolicy {
    const val OWNER = "LuzzyMeow"
    const val REPO = "LuzzyRi"
    const val RELEASES_API_URL =
        "https://api.github.com/repos/$OWNER/$REPO/releases?per_page=10"

    val MIRROR_PREFIXES: List<String> = listOf(
        "https://gh-proxy.com/",
        "https://hk.gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.net/",
        "https://gh.llkk.cc/",
    )

    private val OFFICIAL_ASSET_HOSTS = setOf(
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )
    private const val RELEASE_DOWNLOAD_PREFIX = "/$OWNER/$REPO/releases/download/"

    fun rotate(list: List<String>, startIndex: Int): List<String> {
        if (list.isEmpty()) return list
        val start = ((startIndex % list.size) + list.size) % list.size
        return list.drop(start) + list.take(start)
    }

    fun releaseApiUrls(startIndex: Int = 0): List<String> =
        rotate(MIRROR_PREFIXES, startIndex).map { it + RELEASES_API_URL } + RELEASES_API_URL

    fun downloadCandidates(rawUrl: String, startIndex: Int = 0): List<String> {
        if (!isAllowedRawDownloadUrl(rawUrl)) return emptyList()
        return (rotate(MIRROR_PREFIXES, startIndex).map { it + rawUrl } + rawUrl).distinct()
    }

    /**
     * Release 图文里的图片候选地址：仅允许本仓库 release 资产，走与 APK 下载完全相同的镜像轮换
     * 与 GitHub 直连兜底；其它外链图片返回空列表，不加载。
     */
    fun releaseNoteImageCandidates(rawUrl: String, startIndex: Int = 0): List<String> {
        if (!isAllowedRawDownloadUrl(rawUrl)) return emptyList()
        return downloadCandidates(rawUrl, startIndex)
    }

    fun isAllowedReleaseApiUrl(url: String): Boolean {
        if (url == RELEASES_API_URL) return true
        return MIRROR_PREFIXES.any { prefix -> url == prefix + RELEASES_API_URL }
    }

    fun isAllowedRawDownloadUrl(url: String): Boolean {
        val uri = parse(url) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.host.equals("github.com", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        if (uri.rawQuery != null || uri.rawFragment != null) return false

        val path = uri.rawPath ?: return false
        if (!path.startsWith(RELEASE_DOWNLOAD_PREFIX)) return false
        val rest = path.removePrefix(RELEASE_DOWNLOAD_PREFIX)
        val segments = rest.split('/')
        if (segments.size < 2) return false
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return false

        val lower = path.lowercase()
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c")) return false
        return true
    }

    fun isAllowedDownloadRequestUrl(url: String): Boolean {
        if (isAllowedRawDownloadUrl(url)) return true
        return MIRROR_PREFIXES.any { prefix ->
            url.startsWith(prefix) && isAllowedRawDownloadUrl(url.removePrefix(prefix))
        }
    }

    fun isAllowedOfficialAssetRedirectUrl(url: String): Boolean {
        val uri = parse(url) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        if (host !in OFFICIAL_ASSET_HOSTS) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        if (uri.rawFragment != null) return false
        return !uri.rawPath.isNullOrBlank()
    }

    fun isAllowedDownloadRedirectUrl(url: String): Boolean =
        isAllowedDownloadRequestUrl(url) || isAllowedOfficialAssetRedirectUrl(url)

    fun sourceForReleaseApiUrl(url: String): String {
        if (url == RELEASES_API_URL) return "GitHub"
        val prefix = MIRROR_PREFIXES.firstOrNull { url.startsWith(it) } ?: return "GitHub"
        return hostOf(url).takeIf { it.isNotBlank() }
            ?: prefix.removePrefix("https://").trimEnd('/')
    }

    fun sourceForDownloadUrl(url: String): String {
        if (isAllowedRawDownloadUrl(url)) return "GitHub"
        if (isAllowedOfficialAssetRedirectUrl(url)) return "GitHub"
        return hostOf(url).ifBlank { "GitHub" }
    }

    fun resolveRedirect(currentUrl: String, location: String): String? = runCatching {
        URI(currentUrl).resolve(location).toString()
    }.getOrNull()

    fun hostOf(url: String): String = parse(url)?.host.orEmpty()

    private fun parse(url: String): URI? = runCatching { URI(url) }.getOrNull()
}
