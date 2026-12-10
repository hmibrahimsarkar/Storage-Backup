package com.example.service

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.data.datastore.SettingsDataStore
import com.example.model.CategoryType
import com.example.model.FileItem
import com.example.repository.BackupRepository
import com.example.repository.FileRepository
import com.example.util.SystemHelper
import kotlinx.coroutines.flow.first
import java.text.DecimalFormat

class BackupWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "StorageBackupJob"
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return createForegroundInfo(0, "Starting backup...", false)
    }

    private fun createForegroundInfo(progress: Int, message: String, isPaused: Boolean): ForegroundInfo {
        val notification = BackupService.buildNotification(
            context,
            "Storage Backup",
            message,
            progress,
            false,
            isPaused
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                BackupService.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(BackupService.NOTIFICATION_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        val destinationUri = inputData.getString("DEST_URI") ?: ""
        val isCompress = inputData.getBoolean("IS_COMPRESS", true)
        val isEncrypt = inputData.getBoolean("IS_ENCRYPT", false)
        val skipDuplicates = inputData.getBoolean("SKIP_DUPLICATES", true)
        val backupType = inputData.getString("BACKUP_TYPE") ?: "Full Backup"
        val customFolderUri = inputData.getString("CUSTOM_FOLDER_URI") ?: ""
        val selectedCategoriesRaw = inputData.getString("SELECTED_CATEGORIES") ?: ""

        val repository = BackupRepository.getInstance(context)
        val fileRepository = FileRepository(context)
        val settings = try {
            SettingsDataStore(context).settingsFlow.first()
        } catch (_: Exception) {
            null
        }
        val password = repository.inMemoryPassword ?: ""

        try {
            setForeground(createForegroundInfo(0, "Scanning files for backup...", false))
        } catch (_: Exception) {}

        // Retrieve pre-staged files (even if empty, e.g., Smart Backup found 0 changed files)
        // or scan according to backupType if restarted after process death.
        val filesToBackup = mutableListOf<FileItem>()
        val staged = repository.inMemoryFilesToBackup

        if (staged != null) {
            filesToBackup.addAll(staged)
        } else {
            val targetCategories = if (selectedCategoriesRaw.isNotBlank()) {
                selectedCategoriesRaw.split(",").mapNotNull { name ->
                    CategoryType.entries.find { it.name == name }
                }.ifEmpty { CategoryType.entries.toList() }
            } else {
                CategoryType.entries.toList()
            }

            when (backupType) {
                "Selected Folder" -> {
                    if (customFolderUri.isNotBlank()) {
                        val scanned = fileRepository.scanDocumentTreeRecursively(Uri.parse(customFolderUri))
                        filesToBackup.addAll(scanned)
                    }
                }
                "Smart Backup" -> {
                    val allCandidateFiles = mutableListOf<FileItem>()
                    for (cat in targetCategories) {
                        allCandidateFiles.addAll(fileRepository.queryFilesByCategory(cat))
                    }
                    val filtered = repository.filterFilesForSmartBackup(allCandidateFiles, destinationUri)
                    filesToBackup.addAll(filtered)
                }
                else -> {
                    for (cat in targetCategories) {
                        filesToBackup.addAll(fileRepository.queryFilesByCategory(cat))
                    }
                }
            }
        }

        // Clean up staged files list reference immediately
        repository.inMemoryFilesToBackup = null

        if (backupType == "Smart Backup" && filesToBackup.isEmpty()) {
            repository.markSmartBackupUpToDate()
            BackupService.stopService(context)
            if (settings?.isNotificationsEnabled != false) {
                SystemHelper.sendNotification(
                    context,
                    "Smart Backup Up to Date",
                    "All files are already backed up (0 new or changed files)."
                )
            }
            return Result.success()
        }

        val backupResult = repository.executeBackup(
            sourceFiles = filesToBackup,
            destinationTreeUriString = destinationUri,
            isCompress = isCompress,
            isEncrypt = isEncrypt,
            password = password,
            skipDuplicates = skipDuplicates,
            backupNamePrefix = backupType.replace(" ", "_"),
            onProgressNotificationUpdate = { percent, msg, isPaused ->
                try {
                    BackupService.updateProgress(context, percent, msg, isPaused)
                } catch (_: Exception) {}
            }
        )

        BackupService.stopService(context)

        return if (backupResult.isSuccess) {
            val record = backupResult.getOrNull()
            SystemHelper.triggerHapticFeedback(context)
            if (settings?.isNotificationsEnabled != false) {
                SystemHelper.sendNotification(
                    context,
                    "Backup Completed Successfully",
                    "Backed up ${record?.fileCount ?: 0} files (${formatBytes(record?.sizeBytes ?: 0)})"
                )
            }
            if (record != null && settings?.isAutoUploadEnabled != false) {
                try {
                    com.example.cloud.CloudUploadManager.getInstance(context)
                        .enqueueBackupForUpload(
                            backupRecord = record,
                            explicitAccountIds = null,
                            scheduleWorker = true
                        )
                } catch (_: Exception) {}
            }
            Result.success()
        } else {
            val errMsg = backupResult.exceptionOrNull()?.localizedMessage ?: "Backup stopped"
            if (!errMsg.contains("cancelled", ignoreCase = true) && settings?.isNotificationsEnabled != false) {
                SystemHelper.sendNotification(
                    context,
                    "Backup Failed",
                    errMsg
                )
            }
            Result.failure()
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val df = DecimalFormat("#.#")
        return when {
            bytes >= 1024L * 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L * 1024L))} GB"
            bytes >= 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L))} MB"
            bytes >= 1024L -> "${df.format(bytes.toDouble() / 1024L)} KB"
            else -> "$bytes B"
        }
    }
}
