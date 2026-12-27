package me.rerere.rikkahub.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.UPDATE_DOWNLOAD_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.utils.update.AppUpdateDownloader
import me.rerere.rikkahub.utils.update.UpdateDownloadUiState
import me.rerere.rikkahub.utils.update.UpdateFormatters
import org.koin.android.ext.android.inject

/**
 * Keeps the APK download alive in the background and mirrors its progress to a notification.
 * The download engine owns the bytes; this service only owns the foreground lifetime and the
 * pause/cancel actions that Android requires to be exposed from the notification.
 */
class UpdateDownloadForegroundService : Service() {
    companion object {
        const val ACTION_SYNC = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_SYNC"
        const val ACTION_PAUSE = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_PAUSE"
        const val ACTION_CANCEL = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_CANCEL"
        const val ACTION_RESUME = "me.rerere.rikkahub.action.UPDATE_DOWNLOAD_RESUME"
        const val NOTIFICATION_ID = 2003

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
    private var resumePending = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        observeJob = serviceScope.launch {
            downloader.state.collectLatest { state ->
                when (state) {
                    is UpdateDownloadUiState.Downloading,
                    is UpdateDownloadUiState.Verifying,
                    -> {
                        resumePending = false
                        ensureForeground()
                        notify(buildNotification(state))
                    }
                    is UpdateDownloadUiState.Paused -> {
                        if (resumePending) return@collectLatest
                        if (foregroundStarted) {
                            stopForeground(STOP_FOREGROUND_DETACH)
                            foregroundStarted = false
                        }
                        notify(buildNotification(state))
                        stopSelf()
                    }
                    is UpdateDownloadUiState.Completed,
                    is UpdateDownloadUiState.Failed,
                    -> {
                        resumePending = false
                        if (foregroundStarted) {
                            stopForeground(STOP_FOREGROUND_DETACH)
                            foregroundStarted = false
                        }
                        notify(buildNotification(state))
                        stopSelf()
                    }
                    UpdateDownloadUiState.Idle,
                    -> {
                        resumePending = false
                        if (foregroundStarted) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            foregroundStarted = false
                        }
                        runCatching {
                            androidx.core.app.NotificationManagerCompat.from(this@UpdateDownloadForegroundService)
                                .cancel(NOTIFICATION_ID)
                        }
                        stopSelf()
                    }
                    UpdateDownloadUiState.Restoring -> Unit
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> downloader.pauseFromNotification()
            ACTION_CANCEL -> downloader.cancelFromNotification()
            ACTION_RESUME -> {
                resumePending = true
                downloader.resumeFromNotification()
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    val current = downloader.state.value
                    if (current !is UpdateDownloadUiState.Downloading &&
                        current !is UpdateDownloadUiState.Verifying
                    ) {
                        resumePending = false
                        runCatching { stopSelf() }
                    }
                }, 4_000L)
            }
            ACTION_SYNC -> {
                if (!foregroundStarted) {
                    val current = downloader.state.value
                    ensureForeground()
                    notify(buildNotification(current))
                }
            }
            else -> {
                if (!foregroundStarted) runCatching { stopSelf() }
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
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun notify(notification: Notification) {
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(state: UpdateDownloadUiState): Notification {
        val update = when (state) {
            is UpdateDownloadUiState.Downloading -> state.update
            is UpdateDownloadUiState.Paused -> state.update
            is UpdateDownloadUiState.Verifying -> state.update
            is UpdateDownloadUiState.Completed -> state.update
            is UpdateDownloadUiState.Failed -> state.update
            else -> null
        }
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
                builder.setAutoCancel(true)
            }
            else -> Unit
        }
        return builder.build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            NOTIFICATION_ID + requestCode,
            Intent(this, UpdateDownloadForegroundService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
