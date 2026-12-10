package com.example.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.entity.BackedUpFileHash
import com.example.data.entity.BackupRecord
import kotlinx.coroutines.flow.Flow

@Dao
interface BackupDao {

    @Query("SELECT * FROM backup_records ORDER BY timestamp DESC")
    fun getAllBackupRecords(): Flow<List<BackupRecord>>

    @Query("SELECT * FROM backup_records WHERE destinationType = :destinationType ORDER BY timestamp DESC")
    fun getBackupRecordsByDestination(destinationType: String): Flow<List<BackupRecord>>

    @Query("SELECT * FROM backup_records WHERE id = :id LIMIT 1")
    suspend fun getBackupRecordById(id: Long): BackupRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupRecord(record: BackupRecord): Long

    @Update
    suspend fun updateBackupRecord(record: BackupRecord)

    @Delete
    suspend fun deleteBackupRecord(record: BackupRecord)

    @Query("DELETE FROM backup_records WHERE id = :id")
    suspend fun deleteBackupRecordById(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFileHashes(hashes: List<BackedUpFileHash>)

    @Query("SELECT EXISTS(SELECT 1 FROM backed_up_file_hashes WHERE hash = :hash AND destinationKey = :destinationKey LIMIT 1)")
    suspend fun isFileHashExists(hash: String, destinationKey: String = ""): Boolean

    @Query("DELETE FROM backed_up_file_hashes WHERE backupRecordId = :backupRecordId")
    suspend fun deleteHashesForBackupRecord(backupRecordId: Long)

    @Query("SELECT hash FROM backed_up_file_hashes WHERE destinationKey = :destinationKey")
    suspend fun getAllKnownHashes(destinationKey: String = ""): List<String>

    @Query("SELECT * FROM backup_records WHERE status = 'Completed' ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestSuccessfulBackup(): BackupRecord?

    @Query("SELECT * FROM smart_backup_index WHERE filePath = :filePath LIMIT 1")
    suspend fun getSmartBackupEntry(filePath: String): com.example.data.entity.SmartBackupEntry?

    @Query("SELECT * FROM smart_backup_index")
    suspend fun getAllSmartBackupEntries(): List<com.example.data.entity.SmartBackupEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSmartBackupEntries(entries: List<com.example.data.entity.SmartBackupEntry>)

    @Query("DELETE FROM smart_backup_index WHERE destinationKey = :destinationKey")
    suspend fun clearSmartBackupForDestination(destinationKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDestination(destination: com.example.data.entity.BackupDestination): Long

    @Update
    suspend fun updateDestination(destination: com.example.data.entity.BackupDestination)

    @Query("SELECT * FROM backup_destinations WHERE backupRecordId = :backupRecordId ORDER BY id ASC")
    fun getDestinationsForBackup(backupRecordId: Long): Flow<List<com.example.data.entity.BackupDestination>>

    @Query("SELECT * FROM backup_destinations WHERE backupRecordId = :backupRecordId ORDER BY id ASC")
    suspend fun getDestinationsForBackupOnce(backupRecordId: Long): List<com.example.data.entity.BackupDestination>

    @Query("SELECT * FROM backup_destinations ORDER BY id ASC")
    fun observeAllDestinations(): Flow<List<com.example.data.entity.BackupDestination>>

    @Query("SELECT * FROM backup_destinations WHERE backupRecordId = :backupRecordId AND cloudAccountId = :cloudAccountId LIMIT 1")
    suspend fun getDestinationForBackupAndAccount(
        backupRecordId: Long,
        cloudAccountId: Long
    ): com.example.data.entity.BackupDestination?

    @Query(
        """
        UPDATE backup_destinations
        SET state = :state, bytesUploaded = :bytesUploaded, lastError = :lastError, updatedAt = :updatedAt
        WHERE backupRecordId = :backupRecordId AND cloudAccountId = :cloudAccountId
        """
    )
    suspend fun updateCloudDestinationState(
        backupRecordId: Long,
        cloudAccountId: Long,
        state: String,
        bytesUploaded: Long,
        lastError: String?,
        updatedAt: Long
    )

    @Query(
        """
        UPDATE backup_destinations
        SET state = 'CANCELLED', lastError = 'Cancelled by user', updatedAt = :updatedAt
        WHERE backupRecordId = :backupRecordId
          AND destinationType = 'CLOUD'
          AND state IN ('PENDING', 'IN_PROGRESS')
        """
    )
    suspend fun cancelActiveCloudDestinationsForBackup(backupRecordId: Long, updatedAt: Long)

    @Query("DELETE FROM backup_destinations WHERE backupRecordId = :backupRecordId")
    suspend fun deleteDestinationsForBackup(backupRecordId: Long)
}
