package com.example.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.data.entity.CloudAccount
import kotlinx.coroutines.flow.Flow

@Dao
interface CloudAccountDao {

    @Query("SELECT * FROM cloud_accounts ORDER BY isDefault DESC, createdAt ASC")
    fun getAllAccounts(): Flow<List<CloudAccount>>

    @Query("SELECT * FROM cloud_accounts ORDER BY isDefault DESC, createdAt ASC")
    suspend fun getAllAccountsOnce(): List<CloudAccount>

    @Query("SELECT * FROM cloud_accounts WHERE id = :id LIMIT 1")
    suspend fun getAccountById(id: Long): CloudAccount?

    @Query("SELECT * FROM cloud_accounts WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefaultAccount(): CloudAccount?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccount(account: CloudAccount): Long

    @Update
    suspend fun updateAccount(account: CloudAccount)

    @Delete
    suspend fun deleteAccount(account: CloudAccount)

    @Query("DELETE FROM cloud_accounts WHERE id = :id")
    suspend fun deleteAccountById(id: Long)

    @Query("UPDATE cloud_accounts SET nickname = :nickname WHERE id = :id")
    suspend fun renameAccount(id: Long, nickname: String)

    @Query("UPDATE cloud_accounts SET enabled = :enabled WHERE id = :id")
    suspend fun setAccountEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE cloud_accounts SET isDefault = 0")
    suspend fun clearDefaultFlags()

    @Query("UPDATE cloud_accounts SET isDefault = 1 WHERE id = :id")
    suspend fun markAsDefault(id: Long)

    @Transaction
    suspend fun setDefaultAccount(id: Long) {
        clearDefaultFlags()
        markAsDefault(id)
    }
}
