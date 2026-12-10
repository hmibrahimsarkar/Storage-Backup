package com.example.cloud

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.IOException
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

/**
 * FTPS (FTP over explicit or implicit TLS) provider built on Apache Commons Net.
 * Enforces strict TLS certificate & hostname verification by default, with an explicit
 * per-account option to allow self-signed certificates.
 */
class FtpsCloudProvider(
    private val context: Context
) : CloudProvider {

    companion object {
        const val PROVIDER_ID = "ftps"

        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD = "password"
        const val KEY_FTPS_MODE = "ftps_mode" // "explicit" (default, port 21) or "implicit" (port 990)
        const val KEY_ALLOW_SELF_SIGNED = "allow_self_signed"

        fun descriptor(): CloudProviderDescriptor = CloudProviderDescriptor(
            id = PROVIDER_ID,
            displayName = "FTPS (FTP over TLS)",
            description = "Connect to explicit or implicit FTP-SSL/TLS servers with encrypted data channel",
            authType = CloudAuthType.CREDENTIALS,
            debugOnly = false,
            create = { ctx -> FtpsCloudProvider(ctx) }
        )
    }

    override val id: String = PROVIDER_ID
    override val displayName: String = "FTPS"
    override val capabilities: CloudCapabilities = CloudCapabilities(
        supportsResumableUpload = false,
        supportsQuota = false,
        supportsChecksum = false,
        maxFileSizeBytes = 20L * 1024L * 1024L * 1024L,
        authType = CloudAuthType.CREDENTIALS
    )

    private data class FtpsConfig(
        val rawConfig: CloudConnectionConfig,
        val host: String,
        val port: Int,
        val username: String,
        val password: String,
        val implicitTls: Boolean,
        val allowSelfSigned: Boolean
    )

    @Volatile
    private var activeConfig: FtpsConfig? = null

    private fun validateConfig(config: CloudConnectionConfig): CloudResult<FtpsConfig> {
        val host = config.credentials[KEY_HOST]?.trim().orEmpty()
        val implicitTls = config.credentials[KEY_FTPS_MODE]?.equals("implicit", ignoreCase = true) == true
        val defaultPort = if (implicitTls) 990 else 21
        val portStr = config.credentials[KEY_PORT]?.trim().orEmpty()
        val port = if (portStr.isBlank()) defaultPort else portStr.toIntOrNull()
        val username = config.credentials[KEY_USERNAME]?.trim().orEmpty()
        val password = config.credentials[KEY_PASSWORD].orEmpty()
        val allowSelfSigned = config.credentials[KEY_ALLOW_SELF_SIGNED]
            ?.equals("true", ignoreCase = true) == true

        if (host.isBlank()) {
            return CloudResult.Failure(CloudError.InvalidConfiguration("FTPS server host is required."))
        }
        if (port == null || port !in 1..65535) {
            return CloudResult.Failure(CloudError.InvalidConfiguration("FTPS port must be between 1 and 65535."))
        }
        if (username.isBlank()) {
            return CloudResult.Failure(CloudError.InvalidConfiguration("FTPS username is required."))
        }
        if (password.isBlank()) {
            return CloudResult.Failure(CloudError.InvalidConfiguration("FTPS password is required."))
        }
        return CloudResult.Success(
            FtpsConfig(config, host, port, username, password, implicitTls, allowSelfSigned)
        )
    }

    private inline fun <T> withConnectedClient(block: (FTPSClient, FtpsConfig) -> CloudResult<T>): CloudResult<T> {
        val cfg = activeConfig ?: return CloudResult.Failure(
            CloudError.AuthExpired("FTPS account is not connected.")
        )
        val client = FTPSClient("TLS", cfg.implicitTls)
        client.connectTimeout = 20_000
        client.defaultTimeout = 60_000
        client.controlEncoding = "UTF-8"

        if (cfg.allowSelfSigned) {
            client.trustManager = CloudIoUtils.createPermissiveTrustManager()
            client.hostnameVerifier = HostnameVerifier { _, _ -> true }
            client.isEndpointCheckingEnabled = false
        } else {
            client.trustManager = CloudIoUtils.createSystemTrustManager()
            client.hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
            client.isEndpointCheckingEnabled = true
        }

        return try {
            client.connect(cfg.host, cfg.port)
            if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                return CloudResult.Failure(
                    CloudError.Network("FTPS server refused connection (reply ${client.replyCode}).")
                )
            }
            if (!client.login(cfg.username, cfg.password)) {
                return CloudResult.Failure(
                    CloudError.AuthExpired("FTPS authentication failed (reply ${client.replyCode}: ${client.replyString?.trim()}).")
                )
            }
            // Encrypt data channel as well as control channel
            client.execPBSZ(0)
            client.execPROT("P")
            client.enterLocalPassiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
            block(client, cfg)
        } catch (t: Throwable) {
            CloudResult.Failure(classifyFtpsThrowable(t))
        } finally {
            try {
                if (client.isConnected) {
                    client.logout()
                    client.disconnect()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun classifyFtpsThrowable(t: Throwable): CloudError {
        if (t is IOException && t.message?.contains("550") == true) {
            return CloudError.NotFound(t.message ?: "Remote FTPS path not found.", t)
        }
        return CloudIoUtils.classifyThrowable(t)
    }

    override suspend fun connect(config: CloudConnectionConfig): CloudResult<CloudAccountInfo> =
        withContext(Dispatchers.IO) {
            when (val res = validateConfig(config)) {
                is CloudResult.Failure -> res
                is CloudResult.Success -> {
                    activeConfig = res.value
                    testConnection()
                }
            }
        }

    override suspend fun disconnect(): CloudResult<Unit> = withContext(Dispatchers.IO) {
        activeConfig = null
        CloudResult.Success(Unit)
    }

    override suspend fun testConnection(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        getAccountInfo()
    }

    override suspend fun getAccountInfo(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        withConnectedClient { client, cfg ->
            val modeLabel = if (cfg.implicitTls) "Implicit TLS" else "Explicit TLS"
            val tlsBadge = if (cfg.allowSelfSigned) "Self-signed TLS" else "TLS verified"
            val sysType = try {
                client.systemType
            } catch (_: Exception) {
                null
            }
            CloudResult.Success(
                CloudAccountInfo(
                    accountName = "${cfg.username}@${cfg.host}:${cfg.port}",
                    accountDetail = listOfNotNull(modeLabel, tlsBadge, sysType).joinToString(" • "),
                    quotaUsedBytes = null,
                    quotaTotalBytes = null
                )
            )
        }
    }

    override suspend fun ensureFolder(path: String): CloudResult<CloudRemoteItem> =
        withContext(Dispatchers.IO) {
            withConnectedClient { client, cfg ->
                val resolved = CloudIoUtils.resolveRemotePath(cfg.rawConfig.remoteBasePath, path)
                ensureDirectories(client, resolved)
                CloudResult.Success(
                    CloudRemoteItem(
                        remoteId = resolved,
                        name = resolved.substringAfterLast('/', "/"),
                        remotePath = resolved,
                        isFolder = true,
                        sizeBytes = 0L,
                        modifiedAtMillis = System.currentTimeMillis()
                    )
                )
            }
        }

    override suspend fun list(path: String): CloudResult<List<CloudRemoteItem>> =
        withContext(Dispatchers.IO) {
            withConnectedClient { client, cfg ->
                val resolved = CloudIoUtils.resolveRemotePath(cfg.rawConfig.remoteBasePath, path)
                val target = resolved.ifBlank { "." }
                val files = client.listFiles(target)
                val items = files
                    .filter { it.name != "." && it.name != ".." }
                    .map { f ->
                        val rel = if (resolved.isBlank()) f.name else "$resolved/${f.name}"
                        CloudRemoteItem(
                            remoteId = rel,
                            name = f.name,
                            remotePath = rel,
                            isFolder = f.isDirectory,
                            sizeBytes = if (f.isDirectory) 0L else f.size.coerceAtLeast(0L),
                            modifiedAtMillis = f.timestamp?.timeInMillis ?: 0L
                        )
                    }
                    .sortedWith(compareBy<CloudRemoteItem> { !it.isFolder }.thenBy { it.name.lowercase() })
                CloudResult.Success(items)
            }
        }

    override suspend fun upload(
        localUri: Uri,
        remotePath: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<CloudUploadResult> = withContext(Dispatchers.IO) {
        withConnectedClient { client, cfg ->
            val resolved = CloudIoUtils.resolveRemotePath(cfg.rawConfig.remoteBasePath, remotePath)
            if (resolved.isBlank()) {
                return@withConnectedClient CloudResult.Failure(
                    CloudError.InvalidConfiguration("Remote FTPS file path cannot be empty.")
                )
            }
            val parent = resolved.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) {
                ensureDirectories(client, parent)
            }

            val totalSize = CloudIoUtils.resolveUriSize(context, localUri)
            val inputStream = CloudIoUtils.openUriInputStream(context, localUri)
                ?: return@withConnectedClient CloudResult.Failure(
                    CloudError.NotFound("Cannot open local file for FTPS upload: $localUri")
                )

            var transferred = 0L
            inputStream.use { input ->
                val outStream = client.storeFileStream(resolved)
                    ?: return@withConnectedClient CloudResult.Failure(
                        classifyFtpsReply(client.replyCode, client.replyString)
                    )
                outStream.use { output ->
                    val buf = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        transferred += read
                        onProgress(transferred, totalSize.coerceAtLeast(transferred))
                    }
                    output.flush()
                }
            }
            if (!client.completePendingCommand()) {
                return@withConnectedClient CloudResult.Failure(
                    classifyFtpsReply(client.replyCode, client.replyString)
                )
            }
            CloudResult.Success(
                CloudUploadResult(
                    remoteId = resolved,
                    remotePath = resolved,
                    sizeBytes = if (totalSize >= 0L) totalSize else transferred
                )
            )
        }
    }

    override suspend fun download(
        remotePath: String,
        destinationUri: Uri,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<Long> = withContext(Dispatchers.IO) {
        withConnectedClient { client, cfg ->
            val resolved = CloudIoUtils.resolveRemotePath(cfg.rawConfig.remoteBasePath, remotePath)
            val total = try {
                client.listFiles(resolved).firstOrNull()?.size ?: -1L
            } catch (_: Exception) {
                -1L
            }
            val outStream = CloudIoUtils.openUriOutputStream(context, destinationUri)
                ?: return@withConnectedClient CloudResult.Failure(
                    CloudError.PermissionDenied("Cannot open destination URI: $destinationUri")
                )

            val inStream = client.retrieveFileStream(resolved)
                ?: return@withConnectedClient CloudResult.Failure(
                    classifyFtpsReply(client.replyCode, client.replyString)
                )

            var copied = 0L
            inStream.use { input ->
                outStream.use { output ->
                    val buf = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        copied += read
                        onProgress(copied, total.coerceAtLeast(copied))
                    }
                    output.flush()
                }
            }
            if (!client.completePendingCommand()) {
                return@withConnectedClient CloudResult.Failure(
                    classifyFtpsReply(client.replyCode, client.replyString)
                )
            }
            CloudResult.Success(copied)
        }
    }

    override suspend fun delete(remotePath: String): CloudResult<Unit> = withContext(Dispatchers.IO) {
        withConnectedClient { client, cfg ->
            val resolved = CloudIoUtils.resolveRemotePath(cfg.rawConfig.remoteBasePath, remotePath)
            val deleted = client.deleteFile(resolved) || client.removeDirectory(resolved)
            if (deleted) {
                CloudResult.Success(Unit)
            } else {
                CloudResult.Failure(classifyFtpsReply(client.replyCode, client.replyString))
            }
        }
    }

    override suspend fun exists(remotePath: String): CloudResult<Boolean> = withContext(Dispatchers.IO) {
        withConnectedClient { client, cfg ->
            val resolved = CloudIoUtils.resolveRemotePath(cfg.rawConfig.remoteBasePath, remotePath)
            val entries = client.listFiles(resolved)
            CloudResult.Success(entries.isNotEmpty())
        }
    }

    private fun ensureDirectories(client: FTPSClient, resolvedPath: String) {
        if (resolvedPath.isBlank()) return
        val segments = resolvedPath.split('/').filter { it.isNotEmpty() }
        var cur = ""
        for (seg in segments) {
            cur = if (cur.isEmpty()) seg else "$cur/$seg"
            client.makeDirectory(cur) // Ignores benign 550 if already exists
        }
    }

    private fun classifyFtpsReply(replyCode: Int, replyString: String?): CloudError {
        val msg = replyString?.trim().orEmpty()
        return when (replyCode) {
            530 -> CloudError.AuthExpired(msg.ifBlank { "FTPS authentication failed (530)." })
            550 -> CloudError.NotFound(msg.ifBlank { "FTPS file or directory unavailable (550)." })
            552 -> CloudError.QuotaExceeded(msg.ifBlank { "FTPS storage allocation exceeded (552)." })
            553 -> CloudError.PermissionDenied(msg.ifBlank { "FTPS file name or permission rejected (553)." })
            421, 425, 426, 451 -> CloudError.Network(msg.ifBlank { "FTPS transient transfer error ($replyCode)." })
            else -> CloudError.ServerError(replyCode, msg.ifBlank { "FTPS command failed ($replyCode)." })
        }
    }
}
