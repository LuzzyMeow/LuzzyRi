package me.rerere.rikkahub.ui.pages.setting

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager
import me.rerere.rikkahub.data.localmodels.LocalModelDownloadManager.Phase

/**
 * 下载状态在界面上的阶段。
 *
 * 和数据层的 [Phase] 不是一一对应：数据层的 `IDLE` 只是“还没开始”，而
 * `downloading == true` 却仍是 `IDLE` 的情况必须按“下载中”渲染（否则点了下载没有任何反馈）。
 */
internal enum class HubDownloadPhase { IDLE, DOWNLOADING, PAUSED, VERIFYING, INSTALLED, FAILED }

/**
 * [LocalModelDownloadManager.DownloadState] 映射出来的界面状态，纯数据、无 Compose 依赖，便于单测。
 *
 * [progress] 为 null 表示进度不确定（校验中，或总大小未知），此时应画不确定进度条。
 */
internal data class HubDownloadUiState(
    val phase: HubDownloadPhase = HubDownloadPhase.IDLE,
    val progress: Float? = null,
    val canPause: Boolean = false,
    val canResume: Boolean = false,
    val canDelete: Boolean = false,
    val showError: Boolean = false,
    val supportsResume: Boolean = false,
) {
    /** 是否处于“正在下载 / 暂停 / 校验”这三种需要常驻展示进度的状态。 */
    val isActive: Boolean
        get() = phase == HubDownloadPhase.DOWNLOADING ||
            phase == HubDownloadPhase.PAUSED ||
            phase == HubDownloadPhase.VERIFYING
}

/** 进度比例：总大小未知时返回 null（不确定进度），否则 0..1。 */
internal fun hubProgressOf(state: LocalModelDownloadManager.DownloadState): Float? =
    if (state.totalBytes <= 0L) {
        null
    } else {
        (state.downloadedBytes.toFloat() / state.totalBytes).coerceIn(0f, 1f)
    }

/** 百分比整数；[progress] 为 null（不确定进度）时返回 null。 */
internal fun hubProgressPercent(progress: Float?): Int? =
    progress?.let { (it * 100f).toInt().coerceIn(0, 100) }

/**
 * 数据层阶段 → 界面阶段。
 *
 * 兜底规则（顾问指出、数据层已修但 UI 仍要防）：`phase == IDLE` 且 `downloading == true`
 * 说明状态刚发布、phase 还没来得及更新，必须当作下载中，而不是显示成未开始。
 */
internal fun hubPhaseOf(phase: Phase, downloading: Boolean): HubDownloadPhase = when {
    phase == Phase.INSTALLED -> HubDownloadPhase.INSTALLED
    phase == Phase.FAILED -> HubDownloadPhase.FAILED
    phase == Phase.VERIFYING -> HubDownloadPhase.VERIFYING
    phase == Phase.PAUSED -> HubDownloadPhase.PAUSED
    phase == Phase.DOWNLOADING -> HubDownloadPhase.DOWNLOADING
    downloading -> HubDownloadPhase.DOWNLOADING
    else -> HubDownloadPhase.IDLE
}

/**
 * 下载状态 → 界面状态。
 *
 * [state] 为 null 表示这个条目从未开始过下载：既没有可暂停的进度，也没有可删的残留。
 */
internal fun downloadUiState(state: LocalModelDownloadManager.DownloadState?): HubDownloadUiState {
    if (state == null) return HubDownloadUiState()
    val phase = hubPhaseOf(state.phase, state.downloading)
    return HubDownloadUiState(
        phase = phase,
        progress = when (phase) {
            HubDownloadPhase.DOWNLOADING, HubDownloadPhase.PAUSED -> hubProgressOf(state)
            // 校验中不知道还剩多久，用不确定进度条；已安装/失败/未开始不画进度。
            else -> null
        },
        canPause = phase == HubDownloadPhase.DOWNLOADING,
        canResume = phase == HubDownloadPhase.PAUSED,
        // 失败、暂停（有 .part 残留）和从未开始（列表里给个清理入口）都允许删除。
        canDelete = phase == HubDownloadPhase.FAILED ||
            phase == HubDownloadPhase.PAUSED ||
            phase == HubDownloadPhase.IDLE,
        showError = phase == HubDownloadPhase.FAILED,
        supportsResume = state.supportsResume,
    )
}

/** 阶段文案。 */
@StringRes
internal fun HubDownloadPhase.labelRes(): Int = when (this) {
    HubDownloadPhase.IDLE -> R.string.model_hub_phase_idle
    HubDownloadPhase.DOWNLOADING -> R.string.model_hub_phase_downloading
    HubDownloadPhase.PAUSED -> R.string.model_hub_phase_paused
    HubDownloadPhase.VERIFYING -> R.string.model_hub_phase_verifying
    HubDownloadPhase.INSTALLED -> R.string.model_hub_phase_installed
    HubDownloadPhase.FAILED -> R.string.model_hub_phase_failed
}

/**
 * 详情面板与下载任务卡共用的进度渲染。
 *
 * 只读 [state]，不持有任何下载器引用；暂停按钮由 [onPause] 决定是否出现，
 * 详情面板和下载面板因此可以共用同一套“百分比 + 已下载/总量 + 暂停”的展示。
 */
@Composable
internal fun HubDownloadProgress(
    state: LocalModelDownloadManager.DownloadState,
    modifier: Modifier = Modifier,
    onPause: (() -> Unit)? = null,
) {
    val ui = downloadUiState(state)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val progress = ui.progress
        if (progress == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = hubProgressLabel(state, ui),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (onPause != null && ui.canPause) {
                TextButton(onClick = onPause) {
                    Text(stringResource(R.string.model_hub_pause))
                }
            }
        }
        if (ui.supportsResume && ui.phase == HubDownloadPhase.PAUSED) {
            Text(
                text = stringResource(R.string.model_hub_resume_supported),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ui.showError) {
            Text(
                text = stringResource(R.string.model_hub_download_failed, state.error.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun hubProgressLabel(
    state: LocalModelDownloadManager.DownloadState,
    ui: HubDownloadUiState,
): String {
    val percent = hubProgressPercent(ui.progress)
    return when (ui.phase) {
        HubDownloadPhase.VERIFYING -> stringResource(R.string.model_hub_verifying_hint)
        HubDownloadPhase.PAUSED -> buildString {
            append(
                stringResource(
                    R.string.model_hub_paused_bytes,
                    formatModelBytes(state.downloadedBytes),
                    formatModelBytes(state.totalBytes),
                )
            )
            if (percent != null) {
                append(" · ")
                append(stringResource(R.string.model_hub_progress_percent, percent))
            }
        }
        else -> buildString {
            append(stringResource(R.string.model_hub_phase_downloading))
            append(' ')
            append(formatModelBytes(state.downloadedBytes))
            append(" / ")
            append(formatModelBytes(state.totalBytes))
            if (percent != null) {
                append(" · ")
                append(stringResource(R.string.model_hub_progress_percent, percent))
            }
        }
    }
}
