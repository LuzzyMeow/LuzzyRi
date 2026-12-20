package me.rerere.rikkahub.data.skills

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File
import java.net.URI

internal object SkillOrigins {
    const val BUILTIN = "builtin"
    const val USER = "user"
    const val IMPORT = "import"
}

@Serializable
data class SkillCatalogRecord(
    val directory_name: String,
    val origin: String,
    val source: String? = null,
    val imported_at: Long = 0L,
    val package_digest: String = "",
    val file_count: Int = 0,
    val total_bytes: Long = 0L,
    val fingerprint: String = "",
)

@Serializable
private data class SkillCatalogFile(
    val schema_version: Int = SKILL_CATALOG_SCHEMA_VERSION,
    val entries: List<SkillCatalogRecord> = emptyList(),
)

internal const val SKILL_CATALOG_SCHEMA_VERSION = 1

internal data class SkillCatalogSnapshot(
    val entries: List<SkillCatalogRecord>,
    val valid: Boolean,
)

/**
 * `files/skill_catalog/catalog.json` 只存不可移植的运行期来源信息：
 * 目录名、origin、去敏来源、导入时间、整包摘要与文件统计。
 * license/description/version 等可移植元数据仍以每个 Skill 的 SKILL.md 为唯一事实源，不在此双写。
 */
internal class SkillCatalogStore(
    private val directory: File,
) {
    val file: File get() = directory.resolve("catalog.json")

    fun load(): SkillCatalogSnapshot {
        if (!file.isFile) return SkillCatalogSnapshot(emptyList(), valid = false)
        return runCatching {
            val document = JsonInstant.decodeFromString<SkillCatalogFile>(file.readText())
            if (document.schema_version != SKILL_CATALOG_SCHEMA_VERSION) {
                return SkillCatalogSnapshot(emptyList(), valid = false)
            }
            val deduplicated = linkedMapOf<String, SkillCatalogRecord>()
            document.entries.forEach { record ->
                if (record.directory_name.isBlank()) return@forEach
                deduplicated["${record.origin}:${record.directory_name}"] = record.copy(
                    source = sanitizeSkillSource(record.source),
                )
            }
            SkillCatalogSnapshot(deduplicated.values.toList(), valid = true)
        }.getOrElse {
            SkillCatalogSnapshot(emptyList(), valid = false)
        }
    }

    fun save(entries: List<SkillCatalogRecord>): Boolean {
        val document = SkillCatalogFile(
            schema_version = SKILL_CATALOG_SCHEMA_VERSION,
            entries = entries.sortedWith(compareBy({ it.origin }, { it.directory_name })).map {
                it.copy(source = sanitizeSkillSource(it.source))
            },
        )
        return runCatching {
            if (!directory.exists() && !directory.mkdirs()) return false
            val temp = directory.resolve(".catalog.json.tmp")
            temp.writeText(JsonInstant.encodeToString(document))
            if (!temp.renameTo(file)) {
                file.delete()
                check(temp.renameTo(file)) { "无法写入 Skill catalog" }
            }
            true
        }.getOrElse { false }
    }

    fun upsert(record: SkillCatalogRecord): Boolean {
        val current = load()
        val retained = current.entries.filterNot {
            it.directory_name == record.directory_name && it.origin == record.origin
        }
        return save(retained + record.copy(source = sanitizeSkillSource(record.source)))
    }

    fun remove(directoryName: String, origin: String? = null): Boolean {
        val current = load()
        val retained = current.entries.filterNot {
            it.directory_name == directoryName && (origin == null || it.origin == origin)
        }
        if (retained.size == current.entries.size && current.valid) return true
        return save(retained)
    }

    fun find(directoryName: String, origin: String? = null): SkillCatalogRecord? =
        load().entries.firstOrNull {
            it.directory_name == directoryName && (origin == null || it.origin == origin)
        }
}

internal fun defaultSkillOrigin(builtin: Boolean): String =
    if (builtin) SkillOrigins.BUILTIN else SkillOrigins.USER

/**
 * 来源标识去敏：本地路径只保留文件名，URL 去掉 userinfo、query、fragment 与常见 token。
 */
internal fun sanitizeSkillSource(raw: String?): String? {
    val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val cleaned = when {
        value.startsWith("content://", ignoreCase = true) ||
            value.startsWith("file://", ignoreCase = true) -> {
            val path = runCatching { URI(value).path }.getOrNull().orEmpty().ifBlank { value }
            path.substringAfterLast('/').substringBefore('?').substringBefore('#').ifBlank { "local-file" }
        }
        value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true) -> {
            runCatching {
                val uri = URI(value)
                val scheme = uri.scheme.lowercase()
                val host = uri.host.orEmpty()
                val path = uri.path.orEmpty().trimEnd('/')
                val port = if (uri.port >= 0) ":${uri.port}" else ""
                if (host.isBlank()) "${scheme}://remote-resource" else "$scheme://$host$port$path"
            }.getOrElse { value.substringBefore('?').substringBefore('#') }
        }
        value.startsWith("/") || value.contains('\\') || Regex("^[A-Za-z]:").containsMatchIn(value) -> {
            value.substringAfterLast('/').substringAfterLast('\\').ifBlank { "local-file" }
        }
        else -> value.substringBefore('?').substringBefore('#')
    }
    return cleaned
        .replace(Regex("(?i)(access_token|token|api[_-]?key|key|secret|signature)=([^&\\s]+)"), "$1=<redacted>")
        .filterNot { it.isISOControl() && it != '\t' }
        .take(256)
        .ifBlank { null }
}
