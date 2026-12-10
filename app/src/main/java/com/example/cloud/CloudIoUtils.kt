package com.example.cloud

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal object CloudIoUtils {

    const val STREAM_BUFFER_SIZE = 32 * 1024 // 32 KB streaming buffer

    val OCTET_STREAM_MEDIA_TYPE: MediaType = "application/octet-stream".toMediaType()
    val XML_MEDIA_TYPE: MediaType = "application/xml; charset=utf-8".toMediaType()

    fun resolveRemotePath(basePath: String, remotePath: String): String {
        val cleanBase = sanitizeRelativePath(basePath).trimEnd('/')
        val cleanPath = sanitizeRelativePath(remotePath)

        return when {
            cleanBase.isEmpty() -> cleanPath
            cleanPath.isEmpty() -> cleanBase
            cleanPath == cleanBase || cleanPath.startsWith("$cleanBase/") -> cleanPath
            else -> "$cleanBase/$cleanPath"
        }
    }

    fun sanitizeRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/').trim()
        if (normalized.contains('\u0000')) {
            throw SecurityException("Illegal null byte in remote path")
        }
        val segments = normalized.split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) {
            throw SecurityException("Invalid path traversal '..' in remote path: $raw")
        }
        return segments.joinToString("/")
    }

    fun openUriInputStream(context: Context, uri: Uri): InputStream? {
        return if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val file = File(uri.path!!)
            if (file.exists() && file.isFile) file.inputStream() else null
        } else {
            context.contentResolver.openInputStream(uri)
        }
    }

    fun openUriOutputStream(context: Context, uri: Uri): OutputStream? {
        return if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val outFile = File(uri.path!!)
            outFile.parentFile?.mkdirs()
            outFile.outputStream()
        } else {
            context.contentResolver.openOutputStream(uri)
        }
    }

    fun resolveUriSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val file = File(uri.path!!)
            return if (file.exists()) file.length() else -1L
        }
        try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length >= 0L) return afd.length
            }
        } catch (_: Exception) {
        }
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) {
                            return cursor.getLong(idx)
                        }
                    }
                }
        } catch (_: Exception) {
        }
        return -1L
    }

    fun skipFully(input: InputStream, bytesToSkip: Long): Long {
        if (bytesToSkip <= 0L) return 0L
        var remaining = bytesToSkip
        val scratch = ByteArray(STREAM_BUFFER_SIZE)
        while (remaining > 0L) {
            val chunk = minOf(remaining, scratch.size.toLong()).toInt()
            val read = input.read(scratch, 0, chunk)
            if (read == -1) break
            remaining -= read
        }
        return bytesToSkip - remaining
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.toHexString()
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }

    /**
     * Builds an OkHttpClient with strict system certificate validation by default.
     * Only configures a per-account self-signed trust manager when [allowSelfSigned] is explicitly true.
     */
    fun buildOkHttpClient(
        allowSelfSigned: Boolean = false,
        connectTimeoutSeconds: Long = 20L,
        readTimeoutSeconds: Long = 120L,
        writeTimeoutSeconds: Long = 120L
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(false)

        if (allowSelfSigned) {
            val trustAllManager = createPermissiveTrustManager()
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAllManager)
            builder.hostnameVerifier(HostnameVerifier { _, _ -> true })
        }

        return builder.build()
    }

    fun createSystemTrustManager(): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    fun createPermissiveTrustManager(): X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    fun classifyThrowable(throwable: Throwable, fallbackMessage: String? = null): CloudError {
        if (isTlsCertificateFailure(throwable)) {
            return CloudError.PermissionDenied(
                "TLS certificate verification failed (self-signed or untrusted certificate). Only enable 'Allow self-signed certificate' if you explicitly trust this server.",
                throwable
            )
        }
        return CloudErrorClassifier.fromThrowable(throwable, fallbackMessage)
    }

    private fun isTlsCertificateFailure(throwable: Throwable): Boolean {
        var cur: Throwable? = throwable
        while (cur != null) {
            if (cur is SSLHandshakeException || cur is SSLPeerUnverifiedException || cur is CertificateException) {
                return true
            }
            if (cur is SSLException && cur.message?.contains("trust", ignoreCase = true) == true) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    fun parseRetryAfterSeconds(headerValue: String?): Long? {
        return headerValue?.trim()?.toLongOrNull()
    }
}

internal class StreamingInputRequestBody(
    private val mediaType: MediaType,
    private val contentLengthBytes: Long,
    private val inputProvider: () -> InputStream?,
    private val onBytesWritten: ((bytesWritten: Long, totalBytes: Long) -> Unit)? = null
) : RequestBody() {

    override fun contentType(): MediaType = mediaType

    override fun contentLength(): Long = if (contentLengthBytes >= 0L) contentLengthBytes else -1L

    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        val stream = inputProvider()
            ?: throw java.io.FileNotFoundException("Unable to open input stream for streaming upload")
        var transferred = 0L
        stream.use { input ->
            val buffer = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                sink.write(buffer, 0, read)
                transferred += read
                onBytesWritten?.invoke(transferred, contentLengthBytes.coerceAtLeast(transferred))
            }
            sink.flush()
        }
    }
}

internal class StreamingFileRequestBody(
    private val mediaType: MediaType,
    private val file: File,
    private val onBytesWritten: ((bytesWritten: Long, totalBytes: Long) -> Unit)? = null
) : RequestBody() {

    override fun contentType(): MediaType = mediaType

    override fun contentLength(): Long = file.length()

    override fun writeTo(sink: BufferedSink) {
        val total = file.length()
        var transferred = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(CloudIoUtils.STREAM_BUFFER_SIZE)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                sink.write(buffer, 0, read)
                transferred += read
                onBytesWritten?.invoke(transferred, total.coerceAtLeast(transferred))
            }
            sink.flush()
        }
    }
}
