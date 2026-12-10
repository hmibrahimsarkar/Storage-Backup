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
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.model.ConflictResolution
import com.example.service.BackupWorker
import kotlinx.coroutines.flow.combine
import java.io.File
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    val fileRepository = FileRepository(application)
    val backupRepository = BackupRepository.getInstance(application)
    val cloudAccountRepository = com.example.cloud.CloudAccountRepository.getInstance(application)
    val settingsDataStore = SettingsDataStore(application)

    // 0. Cloud Accounts
    val cloudAccounts: StateFlow<List<com.example.data.entity.CloudAccount>> = cloudAccountRepository.accountsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    val cloudAccountStatuses = cloudAccountRepository.accountStatuses

    fun getAvailableCloudProviders(): List<com.example.cloud.CloudProviderDescriptor> =
        cloudAccountRepository.getAvailableProviders()

    fun addCloudAccount(
        providerId: String,
        nickname: String,
        remoteBasePath: String,
        credentials: Map<String, String> = emptyMap(),
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            when (val res = cloudAccountRepository.addAccount(providerId, nickname, remoteBasePath, credentials)) {
                is com.example.cloud.CloudResult.Success -> onResult(true, "Cloud account '${res.value.nickname}' added.")
                is com.example.cloud.CloudResult.Failure -> onResult(false, res.error.message)
            }
        }
    }

    fun testCloudConnection(
        account: com.example.data.entity.CloudAccount,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            when (val res = cloudAccountRepository.testConnection(account)) {
                is com.example.cloud.CloudResult.Success -> {
                    onResult?.invoke(true, "Connected: ${res.value.accountName}")
                }
                is com.example.cloud.CloudResult.Failure -> {
                    onResult?.invoke(false, res.error.message)
                }
            }
        }
    }

    fun renameCloudAccount(
        accountId: Long,
        newNickname: String,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            when (val res = cloudAccountRepository.renameAccount(accountId, newNickname)) {
                is com.example.cloud.CloudResult.Success -> onResult?.invoke(true, "Renamed account")
                is com.example.cloud.CloudResult.Failure -> onResult?.invoke(false, res.error.message)
            }
        }
    }

    fun setDefaultCloudAccount(accountId: Long) {
        viewModelScope.launch {
            cloudAccountRepository.setDefaultAccount(accountId)
        }
    }

    fun setCloudAccountEnabled(accountId: Long, enabled: Boolean) {
        viewModelScope.launch {
            cloudAccountRepository.setAccountEnabled(accountId, enabled)
        }
    }

    fun deleteCloudAccount(account: com.example.data.entity.CloudAccount) {
        viewModelScope.launch {
            cloudAccountRepository.deleteAccount(account)
        }
    }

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

    // Selected Folder state for "Selected Folder" backup type
    val selectedFolderUri = MutableStateFlow<String?>(null)
    val selectedFolderName = MutableStateFlow("No folder selected")

    fun setSelectedFolder(uri: String, name: String) {
        selectedFolderUri.value = uri
        selectedFolderName.value = name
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

    // Backup options switches - synced with SettingsDataStore
    private val _backupOptions = MutableStateFlow(BackupOptionsState())
    val backupOptions: StateFlow<BackupOptionsState> = _backupOptions.asStateFlow()

    // Passwords start empty, kept only in memory and cleared after job
    val backupPassword = MutableStateFlow("")
    val confirmBackupPassword = MutableStateFlow("")

    val isPasswordValid: StateFlow<Boolean> = combine(
        _backupOptions,
        backupPassword,
        confirmBackupPassword
    ) { options, pwd, confirm ->
        if (!options.encrypt && !options.passwordProtect) {
            true
        } else {
            pwd.length >= 8 && pwd == confirm
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun updateBackupOptions(
        compress: Boolean? = null,
        encrypt: Boolean? = null,
        passwordProtect: Boolean? = null,
        skipDuplicates: Boolean? = null
    ) {
        _backupOptions.update { current ->
            val newCompress = compress ?: current.compress
            val newEncrypt = encrypt ?: passwordProtect ?: current.encrypt
            val newSkipDuplicates = skipDuplicates ?: current.skipDuplicates

            viewModelScope.launch {
                if (compress != null) settingsDataStore.setCompressionEnabled(newCompress)
                if (encrypt != null || passwordProtect != null) settingsDataStore.setEncryptionEnabled(newEncrypt)
                if (skipDuplicates != null) settingsDataStore.setSkipDuplicatesEnabled(newSkipDuplicates)
            }

            current.copy(
                compress = newCompress,
                encrypt = newEncrypt,
                passwordProtect = newEncrypt,
                skipDuplicates = newSkipDuplicates
            )
        }
    }

    // 3. Backup Progress State
    val backupProgressInfo = backupRepository.progressState
    val restoreProgressInfo = backupRepository.restoreProgressState

    fun resetBackupProgress() {
        backupRepository.resetProgressState()
    }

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

    fun startRealBackup(context: Context? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val filesToBackup = mutableListOf<FileItem>()

            when (_selectedBackupType.value) {
                "Selected Files" -> {
                    if (_selectedSheetFiles.value.isNotEmpty()) {
                        filesToBackup.addAll(_selectedSheetFiles.value.filter { it.isSelected })
                    }
                }
                "Selected Folder" -> {
                    val folderUriStr = selectedFolderUri.value
                    if (!folderUriStr.isNullOrBlank()) {
                        val scanned = fileRepository.scanDocumentTreeRecursively(android.net.Uri.parse(folderUriStr))
                        filesToBackup.addAll(scanned)
                    }
                }
                "Smart Backup" -> {
                    val candidateFiles = mutableListOf<FileItem>()
                    val selectedCategories = _categories.value.filter { it.isSelected }
                    for (cat in selectedCategories) {
                        candidateFiles.addAll(fileRepository.queryFilesByCategory(cat.categoryType))
                    }
                    val destUri = userSettings.value.defaultBackupUri
                    val filtered = backupRepository.filterFilesForSmartBackup(candidateFiles, destUri)
                    filesToBackup.addAll(filtered)
                }
                else -> { // Full Backup
                    val selectedCategories = _categories.value.filter { it.isSelected }
                    for (cat in selectedCategories) {
                        filesToBackup.addAll(fileRepository.queryFilesByCategory(cat.categoryType))
                    }
                }
            }

            val destUri = userSettings.value.defaultBackupUri
            val isCompress = _backupOptions.value.compress
            val isEncrypt = _backupOptions.value.encrypt || _backupOptions.value.passwordProtect
            val pwd = backupPassword.value
            val skipDuplicates = _backupOptions.value.skipDuplicates
            val selectedCategoryNames = _categories.value
                .filter { it.isSelected }
                .joinToString(",") { it.categoryType.name }

            // Pass sensitive password and staged files ONLY in memory, then immediately clear UI state
            backupRepository.inMemoryPassword = pwd
            backupRepository.inMemoryFilesToBackup = filesToBackup
            backupPassword.value = ""
            confirmBackupPassword.value = ""

            val workData = workDataOf(
                "DEST_URI" to destUri,
                "IS_COMPRESS" to isCompress,
                "IS_ENCRYPT" to isEncrypt,
                "SKIP_DUPLICATES" to skipDuplicates,
                "BACKUP_TYPE" to _selectedBackupType.value,
                "CUSTOM_FOLDER_URI" to (selectedFolderUri.value ?: ""),
                "SELECTED_CATEGORIES" to selectedCategoryNames
            )

            val workRequest = OneTimeWorkRequestBuilder<BackupWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workData)
                .build()

            WorkManager.getInstance(getApplication())
                .enqueueUniqueWork(BackupWorker.UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, workRequest)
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
        backupRepository.cancelBackup()
        WorkManager.getInstance(getApplication()).cancelUniqueWork(BackupWorker.UNIQUE_WORK_NAME)
        BackupService.stopService(getApplication())
        backupPassword.value = ""
        confirmBackupPassword.value = ""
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

    fun restoreBackup(
        recordId: Int,
        password: String,
        customRestoreDir: File? = null,
        customRestoreTreeUri: String? = null,
        conflictResolution: ConflictResolution = ConflictResolution.KEEP_BOTH,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val record = database.backupDao().getBackupRecordById(recordId.toLong())
            if (record == null) {
                onResult(false, "Backup record not found")
                return@launch
            }
            val result = backupRepository.executeRestore(
                backupRecord = record,
                password = password,
                customRestoreDir = customRestoreDir,
                customRestoreTreeUri = customRestoreTreeUri,
                conflictResolution = conflictResolution
            )
            if (result.isSuccess) {
                onResult(true, "Successfully restored ${result.getOrNull()} files")
            } else {
                val ex = result.exceptionOrNull()
                val msg = if (ex is IllegalArgumentException && ex.message?.contains("Incorrect", ignoreCase = true) == true) {
                    ex.message ?: "Incorrect master password. Decryption failed."
                } else {
                    ex?.localizedMessage ?: "Restore failed"
                }
                onResult(false, msg)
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
        viewModelScope.launch {
            settingsDataStore.settingsFlow.collect { settings ->
                _backupOptions.update { current ->
                    current.copy(
                        compress = settings.isCompressionEnabled,
                        encrypt = settings.isEncryptionEnabled,
                        passwordProtect = settings.isEncryptionEnabled,
                        skipDuplicates = settings.isSkipDuplicatesEnabled
                    )
                }
            }
        }
        refreshDeviceStorage()
        loadRealCategorySizes()
        loadFolders()
        loadCleanerData()
        triggerReAnalysis()
        triggerLiveSearch()
    }
}
