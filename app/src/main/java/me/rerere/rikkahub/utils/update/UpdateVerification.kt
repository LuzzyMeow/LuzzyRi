package me.rerere.rikkahub.utils.update

import java.io.File
import java.security.MessageDigest

/**
 * 下载完成后的本地校验。只流式读取文件，不把 APK 读入内存。
 */
object UpdateVerification {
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
        val actualSize = file.length()
        val hasExpectedSize = expectedSize > 0L
        if (hasExpectedSize && actualSize != expectedSize) {
            return Result(
                ok = false,
                sizeVerified = false,
                sha256Verified = false,
                failure = "文件大小不一致（期望 ${UpdateFormatters.byteSize(expectedSize)}，实际 ${UpdateFormatters.byteSize(actualSize)}）",
            )
        }
        val expected = expectedSha256?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        if (expected == null) {
            if (!hasExpectedSize) {
                return Result(false, false, false, "发布信息缺少文件大小与 SHA-256，无法校验")
            }
            return Result(true, sizeVerified = true, sha256Verified = false)
        }
        val actual = sha256(file)
            ?: return Result(false, hasExpectedSize, false, "无法读取安装包进行 SHA-256 校验")
        if (!actual.equals(expected, ignoreCase = true)) {
            return Result(false, hasExpectedSize, false, "SHA-256 不一致")
        }
        return Result(true, sizeVerified = hasExpectedSize, sha256Verified = true)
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
