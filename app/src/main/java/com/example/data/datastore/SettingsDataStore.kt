package com.example.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_settings")

data class UserSettings(
    val defaultBackupUri: String = "",
    val defaultBackupPathName: String = "Not set (Tap to choose folder)",
    val isCompressionEnabled: Boolean = true,
    val isEncryptionEnabled: Boolean = false,
    val isNotificationsEnabled: Boolean = true,
    val isSkipDuplicatesEnabled: Boolean = true,
    val backupDestinationType: String = "Local" // "Local" or "Cloud"
)

class SettingsDataStore(private val context: Context) {

    private val KEY_BACKUP_URI = stringPreferencesKey("default_backup_uri")
    private val KEY_BACKUP_PATH_NAME = stringPreferencesKey("default_backup_path_name")
    private val KEY_COMPRESSION = booleanPreferencesKey("is_compression_enabled")
    private val KEY_ENCRYPTION = booleanPreferencesKey("is_encryption_enabled")
    private val KEY_NOTIFICATIONS = booleanPreferencesKey("is_notifications_enabled")
    private val KEY_SKIP_DUPLICATES = booleanPreferencesKey("is_skip_duplicates_enabled")
    private val KEY_DESTINATION_TYPE = stringPreferencesKey("backup_destination_type")

    val settingsFlow: Flow<UserSettings> = context.dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            UserSettings(
                defaultBackupUri = preferences[KEY_BACKUP_URI] ?: "",
                defaultBackupPathName = preferences[KEY_BACKUP_PATH_NAME] ?: "Not set (Tap to choose folder)",
                isCompressionEnabled = preferences[KEY_COMPRESSION] ?: true,
                isEncryptionEnabled = preferences[KEY_ENCRYPTION] ?: false,
                isNotificationsEnabled = preferences[KEY_NOTIFICATIONS] ?: true,
                isSkipDuplicatesEnabled = preferences[KEY_SKIP_DUPLICATES] ?: true,
                backupDestinationType = preferences[KEY_DESTINATION_TYPE] ?: "Local"
            )
        }

    suspend fun setDefaultBackupUri(uri: String, displayName: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_BACKUP_URI] = uri
            preferences[KEY_BACKUP_PATH_NAME] = displayName
        }
    }

    suspend fun setCompressionEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_COMPRESSION] = enabled
        }
    }

    suspend fun setEncryptionEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_ENCRYPTION] = enabled
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_NOTIFICATIONS] = enabled
        }
    }

    suspend fun setSkipDuplicatesEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_SKIP_DUPLICATES] = enabled
        }
    }

    suspend fun setBackupDestinationType(type: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_DESTINATION_TYPE] = type
        }
    }
}
