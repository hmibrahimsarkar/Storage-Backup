package com.example.cloud

import com.example.BuildConfig
import com.example.data.entity.BackupRecord
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Generates companion `<backupName>.manifest.json` metadata uploaded next to every backup archive.
 * Contains non-sensitive backup details and public KDF/cipher parameters when encrypted;
 * never writes passwords, derived keys, or private credentials.
 */
object BackupManifestGenerator {

    fun generateManifestJson(
        record: BackupRecord,
        artifactNames: List<String>,
        appVersion: String = BuildConfig.VERSION_NAME
    ): String {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val root = JSONObject()
        root.put("schemaVersion", 1)
        root.put("name", record.name)
        root.put("timestamp", record.timestamp)
        root.put("dateIso", isoFormatter.format(Date(record.timestamp)))
        root.put("fileCount", record.fileCount)
        root.put("sizeBytes", record.sizeBytes)
        root.put("isCompressed", record.isCompressed)
        root.put("isEncrypted", record.isEncrypted)
        root.put("appVersion", appVersion)

        val artifactsArray = JSONArray()
        artifactNames.forEach { artifactsArray.put(it) }
        root.put("artifacts", artifactsArray)

        if (record.isEncrypted) {
            val enc = JSONObject()
            enc.put("cipher", "AES/GCM/NoPadding")
            enc.put("tagLengthBits", 128)
            enc.put("kdf", "PBKDF2WithHmacSHA256")
            enc.put("iterations", 65536)
            enc.put("keyLengthBits", 256)
            enc.put("saltBytes", 16)
            enc.put("ivBytes", 12)
            enc.put("headerLayout", "salt(16B) || iv(12B) || gcmCiphertext")
            root.put("encryption", enc)
        }

        return root.toString(2)
    }

    fun serializeArtifactUris(uris: List<String>): String {
        if (uris.isEmpty()) return ""
        val arr = JSONArray()
        uris.forEach { if (it.isNotBlank()) arr.put(it) }
        return arr.toString()
    }

    fun parseArtifactUris(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(trimmed)
            buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "").trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
