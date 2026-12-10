package com.example.cloud

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * WebDAV cloud storage provider (Nextcloud, ownCloud, Synology/QNAP NAS, Apache/Nginx WebDAV).
 * Uses OkHttp with streaming I/O, strict HTTPS certificate validation by default,
 * and an explicit per-account opt-in for self-signed certificates.
 */
class WebDavCloudProvider(
    private val context: Context,
    private val clientFactory: (allowSelfSigned: Boolean) -> OkHttpClient = { allowSelfSigned ->
        CloudIoUtils.buildOkHttpClient(allowSelfSigned = allowSelfSigned)
    }
) : CloudProvider {

    companion object {
        const val PROVIDER_ID = "webdav"

        const val KEY_SERVER_URL = "server_url"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD = "password"
        const val KEY_ALLOW_SELF_SIGNED = "allow_self_signed"

        private val PROPFIND_QUOTA_BODY = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:displayname/>
                <d:quota-used-bytes/>
                <d:quota-available-bytes/>
                <d:resourcetype/>
              </d:prop>
            </d:propfind>
        """.trimIndent()

        private val PROPFIND_LIST_BODY = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:displayname/>
                <d:getcontentlength/>
                <d:getlastmodified/>
                <d:getetag/>
                <d:resourcetype/>
              </d:prop>
            </d:propfind>
        """.trimIndent()

        fun descriptor(): CloudProviderDescriptor = CloudProviderDescriptor(
            id = PROVIDER_ID,
            displayName = "WebDAV (Nextcloud / ownCloud / NAS)",
            description = "Connect to Nextcloud, ownCloud, Synology, or any standard WebDAV server",
            authType = CloudAuthType.CREDENTIALS,
            debugOnly = false,
            create = { ctx -> WebDavCloudProvider(ctx) }
        )
    }

    override val id: String = PROVIDER_ID
    override val displayName: String = "WebDAV"
    override val capabilities: CloudCapabilities = CloudCapabilities(
        supportsResumableUpload = false,
        supportsQuota = true,
        supportsChecksum = false,
        maxFileSizeBytes = 50L * 1024L * 1024L * 1024L, // 50 GB practical streaming cap
        authType = CloudAuthType.CREDENTIALS
    )

    private data class WebDavSession(
        val config: CloudConnectionConfig,
        val baseUrl: HttpUrl,
        val username: String,
        val authHeader: String,
        val allowSelfSigned: Boolean,
        val client: OkHttpClient
    )

    @Volatile
    private var session: WebDavSession? = null

    private fun requireSession(): CloudResult<WebDavSession> {
        val current = session
        return if (current == null) {
            CloudResult.Failure(CloudError.AuthExpired("WebDAV account is not connected."))
        } else {
            CloudResult.Success(current)
        }
    }

    override suspend fun connect(config: CloudConnectionConfig): CloudResult<CloudAccountInfo> =
        withContext(Dispatchers.IO) {
            val rawUrl = config.credentials[KEY_SERVER_URL]?.trim().orEmpty()
            val username = config.credentials[KEY_USERNAME]?.trim().orEmpty()
            val password = config.credentials[KEY_PASSWORD].orEmpty()
            val allowSelfSigned = config.credentials[KEY_ALLOW_SELF_SIGNED]
                ?.equals("true", ignoreCase = true) == true

            if (rawUrl.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("WebDAV server URL is required.")
                )
            }
            val parsedUrl = rawUrl.trimEnd('/').let { "$it/" }.toHttpUrlOrNull()
            if (parsedUrl == null || (parsedUrl.scheme != "https" && parsedUrl.scheme != "http")) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Enter a valid http:// or https:// WebDAV server URL.")
                )
            }
            if (username.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("WebDAV username is required.")
                )
            }
            if (password.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("WebDAV password or app password is required.")
                )
            }

            val newSession = WebDavSession(
                config = config,
                baseUrl = parsedUrl,
                username = username,
                authHeader = Credentials.basic(username, password, Charsets.UTF_8),
                allowSelfSigned = allowSelfSigned,
                client = clientFactory(allowSelfSigned)
            )
            session = newSession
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
            val request = Request.Builder()
                .url(active.baseUrl)
                .header("Authorization", active.authHeader)
                .header("Depth", "0")
                .method("PROPFIND", PROPFIND_QUOTA_BODY.toRequestBody(CloudIoUtils.XML_MEDIA_TYPE))
                .build()

            active.client.newCall(request).execute().use { response ->
                if (response.code == 200 || response.code == 207) {
                    val xml = response.body?.string().orEmpty()
                    val parsed = parsePropfindResponses(xml, active.baseUrl).firstOrNull()
                    val used = parsed?.quotaUsedBytes
                    val avail = parsed?.quotaAvailableBytes
                    val total = if (used != null && avail != null && used >= 0L && avail >= 0L) {
                        used + avail
                    } else null

                    val tlsBadge = if (active.allowSelfSigned && active.baseUrl.isHttps) {
                        "Self-signed TLS"
                    } else if (active.baseUrl.isHttps) {
                        "TLS verified"
                    } else {
                        "HTTP"
                    }

                    CloudResult.Success(
                        CloudAccountInfo(
                            accountName = "${active.username}@${active.baseUrl.host}",
                            accountDetail = "${active.baseUrl.host} • $tlsBadge",
                            quotaUsedBytes = used,
                            quotaTotalBytes = total
                        )
                    )
                } else {
                    val bodyMsg = response.body?.string()?.take(300)
                    CloudResult.Failure(
                        CloudErrorClassifier.fromHttpStatus(
                            statusCode = response.code,
                            bodyMessage = bodyMsg,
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
                val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, path)
                if (resolved.isBlank()) {
                    return@withContext CloudResult.Success(
                        CloudRemoteItem(
                            remoteId = "/",
                            name = "/",
                            remotePath = "",
                            isFolder = true,
                            sizeBytes = 0L,
                            modifiedAtMillis = System.currentTimeMillis()
                        )
                    )
                }

                val segments = resolved.split('/').filter { it.isNotEmpty() }
                var cumulativePath = ""
                for (segment in segments) {
                    cumulativePath = if (cumulativePath.isEmpty()) segment else "$cumulativePath/$segment"
                    val dirUrl = buildTargetUrl(active.baseUrl, cumulativePath, isDirectory = true)
                    val mkcolReq = Request.Builder()
                        .url(dirUrl)
                        .header("Authorization", active.authHeader)
                        .method("MKCOL", ByteArray(0).toRequestBody(null))
                        .build()

                    active.client.newCall(mkcolReq).execute().use { response ->
                        when (response.code) {
                            200, 201, 204, 301, 405 -> Unit // Created or already exists
                            else -> {
                                val errBody = response.body?.string()?.take(300)
                                return@withContext CloudResult.Failure(
                                    CloudErrorClassifier.fromHttpStatus(
                                        response.code,
                                        errBody,
                                        CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                                    )
                                )
                            }
                        }
                    }
                }

                CloudResult.Success(
                    CloudRemoteItem(
                        remoteId = resolved,
                        name = segments.lastOrNull() ?: "/",
                        remotePath = resolved,
                        isFolder = true,
                        sizeBytes = 0L,
                        modifiedAtMillis = System.currentTimeMillis()
                    )
                )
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
                val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, path)
                val targetUrl = buildTargetUrl(active.baseUrl, resolved, isDirectory = true)

                val request = Request.Builder()
                    .url(targetUrl)
                    .header("Authorization", active.authHeader)
                    .header("Depth", "1")
                    .method("PROPFIND", PROPFIND_LIST_BODY.toRequestBody(CloudIoUtils.XML_MEDIA_TYPE))
                    .build()

                active.client.newCall(request).execute().use { response ->
                    if (response.code != 200 && response.code != 207) {
                        val errBody = response.body?.string()?.take(300)
                        return@withContext CloudResult.Failure(
                            CloudErrorClassifier.fromHttpStatus(
                                response.code,
                                errBody,
                                CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                            )
                        )
                    }

                    val xml = response.body?.string().orEmpty()
                    val requestedNormalizedPath = normalizeEncodedPath(targetUrl.encodedPath)
                    val baseNormalizedPath = normalizeEncodedPath(active.baseUrl.encodedPath)

                    val entries = parsePropfindResponses(xml, active.baseUrl)
                        .filter { entry ->
                            normalizeEncodedPath(entry.hrefPath) != requestedNormalizedPath
                        }
                        .map { entry ->
                            val decodedFull = decodePath(entry.hrefPath)
                            val decodedBase = decodePath(baseNormalizedPath)
                            val relPath = if (decodedBase != "/" && decodedFull.startsWith("$decodedBase/")) {
                                decodedFull.removePrefix("$decodedBase/").trim('/')
                            } else {
                                decodedFull.trim('/')
                            }
                            val fallbackName = relPath.substringAfterLast('/', relPath)
                            val itemName = entry.displayName?.takeIf { it.isNotBlank() } ?: fallbackName
                            CloudRemoteItem(
                                remoteId = entry.eTag ?: relPath,
                                name = itemName,
                                remotePath = relPath,
                                isFolder = entry.isCollection,
                                sizeBytes = if (entry.isCollection) 0L else entry.contentLength.coerceAtLeast(0L),
                                modifiedAtMillis = entry.lastModifiedMillis,
                                checksumSha256 = null
                            )
                        }
                        .sortedWith(compareBy<CloudRemoteItem> { !it.isFolder }.thenBy { it.name.lowercase() })

                    CloudResult.Success(entries)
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
            val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath)
            if (resolved.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Remote file path cannot be empty.")
                )
            }

            val totalSize = CloudIoUtils.resolveUriSize(context, localUri)
            if (totalSize > capabilities.maxFileSizeBytes) {
                return@withContext CloudResult.Failure(
                    CloudError.FileTooLarge(
                        totalSize,
                        capabilities.maxFileSizeBytes,
                        "File size ($totalSize bytes) exceeds max WebDAV upload size."
                    )
                )
            }

            // Ensure parent directory exists before PUT
            val parentFolder = resolved.substringBeforeLast('/', "")
            if (parentFolder.isNotEmpty()) {
                val folderRes = ensureFolder(parentFolder)
                if (folderRes is CloudResult.Failure) {
                    return@withContext folderRes
                }
            }

            // Verify source stream opens cleanly before hitting network
            val probeStream = CloudIoUtils.openUriInputStream(context, localUri)
                ?: return@withContext CloudResult.Failure(
                    CloudError.NotFound("Cannot open local file for upload: $localUri")
                )
            probeStream.close()

            var uploadedBytes = 0L
            val streamingBody = StreamingInputRequestBody(
                mediaType = CloudIoUtils.OCTET_STREAM_MEDIA_TYPE,
                contentLengthBytes = totalSize,
                inputProvider = { CloudIoUtils.openUriInputStream(context, localUri) },
                onBytesWritten = { transferred, expectedTotal ->
                    uploadedBytes = transferred
                    onProgress(transferred, expectedTotal)
                }
            )

            val fileUrl = buildTargetUrl(active.baseUrl, resolved, isDirectory = false)
            val putRequest = Request.Builder()
                .url(fileUrl)
                .header("Authorization", active.authHeader)
                .put(streamingBody)
                .build()

            active.client.newCall(putRequest).execute().use { response ->
                if (response.isSuccessful) {
                    val eTag = response.header("ETag")?.trim('"')
                    CloudResult.Success(
                        CloudUploadResult(
                            remoteId = eTag ?: resolved,
                            remotePath = resolved,
                            sizeBytes = if (totalSize >= 0L) totalSize else uploadedBytes,
                            checksumSha256 = null,
                            resumedFromByte = 0L
                        )
                    )
                } else {
                    val errBody = response.body?.string()?.take(300)
                    CloudResult.Failure(
                        CloudErrorClassifier.fromHttpStatus(
                            response.code,
                            errBody,
                            CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                        )
                    )
                }
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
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
            val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath)
            val fileUrl = buildTargetUrl(active.baseUrl, resolved, isDirectory = false)
            val getRequest = Request.Builder()
                .url(fileUrl)
                .header("Authorization", active.authHeader)
                .get()
                .build()

            active.client.newCall(getRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string()?.take(300)
                    return@withContext CloudResult.Failure(
                        CloudErrorClassifier.fromHttpStatus(
                            response.code,
                            errBody,
                            CloudIoUtils.parseRetryAfterSeconds(response.header("Retry-After"))
                        )
                    )
                }
                val body = response.body ?: return@withContext CloudResult.Failure(
                    CloudError.ServerError(response.code, "Empty response body from WebDAV server.")
                )
                val outStream = CloudIoUtils.openUriOutputStream(context, destinationUri)
                    ?: return@withContext CloudResult.Failure(
                        CloudError.PermissionDenied("Cannot open destination URI: $destinationUri")
                    )

                val total = body.contentLength()
                var copied = 0L
                body.byteStream().use { input ->
                    outStream.use { output ->
                        val buffer = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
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
            val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath)
            val targetUrl = buildTargetUrl(active.baseUrl, resolved, isDirectory = false)
            val request = Request.Builder()
                .url(targetUrl)
                .header("Authorization", active.authHeader)
                .delete()
                .build()

            active.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    CloudResult.Success(Unit)
                } else {
                    val errBody = response.body?.string()?.take(300)
                    CloudResult.Failure(
                        CloudErrorClassifier.fromHttpStatus(
                            response.code,
                            errBody,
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
            val resolved = CloudIoUtils.resolveRemotePath(active.config.remoteBasePath, remotePath)
            val targetUrl = buildTargetUrl(active.baseUrl, resolved, isDirectory = false)
            val headRequest = Request.Builder()
                .url(targetUrl)
                .header("Authorization", active.authHeader)
                .head()
                .build()

            active.client.newCall(headRequest).execute().use { response ->
                when (response.code) {
                    in 200..299 -> CloudResult.Success(true)
                    404 -> CloudResult.Success(false)
                    405 -> {
                        // Some WebDAV servers reject HEAD on collections; fall back to PROPFIND Depth: 0
                        val propReq = Request.Builder()
                            .url(targetUrl)
                            .header("Authorization", active.authHeader)
                            .header("Depth", "0")
                            .method("PROPFIND", PROPFIND_QUOTA_BODY.toRequestBody(CloudIoUtils.XML_MEDIA_TYPE))
                            .build()
                        active.client.newCall(propReq).execute().use { propResp ->
                            when (propResp.code) {
                                200, 207 -> CloudResult.Success(true)
                                404 -> CloudResult.Success(false)
                                else -> CloudResult.Failure(
                                    CloudErrorClassifier.fromHttpStatus(propResp.code, null)
                                )
                            }
                        }
                    }
                    else -> CloudResult.Failure(
                        CloudErrorClassifier.fromHttpStatus(response.code, response.body?.string()?.take(200))
                    )
                }
            }
        } catch (t: Throwable) {
            CloudResult.Failure(CloudIoUtils.classifyThrowable(t))
        }
    }

    private fun buildTargetUrl(baseUrl: HttpUrl, relativePath: String, isDirectory: Boolean): HttpUrl {
        val builder = baseUrl.newBuilder()
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        segments.forEach { builder.addPathSegment(it) }
        if (isDirectory && segments.isNotEmpty()) {
            builder.addPathSegment("")
        }
        return builder.build()
    }

    private fun normalizeEncodedPath(pathOrUrl: String): String {
        val parsed = pathOrUrl.toHttpUrlOrNull()?.encodedPath ?: pathOrUrl
        val trimmed = parsed.trimEnd('/')
        return if (trimmed.isEmpty()) "/" else trimmed
    }

    private fun decodePath(raw: String): String {
        val pathOnly = raw.toHttpUrlOrNull()?.encodedPath ?: raw
        return try {
            URLDecoder.decode(pathOnly.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            pathOnly
        }
    }

    private data class PropfindEntry(
        val hrefPath: String,
        val displayName: String?,
        val contentLength: Long,
        val lastModifiedMillis: Long,
        val eTag: String?,
        val isCollection: Boolean,
        val quotaUsedBytes: Long?,
        val quotaAvailableBytes: Long?
    )

    private fun parsePropfindResponses(xml: String, baseUrl: HttpUrl): List<PropfindEntry> {
        if (xml.isBlank()) return emptyList()
        val results = mutableListOf<PropfindEntry>()
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var inResponse = false
        var inResourceType = false
        var href = ""
        var displayName: String? = null
        var contentLength = 0L
        var lastModifiedMillis = 0L
        var eTag: String? = null
        var isCollection = false
        var quotaUsed: Long? = null
        var quotaAvailable: Long? = null

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase(Locale.US).orEmpty()
                    when (tag) {
                        "response" -> {
                            inResponse = true
                            inResourceType = false
                            href = ""
                            displayName = null
                            contentLength = 0L
                            lastModifiedMillis = 0L
                            eTag = null
                            isCollection = false
                            quotaUsed = null
                            quotaAvailable = null
                        }
                        "resourcetype" -> if (inResponse) inResourceType = true
                        "collection" -> if (inResponse && inResourceType) isCollection = true
                        "href" -> if (inResponse) {
                            val rawHref = parser.nextText().trim()
                            href = rawHref.toHttpUrlOrNull()?.encodedPath ?: rawHref
                            if (href.isBlank()) href = baseUrl.encodedPath
                        }
                        "displayname" -> if (inResponse) {
                            displayName = parser.nextText().trim().ifBlank { null }
                        }
                        "getcontentlength" -> if (inResponse) {
                            contentLength = parser.nextText().trim().toLongOrNull() ?: 0L
                        }
                        "getlastmodified" -> if (inResponse) {
                            lastModifiedMillis = parseHttpDateMillis(parser.nextText().trim())
                        }
                        "getetag" -> if (inResponse) {
                            eTag = parser.nextText().trim().trim('"').ifBlank { null }
                        }
                        "quota-used-bytes" -> if (inResponse) {
                            quotaUsed = parser.nextText().trim().toLongOrNull()
                        }
                        "quota-available-bytes" -> if (inResponse) {
                            quotaAvailable = parser.nextText().trim().toLongOrNull()
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name?.lowercase(Locale.US).orEmpty()
                    if (tag == "resourcetype") {
                        inResourceType = false
                    } else if (tag == "response" && inResponse) {
                        results.add(
                            PropfindEntry(
                                hrefPath = href,
                                displayName = displayName,
                                contentLength = contentLength,
                                lastModifiedMillis = lastModifiedMillis,
                                eTag = eTag,
                                isCollection = isCollection,
                                quotaUsedBytes = quotaUsed,
                                quotaAvailableBytes = quotaAvailable
                            )
                        )
                        inResponse = false
                    }
                }
            }
            eventType = parser.next()
        }
        return results
    }

    private fun parseHttpDateMillis(dateStr: String): Long {
        if (dateStr.isBlank()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        )
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }
                val parsed = sdf.parse(dateStr)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }
}
