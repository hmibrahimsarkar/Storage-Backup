package com.example.cloud

import android.content.Context
import com.example.data.dao.CloudAccountDao
import com.example.data.database.AppDatabase
import com.example.data.entity.CloudAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class CloudAccountUiStatus(
    val isTesting: Boolean = false,
    val isConnected: Boolean? = null,
    val statusMessage: String = "Not tested yet",
    val accountInfo: CloudAccountInfo? = null
)

class CloudAccountRepository(
    private val context: Context,
    private val cloudAccountDao: CloudAccountDao,
    private val credentialStore: CredentialStore
) {

    companion object {
        @Volatile
        private var INSTANCE: CloudAccountRepository? = null

        fun getInstance(context: Context): CloudAccountRepository {
            return INSTANCE ?: synchronized(this) {
                val appCtx = context.applicationContext
                val db = AppDatabase.getInstance(appCtx)
                CloudAccountRepository(
                    context = appCtx,
                    cloudAccountDao = db.cloudAccountDao(),
                    credentialStore = CredentialStore.getInstance(appCtx)
                ).also { INSTANCE = it }
            }
        }
    }

    val accountsFlow: Flow<List<CloudAccount>> = cloudAccountDao.getAllAccounts()

    private val _accountStatuses = MutableStateFlow<Map<Long, CloudAccountUiStatus>>(emptyMap())
    val accountStatuses: StateFlow<Map<Long, CloudAccountUiStatus>> = _accountStatuses.asStateFlow()

    fun getAvailableProviders(): List<CloudProviderDescriptor> {
        return CloudProviderRegistry.listProviders()
    }

    suspend fun addAccount(
        providerId: String,
        nickname: String,
        remoteBasePath: String,
        credentials: Map<String, String> = emptyMap()
    ): CloudResult<CloudAccount> = withContext(Dispatchers.IO) {
        val trimmedNick = nickname.trim()
        if (trimmedNick.isBlank()) {
            return@withContext CloudResult.Failure(
                CloudError.InvalidConfiguration("Account nickname cannot be empty.")
            )
        }
        val descriptor = CloudProviderRegistry.getDescriptor(providerId)
            ?: return@withContext CloudResult.Failure(
                CloudError.InvalidConfiguration("Selected cloud provider ($providerId) is not available.")
            )

        val normalizedBase = remoteBasePath.trim().ifBlank { "StorageBackupFiles/" }
        val existingCount = cloudAccountDao.getAllAccountsOnce().size
        val account = CloudAccount(
            providerId = descriptor.id,
            nickname = trimmedNick,
            remoteBasePath = if (normalizedBase.endsWith("/")) normalizedBase else "$normalizedBase/",
            createdAt = System.currentTimeMillis(),
            isDefault = existingCount == 0,
            enabled = true
        )

        val newId = cloudAccountDao.insertAccount(account)
        val savedAccount = account.copy(id = newId)

        if (credentials.isNotEmpty()) {
            credentialStore.saveCredentials(newId, credentials)
        }

        // Test connection immediately so user sees live account status & quota
        testConnection(savedAccount)
        CloudResult.Success(savedAccount)
    }

    suspend fun testConnection(account: CloudAccount): CloudResult<CloudAccountInfo> =
        withContext(Dispatchers.IO) {
            updateStatus(
                account.id,
                CloudAccountUiStatus(
                    isTesting = true,
                    isConnected = null,
                    statusMessage = "Testing connection..."
                )
            )

            val provider = CloudProviderRegistry.createProvider(account.providerId, context)
            if (provider == null) {
                val err = CloudError.InvalidConfiguration("Provider '${account.providerId}' unavailable.")
                updateStatus(
                    account.id,
                    CloudAccountUiStatus(
                        isTesting = false,
                        isConnected = false,
                        statusMessage = err.message
                    )
                )
                return@withContext CloudResult.Failure(err)
            }

            val creds = try {
                credentialStore.getCredentials(account.id)
            } catch (t: Throwable) {
                val err = CloudErrorClassifier.fromThrowable(t, "Unable to decrypt stored credentials.")
                updateStatus(
                    account.id,
                    CloudAccountUiStatus(
                        isTesting = false,
                        isConnected = false,
                        statusMessage = err.message
                    )
                )
                return@withContext CloudResult.Failure(err)
            }

            val connectResult = provider.connect(
                CloudConnectionConfig(
                    accountId = account.id,
                    remoteBasePath = account.remoteBasePath,
                    credentials = creds
                )
            )
            val result = when (connectResult) {
                is CloudResult.Failure -> connectResult
                is CloudResult.Success -> provider.testConnection()
            }

            when (result) {
                is CloudResult.Success -> {
                    updateStatus(
                        account.id,
                        CloudAccountUiStatus(
                            isTesting = false,
                            isConnected = true,
                            statusMessage = "Connected (${result.value.accountName})",
                            accountInfo = result.value
                        )
                    )
                }
                is CloudResult.Failure -> {
                    updateStatus(
                        account.id,
                        CloudAccountUiStatus(
                            isTesting = false,
                            isConnected = false,
                            statusMessage = result.error.message
                        )
                    )
                }
            }
            result
        }

    suspend fun renameAccount(accountId: Long, newNickname: String): CloudResult<Unit> =
        withContext(Dispatchers.IO) {
            val cleaned = newNickname.trim()
            if (cleaned.isBlank()) {
                return@withContext CloudResult.Failure(
                    CloudError.InvalidConfiguration("Nickname cannot be blank.")
                )
            }
            cloudAccountDao.renameAccount(accountId, cleaned)
            CloudResult.Success(Unit)
        }

    suspend fun loadAccountConfigForEdit(accountId: Long): Map<String, String> = withContext(Dispatchers.IO) {
        try {
            credentialStore.getCredentials(accountId)
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    suspend fun updateAccountConfig(
        account: CloudAccount,
        remoteBasePath: String,
        credentialUpdates: Map<String, String?>
    ): CloudResult<CloudAccount> = withContext(Dispatchers.IO) {
        val normalizedBase = remoteBasePath.trim().ifBlank { "StorageBackupFiles/" }
        val formattedBase = if (normalizedBase.endsWith("/")) normalizedBase else "$normalizedBase/"
        val updatedAccount = account.copy(remoteBasePath = formattedBase)
        cloudAccountDao.insertAccount(updatedAccount)
        credentialStore.updateCredentialKeys(account.id, credentialUpdates)
        testConnection(updatedAccount)
        CloudResult.Success(updatedAccount)
    }

    suspend fun setDefaultAccount(accountId: Long) = withContext(Dispatchers.IO) {
        cloudAccountDao.setDefaultAccount(accountId)
    }

    suspend fun setAccountEnabled(accountId: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        cloudAccountDao.setAccountEnabled(accountId, enabled)
    }

    suspend fun deleteAccount(account: CloudAccount) = withContext(Dispatchers.IO) {
        try {
            CloudProviderRegistry.createProvider(account.providerId, context)?.disconnect()
        } catch (_: Exception) {}
        try {
            credentialStore.deleteCredentials(account.id)
        } catch (_: Exception) {}
        cloudAccountDao.deleteAccountById(account.id)
        _accountStatuses.update { it - account.id }

        // If deleted account was default, promote another account if one exists
        if (account.isDefault) {
            val remaining = cloudAccountDao.getAllAccountsOnce()
            remaining.firstOrNull()?.let { next ->
                cloudAccountDao.setDefaultAccount(next.id)
            }
        }
    }

    private fun updateStatus(accountId: Long, status: CloudAccountUiStatus) {
        _accountStatuses.update { current ->
            current + (accountId to status)
        }
    }
}
