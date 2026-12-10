package com.example.cloud

import android.net.Uri

enum class CloudAuthType {
    OAUTH,
    CREDENTIALS
}

data class CloudCapabilities(
    val supportsResumableUpload: Boolean,
    val supportsQuota: Boolean,
    val supportsChecksum: Boolean,
    val maxFileSizeBytes: Long,
    val authType: CloudAuthType
)

data class CloudConnectionConfig(
    val accountId: Long = 0L,
    val remoteBasePath: String = "",
    val credentials: Map<String, String> = emptyMap()
)

data class CloudAccountInfo(
    val accountName: String,
    val accountDetail: String? = null,
    val quotaUsedBytes: Long? = null,
    val quotaTotalBytes: Long? = null
)

data class CloudRemoteItem(
    val remoteId: String,
    val name: String,
    val remotePath: String,
    val isFolder: Boolean,
    val sizeBytes: Long,
    val modifiedAtMillis: Long,
    val checksumSha256: String? = null
)

data class CloudUploadResult(
    val remoteId: String,
    val remotePath: String,
    val sizeBytes: Long,
    val checksumSha256: String? = null,
    val resumedFromByte: Long = 0L
)

interface CloudProvider {
    val id: String
    val displayName: String
    val capabilities: CloudCapabilities

    suspend fun connect(config: CloudConnectionConfig): CloudResult<CloudAccountInfo>

    suspend fun disconnect(): CloudResult<Unit>

    suspend fun testConnection(): CloudResult<CloudAccountInfo>

    suspend fun getAccountInfo(): CloudResult<CloudAccountInfo>

    suspend fun ensureFolder(path: String): CloudResult<CloudRemoteItem>

    suspend fun list(path: String): CloudResult<List<CloudRemoteItem>>

    suspend fun upload(
        localUri: Uri,
        remotePath: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): CloudResult<CloudUploadResult>

    suspend fun download(
        remotePath: String,
        destinationUri: Uri,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): CloudResult<Long>

    suspend fun delete(remotePath: String): CloudResult<Unit>

    suspend fun exists(remotePath: String): CloudResult<Boolean>
}
