package com.example

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudAccountInfo
import com.example.cloud.CloudCapabilities
import com.example.cloud.CloudConnectionConfig
import com.example.cloud.CloudError
import com.example.cloud.CloudProvider
import com.example.cloud.CloudRemoteItem
import com.example.cloud.CloudResult
import com.example.cloud.CloudUploadManager
import com.example.cloud.CloudUploadResult
import com.example.cloud.CredentialStore
import com.example.cloud.FakeCloudProvider
import com.example.cloud.KeystoreMasterKeyProvider
import com.example.data.database.AppDatabase
import com.example.data.datastore.SettingsDataStore
import com.example.data.entity.BackupDestination
import com.example.data.entity.BackupRecord
import com.example.data.entity.CloudAccount
import com.example.data.entity.UploadTask
import com.example.model.FileItem
import com.example.repository.BackupRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage3UploadQueueUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dsScope: CoroutineScope
    private lateinit var settingsDataStore: SettingsDataStore
    private lateinit var credentialStore: CredentialStore
    private var fakeClockMs: Long = 1_700_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dsFile = File(tempFolder.newFolder("stage3_settings"), "settings.preferences_pb")
        val prefsDs = PreferenceDataStoreFactory.create(scope = dsScope) { dsFile }
        settingsDataStore = SettingsDataStore(context, storeOverride = prefsDs)

        val credFile = File(tempFolder.newFolder("stage3_creds"), "creds.preferences_pb")
        val credDs = PreferenceDataStoreFactory.create(scope = dsScope) { credFile }
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val secretKey: SecretKey = keyGen.generateKey()
        credentialStore = CredentialStore(
            context = context,
            masterKeyProvider = object : KeystoreMasterKeyProvider {
                override fun getOrCreateSecretKey(): SecretKey = secretKey
            },
            dataStore = credDs
        )
        fakeClockMs = 1_700_000_000_000L
    }

    @After
    fun tearDown() {
        db.close()
        dsScope.cancel()
    }

    private fun newManager(): CloudUploadManager {
        return CloudUploadManager(
            context = context,
            backupDao = db.backupDao(),
            cloudAccountDao = db.cloudAccountDao(),
            uploadTaskDao = db.uploadTaskDao(),
            credentialStore = credentialStore,
            settingsDataStore = settingsDataStore,
            clock = { fakeClockMs }
        )
    }

    @Test
    fun `queue state machine handles multi-cloud verify, fatal error, and cancellation`() = runTest {
        val account1Id = db.cloudAccountDao().insertAccount(
            CloudAccount(
                providerId = FakeCloudProvider.PROVIDER_ID,
                nickname = "Primary Cloud",
                remoteBasePath = "Backups/",
                isDefault = true,
                enabled = true
            )
        )
        val account2Id = db.cloudAccountDao().insertAccount(
            CloudAccount(
                providerId = FakeCloudProvider.PROVIDER_ID,
                nickname = "Mirror Cloud",
                remoteBasePath = "Mirror/",
                isDefault = false,
                enabled = true
            )
        )
        settingsDataStore.setSelectedCloudDestinations(setOf(account1Id, account2Id))

        val archiveDir = tempFolder.newFolder("local_archives")
        val archiveFile = File(archiveDir, "MyBackup_1.zip").apply {
            writeBytes(ByteArray(32_768) { (it % 251).toByte() })
        }

        val recordId = db.backupDao().insertBackupRecord(
            BackupRecord(
                name = "MyBackup_1",
                timestamp = fakeClockMs,
                sizeBytes = archiveFile.length(),
                fileCount = 3,
                status = "Completed",
                destinationType = "Local",
                destinationUri = Uri.fromFile(archiveDir).toString(),
                isEncrypted = false,
                isCompressed = true,
                artifactUris = com.example.cloud.BackupManifestGenerator.serializeArtifactUris(
                    listOf(Uri.fromFile(archiveFile).toString())
                )
            )
        )
        val record = db.backupDao().getBackupRecordById(recordId)!!

        val manager = newManager()
        val taskIds = manager.enqueueBackupForUpload(record, scheduleWorker = false)
        assertEquals(2, taskIds.size)

        val queuedTasks = db.uploadTaskDao().getTasksForBackupOnce(recordId)
        assertTrue(queuedTasks.all { it.state == UploadTask.STATE_QUEUED })

        val sandbox1 = tempFolder.newFolder("sandbox1")
        val sandbox2 = tempFolder.newFolder("sandbox2")
        val p1 = FakeCloudProvider(context, rootDir = sandbox1)
        val p2 = FakeCloudProvider(context, rootDir = sandbox2)

        val outcome = manager.processPendingQueue(
            providerFactory = { acc -> if (acc.id == account1Id) p1 else p2 }
        )

        assertEquals(2, outcome.verifiedCount)
        assertEquals(0, outcome.retryableCount)
        assertTrue(outcome.fatalFailures.isEmpty())

        val afterTasks = db.uploadTaskDao().getTasksForBackupOnce(recordId)
        assertTrue(afterTasks.all { it.state == UploadTask.STATE_VERIFIED })
        assertTrue(afterTasks.all { it.uploadedBytes == archiveFile.length() })

        val dests = db.backupDao().getDestinationsForBackupOnce(recordId)
            .filter { it.destinationType == BackupDestination.TYPE_CLOUD }
        assertEquals(2, dests.size)
        assertTrue(dests.all { it.state == BackupDestination.STATE_VERIFIED })

        // Companion manifest uploaded alongside archive in both sandboxes
        assertTrue(File(sandbox1, "Backups/MyBackup_1/MyBackup_1.manifest.json").exists())
        assertTrue(File(sandbox1, "Backups/MyBackup_1/MyBackup_1.zip").exists())
        assertTrue(File(sandbox2, "Mirror/MyBackup_1/MyBackup_1.manifest.json").exists())

        // Test cancellation path on a second backup
        val archive2 = File(archiveDir, "MyBackup_2.zip").apply {
            writeBytes("cancel-me-payload".toByteArray())
        }
        val rec2Id = db.backupDao().insertBackupRecord(
            BackupRecord(
                name = "MyBackup_2",
                timestamp = fakeClockMs + 1000,
                sizeBytes = archive2.length(),
                fileCount = 1,
                status = "Completed",
                destinationType = "Local",
                destinationUri = Uri.fromFile(archiveDir).toString(),
                isEncrypted = false,
                isCompressed = true,
                artifactUris = com.example.cloud.BackupManifestGenerator.serializeArtifactUris(
                    listOf(Uri.fromFile(archive2).toString())
                )
            )
        )
        val rec2 = db.backupDao().getBackupRecordById(rec2Id)!!
        manager.enqueueBackupForUpload(rec2, explicitAccountIds = listOf(account1Id), scheduleWorker = false)
        manager.cancelUploadForBackup(rec2Id)

        val cancelledTasks = db.uploadTaskDao().getTasksForBackupOnce(rec2Id)
        assertEquals(1, cancelledTasks.size)
        assertEquals(UploadTask.STATE_CANCELLED, cancelledTasks.first().state)

        // Test fatal error path (quota exceeded)
        val archive3 = File(archiveDir, "MyBackup_3.zip").apply {
            writeBytes("quota-full-payload".toByteArray())
        }
        val rec3Id = db.backupDao().insertBackupRecord(
            BackupRecord(
                name = "MyBackup_3",
                timestamp = fakeClockMs + 2000,
                sizeBytes = archive3.length(),
                fileCount = 1,
                status = "Completed",
                destinationType = "Local",
                destinationUri = Uri.fromFile(archiveDir).toString(),
                isEncrypted = false,
                isCompressed = true,
                artifactUris = com.example.cloud.BackupManifestGenerator.serializeArtifactUris(
                    listOf(Uri.fromFile(archive3).toString())
                )
            )
        )
        val rec3 = db.backupDao().getBackupRecordById(rec3Id)!!
        manager.enqueueBackupForUpload(rec3, explicitAccountIds = listOf(account1Id), scheduleWorker = false)

        val tinyQuotaProvider = FakeCloudProvider(context, rootDir = tempFolder.newFolder("tiny_quota"), quotaLimitBytes = 5L)
        val fatalOutcome = manager.processPendingQueue(providerFactory = { tinyQuotaProvider })
        assertEquals(1, fatalOutcome.fatalFailures.size)
        assertTrue(fatalOutcome.fatalFailures.first().error is CloudError.QuotaExceeded)

        val rec3Tasks = db.uploadTaskDao().getTasksForBackupOnce(rec3Id)
        assertEquals(UploadTask.STATE_FAILED_FATAL, rec3Tasks.first().state)
        val rec3Dest = db.backupDao().getDestinationForBackupAndAccount(rec3Id, account1Id)
        assertEquals(BackupDestination.STATE_FAILED, rec3Dest?.state)
    }

    @Test
    fun `exponential backoff timing and max retry cap transition properly`() = runTest {
        val accId = db.cloudAccountDao().insertAccount(
            CloudAccount(
                providerId = FakeCloudProvider.PROVIDER_ID,
                nickname = "Flaky Cloud",
                remoteBasePath = "Backups/",
                isDefault = true,
                enabled = true
            )
        )

        val archiveDir = tempFolder.newFolder("retry_archives")
        val archiveFile = File(archiveDir, "RetryBackup.zip").apply {
            writeBytes("retry-payload".toByteArray())
        }
        val recId = db.backupDao().insertBackupRecord(
            BackupRecord(
                name = "RetryBackup",
                timestamp = fakeClockMs,
                sizeBytes = archiveFile.length(),
                fileCount = 1,
                status = "Completed",
                destinationType = "Local",
                destinationUri = Uri.fromFile(archiveDir).toString(),
                isEncrypted = false,
                isCompressed = true,
                artifactUris = com.example.cloud.BackupManifestGenerator.serializeArtifactUris(
                    listOf(Uri.fromFile(archiveFile).toString())
                )
            )
        )
        val record = db.backupDao().getBackupRecordById(recId)!!
        val manager = newManager()
        manager.enqueueBackupForUpload(record, explicitAccountIds = listOf(accId), scheduleWorker = false)

        val baseSandbox = tempFolder.newFolder("retry_sandbox")
        val delegate = FakeCloudProvider(context, rootDir = baseSandbox)
        val alwaysNetworkErrorProvider = object : CloudProvider by delegate {
            override suspend fun upload(
                localUri: Uri,
                remotePath: String,
                onProgress: (Long, Long) -> Unit
            ): CloudResult<CloudUploadResult> {
                return CloudResult.Failure(CloudError.Network("Simulated transient timeout"))
            }
        }

        // Expect 5 retryable failures with exponential backoff: 30s, 60s, 120s, 240s, 480s
        val expectedBackoffs = listOf(30_000L, 60_000L, 120_000L, 240_000L, 480_000L)
        for ((index, expectedBackoff) in expectedBackoffs.withIndex()) {
            val expectedAttempt = index + 1
            val outcome = manager.processPendingQueue(providerFactory = { alwaysNetworkErrorProvider })
            assertEquals(1, outcome.retryableCount)
            assertEquals(expectedBackoff, outcome.nextRetryDelayMs)

            val task = db.uploadTaskDao().getTasksForBackupOnce(recId).first()
            assertEquals(UploadTask.STATE_FAILED_RETRYABLE, task.state)
            assertEquals(expectedAttempt, task.retryCount)
            assertEquals(fakeClockMs + expectedBackoff, task.nextRetryAt)

            // Before nextRetryAt, running queue must NOT attempt early retry
            fakeClockMs += expectedBackoff - 1_000L
            val prematureOutcome = manager.processPendingQueue(providerFactory = { alwaysNetworkErrorProvider })
            assertEquals(0, prematureOutcome.retryableCount)
            assertEquals(0, prematureOutcome.verifiedCount)
            assertEquals(1_000L, prematureOutcome.nextRetryDelayMs)

            // Advance past nextRetryAt
            fakeClockMs += 1_000L
        }

        // 6th failure exceeds MAX_RETRIES (5) -> must become FAILED_FATAL
        val finalOutcome = manager.processPendingQueue(providerFactory = { alwaysNetworkErrorProvider })
        assertEquals(0, finalOutcome.retryableCount)
        assertEquals(1, finalOutcome.fatalFailures.size)

        val finalTask = db.uploadTaskDao().getTasksForBackupOnce(recId).first()
        assertEquals(UploadTask.STATE_FAILED_FATAL, finalTask.state)
        assertTrue(finalTask.lastError?.contains("after 5 retries") == true)
    }

    @Test
    fun `resume after simulated failure uses FakeCloudProvider partial state and completes`() = runTest {
        val accId = db.cloudAccountDao().insertAccount(
            CloudAccount(
                providerId = FakeCloudProvider.PROVIDER_ID,
                nickname = "Resumable Cloud",
                remoteBasePath = "Resumable/",
                isDefault = true,
                enabled = true
            )
        )

        val archiveDir = tempFolder.newFolder("resume_archives")
        val payload = ByteArray(128 * 1024) { (it * 17 % 251).toByte() }
        val archiveFile = File(archiveDir, "ResumeBackup.zip").apply { writeBytes(payload) }

        val recId = db.backupDao().insertBackupRecord(
            BackupRecord(
                name = "ResumeBackup",
                timestamp = fakeClockMs,
                sizeBytes = archiveFile.length(),
                fileCount = 1,
                status = "Completed",
                destinationType = "Local",
                destinationUri = Uri.fromFile(archiveDir).toString(),
                isEncrypted = false,
                isCompressed = true,
                artifactUris = com.example.cloud.BackupManifestGenerator.serializeArtifactUris(
                    listOf(Uri.fromFile(archiveFile).toString())
                )
            )
        )
        val record = db.backupDao().getBackupRecordById(recId)!!
        val manager = newManager()
        manager.enqueueBackupForUpload(record, explicitAccountIds = listOf(accId), scheduleWorker = false)

        val sandboxRoot = tempFolder.newFolder("resume_sandbox")
        val fakeProvider = FakeCloudProvider(context, rootDir = sandboxRoot)

        var archiveUploadAttempts = 0
        var lastResumedFromByte = -1L
        val dropOnFirstAttemptProvider = object : CloudProvider by fakeProvider {
            override suspend fun upload(
                localUri: Uri,
                remotePath: String,
                onProgress: (Long, Long) -> Unit
            ): CloudResult<CloudUploadResult> {
                if (remotePath.endsWith(".zip")) {
                    archiveUploadAttempts++
                    if (archiveUploadAttempts == 1) {
                        // Write first 64 KB to FakeCloudProvider's .part file, emit progress, then simulate socket drop
                        val halfBytes = 64 * 1024
                        val cleanRel = remotePath.trimStart('/')
                        val partFile = File(sandboxRoot, "$cleanRel.part")
                        partFile.parentFile?.mkdirs()
                        partFile.writeBytes(payload.copyOfRange(0, halfBytes))
                        onProgress(halfBytes.toLong(), payload.size.toLong())
                        return CloudResult.Failure(CloudError.Network("Simulated socket drop at 50%"))
                    }
                }
                val result = fakeProvider.upload(localUri, remotePath, onProgress)
                if (remotePath.endsWith(".zip") && result is CloudResult.Success) {
                    lastResumedFromByte = result.value.resumedFromByte
                }
                return result
            }
        }

        // Attempt 1 fails mid-upload with retryable error & persists partial uploadedBytes
        val firstOutcome = manager.processPendingQueue(providerFactory = { dropOnFirstAttemptProvider })
        assertEquals(1, firstOutcome.retryableCount)
        val afterFirst = db.uploadTaskDao().getTasksForBackupOnce(recId).first()
        assertEquals(UploadTask.STATE_FAILED_RETRYABLE, afterFirst.state)
        assertEquals(64L * 1024L, afterFirst.uploadedBytes)

        // Advance past backoff and retry -> resumes from 64 KB and verifies
        fakeClockMs = afterFirst.nextRetryAt
        val secondOutcome = manager.processPendingQueue(providerFactory = { dropOnFirstAttemptProvider })
        assertEquals(1, secondOutcome.verifiedCount)
        assertEquals(64L * 1024L, lastResumedFromByte)

        val verifiedTask = db.uploadTaskDao().getTasksForBackupOnce(recId).first()
        assertEquals(UploadTask.STATE_VERIFIED, verifiedTask.state)

        val remoteFile = File(sandboxRoot, "Resumable/ResumeBackup/ResumeBackup.zip")
        assertTrue(remoteFile.exists())
        assertArrayEquals(payload, remoteFile.readBytes())
        assertTrue(File(sandboxRoot, "Resumable/ResumeBackup/ResumeBackup.manifest.json").exists())
    }

    @Test
    fun `no plaintext upload occurs when encryption is enabled`() = runTest {
        val secretPlaintextMarker = "TOP_SECRET_PLAINTEXT_MARKER_2026"
        val masterPassword = "MySuperSecretPassword#2026"

        val sourceDir = tempFolder.newFolder("secret_sources")
        val secretFile = File(sourceDir, "private_notes.txt").apply {
            writeText("$secretPlaintextMarker\nBank PIN: 998877")
        }

        val localBackupDir = tempFolder.newFolder("encrypted_backups")
        val backupRepo = BackupRepository(
            context = context,
            backupDao = db.backupDao(),
            uploadTaskDao = db.uploadTaskDao()
        )
        val fileItem = FileItem(
            id = 1,
            name = secretFile.name,
            size = "${secretFile.length()} B",
            date = "Today",
            path = secretFile.absolutePath,
            isSelected = true,
            type = "Documents",
            uriString = Uri.fromFile(secretFile).toString(),
            sizeBytes = secretFile.length(),
            mimeType = "text/plain",
            lastModified = secretFile.lastModified(),
            relativePath = "private_notes.txt"
        )

        val backupRes = backupRepo.executeBackup(
            sourceFiles = listOf(fileItem),
            destinationTreeUriString = Uri.fromFile(localBackupDir).toString(),
            isCompress = true,
            isEncrypt = true,
            password = masterPassword,
            skipDuplicates = false,
            backupNamePrefix = "FullBackup"
        )
        assertTrue(backupRes.isSuccess)
        val record = backupRes.getOrNull()!!
        assertTrue(record.isEncrypted)

        val accId = db.cloudAccountDao().insertAccount(
            CloudAccount(
                providerId = FakeCloudProvider.PROVIDER_ID,
                nickname = "Encrypted Cloud",
                remoteBasePath = "EncryptedVault/",
                isDefault = true,
                enabled = true
            )
        )
        val manager = newManager()
        val taskIds = manager.enqueueBackupForUpload(record, explicitAccountIds = listOf(accId), scheduleWorker = false)
        assertEquals(1, taskIds.size)

        val sandbox = tempFolder.newFolder("encrypted_sandbox")
        val fakeProvider = FakeCloudProvider(context, rootDir = sandbox)
        val outcome = manager.processPendingQueue(providerFactory = { fakeProvider })

        assertEquals(1, outcome.verifiedCount)
        assertTrue(outcome.fatalFailures.isEmpty())

        val tasks = db.uploadTaskDao().getTasksForBackupOnce(record.id)
        assertTrue(tasks.all { it.remotePath.endsWith(".enc") })

        val remoteFolder = File(sandbox, "EncryptedVault/${record.name}")
        val uploadedFiles = remoteFolder.listFiles()?.toList().orEmpty()
        assertEquals(2, uploadedFiles.size)

        val encFile = uploadedFiles.firstOrNull { it.name.endsWith(".enc") }
        val manifestFile = uploadedFiles.firstOrNull { it.name.endsWith(".manifest.json") }
        assertNotNull("Encrypted .enc artifact must be uploaded", encFile)
        assertNotNull("Companion .manifest.json must be uploaded", manifestFile)
        assertFalse("No unencrypted .zip may be uploaded", uploadedFiles.any { it.name.endsWith(".zip") })

        // Verify .enc payload does not leak plaintext marker or ZIP magic header PK\u0003\u0004
        val encRaw = encFile!!.readBytes()
        val encLatin1 = String(encRaw, Charsets.ISO_8859_1)
        assertFalse("Encrypted artifact must NOT contain plaintext marker", encLatin1.contains(secretPlaintextMarker))
        assertFalse("Encrypted artifact must NOT start with unencrypted ZIP header", encLatin1.startsWith("PK\u0003\u0004"))

        // Verify manifest contains KDF/cipher parameters and NEVER contains the password
        val manifestText = manifestFile!!.readText()
        assertFalse("Manifest must NEVER contain master password", manifestText.contains(masterPassword))
        val json = JSONObject(manifestText)
        assertTrue(json.getBoolean("isEncrypted"))
        val encObj = json.getJSONObject("encryption")
        assertEquals("AES/GCM/NoPadding", encObj.getString("cipher"))
        assertEquals("PBKDF2WithHmacSHA256", encObj.getString("kdf"))
        assertEquals(65536, encObj.getInt("iterations"))

        // Security guard test: passing a non-.enc URI for an encrypted BackupRecord must be blocked FATAL
        val plainZip = File(localBackupDir, "BadPlain.zip").apply { writeBytes("PK\u0003\u0004leak".toByteArray()) }
        val badRecId = db.backupDao().insertBackupRecord(
            BackupRecord(
                name = "BadPlain",
                timestamp = fakeClockMs + 5000,
                sizeBytes = plainZip.length(),
                fileCount = 1,
                status = "Completed",
                destinationType = "Local",
                destinationUri = Uri.fromFile(localBackupDir).toString(),
                isEncrypted = true,
                isCompressed = true,
                artifactUris = com.example.cloud.BackupManifestGenerator.serializeArtifactUris(
                    listOf(Uri.fromFile(plainZip).toString())
                )
            )
        )
        val badRec = db.backupDao().getBackupRecordById(badRecId)!!
        manager.enqueueBackupForUpload(badRec, explicitAccountIds = listOf(accId), scheduleWorker = false)
        val blockedTasks = db.uploadTaskDao().getTasksForBackupOnce(badRecId)
        assertEquals(1, blockedTasks.size)
        assertEquals(UploadTask.STATE_FAILED_FATAL, blockedTasks.first().state)
        assertTrue(blockedTasks.first().lastError?.contains("Blocked plaintext") == true)
    }

    @Test
    fun `room migration 3 to 4 upgrades schema and preserves existing data`() = runTest {
        val dbFile = File(tempFolder.newFolder("mig34_db"), "mig34.db")
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.absolutePath)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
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
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `cloud_accounts` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `providerId` TEXT NOT NULL,
                            `nickname` TEXT NOT NULL,
                            `remoteBasePath` TEXT NOT NULL,
                            `createdAt` INTEGER NOT NULL,
                            `isDefault` INTEGER NOT NULL,
                            `enabled` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `backup_destinations` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `backupRecordId` INTEGER NOT NULL,
                            `cloudAccountId` INTEGER,
                            `destinationType` TEXT NOT NULL,
                            `state` TEXT NOT NULL,
                            `bytesUploaded` INTEGER NOT NULL,
                            `remotePath` TEXT NOT NULL,
                            `lastError` TEXT,
                            `updatedAt` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_backup_destinations_backupRecordId` ON `backup_destinations` (`backupRecordId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_backup_destinations_cloudAccountId` ON `backup_destinations` (`cloudAccountId`)")

                    db.execSQL(
                        """
                        INSERT INTO `backup_records`
                        (`id`, `name`, `timestamp`, `sizeBytes`, `fileCount`, `status`, `destinationType`, `destinationUri`, `isEncrypted`, `isCompressed`, `errorMessage`)
                        VALUES (22, 'V3_Backup', 1700000000000, 1024, 1, 'Completed', 'Local', 'file:///b', 0, 1, NULL)
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()

        val rawHelper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        rawHelper.writableDatabase.close()
        rawHelper.close()

        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, dbFile.absolutePath)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()
        try {
            val rec = migrated.backupDao().getBackupRecordById(22L)
            assertNotNull(rec)
            assertEquals("", rec?.artifactUris)

            val taskId = migrated.uploadTaskDao().insertTask(
                UploadTask(
                    backupRecordId = 22L,
                    cloudAccountId = 1L,
                    localFileUri = "file:///b/V3_Backup.zip",
                    remotePath = "Backups/V3_Backup/V3_Backup.zip",
                    totalBytes = 1024L
                )
            )
            assertTrue(taskId > 0L)
            assertEquals(1, migrated.uploadTaskDao().getTasksForBackupOnce(22L).size)
        } finally {
            migrated.close()
        }
    }
}
