package me.rerere.rikkahub.utils.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.utils.AppUpdate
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
data class UpdateCacheRecord(
    val localVersionName: String,
    val localVersionCode: Int? = null,
    val source: String = "",
    val candidate: AppUpdate? = null,
    val fetchedAtEpochMillis: Long = 0L,
    val schemaVersion: Int = UpdateStateCodec.SCHEMA_VERSION,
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

    fun encodeCache(record: UpdateCacheRecord): String =
        UpdateStateJson.json.encodeToString(UpdateCacheRecord.serializer(), record)

    fun decodeCache(raw: String?): UpdateCacheRecord? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            UpdateStateJson.json.decodeFromString(UpdateCacheRecord.serializer(), raw)
        }.getOrNull()?.takeIf { record ->
            record.schemaVersion == SCHEMA_VERSION &&
                record.localVersionName.isNotBlank() &&
                record.fetchedAtEpochMillis > 0L
        }
    }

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

object UpdateCachePolicy {
    /** 只缓存“严格高于本地版本”的候选，且缓存较短时间，避免新 Release 被旧结果挡住。 */
    const val DEFAULT_TTL_MILLIS = 30L * 60 * 1000

    fun isValid(
        record: UpdateCacheRecord,
        nowMillis: Long,
        ttlMillis: Long,
        localVersionName: String,
        localVersionCode: Int?,
    ): Boolean {
        if (record.schemaVersion != UpdateStateCodec.SCHEMA_VERSION) return false
        if (record.localVersionName != localVersionName) return false
        if (record.localVersionCode != localVersionCode) return false
        if (record.fetchedAtEpochMillis <= 0L) return false
        if (nowMillis < record.fetchedAtEpochMillis) return false
        if (nowMillis - record.fetchedAtEpochMillis > ttlMillis) return false

        // 没有更新、或缓存候选并不比本地新的结果绝不作为缓存复用：
        // 否则发布新版本后，用户仍会在整个 TTL 内读到“无更新”。
        val candidate = record.candidate ?: return false
        if (candidate.version.isBlank()) return false
        if (ReleaseMetadata.extractVersionName(candidate.asset.name) != candidate.version) return false
        if (!UpdateUrlPolicy.isAllowedRawDownloadUrl(candidate.asset.browserDownloadUrl)) return false
        if (candidate.asset.size < 0L) return false
        if (candidate.versionCode != null && candidate.versionCode < 0) return false
        if (!UpdateVersionPolicy.isRemoteNewer(
                remoteVersion = candidate.version,
                remoteVersionCode = candidate.versionCode,
                localVersion = localVersionName,
                localVersionCode = localVersionCode,
            )
        ) {
            return false
        }
        return true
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
    fun readCache(
        localVersionName: String,
        localVersionCode: Int?,
        ttlMillis: Long = UpdateCachePolicy.DEFAULT_TTL_MILLIS,
    ): UpdateCacheRecord? {
        val raw = storage.get(KEY_CACHE) ?: return null
        val record = UpdateStateCodec.decodeCache(raw)
        if (record == null ||
            !UpdateCachePolicy.isValid(
                record = record,
                nowMillis = clock(),
                ttlMillis = ttlMillis,
                localVersionName = localVersionName,
                localVersionCode = localVersionCode,
            )
        ) {
            storage.remove(KEY_CACHE)
            return null
        }
        return record
    }

    fun writeCache(
        localVersionName: String,
        localVersionCode: Int?,
        source: String,
        candidate: AppUpdate?,
    ) {
        if (candidate == null) {
            storage.remove(KEY_CACHE)
            return
        }
        storage.put(
            KEY_CACHE,
            UpdateStateCodec.encodeCache(
                UpdateCacheRecord(
                    localVersionName = localVersionName,
                    localVersionCode = localVersionCode,
                    source = source,
                    candidate = candidate,
                    fetchedAtEpochMillis = clock(),
                )
            ),
        )
    }

    fun clearCache() {
        storage.remove(KEY_CACHE)
    }

    fun readIgnored(): IgnoredUpdateVersion? {
        val raw = storage.get(KEY_IGNORED) ?: return null
        val record = UpdateStateCodec.decodeIgnored(raw)
        if (record == null) storage.remove(KEY_IGNORED)
        return record
    }

    fun writeIgnored(versionName: String, versionCode: Int?) {
        // 忽略某个版本后清掉对应缓存，下一次检查才能发现更高版本。
        storage.remove(KEY_CACHE)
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
        const val KEY_CACHE = "update_check_cache_v1"
        const val KEY_IGNORED = "ignored_update_version_v1"
        const val KEY_DOWNLOAD = "update_download_state_v1"
    }
}
