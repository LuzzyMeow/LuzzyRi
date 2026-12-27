package me.rerere.rikkahub.utils.update

/**
 * 断点续传的纯协议逻辑：Range 请求头、Content-Range 解析、响应应追加还是重头下载。
 */
object UpdateResumeProtocol {
    data class ContentRange(
        val start: Long?,
        val end: Long?,
        val total: Long?,
    )

    sealed interface ResumeDecision {
        data object Append : ResumeDecision
        data object Restart : ResumeDecision
        data class Complete(val totalBytes: Long) : ResumeDecision
    }

    fun rangeHeader(existingBytes: Long): String? =
        if (existingBytes > 0L) "bytes=$existingBytes-" else null

    fun parseContentRange(header: String?): ContentRange? {
        val value = header?.trim().orEmpty()
        if (value.isEmpty()) return null
        Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
            .matchEntire(value)
            ?.let { match ->
                return ContentRange(
                    start = match.groupValues[1].toLongOrNull(),
                    end = match.groupValues[2].toLongOrNull(),
                    total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull(),
                )
            }
        Regex("""^bytes\s+\*/(\d+)$""", RegexOption.IGNORE_CASE)
            .matchEntire(value)
            ?.let { match ->
                return ContentRange(
                    start = null,
                    end = null,
                    total = match.groupValues[1].toLongOrNull(),
                )
            }
        return null
    }

    fun decide(
        statusCode: Int,
        existingBytes: Long,
        contentRange: ContentRange?,
        expectedTotalBytes: Long?,
    ): ResumeDecision {
        if (existingBytes <= 0L) return ResumeDecision.Restart
        return when {
            statusCode == 206 -> {
                // 没有 Content-Range 或起点不匹配时不能盲目追加，重新发起整包下载。
                val rangeStart = contentRange?.start
                if (rangeStart == null || rangeStart != existingBytes) ResumeDecision.Restart else ResumeDecision.Append
            }
            statusCode == 200 -> ResumeDecision.Restart
            statusCode == 416 -> {
                val total = expectedTotalBytes?.takeIf { it > 0L } ?: contentRange?.total
                if (total != null && existingBytes >= total) {
                    ResumeDecision.Complete(total)
                } else {
                    ResumeDecision.Restart
                }
            }
            else -> ResumeDecision.Restart
        }
    }
}

/**
 * 滑动窗口下载速度估算。时间戳使用调用方提供的单调时钟毫秒值，方便 JVM 单测。
 */
class DownloadSpeedEstimator(
    private val windowMillis: Long = 3_000L,
) {
    private data class Sample(val timeMillis: Long, val bytes: Long)

    private val samples = ArrayDeque<Sample>()
    private val lock = Any()

    fun reset(timeMillis: Long, bytes: Long) = synchronized(lock) {
        samples.clear()
        samples.addLast(Sample(timeMillis, bytes))
    }

    fun onSample(timeMillis: Long, bytes: Long) = synchronized(lock) {
        samples.addLast(Sample(timeMillis, bytes))
        while (samples.size > 2 && timeMillis - samples.first().timeMillis > windowMillis) {
            samples.removeFirst()
        }
    }

    fun bytesPerSecond(timeMillis: Long): Long = synchronized(lock) {
        if (samples.size < 2) return 0L
        val newest = samples.last()
        val oldest = samples.first()
        val elapsed = newest.timeMillis - oldest.timeMillis
        if (elapsed <= 0L) return 0L
        val delta = newest.bytes - oldest.bytes
        if (delta <= 0L) return 0L
        delta * 1_000L / elapsed
    }
}

object UpdateFormatters {
    private val PUBLISHED_AT_PATTERN = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun byteSize(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
        var value = bytes.toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return if (unitIndex == 0) {
            "${bytes} ${units[unitIndex]}"
        } else {
            String.format(java.util.Locale.US, "%.1f %s", value, units[unitIndex])
        }
    }

    fun speed(bytesPerSecond: Long): String {
        if (bytesPerSecond <= 0L) return "0 B/s"
        return "${byteSize(bytesPerSecond)}/s"
    }

    fun publishedAt(isoTimestamp: String): String {
        if (isoTimestamp.isBlank()) return ""
        return runCatching {
            java.time.Instant.parse(isoTimestamp)
                .atZone(java.time.ZoneId.systemDefault())
                .format(PUBLISHED_AT_PATTERN)
        }.getOrDefault(isoTimestamp)
    }
}
