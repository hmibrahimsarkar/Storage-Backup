package com.example

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudAuthType
import com.example.cloud.CloudConnectionConfig
import com.example.cloud.CloudError
import com.example.cloud.CloudErrorCategory
import com.example.cloud.CloudErrorClassifier
import com.example.cloud.CloudProviderDescriptor
import com.example.cloud.CloudProviderRegistry
import com.example.cloud.CloudResult
import com.example.cloud.CredentialStore
import com.example.cloud.FakeCloudProvider
import com.example.cloud.KeystoreMasterKeyProvider
import com.example.data.database.AppDatabase
import com.example.data.entity.BackupDestination
import com.example.data.entity.CloudAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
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
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudFoundationUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CloudProviderRegistry.clear()
        CloudProviderRegistry.registerDefaultProviders()
    }

    @After
    fun tearDown() {
        CloudProviderRegistry.clear()
        CloudProviderRegistry.registerDefaultProviders()
    }

    @Test
    fun `registry registers providers dynamically and hides debugOnly providers in release mode`() {
        // FakeCloudProvider must be visible when includeDebugOnly = true, hidden when false
        val debugList = CloudProviderRegistry.listProviders(includeDebugOnly = true)
        assertTrue(debugList.any { it.id == FakeCloudProvider.PROVIDER_ID && it.debugOnly })

        val releaseList = CloudProviderRegistry.listProviders(includeDebugOnly = false)
        assertFalse(
            "Debug-only FakeCloudProvider must NOT appear in release provider list",
            releaseList.any { it.id == FakeCloudProvider.PROVIDER_ID }
        )
        assertNull(
            CloudProviderRegistry.createProvider(FakeCloudProvider.PROVIDER_ID, context, includeDebugOnly = false)
        )

        val initialReleaseCount = releaseList.size

        // Register a production provider dynamically
        val prodDescriptor = CloudProviderDescriptor(
            id = "custom_s3_provider",
            displayName = "Custom S3",
            description = "S3-compatible storage",
            authType = CloudAuthType.CREDENTIALS,
            debugOnly = false,
            create = { ctx -> FakeCloudProvider(ctx) }
        )
        CloudProviderRegistry.register(prodDescriptor)

        val updatedReleaseList = CloudProviderRegistry.listProviders(includeDebugOnly = false)
        assertEquals(initialReleaseCount + 1, updatedReleaseList.size)
        assertTrue(updatedReleaseList.any { it.id == "custom_s3_provider" })
        assertNotNull(CloudProviderRegistry.createProvider("custom_s3_provider", context, includeDebugOnly = false))
    }

    @Test
    fun `error classifier separates retryable and fatal errors accurately`() {
        // Retryable HTTP & Throwable classifications
        val timeoutErr = CloudErrorClassifier.fromThrowable(SocketTimeoutException("read timed out"))
        assertTrue(timeoutErr is CloudError.Timeout)
        assertTrue(timeoutErr.isRetryable)
        assertEquals(CloudErrorCategory.RETRYABLE, timeoutErr.category)

        val networkErr = CloudErrorClassifier.fromThrowable(UnknownHostException("drive.example.com"))
        assertTrue(networkErr is CloudError.Network)
        assertTrue(networkErr.isRetryable)

        val connectErr = CloudErrorClassifier.fromThrowable(ConnectException("Connection refused"))
        assertTrue(connectErr is CloudError.Network)
        assertTrue(connectErr.isRetryable)

        val ioErr = CloudErrorClassifier.fromThrowable(IOException("Broken pipe"))
        assertTrue(ioErr is CloudError.Network)
        assertTrue(ioErr.isRetryable)

        val rateLimitErr = CloudErrorClassifier.fromHttpStatus(429, retryAfterSeconds = 30L)
        assertTrue(rateLimitErr is CloudError.RateLimited)
        assertEquals(30L, (rateLimitErr as CloudError.RateLimited).retryAfterSeconds)
        assertTrue(rateLimitErr.isRetryable)

        val serverErr = CloudErrorClassifier.fromHttpStatus(503, "Service Unavailable")
        assertTrue(serverErr is CloudError.ServerError)
        assertEquals(503, (serverErr as CloudError.ServerError).httpCode)
        assertTrue(serverErr.isRetryable)

        val httpTimeout = CloudErrorClassifier.fromHttpStatus(408)
        assertTrue(httpTimeout is CloudError.Timeout)
        assertTrue(httpTimeout.isRetryable)

        // Fatal HTTP & Throwable classifications
        val authErr = CloudErrorClassifier.fromHttpStatus(401)
        assertTrue(authErr is CloudError.AuthExpired)
        assertFalse(authErr.isRetryable)
        assertEquals(CloudErrorCategory.FATAL, authErr.category)

        val quotaFrom403 = CloudErrorClassifier.fromHttpStatus(403, "Quota exceeded for user")
        assertTrue(quotaFrom403 is CloudError.QuotaExceeded)
        assertFalse(quotaFrom403.isRetryable)

        val permFrom403 = CloudErrorClassifier.fromHttpStatus(403, "Forbidden scope")
        assertTrue(permFrom403 is CloudError.PermissionDenied)
        assertFalse(permFrom403.isRetryable)

        val notFoundErr = CloudErrorClassifier.fromHttpStatus(404)
        assertTrue(notFoundErr is CloudError.NotFound)
        assertFalse(notFoundErr.isRetryable)

        val tooLargeErr = CloudErrorClassifier.fromHttpStatus(413)
        assertTrue(tooLargeErr is CloudError.FileTooLarge)
        assertFalse(tooLargeErr.isRetryable)

        val quota507 = CloudErrorClassifier.fromHttpStatus(507)
        assertTrue(quota507 is CloudError.QuotaExceeded)
        assertFalse(quota507.isRetryable)

        val secErr = CloudErrorClassifier.fromThrowable(SecurityException("Permission denied"))
        assertTrue(secErr is CloudError.PermissionDenied)
        assertFalse(secErr.isRetryable)

        val configErr = CloudErrorClassifier.fromThrowable(IllegalArgumentException("Bad endpoint"))
        assertTrue(configErr is CloudError.InvalidConfiguration)
        assertFalse(configErr.isRetryable)
    }

    @Test
    fun `fake cloud provider supports connect, folder, upload, list, download, exists, and delete`() = runTest {
        val sandboxRoot = tempFolder.newFolder("fake_cloud_root")
        val provider = FakeCloudProvider(context, rootDir = sandboxRoot, quotaLimitBytes = 10L * 1024L * 1024L)

        // Unconnected call must fail with AuthExpired (FATAL)
        val unconnectedRes = provider.testConnection()
        assertTrue(unconnectedRes is CloudResult.Failure)
        assertTrue(unconnectedRes.errorOrNull() is CloudError.AuthExpired)

        // Simulated invalid credential fails cleanly
        val badConnect = provider.connect(
            CloudConnectionConfig(
                accountId = 1L,
                remoteBasePath = "StorageBackupFiles/Pixel/",
                credentials = mapOf("simulate_auth_failure" to "true")
            )
        )
        assertTrue(badConnect is CloudResult.Failure)
        assertTrue(badConnect.errorOrNull() is CloudError.AuthExpired)

        // Valid connection
        val connectRes = provider.connect(CloudConnectionConfig(accountId = 1L, remoteBasePath = "StorageBackupFiles/Pixel/"))
        assertTrue(connectRes.isSuccess)

        val folderRes = provider.ensureFolder("StorageBackupFiles/Pixel")
        assertTrue(folderRes.isSuccess)

        val srcFile = tempFolder.newFile("payload.bin").apply {
            writeBytes(ByteArray(80_000) { (it * 13 % 251).toByte() })
        }

        var lastTransferred = 0L
        val uploadRes = provider.upload(
            localUri = Uri.fromFile(srcFile),
            remotePath = "StorageBackupFiles/Pixel/payload.bin"
        ) { transferred, _ ->
            lastTransferred = transferred
        }
        assertTrue(uploadRes.isSuccess)
        val uploaded = uploadRes.getOrNull()!!
        assertEquals(srcFile.length(), uploaded.sizeBytes)
        assertEquals(srcFile.length(), lastTransferred)
        assertNotNull(uploaded.checksumSha256)

        assertEquals(true, provider.exists("StorageBackupFiles/Pixel/payload.bin").getOrNull())

        val listed = provider.list("StorageBackupFiles/Pixel").getOrNull()!!
        assertEquals(1, listed.size)
        assertEquals("payload.bin", listed.first().name)

        val downloadedFile = File(tempFolder.newFolder("downloads"), "restored.bin")
        val downloadRes = provider.download("StorageBackupFiles/Pixel/payload.bin", Uri.fromFile(downloadedFile))
        assertTrue(downloadRes.isSuccess)
        assertArrayEquals(srcFile.readBytes(), downloadedFile.readBytes())

        val info = provider.getAccountInfo().getOrNull()!!
        assertEquals(srcFile.length(), info.quotaUsedBytes)

        assertTrue(provider.delete("StorageBackupFiles/Pixel/payload.bin").isSuccess)
        assertEquals(false, provider.exists("StorageBackupFiles/Pixel/payload.bin").getOrNull())
    }

    @Test
    fun `credential store encrypts and decrypts per-account secrets cleanly`() = runTest {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dsFile = File(tempFolder.newFolder("creds_ds"), "test_creds.preferences_pb")
            val testDataStore = PreferenceDataStoreFactory.create(scope = dsScope) { dsFile }

            val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
            val testKey: SecretKey = keyGen.generateKey()
            val keyProvider = object : KeystoreMasterKeyProvider {
                override fun getOrCreateSecretKey(): SecretKey = testKey
            }

            val store = CredentialStore(
                context = context,
                masterKeyProvider = keyProvider,
                dataStore = testDataStore
            )

            val secrets = mapOf(
                "access_token" to "ya29.secret_test_token_value",
                "refresh_token" to "1//secret_refresh_token"
            )
            store.saveCredentials(accountId = 42L, secrets = secrets)
            assertTrue(store.hasCredentials(42L))

            // Raw DataStore file must NOT contain plaintext secret values
            val rawBytes = dsFile.readText(Charsets.ISO_8859_1)
            assertFalse("Plaintext token must not be persisted", rawBytes.contains("ya29.secret_test_token_value"))

            val loaded = store.getCredentials(42L)
            assertEquals(secrets, loaded)

            store.deleteCredentials(42L)
            assertFalse(store.hasCredentials(42L))
            assertTrue(store.getCredentials(42L).isEmpty())
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun `room migration 2 to 3 preserves existing data and enables cloud accounts and backup destinations`() = runTest {
        val dbFile = File(tempFolder.newFolder("migration_db"), "migration_test.db")

        // 1. Create a v2 database with exact v2 schema and seed v2 data
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.absolutePath)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `backup_records` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `name` TEXT NOT NULL,
                            `timestamp` INTEGER NOT NULL,
                            `sizeBytes` INTEGER NOT NULL,
                            `fileCount` INTEGER NOT NULL,
                            `status` TEXT NOT NULL,
                            `destinationType` TEXT NOT NULL,
                            `destinationUri` TEXT NOT NULL,
                            `isEncrypted` INTEGER NOT NULL,
                            `isCompressed` INTEGER NOT NULL,
                            `errorMessage` TEXT
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `backed_up_file_hashes` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `hash` TEXT NOT NULL,
                            `backupRecordId` INTEGER NOT NULL,
                            `filePath` TEXT NOT NULL,
                            `destinationKey` TEXT NOT NULL,
                            `timestamp` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_backed_up_file_hashes_hash` ON `backed_up_file_hashes` (`hash`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_backed_up_file_hashes_backupRecordId` ON `backed_up_file_hashes` (`backupRecordId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_backed_up_file_hashes_destinationKey` ON `backed_up_file_hashes` (`destinationKey`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_backed_up_file_hashes_hash_destinationKey` ON `backed_up_file_hashes` (`hash`, `destinationKey`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `smart_backup_index` (
                            `filePath` TEXT NOT NULL,
                            `fileSize` INTEGER NOT NULL,
                            `lastModified` INTEGER NOT NULL,
                            `hash` TEXT NOT NULL,
                            `destinationKey` TEXT NOT NULL,
                            `lastBackupTimestamp` INTEGER NOT NULL,
                            PRIMARY KEY(`filePath`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_smart_backup_index_destinationKey` ON `smart_backup_index` (`destinationKey`)")

                    // Seed existing v2 records
                    db.execSQL(
                        """
                        INSERT INTO `backup_records`
                        (`id`, `name`, `timestamp`, `sizeBytes`, `fileCount`, `status`, `destinationType`, `destinationUri`, `isEncrypted`, `isCompressed`, `errorMessage`)
                        VALUES (10, 'LegacyBackup_2026', 1700000000000, 4096, 2, 'Completed', 'Local', 'file:///backups', 1, 1, NULL)
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO `backed_up_file_hashes`
                        (`hash`, `backupRecordId`, `filePath`, `destinationKey`, `timestamp`)
                        VALUES ('abc123sha', 10, '/storage/doc.pdf', 'file:///backups', 1700000000000)
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO `smart_backup_index`
                        (`filePath`, `fileSize`, `lastModified`, `hash`, `destinationKey`, `lastBackupTimestamp`)
                        VALUES ('/storage/doc.pdf', 2048, 1699999000000, 'abc123sha', 'file:///backups', 1700000000000)
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()

        val rawHelper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        rawHelper.writableDatabase.close()
        rawHelper.close()

        // 2. Open with Room version 4 + migrations (Room validates schema identity hash on open)
        val migratedDb = Room.databaseBuilder(context, AppDatabase::class.java, dbFile.absolutePath)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()

        try {
            val backupDao = migratedDb.backupDao()
            val cloudAccountDao = migratedDb.cloudAccountDao()

            // Verify existing v2 data survived untouched
            val preservedRecord = backupDao.getBackupRecordById(10L)
            assertNotNull("Existing v2 BackupRecord must survive migration", preservedRecord)
            assertEquals("LegacyBackup_2026", preservedRecord?.name)
            assertTrue(backupDao.isFileHashExists("abc123sha", "file:///backups"))
            assertNotNull(backupDao.getSmartBackupEntry("/storage/doc.pdf"))

            // Insert and query new CloudAccount & BackupDestination tables
            val accountId = cloudAccountDao.insertAccount(
                CloudAccount(
                    providerId = FakeCloudProvider.PROVIDER_ID,
                    nickname = "Test Cloud",
                    isDefault = true,
                    enabled = true
                )
            )
            assertTrue(accountId > 0L)
            val accounts = cloudAccountDao.getAllAccounts().first()
            assertEquals(1, accounts.size)
            assertEquals("Test Cloud", accounts.first().nickname)

            // Attach two independent destinations (LOCAL + CLOUD) to existing backup 10
            backupDao.insertDestination(
                BackupDestination(
                    backupRecordId = 10L,
                    cloudAccountId = null,
                    destinationType = BackupDestination.TYPE_LOCAL,
                    state = BackupDestination.STATE_COMPLETED,
                    bytesUploaded = 4096L,
                    remotePath = "file:///backups/LegacyBackup_2026.enc"
                )
            )
            backupDao.insertDestination(
                BackupDestination(
                    backupRecordId = 10L,
                    cloudAccountId = accountId,
                    destinationType = BackupDestination.TYPE_CLOUD,
                    state = BackupDestination.STATE_PENDING,
                    bytesUploaded = 0L,
                    remotePath = "StorageBackupFiles/Device/LegacyBackup_2026.enc"
                )
            )

            val destinations = backupDao.getDestinationsForBackupOnce(10L)
            assertEquals(2, destinations.size)
            assertEquals(BackupDestination.TYPE_LOCAL, destinations[0].destinationType)
            assertNull(destinations[0].cloudAccountId)
            assertEquals(BackupDestination.TYPE_CLOUD, destinations[1].destinationType)
            assertEquals(accountId, destinations[1].cloudAccountId)
        } finally {
            migratedDb.close()
        }
    }
}
