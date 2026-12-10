package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity

class BackupService : Service() {

    companion object {
        const val CHANNEL_ID = "backup_service_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "ACTION_START"
        const val ACTION_UPDATE_PROGRESS = "ACTION_UPDATE_PROGRESS"
        const val ACTION_STOP = "ACTION_STOP"

        const val EXTRA_PROGRESS = "EXTRA_PROGRESS"
        const val EXTRA_TITLE = "EXTRA_TITLE"
        const val EXTRA_MESSAGE = "EXTRA_MESSAGE"
        const val EXTRA_IS_PAUSED = "EXTRA_IS_PAUSED"

        fun startService(context: Context, title: String, message: String) {
            val intent = Intent(context, BackupService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_MESSAGE, message)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun updateProgress(context: Context, progress: Int, message: String, isPaused: Boolean = false) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val notif = buildNotification(
                context = context,
                title = "Storage Backup",
                message = message,
                progress = progress.coerceIn(0, 100),
                indeterminate = false,
                isPaused = isPaused
            )
            manager?.notify(NOTIFICATION_ID, notif)
        }

        fun stopService(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(NOTIFICATION_ID)
            val intent = Intent(context, BackupService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.stopService(intent)
            } catch (_: Exception) {}
        }

        fun buildNotification(
            context: Context,
            title: String,
            message: String,
            progress: Int,
            indeterminate: Boolean,
            isPaused: Boolean
        ): Notification {
            ensureNotificationChannel(context)

            val openAppIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Pause / Resume action button
            val pauseResumeIntent = Intent(context, BackupActionReceiver::class.java).apply {
                action = if (isPaused) BackupActionReceiver.ACTION_RESUME else BackupActionReceiver.ACTION_PAUSE
            }
            val pauseResumePending = PendingIntent.getBroadcast(
                context,
                1,
                pauseResumeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Cancel action button
            val cancelIntent = Intent(context, BackupActionReceiver::class.java).apply {
                action = BackupActionReceiver.ACTION_CANCEL
            }
            val cancelPending = PendingIntent.getBroadcast(
                context,
                2,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val pauseResumeTitle = if (isPaused) "Resume" else "Pause"
            val pauseResumeIcon = if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(message)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentIntent(openAppIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, progress, indeterminate)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(pauseResumeIcon, pauseResumeTitle, pauseResumePending)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
                .build()
        }

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Backup Operations Service",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows live progress for backup, restore and cleaner tasks"
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.createNotificationChannel(channel)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Backup in Progress"
                val message = intent.getStringExtra(EXTRA_MESSAGE) ?: "Processing files..."
                val notification = buildNotification(this, title, message, 0, true, false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
            ACTION_UPDATE_PROGRESS -> {
                val progress = intent.getIntExtra(EXTRA_PROGRESS, 0)
                val message = intent.getStringExtra(EXTRA_MESSAGE) ?: "Processing..."
                val isPaused = intent.getBooleanExtra(EXTRA_IS_PAUSED, false)
                val notification = buildNotification(this, "Storage Backup", message, progress, false, isPaused)
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(NOTIFICATION_ID, notification)
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }
}
