package com.example.cloud

import okhttp3.HttpUrl
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.TreeMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class AwsSigV4Result(
    val authorizationHeader: String,
    val amzDate: String,
    val payloadSha256: String,
    val signedHeaders: String,
    val canonicalRequest: String,
    val stringToSign: String,
    val signature: String
)

/**
 * Pure-Kotlin AWS Signature Version 4 (AWS4-HMAC-SHA256) request signer.
 * Compatible with AWS S3, Cloudflare R2, Backblaze B2 S3 API, Wasabi, and MinIO,
 * and verified against official AWS SigV4 test vectors.
 */
object AwsSigV4Signer {

    const val EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    const val UNSIGNED_PAYLOAD = "UNSIGNED-PAYLOAD"

    fun formatAmzDate(date: Date = Date()): String {
        val sdf = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(date)
    }

    /**
     * Strict RFC 3986 percent-encoding as specified by AWS SigV4:
     * unreserved = ALPHA / DIGIT / "-" / "." / "_" / "~"
     */
    fun awsUriEncode(input: String, encodeSlash: Boolean = true): String {
        val bytes = input.toByteArray(StandardCharsets.UTF_8)
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val ch = b.toInt() and 0xFF
            val isUnreserved = (ch in 'A'.code..'Z'.code) ||
                (ch in 'a'.code..'z'.code) ||
                (ch in '0'.code..'9'.code) ||
                ch == '-'.code || ch == '_'.code || ch == '.'.code || ch == '~'.code
            if (isUnreserved) {
                out.append(ch.toChar())
            } else if (ch == '/'.code && !encodeSlash) {
                out.append('/')
            } else {
                out.append('%')
                out.append("0123456789ABCDEF"[ch ushr 4])
                out.append("0123456789ABCDEF"[ch and 0x0F])
            }
        }
        return out.toString()
    }

    fun hostHeaderValue(url: HttpUrl): String {
        val isDefaultPort = (url.scheme == "http" && url.port == 80) ||
            (url.scheme == "https" && url.port == 443)
        return if (isDefaultPort) url.host else "${url.host}:${url.port}"
    }

    /**
     * Signs an HTTP request represented by explicit components.
     * Useful both for OkHttp requests and official AWS SigV4 test-suite verification.
     */
    fun sign(
        method: String,
        canonicalUri: String,
        queryParams: List<Pair<String, String>>,
        headers: List<Pair<String, String>>,
        payloadSha256Hex: String,
        accessKey: String,
        secretKey: String,
        region: String,
        service: String = "s3",
        amzDate: String = formatAmzDate(),
        doubleEncodeQueryValues: Boolean = false
    ): AwsSigV4Result {
        val normalizedMethod = method.uppercase(Locale.US)
        val normUri = canonicalUri.ifBlank { "/" }
        val dateStamp = amzDate.substring(0, 8)
        val credentialScope = "$dateStamp/$region/$service/aws4_request"

        // 1. Canonical Query String
        val encodedPairs = queryParams.map { (k, v) ->
            val encK = awsUriEncode(k, encodeSlash = true)
            val encV = if (doubleEncodeQueryValues) {
                awsUriEncode(awsUriEncode(v, encodeSlash = true), encodeSlash = true)
            } else {
                awsUriEncode(v, encodeSlash = true)
            }
            encK to encV
        }.sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })

        val canonicalQuery = encodedPairs.joinToString("&") { (k, v) -> "$k=$v" }

        // 2. Canonical Headers & Signed Headers
        val headerMap = TreeMap<String, MutableList<String>>()
        for ((rawName, rawValue) in headers) {
            val lowerName = rawName.trim().lowercase(Locale.US)
            if (lowerName.isEmpty()) continue
            val collapsedVal = collapseHeaderSpaces(rawValue)
            headerMap.getOrPut(lowerName) { mutableListOf() }.add(collapsedVal)
        }

        val canonicalHeadersBuilder = StringBuilder()
        val signedHeaderNames = mutableListOf<String>()
        for ((name, values) in headerMap) {
            signedHeaderNames.add(name)
            canonicalHeadersBuilder.append(name)
                .append(':')
                .append(values.joinToString(","))
                .append('\n')
        }
        val signedHeaders = signedHeaderNames.joinToString(";")

        // 3. Canonical Request
        val canonicalRequest = buildString {
            append(normalizedMethod).append('\n')
            append(normUri).append('\n')
            append(canonicalQuery).append('\n')
            append(canonicalHeadersBuilder.toString()).append('\n')
            append(signedHeaders).append('\n')
            append(payloadSha256Hex)
        }

        // 4. String to Sign
        val canonicalRequestHash = sha256Hex(canonicalRequest.toByteArray(StandardCharsets.UTF_8))
        val stringToSign = buildString {
            append("AWS4-HMAC-SHA256").append('\n')
            append(amzDate).append('\n')
            append(credentialScope).append('\n')
            append(canonicalRequestHash)
        }

        // 5. Signing Key & Signature
        val signingKey = deriveSigningKey(secretKey, dateStamp, region, service)
        val signature = hmacSha256(signingKey, stringToSign.toByteArray(StandardCharsets.UTF_8)).toHex()

        val authHeader = "AWS4-HMAC-SHA256 Credential=$accessKey/$credentialScope, " +
            "SignedHeaders=$signedHeaders, Signature=$signature"

        return AwsSigV4Result(
            authorizationHeader = authHeader,
            amzDate = amzDate,
            payloadSha256 = payloadSha256Hex,
            signedHeaders = signedHeaders,
            canonicalRequest = canonicalRequest,
            stringToSign = stringToSign,
            signature = signature
        )
    }

    /**
     * Convenience helper for signing OkHttp [HttpUrl] requests for S3-compatible APIs.
     * Note: [HttpUrl] must already be constructed with AWS RFC 3986 segment encoding.
     */
    fun signHttpUrl(
        method: String,
        url: HttpUrl,
        extraHeaders: List<Pair<String, String>> = emptyList(),
        payloadSha256Hex: String,
        accessKey: String,
        secretKey: String,
        region: String,
        service: String = "s3",
        amzDate: String = formatAmzDate()
    ): AwsSigV4Result {
        val canonicalUri = url.encodedPath.ifBlank { "/" }
        val queryParams = (0 until url.querySize).map { idx ->
            url.queryParameterName(idx) to (url.queryParameterValue(idx) ?: "")
        }

        val allHeaders = mutableListOf<Pair<String, String>>(
            "host" to hostHeaderValue(url),
            "x-amz-date" to amzDate,
            "x-amz-content-sha256" to payloadSha256Hex
        )
        allHeaders.addAll(extraHeaders)

        return sign(
            method = method,
            canonicalUri = canonicalUri,
            queryParams = queryParams,
            headers = allHeaders,
            payloadSha256Hex = payloadSha256Hex,
            accessKey = accessKey,
            secretKey = secretKey,
            region = region,
            service = service,
            amzDate = amzDate
        )
    }

    fun deriveSigningKey(secretKey: String, dateStamp: String, region: String, service: String): ByteArray {
        val kSecret = ("AWS4$secretKey").toByteArray(StandardCharsets.UTF_8)
        val kDate = hmacSha256(kSecret, dateStamp.toByteArray(StandardCharsets.UTF_8))
        val kRegion = hmacSha256(kDate, region.toByteArray(StandardCharsets.UTF_8))
        val kService = hmacSha256(kRegion, service.toByteArray(StandardCharsets.UTF_8))
        return hmacSha256(kService, "aws4_request".toByteArray(StandardCharsets.UTF_8))
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun collapseHeaderSpaces(value: String): String {
        return value.trim().replace(Regex("[ \\t\\r\\n]+"), " ")
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
