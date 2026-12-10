package com.example.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "backup_destinations",
    indices = [
        Index(value = ["backupRecordId"]),
        Index(value = ["cloudAccountId"])
    ]
)
data class BackupDestination(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val backupRecordId: Long,
    val cloudAccountId: Long? = null, // null indicates LOCAL destination
    val destinationType: String = TYPE_LOCAL, // "LOCAL" or "CLOUD"
    val state: String = STATE_PENDING, // "PENDING", "IN_PROGRESS", "COMPLETED", "FAILED", "CANCELLED"
    val bytesUploaded: Long = 0L,
    val remotePath: String = "",
    val lastError: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val TYPE_LOCAL = "LOCAL"
        const val TYPE_CLOUD = "CLOUD"

        const val STATE_PENDING = "PENDING"
        const val STATE_IN_PROGRESS = "IN_PROGRESS"
        const val STATE_COMPLETED = "COMPLETED"
        const val STATE_VERIFIED = "VERIFIED"
        const val STATE_FAILED = "FAILED"
        const val STATE_CANCELLED = "CANCELLED"

        fun isSyncedState(state: String): Boolean = state == STATE_COMPLETED || state == STATE_VERIFIED
    }
}
