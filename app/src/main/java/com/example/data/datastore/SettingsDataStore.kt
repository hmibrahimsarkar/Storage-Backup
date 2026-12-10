package com.example.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.entity.CloudAccount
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
    val backupDestinationType: String = "Local", // "Local" or "Cloud"
    // Stage 3: Auto-upload, multi-cloud destination selection, network/power constraints, speed cap
    val isAutoUploadEnabled: Boolean = true,
    val hasCustomCloudDestinations: Boolean = false,
    val selectedCloudDestinationIds: Set<Long> = emptySet(),
    val uploadWifiOnly: Boolean = true,
    val uploadAllowMobileData: Boolean = false,
    val uploadOnlyWhileCharging: Boolean = false,
    val uploadBatteryNotLow: Boolean = true,
    val uploadSpeedLimitKbps: Int = 0 // 0 = Unlimited
) {
    /**
     * Resolves which enabled cloud accounts should receive automatic uploads.
     * Falls back to enabled default account(s) when the user has not customized multi-cloud picks.
     */
    fun resolveTargetCloudAccounts(allAccounts: List<CloudAccount>): List<CloudAccount> {
        val enabledAccounts = allAccounts.filter { it.enabled }
        if (enabledAccounts.isEmpty()) return emptyList()
        if (hasCustomCloudDestinations) {
            return enabledAccounts.filter { it.id in selectedCloudDestinationIds }
        }
        val defaults = enabledAccounts.filter { it.isDefault }
        return defaults.ifEmpty { listOf(enabledAccounts.first()) }
    }
}

class SettingsDataStore(
    private val context: Context,
    private val storeOverride: DataStore<Preferences>? = null
) {
    private val dataStoreInstance: DataStore<Preferences>
        get() = storeOverride ?: context.dataStore

    private val KEY_BACKUP_URI = stringPreferencesKey("default_backup_uri")
    private val KEY_BACKUP_PATH_NAME = stringPreferencesKey("default_backup_path_name")
    private val KEY_COMPRESSION = booleanPreferencesKey("is_compression_enabled")
    private val KEY_ENCRYPTION = booleanPreferencesKey("is_encryption_enabled")
    private val KEY_NOTIFICATIONS = booleanPreferencesKey("is_notifications_enabled")
    private val KEY_SKIP_DUPLICATES = booleanPreferencesKey("is_skip_duplicates_enabled")
    private val KEY_DESTINATION_TYPE = stringPreferencesKey("backup_destination_type")

    private val KEY_AUTO_UPLOAD = booleanPreferencesKey("auto_upload_after_backup")
    private val KEY_HAS_CUSTOM_CLOUD_DESTS = booleanPreferencesKey("has_custom_cloud_destinations")
    private val KEY_SELECTED_CLOUD_IDS = stringSetPreferencesKey("selected_cloud_destination_ids")
    private val KEY_UPLOAD_WIFI_ONLY = booleanPreferencesKey("upload_wifi_only")
    private val KEY_UPLOAD_ALLOW_MOBILE = booleanPreferencesKey("upload_allow_mobile_data")
    private val KEY_UPLOAD_CHARGING_ONLY = booleanPreferencesKey("upload_only_while_charging")
    private val KEY_UPLOAD_BATTERY_NOT_LOW = booleanPreferencesKey("upload_battery_not_low")
    private val KEY_UPLOAD_SPEED_LIMIT_KBPS = intPreferencesKey("upload_speed_limit_kbps")

    val settingsFlow: Flow<UserSettings> = dataStoreInstance.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            val wifiOnly = preferences[KEY_UPLOAD_WIFI_ONLY] ?: true
            val allowMobile = preferences[KEY_UPLOAD_ALLOW_MOBILE] ?: !wifiOnly
            val selectedIds = preferences[KEY_SELECTED_CLOUD_IDS]
                ?.mapNotNull { it.toLongOrNull() }
                ?.toSet()
                ?: emptySet()

            UserSettings(
                defaultBackupUri = preferences[KEY_BACKUP_URI] ?: "",
                defaultBackupPathName = preferences[KEY_BACKUP_PATH_NAME] ?: "Not set (Tap to choose folder)",
                isCompressionEnabled = preferences[KEY_COMPRESSION] ?: true,
                isEncryptionEnabled = preferences[KEY_ENCRYPTION] ?: false,
                isNotificationsEnabled = preferences[KEY_NOTIFICATIONS] ?: true,
                isSkipDuplicatesEnabled = preferences[KEY_SKIP_DUPLICATES] ?: true,
                backupDestinationType = preferences[KEY_DESTINATION_TYPE] ?: "Local",
                isAutoUploadEnabled = preferences[KEY_AUTO_UPLOAD] ?: true,
                hasCustomCloudDestinations = preferences[KEY_HAS_CUSTOM_CLOUD_DESTS] ?: false,
                selectedCloudDestinationIds = selectedIds,
                uploadWifiOnly = wifiOnly,
                uploadAllowMobileData = allowMobile,
                uploadOnlyWhileCharging = preferences[KEY_UPLOAD_CHARGING_ONLY] ?: false,
                uploadBatteryNotLow = preferences[KEY_UPLOAD_BATTERY_NOT_LOW] ?: true,
                uploadSpeedLimitKbps = (preferences[KEY_UPLOAD_SPEED_LIMIT_KBPS] ?: 0).coerceAtLeast(0)
            )
        }

    suspend fun setDefaultBackupUri(uri: String, displayName: String) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_BACKUP_URI] = uri
            preferences[KEY_BACKUP_PATH_NAME] = displayName
        }
    }

    suspend fun setCompressionEnabled(enabled: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_COMPRESSION] = enabled
        }
    }

    suspend fun setEncryptionEnabled(enabled: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_ENCRYPTION] = enabled
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_NOTIFICATIONS] = enabled
        }
    }

    suspend fun setSkipDuplicatesEnabled(enabled: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_SKIP_DUPLICATES] = enabled
        }
    }

    suspend fun setBackupDestinationType(type: String) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_DESTINATION_TYPE] = type
        }
    }

    suspend fun setAutoUploadEnabled(enabled: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_AUTO_UPLOAD] = enabled
        }
    }

    suspend fun setSelectedCloudDestinations(accountIds: Set<Long>) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_HAS_CUSTOM_CLOUD_DESTS] = true
            preferences[KEY_SELECTED_CLOUD_IDS] = accountIds.map { it.toString() }.toSet()
        }
    }

    suspend fun toggleCloudDestination(accountId: Long, currentResolvedIds: Set<Long>) {
        dataStoreInstance.edit { preferences ->
            val currentSet = if (preferences[KEY_HAS_CUSTOM_CLOUD_DESTS] == true) {
                preferences[KEY_SELECTED_CLOUD_IDS]?.mapNotNull { it.toLongOrNull() }?.toMutableSet()
                    ?: mutableSetOf()
            } else {
                currentResolvedIds.toMutableSet()
            }
            if (accountId in currentSet) {
                currentSet.remove(accountId)
            } else {
                currentSet.add(accountId)
            }
            preferences[KEY_HAS_CUSTOM_CLOUD_DESTS] = true
            preferences[KEY_SELECTED_CLOUD_IDS] = currentSet.map { it.toString() }.toSet()
        }
    }

    suspend fun setUploadWifiOnly(wifiOnly: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_UPLOAD_WIFI_ONLY] = wifiOnly
            preferences[KEY_UPLOAD_ALLOW_MOBILE] = !wifiOnly
        }
    }

    suspend fun setUploadAllowMobileData(allowMobile: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_UPLOAD_ALLOW_MOBILE] = allowMobile
            preferences[KEY_UPLOAD_WIFI_ONLY] = !allowMobile
        }
    }

    suspend fun setUploadOnlyWhileCharging(chargingOnly: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_UPLOAD_CHARGING_ONLY] = chargingOnly
        }
    }

    suspend fun setUploadBatteryNotLow(batteryNotLow: Boolean) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_UPLOAD_BATTERY_NOT_LOW] = batteryNotLow
        }
    }

    suspend fun setUploadSpeedLimitKbps(kbps: Int) {
        dataStoreInstance.edit { preferences ->
            preferences[KEY_UPLOAD_SPEED_LIMIT_KBPS] = kbps.coerceAtLeast(0)
        }
    }
}
