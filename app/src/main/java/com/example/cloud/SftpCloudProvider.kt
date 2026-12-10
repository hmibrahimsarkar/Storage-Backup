package com.example.cloud

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpProgressMonitor
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

interface SftpHostKeyStore {
    suspend fun getFingerprint(accountId: Long, host: String, port: Int): String?
    suspend fun saveFingerprint(accountId: Long, host: String, port: Int, fingerprint: String)
}

class CredentialStoreSftpHostKeyStore(
    private val credentialStore: CredentialStore
) : SftpHostKeyStore {

    private val memoryFallback = ConcurrentHashMap<String, String>()

    private fun storeKey(host: String, port: Int): String = "sftp_host_fp_${host.lowercase()}_$port"

    override suspend fun getFingerprint(accountId: Long, host: String, port: Int): String? {
        val key = storeKey(host, port)
        if (accountId <= 0L) return memoryFallback[key]
        return credentialStore.getCredentials(accountId)[key]?.takeIf { it.isNotBlank() }
    }

    override suspend fun saveFingerprint(accountId: Long, host: String, port: Int, fingerprint: String) {
        val key = storeKey(host, port)
        if (accountId <= 0L) {
            memoryFallback[key] = fingerprint
            return
        }
        credentialStore.updateCredentialKeys(accountId, mapOf(key to fingerprint))
    }
}

sealed class TofuVerifyResult {
    data class TrustedOnFirstUse(val fingerprint: String) : TofuVerifyResult()
    data class Matched(val fingerprint: String) : TofuVerifyResult()
    data class Changed(val expectedFingerprint: String, val actualFingerprint: String) : TofuVerifyResult()
}

/**
 * Trust-On-First-Use (TOFU) host key verifier for JSch.
 * Computes the SHA-256 fingerprint of the remote SSH server key before authentication,
 * saves it on first connect, and blocks the connection if the fingerprint later changes.
 */
internal class TofuHostKeyRepository(
    private val accountId: Long,
    private val targetHost: String,
    private val targetPort: Int,
    private val hostKeyStore: SftpHostKeyStore
) : HostKeyRepository {

    @Volatile
    var mismatchWarning: String? = null
        private set

    @Volatile
    var verifiedFingerprint: String? = null
        private set

    fun evaluateKey(rawKey: ByteArray): TofuVerifyResult {
        val actualFp = computeSha256Fingerprint(rawKey)
        val existingFp = runBlocking { hostKeyStore.getFingerprint(accountId, targetHost, targetPort) }
        return if (existingFp == null) {
            runBlocking { hostKeyStore.saveFingerprint(accountId, targetHost, targetPort, actualFp) }
            verifiedFingerprint = actualFp
            TofuVerifyResult.TrustedOnFirstUse(actualFp)
        } else if (existingFp == actualFp) {
            verifiedFingerprint = actualFp
            TofuVerifyResult.Matched(actualFp)
        } else {
            val warning = "SSH host key fingerprint changed for $targetHost:$targetPort! " +
                "Expected $existingFp but received $actualFp. Connection blocked for security."
            mismatchWarning = warning
            TofuVerifyResult.Changed(existingFp, actualFp)
        }
    }

    override fun check(host: String?, key: ByteArray?): Int {
        if (key == null || key.isEmpty()) return HostKeyRepository.NOT_INCLUDED
        return when (evaluateKey(key)) {
            is TofuVerifyResult.TrustedOnFirstUse,
            is TofuVerifyResult.Matched -> HostKeyRepository.OK
            is TofuVerifyResult.Changed -> HostKeyRepository.CHANGED
        }
    }

    override fun add(hostkey: HostKey?, ui: UserInfo?) {}
    override fun remove(host: String?, type: String?) {}
    override fun remove(host: String?, type: String?, key: ByteArray?) {}
    override fun getKnownHostsRepositoryID(): String = "tofu_${targetHost}_$targetPort"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()

    companion object {
        fun computeSha256Fingerprint(rawKey: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(rawKey)
            val b64 = Base64.encodeToString(digest, Base64.NO_WRAP or Base64.NO_PADDING)
            return "SHA256:$b64"
        }
    }
}

/**
 * SFTP cloud storage provider built on mwiede/jsch 0.2.23.
 * Supports password or OpenSSH/PEM private key authentication, TOFU host key verification,
 * streaming upload/download, and offset-based resume when a partial remote file exists.
 */
class SftpCloudProvider(
    private val context: Context,
    private val hostKeyStore: SftpHostKeyStore = CredentialStoreSftpHostKeyStore(
        CredentialStore.getInstance(context)
    )
) : CloudProvider {

    companion object {
        const val PROVIDER_ID = "sftp"
        const val SSH_LIBRARY_NAME = "com.github.mwiede:jsch"
        const val SSH_LIBRARY_VERSION = "0.2.23"

        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD = "password"
        const val KEY_PRIVATE_KEY = "private_key"
        const val KEY_PASSPHRASE = "passphrase"

        fun descriptor(): CloudProviderDescriptor = CloudProviderDescriptor(
            id = PROVIDER_ID,
            displayName = "SFTP (SSH File Transfer)",
            description = "Secure SSH file transfer with password or key auth & TOFU host key verification",
            authType = CloudAuthType.CREDENTIALS,
            debugOnly = false,
            create = { ctx -> SftpCloudProvider(ctx) }
        )

        internal fun classifySftpException(
            throwable: Throwable,
            mismatchWarning: String? = null
        ): CloudError {
            if (!mismatchWarning.isNullOrBlank()) {
                return CloudError.PermissionDenied(mismatchWarning, throwable)
            }
            return when (throwable) {
                is SftpException -> {
                    val msg = throwable.message.orEmpty()
                    when (throwable.id) {
                        ChannelSftp.SSH_FX_NO_SUCH_FILE -> CloudError.NotFound(
                            "Remote SFTP path not found${if (msg.isNotBlank()) ": $msg" else "."}",
                            throwable
                        )
                        ChannelSftp.SSH_FX_PERMISSION_DENIED -> CloudError.PermissionDenied(
                            "SFTP permission denied${if (msg.isNotBlank()) ": $msg" else "."}",
                            throwable
                        )
                        ChannelSftp.SSH_FX_FAILURE -> {
                            val lower = msg.lowercase(java.util.Locale.US)
                            if (lower.contains("quota") || lower.contains("space") || lower.contains("disk full")) {
                                CloudError.QuotaExceeded("Remote SFTP storage quota or disk space exceeded.", throwable)
                            } else {
                                CloudError.InvalidConfiguration(
                                    msg.ifBlank { "SFTP operation failed (code ${throwable.id})." },
                                    throwable
                                )
                            }
                        }
                        else -> CloudError.InvalidConfiguration(
                            msg.ifBlank { "SFTP error (code ${throwable.id})." },
                            throwable
                        )
                    }
                }
                is JSchException -> {
                    val lower = throwable.message?.lowercase(java.util.Locale.US).orEmpty()
                    val cause = throwable.cause
                    when {
                        lower.contains("hostkey") || lower.contains("host key") ->
                            CloudError.PermissionDenied(throwable.message ?: "SSH host key verification failed.", throwable)
                        lower.contains("auth fail") ||
                            lower.contains("auth cancel") ||
                            lower.contains("userauth") ||
                            lower.contains("invalid privatekey") ->
                            CloudError.AuthExpired("SSH authentication failed. Check username, password, or private key.", throwable)
                        lower.contains("timeout") || lower.contains("timed out") ->
                            CloudError.Timeout("SSH connection timed out.", throwable)
                        cause != null -> CloudErrorClassifier.fromThrowable(cause, throwable.message)
                        else -> CloudError.Network(throwable.message ?: "SSH connection failed.", throwable)
                    }
                }
                else -> CloudErrorClassifier.fromThrowable(throwable)
            }
        }
    }

    override val id: String = PROVIDER_ID
    override val displayName: String = "SFTP"
    override val capabilities: CloudCapabilities = CloudCapabilities(
        supportsResumableUpload = true,
        supportsQuota = true,
        supportsChecksum = false,
        maxFileSizeBytes = 100L * 1024L * 1024L * 1024L,
        authType = CloudAuthType.CREDENTIALS
    )

    private data class SftpConfig(
        val rawConfig: CloudConnectionConfig,
        val host: String,
        val port: Int,
        val username: String,
        val password: String?,
        val privateKey: String?,
        val passphrase: String?
    )

    @Volatile
    private var activeConfig: SftpConfig? = null
    @Volatile
    private var sshSession: Session? = null
    @Volatile
    private var sftpChannel: ChannelSftp? = null
    @Volatile
    private var lastVerifiedFingerprint: String? = null

    private fun validateConfig(config: CloudConnectionConfig): CloudResult<SftpConfig> {
        val host = config.credentials[KEY_HOST]?.trim().orEmpty()
        val portStr = config.credentials[KEY_PORT]?.trim().orEmpty()
        val port = if (portStr.isBlank()) 22 else portStr.toIntOrNull()
        val username = config.credentials[KEY_USERNAME]?.trim().orEmpty()
        val password = config.credentials[KEY_PASSWORD]?.takeIf { it.isNotEmpty() }
        val privateKey = config.credentials[KEY_PRIVATE_KEY]?.trim()?.takeIf { it.isNotEmpty() }
        val passphrase = config.credentials[KEY_PASSPHRASE]?.takeIf { it.isNotEmpty() }

        if (host.isBlank()) {
            return CloudResult.Failure(CloudError.InvalidConfiguration("SFTP server host is required."))
        }
        if (port == null || port !in 1..65535) {
            return CloudResult.Failure(CloudError.InvalidConfiguration("SFTP port must be between 1 and 65535."))
        }
        if (username.isBlank()) {
            return CloudResult.Failure(CloudError.InvalidConfiguration("SFTP username is required."))
        }
        if (password == null && privateKey == null) {
            return CloudResult.Failure(
                CloudError.InvalidConfiguration("Provide an SFTP password or SSH private key.")
            )
        }
        return CloudResult.Success(
            SftpConfig(
                rawConfig = config,
                host = host,
                port = port,
                username = username,
                password = password,
                privateKey = privateKey,
                passphrase = passphrase
            )
        )
    }

    @Synchronized
    private fun ensureOpenChannel(): CloudResult<ChannelSftp> {
        val cfg = activeConfig ?: return CloudResult.Failure(
            CloudError.AuthExpired("SFTP provider is not connected.")
        )
        val existingChannel = sftpChannel
        val existingSession = sshSession
        if (existingSession != null && existingSession.isConnected &&
            existingChannel != null && existingChannel.isConnected
        ) {
            return CloudResult.Success(existingChannel)
        }

        closeQuietly()

        val tofuRepo = TofuHostKeyRepository(
            accountId = cfg.rawConfig.accountId,
            targetHost = cfg.host,
            targetPort = cfg.port,
            hostKeyStore = hostKeyStore
        )

        return try {
            val jsch = JSch()
            jsch.hostKeyRepository = tofuRepo

            if (!cfg.privateKey.isNullOrBlank()) {
                val passBytes = cfg.passphrase?.toByteArray(Charsets.UTF_8)
                jsch.addIdentity(
                    "sftp_account_${cfg.rawConfig.accountId}",
                    cfg.privateKey.toByteArray(Charsets.UTF_8),
                    null,
                    passBytes
                )
            }

            val session = jsch.getSession(cfg.username, cfg.host, cfg.port)
            if (!cfg.password.isNullOrEmpty()) {
                session.setPassword(cfg.password)
            }

            val props = Properties().apply {
                put("StrictHostKeyChecking", "yes")
                put(
                    "PreferredAuthentications",
                    if (!cfg.privateKey.isNullOrBlank()) "publickey,password,keyboard-interactive"
                    else "password,keyboard-interactive,publickey"
                )
            }
            session.setConfig(props)
            session.timeout = 20_000
            session.connect(20_000)

            val channel = session.openChannel("sftp") as ChannelSftp
            channel.connect(15_000)

            sshSession = session
            sftpChannel = channel
            lastVerifiedFingerprint = tofuRepo.verifiedFingerprint
            CloudResult.Success(channel)
        } catch (t: Throwable) {
            closeQuietly()
            CloudResult.Failure(classifySftpException(t, tofuRepo.mismatchWarning))
        }
    }

    private fun closeQuietly() {
        try {
            sftpChannel?.disconnect()
        } catch (_: Exception) {
        }
        try {
            sshSession?.disconnect()
        } catch (_: Exception) {
        }
        sftpChannel = null
        sshSession = null
    }

    override suspend fun connect(config: CloudConnectionConfig): CloudResult<CloudAccountInfo> =
        withContext(Dispatchers.IO) {
            when (val validated = validateConfig(config)) {
                is CloudResult.Failure -> validated
                is CloudResult.Success -> {
                    activeConfig = validated.value
                    closeQuietly()
                    when (val ch = ensureOpenChannel()) {
                        is CloudResult.Failure -> ch
                        is CloudResult.Success -> getAccountInfo()
                    }
                }
            }
        }

    override suspend fun disconnect(): CloudResult<Unit> = withContext(Dispatchers.IO) {
        closeQuietly()
        activeConfig = null
        CloudResult.Success(Unit)
    }

    override suspend fun testConnection(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        getAccountInfo()
    }

    override suspend fun getAccountInfo(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        val cfg = activeConfig ?: return@withContext CloudResult.Failure(
            CloudError.AuthExpired("SFTP account is not connected.")
        )
        val channel = when (val ch = ensureOpenChannel()) {
            is CloudResult.Success -> ch.value
            is CloudResult.Failure -> return@withContext ch
        }
        try {
            val baseTarget = resolveSftpPath(cfg.rawConfig.remoteBasePath, "")
            var used: Long? = null
            var total: Long? = null
            try {
                val vfsPath = if (baseTarget.isBlank()) "." else baseTarget
                val vfs = channel.statVFS(vfsPath)
                if (vfs != null && vfs.size > 0L) {
                    val blockSize = vfs.fragmentSize.coerceAtLeast(1L)
                    val totalBlocks = vfs.blocks
                    val freeBlocks = vfs.freeBlocks
                    total = totalBlocks * blockSize
                    used = (totalBlocks - freeBlocks).coerceAtLeast(0L) * blockSize
                }
            } catch (_: Throwable) {
                // Not all SFTP servers implement statvfs@openssh.com extension
            }

            val fpSummary = lastVerifiedFingerprint?.take(22)?.let { "$it..." } ?: "TOFU verified"
            CloudResult.Success(
                CloudAccountInfo(
                    accountName = "${cfg.username}@${cfg.host}:${cfg.port}",
                    accountDetail = "Host Key $fpSummary",
                    quotaUsedBytes = used,
                    quotaTotalBytes = total
                )
            )
        } catch (t: Throwable) {
            CloudResult.Failure(classifySftpException(t))
        }
    }

    override suspend fun ensureFolder(path: String): CloudResult<CloudRemoteItem> =
        withContext(Dispatchers.IO) {
            val cfg = activeConfig ?: return@withContext CloudResult.Failure(
                CloudError.AuthExpired("SFTP account is not connected.")
            )
            val channel = when (val ch = ensureOpenChannel()) {
                is CloudResult.Success -> ch.value
                is CloudResult.Failure -> return@withContext ch
            }
            try {
                val resolved = resolveSftpPath(cfg.rawConfig.remoteBasePath, path)
                if (resolved.isBlank()) {
                    return@withContext CloudResult.Success(
                        CloudRemoteItem(".", ".", "", true, 0L, System.currentTimeMillis())
                    )
                }
                ensureFolderRecursive(channel, resolved)
                val attrs = channel.lstat(resolved)
                CloudResult.Success(
                    CloudRemoteItem(
                        remoteId = resolved,
                        name = resolved.trimEnd('/').substringAfterLast('/', resolved),
                        remotePath = resolved,
                        isFolder = true,
                        sizeBytes = 0L,
                        modifiedAtMillis = attrs.mTime * 1000L
                    )
                )
            } catch (t: Throwable) {
                CloudResult.Failure(classifySftpException(t))
            }
        }

    override suspend fun list(path: String): CloudResult<List<CloudRemoteItem>> =
        withContext(Dispatchers.IO) {
            val cfg = activeConfig ?: return@withContext CloudResult.Failure(
                CloudError.AuthExpired("SFTP account is not connected.")
            )
            val channel = when (val ch = ensureOpenChannel()) {
                is CloudResult.Success -> ch.value
                is CloudResult.Failure -> return@withContext ch
            }
            try {
                val resolved = resolveSftpPath(cfg.rawConfig.remoteBasePath, path)
                val lsTarget = resolved.ifBlank { "." }
                @Suppress("UNCHECKED_CAST")
                val entries = channel.ls(lsTarget) as java.util.Vector<ChannelSftp.LsEntry>
                val result = entries
                    .filter { it.filename != "." && it.filename != ".." }
                    .map { entry ->
                        val itemRel = if (resolved.isBlank()) entry.filename else "$resolved/${entry.filename}"
                        val isDir = entry.attrs.isDir
                        CloudRemoteItem(
                            remoteId = itemRel,
                            name = entry.filename,
                            remotePath = itemRel,
                            isFolder = isDir,
                            sizeBytes = if (isDir) 0L else entry.attrs.size.coerceAtLeast(0L),
                            modifiedAtMillis = entry.attrs.mTime * 1000L
                        )
                    }
                    .sortedWith(compareBy<CloudRemoteItem> { !it.isFolder }.thenBy { it.name.lowercase() })
                CloudResult.Success(result)
            } catch (t: Throwable) {
                CloudResult.Failure(classifySftpException(t))
            }
        }

    override suspend fun upload(
        localUri: Uri,
        remotePath: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<CloudUploadResult> = withContext(Dispatchers.IO) {
        val cfg = activeConfig ?: return@withContext CloudResult.Failure(
            CloudError.AuthExpired("SFTP account is not connected.")
        )
        val channel = when (val ch = ensureOpenChannel()) {
            is CloudResult.Success -> ch.value
            is CloudResult.Failure -> return@withContext ch
        }
        try {
            val resolved = resolveSftpPath(cfg.rawConfig.remoteBasePath, remotePath)
            if (resolved.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Remote SFTP file path cannot be empty.")
                )
            }
            val parent = resolved.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) {
                ensureFolderRecursive(channel, parent)
            }

            val totalSize = CloudIoUtils.resolveUriSize(context, localUri)
            val inputStream = CloudIoUtils.openUriInputStream(context, localUri)
                ?: return@withContext CloudResult.Failure(
                    CloudError.NotFound("Cannot open local file for upload: $localUri")
                )

            // Resume partial remote file if smaller than totalSize
            var resumeOffset = 0L
            try {
                val existingAttrs = channel.lstat(resolved)
                if (!existingAttrs.isDir && totalSize > 0L &&
                    existingAttrs.size in 1L until totalSize
                ) {
                    resumeOffset = existingAttrs.size
                }
            } catch (_: SftpException) {
                // Target does not exist yet -> fresh upload
            }

            var transferred = resumeOffset
            inputStream.use { input ->
                if (resumeOffset > 0L) {
                    val skipped = CloudIoUtils.skipFully(input, resumeOffset)
                    if (skipped < resumeOffset) {
                        resumeOffset = 0L
                        transferred = 0L
                    }
                }
                val mode = if (resumeOffset > 0L) ChannelSftp.RESUME else ChannelSftp.OVERWRITE
                val monitor = object : SftpProgressMonitor {
                    override fun init(op: Int, src: String?, dest: String?, max: Long) {}
                    override fun count(chunkCount: Long): Boolean {
                        transferred += chunkCount
                        onProgress(transferred, totalSize.coerceAtLeast(transferred))
                        return true
                    }
                    override fun end() {}
                }
                channel.put(input, resolved, monitor, mode)
            }

            CloudResult.Success(
                CloudUploadResult(
                    remoteId = resolved,
                    remotePath = resolved,
                    sizeBytes = if (totalSize >= 0L) totalSize else transferred,
                    checksumSha256 = null,
                    resumedFromByte = resumeOffset
                )
            )
        } catch (t: Throwable) {
            CloudResult.Failure(classifySftpException(t))
        }
    }

    override suspend fun download(
        remotePath: String,
        destinationUri: Uri,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<Long> = withContext(Dispatchers.IO) {
        val cfg = activeConfig ?: return@withContext CloudResult.Failure(
            CloudError.AuthExpired("SFTP account is not connected.")
        )
        val channel = when (val ch = ensureOpenChannel()) {
            is CloudResult.Success -> ch.value
            is CloudResult.Failure -> return@withContext ch
        }
        try {
            val resolved = resolveSftpPath(cfg.rawConfig.remoteBasePath, remotePath)
            val attrs = channel.lstat(resolved)
            val total = attrs.size.coerceAtLeast(0L)
            val outStream = CloudIoUtils.openUriOutputStream(context, destinationUri)
                ?: return@withContext CloudResult.Failure(
                    CloudError.PermissionDenied("Cannot open destination URI: $destinationUri")
                )

            var copied = 0L
            val monitor = object : SftpProgressMonitor {
                override fun init(op: Int, src: String?, dest: String?, max: Long) {}
                override fun count(chunkCount: Long): Boolean {
                    copied += chunkCount
                    onProgress(copied, total.coerceAtLeast(copied))
                    return true
                }
                override fun end() {}
            }
            outStream.use { output ->
                channel.get(resolved, output, monitor)
                output.flush()
            }
            CloudResult.Success(copied)
        } catch (t: Throwable) {
            CloudResult.Failure(classifySftpException(t))
        }
    }

    override suspend fun delete(remotePath: String): CloudResult<Unit> = withContext(Dispatchers.IO) {
        val cfg = activeConfig ?: return@withContext CloudResult.Failure(
            CloudError.AuthExpired("SFTP account is not connected.")
        )
        val channel = when (val ch = ensureOpenChannel()) {
            is CloudResult.Success -> ch.value
            is CloudResult.Failure -> return@withContext ch
        }
        try {
            val resolved = resolveSftpPath(cfg.rawConfig.remoteBasePath, remotePath)
            val attrs = channel.lstat(resolved)
            if (attrs.isDir) {
                deleteDirectoryRecursive(channel, resolved)
            } else {
                channel.rm(resolved)
            }
            CloudResult.Success(Unit)
        } catch (t: Throwable) {
            CloudResult.Failure(classifySftpException(t))
        }
    }

    override suspend fun exists(remotePath: String): CloudResult<Boolean> = withContext(Dispatchers.IO) {
        val cfg = activeConfig ?: return@withContext CloudResult.Failure(
            CloudError.AuthExpired("SFTP account is not connected.")
        )
        val channel = when (val ch = ensureOpenChannel()) {
            is CloudResult.Success -> ch.value
            is CloudResult.Failure -> return@withContext ch
        }
        try {
            val resolved = resolveSftpPath(cfg.rawConfig.remoteBasePath, remotePath)
            channel.lstat(resolved)
            CloudResult.Success(true)
        } catch (ex: SftpException) {
            if (ex.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                CloudResult.Success(false)
            } else {
                CloudResult.Failure(classifySftpException(ex))
            }
        } catch (t: Throwable) {
            CloudResult.Failure(classifySftpException(t))
        }
    }

    private fun resolveSftpPath(basePath: String, remotePath: String): String {
        return CloudIoUtils.resolveRemotePath(basePath, remotePath)
    }

    private fun ensureFolderRecursive(channel: ChannelSftp, path: String) {
        val segments = path.split('/').filter { it.isNotEmpty() }
        var cur = if (path.startsWith("/")) "" else ""
        for (seg in segments) {
            cur = if (cur.isEmpty()) seg else "$cur/$seg"
            try {
                val attrs = channel.lstat(cur)
                if (!attrs.isDir) {
                    throw SftpException(ChannelSftp.SSH_FX_FAILURE, "Path exists and is not a directory: $cur")
                }
            } catch (ex: SftpException) {
                if (ex.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                    channel.mkdir(cur)
                } else {
                    throw ex
                }
            }
        }
    }

    private fun deleteDirectoryRecursive(channel: ChannelSftp, dirPath: String) {
        @Suppress("UNCHECKED_CAST")
        val entries = channel.ls(dirPath) as java.util.Vector<ChannelSftp.LsEntry>
        for (entry in entries) {
            if (entry.filename == "." || entry.filename == "..") continue
            val childPath = "$dirPath/${entry.filename}"
            if (entry.attrs.isDir) {
                deleteDirectoryRecursive(channel, childPath)
            } else {
                channel.rm(childPath)
            }
        }
        channel.rmdir(dirPath)
    }
}
