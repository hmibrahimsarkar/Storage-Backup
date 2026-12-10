package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.cloud.CloudError
import com.example.cloud.CloudUploadManager
import com.example.cloud.QueueFatalFailure
import com.example.data.datastore.SettingsDataStore
import com.example.model.Screen
import com.example.util.SystemHelper
import kotlinx.coroutines.flow.first

class UploadWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "CloudUploadQueueWork"
        const val CHANNEL_ID = "cloud_upload_channel"
        const val NOTIFICATION_ID = 1002

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Cloud Upload Service",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows live progress when uploading backups to cloud storage"
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.createNotificationChannel(channel)
            }
        }

        fun buildProgressNotification(
            context: Context,
            title: String,
            message: String,
            progressPercent: Int,
            indeterminate: Boolean = false
        ): Notification {
            ensureChannel(context)
            val openAppIntent = PendingIntent.getActivity(
                context,
                200,
                Intent(context, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_NAV_ROUTE, Screen.BackupHistory.route)
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val cancelIntent = Intent(context, BackupActionReceiver::class.java).apply {
                action = BackupActionReceiver.ACTION_CANCEL_UPLOAD
            }
            val cancelPending = PendingIntent.getBroadcast(
                context,
                201,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(message)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentIntent(openAppIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Cancel",
                    cancelPending
                )
                .build()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return createForegroundInfo(0, "Cloud Upload", "Preparing upload queue...", indeterminate = true)
    }

    private fun createForegroundInfo(
        progress: Int,
        title: String,
        message: String,
        indeterminate: Boolean = false
    ): ForegroundInfo {
        val notification = buildProgressNotification(context, title, message, progress, indeterminate)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        val manager = CloudUploadManager.getInstance(context)
        val settings = try {
            SettingsDataStore(context).settingsFlow.first()
        } catch (_: Exception) {
            null
        }

        try {
            setForeground(createForegroundInfo(0, "Cloud Upload", "Preparing encrypted upload queue...", true))
        } catch (_: Exception) {}

        val notifManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val outcome = manager.processPendingQueue(
            onProgressNotify = { percent, title, msg ->
                try {
                    val notif = buildProgressNotification(context, title, msg, percent, false)
                    notifManager?.notify(NOTIFICATION_ID, notif)
                } catch (_: Exception) {}
            }
        )

        try {
            notifManager?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}

        // Post actionable notifications for any fatal errors
        if (settings?.isNotificationsEnabled != false) {
            outcome.fatalFailures.forEach { failure ->
                postActionableFatalNotification(failure)
            }
            if (outcome.verifiedCount > 0 && outcome.fatalFailures.isEmpty() && outcome.retryableCount == 0) {
                SystemHelper.sendNotification(
                    context = context,
                    title = "Cloud Sync Complete",
                    message = "${outcome.verifiedCount} cloud upload(s) verified and synced."
                )
            }
        }

        val retryDelay = outcome.nextRetryDelayMs
        if (retryDelay != null) {
            manager.scheduleUploadWorker(delayMs = retryDelay)
            return Result.success()
        }

        return if (outcome.fatalFailures.isNotEmpty() && outcome.verifiedCount == 0) {
            Result.failure()
        } else {
            Result.success()
        }
    }

    private fun postActionableFatalNotification(failure: QueueFatalFailure) {
        val (title, actionLabel, targetRoute) = when (failure.error) {
            is CloudError.AuthExpired -> Triple(
                "Sign in again (${failure.accountNickname})",
                "Sign in again",
                Screen.CloudAccounts.route
            )
            is CloudError.QuotaExceeded -> Triple(
                "Cloud storage is full (${failure.accountNickname})",
                "Manage storage",
                Screen.CloudAccounts.route
            )
            is CloudError.PermissionDenied,
            is CloudError.InvalidConfiguration -> Triple(
                "Cloud upload blocked (${failure.accountNickname})",
                "Check account",
                Screen.CloudAccounts.route
            )
            is CloudError.FileTooLarge -> Triple(
                "File exceeds cloud size limit (${failure.accountNickname})",
                "View backup",
                Screen.BackupHistory.route
            )
            else -> Triple(
                "Cloud upload failed (${failure.accountNickname})",
                "View history",
                Screen.BackupHistory.route
            )
        }

        SystemHelper.sendActionableCloudErrorNotification(
            context = context,
            notificationId = (3000 + (failure.taskId % 1000)).toInt(),
            title = title,
            message = failure.error.message,
            actionLabel = actionLabel,
            targetRoute = targetRoute
        )
    }
}
