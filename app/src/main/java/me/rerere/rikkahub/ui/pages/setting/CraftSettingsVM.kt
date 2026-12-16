package me.rerere.rikkahub.ui.pages.setting

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.craft.CraftApp
import me.rerere.rikkahub.data.craft.CraftInstaller
import me.rerere.rikkahub.data.craft.CraftStore
import me.rerere.rikkahub.data.craft.InstalledCraft
import me.rerere.rikkahub.data.craft.PythonRuntimeManager
import me.rerere.rikkahub.data.craft.PythonRuntimeState
import me.rerere.rikkahub.data.craft.compareCraftVersions
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.WorkspaceShellStatus

fun interface CraftUpdateCheckerApi {
    suspend fun checkForUpdates()
}

enum class CraftUpdateCheckError {
    NOT_CONFIGURED,
    FAILED,
}

data class CraftUpdateCheckState(
    val appId: String? = null,
    val checking: Boolean = false,
    val checked: Boolean = false,
    val error: CraftUpdateCheckError? = null,
)

/** 一键下载的运行状态: done/failed 为已结束的组件数, total 为本次要装的组件数(Python 计入)。 */
data class CraftBatchState(
    val installing: Boolean = false,
    val done: Int = 0,
    val failed: Int = 0,
    val total: Int = 0,
    val lastError: String? = null,
    /** 当前正在安装的 Craft 工具; null 表示没有在装工具 */
    val currentAppId: String? = null,
    /** 当前正在安装 Python 运行时 */
    val pythonStage: Boolean = false,
)

/** 一次一键下载的最终结果, 供页面弹 Snackbar 后消费。 */
data class CraftBatchOutcome(
    val done: Int,
    val failed: Int,
    val lastError: String? = null,
)

/** 一键下载的组件口径: appId 为 null 表示 Python 运行时。 */
internal data class CraftBatchComponent(
    val appId: String?,
    val ready: Boolean,
)

/**
 * 一键下载计划: 组件 = 非 experimental 且当前 ABI 有安装包的 Craft 工具 + Python 运行时。
 * 纯函数, 便于单测口径。
 */
internal data class CraftBatchPlan(
    val targetAppIds: List<String>,
    val components: List<CraftBatchComponent>,
    val pendingCount: Int,
    val pendingBytes: Long,
    val readyCount: Int,
    val totalCount: Int,
    val includePython: Boolean,
) {
    val hasWork: Boolean get() = targetAppIds.isNotEmpty() || includePython
}

internal fun planCraftBatch(
    apps: List<CraftApp>,
    installed: Map<String, InstalledCraft>,
    abi: String,
    pythonInstalled: Boolean,
    pythonBytes: Long = PythonRuntimeManager.APPROX_DOWNLOAD_BYTES,
): CraftBatchPlan {
    val supported = apps.filter { app -> !app.experimental && app.assetFor(abi) != null }
    val pending = supported.filter { app ->
        val current = installed[app.id]
        current == null || compareCraftVersions(app.version, current.version) > 0
    }
    val pendingIds = pending.mapTo(hashSetOf()) { it.id }
    val components = buildList {
        add(CraftBatchComponent(appId = null, ready = pythonInstalled))
        supported.forEach { add(CraftBatchComponent(appId = it.id, ready = it.id !in pendingIds)) }
    }
    return CraftBatchPlan(
        targetAppIds = pending.map { it.id },
        components = components,
        pendingCount = pending.size + if (pythonInstalled) 0 else 1,
        pendingBytes = pending.sumOf { it.assetFor(abi)?.size ?: 0L } +
            if (pythonInstalled) 0L else pythonBytes,
        readyCount = supported.size - pending.size + if (pythonInstalled) 1 else 0,
        totalCount = supported.size + 1,
        includePython = !pythonInstalled,
    )
}

class CraftSettingsVM(
    private val store: CraftStore,
    private val installer: CraftInstaller,
    private val workspaceRepository: WorkspaceRepository,
    private val python: PythonRuntimeManager,
) : ViewModel() {
    val state = store.state
    val progress = installer.progress
    val manifest = store.manifest
    val pythonState: StateFlow<PythonRuntimeState> = python.state
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _installedAppId = MutableStateFlow<String?>(null)
    val installedAppId = _installedAppId.asStateFlow()
    private val _updateCheck = MutableStateFlow(CraftUpdateCheckState())
    val updateCheck = _updateCheck.asStateFlow()
    private val _batch = MutableStateFlow(CraftBatchState())
    val batch = _batch.asStateFlow()
    private val _batchOutcome = MutableStateFlow<CraftBatchOutcome?>(null)
    val batchOutcome = _batchOutcome.asStateFlow()

    private var updateChecker: CraftUpdateCheckerApi? = null
    private var operationInFlight = false

    /** 一键下载、单项安装、单项卸载与 Python 安装互斥, 避免并发写同一份安装状态。 */
    private fun busy(): Boolean =
        operationInFlight || progress.value != null || _batch.value.installing

    fun bindUpdateChecker(checker: CraftUpdateCheckerApi?) {
        updateChecker = checker
    }

    fun checkForUpdates(appId: String) {
        val checker = updateChecker
        if (checker == null) {
            _updateCheck.value = CraftUpdateCheckState(appId = appId, error = CraftUpdateCheckError.NOT_CONFIGURED)
            return
        }
        if (_updateCheck.value.checking) return
        viewModelScope.launch {
            _updateCheck.value = CraftUpdateCheckState(appId = appId, checking = true)
            try {
                checker.checkForUpdates()
                _updateCheck.value = CraftUpdateCheckState(appId = appId, checked = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _updateCheck.value = CraftUpdateCheckState(appId = appId, error = CraftUpdateCheckError.FAILED)
            }
        }
    }

    fun install(appId: String) {
        if (busy()) return
        operationInFlight = true
        viewModelScope.launch {
            _error.value = null
            try {
                installer.install(appId, workspaceId = firstReadyWorkspaceId())
                _installedAppId.value = appId
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _error.value = e.message.orEmpty()
            } finally {
                operationInFlight = false
            }
        }
    }

    fun uninstall(appId: String) {
        if (busy()) return
        operationInFlight = true
        viewModelScope.launch {
            _error.value = null
            try {
                installer.uninstall(appId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _error.value = e.message.orEmpty()
            } finally {
                operationInFlight = false
            }
        }
    }

    fun dismissError() {
        _error.value = null
    }

    fun consumeInstalledEvent() {
        _installedAppId.value = null
    }

    fun consumeBatchOutcome() {
        _batchOutcome.value = null
    }

    /**
     * 一键下载全部: 先装 Python 运行时, 再用 [CraftInstaller.installAll] 逐个安装其余工具。
     * 单项失败不中断后续组件, 结果写入 [batch] 与 [batchOutcome]; 一项都没成功时才占用 [error] 弹窗。
     */
    fun installAll() {
        if (busy()) return
        if (python.state.value is PythonRuntimeState.Installing) return
        val plan = planCraftBatch(
            apps = manifest.value.apps,
            installed = state.value.installed,
            abi = store.abi(),
            pythonInstalled = python.state.value is PythonRuntimeState.Installed,
        )
        if (!plan.hasWork) return
        operationInFlight = true
        viewModelScope.launch {
            _error.value = null
            var done = 0
            var failed = 0
            var lastError: String? = null
            // Python 阶段结束后已完成的组件数, 作为工具阶段的进度起点(失败时不虚增)
            var doneBeforeApps = 0
            _batch.value = CraftBatchState(installing = true, total = plan.pendingCount)
            // installAll 复用同一个 progress 流逐项安装, 用流里的 appId 反推当前进行到第几个组件
            val tracker = launch {
                installer.progress.collect { p ->
                    if (p == null) return@collect
                    val index = plan.targetAppIds.indexOf(p.appId)
                    if (index < 0) return@collect
                    _batch.update {
                        it.copy(
                            done = doneBeforeApps + index,
                            currentAppId = p.appId,
                            pythonStage = false,
                        )
                    }
                }
            }
            try {
                if (plan.includePython) {
                    _batch.update { it.copy(pythonStage = true, currentAppId = null) }
                    python.install()
                        .onSuccess { done++ }
                        .onFailure {
                            failed++
                            lastError = it.message
                        }
                    doneBeforeApps = done
                    _batch.update {
                        it.copy(done = done, failed = failed, lastError = lastError, pythonStage = false)
                    }
                }
                if (plan.targetAppIds.isNotEmpty()) {
                    val result = installer.installAll(plan.targetAppIds, workspaceId = firstReadyWorkspaceId())
                    done += result.installed
                    failed += result.failed
                    result.lastError?.let { lastError = it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed = (plan.pendingCount - done).coerceAtLeast(1)
                lastError = e.message
            } finally {
                tracker.cancel()
                _batch.value = CraftBatchState(
                    installing = false,
                    done = done,
                    failed = failed,
                    total = plan.pendingCount,
                    lastError = lastError,
                )
                _batchOutcome.value = CraftBatchOutcome(done = done, failed = failed, lastError = lastError)
                if (done == 0 && failed > 0) {
                    _error.value = lastError.orEmpty()
                }
                operationInFlight = false
            }
        }
    }

    fun installPython() {
        if (busy()) return
        if (python.state.value is PythonRuntimeState.Installing) return
        operationInFlight = true
        viewModelScope.launch {
            _error.value = null
            try {
                python.install().onFailure { _error.value = it.message.orEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _error.value = e.message.orEmpty()
            } finally {
                operationInFlight = false
            }
        }
    }

    fun uninstallPython() {
        if (busy()) return
        operationInFlight = true
        viewModelScope.launch {
            _error.value = null
            try {
                python.uninstall()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _error.value = e.message.orEmpty()
            } finally {
                operationInFlight = false
            }
        }
    }

    private suspend fun firstReadyWorkspaceId(): String? =
        workspaceRepository.listFlow().first()
            .firstOrNull {
                it.shellStatus == WorkspaceShellStatus.READY.name && it.capabilities().rootfs
            }
            ?.id
}
