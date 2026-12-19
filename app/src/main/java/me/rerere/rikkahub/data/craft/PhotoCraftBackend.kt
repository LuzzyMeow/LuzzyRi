package me.rerere.rikkahub.data.craft

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import java.io.File

/**
 * PhotoCraft 桌面安装目录的默认值。Android 不能直接执行 Windows .exe，
 * 这个值用于记录桌面包位置并在设置页显示可达性；Android 的实际执行入口仍是
 * Craft 安装在 `/craft/photocraft/<version>/` 下的 arm64-v8a / x86_64 二进制。
 */
const val DEFAULT_PHOTOCRAFT_BACKEND_DIRECTORY =
    "D:\\.Luzzy\\Tool\\.skills\\luzzy-craft\\PhotoCraft"

private const val PHOTOCRAFT_PREFS = "craft_settings"
private const val PHOTOCRAFT_BACKEND_KEY = "photocraft_backend_directory"
private const val PHOTOCRAFT_CLI = "photocraft-cli"
private const val PHOTOCRAFT_CLI_WINDOWS = "photocraft-cli.exe"

/** PhotoCraft 后端目录。默认保留桌面安装路径，同时允许配置 Rootfs 内路径。 */
class PhotoCraftBackendStore private constructor(
    private val preferences: SharedPreferences?,
    initial: String,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PHOTOCRAFT_PREFS, Context.MODE_PRIVATE),
        context.applicationContext.getSharedPreferences(PHOTOCRAFT_PREFS, Context.MODE_PRIVATE)
            .getString(PHOTOCRAFT_BACKEND_KEY, DEFAULT_PHOTOCRAFT_BACKEND_DIRECTORY)
            ?: DEFAULT_PHOTOCRAFT_BACKEND_DIRECTORY,
    )

    /** JVM 单测用，不依赖 Android Context。 */
    internal constructor() : this(null, DEFAULT_PHOTOCRAFT_BACKEND_DIRECTORY)

    internal constructor(initial: String) : this(null, initial)

    private val _directory = MutableStateFlow(normalize(initial))
    val directory: StateFlow<String> = _directory.asStateFlow()

    fun save(path: String): String {
        val next = normalize(path)
        preferences?.edit()?.putString(PHOTOCRAFT_BACKEND_KEY, next)?.apply()
        _directory.value = next
        return next
    }

    fun reset(): String = save(DEFAULT_PHOTOCRAFT_BACKEND_DIRECTORY)

    private fun normalize(path: String): String =
        path.trim().ifBlank { DEFAULT_PHOTOCRAFT_BACKEND_DIRECTORY }
}

enum class PhotoCraftBackendPathKind {
    BLANK,
    WINDOWS,
    ROOTFS,
    HOST,
}

enum class PhotoCraftBackendSource {
    NONE,
    INSTALLED,
    CUSTOM_ROOTFS,
}

enum class PhotoCraftBackendIssue {
    NONE,
    NOT_INSTALLED,
    ABI_UNSUPPORTED,
    INSTALLED_CLI_MISSING,
    INSTALLED_VERSION_MISMATCH,
    DIRECTORY_MISSING,
    CLI_MISSING,
    CLI_NOT_EXECUTABLE,
    WINDOWS_EXE_UNSUPPORTED,
    ROOTFS_UNAVAILABLE,
    ROOTFS_PROBE_FAILED,
    VERSION_CHECK_FAILED,
    VERSION_MISMATCH,
    HOST_PATH_NOT_IN_ROOTFS,
}

data class PhotoCraftBackendStatus(
    val configuredDirectory: String,
    val pathKind: PhotoCraftBackendPathKind,
    val abi: String,
    val abiSupported: Boolean,
    val installedVersion: String?,
    val manifestVersion: String?,
    val installedAt: Long?,
    val installedCliPresent: Boolean,
    val updateAvailable: String?,
    val customDirectoryAccessible: Boolean,
    val customCliPath: String?,
    val customCliExecutable: Boolean,
    val customVersion: String?,
    val selectedSource: PhotoCraftBackendSource,
    val issue: PhotoCraftBackendIssue,
    val reason: String,
    val versionMismatch: Boolean = false,
) {
    val ready: Boolean get() = selectedSource != PhotoCraftBackendSource.NONE

    /** 只有 Rootfs 内且通过 `--version` 检查的自定义后端可以直接执行。 */
    val selectedCustomCliPath: String?
        get() = customCliPath.takeIf { selectedSource == PhotoCraftBackendSource.CUSTOM_ROOTFS }
}

internal fun classifyPhotoCraftBackendPath(path: String): PhotoCraftBackendPathKind {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return PhotoCraftBackendPathKind.BLANK
    if (Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(trimmed)) return PhotoCraftBackendPathKind.WINDOWS
    if (trimmed.startsWith("/")) return PhotoCraftBackendPathKind.ROOTFS
    return PhotoCraftBackendPathKind.HOST
}

/** 允许配置目录，也允许直接配置目录里的 photocraft-cli。 */
internal fun photoCraftDirectoryPath(path: String): String {
    val trimmed = path.trim().trimEnd('/')
    return if (trimmed.substringAfterLast('/') == PHOTOCRAFT_CLI) {
        trimmed.substringBeforeLast('/').ifBlank { "/" }
    } else {
        trimmed
    }
}

internal fun photoCraftCliPathForDirectory(directory: String): String =
    "${directory.trimEnd('/')}/$PHOTOCRAFT_CLI"

internal fun isSafePhotoCraftRootfsPath(path: String): Boolean {
    if (!path.startsWith("/")) return false
    if (path.any { it.code < 32 || it.code == 127 }) return false
    if ('\\' in path) return false
    if (path == "/") return false
    val segments = path.removePrefix("/").split('/')
    return segments.none { it == ".." } && segments.none { it.isEmpty() || it == "." }
}

internal data class PhotoCraftHostProbe(
    val directoryExists: Boolean,
    val cliExists: Boolean,
    val cliExecutable: Boolean,
    val windowsExeExists: Boolean,
)

internal fun classifyPhotoCraftHostProbe(
    directory: String,
    probe: PhotoCraftHostProbe,
): Pair<PhotoCraftBackendIssue, String> = when {
    !probe.directoryExists ->
        PhotoCraftBackendIssue.DIRECTORY_MISSING to
            "后端目录不存在或 App 无权访问: $directory"

    probe.windowsExeExists && !probe.cliExists ->
        PhotoCraftBackendIssue.WINDOWS_EXE_UNSUPPORTED to
            "后端目录只有 photocraft-cli.exe；Android 不能执行 Windows .exe: $directory"

    !probe.cliExists ->
        PhotoCraftBackendIssue.CLI_MISSING to
            "后端目录缺少可执行的 photocraft-cli（不是 .exe）: $directory"

    !probe.cliExecutable ->
        PhotoCraftBackendIssue.CLI_NOT_EXECUTABLE to
            "photocraft-cli 存在但没有可执行权限: $directory"

    else ->
        PhotoCraftBackendIssue.HOST_PATH_NOT_IN_ROOTFS to
            "检测到可执行 photocraft-cli，但该路径不在 Rootfs 挂载内，Android 无法直接执行: $directory"
}

internal data class PhotoCraftRootfsProbe(
    val ready: Boolean,
    val directoryExists: Boolean = false,
    val cliExists: Boolean = false,
    val cliExecutable: Boolean = false,
    val windowsExeExists: Boolean = false,
    val version: String? = null,
    val cliPath: String? = null,
    val issue: PhotoCraftBackendIssue,
    val reason: String,
)

class PhotoCraftBackendResolver(
    private val store: CraftStore,
    private val workspaceRepository: WorkspaceRepository,
) {
    suspend fun resolve(workspaceId: String?): PhotoCraftBackendStatus {
        val manifestApp = store.manifest.value.apps.firstOrNull { it.id == CraftApps.PHOTOCRAFT }
        val manifestVersion = manifestApp?.version
        val installed = store.state.value.installed[CraftApps.PHOTOCRAFT]
        val installedCli = installed?.let { store.cliFile(CraftApps.PHOTOCRAFT, it.version) }
        val installedCliPresent = installedCli?.isFile == true
        val abi = store.abi()
        val abiSupported = manifestApp?.assetFor(abi) != null
        val updateAvailable = manifestApp?.let { store.updateAvailable(it) }
        val installedVersionMismatch = installed != null && manifestVersion != null &&
            compareCraftVersions(installed.version, manifestVersion) != 0

        val configured = store.photoCraftBackend.directory.value
        val pathKind = classifyPhotoCraftBackendPath(configured)
        val hostProbe = when (pathKind) {
            PhotoCraftBackendPathKind.WINDOWS,
            PhotoCraftBackendPathKind.HOST -> probeHostDirectory(configured)
            else -> null
        }
        val rootfsProbe = if (pathKind == PhotoCraftBackendPathKind.ROOTFS) {
            probeRootfsDirectory(workspaceId, configured)
        } else {
            null
        }

        val selected = when {
            installedCliPresent -> PhotoCraftBackendSource.INSTALLED
            rootfsProbe?.ready == true -> PhotoCraftBackendSource.CUSTOM_ROOTFS
            else -> PhotoCraftBackendSource.NONE
        }
        val customVersionMismatch = rootfsProbe?.version != null && manifestVersion != null &&
            compareCraftVersions(rootfsProbe.version, manifestVersion) != 0

        val (issue, reason) = when (selected) {
            PhotoCraftBackendSource.INSTALLED -> when {
                installedVersionMismatch -> PhotoCraftBackendIssue.INSTALLED_VERSION_MISMATCH to
                    "已安装 ${installed?.version}，清单最新 $manifestVersion；仍可使用，建议更新。"

                !abiSupported -> PhotoCraftBackendIssue.ABI_UNSUPPORTED to
                    "已安装 ${installed?.version}，但当前 ABI $abi 不在清单资产中；升级前请确认安装包。"

                else -> PhotoCraftBackendIssue.NONE to
                    "已安装 ${installed?.version}（$abi）"
            }

            PhotoCraftBackendSource.CUSTOM_ROOTFS -> when {
                customVersionMismatch -> PhotoCraftBackendIssue.VERSION_MISMATCH to
                    "Rootfs 后端版本 ${rootfsProbe?.version} 与清单 $manifestVersion 不一致；仍可使用，但命令契约可能不同。"

                else -> PhotoCraftBackendIssue.NONE to
                    "Rootfs 自定义后端可用: ${rootfsProbe?.cliPath}"
            }

            PhotoCraftBackendSource.NONE -> missingReason(
                configured = configured,
                pathKind = pathKind,
                workspaceId = workspaceId,
                hostProbe = hostProbe,
                rootfsProbe = rootfsProbe,
                installed = installed,
                installedCli = installedCli,
                abi = abi,
                abiSupported = abiSupported,
                availableAbis = manifestApp?.assets?.keys?.toList().orEmpty(),
            )
        }

        return PhotoCraftBackendStatus(
            configuredDirectory = configured,
            pathKind = pathKind,
            abi = abi,
            abiSupported = abiSupported,
            installedVersion = installed?.version,
            manifestVersion = manifestVersion,
            installedAt = installed?.installedAt,
            installedCliPresent = installedCliPresent,
            updateAvailable = updateAvailable,
            customDirectoryAccessible = rootfsProbe?.directoryExists == true ||
                hostProbe?.directoryExists == true,
            customCliPath = rootfsProbe?.cliPath ?: hostProbe?.let { hostCliPath(configured) },
            customCliExecutable = rootfsProbe?.cliExecutable == true || hostProbe?.cliExecutable == true,
            customVersion = rootfsProbe?.version,
            selectedSource = selected,
            issue = issue,
            reason = reason,
            versionMismatch = installedVersionMismatch || customVersionMismatch,
        )
    }

    private fun missingReason(
        configured: String,
        pathKind: PhotoCraftBackendPathKind,
        workspaceId: String?,
        hostProbe: PhotoCraftHostProbe?,
        rootfsProbe: PhotoCraftRootfsProbe?,
        installed: InstalledCraft?,
        installedCli: File?,
        abi: String,
        abiSupported: Boolean,
        availableAbis: List<String>,
    ): Pair<PhotoCraftBackendIssue, String> {
        if (installed != null && installedCli?.isFile != true) {
            return PhotoCraftBackendIssue.INSTALLED_CLI_MISSING to
                "已安装 ${installed.version}，但 CLI 不存在: ${
                    installedCli?.path ?: "/craft/photocraft/${installed.version}"
                }"
        }
        val unavailable = if (!abiSupported) {
            "；当前 ABI $abi 没有安装包，可用 ABI: ${
                availableAbis.ifEmpty { listOf("(清单为空)") }.joinToString(", ")
            }"
        } else {
            "；请在设置页安装 Craft PhotoCraft ($abi)"
        }
        return when (pathKind) {
            PhotoCraftBackendPathKind.WINDOWS -> {
                val hasExe = hostProbe?.windowsExeExists == true
                val issue = if (hasExe) {
                    PhotoCraftBackendIssue.WINDOWS_EXE_UNSUPPORTED
                } else {
                    PhotoCraftBackendIssue.DIRECTORY_MISSING
                }
                issue to "未安装 Craft PhotoCraft$unavailable；配置的 Windows 桌面目录在 Android 上不可直接访问: $configured"
            }

            PhotoCraftBackendPathKind.ROOTFS -> when {
                workspaceId == null -> PhotoCraftBackendIssue.ROOTFS_UNAVAILABLE to
                    "未安装 Craft PhotoCraft$unavailable；没有可用的 Rootfs 工作区，无法检查配置目录: $configured"

                rootfsProbe == null -> PhotoCraftBackendIssue.ROOTFS_PROBE_FAILED to
                    "未安装 Craft PhotoCraft$unavailable；Rootfs 后端目录检查失败: $configured"

                else -> rootfsProbe.issue to "${rootfsProbe.reason}$unavailable"
            }

            PhotoCraftBackendPathKind.HOST -> {
                val (issue, reason) = hostProbe?.let { classifyPhotoCraftHostProbe(configured, it) }
                    ?: (PhotoCraftBackendIssue.DIRECTORY_MISSING to "后端目录不存在: $configured")
                issue to "$reason$unavailable"
            }

            PhotoCraftBackendPathKind.BLANK -> PhotoCraftBackendIssue.NOT_INSTALLED to
                "PhotoCraft 未安装，且后端目录为空$unavailable"
        }
    }

    private fun probeHostDirectory(path: String): PhotoCraftHostProbe {
        val directory = photoCraftDirectoryPath(path)
        val dir = File(directory)
        val cli = File(photoCraftCliPathForDirectory(directory))
        val exe = File(dir, PHOTOCRAFT_CLI_WINDOWS)
        return PhotoCraftHostProbe(
            directoryExists = dir.isDirectory,
            cliExists = cli.isFile,
            cliExecutable = cli.isFile && cli.canExecute(),
            windowsExeExists = exe.isFile,
        )
    }

    private fun hostCliPath(path: String): String {
        val directory = photoCraftDirectoryPath(path)
        return photoCraftCliPathForDirectory(directory)
    }

    private suspend fun probeRootfsDirectory(
        workspaceId: String?,
        configured: String,
    ): PhotoCraftRootfsProbe {
        if (workspaceId == null) {
            return PhotoCraftRootfsProbe(
                ready = false,
                issue = PhotoCraftBackendIssue.ROOTFS_UNAVAILABLE,
                reason = "没有可用的 Rootfs 工作区，无法检查配置目录: $configured",
            )
        }
        if (!isSafePhotoCraftRootfsPath(configured)) {
            return PhotoCraftRootfsProbe(
                ready = false,
                issue = PhotoCraftBackendIssue.DIRECTORY_MISSING,
                reason = "配置目录必须是 Rootfs 内的绝对路径，且不能包含 .. 或反斜杠: $configured",
            )
        }
        val directory = photoCraftDirectoryPath(configured)
        val cliPath = photoCraftCliPathForDirectory(directory)
        val dirQ = directory.shellQuote()
        val cliQ = cliPath.shellQuote()
        val exeQ = "$directory/$PHOTOCRAFT_CLI_WINDOWS".shellQuote()
        val script = """
            if [ ! -d $dirQ ]; then printf 'DIRECTORY_MISSING'; exit 0; fi
            if [ ! -f $cliQ ]; then
              if [ -f $exeQ ]; then printf 'WINDOWS_EXE'; else printf 'CLI_MISSING'; fi
              exit 0
            fi
            if [ ! -x $cliQ ]; then printf 'NOT_EXECUTABLE'; exit 0; fi
            printf 'OK:'
            $cliQ --version 2>&1
            exit 0
        """.trimIndent()
        val result = runCatching {
            workspaceRepository.executeCommand(
                id = workspaceId,
                command = script,
                timeoutMillis = 30_000,
            )
        }.getOrElse { error ->
            return PhotoCraftRootfsProbe(
                ready = false,
                issue = PhotoCraftBackendIssue.ROOTFS_PROBE_FAILED,
                reason = "Rootfs 后端检查失败: ${error.message?.take(240) ?: error.javaClass.simpleName}",
            )
        }
        val stdout = result.stdout.trim()
        val stderr = result.stderr.trim()
        return when {
            stdout.startsWith("DIRECTORY_MISSING") -> PhotoCraftRootfsProbe(
                ready = false,
                issue = PhotoCraftBackendIssue.DIRECTORY_MISSING,
                reason = "Rootfs 内后端目录不存在: $directory",
            )

            stdout.startsWith("WINDOWS_EXE") -> PhotoCraftRootfsProbe(
                ready = false,
                windowsExeExists = true,
                issue = PhotoCraftBackendIssue.WINDOWS_EXE_UNSUPPORTED,
                reason = "Rootfs 内后端目录只有 photocraft-cli.exe；Linux Rootfs 不能执行 Windows .exe: $directory",
            )

            stdout.startsWith("CLI_MISSING") -> PhotoCraftRootfsProbe(
                ready = false,
                directoryExists = true,
                issue = PhotoCraftBackendIssue.CLI_MISSING,
                reason = "Rootfs 内后端目录缺少可执行的 photocraft-cli: $directory",
            )

            stdout.startsWith("NOT_EXECUTABLE") -> PhotoCraftRootfsProbe(
                ready = false,
                directoryExists = true,
                cliExists = true,
                issue = PhotoCraftBackendIssue.CLI_NOT_EXECUTABLE,
                reason = "Rootfs 内 photocraft-cli 没有可执行权限: $cliPath",
            )

            stdout.startsWith("OK:") -> {
                val versionText = stdout.removePrefix("OK:").trim()
                val version = Regex("""\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?""")
                    .find(versionText)?.value
                PhotoCraftRootfsProbe(
                    ready = !version.isNullOrBlank(),
                    directoryExists = true,
                    cliExists = true,
                    cliExecutable = true,
                    version = version,
                    cliPath = cliPath,
                    issue = if (version.isNullOrBlank()) {
                        PhotoCraftBackendIssue.VERSION_CHECK_FAILED
                    } else {
                        PhotoCraftBackendIssue.NONE
                    },
                    reason = if (version.isNullOrBlank()) {
                        "Rootfs 后端 --version 未返回版本: ${versionText.take(240)}"
                    } else {
                        "Rootfs 自定义后端可用: $cliPath（$version）"
                    },
                )
            }

            else -> PhotoCraftRootfsProbe(
                ready = false,
                directoryExists = true,
                issue = PhotoCraftBackendIssue.VERSION_CHECK_FAILED,
                reason = "Rootfs 后端检查失败 (exit=${result.exitCode}): ${
                    (stderr.ifBlank { stdout }).take(240)
                }",
            )
        }
    }
}
