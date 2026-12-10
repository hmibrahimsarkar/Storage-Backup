package com.example.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "smart_backup_index",
    indices = [Index(value = ["destinationKey"])]
)
data class SmartBackupEntry(
    @PrimaryKey
    val filePath: String,
    val fileSize: Long,
    val lastModified: Long,
    val hash: String,
    val destinationKey: String = "",
    val lastBackupTimestamp: Long = System.currentTimeMillis()
)
