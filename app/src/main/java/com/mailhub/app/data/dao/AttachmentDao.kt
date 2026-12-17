package com.mailhub.app.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mailhub.app.data.entity.AttachmentEntity
import com.mailhub.app.data.entity.AttachmentRow
import kotlinx.coroutines.flow.Flow

@Dao
interface AttachmentDao {

    @Query(
        """
        SELECT t.*, a.email AS accountEmail, a.colorSeed AS accountColor,
               m.subject AS subject, m.receivedAt AS receivedAt, m.fromAddress AS fromAddress
        FROM attachments t
        INNER JOIN accounts a ON a.id = t.accountId
        LEFT JOIN messages m ON m.id = t.messageId
        WHERE (:accountId IS NULL OR t.accountId = :accountId)
          AND (:onlyImages = 0 OR t.mimeType LIKE 'image/%')
        ORDER BY m.receivedAt DESC
        LIMIT :limit
        """
    )
    fun observeAll(accountId: String?, onlyImages: Int, limit: Int): Flow<List<AttachmentRow>>

    @Query("SELECT * FROM attachments WHERE messageId = :messageId ORDER BY partIndex ASC")
    fun observeForMessage(messageId: String): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments WHERE messageId = :messageId ORDER BY partIndex ASC")
    suspend fun getForMessage(messageId: String): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE id = :id")
    suspend fun getById(id: String): AttachmentEntity?

    @Query("SELECT * FROM attachments WHERE accountId = :accountId AND folderPath = :folderPath")
    suspend fun getAllForFolder(accountId: String, folderPath: String): List<AttachmentEntity>

    /** Attachments of the given message UIDs only — what a sync is about to upsert. */
    @Query(
        """
        SELECT * FROM attachments
        WHERE accountId = :accountId AND folderPath = :folderPath AND uid IN (:uids)
        """
    )
    suspend fun getForFolderUids(
        accountId: String,
        folderPath: String,
        uids: List<Long>
    ): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE localPath IS NOT NULL")
    suspend fun cachedFiles(): List<AttachmentEntity>

    @Upsert
    suspend fun upsertAll(items: List<AttachmentEntity>)

    @Query("UPDATE attachments SET state = :state, localPath = :path WHERE id = :id")
    suspend fun updateCacheState(id: String, state: String, path: String?)

    @Query("UPDATE attachments SET partIndex = :partIndex WHERE id = :id")
    suspend fun updatePartIndex(id: String, partIndex: Int)

    @Query("DELETE FROM attachments WHERE messageId = :messageId")
    suspend fun deleteForMessage(messageId: String)

    @Query("DELETE FROM attachments WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)

    @Query("DELETE FROM attachments WHERE accountId = :accountId AND folderPath = :folderPath")
    suspend fun deleteForFolder(accountId: String, folderPath: String)

    @Query("SELECT COUNT(*) FROM attachments")
    fun observeCount(): Flow<Int>
}
