package com.example.repository

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import com.example.data.dao.BackupDao
import com.example.data.database.AppDatabase
import com.example.data.entity.BackedUpFileHash
import com.example.data.entity.BackupRecord
import com.example.data.entity.SmartBackupEntry
import com.example.model.ConflictResolution
import com.example.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupProgressInfo(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isFinished: Boolean = false,
    val isError: Boolean = false,
    val currentFileName: String = "",
    val completedFiles: Int = 0,
    val totalFiles: Int = 0,
    val progressPercent: Float = 0f,
    val currentSpeed: String = "0 KB/s",
    val timeRemaining: String = "--",
    val errorMessage: String? = null,
    val totalBytes: Long = 0L,
    val processedBytes: Long = 0L,
    val lastRecord: BackupRecord? = null
)

data class RestoreProgressInfo(
    val isRestoring: Boolean = false,
    val completedFiles: Int = 0,
    val totalFiles: Int = 0,
    val currentFileName: String = ""
)

class BackupRepository(
    private val context: Context,
    private val backupDao: BackupDao,
    private val uploadTaskDao: com.example.data.dao.UploadTaskDao? = null
) {

    private val _progressState = MutableStateFlow(BackupProgressInfo())
    val progressState = _progressState.asStateFlow()

    private val _restoreProgressState = MutableStateFlow(RestoreProgressInfo())
    val restoreProgressState = _restoreProgressState.asStateFlow()

    @Volatile
    private var isCancelled = false
    @Volatile
    private var isPaused = false

    // Kept ONLY in memory during job execution and cleared immediately afterward
    @Volatile
    var inMemoryPassword: String? = null

    @Volatile
    var inMemoryFilesToBackup: List<FileItem>? = null

    fun clearInMemoryPassword() {
        inMemoryPassword = null
        inMemoryFilesToBackup = null
    }

    fun resetProgressState() {
        _progressState.value = BackupProgressInfo()
    }

    fun markSmartBackupUpToDate() {
        clearInMemoryPassword()
        _progressState.value = BackupProgressInfo(
            isRunning = false,
            isPaused = false,
            isFinished = true,
            isError = false,
            currentFileName = "All files up to date",
            completedFiles = 0,
            totalFiles = 0,
            progressPercent = 1f,
            currentSpeed = "0 KB/s",
            timeRemaining = "Finished",
            errorMessage = "All files are already backed up (0 new or changed files since last backup).",
            totalBytes = 0L,
            processedBytes = 0L,
            lastRecord = null
        )
    }

    companion object {
        @Volatile
        private var INSTANCE: BackupRepository? = null

        fun getInstance(context: Context): BackupRepository {
            return INSTANCE ?: synchronized(this) {
                val db = AppDatabase.getInstance(context)
                val repo = BackupRepository(context.applicationContext, db.backupDao(), db.uploadTaskDao())
                INSTANCE = repo
                repo
            }
        }
    }

    fun getAllRecords(): Flow<List<BackupRecord>> = backupDao.getAllBackupRecords()

    fun getRecordsByDestination(type: String): Flow<List<BackupRecord>> =
        backupDao.getBackupRecordsByDestination(type)

    suspend fun deleteRecord(id: Long) = withContext(Dispatchers.IO) {
        // Scoped hash, upload task, and destination deletion so deleting a backup cleans up related metadata
        uploadTaskDao?.deleteTasksForBackup(id)
        backupDao.deleteHashesForBackupRecord(id)
        backupDao.deleteDestinationsForBackup(id)
        backupDao.deleteBackupRecordById(id)
    }

    fun pauseBackup() {
        isPaused = true
        _progressState.value = _progressState.value.copy(isPaused = true)
    }

    fun resumeBackup() {
        isPaused = false
        _progressState.value = _progressState.value.copy(isPaused = false)
    }

    fun cancelBackup() {
        isCancelled = true
        _progressState.value = _progressState.value.copy(
            isRunning = false,
            isFinished = true,
            isError = true,
            errorMessage = "Backup cancelled by user"
        )
    }

    fun resolveDestinationKey(destinationTreeUriString: String): String {
        if (destinationTreeUriString.isNotBlank()) return destinationTreeUriString
        val fallback = File(context.getExternalFilesDir(null) ?: context.filesDir, "Backups")
        return DocumentFile.fromFile(fallback).uri.toString()
    }

    suspend fun filterFilesForSmartBackup(
        candidateFiles: List<FileItem>,
        destinationTreeUriString: String
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val destinationKey = resolveDestinationKey(destinationTreeUriString)
        val indexedEntries = backupDao.getAllSmartBackupEntries()
            .filter { it.destinationKey == destinationKey }
            .associateBy { it.filePath }

        candidateFiles.filter { file ->
            val existing = indexedEntries[file.path]
            if (existing == null) {
                // New file not in index
                true
            } else if (existing.fileSize != file.sizeBytes || existing.lastModified != file.lastModified) {
                // Size or last modified timestamp changed
                true
            } else {
                // Potential unchanged file: verify via streaming hash
                val inStream = openFileInputStream(file)
                if (inStream != null) {
                    val currentHash = try {
                        inStream.use { computeStreamSha256(it) }
                    } catch (_: Exception) {
                        ""
                    }
                    currentHash != existing.hash
                } else {
                    false
                }
            }
        }
    }

    suspend fun executeBackup(
        sourceFiles: List<FileItem>,
        destinationTreeUriString: String,
        isCompress: Boolean,
        isEncrypt: Boolean,
        password: String,
        skipDuplicates: Boolean,
        backupNamePrefix: String = "Backup",
        onProgressNotificationUpdate: ((progressPercent: Int, message: String, isPaused: Boolean) -> Unit)? = null
    ): Result<BackupRecord> = withContext(Dispatchers.IO) {
        isCancelled = false
        isPaused = false

        if (sourceFiles.isEmpty()) {
            val emptyMessage = "No new or selected files to back up"
            _progressState.value = BackupProgressInfo(
                isRunning = false,
                isFinished = true,
                isError = true,
                errorMessage = emptyMessage
            )
            clearInMemoryPassword()
            return@withContext Result.failure(IllegalArgumentException(emptyMessage))
        }

        if (isEncrypt && password.isBlank()) {
            val pwdError = "Master password is required for encrypted backup"
            _progressState.value = BackupProgressInfo(
                isRunning = false,
                isFinished = true,
                isError = true,
                errorMessage = pwdError
            )
            clearInMemoryPassword()
            return@withContext Result.failure(IllegalArgumentException(pwdError))
        }

        val totalFilesCount = sourceFiles.size
        val totalExpectedBytes = sourceFiles.sumOf { it.sizeBytes }

        _progressState.value = BackupProgressInfo(
            isRunning = true,
            isPaused = false,
            isFinished = false,
            isError = false,
            totalFiles = totalFilesCount,
            totalBytes = totalExpectedBytes,
            progressPercent = 0f
        )

        val timestamp = System.currentTimeMillis()
        val timeString = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date(timestamp))
        val backupName = "${backupNamePrefix}_$timeString"

        // 1. Resolve destination directory
        var localFallbackFolder: File? = null
        val destDirDoc: DocumentFile? = if (destinationTreeUriString.isNotBlank()) {
            try {
                val treeUri = Uri.parse(destinationTreeUriString)
                when (treeUri.scheme) {
                    "content" -> DocumentFile.fromTreeUri(context, treeUri)
                    "file" -> treeUri.path?.let { p ->
                        val dir = File(p).apply { if (!exists()) mkdirs() }
                        localFallbackFolder = dir
                        DocumentFile.fromFile(dir)
                    }
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        } else null

        val targetFolder = destDirDoc ?: run {
            val fallback = File(context.getExternalFilesDir(null) ?: context.filesDir, "Backups")
            if (!fallback.exists()) fallback.mkdirs()
            localFallbackFolder = fallback
            DocumentFile.fromFile(fallback)
        }

        val destinationKey = resolveDestinationKey(destinationTreeUriString)

        var totalBytesProcessed = 0L
        var completedFiles = 0
        val savedHashes = mutableListOf<BackedUpFileHash>()
        val savedSmartEntries = mutableListOf<SmartBackupEntry>()

        val movingAverage = MovingAverageSpeed(windowDurationMs = 4000L)
        movingAverage.record(System.currentTimeMillis(), 0L)

        // Track all created partial files for safe cleanup on cancellation/failure
        val createdPartialDocs = mutableListOf<Pair<DocumentFile?, File?>>()
        val usedZipEntryPaths = mutableSetOf<String>()

        suspend fun waitIfPaused(currentPercent: Float, currentName: String) {
            if (isPaused && !isCancelled) {
                onProgressNotificationUpdate?.invoke(
                    (currentPercent * 100).toInt(),
                    "Paused ($completedFiles of $totalFilesCount files)",
                    true
                )
                while (isPaused && !isCancelled) {
                    delay(200)
                }
                if (!isCancelled) {
                    onProgressNotificationUpdate?.invoke(
                        (currentPercent * 100).toInt(),
                        "$completedFiles of $totalFilesCount files ($currentName)",
                        false
                    )
                }
            }
        }

        try {
            if (isCompress) {
                val zipFileName = if (isEncrypt) "$backupName.enc" else "$backupName.zip"
                val createdLocalFile = localFallbackFolder?.let { dir ->
                    File(dir, zipFileName).apply {
                        parentFile?.mkdirs()
                        if (!exists()) createNewFile()
                    }
                }
                val createdDestDoc = if (createdLocalFile != null) {
                    DocumentFile.fromFile(createdLocalFile)
                } else {
                    targetFolder.createFile("application/octet-stream", zipFileName)
                } ?: throw IllegalStateException("Could not create destination file: $zipFileName")

                createdPartialDocs.add(createdDestDoc to createdLocalFile)

                val rawOut: OutputStream = context.contentResolver.openOutputStream(createdDestDoc.uri)
                    ?: throw IllegalStateException("Could not open destination output stream")

                val finalOut = if (isEncrypt) {
                    wrapWithAesEncryption(rawOut, password)
                } else {
                    rawOut
                }

                ZipOutputStream(finalOut).use { zipOut ->
                    for (fileItem in sourceFiles) {
                        val basePercent = if (totalExpectedBytes > 0) {
                            (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                        }
                        waitIfPaused(basePercent, fileItem.name)
                        if (isCancelled) break

                        _progressState.value = _progressState.value.copy(
                            currentFileName = fileItem.name,
                            completedFiles = completedFiles,
                            progressPercent = basePercent
                        )

                        // PASS 1: Streaming Hash calculation (32 KB chunks, never loads whole file into RAM)
                        val hash = openFileInputStream(fileItem)?.use { input ->
                            computeStreamSha256(input)
                        } ?: ""

                        if (skipDuplicates && hash.isNotBlank() && backupDao.isFileHashExists(hash, destinationKey)) {
                            completedFiles++
                            continue
                        }

                        // PASS 2: Streaming Copy into Zip
                        if (hash.isNotBlank()) {
                            val relativePath = buildSafeZipPath(fileItem, usedZipEntryPaths)
                            val entry = ZipEntry(relativePath)
                            zipOut.putNextEntry(entry)

                            openFileInputStream(fileItem)?.use { input ->
                                val buffer = ByteArray(32768)
                                var bytesRead: Int
                                while (input.read(buffer).also { bytesRead = it } != -1) {
                                    val livePercent = if (totalExpectedBytes > 0) {
                                        (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                                    }
                                    waitIfPaused(livePercent, fileItem.name)
                                    if (isCancelled) break

                                    zipOut.write(buffer, 0, bytesRead)
                                    totalBytesProcessed += bytesRead

                                    val now = System.currentTimeMillis()
                                    movingAverage.record(now, totalBytesProcessed)
                                    val currentSpeedBytes = movingAverage.getSpeedBytesPerSec()
                                    val remainingBytes = (totalExpectedBytes - totalBytesProcessed).coerceAtLeast(0L)
                                    val timeRemSec = if (currentSpeedBytes > 1024L) remainingBytes / currentSpeedBytes else 0L

                                    _progressState.value = _progressState.value.copy(
                                        processedBytes = totalBytesProcessed,
                                        progressPercent = if (totalExpectedBytes > 0) {
                                            (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                                        } else {
                                            (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                                        },
                                        currentSpeed = formatSpeed(currentSpeedBytes),
                                        timeRemaining = formatTimeRemaining(timeRemSec, currentSpeedBytes, remainingBytes)
                                    )
                                }
                            }
                            zipOut.closeEntry()

                            if (!isCancelled) {
                                savedHashes.add(
                                    BackedUpFileHash(
                                        hash = hash,
                                        backupRecordId = 0,
                                        filePath = fileItem.path,
                                        destinationKey = destinationKey
                                    )
                                )
                                savedSmartEntries.add(
                                    SmartBackupEntry(
                                        filePath = fileItem.path,
                                        fileSize = fileItem.sizeBytes,
                                        lastModified = fileItem.lastModified,
                                        hash = hash,
                                        destinationKey = destinationKey
                                    )
                                )
                            }
                        }

                        completedFiles++
                        val currentSpeedBytes = movingAverage.getSpeedBytesPerSec()
                        val remainingBytes = (totalExpectedBytes - totalBytesProcessed).coerceAtLeast(0L)
                        val timeRemSec = if (currentSpeedBytes > 1024L) remainingBytes / currentSpeedBytes else 0L

                        val currentPercent = if (totalExpectedBytes > 0) {
                            (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                        }

                        _progressState.value = _progressState.value.copy(
                            completedFiles = completedFiles,
                            processedBytes = totalBytesProcessed,
                            progressPercent = currentPercent,
                            currentSpeed = formatSpeed(currentSpeedBytes),
                            timeRemaining = formatTimeRemaining(timeRemSec, currentSpeedBytes, remainingBytes)
                        )

                        onProgressNotificationUpdate?.invoke(
                            (currentPercent * 100).toInt(),
                            "$completedFiles of $totalFilesCount files (${fileItem.name})",
                            isPaused
                        )
                    }
                }
            } else {
                // Copy individual files with streaming
                for (fileItem in sourceFiles) {
                    val basePercent = if (totalExpectedBytes > 0) {
                        (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                    }
                    waitIfPaused(basePercent, fileItem.name)
                    if (isCancelled) break

                    _progressState.value = _progressState.value.copy(
                        currentFileName = fileItem.name,
                        completedFiles = completedFiles,
                        progressPercent = basePercent
                    )

                    // Pass 1: Streaming Hash
                    val hash = openFileInputStream(fileItem)?.use { input ->
                        computeStreamSha256(input)
                    } ?: ""

                    if (skipDuplicates && hash.isNotBlank() && backupDao.isFileHashExists(hash, destinationKey)) {
                        completedFiles++
                        continue
                    }

                    // Pass 2: Stream copy
                    val safeName = buildSafeZipPath(fileItem, usedZipEntryPaths).replace('/', '_')
                    val destName = if (isEncrypt) "$safeName.enc" else safeName
                    val localFile = localFallbackFolder?.let { dir ->
                        File(dir, destName).apply {
                            parentFile?.mkdirs()
                            if (!exists()) createNewFile()
                        }
                    }
                    val fileDoc = if (localFile != null) {
                        DocumentFile.fromFile(localFile)
                    } else {
                        targetFolder.createFile(fileItem.mimeType, destName)
                    }
                    if (fileDoc != null) {
                        createdPartialDocs.add(fileDoc to localFile)

                        val inStream = openFileInputStream(fileItem)
                        val outStream = context.contentResolver.openOutputStream(fileDoc.uri)

                        if (inStream != null && outStream != null) {
                            val finalOut = if (isEncrypt) wrapWithAesEncryption(outStream, password) else outStream
                            inStream.use { input ->
                                finalOut.use { output ->
                                    val buffer = ByteArray(32768)
                                    var read: Int
                                    while (input.read(buffer).also { read = it } != -1) {
                                        val livePercent = if (totalExpectedBytes > 0) {
                                            (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                                        } else {
                                            (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                                        }
                                        waitIfPaused(livePercent, fileItem.name)
                                        if (isCancelled) break

                                        output.write(buffer, 0, read)
                                        totalBytesProcessed += read

                                        val now = System.currentTimeMillis()
                                        movingAverage.record(now, totalBytesProcessed)
                                        val currentSpeedBytes = movingAverage.getSpeedBytesPerSec()
                                        val remainingBytes = (totalExpectedBytes - totalBytesProcessed).coerceAtLeast(0L)
                                        val timeRemSec = if (currentSpeedBytes > 1024L) remainingBytes / currentSpeedBytes else 0L

                                        _progressState.value = _progressState.value.copy(
                                            processedBytes = totalBytesProcessed,
                                            progressPercent = if (totalExpectedBytes > 0) {
                                                (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                                            } else {
                                                (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                                            },
                                            currentSpeed = formatSpeed(currentSpeedBytes),
                                            timeRemaining = formatTimeRemaining(timeRemSec, currentSpeedBytes, remainingBytes)
                                        )
                                    }
                                    output.flush()
                                }
                            }
                        }

                        if (!isCancelled && hash.isNotBlank()) {
                            savedHashes.add(
                                BackedUpFileHash(
                                    hash = hash,
                                    backupRecordId = 0,
                                    filePath = fileItem.path,
                                    destinationKey = destinationKey
                                )
                            )
                            savedSmartEntries.add(
                                SmartBackupEntry(
                                    filePath = fileItem.path,
                                    fileSize = fileItem.sizeBytes,
                                    lastModified = fileItem.lastModified,
                                    hash = hash,
                                    destinationKey = destinationKey
                                )
                            )
                        }
                    }

                    completedFiles++
                    val currentSpeedBytes = movingAverage.getSpeedBytesPerSec()
                    val remainingBytes = (totalExpectedBytes - totalBytesProcessed).coerceAtLeast(0L)
                    val timeRemSec = if (currentSpeedBytes > 1024L) remainingBytes / currentSpeedBytes else 0L

                    val currentPercent = if (totalExpectedBytes > 0) {
                        (totalBytesProcessed.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        (completedFiles.toFloat() / totalFilesCount.toFloat()).coerceIn(0f, 1f)
                    }

                    _progressState.value = _progressState.value.copy(
                        completedFiles = completedFiles,
                        processedBytes = totalBytesProcessed,
                        progressPercent = currentPercent,
                        currentSpeed = formatSpeed(currentSpeedBytes),
                        timeRemaining = formatTimeRemaining(timeRemSec, currentSpeedBytes, remainingBytes)
                    )

                    onProgressNotificationUpdate?.invoke(
                        (currentPercent * 100).toInt(),
                        "$completedFiles of $totalFilesCount files (${fileItem.name})",
                        isPaused
                    )
                }
            }

            if (isCancelled) {
                deletePartialOutputsSafely(createdPartialDocs)
                throw IllegalStateException("Backup cancelled by user")
            }

            val artifactUrisJson = com.example.cloud.BackupManifestGenerator.serializeArtifactUris(
                createdPartialDocs.mapNotNull { it.first?.uri?.toString() }
            )

            val record = BackupRecord(
                name = backupName,
                timestamp = timestamp,
                sizeBytes = totalBytesProcessed,
                fileCount = completedFiles,
                status = "Completed",
                destinationType = "Local",
                destinationUri = targetFolder.uri.toString(),
                isEncrypted = isEncrypt,
                isCompressed = isCompress,
                errorMessage = null,
                artifactUris = artifactUrisJson
            )

            val recordId = backupDao.insertBackupRecord(record)
            backupDao.insertDestination(
                com.example.data.entity.BackupDestination(
                    backupRecordId = recordId,
                    cloudAccountId = null,
                    destinationType = com.example.data.entity.BackupDestination.TYPE_LOCAL,
                    state = com.example.data.entity.BackupDestination.STATE_COMPLETED,
                    bytesUploaded = totalBytesProcessed,
                    remotePath = targetFolder.uri.toString(),
                    lastError = null,
                    updatedAt = timestamp
                )
            )
            if (savedHashes.isNotEmpty()) {
                val hashesWithId = savedHashes.map { it.copy(backupRecordId = recordId) }
                backupDao.insertFileHashes(hashesWithId)
            }
            if (savedSmartEntries.isNotEmpty()) {
                backupDao.upsertSmartBackupEntries(savedSmartEntries)
            }

            val finalRecord = record.copy(id = recordId)

            _progressState.value = _progressState.value.copy(
                isRunning = false,
                isFinished = true,
                isError = false,
                progressPercent = 1.0f,
                completedFiles = completedFiles,
                processedBytes = totalBytesProcessed,
                currentSpeed = "0 KB/s",
                timeRemaining = "Finished",
                lastRecord = finalRecord
            )

            return@withContext Result.success(finalRecord)

        } catch (e: Exception) {
            deletePartialOutputsSafely(createdPartialDocs)

            val isCancelledError = isCancelled || e.message?.contains("cancelled", ignoreCase = true) == true
            val failedRecord = BackupRecord(
                name = backupName,
                timestamp = timestamp,
                sizeBytes = totalBytesProcessed,
                fileCount = completedFiles,
                status = "Failed",
                destinationType = "Local",
                destinationUri = targetFolder.uri.toString(),
                isEncrypted = isEncrypt,
                isCompressed = isCompress,
                errorMessage = if (isCancelledError) "Cancelled by user" else (e.localizedMessage ?: "Unknown backup error")
            )
            backupDao.insertBackupRecord(failedRecord)

            _progressState.value = _progressState.value.copy(
                isRunning = false,
                isFinished = true,
                isError = true,
                errorMessage = if (isCancelledError) "Backup cancelled" else (e.localizedMessage ?: "Error during backup execution"),
                lastRecord = failedRecord
            )
            return@withContext Result.failure(e)
        } finally {
            clearInMemoryPassword()
        }
    }

    private fun deletePartialOutputsSafely(createdOutputs: List<Pair<DocumentFile?, File?>>) {
        for ((destDoc, localFile) in createdOutputs) {
            try {
                destDoc?.delete()
            } catch (_: Exception) {}
            try {
                if (localFile?.exists() == true) {
                    localFile.delete()
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Resolves a ZIP entry path safely inside [baseDir] and throws [SecurityException] if it attempts
     * directory traversal (zip-slip).
     */
    fun resolveSafeZipDestination(baseDir: File, entryName: String): File {
        if (entryName.contains('\u0000')) {
            throw SecurityException("Zip entry contains illegal null byte: $entryName")
        }
        val normalizedBase = baseDir.canonicalFile
        val canonicalTargetDir = normalizedBase.path
        val destinationFile = File(normalizedBase, entryName).canonicalFile
        val expectedPrefix = if (canonicalTargetDir.endsWith(File.separator)) {
            canonicalTargetDir
        } else {
            canonicalTargetDir + File.separator
        }
        if (destinationFile.path != canonicalTargetDir && !destinationFile.path.startsWith(expectedPrefix)) {
            throw SecurityException("Zip entry attempted directory traversal (zip-slip): $entryName")
        }
        return destinationFile
    }

    suspend fun executeRestore(
        backupRecord: BackupRecord,
        password: String = "",
        customRestoreDir: File? = null,
        customRestoreTreeUri: String? = null,
        conflictResolution: ConflictResolution = ConflictResolution.KEEP_BOTH,
        onProgress: ((completedFiles: Int, totalFiles: Int, currentFile: String) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        _restoreProgressState.value = RestoreProgressInfo(
            isRestoring = true,
            completedFiles = 0,
            totalFiles = backupRecord.fileCount.coerceAtLeast(1),
            currentFileName = "Preparing archive..."
        )
        try {
            val treeUri = Uri.parse(backupRecord.destinationUri)
            val docDir = if (treeUri.scheme == "content") {
                try {
                    DocumentFile.fromTreeUri(context, treeUri)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            } ?: DocumentFile.fromFile(File(treeUri.path ?: ""))

            val files = docDir.listFiles()
            val targetBackupFile = files.find { it.name?.startsWith(backupRecord.name) == true }
                ?: files.firstOrNull()
                ?: throw IllegalStateException("Backup archive file not found at destination")

            val rawInStream = context.contentResolver.openInputStream(targetBackupFile.uri)
                ?: throw IllegalStateException("Cannot read backup archive")

            val safTargetRoot: DocumentFile? = if (!customRestoreTreeUri.isNullOrBlank()) {
                DocumentFile.fromTreeUri(context, Uri.parse(customRestoreTreeUri))
            } else null

            val baseDir: File = customRestoreDir ?: resolveDefaultRestoreDirectory(backupRecord.name)
            if (safTargetRoot == null && !baseDir.exists()) {
                baseDir.mkdirs()
            }

            var restoredCount = 0
            val totalExpectedFiles = backupRecord.fileCount.coerceAtLeast(1)

            rawInStream.use { rawIn ->
                val decryptedStream = if (backupRecord.isEncrypted) {
                    unwrapAesDecryption(rawIn, password)
                } else {
                    rawIn
                }

                if (backupRecord.isCompressed) {
                    ZipInputStream(decryptedStream).use { zipIn ->
                        var entry = zipIn.nextEntry
                        while (entry != null) {
                            // 1. Always enforce ZIP-SLIP rejection first
                            val destinationFile = resolveSafeZipDestination(baseDir, entry.name)

                            if (safTargetRoot != null) {
                                // Restore directly to SAF DocumentTree
                                if (!entry.isDirectory) {
                                    restoredCount += writeZipEntryToSafTree(
                                        root = safTargetRoot,
                                        entryPath = entry.name,
                                        zipIn = zipIn,
                                        conflictResolution = conflictResolution
                                    )
                                }
                            } else {
                                if (entry.isDirectory) {
                                    destinationFile.mkdirs()
                                } else {
                                    destinationFile.parentFile?.mkdirs()
                                    val fileToWrite = resolveConflict(destinationFile, baseDir, conflictResolution)
                                    if (fileToWrite != null) {
                                        fileToWrite.outputStream().use { out ->
                                            zipIn.copyTo(out)
                                        }
                                        restoredCount++
                                    }
                                }
                            }

                            _restoreProgressState.value = RestoreProgressInfo(
                                isRestoring = true,
                                completedFiles = restoredCount,
                                totalFiles = totalExpectedFiles,
                                currentFileName = entry.name
                            )
                            onProgress?.invoke(restoredCount, totalExpectedFiles, entry.name)

                            zipIn.closeEntry()
                            entry = zipIn.nextEntry
                        }

                        // If encrypted and 0 entries found, drain underlying decrypting stream so GCM tag check executes
                        if (backupRecord.isEncrypted && restoredCount == 0) {
                            val drainBuffer = ByteArray(4096)
                            while (decryptedStream.read(drainBuffer) != -1) {
                                // Drain to reach EOF and verify GCM tag
                            }
                        }
                    }
                } else {
                    val rawName = targetBackupFile.name?.removeSuffix(".enc") ?: "restored_file"
                    val destinationFile = resolveSafeZipDestination(baseDir, rawName)

                    if (safTargetRoot != null) {
                        restoredCount += writeStreamToSafTree(
                            root = safTargetRoot,
                            entryPath = rawName,
                            input = decryptedStream,
                            conflictResolution = conflictResolution
                        )
                    } else {
                        destinationFile.parentFile?.mkdirs()
                        val fileToWrite = resolveConflict(destinationFile, baseDir, conflictResolution)
                        if (fileToWrite != null) {
                            fileToWrite.outputStream().use { out ->
                                decryptedStream.copyTo(out)
                            }
                            restoredCount++
                        }
                    }
                    _restoreProgressState.value = RestoreProgressInfo(
                        isRestoring = true,
                        completedFiles = restoredCount,
                        totalFiles = 1,
                        currentFileName = rawName
                    )
                    onProgress?.invoke(restoredCount, 1, rawName)
                }
            }

            Result.success(restoredCount)
        } catch (e: Exception) {
            if (isGcmAuthFailure(e)) {
                Result.failure(IllegalArgumentException("Incorrect master password. Decryption failed."))
            } else {
                Result.failure(e)
            }
        } finally {
            _restoreProgressState.value = RestoreProgressInfo(isRestoring = false)
        }
    }

    private fun resolveDefaultRestoreDirectory(backupName: String): File {
        val publicDownload = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val candidateDownload = if (publicDownload != null) {
            File(publicDownload, "StorageBackupRestored/$backupName")
        } else null

        if (candidateDownload != null && (candidateDownload.exists() || candidateDownload.mkdirs()) && candidateDownload.canWrite()) {
            return candidateDownload
        }

        val publicDocs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val candidateDocs = if (publicDocs != null) {
            File(publicDocs, "StorageBackupRestored/$backupName")
        } else null

        if (candidateDocs != null && (candidateDocs.exists() || candidateDocs.mkdirs()) && candidateDocs.canWrite()) {
            return candidateDocs
        }

        val appDocs = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            ?: context.getExternalFilesDir(null)
            ?: context.filesDir
        return File(appDocs, "Restored_$backupName").apply { mkdirs() }
    }

    private fun writeZipEntryToSafTree(
        root: DocumentFile,
        entryPath: String,
        zipIn: ZipInputStream,
        conflictResolution: ConflictResolution
    ): Int {
        return writeStreamToSafTree(root, entryPath, zipIn, conflictResolution)
    }

    private fun writeStreamToSafTree(
        root: DocumentFile,
        entryPath: String,
        input: InputStream,
        conflictResolution: ConflictResolution
    ): Int {
        val segments = entryPath.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." }
        if (segments.isEmpty()) return 0

        var currentDir = root
        for (i in 0 until segments.size - 1) {
            val dirName = segments[i]
            val existingDir = currentDir.findFile(dirName)
            currentDir = if (existingDir != null && existingDir.isDirectory) {
                existingDir
            } else {
                currentDir.createDirectory(dirName)
                    ?: throw IllegalStateException("Cannot create restore directory: $dirName")
            }
        }

        val originalName = segments.last()
        val existingFile = currentDir.findFile(originalName)
        val targetName: String = if (existingFile != null) {
            when (conflictResolution) {
                ConflictResolution.SKIP -> return 0
                ConflictResolution.REPLACE -> {
                    existingFile.delete()
                    originalName
                }
                ConflictResolution.KEEP_BOTH -> {
                    val base = originalName.substringBeforeLast('.')
                    val ext = if (originalName.contains('.')) ".${originalName.substringAfterLast('.')}" else ""
                    var counter = 1
                    var candidate = "$base ($counter)$ext"
                    while (currentDir.findFile(candidate) != null) {
                        counter++
                        candidate = "$base ($counter)$ext"
                    }
                    candidate
                }
            }
        } else {
            originalName
        }

        val targetDoc = currentDir.createFile("application/octet-stream", targetName)
            ?: throw IllegalStateException("Cannot create restored file: $targetName")

        val outStream = context.contentResolver.openOutputStream(targetDoc.uri)
            ?: throw IllegalStateException("Cannot open output stream for restored file: $targetName")

        outStream.use { out ->
            val buffer = ByteArray(32768)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                out.write(buffer, 0, read)
            }
            out.flush()
        }
        return 1
    }

    private fun isGcmAuthFailure(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            if (current is AEADBadTagException ||
                current is BadPaddingException ||
                current.message?.contains("Tag mismatch", ignoreCase = true) == true ||
                current.message?.contains("mac check in GCM failed", ignoreCase = true) == true ||
                current.message?.contains("AEADBadTagException", ignoreCase = true) == true
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun resolveConflict(
        destinationFile: File,
        baseDir: File,
        resolution: ConflictResolution
    ): File? {
        if (!destinationFile.exists()) return destinationFile

        return when (resolution) {
            ConflictResolution.SKIP -> null
            ConflictResolution.REPLACE -> {
                destinationFile.delete()
                destinationFile
            }
            ConflictResolution.KEEP_BOTH -> {
                val parent = destinationFile.parentFile ?: baseDir
                val baseName = destinationFile.nameWithoutExtension
                val ext = if (destinationFile.extension.isNotBlank()) ".${destinationFile.extension}" else ""
                var counter = 1
                var candidate = File(parent, "$baseName ($counter)$ext")
                while (candidate.exists()) {
                    counter++
                    candidate = File(parent, "$baseName ($counter)$ext")
                }
                candidate
            }
        }
    }

    private fun buildSafeZipPath(fileItem: FileItem, usedPaths: MutableSet<String>): String {
        val rawPath = fileItem.relativePath.ifBlank {
            "${fileItem.type}/${fileItem.name}"
        }
        val normalized = rawPath.replace('\\', '/').trimStart('/')

        if (normalized !in usedPaths) {
            usedPaths.add(normalized)
            return normalized
        }

        val dir = normalized.substringBeforeLast('/', "")
        val fullName = normalized.substringAfterLast('/')
        val base = fullName.substringBeforeLast('.')
        val ext = if (fullName.contains('.')) ".${fullName.substringAfterLast('.')}" else ""
        val dirPrefix = if (dir.isNotEmpty()) "$dir/" else ""

        var counter = 1
        var candidate = "$dirPrefix$base ($counter)$ext"
        while (candidate in usedPaths) {
            counter++
            candidate = "$dirPrefix$base ($counter)$ext"
        }
        usedPaths.add(candidate)
        return candidate
    }

    private fun openFileInputStream(fileItem: FileItem): InputStream? {
        return try {
            if (fileItem.uriString.isNotBlank() && fileItem.uriString.startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(fileItem.uriString))
            } else if (fileItem.path.isNotBlank()) {
                File(fileItem.path).inputStream()
            } else null
        } catch (_: Exception) {
            null
        }
    }

    // --- STREAMING SHA-256 HASH COMPUTATION ---
    fun computeStreamSha256(inputStream: InputStream, bufferSize: Int = 32768): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(bufferSize)
        var read: Int
        while (inputStream.read(buffer).also { read = it } != -1) {
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // --- AES-256 GCM PBKDF2 STREAMING ENCRYPTION HELPERS ---
    fun wrapWithAesEncryption(outputStream: OutputStream, password: String): OutputStream {
        val salt = ByteArray(16).apply { SecureRandom().nextBytes(this) }
        val iv = ByteArray(12).apply { SecureRandom().nextBytes(this) }

        outputStream.write(salt)
        outputStream.write(iv)

        val keySpec = PBEKeySpec(password.toCharArray(), salt, 65536, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val secretKey = SecretKeySpec(factory.generateSecret(keySpec).encoded, "AES")

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))

        return CipherOutputStream(outputStream, cipher)
    }

    fun unwrapAesDecryption(inputStream: InputStream, password: String): InputStream {
        val salt = ByteArray(16)
        val iv = ByteArray(12)

        val readSalt = readFully(inputStream, salt)
        val readIv = readFully(inputStream, iv)
        if (readSalt != 16 || readIv != 12) {
            throw IllegalArgumentException("Invalid encrypted backup header")
        }

        val keySpec = PBEKeySpec(password.toCharArray(), salt, 65536, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val secretKey = SecretKeySpec(factory.generateSecret(keySpec).encoded, "AES")

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))

        return GcmDecryptingInputStream(inputStream, cipher)
    }

    private fun readFully(inputStream: InputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val read = inputStream.read(dest, total, dest.size - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024L * 1024L -> "%.1f MB/s".format(bytesPerSec.toDouble() / (1024 * 1024))
            bytesPerSec >= 1024L -> "%.1f KB/s".format(bytesPerSec.toDouble() / 1024)
            else -> "$bytesPerSec B/s"
        }
    }

    private fun formatTimeRemaining(seconds: Long, speedBytes: Long, remainingBytes: Long): String {
        if (remainingBytes <= 0) return "Finishing..."
        if (speedBytes <= 1024L || seconds <= 0) return "--"
        return when {
            seconds >= 3600 -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
            seconds >= 60 -> "${seconds / 60}m ${seconds % 60}s"
            else -> "${seconds}s"
        }
    }
}

/**
 * Streaming AES/GCM decryptor that never suppresses [AEADBadTagException] on wrong passwords.
 */
class GcmDecryptingInputStream(
    private val rawIn: InputStream,
    private val cipher: Cipher,
    chunkSize: Int = 32768
) : InputStream() {

    private val encryptedBuffer = ByteArray(chunkSize)
    private var decryptedBuffer: ByteArray = ByteArray(0)
    private var decryptedOffset = 0
    private var decryptedLength = 0
    private var eofReached = false

    override fun read(): Int {
        val oneByte = ByteArray(1)
        val n = read(oneByte, 0, 1)
        return if (n == -1) -1 else oneByte[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (decryptedOffset >= decryptedLength) {
            if (eofReached) return -1
            if (!refillBuffer()) return -1
        }
        val available = decryptedLength - decryptedOffset
        val toCopy = minOf(len, available)
        System.arraycopy(decryptedBuffer, decryptedOffset, b, off, toCopy)
        decryptedOffset += toCopy
        return toCopy
    }

    private fun refillBuffer(): Boolean {
        val bytesRead = rawIn.read(encryptedBuffer)
        if (bytesRead == -1) {
            eofReached = true
            val finalBytes = try {
                cipher.doFinal()
            } catch (e: AEADBadTagException) {
                throw IOException("GCM authentication tag verification failed", e)
            } catch (e: BadPaddingException) {
                throw IOException("Decryption failed due to invalid key or corrupted data", e)
            }
            if (finalBytes != null && finalBytes.isNotEmpty()) {
                decryptedBuffer = finalBytes
                decryptedOffset = 0
                decryptedLength = finalBytes.size
                return true
            }
            return false
        }

        val updated = cipher.update(encryptedBuffer, 0, bytesRead)
        if (updated != null && updated.isNotEmpty()) {
            decryptedBuffer = updated
            decryptedOffset = 0
            decryptedLength = updated.size
            return true
        }
        // GCM buffers the last 16 tag bytes internally until EOF or subsequent chunks
        return refillBuffer()
    }

    override fun close() {
        rawIn.close()
    }
}

class MovingAverageSpeed(private val windowDurationMs: Long = 4000L) {
    private val samples = ArrayDeque<Pair<Long, Long>>() // timestampMs, totalBytes

    fun record(timestampMs: Long, totalBytes: Long) {
        samples.addLast(Pair(timestampMs, totalBytes))
        while (samples.size > 1 && timestampMs - samples.first().first > windowDurationMs) {
            samples.removeFirst()
        }
    }

    fun getSpeedBytesPerSec(): Long {
        if (samples.size < 2) return 0L
        val oldest = samples.first()
        val newest = samples.last()
        val durationMs = newest.first - oldest.first
        if (durationMs <= 200) return 0L
        val bytes = newest.second - oldest.second
        return (bytes.toDouble() / (durationMs.toDouble() / 1000.0)).toLong().coerceAtLeast(0L)
    }
}
