package me.rerere.rikkahub.utils

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.utils.update.AppUpdateDownloader
import me.rerere.rikkahub.utils.update.SharedPreferencesUpdateKeyValueStore
import me.rerere.rikkahub.utils.update.UpdateCachePolicy
import me.rerere.rikkahub.utils.update.UpdateFormatters
import me.rerere.rikkahub.utils.update.UpdateStateStore
import me.rerere.rikkahub.utils.update.UpdateUrlPolicy
import me.rerere.rikkahub.utils.update.UpdateVersionPolicy
import okhttp3.OkHttpClient
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

enum class UpdateCheckStatus {
    UPDATE_AVAILABLE,
    UP_TO_DATE,
    IGNORED,
    NO_PACKAGE,
    CHECK_FAILED,
    PLAY_STORE,
}

data class UpdateCheckResult(
    val status: UpdateCheckStatus,
    val update: UpdateInfo? = null,
    val errorMessage: String? = null,
) {
    val hasUpdate: Boolean
        get() = status == UpdateCheckStatus.UPDATE_AVAILABLE && update != null
}

/**
 * 纯更新检查流程，不依赖 Android/Koin，便于单测缓存、忽略与强制刷新语义。
 */
internal class UpdateCheckRunner(
    private val store: UpdateStateStore,
    private val fetchReleases: suspend () -> ReleaseFetch,
) {
    suspend fun check(
        currentVersion: String,
        currentVersionCode: Int?,
        forceRefresh: Boolean = false,
        bypassIgnored: Boolean = false,
        isPlayStore: Boolean = false,
    ): UpdateCheckResult {
        if (isPlayStore) {
            return UpdateCheckResult(UpdateCheckStatus.PLAY_STORE)
        }

        val ignored = store.readIgnored()
        if (!forceRefresh) {
            val cachedRecord = store.readCache(
                localVersionName = currentVersion,
                localVersionCode = currentVersionCode,
                ttlMillis = UpdateChecker.UPDATE_CACHE_TTL_MILLIS,
            )
            val cachedCandidate = cachedRecord?.candidate
            if (cachedRecord != null && cachedCandidate != null) {
                val cachedUpdate = appUpdateToUpdateInfo(cachedCandidate, cachedRecord.source)
                if (cachedUpdate != null) {
                    val shouldPrompt = UpdateVersionPolicy.shouldPrompt(
                        remoteVersion = cachedCandidate.version,
                        remoteVersionCode = cachedCandidate.versionCode,
                        localVersion = currentVersion,
                        localVersionCode = currentVersionCode,
                        ignoredVersion = ignored?.versionName,
                        ignoredVersionCode = ignored?.versionCode,
                    )
                    return if (shouldPrompt || bypassIgnored) {
                        UpdateCheckResult(UpdateCheckStatus.UPDATE_AVAILABLE, cachedUpdate)
                    } else {
                        // 缓存命中的候选仍有效但已被忽略：直接返回，不重新请求或重建缓存。
                        UpdateCheckResult(UpdateCheckStatus.IGNORED)
                    }
                }
            }
            if (cachedRecord != null) {
                store.clearCache()
            }
        }

        val fetched = try {
            fetchReleases()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return UpdateCheckResult(
                status = UpdateCheckStatus.CHECK_FAILED,
                errorMessage = e.message?.takeIf { it.isNotBlank() },
            )
        }

        val candidate = GitHubReleaseChecker.findLatestAppUpdateCandidate(
            releases = fetched.releases,
            source = fetched.source,
        )
        if (candidate == null) {
            store.clearCache()
            return UpdateCheckResult(UpdateCheckStatus.NO_PACKAGE)
        }
        if (!UpdateVersionPolicy.isRemoteNewer(
                remoteVersion = candidate.version,
                remoteVersionCode = candidate.versionCode,
                localVersion = currentVersion,
                localVersionCode = currentVersionCode,
            )
        ) {
            store.clearCache()
            return UpdateCheckResult(UpdateCheckStatus.UP_TO_DATE)
        }
        val update = appUpdateToUpdateInfo(candidate, fetched.source)
        if (update == null) {
            store.clearCache()
            return UpdateCheckResult(UpdateCheckStatus.NO_PACKAGE)
        }
        store.writeCache(
            localVersionName = currentVersion,
            localVersionCode = currentVersionCode,
            source = fetched.source,
            candidate = candidate,
        )

        if (!bypassIgnored &&
            ignored != null &&
            !UpdateVersionPolicy.isNewerThanIgnored(
                remoteVersion = candidate.version,
                remoteVersionCode = candidate.versionCode,
                ignoredVersion = ignored.versionName,
                ignoredVersionCode = ignored.versionCode,
            )
        ) {
            return UpdateCheckResult(UpdateCheckStatus.IGNORED)
        }
        return UpdateCheckResult(UpdateCheckStatus.UPDATE_AVAILABLE, update)
    }
}

private const val EPOCH_ISO = "1970-01-01T00:00:00Z"

private fun appUpdateToUpdateInfo(update: AppUpdate, source: String): UpdateInfo? {
    if (!UpdateUrlPolicy.isAllowedRawDownloadUrl(update.asset.browserDownloadUrl)) return null
    val candidates = UpdateUrlPolicy.downloadCandidates(update.asset.browserDownloadUrl)
    if (candidates.isEmpty()) return null
    val effectiveSource = update.source.ifBlank { source }
    return UpdateInfo(
        version = update.version,
        publishedAt = update.publishedAt.ifBlank { EPOCH_ISO },
        changelog = update.changelog,
        downloads = listOf(
            UpdateDownload(
                name = update.asset.name,
                url = update.asset.browserDownloadUrl,
                size = UpdateFormatters.byteSize(update.asset.size),
                sizeBytes = update.asset.size,
                sha256 = update.sha256,
                digestUnsupported = update.digestUnsupported,
                candidateUrls = candidates,
                source = effectiveSource,
                versionName = update.version,
                versionCode = update.versionCode,
            )
        ),
        versionCode = update.versionCode,
        source = effectiveSource,
    )
}

/**
 * 应用更新检查。
 *
 * 数据来源为 GitHub releases（仓库 LuzzyMeow/LuzzyRi，经国内镜像轮换，失败才直连）。
 * 启动检测只读取专用 SharedPreferences 缓存与忽略记录，不阻塞首屏；失败静默。
 */
class UpdateChecker(
    private val client: OkHttpClient,
    private val appScope: AppScope,
) : KoinComponent {
    private val releaseChecker = GitHubReleaseChecker(client)
    private val checkRunner: UpdateCheckRunner by lazy {
        UpdateCheckRunner(stateStore) { releaseChecker.fetchReleasesWithSource() }
    }
    private val checkMutex = Mutex()
    private val _activeUpdatePrompt = MutableStateFlow<UpdateInfo?>(null)
    val activeUpdatePrompt: StateFlow<UpdateInfo?> = _activeUpdatePrompt.asStateFlow()
    @Volatile
    private var dismissedUpdateVersionInProcess: Pair<String, Int?>? = null

    private val appContext: Context
        get() = get<Context>().applicationContext

    private val stateStore: UpdateStateStore by lazy {
        UpdateStateStore(
            SharedPreferencesUpdateKeyValueStore(
                appContext.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE)
            )
        )
    }

    val downloadManager: AppUpdateDownloader by lazy {
        AppUpdateDownloader(appContext, client, appScope)
    }

    val updateState: StateFlow<UiState<UpdateInfo>> = checkUpdateFlow().stateIn(
        scope = appScope,
        // 负结果不落盘；保持 Lazily 让同一进程只执行一次兼容检查，
        // 避免聊天页等页面每次重新订阅（WhileSubscribed）都重复请求网络。
        started = SharingStarted.Lazily,
        initialValue = UiState.Loading,
    )

    private fun checkUpdateFlow(): Flow<UiState<UpdateInfo>> = flow {
        emit(UiState.Loading)
        emit(UiState.Success(checkForUpdate() ?: noUpdateInfo()))
    }.catch {
        // 更新提示是附加能力，任何失败都按“没有更新”处理，不把错误带到界面。
        emit(UiState.Success(noUpdateInfo()))
    }.flowOn(Dispatchers.IO)

    /**
     * 启动时的一次性检查：只有存在严格更高的 LuzzyRi 版本时才返回非空。
     * 无更新、网络失败、忽略版本或缓存不可用时返回 null，调用方不弹窗。
     */
    suspend fun checkForUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME,
    ): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            checkMutex.withLock {
                runCheckLocked(
                    currentVersion = currentVersion,
                    currentVersionCode = BuildConfig.VERSION_CODE.toIntOrNull(),
                    forceRefresh = false,
                    bypassIgnored = false,
                ).update
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 启动/回到前台时的检查：命中缓存、忽略或网络失败都返回明确状态，
     * 只有可用更新才写入共享弹窗状态，并遵守本进程内已关闭版本的防重复提示。
     */
    suspend fun checkForUpdateForStartup(
        currentVersion: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int? = BuildConfig.VERSION_CODE.toIntOrNull(),
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val result = checkMutex.withLock {
            runCheckLocked(
                currentVersion = currentVersion,
                currentVersionCode = currentVersionCode,
                forceRefresh = false,
                bypassIgnored = false,
            )
        }
        result.update?.takeIf { result.status == UpdateCheckStatus.UPDATE_AVAILABLE }?.let { update ->
            presentUpdatePrompt(update, manual = false)
        }
        result
    }

    /**
     * 关于页的手动检查：强制绕过并刷新缓存，也不受此前“忽略此版本”压制；
     * 发现可用更新时写入共享弹窗状态，由 RouteActivity 统一展示，避免双弹窗。
     */
    suspend fun checkForUpdateManually(
        currentVersion: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int? = BuildConfig.VERSION_CODE.toIntOrNull(),
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val result = checkMutex.withLock {
            runCheckLocked(
                currentVersion = currentVersion,
                currentVersionCode = currentVersionCode,
                forceRefresh = true,
                bypassIgnored = true,
            )
        }
        result.update?.takeIf { result.status == UpdateCheckStatus.UPDATE_AVAILABLE }?.let { update ->
            presentUpdatePrompt(update, manual = true)
        }
        result
    }

    private suspend fun runCheckLocked(
        currentVersion: String,
        currentVersionCode: Int?,
        forceRefresh: Boolean,
        bypassIgnored: Boolean,
    ): UpdateCheckResult = try {
        checkRunner.check(
            currentVersion = currentVersion,
            currentVersionCode = currentVersionCode,
            forceRefresh = forceRefresh,
            bypassIgnored = bypassIgnored,
            isPlayStore = BuildConfig.IS_PLAY_STORE,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        UpdateCheckResult(
            status = UpdateCheckStatus.CHECK_FAILED,
            errorMessage = e.message?.takeIf { it.isNotBlank() },
        )
    }

    private fun presentUpdatePrompt(update: UpdateInfo, manual: Boolean) {
        if (!manual && isDismissedInProcess(update)) return
        val current = _activeUpdatePrompt.value
        if (!manual && current != null && current.isSameOrNewerThan(update)) return
        _activeUpdatePrompt.value = update
    }

    private fun isDismissedInProcess(update: UpdateInfo): Boolean {
        val dismissed = dismissedUpdateVersionInProcess ?: return false
        return dismissed.first == update.version && dismissed.second == update.versionCode
    }

    /** 关闭启动更新弹窗（稍后/开始下载）后，本进程内不再重复提示同一版本。 */
    fun dismissUpdatePrompt(update: UpdateInfo) {
        dismissedUpdateVersionInProcess = update.version to update.versionCode
        clearActivePrompt(update)
    }

    private fun clearActivePrompt(update: UpdateInfo) {
        _activeUpdatePrompt.update { current ->
            if (current != null && current.sameVersion(update)) null else current
        }
    }

    /** 记住用户选择“忽略此版本”，直到出现更高的 versionName/versionCode 才再次提示。 */
    fun ignoreVersion(update: UpdateInfo) {
        stateStore.writeIgnored(
            versionName = update.version,
            versionCode = update.versionCode,
        )
        dismissedUpdateVersionInProcess = update.version to update.versionCode
        clearActivePrompt(update)
    }

    private fun UpdateInfo.sameVersion(other: UpdateInfo): Boolean =
        version == other.version && versionCode == other.versionCode

    private fun UpdateInfo.isSameOrNewerThan(other: UpdateInfo): Boolean =
        UpdateVersionPolicy.compareCandidates(
            firstVersion = version,
            firstVersionCode = versionCode,
            secondVersion = other.version,
            secondVersionCode = other.versionCode,
        ) >= 0

    /** 没有更新时仍给 [updateState] 一个当前版本，聊天页据此判断是否需要提示。 */
    private fun noUpdateInfo(): UpdateInfo = UpdateInfo(
        version = BuildConfig.VERSION_NAME,
        publishedAt = "",
        changelog = "",
        downloads = emptyList(),
        versionCode = BuildConfig.VERSION_CODE.toIntOrNull(),
        source = "",
    )

    /**
     * 供旧聊天页更新卡片调用。实际下载统一走校验、断点续传和 FileProvider 安装流程。
     */
    fun downloadUpdate(context: Context, download: UpdateDownload) {
        if (BuildConfig.IS_PLAY_STORE) return
        downloadManager.start(download)
    }

    companion object {
        const val UPDATE_PREFS_NAME = "luzzy_update_state"
        const val UPDATE_CACHE_TTL_MILLIS = UpdateCachePolicy.DEFAULT_TTL_MILLIS
    }
}

@Serializable
data class UpdateDownload(
    val name: String,
    val url: String,
    val size: String,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
    val digestUnsupported: String? = null,
    val candidateUrls: List<String> = emptyList(),
    val source: String = "",
    val versionName: String = "",
    val versionCode: Int? = null,
) {
    fun sameAsset(other: UpdateDownload): Boolean =
        name == other.name &&
            url == other.url &&
            sizeBytes == other.sizeBytes &&
            versionName == other.versionName &&
            versionCode == other.versionCode &&
            sha256 == other.sha256
}

@Serializable
data class UpdateInfo(
    val version: String,
    val publishedAt: String,
    val changelog: String,
    val downloads: List<UpdateDownload>,
    val versionCode: Int? = null,
    val source: String = "",
)

/**
 * 版本号值类，封装版本号字符串并提供比较功能
 *
 * 支持完整的 SemVer 规范：MAJOR.MINOR.PATCH[-prerelease][+build]
 * - 预发布版本优先级低于正式版：1.0.0-alpha < 1.0.0
 * - 预发布标识符按段逐个比较：数字按数值比较，字符串按字典序比较
 * - 预发布标识符优先级：alpha < beta < rc（通过字典序自然满足）
 * - build metadata（+号后面的部分）不影响优先级比较
 */
@JvmInline
value class Version(val value: String) : Comparable<Version> {

    private fun parse(): ParsedVersion {
        // 去掉 build metadata（+号后面的部分）
        val withoutBuild = value.split("+").first()
        // 分离主版本号和预发布标识符
        val hyphenIndex = withoutBuild.indexOf('-')
        val (coreStr, prereleaseStr) = if (hyphenIndex >= 0) {
            withoutBuild.substring(0, hyphenIndex) to withoutBuild.substring(hyphenIndex + 1)
        } else {
            withoutBuild to null
        }
        val core = coreStr.split(".").map { it.toIntOrNull() ?: 0 }
        val prerelease = prereleaseStr?.split(".")
        return ParsedVersion(core, prerelease)
    }

    override fun compareTo(other: Version): Int {
        val a = this.parse()
        val b = other.parse()

        // 先比较主版本号
        val maxLen = maxOf(a.core.size, b.core.size)
        for (i in 0 until maxLen) {
            val ap = if (i < a.core.size) a.core[i] else 0
            val bp = if (i < b.core.size) b.core[i] else 0
            if (ap != bp) return ap.compareTo(bp)
        }

        // 主版本号相同时比较预发布标识符
        // 有预发布标识符的版本优先级低于没有的：1.0.0-alpha < 1.0.0
        return when {
            a.prerelease == null && b.prerelease == null -> 0
            a.prerelease != null && b.prerelease == null -> -1
            a.prerelease == null && b.prerelease != null -> 1
            else -> comparePrerelease(a.prerelease.orEmpty(), b.prerelease.orEmpty())
        }
    }

    companion object {
        fun compare(version1: String, version2: String): Int {
            return Version(version1).compareTo(Version(version2))
        }

        private fun comparePrerelease(a: List<String>, b: List<String>): Int {
            val maxLen = maxOf(a.size, b.size)
            for (i in 0 until maxLen) {
                // 字段少的优先级更低：1.0.0-alpha < 1.0.0-alpha.1
                if (i >= a.size) return -1
                if (i >= b.size) return 1

                val aNum = a[i].toIntOrNull()
                val bNum = b[i].toIntOrNull()

                val cmp = when {
                    // 都是字：按数值比较
                    aNum != null && bNum != null -> aNum.compareTo(bNum)
                    // 数字优先级低于字符串
                    aNum != null -> -1
                    bNum != null -> 1
                    // 都是字符串：按字典序比较
                    else -> a[i].compareTo(b[i])
                }
                if (cmp != 0) return cmp
            }
            return 0
        }
    }
}

private data class ParsedVersion(
    val core: List<Int>,
    val prerelease: List<String>?,
)

// 扩展操作符函数，使比较更直观
operator fun String.compareTo(other: Version): Int = Version(this).compareTo(other)
operator fun Version.compareTo(other: String): Int = this.compareTo(Version(other))
