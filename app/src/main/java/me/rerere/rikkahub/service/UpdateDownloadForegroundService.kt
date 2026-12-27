package me.rerere.rikkahub.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.UPDATE_DOWNLOAD_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.utils.update.AppUpdateDownloader
import me.rerere.rikkahub.utils.update.UpdateDownloadUiState
import me.rerere.rikkahub.utils.update.UpdateFormatters
import me.rerere.rikkahub.utils.update.downloadOrNull
import org.koin.android.ext.android.inject

/**
 * Keeps the APK download alive in the background and mirrors its progress to a notification.
 * The download engine owns the bytes; this service only owns the foreground lifetime and the
 * pause/cancel actions that Android requires to be exposed from the notification.
 */
class UpdateDownloadForegroundService : Service() {
    companion object {
        const val ACTION_SHOW_DOWNLOAD = "me.rerere.rikkahub.action.SHOW_UPDATE_DOWNLOAD"
        const val ACTION_SYNC = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_SYNC"
        const val ACTION_PAUSE = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_PAUSE"
        const val ACTION_CANCEL = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_CANCEL"
        const val ACTION_RESUME = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_RESUME"
        const val NOTIFICATION_ID = 2003
        private const val EXTRA_TERMINAL = "update.terminal"
        private const val LOG_TAG = "UpdateNotification"

        fun dismiss(context: Context) {
            androidx.core.app.NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }

        fun sync(context: Context): Boolean = runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, UpdateDownloadForegroundService::class.java).setAction(ACTION_SYNC),
            )
            true
        }.getOrDefault(false)

        fun pause(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, UpdateDownloadForegroundService::class.java).setAction(ACTION_PAUSE),
                )
            }
        }

        fun cancel(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, UpdateDownloadForegroundService::class.java).setAction(ACTION_CANCEL),
                )
            }
        }
    }

    private val downloader: AppUpdateDownloader by inject()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observeJob: Job? = null
    private var foregroundStarted = false
    private var lastProgressAt = -1L
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Dispatch before collecting. On a cold start the old Paused/Idle value must not stop
        // this service before the notification command has restored and updated the record.
        observeJob?.cancel()
        val command = when (intent?.action) {
            ACTION_PAUSE -> downloader.pauseFromNotification()
            ACTION_CANCEL -> downloader.cancelFromNotification()
            ACTION_RESUME -> {
                ensureForeground()
                downloader.resumeFromNotification()
            }
            ACTION_SYNC -> {
                ensureForeground()
                null
            }
            else -> null
        }
        observeJob = serviceScope.launch {
            command?.join()
            downloader.state.collectLatest { state ->
                when (state) {
                    is UpdateDownloadUiState.Downloading -> {
                        ensureForeground()
                        // Android drops excess posts, including the final install action. Keep
                        // the app's faster progress updates independent of notification traffic.
                        delay(notificationProgressDelay(lastProgressAt, SystemClock.elapsedRealtime()))
                        notify(buildNotification(state))
                        lastProgressAt = SystemClock.elapsedRealtime()
                    }
                    is UpdateDownloadUiState.Verifying -> {
                        ensureForeground()
                        notify(buildNotification(state))
                    }
                    UpdateDownloadUiState.Restoring -> Unit
                    else -> {
                        val idle = state is UpdateDownloadUiState.Idle
                        if (foregroundStarted) {
                            stopForeground(if (idle) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
                            foregroundStarted = false
                        }
                        if (idle) {
                            androidx.core.app.NotificationManagerCompat
                                .from(this@UpdateDownloadForegroundService).cancel(NOTIFICATION_ID)
                        } else {
                            postTerminal(state)
                        }
                        stopSelfResult(startId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        observeJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureForeground() {
        if (foregroundStarted) return
        val state = downloader.state.value
        val notification = buildNotification(state)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
            if (state is UpdateDownloadUiState.Downloading) lastProgressAt = SystemClock.elapsedRealtime()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Could not promote service: ${e.javaClass.simpleName}")
            stopSelf()
        }
    }

    private fun notify(notification: Notification) {
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        }.onFailure {
            Log.w(LOG_TAG, "Notification delivery failed: ${it.javaClass.simpleName}")
        }
    }

    private suspend fun postTerminal(state: UpdateDownloadUiState) {
        val manager = getSystemService(NotificationManager::class.java)
        val notification = buildNotification(state)
        val marker = SystemClock.elapsedRealtimeNanos()
        notification.extras.putLong(EXTRA_TERMINAL, marker)
        notify(notification)
        if (manager == null || !manager.areNotificationsEnabled()) return
        // A dropped post need not throw. Only replace a stale notification, never recreate
        // one the user dismissed. collectLatest cancels this check on a subsequent action.
        repeat(2) {
            delay(650L)
            if (downloader.state.value != state) return
            val active = runCatching { manager.activeNotifications }.getOrNull()
                ?.firstOrNull { it.id == NOTIFICATION_ID && it.tag == null } ?: return
            if (active.notification.extras.getLong(EXTRA_TERMINAL) == marker) return
            Log.w(LOG_TAG, "Retrying stale update notification")
            notify(notification)
        }
    }

    private fun buildNotification(state: UpdateDownloadUiState): Notification {
        val update = state.downloadOrNull
        val version = update?.versionName?.ifBlank { update.name } ?: getString(R.string.app_name)
        val bytes = when (state) {
            is UpdateDownloadUiState.Downloading -> state.bytesDownloaded
            is UpdateDownloadUiState.Paused -> state.bytesDownloaded
            is UpdateDownloadUiState.Verifying -> state.bytesDownloaded
            is UpdateDownloadUiState.Completed -> state.sizeBytes
            is UpdateDownloadUiState.Failed -> state.bytesDownloaded
            else -> 0L
        }
        val total = when (state) {
            is UpdateDownloadUiState.Downloading -> state.totalBytes
            is UpdateDownloadUiState.Paused -> state.totalBytes
            is UpdateDownloadUiState.Verifying -> state.totalBytes
            is UpdateDownloadUiState.Completed -> state.sizeBytes
            is UpdateDownloadUiState.Failed -> state.totalBytes
            else -> 0L
        }
        val speed = (state as? UpdateDownloadUiState.Downloading)?.speedBytesPerSecond ?: 0L
        val source = when (state) {
            is UpdateDownloadUiState.Downloading -> state.source
            is UpdateDownloadUiState.Paused -> state.source
            is UpdateDownloadUiState.Verifying -> state.source
            is UpdateDownloadUiState.Completed -> state.source
            is UpdateDownloadUiState.Failed -> state.source
            else -> ""
        }
        val sourceSuffix = source.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        val progress = if (total > 0L) {
            ((bytes.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        } else -1
        val contentIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, RouteActivity::class.java).apply {
                action = ACTION_SHOW_DOWNLOAD
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, UPDATE_DOWNLOAD_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(
                getString(
                    when (state) {
                        is UpdateDownloadUiState.Downloading,
                        is UpdateDownloadUiState.Verifying,
                        -> R.string.luzzy_update_notification_title
                        else -> R.string.luzzy_update_notification_title_update
                    },
                    version,
                )
            )
            .setContentIntent(contentIntent)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, progress.coerceAtLeast(0), progress < 0)

        when (state) {
            is UpdateDownloadUiState.Downloading -> {
                val text = if (total > 0L) {
                    getString(
                        R.string.luzzy_update_notification_progress,
                        UpdateFormatters.byteSize(bytes),
                        UpdateFormatters.byteSize(total),
                        UpdateFormatters.speed(speed),
                    )
                } else {
                    getString(R.string.luzzy_update_notification_progress_unknown, UpdateFormatters.byteSize(bytes))
                }
                builder.setContentText(text + sourceSuffix)
                builder.addAction(0, getString(R.string.luzzy_update_sheet_pause), actionIntent(ACTION_PAUSE, 1))
                builder.addAction(0, getString(R.string.luzzy_update_sheet_cancel), actionIntent(ACTION_CANCEL, 2))
            }
            is UpdateDownloadUiState.Paused -> {
                builder.setContentText(
                    getString(R.string.luzzy_update_notification_paused, UpdateFormatters.byteSize(bytes)) + sourceSuffix
                )
                builder.setOngoing(false)
                builder.addAction(0, getString(R.string.luzzy_update_sheet_resume), actionIntent(ACTION_RESUME, 3))
                builder.addAction(0, getString(R.string.luzzy_update_sheet_cancel), actionIntent(ACTION_CANCEL, 2))
            }
            is UpdateDownloadUiState.Verifying -> {
                builder.setContentText(getString(R.string.luzzy_update_sheet_verifying) + sourceSuffix)
                builder.setProgress(0, 0, true)
            }
            is UpdateDownloadUiState.Completed -> {
                builder.setContentText(getString(R.string.luzzy_update_notification_completed) + sourceSuffix)
                builder.setProgress(0, 0, false)
                builder.setOngoing(false)
                builder.setAutoCancel(true)
            }
            is UpdateDownloadUiState.Failed -> {
                builder.setContentText(getString(R.string.luzzy_update_notification_failed) + sourceSuffix)
                builder.setOngoing(false)
                builder.addAction(0, getString(R.string.luzzy_update_sheet_retry), actionIntent(ACTION_RESUME, 3))
                builder.addAction(0, getString(R.string.luzzy_update_sheet_cancel), actionIntent(ACTION_CANCEL, 2))
            }
            else -> Unit
        }
        return builder.build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent =
        Intent(this, UpdateDownloadForegroundService::class.java).setAction(action).let { intent ->
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val id = NOTIFICATION_ID + requestCode
            if (action == ACTION_RESUME) PendingIntent.getForegroundService(this, id, intent, flags)
            else PendingIntent.getService(this, id, intent, flags)
        }
}

internal fun notificationProgressDelay(previous: Long, now: Long): Long =
    if (previous < 0) 0L else (500L - (now - previous)).coerceIn(0L, 500L)
