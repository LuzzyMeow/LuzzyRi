package me.rerere.rikkahub.utils.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.utils.UpdateDownload

object UpdateStateJson {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
}

@Serializable
data class IgnoredUpdateVersion(
    val versionName: String,
    val versionCode: Int? = null,
    val ignoredAtEpochMillis: Long = 0L,
)

@Serializable
data class UpdateDownloadRecord(
    val update: UpdateDownload,
    val status: String = STATUS_PAUSED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val source: String = "",
    val filePath: String? = null,
    val sizeVerified: Boolean = false,
    val sha256Verified: Boolean = false,
    val corrupt: Boolean = false,
    val message: String? = null,
    val updatedAtEpochMillis: Long = 0L,
    val schemaVersion: Int = UpdateStateCodec.SCHEMA_VERSION,
    val segments: List<UpdateSegmentState>? = null,
) {
    companion object {
        const val STATUS_DOWNLOADING = "downloading"
        const val STATUS_PAUSED = "paused"
        const val STATUS_VERIFYING = "verifying"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"

        val STATUSES = setOf(
            STATUS_DOWNLOADING,
            STATUS_PAUSED,
            STATUS_VERIFYING,
            STATUS_COMPLETED,
            STATUS_FAILED,
        )
    }
}

object UpdateStateCodec {
    const val SCHEMA_VERSION = 1

    fun encodeIgnored(record: IgnoredUpdateVersion): String =
        UpdateStateJson.json.encodeToString(IgnoredUpdateVersion.serializer(), record)

    fun decodeIgnored(raw: String?): IgnoredUpdateVersion? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            UpdateStateJson.json.decodeFromString(IgnoredUpdateVersion.serializer(), raw)
        }.getOrNull()?.takeIf { it.versionName.isNotBlank() }
    }

    fun encodeDownload(record: UpdateDownloadRecord): String =
        UpdateStateJson.json.encodeToString(UpdateDownloadRecord.serializer(), record)

    fun decodeDownload(raw: String?): UpdateDownloadRecord? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            UpdateStateJson.json.decodeFromString(UpdateDownloadRecord.serializer(), raw)
        }.getOrNull()?.takeIf { record ->
            record.schemaVersion == SCHEMA_VERSION &&
                record.status in UpdateDownloadRecord.STATUSES &&
                record.bytesDownloaded >= 0L &&
                UpdateUrlPolicy.isAllowedRawDownloadUrl(record.update.url) &&
                ReleaseMetadata.safeAssetFileName(record.update.name) != null
        }
    }
}

interface UpdateKeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

class UpdateStateStore(
    private val storage: UpdateKeyValueStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun readIgnored(): IgnoredUpdateVersion? {
        val raw = storage.get(KEY_IGNORED) ?: return null
        val record = UpdateStateCodec.decodeIgnored(raw)
        if (record == null) storage.remove(KEY_IGNORED)
        return record
    }

    fun writeIgnored(versionName: String, versionCode: Int?) {
        // 忽略仅记录版本；每次检查仍会重新请求 releases API，出现更高版本才会再次提示。
        storage.put(
            KEY_IGNORED,
            UpdateStateCodec.encodeIgnored(
                IgnoredUpdateVersion(
                    versionName = versionName,
                    versionCode = versionCode,
                    ignoredAtEpochMillis = clock(),
                )
            ),
        )
    }

    companion object {
        const val KEY_IGNORED = "ignored_update_version_v1"
        const val KEY_DOWNLOAD = "update_download_state_v1"
    }
}
