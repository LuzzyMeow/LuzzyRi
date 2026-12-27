package me.rerere.rikkahub.utils.update

import java.io.File
import java.security.MessageDigest

/**
 * 下载完成后的本地校验。只流式读取文件，不把 APK 读入内存。
 */
object UpdateVerification {
    private val digestPattern = Regex("[0-9a-fA-F]{64}")

    fun metadataError(expectedSize: Long, expectedSha256: String?): String? = when {
        expectedSize <= 0L -> "发布信息缺少有效的文件大小，无法校验安装包"
        !digestPattern.matches(expectedSha256.orEmpty().trim()) -> "发布信息缺少有效的 SHA-256，无法校验安装包"
        else -> null
    }

    data class Result(
        val ok: Boolean,
        val sizeVerified: Boolean,
        val sha256Verified: Boolean,
        val failure: String? = null,
    )

    fun verify(file: File, expectedSize: Long, expectedSha256: String?): Result {
        if (!file.isFile) {
            return Result(false, false, false, "安装包不存在")
        }
        metadataError(expectedSize, expectedSha256)?.let { return Result(false, false, false, it) }
        val actualSize = file.length()
        if (actualSize != expectedSize) {
            return Result(
                ok = false,
                sizeVerified = false,
                sha256Verified = false,
                failure = "文件大小不一致（期望 ${UpdateFormatters.byteSize(expectedSize)}，实际 ${UpdateFormatters.byteSize(actualSize)}）",
            )
        }
        val expected = expectedSha256.orEmpty().trim()
        val actual = sha256(file)
            ?: return Result(false, true, false, "无法读取安装包进行 SHA-256 校验")
        if (!actual.equals(expected, ignoreCase = true)) {
            return Result(false, true, false, "SHA-256 不一致")
        }
        return Result(true, sizeVerified = true, sha256Verified = true)
    }

    fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }.getOrNull()
}
