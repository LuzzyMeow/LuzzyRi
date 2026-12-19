package me.rerere.rikkahub.utils.update

/**
 * Release 正文与资产名里的版本/校验元数据解析。
 *
 * 兼容的版本元数据写法：
 * - 资产名：`LuzzyRi-2.3.0+204-debug.apk`、`LuzzyRi-2.3.0-c204-debug.apk`
 * - 正文单独一行：`versionCode: 204`、`version_code=204`、`- **versionCode**：204`
 * - SHA-256：`sha256: <64 位十六进制>` 或 GitHub asset 的 `digest` 字段
 */
object ReleaseMetadata {
    private val ASSET_NAME_REGEX = Regex(
        """^LuzzyRi-v?(\d[\w.\-]*?)(?:(?:-c|\+c?)(\d{1,10}))?(?:-debug)?\.apk$""",
        RegexOption.IGNORE_CASE,
    )
    private val BODY_VERSION_CODE_REGEX = Regex(
        """(?im)^[ \t>]*(?:[-*+][ \t]+)?[*`_]{0,3}version[ _-]?code[*`_]{0,3}[ \t]*[:=：][ \t]*[*`_]{0,3}(\d{1,10})\b""",
    )
    private val BODY_SHA256_REGEX = Regex(
        """(?im)^[ \t>]*(?:[-*+][ \t]+)?[*`_]{0,3}sha[-_ ]?256[*`_]{0,3}[ \t]*[:=：][ \t]*[*`_]{0,3}([0-9a-fA-F]{64})\b""",
    )
    private val SHA256_DIGEST_REGEX =
        Regex("""^sha256:([0-9a-fA-F]{64})$""", RegexOption.IGNORE_CASE)
    private val BARE_SHA256_REGEX = Regex("""^[0-9a-fA-F]{64}$""")

    fun extractVersionName(assetName: String): String? {
        val match = ASSET_NAME_REGEX.matchEntire(assetName.trim()) ?: return null
        return match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    fun extractVersionCode(assetName: String): Int? =
        ASSET_NAME_REGEX.matchEntire(assetName.trim())
            ?.groupValues
            ?.getOrNull(2)
            ?.toIntOrNull()

    fun safeAssetFileName(assetName: String): String? {
        val name = assetName.trim()
        if (name.contains('/') || name.contains('\\')) return null
        if (name == "." || name == "..") return null
        return name.takeIf { extractVersionName(it) != null }
    }

    fun parseBodyVersionCode(body: String): Int? =
        BODY_VERSION_CODE_REGEX.find(body)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()

    fun parseBodySha256(body: String): String? =
        BODY_SHA256_REGEX.find(body)
            ?.groupValues
            ?.getOrNull(1)
            ?.lowercase()

    sealed interface AssetDigest {
        data object None : AssetDigest
        data class Sha256(val hex: String) : AssetDigest
        data class Unsupported(val raw: String) : AssetDigest
    }

    fun parseAssetDigest(raw: String?): AssetDigest {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return AssetDigest.None
        SHA256_DIGEST_REGEX.matchEntire(value)?.let {
            return AssetDigest.Sha256(it.groupValues[1].lowercase())
        }
        if (BARE_SHA256_REGEX.matches(value)) {
            return AssetDigest.Sha256(value.lowercase())
        }
        return AssetDigest.Unsupported(value)
    }
}
