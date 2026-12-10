package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.AwsSigV4Signer
import com.example.cloud.CloudConnectionConfig
import com.example.cloud.CloudError
import com.example.cloud.CloudIoUtils
import com.example.cloud.CloudProviderRegistry
import com.example.cloud.CloudResult
import com.example.cloud.FtpsCloudProvider
import com.example.cloud.S3CompatibleCloudProvider
import com.example.cloud.S3MultipartCheckpointStore
import com.example.cloud.S3MultipartState
import com.example.cloud.SftpCloudProvider
import com.example.cloud.SftpHostKeyStore
import com.example.cloud.TofuHostKeyRepository
import com.example.cloud.TofuVerifyResult
import com.example.cloud.WebDavCloudProvider
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.SftpException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage2CloudProvidersUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CloudProviderRegistry.clear()
        CloudProviderRegistry.registerDefaultProviders()
    }

    // -------------------------------------------------------------------------
    // 1. Registry check for Stage 2 providers
    // -------------------------------------------------------------------------

    @Test
    fun `registry exposes WebDAV, S3, SFTP, and FTPS in release builds`() {
        val releaseIds = CloudProviderRegistry.listProviders(includeDebugOnly = false).map { it.id }.toSet()
        assertTrue(releaseIds.contains(WebDavCloudProvider.PROVIDER_ID))
        assertTrue(releaseIds.contains(S3CompatibleCloudProvider.PROVIDER_ID))
        assertTrue(releaseIds.contains(SftpCloudProvider.PROVIDER_ID))
        assertTrue(releaseIds.contains(FtpsCloudProvider.PROVIDER_ID))
    }

    // -------------------------------------------------------------------------
    // 2. Official AWS SigV4 Test Vectors
    // -------------------------------------------------------------------------

    @Test
    fun `aws sigv4 matches official AWS test vector get-vanilla`() {
        val result = AwsSigV4Signer.sign(
            method = "GET",
            canonicalUri = "/",
            queryParams = emptyList(),
            headers = listOf(
                "Host" to "example.amazonaws.com",
                "X-Amz-Date" to "20150830T123600Z"
            ),
            payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
            accessKey = "AKIDEXAMPLE",
            secretKey = "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY",
            region = "us-east-1",
            service = "service",
            amzDate = "20150830T123600Z"
        )

        val expectedCanonicalRequest = """
            GET
            /
            
            host:example.amazonaws.com
            x-amz-date:20150830T123600Z
            
            host;x-amz-date
            e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
        """.trimIndent()

        val expectedStringToSign = """
            AWS4-HMAC-SHA256
            20150830T123600Z
            20150830/us-east-1/service/aws4_request
            bb579772317eb040ac9ed261061d46c1f17a8133879d6129b6e1c25292927e63
        """.trimIndent()

        assertEquals(expectedCanonicalRequest, result.canonicalRequest)
        assertEquals(expectedStringToSign, result.stringToSign)
        assertEquals("5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31", result.signature)
        assertEquals(
            "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, " +
                "SignedHeaders=host;x-amz-date, " +
                "Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31",
            result.authorizationHeader
        )
    }

    @Test
    fun `aws sigv4 matches official AWS test vector get-vanilla-query-order-key-case`() {
        val result = AwsSigV4Signer.sign(
            method = "GET",
            canonicalUri = "/",
            queryParams = listOf(
                "Param2" to "value2",
                "Param1" to "value1"
            ),
            headers = listOf(
                "Host" to "example.amazonaws.com",
                "X-Amz-Date" to "20150830T123600Z"
            ),
            payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
            accessKey = "AKIDEXAMPLE",
            secretKey = "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY",
            region = "us-east-1",
            service = "service",
            amzDate = "20150830T123600Z"
        )

        val expectedCanonicalRequest = """
            GET
            /
            Param1=value1&Param2=value2
            host:example.amazonaws.com
            x-amz-date:20150830T123600Z
            
            host;x-amz-date
            e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
        """.trimIndent()

        assertEquals(expectedCanonicalRequest, result.canonicalRequest)
        assertEquals("b97d918cfa904a5beff61c982a1b6f458b799221646efd99d3219ec94cdf2500", result.signature)
    }

    @Test
    fun `aws sigv4 matches official AWS test vector post-vanilla-query`() {
        val result = AwsSigV4Signer.sign(
            method = "POST",
            canonicalUri = "/",
            queryParams = listOf("foo" to "bar"),
            headers = listOf(
                "Host" to "example.amazonaws.com",
                "X-Amz-Date" to "20150830T123600Z"
            ),
            payloadSha256Hex = AwsSigV4Signer.EMPTY_SHA256,
            accessKey = "AKIDEXAMPLE",
            secretKey = "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY",
            region = "us-east-1",
            service = "service",
            amzDate = "20150830T123600Z"
        )

        assertEquals("c77fcdd8d6b7f6c835995e11c9a613c14be52c9edeef7e4aca528889f07f5989", result.signature)
    }

    @Test
    fun `awsUriEncode percent-encodes reserved chars per RFC 3986`() {
        assertEquals("photo%20%281%29%2Btest~_.-.jpg", AwsSigV4Signer.awsUriEncode("photo (1)+test~_.-.jpg"))
        assertEquals("folder/sub%20dir/file.bin", AwsSigV4Signer.awsUriEncode("folder/sub dir/file.bin", encodeSlash = false))
    }

    // -------------------------------------------------------------------------
    // 3. WebDAV Provider (MockWebServer + Self-Signed TLS)
    // -------------------------------------------------------------------------

    @Test
    fun `webdav connect, quota propfind, mkcol, list, streaming upload, download, exists, and delete work`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/remote.php/dav/files/alice/").toString()

            // 1. PROPFIND Depth: 0 during connect()
            server.enqueue(
                MockResponse().setResponseCode(207).setBody(
                    """
                    <?xml version="1.0" encoding="utf-8"?>
                    <d:multistatus xmlns:d="DAV:">
                      <d:response>
                        <d:href>/remote.php/dav/files/alice/</d:href>
                        <d:propstat>
                          <d:prop>
                            <d:quota-used-bytes>1048576</d:quota-used-bytes>
                            <d:quota-available-bytes>9437184</d:quota-available-bytes>
                          </d:prop>
                          <d:status>HTTP/1.1 200 OK</d:status>
                        </d:propstat>
                      </d:response>
                    </d:multistatus>
                    """.trimIndent()
                )
            )

            val provider = WebDavCloudProvider(context)
            val connectRes = provider.connect(
                CloudConnectionConfig(
                    accountId = 1L,
                    remoteBasePath = "StorageBackupFiles/Phone/",
                    credentials = mapOf(
                        WebDavCloudProvider.KEY_SERVER_URL to baseUrl,
                        WebDavCloudProvider.KEY_USERNAME to "alice",
                        WebDavCloudProvider.KEY_PASSWORD to "app-pass-123"
                    )
                )
            )
            assertTrue(connectRes.isSuccess)
            val accountInfo = connectRes.getOrNull()!!
            assertEquals(1048576L, accountInfo.quotaUsedBytes)
            assertEquals(1048576L + 9437184L, accountInfo.quotaTotalBytes)

            val propfindReq = server.takeRequest()
            assertEquals("PROPFIND", propfindReq.method)
            assertEquals("0", propfindReq.getHeader("Depth"))
            assertTrue(propfindReq.getHeader("Authorization")?.startsWith("Basic ") == true)

            // 2. Upload file (ensureFolder -> 2x MKCOL + PUT)
            server.enqueue(MockResponse().setResponseCode(405)) // StorageBackupFiles already exists
            server.enqueue(MockResponse().setResponseCode(201)) // Phone created
            server.enqueue(MockResponse().setResponseCode(201).addHeader("ETag", "\"etag-backup-1\""))

            val payload = ByteArray(72_000) { (it % 199).toByte() }
            val srcFile = tempFolder.newFile("backup.enc").apply { writeBytes(payload) }

            var lastProgress = 0L
            val uploadRes = provider.upload(Uri.fromFile(srcFile), "backup.enc") { done, _ ->
                lastProgress = done
            }
            assertTrue(uploadRes.isSuccess)
            assertEquals(payload.size.toLong(), lastProgress)
            assertEquals("etag-backup-1", uploadRes.getOrNull()?.remoteId)

            val mk1 = server.takeRequest()
            val mk2 = server.takeRequest()
            val putReq = server.takeRequest()
            assertEquals("MKCOL", mk1.method)
            assertEquals("MKCOL", mk2.method)
            assertEquals("PUT", putReq.method)
            assertTrue(putReq.path?.endsWith("/StorageBackupFiles/Phone/backup.enc") == true)
            assertArrayEquals(payload, putReq.body.readByteArray())

            // 3. List PROPFIND Depth: 1
            server.enqueue(
                MockResponse().setResponseCode(207).setBody(
                    """
                    <?xml version="1.0" encoding="utf-8"?>
                    <d:multistatus xmlns:d="DAV:">
                      <d:response>
                        <d:href>/remote.php/dav/files/alice/StorageBackupFiles/Phone/</d:href>
                        <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
                      </d:response>
                      <d:response>
                        <d:href>/remote.php/dav/files/alice/StorageBackupFiles/Phone/SubFolder/</d:href>
                        <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
                      </d:response>
                      <d:response>
                        <d:href>/remote.php/dav/files/alice/StorageBackupFiles/Phone/backup.enc</d:href>
                        <d:propstat><d:prop>
                          <d:displayname>backup.enc</d:displayname>
                          <d:getcontentlength>72000</d:getcontentlength>
                          <d:getlastmodified>Thu, 10 Dec 2026 12:00:00 GMT</d:getlastmodified>
                          <d:getetag>"etag-backup-1"</d:getetag>
                          <d:resourcetype/>
                        </d:prop></d:propstat>
                      </d:response>
                    </d:multistatus>
                    """.trimIndent()
                )
            )
            val listRes = provider.list("")
            assertTrue(listRes.isSuccess)
            val items = listRes.getOrNull()!!
            assertEquals(2, items.size)
            assertTrue(items[0].isFolder)
            assertEquals("SubFolder", items[0].name)
            assertFalse(items[1].isFolder)
            assertEquals("backup.enc", items[1].name)
            assertEquals(72_000L, items[1].sizeBytes)
            server.takeRequest()

            // 4. Download streaming
            server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(payload)))
            val dstFile = File(tempFolder.newFolder("dl"), "restored.enc")
            val dlRes = provider.download("backup.enc", Uri.fromFile(dstFile))
            assertTrue(dlRes.isSuccess)
            assertArrayEquals(payload, dstFile.readBytes())
            assertEquals("GET", server.takeRequest().method)

            // 5. Exists & Delete
            server.enqueue(MockResponse().setResponseCode(200))
            assertEquals(true, provider.exists("backup.enc").getOrNull())
            assertEquals("HEAD", server.takeRequest().method)

            server.enqueue(MockResponse().setResponseCode(204))
            assertTrue(provider.delete("backup.enc").isSuccess)
            assertEquals("DELETE", server.takeRequest().method)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `webdav rejects self-signed HTTPS by default and connects only when explicitly enabled`() = runTest {
        val localhostCert = HeldCertificate.Builder()
            .addSubjectAlternativeName(InetAddress.getByName("127.0.0.1").canonicalHostName)
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()

        val serverCerts = HandshakeCertificates.Builder()
            .heldCertificate(localhostCert)
            .build()

        val server = MockWebServer()
        server.useHttps(serverCerts.sslSocketFactory(), false)
        server.start(InetAddress.getByName("127.0.0.1"), 0)

        try {
            val httpsUrl = "https://127.0.0.1:${server.port}/dav/"
            val credsBase = mapOf(
                WebDavCloudProvider.KEY_SERVER_URL to httpsUrl,
                WebDavCloudProvider.KEY_USERNAME to "nas",
                WebDavCloudProvider.KEY_PASSWORD to "secret"
            )

            // 1. Strict TLS (default) MUST reject self-signed cert as FATAL PermissionDenied
            val strictProvider = WebDavCloudProvider(context)
            val strictResult = strictProvider.connect(CloudConnectionConfig(credentials = credsBase))
            assertTrue(strictResult is CloudResult.Failure)
            val strictErr = strictResult.errorOrNull()!!
            assertTrue("Expected TLS failure to be PermissionDenied, was $strictErr", strictErr is CloudError.PermissionDenied)
            assertFalse("Untrusted TLS cert must be FATAL (not retryable)", strictErr.isRetryable)

            // 2. Explicit allow_self_signed = true connects cleanly
            server.enqueue(
                MockResponse().setResponseCode(207).setBody(
                    """<d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/</d:href></d:response></d:multistatus>"""
                )
            )
            val permissiveProvider = WebDavCloudProvider(context)
            val permissiveResult = permissiveProvider.connect(
                CloudConnectionConfig(
                    credentials = credsBase + (WebDavCloudProvider.KEY_ALLOW_SELF_SIGNED to "true")
                )
            )
            assertTrue("Expected self-signed opt-in to succeed: $permissiveResult", permissiveResult.isSuccess)
        } finally {
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 4. S3-Compatible Provider (MockWebServer + Multipart Retry + Resume)
    // -------------------------------------------------------------------------

    @Test
    fun `s3 multipart upload retries transient 503 and resumes after simulated crash without re-uploading completed parts`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val endpoint = server.url("/").toString().trimEnd('/')
            val memoryCheckpointStore = object : S3MultipartCheckpointStore {
                private val store = ConcurrentHashMap<String, S3MultipartState>()
                override suspend fun load(accountId: Long, checkpointKey: String) = store[checkpointKey]
                override suspend fun save(accountId: Long, checkpointKey: String, state: S3MultipartState) {
                    store[checkpointKey] = state
                }
                override suspend fun clear(accountId: Long, checkpointKey: String) {
                    store.remove(checkpointKey)
                }
            }

            // Connect & testConnection (GET ?list-type=2&max-keys=1)
            server.enqueue(MockResponse().setResponseCode(200).setBody("<ListBucketResult></ListBucketResult>"))

            val provider1 = S3CompatibleCloudProvider(
                context = context,
                client = OkHttpClient(),
                checkpointStore = memoryCheckpointStore,
                partSizeBytes = 64L * 1024L, // 64 KB parts for fast deterministic unit test
                maxPartRetries = 2,
                retryBaseDelayMs = 1L,
                clock = { Date(1700000000000L) }
            )

            val s3Config = CloudConnectionConfig(
                accountId = 7L,
                remoteBasePath = "StorageBackupFiles/Pixel/",
                credentials = mapOf(
                    S3CompatibleCloudProvider.KEY_ENDPOINT to endpoint,
                    S3CompatibleCloudProvider.KEY_REGION to "us-west-004",
                    S3CompatibleCloudProvider.KEY_BUCKET to "my-backup-bucket",
                    S3CompatibleCloudProvider.KEY_ACCESS_KEY to "AKIA_TEST_KEY",
                    S3CompatibleCloudProvider.KEY_SECRET_KEY to "secret_test_key_value",
                    S3CompatibleCloudProvider.KEY_PATH_STYLE to "true"
                )
            )

            assertTrue(provider1.connect(s3Config).isSuccess)
            val testReq = server.takeRequest()
            assertEquals("GET", testReq.method)
            assertTrue(testReq.getHeader("Authorization")?.startsWith("AWS4-HMAC-SHA256 ") == true)

            // Create 150 KB file -> Part 1 (64 KB), Part 2 (64 KB), Part 3 (22 KB)
            val totalPayload = ByteArray(150 * 1024) { (it * 7 % 251).toByte() }
            val srcFile = tempFolder.newFile("large_archive.enc").apply { writeBytes(totalPayload) }

            // Run 1:
            // - CreateMultipartUpload -> upload-id-abc
            // - Part 1 -> 503 (transient), retry Part 1 -> 200 ETag "etag-p1"
            // - Part 2 -> 200 ETag "etag-p2"
            // - Part 3 -> 503 twice (exhausts maxPartRetries = 2 -> simulates drop/crash mid-upload!)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    "<InitiateMultipartUploadResult><UploadId>upload-id-abc</UploadId></InitiateMultipartUploadResult>"
                )
            )
            server.enqueue(MockResponse().setResponseCode(503).setBody("<Error><Code>ServiceUnavailable</Code></Error>"))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-p1\""))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-p2\""))
            server.enqueue(MockResponse().setResponseCode(503).setBody("<Error><Code>ServiceUnavailable</Code></Error>"))
            server.enqueue(MockResponse().setResponseCode(503).setBody("<Error><Code>ServiceUnavailable</Code></Error>"))

            val failedRun = provider1.upload(Uri.fromFile(srcFile), "large_archive.enc")
            assertTrue("Run 1 should fail cleanly after exhausting retries on Part 3", failedRun is CloudResult.Failure)
            assertTrue(failedRun.errorOrNull()!!.isRetryable)

            // Drain Run 1 requests: Create + Part1(try1) + Part1(try2) + Part2 + Part3(try1) + Part3(try2) = 6 requests
            val reqCreate = server.takeRequest()
            assertEquals("POST", reqCreate.method)
            assertTrue(reqCreate.path!!.contains("uploads"))

            val p1Attempt1 = server.takeRequest()
            val p1Attempt2 = server.takeRequest()
            assertTrue(p1Attempt1.path!!.contains("partNumber=1"))
            assertTrue(p1Attempt2.path!!.contains("partNumber=1"))
            p1Attempt1.body.readByteArray()
            assertArrayEquals(totalPayload.copyOfRange(0, 64 * 1024), p1Attempt2.body.readByteArray())

            val p2Attempt = server.takeRequest()
            assertTrue(p2Attempt.path!!.contains("partNumber=2"))
            assertArrayEquals(totalPayload.copyOfRange(64 * 1024, 128 * 1024), p2Attempt.body.readByteArray())

            server.takeRequest() // p3 try 1
            server.takeRequest() // p3 try 2

            // Run 2 (Simulated app restart with a brand new S3CompatibleCloudProvider instance using same checkpointStore):
            // Must ONLY send Connect(ListObjectsV2), UploadPart 3, and CompleteMultipartUpload!
            server.enqueue(MockResponse().setResponseCode(200).setBody("<ListBucketResult></ListBucketResult>"))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-p3\""))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    "<CompleteMultipartUploadResult><ETag>\"final-mp-etag\"</ETag></CompleteMultipartUploadResult>"
                )
            )

            val provider2 = S3CompatibleCloudProvider(
                context = context,
                client = OkHttpClient(),
                checkpointStore = memoryCheckpointStore,
                partSizeBytes = 64L * 1024L,
                maxPartRetries = 2,
                retryBaseDelayMs = 1L,
                clock = { Date(1700000001000L) }
            )
            assertTrue(provider2.connect(s3Config).isSuccess)
            server.takeRequest() // testConnection

            val resumedResult = provider2.upload(Uri.fromFile(srcFile), "large_archive.enc")
            assertTrue("Resumed upload should complete successfully: $resumedResult", resumedResult.isSuccess)
            val uploaded = resumedResult.getOrNull()!!
            assertEquals("final-mp-etag", uploaded.remoteId)
            assertEquals(128L * 1024L, uploaded.resumedFromByte)
            assertEquals(totalPayload.size.toLong(), uploaded.sizeBytes)

            val p3ResumedReq = server.takeRequest()
            assertEquals("PUT", p3ResumedReq.method)
            assertTrue(p3ResumedReq.path!!.contains("partNumber=3"))
            assertTrue(p3ResumedReq.path!!.contains("uploadId=upload-id-abc"))
            assertArrayEquals(
                totalPayload.copyOfRange(128 * 1024, totalPayload.size),
                p3ResumedReq.body.readByteArray()
            )

            val completeReq = server.takeRequest()
            assertEquals("POST", completeReq.method)
            assertTrue(completeReq.path!!.contains("uploadId=upload-id-abc"))
            val completeXml = completeReq.body.readUtf8()
            assertTrue(completeXml.contains("<PartNumber>1</PartNumber><ETag>\"etag-p1\"</ETag>"))
            assertTrue(completeXml.contains("<PartNumber>2</PartNumber><ETag>\"etag-p2\"</ETag>"))
            assertTrue(completeXml.contains("<PartNumber>3</PartNumber><ETag>\"etag-p3\"</ETag>"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `s3 single part put, listObjectsV2, download, delete, exists, and error mapping work`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val endpoint = server.url("/").toString().trimEnd('/')
            val provider = S3CompatibleCloudProvider(context = context, client = OkHttpClient())

            server.enqueue(MockResponse().setResponseCode(200).setBody("<ListBucketResult/>"))
            val connectRes = provider.connect(
                CloudConnectionConfig(
                    accountId = 2L,
                    remoteBasePath = "Backups/",
                    credentials = mapOf(
                        S3CompatibleCloudProvider.KEY_ENDPOINT to endpoint,
                        S3CompatibleCloudProvider.KEY_REGION to "auto",
                        S3CompatibleCloudProvider.KEY_BUCKET to "r2-bucket",
                        S3CompatibleCloudProvider.KEY_ACCESS_KEY to "R2KEY",
                        S3CompatibleCloudProvider.KEY_SECRET_KEY to "R2SECRET"
                    )
                )
            )
            assertTrue(connectRes.isSuccess)
            server.takeRequest()

            // ListObjectsV2
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    <ListBucketResult>
                      <CommonPrefixes><Prefix>Backups/Photos/</Prefix></CommonPrefixes>
                      <Contents>
                        <Key>Backups/index.db</Key>
                        <LastModified>2026-12-10T10:00:00.000Z</LastModified>
                        <ETag>"db-etag"</ETag>
                        <Size>4096</Size>
                      </Contents>
                    </ListBucketResult>
                    """.trimIndent()
                )
            )
            val listed = provider.list("").getOrNull()!!
            assertEquals(2, listed.size)
            assertTrue(listed[0].isFolder)
            assertEquals("Photos", listed[0].name)
            assertEquals("index.db", listed[1].name)
            assertEquals(4096L, listed[1].sizeBytes)
            server.takeRequest()

            // Single-part PUT upload (<= 5 MB) + SHA-256 verification
            val smallBytes = "hello-s3-single-part-payload".toByteArray()
            val smallFile = tempFolder.newFile("small.txt").apply { writeBytes(smallBytes) }
            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"single-etag\""))
            val putRes = provider.upload(Uri.fromFile(smallFile), "small.txt")
            assertTrue(putRes.isSuccess)
            assertEquals("single-etag", putRes.getOrNull()?.remoteId)
            assertEquals(CloudIoUtils.sha256Hex(smallBytes), putRes.getOrNull()?.checksumSha256)
            val putReq = server.takeRequest()
            assertEquals("PUT", putReq.method)
            assertArrayEquals(smallBytes, putReq.body.readByteArray())

            // GET download streaming
            server.enqueue(MockResponse().setResponseCode(200).setBody("hello-s3-single-part-payload"))
            val dlOut = File(tempFolder.newFolder("s3_dl"), "small_out.txt")
            val dlRes = provider.download("small.txt", Uri.fromFile(dlOut))
            assertTrue(dlRes.isSuccess)
            assertArrayEquals(smallBytes, dlOut.readBytes())
            assertEquals("GET", server.takeRequest().method)

            // HEAD exists (true / false)
            server.enqueue(MockResponse().setResponseCode(200))
            assertEquals(true, provider.exists("small.txt").getOrNull())
            server.takeRequest()

            server.enqueue(MockResponse().setResponseCode(404))
            assertEquals(false, provider.exists("missing.bin").getOrNull())
            server.takeRequest()

            // Error classification tests: SignatureDoesNotMatch -> FATAL AuthExpired, SlowDown -> RETRYABLE RateLimited
            server.enqueue(
                MockResponse().setResponseCode(403).setBody(
                    "<Error><Code>SignatureDoesNotMatch</Code><Message>Signature mismatch</Message></Error>"
                )
            )
            val sigErr = provider.delete("secret.bin").errorOrNull()
            assertTrue(sigErr is CloudError.AuthExpired)
            assertFalse(sigErr!!.isRetryable)
            server.takeRequest()

            server.enqueue(
                MockResponse().setResponseCode(503).addHeader("Retry-After", "12").setBody(
                    "<Error><Code>SlowDown</Code><Message>Reduce your request rate</Message></Error>"
                )
            )
            val rateErr = provider.delete("secret.bin").errorOrNull()
            assertTrue(rateErr is CloudError.RateLimited)
            assertTrue(rateErr!!.isRetryable)
            assertEquals(12L, (rateErr as CloudError.RateLimited).retryAfterSeconds)
        } finally {
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 5. SFTP TOFU Host Key Verification, Validation & Error Classification, FTPS validation
    // -------------------------------------------------------------------------

    @Test
    fun `sftp TOFU accepts first host key, allows matching key, and blocks changed host key`() {
        val inMemoryHostKeys = object : SftpHostKeyStore {
            private val map = ConcurrentHashMap<String, String>()
            override suspend fun getFingerprint(accountId: Long, host: String, port: Int): String? =
                map["$accountId:$host:$port"]
            override suspend fun saveFingerprint(accountId: Long, host: String, port: Int, fingerprint: String) {
                map["$accountId:$host:$port"] = fingerprint
            }
        }

        val repo = TofuHostKeyRepository(
            accountId = 99L,
            targetHost = "nas.local",
            targetPort = 22,
            hostKeyStore = inMemoryHostKeys
        )

        val keyV1 = "ssh-ed25519-mock-public-key-bytes-v1".toByteArray()
        val keyV2 = "ssh-ed25519-attacker-mitm-key-v2".toByteArray()

        // 1. First connect trusts & persists SHA-256 fingerprint (TOFU)
        val firstOutcome = repo.evaluateKey(keyV1)
        assertTrue(firstOutcome is TofuVerifyResult.TrustedOnFirstUse)
        assertNull(repo.mismatchWarning)
        assertEquals(HostKeyRepository.OK, repo.check("nas.local", keyV1))

        // 2. Subsequent connect with matching key succeeds
        val secondOutcome = repo.evaluateKey(keyV1)
        assertTrue(secondOutcome is TofuVerifyResult.Matched)
        assertEquals(HostKeyRepository.OK, repo.check("nas.local", keyV1))

        // 3. Subsequent connect with CHANGED key MUST reject & set security warning
        val changedCheck = repo.check("nas.local", keyV2)
        assertEquals(HostKeyRepository.CHANGED, changedCheck)
        assertNotNull(repo.mismatchWarning)
        assertTrue(repo.mismatchWarning!!.contains("changed", ignoreCase = true))
        assertTrue(repo.mismatchWarning!!.contains(TofuHostKeyRepository.computeSha256Fingerprint(keyV1)))
        assertTrue(repo.mismatchWarning!!.contains(TofuHostKeyRepository.computeSha256Fingerprint(keyV2)))
    }

    @Test
    fun `sftp config validation and exception classification separate retryable and fatal errors`() = runTest {
        val sftp = SftpCloudProvider(context)

        // Missing auth fails with InvalidConfiguration (FATAL)
        val missingAuth = sftp.connect(
            CloudConnectionConfig(
                credentials = mapOf(
                    SftpCloudProvider.KEY_HOST to "sftp.example.com",
                    SftpCloudProvider.KEY_PORT to "22",
                    SftpCloudProvider.KEY_USERNAME to "backup"
                )
            )
        )
        assertTrue(missingAuth.errorOrNull() is CloudError.InvalidConfiguration)

        // Invalid port fails with InvalidConfiguration
        val badPort = sftp.connect(
            CloudConnectionConfig(
                credentials = mapOf(
                    SftpCloudProvider.KEY_HOST to "sftp.example.com",
                    SftpCloudProvider.KEY_PORT to "99999",
                    SftpCloudProvider.KEY_USERNAME to "backup",
                    SftpCloudProvider.KEY_PASSWORD to "pass"
                )
            )
        )
        assertTrue(badPort.errorOrNull() is CloudError.InvalidConfiguration)

        // Exception classification mapping
        val authErr = SftpCloudProvider.classifySftpException(JSchException("Auth fail for methods 'publickey,password'"))
        assertTrue(authErr is CloudError.AuthExpired)
        assertFalse(authErr.isRetryable)

        val notFoundErr = SftpCloudProvider.classifySftpException(SftpException(ChannelSftp.SSH_FX_NO_SUCH_FILE, "No such file"))
        assertTrue(notFoundErr is CloudError.NotFound)
        assertFalse(notFoundErr.isRetryable)

        val permErr = SftpCloudProvider.classifySftpException(SftpException(ChannelSftp.SSH_FX_PERMISSION_DENIED, "Permission denied"))
        assertTrue(permErr is CloudError.PermissionDenied)
        assertFalse(permErr.isRetryable)

        val quotaErr = SftpCloudProvider.classifySftpException(SftpException(ChannelSftp.SSH_FX_FAILURE, "Disk quota exceeded"))
        assertTrue(quotaErr is CloudError.QuotaExceeded)
        assertFalse(quotaErr.isRetryable)

        val timeoutErr = SftpCloudProvider.classifySftpException(JSchException("timeout waiting", SocketTimeoutException("timed out")))
        assertTrue(timeoutErr is CloudError.Timeout)
        assertTrue(timeoutErr.isRetryable)

        val hostMismatchErr = SftpCloudProvider.classifySftpException(
            JSchException("HostKey has been changed"),
            mismatchWarning = "SSH host key fingerprint changed for nas.local:22!"
        )
        assertTrue(hostMismatchErr is CloudError.PermissionDenied)
        assertFalse(hostMismatchErr.isRetryable)
    }

    @Test
    fun `ftps config validation rejects invalid port or missing credentials`() = runTest {
        val ftps = FtpsCloudProvider(context)
        val missingHost = ftps.connect(
            CloudConnectionConfig(
                credentials = mapOf(
                    FtpsCloudProvider.KEY_USERNAME to "user",
                    FtpsCloudProvider.KEY_PASSWORD to "pass"
                )
            )
        )
        assertTrue(missingHost.errorOrNull() is CloudError.InvalidConfiguration)

        val badPort = ftps.connect(
            CloudConnectionConfig(
                credentials = mapOf(
                    FtpsCloudProvider.KEY_HOST to "ftp.example.com",
                    FtpsCloudProvider.KEY_PORT to "70000",
                    FtpsCloudProvider.KEY_USERNAME to "user",
                    FtpsCloudProvider.KEY_PASSWORD to "pass"
                )
            )
        )
        assertTrue(badPort.errorOrNull() is CloudError.InvalidConfiguration)
    }
}
