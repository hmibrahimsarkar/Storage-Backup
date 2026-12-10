package com.example.data.entity

import android.os.Build
import androidx.room.Entity
import androidx.room.PrimaryKey

fun defaultCloudRemoteBasePath(): String {
    val rawDevice = (Build.MODEL ?: "Android").trim()
    val safeDevice = rawDevice.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Device" }
    return "StorageBackupFiles/$safeDevice/"
}

@Entity(tableName = "cloud_accounts")
data class CloudAccount(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val providerId: String,
    val nickname: String,
    val remoteBasePath: String = defaultCloudRemoteBasePath(),
    val createdAt: Long = System.currentTimeMillis(),
    val isDefault: Boolean = false,
    val enabled: Boolean = true
)
