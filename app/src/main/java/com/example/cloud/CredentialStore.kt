package com.example.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.cloudCredentialsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "cloud_credentials_encrypted"
)

interface KeystoreMasterKeyProvider {
    fun getOrCreateSecretKey(): SecretKey
}

class AndroidKeystoreMasterKeyProvider(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : KeystoreMasterKeyProvider {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "storage_backup_cloud_cred_master_key"
    }

    override fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()

        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}

/**
 * Stores per-account cloud secrets (tokens, passwords, API credentials) encrypted with AES-256-GCM
 * backed by Android Keystore, never in plain text, Room, or logs.
 */
class CredentialStore(
    private val context: Context,
    private val masterKeyProvider: KeystoreMasterKeyProvider = AndroidKeystoreMasterKeyProvider(),
    private val dataStore: DataStore<Preferences> = context.applicationContext.cloudCredentialsDataStore
) {

    private val writeMutex = Mutex()

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_LENGTH_BITS = 128

        @Volatile
        private var INSTANCE: CredentialStore? = null

        fun getInstance(context: Context): CredentialStore {
            return INSTANCE ?: synchronized(this) {
                CredentialStore(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private fun accountKey(accountId: Long): Preferences.Key<String> =
        stringPreferencesKey("cloud_account_secret_$accountId")

    private suspend fun readUnlocked(accountId: Long): Map<String, String> {
        val prefs = dataStore.data
            .catch { ex ->
                if (ex is IOException) emit(emptyPreferences()) else throw ex
            }
            .first()
        val encodedBlob = prefs[accountKey(accountId)] ?: return emptyMap()

        val combined = Base64.decode(encodedBlob, Base64.NO_WRAP)
        if (combined.size < 2) return emptyMap()

        val ivLen = combined[0].toInt() and 0xFF
        if (ivLen <= 0 || combined.size <= 1 + ivLen) return emptyMap()

        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)

        val secretKey = masterKeyProvider.getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))

        val plainBytes = cipher.doFinal(cipherBytes)
        val json = JSONObject(String(plainBytes, Charsets.UTF_8))
        val result = mutableMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            result[key] = json.optString(key, "")
        }
        return result
    }

    private suspend fun writeUnlocked(accountId: Long, secrets: Map<String, String>) {
        val json = JSONObject()
        secrets.forEach { (k, v) -> json.put(k, v) }
        val plainBytes = json.toString().toByteArray(Charsets.UTF_8)

        val secretKey = masterKeyProvider.getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)

        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainBytes)

        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)

        val encodedBlob = Base64.encodeToString(combined, Base64.NO_WRAP)
        dataStore.edit { prefs ->
            prefs[accountKey(accountId)] = encodedBlob
        }
    }

    suspend fun saveCredentials(accountId: Long, secrets: Map<String, String>) =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                writeUnlocked(accountId, secrets)
            }
        }

    suspend fun updateCredentialKeys(accountId: Long, updates: Map<String, String?>) =
        withContext(Dispatchers.IO) {
            if (accountId <= 0L) return@withContext
            writeMutex.withLock {
                val current = readUnlocked(accountId).toMutableMap()
                updates.forEach { (k, v) ->
                    if (v == null) {
                        current.remove(k)
                    } else {
                        current[k] = v
                    }
                }
                writeUnlocked(accountId, current)
            }
        }

    suspend fun getCredentials(accountId: Long): Map<String, String> =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                readUnlocked(accountId)
            }
        }

    suspend fun hasCredentials(accountId: Long): Boolean = withContext(Dispatchers.IO) {
        val prefs = dataStore.data
            .catch { ex ->
                if (ex is IOException) emit(emptyPreferences()) else throw ex
            }
            .first()
        prefs[accountKey(accountId)] != null
    }

    suspend fun deleteCredentials(accountId: Long) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            dataStore.edit { prefs ->
                prefs.remove(accountKey(accountId))
            }
        }
    }
}
