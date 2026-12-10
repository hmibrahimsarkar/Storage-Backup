package com.example.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "backup_records")
data class BackupRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val timestamp: Long = System.currentTimeMillis(),
    val sizeBytes: Long,
    val fileCount: Int,
    val status: String, // "Completed", "Failed"
    val destinationType: String, // "Local", "Cloud"
    val destinationUri: String,
    val isEncrypted: Boolean = false,
    val isCompressed: Boolean = true,
    val errorMessage: String? = null,
    val artifactUris: String = ""
)
