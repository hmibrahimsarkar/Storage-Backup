package com.example.cloud

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Local-private-directory CloudProvider used strictly for unit tests and debug builds.
 * Not listed in release builds (debugOnly = true in CloudProviderRegistry).
 */
class FakeCloudProvider(
    private val context: Context,
    private val rootDir: File = File(context.filesDir, "fake_cloud_storage"),
    private val quotaLimitBytes: Long = DEFAULT_QUOTA_BYTES
) : CloudProvider {

    companion object {
        const val PROVIDER_ID = "fake_local_cloud"
        const val DEFAULT_QUOTA_BYTES = 500L * 1024L * 1024L // 500 MB test sandbox quota

        fun descriptor(): CloudProviderDescriptor = CloudProviderDescriptor(
            id = PROVIDER_ID,
            displayName = "Sandbox Cloud (Debug)",
            description = "Private app-folder cloud simulator for debug & automated tests",
            authType = CloudAuthType.CREDENTIALS,
            debugOnly = true,
            create = { ctx -> FakeCloudProvider(ctx) }
        )
    }

    override val id: String = PROVIDER_ID
    override val displayName: String = "Sandbox Cloud (Debug)"
    override val capabilities: CloudCapabilities = CloudCapabilities(
        supportsResumableUpload = true,
        supportsQuota = true,
        supportsChecksum = true,
        maxFileSizeBytes = 100L * 1024L * 1024L,
        authType = CloudAuthType.CREDENTIALS
    )

    @Volatile
    private var connectedConfig: CloudConnectionConfig? = null

    private fun ensureConnected(): CloudError? {
        return if (connectedConfig == null) {
            CloudError.AuthExpired("Sandbox cloud provider is not connected.")
        } else null
    }

    private fun resolveSafeRemoteFile(remotePath: String): File {
        val clean = remotePath.replace('\\', '/').trimStart('/')
        if (clean.contains('\u0000')) {
            throw SecurityException("Illegal null byte in remote path")
        }
        val baseCanonical = rootDir.canonicalFile
        val target = if (clean.isBlank()) baseCanonical else File(baseCanonical, clean).canonicalFile
        val basePrefix = if (baseCanonical.path.endsWith(File.separator)) {
            baseCanonical.path
        } else {
            baseCanonical.path + File.separator
        }
        if (target.path != baseCanonical.path && !target.path.startsWith(basePrefix)) {
            throw SecurityException("Invalid remote path traversal: $remotePath")
        }
        return target
    }

    private fun computeDirectoryUsage(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { computeDirectoryUsage(it) } ?: 0L
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(32768)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun openUriInputStream(uri: Uri): InputStream? {
        return if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            File(uri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }
    }

    private fun openUriOutputStream(uri: Uri): OutputStream? {
        return if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val outFile = File(uri.path!!)
            outFile.parentFile?.mkdirs()
            outFile.outputStream()
        } else {
            context.contentResolver.openOutputStream(uri)
        }
    }

    override suspend fun connect(config: CloudConnectionConfig): CloudResult<CloudAccountInfo> =
        withContext(Dispatchers.IO) {
            try {
                val forceInvalid = config.credentials["simulate_auth_failure"] == "true"
                if (forceInvalid) {
                    return@withContext CloudResult.Failure(
                        CloudError.AuthExpired("Simulated authentication failure.")
                    )
                }
                if (!rootDir.exists()) rootDir.mkdirs()
                connectedConfig = config
                getAccountInfo()
            } catch (t: Throwable) {
                CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
            }
        }

    override suspend fun disconnect(): CloudResult<Unit> = withContext(Dispatchers.IO) {
        connectedConfig = null
        CloudResult.Success(Unit)
    }

    override suspend fun testConnection(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
        getAccountInfo()
    }

    override suspend fun getAccountInfo(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
        try {
            if (!rootDir.exists()) rootDir.mkdirs()
            val used = computeDirectoryUsage(rootDir)
            CloudResult.Success(
                CloudAccountInfo(
                    accountName = "Sandbox Cloud",
                    accountDetail = connectedConfig?.remoteBasePath?.ifBlank { "Private App Sandbox" }
                        ?: "Private App Sandbox",
                    quotaUsedBytes = used,
                    quotaTotalBytes = quotaLimitBytes
                )
            )
        } catch (t: Throwable) {
            CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
        }
    }

    override suspend fun ensureFolder(path: String): CloudResult<CloudRemoteItem> =
        withContext(Dispatchers.IO) {
            ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
            try {
                val target = resolveSafeRemoteFile(path)
                if (!target.exists() && !target.mkdirs()) {
                    return@withContext CloudResult.Failure(
                        CloudError.PermissionDenied("Unable to create remote folder: $path")
                    )
                }
                CloudResult.Success(
                    CloudRemoteItem(
                        remoteId = target.relativeTo(rootDir.canonicalFile).path,
                        name = target.name.ifBlank { "/" },
                        remotePath = path.trimStart('/'),
                        isFolder = true,
                        sizeBytes = 0L,
                        modifiedAtMillis = target.lastModified()
                    )
                )
            } catch (t: Throwable) {
                CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
            }
        }

    override suspend fun list(path: String): CloudResult<List<CloudRemoteItem>> =
        withContext(Dispatchers.IO) {
            ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
            try {
                val dir = resolveSafeRemoteFile(path)
                if (!dir.exists()) {
                    return@withContext CloudResult.Failure(CloudError.NotFound("Remote folder not found: $path"))
                }
                val baseCanonical = rootDir.canonicalFile
                val items = dir.listFiles().orEmpty().map { f ->
                    val rel = f.canonicalFile.relativeTo(baseCanonical).path.replace(File.separatorChar, '/')
                    CloudRemoteItem(
                        remoteId = rel,
                        name = f.name,
                        remotePath = rel,
                        isFolder = f.isDirectory,
                        sizeBytes = if (f.isFile) f.length() else 0L,
                        modifiedAtMillis = f.lastModified(),
                        checksumSha256 = if (f.isFile) computeSha256(f) else null
                    )
                }.sortedBy { it.name.lowercase() }
                CloudResult.Success(items)
            } catch (t: Throwable) {
                CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
            }
        }

    override suspend fun upload(
        localUri: Uri,
        remotePath: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<CloudUploadResult> = withContext(Dispatchers.IO) {
        ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
        try {
            val destFile = resolveSafeRemoteFile(remotePath)
            destFile.parentFile?.mkdirs()

            val inStream = openUriInputStream(localUri)
                ?: return@withContext CloudResult.Failure(
                    CloudError.NotFound("Cannot open local file for upload: $localUri")
                )

            val totalSize = if (localUri.scheme == "file" && !localUri.path.isNullOrBlank()) {
                File(localUri.path!!).length()
            } else -1L

            if (totalSize > capabilities.maxFileSizeBytes) {
                inStream.close()
                return@withContext CloudResult.Failure(
                    CloudError.FileTooLarge(
                        totalSize,
                        capabilities.maxFileSizeBytes,
                        "File size ($totalSize bytes) exceeds max allowed (${capabilities.maxFileSizeBytes} bytes)."
                    )
                )
            }

            val currentUsed = computeDirectoryUsage(rootDir)
            if (totalSize > 0 && currentUsed + totalSize > quotaLimitBytes) {
                inStream.close()
                return@withContext CloudResult.Failure(
                    CloudError.QuotaExceeded("Sandbox cloud quota exceeded.")
                )
            }

            val partFile = File(destFile.parentFile, "${destFile.name}.part")
            val resumedFrom = if (partFile.exists()) partFile.length() else 0L

            var transferred = 0L
            inStream.use { input ->
                if (resumedFrom > 0L) {
                    var toSkip = resumedFrom
                    while (toSkip > 0L) {
                        val skipped = input.skip(toSkip)
                        if (skipped <= 0L) break
                        toSkip -= skipped
                    }
                    transferred = resumedFrom
                }
                java.io.FileOutputStream(partFile, resumedFrom > 0L).use { output ->
                    val buffer = ByteArray(32768)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        transferred += read
                        onProgress(transferred, totalSize.coerceAtLeast(transferred))
                    }
                    output.flush()
                }
            }

            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }

            val sha256 = computeSha256(destFile)
            val rel = destFile.canonicalFile.relativeTo(rootDir.canonicalFile).path.replace(File.separatorChar, '/')
            CloudResult.Success(
                CloudUploadResult(
                    remoteId = rel,
                    remotePath = rel,
                    sizeBytes = destFile.length(),
                    checksumSha256 = sha256,
                    resumedFromByte = resumedFrom
                )
            )
        } catch (t: Throwable) {
            CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
        }
    }

    override suspend fun download(
        remotePath: String,
        destinationUri: Uri,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<Long> = withContext(Dispatchers.IO) {
        ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
        try {
            val remoteFile = resolveSafeRemoteFile(remotePath)
            if (!remoteFile.exists() || !remoteFile.isFile) {
                return@withContext CloudResult.Failure(CloudError.NotFound("Remote file not found: $remotePath"))
            }
            val total = remoteFile.length()
            val outStream = openUriOutputStream(destinationUri)
                ?: return@withContext CloudResult.Failure(
                    CloudError.PermissionDenied("Cannot open destination URI for download: $destinationUri")
                )

            var copied = 0L
            remoteFile.inputStream().use { input ->
                outStream.use { output ->
                    val buf = ByteArray(32768)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        copied += read
                        onProgress(copied, total)
                    }
                    output.flush()
                }
            }
            CloudResult.Success(copied)
        } catch (t: Throwable) {
            CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
        }
    }

    override suspend fun delete(remotePath: String): CloudResult<Unit> = withContext(Dispatchers.IO) {
        ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
        try {
            val target = resolveSafeRemoteFile(remotePath)
            if (!target.exists()) {
                return@withContext CloudResult.Failure(CloudError.NotFound("Remote item not found: $remotePath"))
            }
            val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
            if (deleted) {
                CloudResult.Success(Unit)
            } else {
                CloudResult.Failure(CloudError.PermissionDenied("Failed to delete remote item: $remotePath"))
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
        }
    }

    override suspend fun exists(remotePath: String): CloudResult<Boolean> = withContext(Dispatchers.IO) {
        ensureConnected()?.let { return@withContext CloudResult.Failure(it) }
        try {
            val target = resolveSafeRemoteFile(remotePath)
            CloudResult.Success(target.exists())
        } catch (t: Throwable) {
            CloudResult.Failure(CloudErrorClassifier.fromThrowable(t))
        }
    }
}
