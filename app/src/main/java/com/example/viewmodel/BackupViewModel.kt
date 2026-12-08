package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.database.AppDatabase
import com.example.data.datastore.SettingsDataStore
import com.example.data.datastore.UserSettings
import com.example.data.entity.BackupRecord
import com.example.model.BackupItem
import com.example.model.BackupOptionsState
import com.example.model.CategorySelectionItem
import com.example.model.CategoryType
import com.example.model.CleanerCategoryItem
import com.example.model.FileItem
import com.example.model.FolderItem
import com.example.model.StorageCategoryStat
import com.example.repository.BackupRepository
import com.example.repository.FileRepository
import com.example.service.BackupService
import com.example.ui.theme.CategoryApk
import com.example.ui.theme.CategoryAudio
import com.example.ui.theme.CategoryDocs
import com.example.ui.theme.CategoryImages
import com.example.ui.theme.CategoryOther
import com.example.ui.theme.CategoryVideos
import com.example.util.DeviceStorageInfo
import com.example.util.SystemHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    val fileRepository = FileRepository(application)
    val backupRepository = BackupRepository(application, database.backupDao())
    val settingsDataStore = SettingsDataStore(application)

    // User persisted settings
    val userSettings: StateFlow<UserSettings> = settingsDataStore.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = UserSettings()
        )

    // 1. Storage overview
    private val _deviceStorage = MutableStateFlow(SystemHelper.getDeviceStorageInfo())
    val deviceStorage: StateFlow<DeviceStorageInfo> = _deviceStorage.asStateFlow()

    fun refreshDeviceStorage() {
        viewModelScope.launch(Dispatchers.IO) {
            val realStorage = fileRepository.getRealStorageInfo()
            _deviceStorage.value = realStorage
        }
    }

    // 2. Backup Type selection
    private val _selectedBackupType = MutableStateFlow("Full Backup")
    val selectedBackupType: StateFlow<String> = _selectedBackupType.asStateFlow()

    fun setBackupType(type: String) {
        _selectedBackupType.value = type
    }

    // Backup categories data selection
    private val _categories = MutableStateFlow(
        listOf(
            CategorySelectionItem(1, "Photos", "Scanning...", CategoryType.PHOTOS, isSelected = true),
            CategorySelectionItem(2, "Videos", "Scanning...", CategoryType.VIDEOS, isSelected = true),
            CategorySelectionItem(3, "Music", "Scanning...", CategoryType.MUSIC, isSelected = true),
            CategorySelectionItem(4, "Documents", "Scanning...", CategoryType.DOCUMENTS, isSelected = true),
            CategorySelectionItem(5, "Downloads", "Scanning...", CategoryType.DOWNLOADS, isSelected = false),
            CategorySelectionItem(6, "APK Files", "Scanning...", CategoryType.APK, isSelected = false)
        )
    )
    val categories: StateFlow<List<CategorySelectionItem>> = _categories.asStateFlow()

    val isAllCategoriesSelected: StateFlow<Boolean> = MutableStateFlow(true)

    fun toggleCategory(id: Int) {
        _categories.update { list ->
            list.map { if (it.id == id) it.copy(isSelected = !it.isSelected) else it }
        }
    }

    fun toggleSelectAllCategories(selectAll: Boolean) {
        _categories.update { list ->
            list.map { it.copy(isSelected = selectAll) }
        }
    }

    fun loadRealCategorySizes() {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _categories.value.map { item ->
                val files = fileRepository.queryFilesByCategory(item.categoryType)
                val totalBytes = files.sumOf { it.sizeBytes }
                val sizeText = formatBytes(totalBytes)
                item.copy(size = sizeText, fileCount = files.size, sizeBytes = totalBytes)
            }
            _categories.value = updated
        }
    }

    // Backup options switches
    private val _backupOptions = MutableStateFlow(BackupOptionsState())
    val backupOptions: StateFlow<BackupOptionsState> = _backupOptions.asStateFlow()

    var backupPassword = MutableStateFlow("backup123")

    fun updateBackupOptions(
        compress: Boolean? = null,
        encrypt: Boolean? = null,
        passwordProtect: Boolean? = null,
        skipDuplicates: Boolean? = null
    ) {
        _backupOptions.update { current ->
            current.copy(
                compress = compress ?: current.compress,
                encrypt = encrypt ?: current.encrypt,
                passwordProtect = passwordProtect ?: current.passwordProtect,
                skipDuplicates = skipDuplicates ?: current.skipDuplicates
            )
        }
    }

    // 3. Backup Progress State
    val backupProgressInfo = backupRepository.progressState

    val backupProgress: StateFlow<Float> = backupRepository.progressState
        .map { it.progressPercent * 100f }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0f)

    val isBackupPaused: StateFlow<Boolean> = backupRepository.progressState
        .map { it.isPaused }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isBackupComplete: StateFlow<Boolean> = backupRepository.progressState
        .map { it.isFinished }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val currentFileName: StateFlow<String> = backupRepository.progressState
        .map { it.currentFileName.ifBlank { "Preparing files..." } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Preparing files...")

    val currentSpeed: StateFlow<String> = backupRepository.progressState
        .map { it.currentSpeed }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "0 KB/s")

    val timeRemaining: StateFlow<String> = backupRepository.progressState
        .map { it.timeRemaining }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "--")

    private var backupJob: Job? = null

    fun startRealBackup(context: Context? = null) {
        backupJob?.cancel()
        backupJob = viewModelScope.launch(Dispatchers.IO) {
            val filesToBackup = mutableListOf<FileItem>()

            if (_selectedSheetFiles.value.isNotEmpty() && _selectedBackupType.value == "Selected Files") {
                filesToBackup.addAll(_selectedSheetFiles.value.filter { it.isSelected })
            } else {
                // Collect from selected categories
                val selectedCategories = _categories.value.filter { it.isSelected }
                for (cat in selectedCategories) {
                    filesToBackup.addAll(fileRepository.queryFilesByCategory(cat.categoryType))
                }
            }

            if (filesToBackup.isEmpty()) {
                // Query general documents/downloads so backup always has real items
                filesToBackup.addAll(fileRepository.queryFilesByCategory(CategoryType.PHOTOS))
            }

            val destUri = userSettings.value.defaultBackupUri
            val isCompress = _backupOptions.value.compress
            val isEncrypt = _backupOptions.value.encrypt
            val password = backupPassword.value
            val skipDuplicates = _backupOptions.value.skipDuplicates

            context?.let { ctx ->
                BackupService.startService(ctx, "Backing up ${filesToBackup.size} files", "Starting backup...")
            }

            val result = backupRepository.executeBackup(
                sourceFiles = filesToBackup,
                destinationTreeUriString = destUri,
                isCompress = isCompress,
                isEncrypt = isEncrypt,
                password = password,
                skipDuplicates = skipDuplicates,
                backupNamePrefix = _selectedBackupType.value.replace(" ", "_")
            )

            context?.let { ctx ->
                BackupService.stopService(ctx)
                if (result.isSuccess) {
                    SystemHelper.triggerHapticFeedback(ctx)
                    SystemHelper.sendNotification(
                        ctx,
                        "Backup Completed Successfully",
                        "Backed up ${result.getOrNull()?.fileCount} files (${formatBytes(result.getOrNull()?.sizeBytes ?: 0)})"
                    )
                }
            }
            refreshDeviceStorage()
        }
    }

    fun togglePauseBackup() {
        if (isBackupPaused.value) {
            backupRepository.resumeBackup()
        } else {
            backupRepository.pauseBackup()
        }
    }

    fun cancelBackup() {
        backupJob?.cancel()
        backupRepository.cancelBackup()
        BackupService.stopService(getApplication())
    }

    // 4. Restore Backups list (from Room database)
    val restoreBackups: StateFlow<List<BackupItem>> = backupRepository.getAllRecords()
        .map { records ->
            val dateFormat = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
            records.map { r ->
                BackupItem(
                    id = r.id.toInt(),
                    name = r.name,
                    dateTime = dateFormat.format(Date(r.timestamp)),
                    size = formatBytes(r.sizeBytes),
                    fileCount = r.fileCount,
                    isCloud = r.destinationType == "Cloud",
                    isCompleted = r.status == "Completed",
                    dateGroup = computeDateGroup(r.timestamp),
                    destinationUri = r.destinationUri,
                    isEncrypted = r.isEncrypted,
                    errorMessage = r.errorMessage
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val historyBackups: StateFlow<List<BackupItem>> = restoreBackups

    fun deleteBackup(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            backupRepository.deleteRecord(id.toLong())
        }
    }

    fun restoreBackup(recordId: Int, password: String, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val record = database.backupDao().getBackupRecordById(recordId.toLong())
            if (record == null) {
                onResult(false, "Backup record not found")
                return@launch
            }
            val result = backupRepository.executeRestore(record, password)
            if (result.isSuccess) {
                onResult(true, "Successfully restored ${result.getOrNull()} files")
            } else {
                onResult(false, result.exceptionOrNull()?.localizedMessage ?: "Restore failed")
            }
        }
    }

    // 5. Folders and Files in File Manager
    private val _folders = MutableStateFlow<List<FolderItem>>(emptyList())
    val folders: StateFlow<List<FolderItem>> = _folders.asStateFlow()

    private val _currentFolderFiles = MutableStateFlow<List<FileItem>>(emptyList())
    val currentFolderFiles: StateFlow<List<FileItem>> = _currentFolderFiles.asStateFlow()

    fun loadFolders() {
        viewModelScope.launch(Dispatchers.IO) {
            _folders.value = fileRepository.getStandardFolders()
        }
    }

    fun loadFilesInFolder(folderPath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _currentFolderFiles.value = fileRepository.getFilesInFolder(folderPath)
        }
    }

    fun deleteRealFile(fileItem: FileItem, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = fileRepository.deleteFile(fileItem)
            val success = result.isSuccess
            if (success) {
                _currentFolderFiles.update { list -> list.filter { it.id != fileItem.id } }
                _selectedSheetFiles.update { list -> list.filter { it.id != fileItem.id } }
            }
            onResult(success)
        }
    }

    // 6. Selected files for FileOptionsSheet
    private val _selectedSheetFiles = MutableStateFlow<List<FileItem>>(emptyList())
    val selectedSheetFiles: StateFlow<List<FileItem>> = _selectedSheetFiles.asStateFlow()

    fun toggleSheetFileSelection(id: Int) {
        _selectedSheetFiles.update { list ->
            list.map { if (it.id == id) it.copy(isSelected = !it.isSelected) else it }
        }
    }

    fun addPickedFiles(files: List<FileItem>) {
        _selectedSheetFiles.update { current ->
            files + current
        }
    }

    fun deleteFile(id: Int) {
        val target = _selectedSheetFiles.value.find { it.id == id }
        if (target != null) {
            deleteRealFile(target) {}
        } else {
            _selectedSheetFiles.update { list -> list.filter { it.id != id } }
        }
    }

    fun renameFile(id: Int, newName: String) {
        _selectedSheetFiles.update { list ->
            list.map { if (it.id == id) it.copy(name = newName) else it }
        }
    }

    // 7. Search & Filter State
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedTypeFilter = MutableStateFlow<String?>("All")
    val selectedTypeFilter: StateFlow<String?> = _selectedTypeFilter.asStateFlow()

    private val _selectedSizeFilter = MutableStateFlow<String?>("All Sizes")
    val selectedSizeFilter: StateFlow<String?> = _selectedSizeFilter.asStateFlow()

    private val _selectedDateFilter = MutableStateFlow<String?>("All Dates")
    val selectedDateFilter: StateFlow<String?> = _selectedDateFilter.asStateFlow()

    val filteredSearchResults = MutableStateFlow<List<FileItem>>(emptyList())

    private var searchJob: Job? = null

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        triggerLiveSearch()
    }

    fun setTypeFilter(type: String?) {
        _selectedTypeFilter.value = if (_selectedTypeFilter.value == type) "All" else type
        triggerLiveSearch()
    }

    fun setSizeFilter(size: String?) {
        _selectedSizeFilter.value = if (_selectedSizeFilter.value == size) "All Sizes" else size
        triggerLiveSearch()
    }

    fun setDateFilter(date: String?) {
        _selectedDateFilter.value = if (_selectedDateFilter.value == date) "All Dates" else date
        triggerLiveSearch()
    }

    private fun triggerLiveSearch() {
        searchJob?.cancel()
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(300) // Debounce 300ms
            val results = fileRepository.searchFiles(
                query = _searchQuery.value,
                typeFilter = _selectedTypeFilter.value ?: "All",
                sizeFilter = _selectedSizeFilter.value ?: "All Sizes",
                dateFilter = _selectedDateFilter.value ?: "All Dates"
            )
            filteredSearchResults.value = results
        }
    }

    fun filterSearchResults() {
        triggerLiveSearch()
    }

    // 8. Storage Cleaner State
    private val _cleanerCategories = MutableStateFlow<List<CleanerCategoryItem>>(emptyList())
    val cleanerCategories: StateFlow<List<CleanerCategoryItem>> = _cleanerCategories.asStateFlow()

    private val _cleanableSpaceGB = MutableStateFlow(0f)
    val cleanableSpaceGB: StateFlow<Float> = _cleanableSpaceGB.asStateFlow()

    private val _isCleaningInProgress = MutableStateFlow(false)
    val isCleaningInProgress: StateFlow<Boolean> = _isCleaningInProgress.asStateFlow()

    private val _cleanedSuccessfully = MutableStateFlow(false)
    val cleanedSuccessfully: StateFlow<Boolean> = _cleanedSuccessfully.asStateFlow()

    fun loadCleanerData() {
        viewModelScope.launch(Dispatchers.IO) {
            val categories = fileRepository.getCleanerCategories()
            _cleanerCategories.value = categories
            val totalBytes = categories.filter { it.isSelected }.sumOf { it.sizeBytes }
            val gb = (totalBytes.toDouble() / (1024 * 1024 * 1024)).toFloat()
            _cleanableSpaceGB.value = DecimalFormat("#.##").format(gb).toFloat()
        }
    }

    fun toggleCleanerCategory(id: Int) {
        _cleanerCategories.update { list ->
            list.map { if (it.id == id) it.copy(isSelected = !it.isSelected) else it }
        }
        val totalBytes = _cleanerCategories.value.filter { it.isSelected }.sumOf { it.sizeBytes }
        val gb = (totalBytes.toDouble() / (1024 * 1024 * 1024)).toFloat()
        _cleanableSpaceGB.value = DecimalFormat("#.##").format(gb).toFloat()
    }

    fun executeCleaning(context: Context? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            _isCleaningInProgress.value = true
            var reclaimedBytes = 0L

            for (category in _cleanerCategories.value.filter { it.isSelected }) {
                when (category.categoryKey) {
                    "cache" -> {
                        reclaimedBytes += fileRepository.cleanCache()
                    }
                    "large" -> {
                        val largeFiles = fileRepository.queryLargeFiles(50L * 1024 * 1024)
                        for (file in largeFiles.take(5)) {
                            fileRepository.deleteFile(file)
                            reclaimedBytes += file.sizeBytes
                        }
                    }
                    "duplicate" -> {
                        val duplicates = fileRepository.queryDuplicateFiles()
                        for (file in duplicates) {
                            fileRepository.deleteFile(file)
                            reclaimedBytes += file.sizeBytes
                        }
                    }
                    "apk" -> {
                        val apks = fileRepository.queryApkFiles()
                        for (file in apks) {
                            fileRepository.deleteFile(file)
                            reclaimedBytes += file.sizeBytes
                        }
                    }
                }
            }

            _cleanableSpaceGB.value = 0f
            _cleanerCategories.update { list ->
                list.map { if (it.isSelected) it.copy(size = "0 B", sizeBytes = 0) else it }
            }
            _isCleaningInProgress.value = false
            _cleanedSuccessfully.value = true

            context?.let { ctx ->
                SystemHelper.triggerHapticFeedback(ctx)
                SystemHelper.sendNotification(
                    ctx,
                    "Storage Cleaned Successfully",
                    "Freed ${formatBytes(reclaimedBytes)} of space on your device."
                )
            }
            refreshDeviceStorage()
        }
    }

    // 9. Storage Analyzer State
    private val _storageStats = MutableStateFlow(
        listOf(
            StorageCategoryStat("Images", "0 B", 0f, CategoryImages),
            StorageCategoryStat("Videos", "0 B", 0f, CategoryVideos),
            StorageCategoryStat("Audio", "0 B", 0f, CategoryAudio),
            StorageCategoryStat("Documents", "0 B", 0f, CategoryDocs),
            StorageCategoryStat("APK & Apps", "0 B", 0f, CategoryApk),
            StorageCategoryStat("Others & System", "0 B", 0f, CategoryOther)
        )
    )
    val storageStats: StateFlow<List<StorageCategoryStat>> = _storageStats.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    fun triggerReAnalysis() {
        viewModelScope.launch(Dispatchers.IO) {
            _isAnalyzing.value = true
            val breakdown = fileRepository.getStorageCategoryBreakdown()
            _storageStats.value = breakdown
            _isAnalyzing.value = false
        }
    }

    // Helper formatting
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

    private fun computeDateGroup(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - timestamp
        return when {
            diff < 86400000L -> "Today"
            diff < 2 * 86400000L -> "Yesterday"
            diff < 7 * 86400000L -> "This Week"
            else -> "Older"
        }
    }

    init {
        refreshDeviceStorage()
        loadRealCategorySizes()
        loadFolders()
        loadCleanerData()
        triggerReAnalysis()
        triggerLiveSearch()
    }
}
