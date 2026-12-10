package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.entity.BackupRecord
import com.example.model.ConflictResolution
import com.example.model.FileItem
import com.example.repository.BackupRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupEngineUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: BackupRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BackupRepository(context, db.backupDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun toFileItem(
        file: File,
        relativePath: String,
        id: Int = 1,
        type: String = "Documents"
    ): FileItem {
        return FileItem(
            id = id,
            name = file.name,
            size = "${file.length()} B",
            date = "Today",
            path = file.absolutePath,
            isSelected = true,
            type = type,
            uriString = Uri.fromFile(file).toString(),
            sizeBytes = file.length(),
            mimeType = "application/octet-stream",
            lastModified = file.lastModified(),
            relativePath = relativePath
        )
    }

    @Test
    fun `streaming hash equals in-memory hash across multiple buffer chunks`() {
        val size = 256 * 1024 + 137 // Multi-chunk non-aligned payload (~256 KB)
        val payload = ByteArray(size) { index -> ((index * 31 + 7) and 0xFF).toByte() }

        val inMemoryDigest = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        val streamHash = repository.computeStreamSha256(ByteArrayInputStream(payload), bufferSize = 32768)

        assertEquals(inMemoryDigest, streamHash)
    }

    @Test
    fun `zip-slip rejection prevents path traversal in helper and executeRestore`() = runTest {
        val baseDir = tempFolder.newFolder("safe_restore_target")

        // Direct path helper check
        var helperThrew = false
        try {
            repository.resolveSafeZipDestination(baseDir, "../../evil.txt")
        } catch (_: SecurityException) {
            helperThrew = true
        }
        assertTrue("resolveSafeZipDestination must throw SecurityException for traversal", helperThrew)

        // Full archive restore zip-slip check
        val archiveDir = tempFolder.newFolder("malicious_archives")
        val zipFile = File(archiveDir, "MaliciousBackup.zip")
        ZipOutputStream(zipFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("../../outside_escape.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }

        val maliciousRecord = BackupRecord(
            id = 99L,
            name = "MaliciousBackup",
            timestamp = System.currentTimeMillis(),
            sizeBytes = zipFile.length(),
            fileCount = 1,
            status = "Completed",
            destinationType = "Local",
            destinationUri = Uri.fromFile(archiveDir).toString(),
            isEncrypted = false,
            isCompressed = true
        )

        val result = repository.executeRestore(
            backupRecord = maliciousRecord,
            customRestoreDir = baseDir
        )

        assertTrue("executeRestore must reject zip-slip archive", result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        val escapedFile = File(baseDir.parentFile?.parentFile, "outside_escape.txt")
        assertTrue("Escaped file must never be created", !escapedFile.exists())
    }

    @Test
    fun `encrypt then decrypt round trip restores exact files and clears memory password`() = runTest {
        val srcDir = tempFolder.newFolder("sources")
        val file1 = File(srcDir, "photo1.bin").apply {
            writeBytes(ByteArray(40_000) { (it % 251).toByte() })
        }
        val file2 = File(srcDir, "notes.txt").apply {
            writeText("Sensitive encrypted note content\nLine 2")
        }

        val items = listOf(
            toFileItem(file1, "Photos/Vacation/photo1.bin", id = 1, type = "Photos"),
            toFileItem(file2, "Documents/Work/notes.txt", id = 2, type = "Documents")
        )

        val destDir = tempFolder.newFolder("encrypted_backups")
        val destUri = Uri.fromFile(destDir).toString()
        val password = "SuperSecretPassword#2026"
        repository.inMemoryPassword = password

        val backupResult = repository.executeBackup(
            sourceFiles = items,
            destinationTreeUriString = destUri,
            isCompress = true,
            isEncrypt = true,
            password = password,
            skipDuplicates = true,
            backupNamePrefix = "RoundTrip"
        )

        assertTrue("Encrypted backup should succeed", backupResult.isSuccess)
        assertNull("inMemoryPassword must be cleared after backup", repository.inMemoryPassword)

        val record = backupResult.getOrThrow()
        assertTrue(record.isEncrypted)
        assertEquals(2, record.fileCount)

        val restoreDir = tempFolder.newFolder("restored_output")
        val restoreResult = repository.executeRestore(
            backupRecord = record,
            password = password,
            customRestoreDir = restoreDir,
            conflictResolution = ConflictResolution.REPLACE
        )

        assertTrue("Decryption and restore should succeed: ${restoreResult.exceptionOrNull()}", restoreResult.isSuccess)
        assertEquals(2, restoreResult.getOrNull())

        val restoredFile1 = File(restoreDir, "Photos/Vacation/photo1.bin")
        val restoredFile2 = File(restoreDir, "Documents/Work/notes.txt")
        assertTrue(restoredFile1.exists())
        assertTrue(restoredFile2.exists())
        assertArrayEquals(file1.readBytes(), restoredFile1.readBytes())
        assertEquals(file2.readText(), restoredFile2.readText())
    }

    @Test
    fun `wrong password failure returns clear decryption error message`() = runTest {
        val srcDir = tempFolder.newFolder("wrong_pwd_src")
        val secretFile = File(srcDir, "secret.txt").apply {
            writeText("Top secret payload that must not decrypt with wrong password.")
        }
        val destDir = tempFolder.newFolder("wrong_pwd_dest")
        val destUri = Uri.fromFile(destDir).toString()

        val backupResult = repository.executeBackup(
            sourceFiles = listOf(toFileItem(secretFile, "Documents/secret.txt")),
            destinationTreeUriString = destUri,
            isCompress = true,
            isEncrypt = true,
            password = "CorrectPassword123!",
            skipDuplicates = false,
            backupNamePrefix = "EncryptedTest"
        )
        assertTrue(backupResult.isSuccess)
        val record = backupResult.getOrThrow()

        val restoreDir = tempFolder.newFolder("wrong_pwd_restore")
        val wrongResult = repository.executeRestore(
            backupRecord = record,
            password = "WrongPassword999!",
            customRestoreDir = restoreDir
        )

        assertTrue("Restore with wrong password must fail", wrongResult.isFailure)
        val message = wrongResult.exceptionOrNull()?.message ?: ""
        assertTrue(
            "Expected clear wrong password error message, got: $message",
            message.contains("Incorrect master password", ignoreCase = true)
        )
    }

    @Test
    fun `smart backup change detection detects new, resized, and modified-content files`() = runTest {
        val srcDir = tempFolder.newFolder("smart_src")
        val unchanged = File(srcDir, "unchanged.txt").apply { writeText("AAAA_1111") }
        val resized = File(srcDir, "resized.txt").apply { writeText("InitialContent") }

        val destDir = tempFolder.newFolder("smart_dest")
        val destUri = Uri.fromFile(destDir).toString()

        // 1. Initial backup populates SmartBackupEntry index
        val initialItems = listOf(
            toFileItem(unchanged, "Docs/unchanged.txt", id = 1),
            toFileItem(resized, "Docs/resized.txt", id = 2)
        )
        val firstBackup = repository.executeBackup(
            sourceFiles = initialItems,
            destinationTreeUriString = destUri,
            isCompress = true,
            isEncrypt = false,
            password = "",
            skipDuplicates = true,
            backupNamePrefix = "Smart"
        )
        assertTrue(firstBackup.isSuccess)

        // 2. Immediately running Smart Backup with no changes -> 0 files
        val noChangeFiltered = repository.filterFilesForSmartBackup(initialItems, destUri)
        assertEquals(0, noChangeFiltered.size)

        // 3. Modify resized file size, add a new file, and alter unchanged content with SAME size & timestamp
        val originalLastMod = unchanged.lastModified()
        unchanged.writeText("BBBB_2222") // Same 9 bytes!
        unchanged.setLastModified(originalLastMod)

        resized.writeText("InitialContent_EXTENDED")
        resized.setLastModified(originalLastMod + 5000)

        val newFile = File(srcDir, "brand_new.txt").apply { writeText("Brand new file") }

        val nextCandidates = listOf(
            toFileItem(unchanged, "Docs/unchanged.txt", id = 1),
            toFileItem(resized, "Docs/resized.txt", id = 2),
            toFileItem(newFile, "Docs/brand_new.txt", id = 3)
        )

        val changed = repository.filterFilesForSmartBackup(nextCandidates, destUri)
        val changedNames = changed.map { it.name }.toSet()

        assertEquals(setOf("unchanged.txt", "resized.txt", "brand_new.txt"), changedNames)
    }

    @Test
    fun `skipDuplicates is scoped per destination and cleaned up on record deletion`() = runTest {
        val srcDir = tempFolder.newFolder("dup_src")
        val sample = File(srcDir, "sample.txt").apply { writeText("Duplicate scoping test content") }
        val item = toFileItem(sample, "Docs/sample.txt", id = 1)

        val destA = Uri.fromFile(tempFolder.newFolder("dest_A")).toString()
        val destB = Uri.fromFile(tempFolder.newFolder("dest_B")).toString()

        val backupA1 = repository.executeBackup(listOf(item), destA, isCompress = true, isEncrypt = false, password = "", skipDuplicates = true)
        assertTrue(backupA1.isSuccess)
        val recordA1 = backupA1.getOrThrow()
        assertEquals(1, recordA1.fileCount)

        // Same file backed up to Dest B MUST NOT be skipped because Dest B is a different destination
        val backupB = repository.executeBackup(listOf(item), destB, isCompress = true, isEncrypt = false, password = "", skipDuplicates = true)
        assertTrue(backupB.isSuccess)
        assertEquals(1, backupB.getOrThrow().fileCount)

        // Deleting Dest A backup clears its hashes so Dest A can back up the file again
        repository.deleteRecord(recordA1.id)
        val backupA2 = repository.executeBackup(listOf(item), destA, isCompress = true, isEncrypt = false, password = "", skipDuplicates = true)
        assertTrue(backupA2.isSuccess)
        assertEquals(1, backupA2.getOrThrow().fileCount)
    }
}
