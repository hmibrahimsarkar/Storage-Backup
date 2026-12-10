package com.example.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "backed_up_file_hashes",
    indices = [
        Index(value = ["hash"]),
        Index(value = ["backupRecordId"]),
        Index(value = ["destinationKey"]),
        Index(value = ["hash", "destinationKey"])
    ]
)
data class BackedUpFileHash(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val hash: String,
    val backupRecordId: Long,
    val filePath: String = "",
    val destinationKey: String = "",
    val timestamp: Long = System.currentTimeMillis()
)
