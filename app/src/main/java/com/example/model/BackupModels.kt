package com.example.model

import androidx.compose.ui.graphics.Color

sealed class Screen(val route: String) {
    data object Home : Screen("home")
    data object BackupType : Screen("backup_type")
    data object BackupProgress : Screen("backup_progress")
    data object Restore : Screen("restore")
    data object FileManager : Screen("file_manager")
    data object Search : Screen("search")
    data object BackupHistory : Screen("backup_history")
    data object StorageAnalyzer : Screen("storage_analyzer")
    data object StorageCleaner : Screen("storage_cleaner")
    data object Settings : Screen("settings")
    data object CloudAccounts : Screen("cloud_accounts")
}

enum class DestinationSyncState {
    QUEUED,
    UPLOADING,
    VERIFYING,
    VERIFIED,
    FAILED,
    CANCELLED
}

data class DestinationChipStatus(
    val key: String,
    val label: String,
    val isCloud: Boolean,
    val cloudAccountId: Long?,
    val state: DestinationSyncState,
    val progressPercent: Int = 0,
    val errorMessage: String? = null,
    val retryCount: Int = 0,
    val nextRetryAt: Long = 0L
)

data class BackupItem(
    val id: Int,
    val name: String,
    val dateTime: String,
    val size: String,
    val fileCount: Int,
    val isCloud: Boolean = false,
    val isCompleted: Boolean = true,
    val dateGroup: String = "Today",
    val destinationUri: String = "",
    val isEncrypted: Boolean = false,
    val errorMessage: String? = null,
    val destinationStatuses: List<DestinationChipStatus> = emptyList(),
    val isFullySynced: Boolean = false,
    val hasActiveUpload: Boolean = false
)

enum class CategoryType {
    PHOTOS, VIDEOS, MUSIC, DOCUMENTS, DOWNLOADS, APK, OTHER
}

data class CategorySelectionItem(
    val id: Int,
    val name: String,
    val size: String,
    val categoryType: CategoryType,
    val isSelected: Boolean = true,
    val fileCount: Int = 0,
    val sizeBytes: Long = 0L
)

data class FolderItem(
    val id: Int,
    val name: String,
    val date: String,
    val itemCount: Int,
    val path: String
)

data class FileItem(
    val id: Int,
    val name: String,
    val size: String,
    val date: String,
    val path: String,
    val isSelected: Boolean = true,
    val type: String = "Document",
    val uriString: String = "",
    val sizeBytes: Long = 0L,
    val mimeType: String = "*/*",
    val lastModified: Long = 0L,
    val relativePath: String = ""
)

data class CleanerCategoryItem(
    val id: Int,
    val name: String,
    val size: String,
    val sizeBytes: Long,
    val isSelected: Boolean = true,
    val fileCount: Int = 0,
    val categoryKey: String = "" // "large", "duplicate", "old", "cache", "apk"
)

data class StorageCategoryStat(
    val name: String,
    val size: String,
    val percentage: Float,
    val color: Color,
    val sizeBytes: Long = 0L
)

enum class ConflictResolution {
    SKIP, REPLACE, KEEP_BOTH
}

data class BackupOptionsState(
    val compress: Boolean = true,
    val encrypt: Boolean = false,
    val passwordProtect: Boolean = false,
    val skipDuplicates: Boolean = true
)
