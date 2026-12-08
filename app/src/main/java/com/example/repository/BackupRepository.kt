package com.example.repository

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.dao.BackupDao
import com.example.data.entity.BackedUpFileHash
import com.example.data.entity.BackupRecord
import com.example.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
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
    val errorMessage: String? = null
)

class BackupRepository(
    private val context: Context,
    private val backupDao: BackupDao
) {

    private val _progressState = MutableStateFlow(BackupProgressInfo())
    val progressState = _progressState.asStateFlow()

    @Volatile
    private var isCancelled = false
    @Volatile
    private var isPaused = false

    fun getAllRecords(): Flow<List<BackupRecord>> = backupDao.getAllBackupRecords()

    fun getRecordsByDestination(type: String): Flow<List<BackupRecord>> =
        backupDao.getBackupRecordsByDestination(type)

    suspend fun deleteRecord(id: Long) = withContext(Dispatchers.IO) {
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

    suspend fun executeBackup(
        sourceFiles: List<FileItem>,
        destinationTreeUriString: String,
        isCompress: Boolean,
        isEncrypt: Boolean,
        password: String,
        skipDuplicates: Boolean,
        backupNamePrefix: String = "Backup"
    ): Result<BackupRecord> = withContext(Dispatchers.IO) {
        isCancelled = false
        isPaused = false

        if (sourceFiles.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No files selected for backup"))
        }

        val totalFilesCount = sourceFiles.size
        _progressState.value = BackupProgressInfo(
            isRunning = true,
            totalFiles = totalFilesCount,
            progressPercent = 0f
        )

        val timestamp = System.currentTimeMillis()
        val timeString = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date(timestamp))
        val backupName = "${backupNamePrefix}_$timeString"

        // 1. Resolve destination directory
        val destDirFile: DocumentFile? = if (destinationTreeUriString.isNotBlank()) {
            try {
                val treeUri = Uri.parse(destinationTreeUriString)
                DocumentFile.fromTreeUri(context, treeUri)
            } catch (e: Exception) {
                null
            }
        } else null

        // If treeUri not set or inaccessible, fallback to external files dir or internal backup folder
        val targetFolder = destDirFile ?: run {
            val fallback = File(context.getExternalFilesDir(null) ?: context.filesDir, "Backups")
            if (!fallback.exists()) fallback.mkdirs()
            DocumentFile.fromFile(fallback)
        }

        var totalBytesProcessed = 0L
        var completedFiles = 0
        val startTime = System.currentTimeMillis()
        val savedHashes = mutableListOf<BackedUpFileHash>()

        try {
            if (isCompress) {
                // Zip backup
                val zipFileName = if (isEncrypt) "$backupName.enc" else "$backupName.zip"
                val destDoc = targetFolder.createFile("application/octet-stream", zipFileName)
                    ?: throw IllegalStateException("Could not create destination file: $zipFileName")

                val rawOut: OutputStream = context.contentResolver.openOutputStream(destDoc.uri)
                    ?: throw IllegalStateException("Could not open destination output stream")

                val finalOut = if (isEncrypt) {
                    wrapWithAesEncryption(rawOut, password)
                } else {
                    rawOut
                }

                ZipOutputStream(finalOut).use { zipOut ->
                    for (fileItem in sourceFiles) {
                        while (isPaused && !isCancelled) {
                            kotlinx.coroutines.delay(200)
                        }
                        if (isCancelled) break

                        _progressState.value = _progressState.value.copy(
                            currentFileName = fileItem.name,
                            completedFiles = completedFiles,
                            progressPercent = (completedFiles.toFloat() / totalFilesCount.toFloat())
                        )

                        val inputStream = openFileInputStream(fileItem)
                        if (inputStream != null) {
                            inputStream.use { input ->
                                // Calculate hash if duplicate check enabled
                                val fileBytes = input.readBytes()
                                val hash = computeSha256(fileBytes)

                                if (skipDuplicates && backupDao.isFileHashExists(hash)) {
                                    // Skip duplicate
                                    completedFiles++
                                    return@use
                                }

                                val entry = ZipEntry(fileItem.name)
                                zipOut.putNextEntry(entry)
                                zipOut.write(fileBytes)
                                zipOut.closeEntry()

                                totalBytesProcessed += fileBytes.size
                                savedHashes.add(BackedUpFileHash(hash = hash, backupRecordId = 0, filePath = fileItem.path))
                            }
                        }

                        completedFiles++
                        val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000).coerceAtLeast(1)
                        val speedBytesPerSec = totalBytesProcessed / elapsedSec
                        val speedText = formatSpeed(speedBytesPerSec)
                        val remainingFiles = totalFilesCount - completedFiles
                        val timeRemaining = if (speedBytesPerSec > 0 && remainingFiles > 0) {
                            "${(remainingFiles * 2)}s"
                        } else "Finishing..."

                        _progressState.value = _progressState.value.copy(
                            completedFiles = completedFiles,
                            progressPercent = (completedFiles.toFloat() / totalFilesCount.toFloat()),
                            currentSpeed = speedText,
                            timeRemaining = timeRemaining
                        )
                    }
                }
            } else {
                // Copy individual files
                for (fileItem in sourceFiles) {
                    while (isPaused && !isCancelled) {
                        kotlinx.coroutines.delay(200)
                    }
                    if (isCancelled) break

                    _progressState.value = _progressState.value.copy(
                        currentFileName = fileItem.name,
                        completedFiles = completedFiles,
                        progressPercent = (completedFiles.toFloat() / totalFilesCount.toFloat())
                    )

                    val destName = if (isEncrypt) "${fileItem.name}.enc" else fileItem.name
                    val destDoc = targetFolder.createFile(fileItem.mimeType, destName)
                    if (destDoc != null) {
                        val inStream = openFileInputStream(fileItem)
                        val outStream = context.contentResolver.openOutputStream(destDoc.uri)

                        if (inStream != null && outStream != null) {
                            val finalOut = if (isEncrypt) wrapWithAesEncryption(outStream, password) else outStream
                            inStream.use { input ->
                                finalOut.use { output ->
                                    val buffer = ByteArray(8192)
                                    var read: Int
                                    while (input.read(buffer).also { read = it } != -1) {
                                        output.write(buffer, 0, read)
                                        totalBytesProcessed += read
                                    }
                                    output.flush()
                                }
                            }
                        }
                    }

                    completedFiles++
                    val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000).coerceAtLeast(1)
                    val speedBytesPerSec = totalBytesProcessed / elapsedSec

                    _progressState.value = _progressState.value.copy(
                        completedFiles = completedFiles,
                        progressPercent = (completedFiles.toFloat() / totalFilesCount.toFloat()),
                        currentSpeed = formatSpeed(speedBytesPerSec)
                    )
                }
            }

            val record = BackupRecord(
                name = backupName,
                timestamp = timestamp,
                sizeBytes = totalBytesProcessed,
                fileCount = completedFiles,
                status = if (isCancelled) "Failed" else "Completed",
                destinationType = "Local",
                destinationUri = targetFolder.uri.toString(),
                isEncrypted = isEncrypt,
                isCompressed = isCompress,
                errorMessage = if (isCancelled) "Cancelled by user" else null
            )

            val recordId = backupDao.insertBackupRecord(record)
            if (savedHashes.isNotEmpty()) {
                val hashesWithId = savedHashes.map { it.copy(backupRecordId = recordId) }
                backupDao.insertFileHashes(hashesWithId)
            }

            _progressState.value = _progressState.value.copy(
                isRunning = false,
                isFinished = true,
                isError = isCancelled,
                progressPercent = 1.0f,
                errorMessage = if (isCancelled) "Backup cancelled" else null
            )

            return@withContext Result.success(record.copy(id = recordId))

        } catch (e: Exception) {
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
                errorMessage = e.localizedMessage ?: "Unknown backup error"
            )
            backupDao.insertBackupRecord(failedRecord)

            _progressState.value = _progressState.value.copy(
                isRunning = false,
                isFinished = true,
                isError = true,
                errorMessage = e.localizedMessage ?: "Error during backup execution"
            )
            return@withContext Result.failure(e)
        }
    }

    suspend fun executeRestore(
        backupRecord: BackupRecord,
        password: String = ""
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val restoreFolder = File(
                context.getExternalFilesDir(null) ?: context.filesDir,
                "Restored_${backupRecord.name}"
            )
            if (!restoreFolder.exists()) restoreFolder.mkdirs()

            var restoredCount = 0
            val treeUri = Uri.parse(backupRecord.destinationUri)
            val docDir = DocumentFile.fromTreeUri(context, treeUri)
                ?: DocumentFile.fromFile(File(treeUri.path ?: ""))

            val files = docDir.listFiles()
            val targetBackupFile = files.find { it.name?.startsWith(backupRecord.name) == true }
                ?: files.firstOrNull()

            if (targetBackupFile != null) {
                val inStream = context.contentResolver.openInputStream(targetBackupFile.uri)
                    ?: throw IllegalStateException("Cannot read backup archive")

                val decryptedStream = if (backupRecord.isEncrypted) {
                    unwrapAesDecryption(inStream, password)
                } else inStream

                if (backupRecord.isCompressed) {
                    ZipInputStream(decryptedStream).use { zipIn ->
                        var entry = zipIn.nextEntry
                        while (entry != null) {
                            val outFile = File(restoreFolder, entry.name)
                            outFile.outputStream().use { out ->
                                zipIn.copyTo(out)
                            }
                            restoredCount++
                            zipIn.closeEntry()
                            entry = zipIn.nextEntry
                        }
                    }
                } else {
                    val outFile = File(restoreFolder, targetBackupFile.name?.removeSuffix(".enc") ?: "restored_file")
                    outFile.outputStream().use { out ->
                        decryptedStream.copyTo(out)
                    }
                    restoredCount++
                }
            }

            Result.success(restoredCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun openFileInputStream(fileItem: FileItem): InputStream? {
        return try {
            if (fileItem.uriString.isNotBlank() && fileItem.uriString.startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(fileItem.uriString))
            } else if (fileItem.path.isNotBlank()) {
                File(fileItem.path).inputStream()
            } else null
        } catch (e: Exception) {
            null
        }
    }

    // --- AES-256 GCM PBKDF2 ENCRYPTION HELPERS ---
    private fun wrapWithAesEncryption(outputStream: OutputStream, password: String): OutputStream {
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

    private fun unwrapAesDecryption(inputStream: InputStream, password: String): InputStream {
        val salt = ByteArray(16)
        val iv = ByteArray(12)

        val readSalt = inputStream.read(salt)
        val readIv = inputStream.read(iv)
        if (readSalt != 16 || readIv != 12) {
            throw IllegalArgumentException("Invalid encrypted backup header")
        }

        val keySpec = PBEKeySpec(password.toCharArray(), salt, 65536, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val secretKey = SecretKeySpec(factory.generateSecret(keySpec).encoded, "AES")

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))

        return CipherInputStream(inputStream, cipher)
    }

    private fun computeSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024L * 1024L -> "%.1f MB/s".format(bytesPerSec.toDouble() / (1024 * 1024))
            bytesPerSec >= 1024L -> "%.1f KB/s".format(bytesPerSec.toDouble() / 1024)
            else -> "$bytesPerSec B/s"
        }
    }

    /*
     * GOOGLE DRIVE CLOUD HOOK NOTE:
     * To activate direct Google Drive Cloud backup:
     * 1. Register OAuth 2.0 Client ID in Google Cloud Console with this app's SHA-1 and package name.
     * 2. Add Google Sign-In & Google Drive API client dependencies.
     * 3. Authenticate user with Scope: DRIVE_FILE and upload file stream using Drive.Files.create().
     */
}
