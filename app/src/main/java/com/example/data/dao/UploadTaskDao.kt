package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.entity.UploadTask
import kotlinx.coroutines.flow.Flow

@Dao
interface UploadTaskDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: UploadTask): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTasks(tasks: List<UploadTask>): List<Long>

    @Update
    suspend fun updateTask(task: UploadTask)

    @Query("SELECT * FROM upload_tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: Long): UploadTask?

    @Query("SELECT * FROM upload_tasks ORDER BY createdAt DESC, id DESC")
    fun observeAllTasks(): Flow<List<UploadTask>>

    @Query("SELECT * FROM upload_tasks ORDER BY createdAt ASC, id ASC")
    suspend fun getAllTasksOnce(): List<UploadTask>

    @Query("SELECT * FROM upload_tasks WHERE backupRecordId = :backupRecordId ORDER BY id ASC")
    fun observeTasksForBackup(backupRecordId: Long): Flow<List<UploadTask>>

    @Query("SELECT * FROM upload_tasks WHERE backupRecordId = :backupRecordId ORDER BY id ASC")
    suspend fun getTasksForBackupOnce(backupRecordId: Long): List<UploadTask>

    @Query(
        """
        SELECT * FROM upload_tasks
        WHERE state = 'QUEUED'
           OR (state = 'FAILED_RETRYABLE' AND nextRetryAt <= :nowMillis)
        ORDER BY createdAt ASC, id ASC
        """
    )
    suspend fun getRunnableTasks(nowMillis: Long): List<UploadTask>

    @Query(
        """
        SELECT * FROM upload_tasks
        WHERE state = 'FAILED_RETRYABLE' AND nextRetryAt > :nowMillis
        ORDER BY nextRetryAt ASC
        """
    )
    suspend fun getFutureRetryTasks(nowMillis: Long): List<UploadTask>

    @Query("SELECT * FROM upload_tasks WHERE state IN ('UPLOADING', 'VERIFYING') ORDER BY createdAt ASC")
    suspend fun getInterruptedActiveTasks(): List<UploadTask>

    @Query("UPDATE upload_tasks SET state = 'UPLOADING', lastError = NULL WHERE id = :taskId")
    suspend fun markUploading(taskId: Long)

    @Query("UPDATE upload_tasks SET uploadedBytes = :uploadedBytes, resumeToken = :resumeToken WHERE id = :taskId")
    suspend fun updateProgress(taskId: Long, uploadedBytes: Long, resumeToken: String?)

    @Query("UPDATE upload_tasks SET uploadedBytes = :uploadedBytes, resumeToken = :resumeToken WHERE id = :taskId")
    fun updateProgressSync(taskId: Long, uploadedBytes: Long, resumeToken: String?)

    @Query("UPDATE upload_tasks SET localSha256 = :sha256, totalBytes = :totalBytes WHERE id = :taskId")
    suspend fun updateFileMetadata(taskId: Long, sha256: String, totalBytes: Long)

    @Query("UPDATE upload_tasks SET state = 'VERIFYING', uploadedBytes = totalBytes WHERE id = :taskId")
    suspend fun markVerifying(taskId: Long)

    @Query(
        """
        UPDATE upload_tasks
        SET state = 'VERIFIED',
            uploadedBytes = :totalBytes,
            totalBytes = :totalBytes,
            resumeToken = NULL,
            lastError = NULL,
            nextRetryAt = 0
        WHERE id = :taskId
        """
    )
    suspend fun markVerified(taskId: Long, totalBytes: Long)

    @Query(
        """
        UPDATE upload_tasks
        SET state = 'FAILED_RETRYABLE',
            retryCount = :retryCount,
            nextRetryAt = :nextRetryAt,
            lastError = :error
        WHERE id = :taskId
        """
    )
    suspend fun markFailedRetryable(taskId: Long, retryCount: Int, nextRetryAt: Long, error: String)

    @Query(
        """
        UPDATE upload_tasks
        SET state = 'FAILED_FATAL',
            lastError = :error
        WHERE id = :taskId
        """
    )
    suspend fun markFailedFatal(taskId: Long, error: String)

    @Query("UPDATE upload_tasks SET state = 'CANCELLED', lastError = 'Cancelled by user' WHERE id = :taskId")
    suspend fun markCancelled(taskId: Long)

    @Query(
        """
        UPDATE upload_tasks
        SET state = 'CANCELLED', lastError = 'Cancelled by user'
        WHERE backupRecordId = :backupRecordId
          AND state IN ('QUEUED', 'UPLOADING', 'VERIFYING', 'FAILED_RETRYABLE')
        """
    )
    suspend fun cancelActiveTasksForBackup(backupRecordId: Long)

    @Query(
        """
        UPDATE upload_tasks
        SET state = 'QUEUED', nextRetryAt = 0, lastError = NULL, retryCount = 0
        WHERE id = :taskId
        """
    )
    suspend fun resetTaskForManualRetry(taskId: Long)

    @Query(
        """
        UPDATE upload_tasks
        SET state = 'QUEUED', nextRetryAt = 0, lastError = NULL, retryCount = 0
        WHERE backupRecordId = :backupRecordId
          AND state IN ('FAILED_RETRYABLE', 'FAILED_FATAL', 'CANCELLED')
        """
    )
    suspend fun resetFailedTasksForBackup(backupRecordId: Long)

    @Query("DELETE FROM upload_tasks WHERE backupRecordId = :backupRecordId")
    suspend fun deleteTasksForBackup(backupRecordId: Long)

    @Query("SELECT COALESCE(SUM(totalBytes), 0) FROM upload_tasks WHERE state = 'VERIFIED'")
    fun observeTotalVerifiedBytes(): Flow<Long>

    @Query("SELECT COUNT(*) FROM upload_tasks WHERE state = 'VERIFIED'")
    fun observeVerifiedCount(): Flow<Int>

    @Query(
        """
        SELECT MAX(updatedAt) FROM backup_destinations
        WHERE destinationType = 'CLOUD' AND (state = 'VERIFIED' OR state = 'COMPLETED')
        """
    )
    fun observeLastCloudSyncTimestamp(): Flow<Long?>
}
