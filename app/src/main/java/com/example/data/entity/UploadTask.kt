package com.example.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "upload_tasks",
    indices = [
        Index(value = ["backupRecordId"]),
        Index(value = ["cloudAccountId"]),
        Index(value = ["state"])
    ]
)
data class UploadTask(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val backupRecordId: Long,
    val cloudAccountId: Long,
    val localFileUri: String,
    val remotePath: String,
    val totalBytes: Long,
    val uploadedBytes: Long = 0L,
    val resumeToken: String? = null,
    val state: String = STATE_QUEUED,
    val retryCount: Int = 0,
    val nextRetryAt: Long = 0L,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val localSha256: String? = null
) {
    companion object {
        const val STATE_QUEUED = "QUEUED"
        const val STATE_UPLOADING = "UPLOADING"
        const val STATE_VERIFYING = "VERIFYING"
        const val STATE_VERIFIED = "VERIFIED"
        const val STATE_FAILED_RETRYABLE = "FAILED_RETRYABLE"
        const val STATE_FAILED_FATAL = "FAILED_FATAL"
        const val STATE_CANCELLED = "CANCELLED"

        fun isTerminalSuccess(state: String): Boolean = state == STATE_VERIFIED

        fun isTerminalFailureOrCancelled(state: String): Boolean =
            state == STATE_FAILED_FATAL || state == STATE_CANCELLED

        fun isActiveOrPending(state: String): Boolean =
            state == STATE_QUEUED ||
                state == STATE_UPLOADING ||
                state == STATE_VERIFYING ||
                state == STATE_FAILED_RETRYABLE
    }
}
