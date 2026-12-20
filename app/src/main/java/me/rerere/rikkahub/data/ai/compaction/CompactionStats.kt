package me.rerere.rikkahub.data.ai.compaction

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File

@Serializable
data class CompactionStatsSnapshot(
    val checkpoints: Int = 0,
    val archivedMessages: Int = 0,
    val sourceChars: Long = 0,
    val summaryChars: Long = 0,
    val maskCount: Int = 0,
    val maskSavedChars: Long = 0,
    val snipCount: Int = 0,
    val snipSavedTokens: Double = 0.0,
    val maskEntries: Map<String, Long> = emptyMap(),
    val snipEntries: Map<String, Double> = emptyMap(),
)

class CompactionStatsStore internal constructor(
    private val file: File,
) {
    constructor(context: Context) : this(File(context.filesDir, "compaction-stats.json"))

    private val _stats = MutableStateFlow(load())
    val stats = _stats.asStateFlow()

    fun recordCheckpoint(messages: Int, sourceChars: Int, summaryChars: Int) {
        val current = _stats.value
        val updated = current.copy(
            checkpoints = current.checkpoints + 1,
            archivedMessages = current.archivedMessages + messages.coerceAtLeast(0),
            sourceChars = current.sourceChars + sourceChars.coerceAtLeast(0),
            summaryChars = current.summaryChars + summaryChars.coerceAtLeast(0),
        )
        _stats.value = updated
        persist(updated)
    }

    fun recordMask(maskedCount: Int, savedChars: Int) {
        if (maskedCount <= 0 && savedChars <= 0) return
        val current = _stats.value
        val updated = current.copy(
            maskCount = current.maskCount + maskedCount.coerceAtLeast(0),
            maskSavedChars = current.maskSavedChars + savedChars.coerceAtLeast(0),
        )
        _stats.value = updated
        persist(updated)
    }

    /** 同一个工具输出被多个模型步骤重复遮蔽时只计入一次。 */
    fun recordMask(entries: List<MaskedTextEntry>) {
        val current = _stats.value
        val fresh = entries
            .filter { it.fingerprint !in current.maskEntries && it.savedChars > 0 }
            .distinctBy { it.fingerprint }
        if (fresh.isEmpty()) return
        val mergedEntries = current.maskEntries.toMutableMap()
        fresh.forEach { mergedEntries[it.fingerprint] = it.savedChars.toLong() }
        val prunedEntries = pruneEntries(mergedEntries)
        val updated = current.copy(
            maskCount = current.maskCount + fresh.size,
            maskSavedChars = current.maskSavedChars + fresh.sumOf { it.savedChars.toLong() },
            maskEntries = prunedEntries,
        )
        _stats.value = updated
        persist(updated)
    }

    fun recordSnip(savedTokens: Double) {
        if (savedTokens <= 0.0) return
        val current = _stats.value
        val updated = current.copy(
            snipCount = current.snipCount + 1,
            snipSavedTokens = current.snipSavedTokens + savedTokens.coerceAtLeast(0.0),
        )
        _stats.value = updated
        persist(updated)
    }

    /** 同一批工具输出被多个步骤重复截断时只保留首次统计。 */
    fun recordSnip(entries: List<MaskedTextEntry>) {
        val current = _stats.value
        val fresh = entries
            .filter { it.fingerprint !in current.snipEntries && it.savedTokens > 0.0 }
            .distinctBy { it.fingerprint }
        if (fresh.isEmpty()) return
        val mergedEntries = current.snipEntries.toMutableMap()
        fresh.forEach { mergedEntries[it.fingerprint] = it.savedTokens }
        val prunedEntries = pruneEntries(mergedEntries)
        val updated = current.copy(
            snipCount = current.snipCount + 1,
            snipSavedTokens = current.snipSavedTokens + fresh.sumOf { it.savedTokens },
            snipEntries = prunedEntries,
        )
        _stats.value = updated
        persist(updated)
    }

    private fun <V> pruneEntries(entries: Map<String, V>): Map<String, V> {
        if (entries.size <= MAX_TRACKED_ENTRIES) return entries
        return entries.entries
            .drop(entries.size - MAX_TRACKED_ENTRIES)
            .associate { it.key to it.value }
    }

    private fun load(): CompactionStatsSnapshot = runCatching {
        if (!file.exists()) return CompactionStatsSnapshot()
        JsonInstant.decodeFromString<CompactionStatsSnapshot>(file.readText())
    }.getOrDefault(CompactionStatsSnapshot())

    private fun persist(snapshot: CompactionStatsSnapshot) {
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(JsonInstant.encodeToString(snapshot))
            if (!temp.renameTo(file)) {
                file.writeText(temp.readText())
                temp.delete()
            }
        }
    }

    private companion object {
        const val MAX_TRACKED_ENTRIES = 512
    }
}
