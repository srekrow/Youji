package com.mailhub.app.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mailhub.app.data.entity.FolderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {

    @Query("SELECT * FROM folders WHERE accountId = :accountId ORDER BY CASE role WHEN 'INBOX' THEN 0 WHEN 'SENT' THEN 1 WHEN 'DRAFTS' THEN 2 WHEN 'ARCHIVE' THEN 3 WHEN 'SPAM' THEN 4 WHEN 'TRASH' THEN 5 ELSE 6 END, displayName COLLATE NOCASE")
    fun observeByAccount(accountId: String): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE accountId = :accountId ORDER BY displayName COLLATE NOCASE")
    suspend fun getByAccount(accountId: String): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE accountId = :accountId AND path = :path")
    suspend fun get(accountId: String, path: String): FolderEntity?

    @Query("SELECT * FROM folders WHERE accountId = :accountId AND role = :role LIMIT 1")
    suspend fun getByRole(accountId: String, role: String): FolderEntity?

    @Upsert
    suspend fun upsertAll(folders: List<FolderEntity>)

    @Upsert
    suspend fun upsert(folder: FolderEntity)

    @Query("UPDATE folders SET lastUid = :lastUid, uidValidity = :uidValidity, lastSyncAt = :at, messageCount = :count, unreadCount = :unread WHERE accountId = :accountId AND path = :path")
    suspend fun updateSyncState(
        accountId: String,
        path: String,
        lastUid: Long,
        uidValidity: Long,
        at: Long,
        count: Int,
        unread: Int
    )

    @Query("UPDATE folders SET isSubscribed = :subscribed WHERE accountId = :accountId AND path = :path")
    suspend fun setSubscribed(accountId: String, path: String, subscribed: Boolean)

    /** Folders the user excluded from automatic sync — the only part of the scope worth backing up. */
    @Query("SELECT * FROM folders WHERE isSubscribed = 0")
    suspend fun unsubscribed(): List<FolderEntity>

    @Query("DELETE FROM folders WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)
}
