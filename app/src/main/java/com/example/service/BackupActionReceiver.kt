package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager
import com.example.repository.BackupRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BackupActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_PAUSE = "com.example.service.ACTION_PAUSE"
        const val ACTION_RESUME = "com.example.service.ACTION_RESUME"
        const val ACTION_CANCEL = "com.example.service.ACTION_CANCEL"
        const val ACTION_CANCEL_UPLOAD = "com.example.service.ACTION_CANCEL_UPLOAD"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val repository = BackupRepository.getInstance(context)
        when (intent?.action) {
            ACTION_PAUSE -> {
                repository.pauseBackup()
                val state = repository.progressState.value
                BackupService.updateProgress(
                    context = context,
                    progress = (state.progressPercent * 100).toInt(),
                    message = "Paused (${state.completedFiles} of ${state.totalFiles} files)",
                    isPaused = true
                )
            }
            ACTION_RESUME -> {
                repository.resumeBackup()
                val state = repository.progressState.value
                BackupService.updateProgress(
                    context = context,
                    progress = (state.progressPercent * 100).toInt(),
                    message = "${state.completedFiles} of ${state.totalFiles} files (${state.currentFileName})",
                    isPaused = false
                )
            }
            ACTION_CANCEL -> {
                repository.cancelBackup()
                WorkManager.getInstance(context).cancelUniqueWork(BackupWorker.UNIQUE_WORK_NAME)
                BackupService.stopService(context)
            }
            ACTION_CANCEL_UPLOAD -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        com.example.cloud.CloudUploadManager.getInstance(context).cancelAllUploads()
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}
