package me.rerere.rikkahub.data.craft

/**
 * 用户常见的扩展名别名。清单里写 `tif`/`jpg`，工具侧同时接受 `.tiff`/`.jpeg`。
 * 只做展示/校验层归一化，不改变实际交给 CLI 的路径。
 */
internal val CraftFormatAliases: Map<String, String> = mapOf(
    "tiff" to "tif",
    "jpeg" to "jpg",
    "jpe" to "jpg",
)

internal fun canonicalCraftFormat(extension: String): String {
    val normalized = extension.trim().lowercase()
    return CraftFormatAliases[normalized] ?: normalized
}

internal fun isCraftFormatSupported(formats: List<String>, extension: String): Boolean {
    val canonical = canonicalCraftFormat(extension)
    return formats.any { canonicalCraftFormat(it) == canonical }
}
