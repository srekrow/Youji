package com.mailhub.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.mailhub.app.data.entity.AccountCounters
import com.mailhub.app.data.entity.AccountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE isEnabled = 1 ORDER BY sortOrder ASC, createdAt ASC")
    fun observeEnabled(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE isEnabled = 1 ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getEnabled(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE id = :id")
    fun observeById(id: String): Flow<AccountEntity?>

    @Query(
        """
        SELECT a.id AS accountId,
               (SELECT COUNT(*) FROM messages m
                 WHERE m.accountId = a.id AND m.folderPath = 'INBOX' AND m.isRead = 0) AS unreadInbox
        FROM accounts a
        """
    )
    fun observeCounters(): Flow<List<AccountCounters>>

    @Upsert
    suspend fun upsert(account: AccountEntity)

    @Upsert
    suspend fun upsertAll(accounts: List<AccountEntity>)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE accounts SET lastSyncAt = :at, lastSyncError = NULL, lastSyncErrorAt = NULL WHERE id = :id")
    suspend fun markSyncSuccess(id: String, at: Long)

    @Query("UPDATE accounts SET lastSyncError = :message, lastSyncErrorAt = :at WHERE id = :id")
    suspend fun markSyncError(id: String, message: String, at: Long)

    @Query("UPDATE accounts SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE accounts SET signature = :signature WHERE id = :id")
    suspend fun setSignature(id: String, signature: String)

    @Query("UPDATE accounts SET displayName = :name WHERE id = :id")
    suspend fun setDisplayName(id: String, name: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoringExisting(accounts: List<AccountEntity>): List<Long>

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun count(): Int
}
