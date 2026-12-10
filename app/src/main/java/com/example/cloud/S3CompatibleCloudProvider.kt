package com.example.cloud

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileOutputStream
import java.io.StringReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

data class S3MultipartState(
    val uploadId: String,
    val partSizeBytes: Long,
    val fileSizeBytes: Long,
    val completedParts: Map<Int, String>
) {
    fun toJsonString(): String {
        val partsObj = JSONObject()
        completedParts.entries.sortedBy { it.key }.forEach { (partNum, etag) ->
            partsObj.put(partNum.toString(), etag)
        }
        return JSONObject()
            .put("uploadId", uploadId)
            .put("partSizeBytes", partSizeBytes)
            .put("fileSizeBytes", fileSizeBytes)
            .put("completedParts", partsObj)
            .toString()
    }

    companion object {
        fun fromJsonString(raw: String): S3MultipartState? {
            return try {
                val root = JSONObject(raw)
                val uploadId = root.optString("uploadId", "")
                if (uploadId.isBlank()) return null
                val partSize = root.optLong("partSizeBytes", -1L)
                val fileSize = root.optLong("fileSizeBytes", -1L)
                val partsObj = root.optJSONObject("completedParts") ?: JSONObject()
                val parts = mutableMapOf<Int, String>()
                val keys = partsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val num = key.toIntOrNull() ?: continue
                    val etag = partsObj.optString(key, "")
                    if (etag.isNotBlank()) parts[num] = etag
                }
                S3MultipartState(uploadId, partSize, fileSize, parts)
            } catch (_: Exception) {
                null
            }
        }
    }
}

interface S3MultipartCheckpointStore {
    suspend fun load(accountId: Long, checkpointKey: String): S3MultipartState?
    suspend fun save(accountId: Long, checkpointKey: String, state: S3MultipartState)
    suspend fun clear(accountId: Long, checkpointKey: String)
}

class CredentialStoreS3CheckpointStore(
    private val credentialStore: CredentialStore
) : S3MultipartCheckpointStore {

    private val memoryFallback = ConcurrentHashMap<String, S3MultipartState>()

    override suspend fun load(accountId: Long, checkpointKey: String): S3MultipartState? {
        if (accountId <= 0L) return memoryFallback[checkpointKey]
        val map = credentialStore.getCredentials(accountId)
        val raw = map[checkpointKey] ?: return null
        return S3MultipartState.fromJsonString(raw)
    }

    override suspend fun save(accountId: Long, checkpointKey: String, state: S3MultipartState) {
        if (accountId <= 0L) {
            memoryFallback[checkpointKey] = state
            return
        }
        credentialStore.updateCredentialKeys(accountId, mapOf(checkpointKey to state.toJsonString()))
    }

    override suspend fun clear(accountId: Long, checkpointKey: String) {
        if (accountId <= 0L) {
            memoryFallback.remove(checkpointKey)
            return
        }
        credentialStore.updateCredentialKeys(accountId, mapOf(checkpointKey to null))
    }
}

/**
 * S3-Compatible Cloud Storage provider supporting AWS S3, Backblaze B2 S3 API, Cloudflare R2,
 * Wasabi, and MinIO using AWS Signature Version 4, streaming single/multipart uploads,
 * per-part retries, and persisted crash-resumable multipart checkpoints.
 */
class S3CompatibleCloudProvider(
    private val context: Context,
    private val client: OkHttpClient = CloudIoUtils.buildOkHttpClient(allowSelfSigned = false),
    private val checkpointStore: S3MultipartCheckpointStore = CredentialStoreS3CheckpointStore(
        CredentialStore.getInstance(context)
    ),
    private val partSizeBytes: Long = DEFAULT_PART_SIZE_BYTES,
    private val maxPartRetries: Int = 3,
    private val retryBaseDelayMs: Long = 350L,
    private val clock: () -> Date = { Date() }
) : CloudProvider {

    companion object {
        const val PROVIDER_ID = "s3_compatible"
        const val DEFAULT_PART_SIZE_BYTES = 5L * 1024L * 1024L // 5 MB S3 minimum part size

        const val KEY_ENDPOINT = "endpoint"
        const val KEY_REGION = "region"
        const val KEY_BUCKET = "bucket"
        const val KEY_ACCESS_KEY = "access_key"
        const val KEY_SECRET_KEY = "secret_key"
        const val KEY_PATH_STYLE = "path_style"

        fun descriptor(): CloudProviderDescriptor = CloudProviderDescriptor(
            id = PROVIDER_ID,
            displayName = "S3-Compatible (R2 / B2 / Wasabi / MinIO / AWS)",
            description = "Connect any S3 API bucket with AWS SigV4 signing & multipart resume",
            authType = CloudAuthType.CREDENTIALS,
            debugOnly = false,
            create = { ctx -> S3CompatibleCloudProvider(ctx) }
        )
    }

    override val id: String = PROVIDER_ID
    override val displayName: String = "S3-Compatible"
    override val capabilities: CloudCapabilities = CloudCapabilities(
        supportsResumableUpload = true,
        supportsQuota = false,
        supportsChecksum = true,
        maxFileSizeBytes = 5L * 1024L * 1024L * 1024L * 1024L, // 5 TB S3 limit
        authType = CloudAuthType.CREDENTIALS
    )

    private data class S3Session(
        val config: CloudConnectionConfig,
        val endpointUrl: HttpUrl,
        val region: String,
        val bucket: String,
        val accessKey: String,
        val secretKey: String,
        val pathStyle: Boolean
    )

    @Volatile
    private var session: S3Session? = null

    private fun requireSession(): CloudResult<S3Session> {
        val current = session
        return if (current == null) {
            CloudResult.Failure(CloudError.AuthExpired("S3 account is not connected."))
        } else {
            CloudResult.Success(current)
        }
    }

    override suspend fun connect(config: CloudConnectionConfig): CloudResult<CloudAccountInfo> =
        withContext(Dispatchers.IO) {
            val endpointRaw = config.credentials[KEY_ENDPOINT]?.trim().orEmpty()
            val region = config.credentials[KEY_REGION]?.trim()?.ifBlank { "us-east-1" } ?: "us-east-1"
            val bucket = config.credentials[KEY_BUCKET]?.trim().orEmpty()
            val accessKey = config.credentials[KEY_ACCESS_KEY]?.trim().orEmpty()
            val secretKey = config.credentials[KEY_SECRET_KEY]?.trim().orEmpty()

            if (endpointRaw.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("S3 endpoint URL is required.")
                )
            }
            val parsedEndpoint = endpointRaw.trimEnd('/').toHttpUrlOrNull()
            if (parsedEndpoint == null || (parsedEndpoint.scheme != "https" && parsedEndpoint.scheme != "http")) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Enter a valid http:// or https:// S3 endpoint URL.")
                )
            }
            if (bucket.isBlank() || bucket.contains('/') || bucket.contains(' ')) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Enter a valid S3 bucket name (without slashes or spaces).")
                )
            }
            if (accessKey.isBlank() || secretKey.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Access Key ID and Secret Access Key are required.")
                )
            }

            val explicitPathStyle = config.credentials[KEY_PATH_STYLE]?.equals("true", ignoreCase = true) == true
            val isIpOrLocal = parsedEndpoint.host == "localhost" ||
                parsedEndpoint.host.matches(Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$"))

            session = S3Session(
                config = config,
                endpointUrl = parsedEndpoint,
                region = region,
                bucket = bucket,
                accessKey = accessKey,
                secretKey = secretKey,
                pathStyle = explicitPathStyle || isIpOrLocal
            )
            testConnection()
        }

    override suspend fun disconnect(): CloudResult<Unit> = withContext(Dispatchers.IO) {
        session = null
        CloudResult.Success(Unit)
    }

    override suspend fun testConnection(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        getAccountInfo()
    }

    override suspend fun getAccountInfo(): CloudResult<CloudAccountInfo> = withContext(Dispatchers.IO) {
        val active = when (val s = requireSession()) {
            is CloudResult.Success -> s.value
            is CloudResult.Failure -> return@withContext s
        }
        try {
            val url = buildS3Url(
                session = active,
                objectKey = null,
                queryParams = listOf("list-type" to "2", "max-keys" to "1")
            )
            val request = buildSignedRequest(
                session = active,
                method = "GET",
                url = url,
                payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
                body = null
            )

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    CloudResult.Success(
                        CloudAccountInfo(
                            accountName = "${active.bucket} (${active.region})",
                            accountDetail = "${active.endpointUrl.host} • ${if (active.pathStyle) "Path-style" else "Virtual-hosted"}",
                            quotaUsedBytes = null,
                            quotaTotalBytes = null
                        )
                    )
                } else {
                    val xmlErr = response.body?.string().orEmpty()
                    CloudResult.Failure(
                        classifyS3Error(
                            statusCode = response.code,
                            responseXml = xmlErr,
                            retryAfterSeconds = CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                        )
                    )
                }
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
        }
    }

    override suspend fun ensureFolder(path: String): CloudResult<CloudRemoteItem> =
        withContext(Dispatchers.IO) {
            val active = when (val s = requireSession()) {
                is CloudResult.Success -> s.value
                is CloudResult.Failure -> return@withContext s
            }
            try {
                val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, path).trim('/')
                if (resolved.isEmpty()) {
                    return@withContext CloudResult.Success(
                        CloudRemoteItem(
                            remoteId = "",
                            name = "/",
                            remotePath = "",
                            isFolder = true,
                            sizeBytes = 0L,
                            modifiedAtMillis = System.currentTimeMillis()
                        )
                    )
                }
                val markerKey = "$resolved/"
                val url = buildS3Url(active, objectKey = markerKey)
                val request = buildSignedRequest(
                    session = active,
                    method = "PUT",
                    url = url,
                    payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
                    body = ByteArray(0).toRequestBody(CloudIoUtils.OCTET_STREAM_MEDIA_TYPE)
                )
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        CloudResult.Success(
                            CloudRemoteItem(
                                remoteId = markerKey,
                                name = resolved.substringAfterLast('/'),
                                remotePath = resolved,
                                isFolder = true,
                                sizeBytes = 0L,
                                modifiedAtMillis = System.currentTimeMillis()
                            )
                        )
                    } else {
                        val errXml = response.body?.string().orEmpty()
                        CloudResult.Failure(
                            classifyS3Error(
                                response.code,
                                errXml,
                                CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
            }
        }

    override suspend fun list(path: String): CloudResult<List<CloudRemoteItem>> =
        withContext(Dispatchers.IO) {
            val active = when (val s = requireSession()) {
                is CloudResult.Success -> s.value
                is CloudResult.Failure -> return@withContext s
            }
            try {
                val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, path).trim('/')
                val prefix = if (resolved.isEmpty()) "" else "$resolved/"
                val params = mutableListOf(
                    "list-type" to "2",
                    "delimiter" to "/"
                )
                if (prefix.isNotEmpty()) {
                    params.add("prefix" to prefix)
                }

                val url = buildS3Url(active, objectKey = null, queryParams = params)
                val request = buildSignedRequest(
                    session = active,
                    method = "GET",
                    url = url,
                    payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
                    body = null
                )

                client.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext CloudResult.Failure(
                            classifyS3Error(
                                response.code,
                                bodyStr,
                                CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                            )
                        )
                    }
                    val items = parseListObjectsV2Xml(bodyStr, prefix)
                    CloudResult.Success(items)
                }
            } catch (t: Throwable) {
                CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
            }
        }

    override suspend fun upload(
        localUri: Uri,
        remotePath: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<CloudUploadResult> = withContext(Dispatchers.IO) {
        val active = when (val s = requireSession()) {
            is CloudResult.Success -> s.value
            is CloudResult.Failure -> return@withContext s
        }
        try {
            val objectKey = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath).trim('/')
            if (objectKey.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Remote object key cannot be empty.")
                )
            }

            val totalSize = CloudIoUtils.resolveUriSize(context, localUri)
            if (totalSize > capabilities.maxFileSizeBytes) {
                return@withContext CloudResult.Failure(
                    CloudError.FileTooLarge(
                        totalSize,
                        capabilities.maxFileSizeBytes,
                        "File size exceeds 5 TB S3 maximum."
                    )
                )
            }

            if (totalSize in 0L..partSizeBytes) {
                uploadSinglePart(active, localUri, objectKey, totalSize, onProgress)
            } else {
                uploadMultipartWithResume(active, localUri, objectKey, totalSize, onProgress)
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
        }
    }

    private suspend fun uploadSinglePart(
        active: S3Session,
        localUri: Uri,
        objectKey: String,
        totalSize: Long,
        onProgress: (Long, Long) -> Unit
    ): CloudResult<CloudUploadResult> {
        val tempFile = File.createTempFile("s3_put_", ".tmp", context.cacheDir)
        try {
            val input = CloudIoUtils.openUriInputStream(context, localUri)
                ?: return CloudResult.Failure(CloudError.NotFound("Cannot open local file: $localUri"))

            val digest = MessageDigest.getInstance("SHA-256")
            var copiedSize = 0L
            input.use { src ->
                FileOutputStream(tempFile).use { dst ->
                    val buf = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
                    var read: Int
                    while (src.read(buf).also { read = it } != -1) {
                        digest.update(buf, 0, read)
                        dst.write(buf, 0, read)
                        copiedSize += read
                    }
                    dst.flush()
                }
            }
            val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
            val actualSize = tempFile.length()

            var attempt = 0
            while (true) {
                attempt++
                val url = buildS3Url(active, objectKey = objectKey)
                val body = StreamingFileRequestBody(CloudIoUtils.OCTET_STREAM_MEDIA_TYPE, tempFile) { written, _ ->
                    onProgress(written, actualSize.coerceAtLeast(written))
                }
                val req = buildSignedRequest(
                    session = active,
                    method = "PUT",
                    url = url,
                    payloadSha256Hex = sha256Hex,
                    body = body,
                    extraHeaders = listOf("content-type" to CloudIoUtils.OCTET_STREAM_MEDIA_TYPE.toString())
                )

                val result: CloudResult<CloudUploadResult> = try {
                    client.newCall(req).execute().use { response ->
                        if (response.isSuccessful) {
                            val eTag = response.header("ETag")?.trim('"') ?: sha256Hex
                            CloudResult.Success(
                                CloudUploadResult(
                                    remoteId = eTag,
                                    remotePath = objectKey,
                                    sizeBytes = if (totalSize >= 0L) totalSize else actualSize,
                                    checksumSha256 = sha256Hex,
                                    resumedFromByte = 0L
                                )
                            )
                        } else {
                            val errXml = response.body?.string().orEmpty()
                            CloudResult.Failure(
                                classifyS3Error(
                                    response.code,
                                    errXml,
                                    CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                                )
                            )
                        }
                    }
                } catch (t: Throwable) {
                    CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
                }

                if (result is CloudResult.Success) return result
                val err = (result as CloudResult.Failure).error
                if (!err.isRetryable || attempt >= maxPartRetries) return result
                delay(retryBaseDelayMs * attempt)
            }
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun uploadMultipartWithResume(
        active: S3Session,
        localUri: Uri,
        objectKey: String,
        knownTotalSize: Long,
        onProgress: (Long, Long) -> Unit
    ): CloudResult<CloudUploadResult> {
        val checkpointKey = "s3_mp_" + CloudIoUtils.sha256Hex(
            "${active.bucket}|$objectKey|$knownTotalSize|$partSizeBytes"
        ).take(24)

        val savedState = checkpointStore.load(active.config.accountId, checkpointKey)
        var currentState: S3MultipartState
        if (savedState != null &&
            savedState.fileSizeBytes == knownTotalSize &&
            savedState.partSizeBytes == partSizeBytes
        ) {
            currentState = savedState
        } else {
            val initResult = createMultipartUpload(active, objectKey)
            if (initResult is CloudResult.Failure) return initResult
            val uploadId = (initResult as CloudResult.Success).value
            currentState = S3MultipartState(
                uploadId = uploadId,
                partSizeBytes = partSizeBytes,
                fileSizeBytes = knownTotalSize,
                completedParts = emptyMap()
            )
            checkpointStore.save(active.config.accountId, checkpointKey, currentState)
        }

        val input = CloudIoUtils.openUriInputStream(context, localUri)
            ?: return CloudResult.Failure(CloudError.NotFound("Cannot open local file: $localUri"))

        val completedParts = currentState.completedParts.toMutableMap()
        var resumedFromByte = 0L
        var totalTransferred = 0L

        input.use { src ->
            var partNumber = 1
            while (true) {
                val existingEtag = completedParts[partNumber]
                if (existingEtag != null) {
                    val skipped = CloudIoUtils.skipFully(src, partSizeBytes)
                    if (skipped <= 0L) break
                    resumedFromByte += skipped
                    totalTransferred += skipped
                    onProgress(totalTransferred, knownTotalSize.coerceAtLeast(totalTransferred))
                    if (skipped < partSizeBytes) break
                    partNumber++
                    continue
                }

                // Stage at most one part (default 5 MB) in a temp file using a 32 KB streaming buffer
                val partFile = File.createTempFile("s3_part_${partNumber}_", ".tmp", context.cacheDir)
                try {
                    val partDigest = MessageDigest.getInstance("SHA-256")
                    var partBytesRead = 0L
                    val buf = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
                    FileOutputStream(partFile).use { partOut ->
                        while (partBytesRead < partSizeBytes) {
                            val maxRead = minOf(buf.size.toLong(), partSizeBytes - partBytesRead).toInt()
                            val read = src.read(buf, 0, maxRead)
                            if (read == -1) break
                            partDigest.update(buf, 0, read)
                            partOut.write(buf, 0, read)
                            partBytesRead += read
                        }
                        partOut.flush()
                    }

                    if (partBytesRead == 0L) {
                        break
                    }

                    val partSha256Hex = partDigest.digest().joinToString("") { "%02x".format(it) }
                    val partResult = uploadSinglePartChunkWithRetry(
                        active = active,
                        objectKey = objectKey,
                        uploadId = currentState.uploadId,
                        partNumber = partNumber,
                        partFile = partFile,
                        partSha256Hex = partSha256Hex,
                        onPartProgress = { written ->
                            val overall = totalTransferred + written
                            onProgress(overall, knownTotalSize.coerceAtLeast(overall))
                        }
                    )

                    when (partResult) {
                        is CloudResult.Success -> {
                            completedParts[partNumber] = partResult.value
                            currentState = currentState.copy(completedParts = completedParts.toMap())
                            checkpointStore.save(active.config.accountId, checkpointKey, currentState)
                            totalTransferred += partBytesRead
                            onProgress(totalTransferred, knownTotalSize.coerceAtLeast(totalTransferred))
                        }
                        is CloudResult.Failure -> {
                            if (partResult.error is CloudError.NotFound) {
                                // Upload session expired on server -> clear stale checkpoint
                                checkpointStore.clear(active.config.accountId, checkpointKey)
                            }
                            return partResult
                        }
                    }

                    if (partBytesRead < partSizeBytes) {
                        break
                    }
                    partNumber++
                } finally {
                    partFile.delete()
                }
            }
        }

        if (completedParts.isEmpty()) {
            return CloudResult.Failure(
                CloudError.InvalidConfiguration("Cannot upload empty multipart object.")
            )
        }

        val completeRes = completeMultipartUpload(active, objectKey, currentState.uploadId, completedParts)
        return when (completeRes) {
            is CloudResult.Success -> {
                checkpointStore.clear(active.config.accountId, checkpointKey)
                CloudResult.Success(
                    CloudUploadResult(
                        remoteId = completeRes.value,
                        remotePath = objectKey,
                        sizeBytes = if (knownTotalSize >= 0L) knownTotalSize else totalTransferred,
                        checksumSha256 = null,
                        resumedFromByte = resumedFromByte
                    )
                )
            }
            is CloudResult.Failure -> {
                if (!completeRes.error.isRetryable) {
                    checkpointStore.clear(active.config.accountId, checkpointKey)
                }
                completeRes
            }
        }
    }

    private suspend fun createMultipartUpload(
        active: S3Session,
        objectKey: String
    ): CloudResult<String> {
        val url = buildS3Url(active, objectKey = objectKey, queryParams = listOf("uploads" to ""))
        val req = buildSignedRequest(
            session = active,
            method = "POST",
            url = url,
            payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
            body = ByteArray(0).toRequestBody(CloudIoUtils.OCTET_STREAM_MEDIA_TYPE)
        )
        return try {
            client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return CloudResult.Failure(
                        classifyS3Error(
                            response.code,
                            bodyStr,
                            CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                        )
                    )
                }
                val uploadId = extractXmlTagValue(bodyStr, "UploadId")
                if (uploadId.isNullOrBlank()) {
                    CloudResult.Failure(CloudError.ServerError(response.code, "Missing UploadId in S3 multipart initiation response."))
                } else {
                    CloudResult.Success(uploadId)
                }
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
        }
    }

    private suspend fun uploadSinglePartChunkWithRetry(
        active: S3Session,
        objectKey: String,
        uploadId: String,
        partNumber: Int,
        partFile: File,
        partSha256Hex: String,
        onPartProgress: (Long) -> Unit
    ): CloudResult<String> {
        var attempt = 0
        while (true) {
            attempt++
            val url = buildS3Url(
                session = active,
                objectKey = objectKey,
                queryParams = listOf(
                    "partNumber" to partNumber.toString(),
                    "uploadId" to uploadId
                )
            )
            val body = StreamingFileRequestBody(CloudIoUtils.OCTET_STREAM_MEDIA_TYPE, partFile) { written, _ ->
                onPartProgress(written)
            }
            val req = buildSignedRequest(
                session = active,
                method = "PUT",
                url = url,
                payloadSha256Hex = partSha256Hex,
                body = body
            )
            val attemptResult: CloudResult<String> = try {
                client.newCall(req).execute().use { response ->
                    if (response.isSuccessful) {
                        val eTag = response.header("ETag")?.trim('"')
                            ?: return CloudResult.Failure(
                                CloudError.ServerError(response.code, "Missing ETag for S3 part $partNumber")
                            )
                        CloudResult.Success(eTag)
                    } else {
                        val errXml = response.body?.string().orEmpty()
                        CloudResult.Failure(
                            classifyS3Error(
                                response.code,
                                errXml,
                                CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
            }

            if (attemptResult is CloudResult.Success) return attemptResult
            val err = (attemptResult as CloudResult.Failure).error
            if (!err.isRetryable || attempt >= maxPartRetries) return attemptResult
            delay(retryBaseDelayMs * attempt)
        }
    }

    private suspend fun completeMultipartUpload(
        active: S3Session,
        objectKey: String,
        uploadId: String,
        completedParts: Map<Int, String>
    ): CloudResult<String> {
        val xmlPayload = buildString {
            append("<CompleteMultipartUpload>")
            completedParts.entries.sortedBy { it.key }.forEach { (partNumber, eTag) ->
                val cleanTag = eTag.trim('"')
                append("<Part>")
                append("<PartNumber>").append(partNumber).append("</PartNumber>")
                append("<ETag>\"").append(cleanTag).append("\"</ETag>")
                append("</Part>")
            }
            append("</CompleteMultipartUpload>")
        }
        val payloadBytes = xmlPayload.toByteArray(Charsets.UTF_8)
        val sha256Hex = AwsSigV4Signer.sha256Hex(payloadBytes)

        var attempt = 0
        while (true) {
            attempt++
            val url = buildS3Url(active, objectKey = objectKey, queryParams = listOf("uploadId" to uploadId))
            val req = buildSignedRequest(
                session = active,
                method = "POST",
                url = url,
                payloadSha256Hex = sha256Hex,
                body = payloadBytes.toRequestBody(CloudIoUtils.XML_MEDIA_TYPE),
                extraHeaders = listOf("content-type" to CloudIoUtils.XML_MEDIA_TYPE.toString())
            )
            val res: CloudResult<String> = try {
                client.newCall(req).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val eTag = extractXmlTagValue(bodyStr, "ETag")?.trim('"')
                            ?: response.header("ETag")?.trim('"')
                            ?: objectKey
                        CloudResult.Success(eTag)
                    } else {
                        CloudResult.Failure(
                            classifyS3Error(
                                response.code,
                                bodyStr,
                                CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
            }

            if (res is CloudResult.Success) return res
            val err = (res as CloudResult.Failure).error
            if (!err.isRetryable || attempt >= maxPartRetries) return res
            delay(retryBaseDelayMs * attempt)
        }
    }

    override suspend fun download(
        remotePath: String,
        destinationUri: Uri,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): CloudResult<Long> = withContext(Dispatchers.IO) {
        val active = when (val s = requireSession()) {
            is CloudResult.Success -> s.value
            is CloudResult.Failure -> return@withContext s
        }
        try {
            val objectKey = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath).trim('/')
            val url = buildS3Url(active, objectKey = objectKey)
            val request = buildSignedRequest(
                session = active,
                method = "GET",
                url = url,
                payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
                body = null
            )

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errXml = response.body?.string().orEmpty()
                    return@withContext CloudResult.Failure(
                        classifyS3Error(
                            response.code,
                            errXml,
                            CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                        )
                    )
                }
                val body = response.body ?: return@withContext CloudResult.Failure(
                    CloudError.ServerError(response.code, "Empty response body from S3.")
                )
                val outStream = CloudIoUtils.openUriOutputStream(context, destinationUri)
                    ?: return@withContext CloudResult.Failure(
                        CloudError.PermissionDenied("Cannot open destination URI: $destinationUri")
                    )
                val total = body.contentLength()
                var copied = 0L
                body.byteStream().use { input ->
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
                CloudResult.Success(copied)
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
        }
    }

    override suspend fun delete(remotePath: String): CloudResult<Unit> = withContext(Dispatchers.IO) {
        val active = when (val s = requireSession()) {
            is CloudResult.Success -> s.value
            is CloudResult.Failure -> return@withContext s
        }
        try {
            val objectKey = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath).trim('/')
            val url = buildS3Url(active, objectKey = objectKey)
            val request = buildSignedRequest(
                session = active,
                method = "DELETE",
                url = url,
                payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
                body = null
            )
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    CloudResult.Success(Unit)
                } else {
                    val errXml = response.body?.string().orEmpty()
                    CloudResult.Failure(
                        classifyS3Error(
                            response.code,
                            errXml,
                            CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                        )
                    )
                }
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
        }
    }

    override suspend fun exists(remotePath: String): CloudResult<Boolean> = withContext(Dispatchers.IO) {
        val active = when (val s = requireSession()) {
            is CloudResult.Success -> s.value
            is CloudResult.Failure -> return@withContext s
        }
        try {
            val objectKey = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath).trim('/')
            val url = buildS3Url(active, objectKey = objectKey)
            val request = buildSignedRequest(
                session = active,
                method = "HEAD",
                url = url,
                payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
                body = null
            )
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    in 200..299 -> CloudResult.Success(true)
                    404 -> CloudResult.Success(false)
                    else -> CloudResult.Failure(
                        classifyS3Error(
                            response.code,
                            response.body?.string().orEmpty(),
                            CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                        )
                    )
                }
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
        }
    }

    private fun buildS3Url(
        session: S3Session,
        objectKey: String?,
        queryParams: List<Pair<String, String>> = emptyList()
    ): HttpUrl {
        val base = session.endpointUrl
        val builder = base.newBuilder()

        if (!session.pathStyle) {
            builder.host("${session.bucket}.${base.host}")
        } else {
            builder.addEncodedPathSegment(AwsSigV4Signer.awsUriEncode(session.bucket, encodeSlash = true))
        }

        val cleanKey = objectKey?.trimStart('/').orEmpty()
        if (cleanKey.isNotEmpty()) {
            val trailingSlash = cleanKey.endsWith("/")
            val segments = cleanKey.split('/').filter { it.isNotEmpty() }
            segments.forEach { seg ->
                builder.addEncodedPathSegment(AwsSigV4Signer.awsUriEncode(seg, encodeSlash = true))
            }
            if (trailingSlash) {
                builder.addEncodedPathSegment("")
            }
        } else if (session.pathStyle) {
            // Ensure path-style bucket root has '/' if needed or clean path
        }

        if (queryParams.isNotEmpty()) {
            val encodedQuery = queryParams.joinToString("&") { (k, v) ->
                val ek = AwsSigV4Signer.awsUriEncode(k, encodeSlash = true)
                val ev = AwsSigV4Signer.awsUriEncode(v, encodeSlash = true)
                "$ek=$ev"
            }
            builder.encodedQuery(encodedQuery)
        }

        return builder.build()
    }

    private fun buildSignedRequest(
        session: S3Session,
        method: String,
        url: HttpUrl,
        payloadSha256Hex: String,
        body: RequestBody?,
        extraHeaders: List<Pair<String, String>> = emptyList()
    ): Request {
        val amzDate = AwsSigV4Signer.formatAmzDate(clock())
        val signed = AwsSigV4Signer.signHttpUrl(
            method = method,
            url = url,
            extraHeaders = extraHeaders,
            payloadSha256Hex = payloadSha256Hex,
            accessKey = session.accessKey,
            secretKey = session.secretKey,
            region = session.region,
            service = "s3",
            amzDate = amzDate
        )

        val builder = Request.Builder()
            .url(url)
            .header("Host", AwsSigV4Signer.hostHeaderValue(url))
            .header("x-amz-date", signed.amzDate)
            .header("x-amz-content-sha256", signed.payloadSha256)
            .header("Authorization", signed.authorizationHeader)

        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        builder.method(method, body)
        return builder.build()
    }

    private fun classifyS3Error(
        statusCode: Int,
        responseXml: String,
        retryAfterSeconds: Long?
    ): CloudError {
        val code = extractXmlTagValue(responseXml, "Code")?.trim()
        val msg = extractXmlTagValue(responseXml, "Message")?.trim()
        val displayMsg = listOfNotNull(code, msg).joinToString(": ").ifBlank { null }

        return when (code) {
            "InvalidAccessKeyId",
            "SignatureDoesNotMatch",
            "ExpiredToken",
            "TokenRefreshRequired",
            "AuthorizationHeaderMalformed" -> CloudError.AuthExpired(
                displayMsg ?: "S3 credentials or signature rejected."
            )
            "AccessDenied",
            "AccountProblem",
            "AllAccessDisabled" -> CloudError.PermissionDenied(
                displayMsg ?: "Access denied by S3 bucket policy or credentials."
            )
            "NoSuchBucket",
            "NoSuchKey",
            "NoSuchUpload" -> CloudError.NotFound(
                displayMsg ?: "S3 bucket, object, or multipart upload not found."
            )
            "EntityTooLarge",
            "MaxMessageLengthExceeded" -> CloudError.FileTooLarge(
                -1L,
                capabilities.maxFileSizeBytes,
                displayMsg ?: "Object exceeds maximum allowed S3 upload size."
            )
            "QuotaExceeded" -> CloudError.QuotaExceeded(
                displayMsg ?: "S3 storage quota exceeded."
            )
            "SlowDown",
            "RequestLimitExceeded",
            "TooManyRequests" -> CloudError.RateLimited(
                retryAfterSeconds = retryAfterSeconds,
                message = displayMsg ?: "S3 rate limited. Retrying..."
            )
            "ServiceUnavailable",
            "InternalError" -> CloudError.ServerError(
                httpCode = statusCode,
                message = displayMsg ?: "S3 service error (HTTP $statusCode)."
            )
            "RequestTimeout" -> CloudError.Timeout(
                displayMsg ?: "S3 request timed out."
            )
            else -> CloudErrorClassifier.fromHttpStatus(statusCode, displayMsg, retryAfterSeconds)
        }
    }

    private fun parseListObjectsV2Xml(xml: String, requestedPrefix: String): List<CloudRemoteItem> {
        if (xml.isBlank()) return emptyList()
        val items = mutableListOf<CloudRemoteItem>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var inContents = false
        var inCommonPrefixes = false
        var key = ""
        var lastModifiedMillis = 0L
        var eTag: String? = null
        var sizeBytes = 0L
        var prefixValue = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "Contents" -> {
                            inContents = true
                            key = ""
                            lastModifiedMillis = 0L
                            eTag = null
                            sizeBytes = 0L
                        }
                        "CommonPrefixes" -> {
                            inCommonPrefixes = true
                            prefixValue = ""
                        }
                        "Key" -> if (inContents) key = parser.nextText().trim()
                        "LastModified" -> if (inContents) lastModifiedMillis = parseIsoDateMillis(parser.nextText().trim())
                        "ETag" -> if (inContents) eTag = parser.nextText().trim().trim('"').ifBlank { null }
                        "Size" -> if (inContents) sizeBytes = parser.nextText().trim().toLongOrNull() ?: 0L
                        "Prefix" -> if (inCommonPrefixes) prefixValue = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "Contents" -> {
                            if (inContents && key.isNotEmpty() && key != requestedPrefix && !key.endsWith("/")) {
                                items.add(
                                    CloudRemoteItem(
                                        remoteId = eTag ?: key,
                                        name = key.substringAfterLast('/'),
                                        remotePath = key,
                                        isFolder = false,
                                        sizeBytes = sizeBytes,
                                        modifiedAtMillis = lastModifiedMillis
                                    )
                                )
                            }
                            inContents = false
                        }
                        "CommonPrefixes" -> {
                            val cleanDir = prefixValue.trimEnd('/')
                            if (inCommonPrefixes && cleanDir.isNotEmpty()) {
                                items.add(
                                    CloudRemoteItem(
                                        remoteId = prefixValue,
                                        name = cleanDir.substringAfterLast('/'),
                                        remotePath = cleanDir,
                                        isFolder = true,
                                        sizeBytes = 0L,
                                        modifiedAtMillis = 0L
                                    )
                                )
                            }
                            inCommonPrefixes = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return items.sortedWith(compareBy<CloudRemoteItem> { !it.isFolder }.thenBy { it.name.lowercase() })
    }

    private fun extractXmlTagValue(xml: String, tagName: String): String? {
        if (xml.isBlank()) return null
        return try {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(StringReader(xml))
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == tagName) {
                    return parser.nextText()
                }
                eventType = parser.next()
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseIsoDateMillis(raw: String): Long {
        if (raw.isBlank()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val date = sdf.parse(raw)
                if (date != null) return date.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }
}
