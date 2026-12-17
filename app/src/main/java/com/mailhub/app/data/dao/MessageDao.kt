package com.mailhub.app.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.mailhub.app.data.entity.BodySnapshot
import com.mailhub.app.data.entity.MessageEntity
import com.mailhub.app.data.entity.MessageRow
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {

    @Query(
        """
        SELECT m.*, a.email AS accountEmail, a.displayName AS accountName,
               a.colorSeed AS accountColor, a.type AS accountType
        FROM messages m INNER JOIN accounts a ON a.id = m.accountId
        WHERE a.isEnabled = 1 AND m.folderPath = :folderPath
          AND (:onlyUnread = 0 OR m.isRead = 0)
          AND (:onlyFlagged = 0 OR m.isFlagged = 1)
          AND (:onlyAttachments = 0 OR m.hasAttachments = 1)
        ORDER BY m.receivedAt DESC
        LIMIT :limit OFFSET :offset
        """
    )
    fun observeUnified(
        folderPath: String,
        onlyUnread: Int,
        onlyFlagged: Int,
        onlyAttachments: Int,
        limit: Int,
        offset: Int
    ): Flow<List<MessageRow>>

    /**
     * Unified inbox by *role* rather than by literal path: providers spell the sent folder as
     * "Sent", "Sent Items", "已发送" or "INBOX.Sent", so the folder table is the only reliable
     * way to know which paths belong in the aggregated sent view.
     */
    @Query(
        """
        SELECT m.*, a.email AS accountEmail, a.displayName AS accountName,
               a.colorSeed AS accountColor, a.type AS accountType
        FROM messages m
        INNER JOIN accounts a ON a.id = m.accountId
        LEFT JOIN folders f ON f.accountId = m.accountId AND f.path = m.folderPath
        WHERE a.isEnabled = 1
          AND (f.role = :role OR (:role = 'INBOX' AND m.folderPath = 'INBOX'))
          AND (:onlyUnread = 0 OR m.isRead = 0)
          AND (:onlyFlagged = 0 OR m.isFlagged = 1)
          AND (:onlyAttachments = 0 OR m.hasAttachments = 1)
        ORDER BY m.receivedAt DESC
        LIMIT :limit OFFSET :offset
        """
    )
    fun observeUnifiedByRole(
        role: String,
        onlyUnread: Int,
        onlyFlagged: Int,
        onlyAttachments: Int,
        limit: Int,
        offset: Int
    ): Flow<List<MessageRow>>

    @Query(
        """
        SELECT m.*, a.email AS accountEmail, a.displayName AS accountName,
               a.colorSeed AS accountColor, a.type AS accountType
        FROM messages m INNER JOIN accounts a ON a.id = m.accountId
        WHERE m.accountId = :accountId AND m.folderPath = :folderPath
          AND (:onlyUnread = 0 OR m.isRead = 0)
          AND (:onlyFlagged = 0 OR m.isFlagged = 1)
          AND (:onlyAttachments = 0 OR m.hasAttachments = 1)
        ORDER BY m.receivedAt DESC
        LIMIT :limit OFFSET :offset
        """
    )
    fun observeForAccount(
        accountId: String,
        folderPath: String,
        onlyUnread: Int,
        onlyFlagged: Int,
        onlyAttachments: Int,
        limit: Int,
        offset: Int
    ): Flow<List<MessageRow>>

    @Query(
        """
        SELECT m.*, a.email AS accountEmail, a.displayName AS accountName,
               a.colorSeed AS accountColor, a.type AS accountType
        FROM messages m
        INNER JOIN accounts a ON a.id = m.accountId
        INNER JOIN group_accounts g ON g.accountId = m.accountId AND g.groupId = :groupId
        WHERE a.isEnabled = 1 AND m.folderPath = :folderPath
          AND (:onlyUnread = 0 OR m.isRead = 0)
          AND (:onlyFlagged = 0 OR m.isFlagged = 1)
          AND (:onlyAttachments = 0 OR m.hasAttachments = 1)
        ORDER BY m.receivedAt DESC
        LIMIT :limit OFFSET :offset
        """
    )
    fun observeForGroup(
        groupId: String,
        folderPath: String,
        onlyUnread: Int,
        onlyFlagged: Int,
        onlyAttachments: Int,
        limit: Int,
        offset: Int
    ): Flow<List<MessageRow>>

    @Query(
        """
        SELECT m.*, a.email AS accountEmail, a.displayName AS accountName,
               a.colorSeed AS accountColor, a.type AS accountType
        FROM messages m
        INNER JOIN accounts a ON a.id = m.accountId
        INNER JOIN group_accounts g ON g.accountId = m.accountId AND g.groupId = :groupId
        LEFT JOIN folders f ON f.accountId = m.accountId AND f.path = m.folderPath
        WHERE a.isEnabled = 1
          AND (f.role = :role OR (:role = 'INBOX' AND m.folderPath = 'INBOX'))
          AND (:onlyUnread = 0 OR m.isRead = 0)
          AND (:onlyFlagged = 0 OR m.isFlagged = 1)
          AND (:onlyAttachments = 0 OR m.hasAttachments = 1)
        ORDER BY m.receivedAt DESC
        LIMIT :limit OFFSET :offset
        """
    )
    fun observeForGroupByRole(
        groupId: String,
        role: String,
        onlyUnread: Int,
        onlyFlagged: Int,
        onlyAttachments: Int,
        limit: Int,
        offset: Int
    ): Flow<List<MessageRow>>

    @Query(
        """
        SELECT m.*, a.email AS accountEmail, a.displayName AS accountName,
               a.colorSeed AS accountColor, a.type AS accountType
        FROM messages m INNER JOIN accounts a ON a.id = m.accountId
        WHERE a.isEnabled = 1
          AND (m.subject LIKE '%' || :query || '%'
               OR m.fromAddress LIKE '%' || :query || '%'
               OR m.fromName LIKE '%' || :query || '%'
               OR m.snippet LIKE '%' || :query || '%')
          AND (:onlyUnread = 0 OR m.isRead = 0)
        ORDER BY m.receivedAt DESC
        LIMIT :limit
        """
    )
    fun search(query: String, onlyUnread: Int, limit: Int): Flow<List<MessageRow>>

    @Query("SELECT * FROM messages WHERE id = :id")
    fun observeById(id: String): Flow<MessageEntity?>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getById(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<MessageEntity>

    @Query("SELECT DISTINCT accountId FROM messages WHERE id IN (:ids)")
    suspend fun accountIdsFor(ids: List<String>): List<String>

    @Query("SELECT * FROM messages WHERE accountId = :accountId AND folderPath = :folderPath AND uid = :uid")
    suspend fun getByUid(accountId: String, folderPath: String, uid: Long): MessageEntity?

    @Query("SELECT MAX(uid) FROM messages WHERE accountId = :accountId AND folderPath = :folderPath")
    suspend fun maxUid(accountId: String, folderPath: String): Long?

    @Query("SELECT COUNT(*) FROM messages WHERE accountId = :accountId AND folderPath = :folderPath")
    suspend fun countInFolder(accountId: String, folderPath: String): Int

    @Query(
        """
        SELECT id, bodyLoaded, bodyText, bodyHtml, snippet, hasAttachments, attachmentCount,
               bodyCachedAt, lastAccessAt
        FROM messages WHERE accountId = :accountId AND folderPath = :folderPath
        """
    )
    suspend fun bodySnapshots(accountId: String, folderPath: String): List<BodySnapshot>

    /**
     * Same projection as [bodySnapshots], limited to the UIDs a sync just received.
     *
     * A folder-wide read dragged every cached body through SQLite on each sync; the rows that
     * matter are only the ones being upserted right now.
     */
    @Query(
        """
        SELECT id, bodyLoaded, bodyText, bodyHtml, snippet, hasAttachments, attachmentCount,
               bodyCachedAt, lastAccessAt
        FROM messages
        WHERE accountId = :accountId AND folderPath = :folderPath AND uid IN (:uids)
        """
    )
    suspend fun bodySnapshotsFor(
        accountId: String,
        folderPath: String,
        uids: List<Long>
    ): List<BodySnapshot>

    /** UIDs only — used to push "mark folder read" without loading every unread body. */
    @Query(
        """
        SELECT uid FROM messages
        WHERE accountId = :accountId AND folderPath = :folderPath AND isRead = 0
        ORDER BY receivedAt DESC
        """
    )
    suspend fun unreadUidsInFolder(accountId: String, folderPath: String): List<Long>

    @Query(
        """
        SELECT m.* FROM messages m
        WHERE m.accountId = :accountId AND m.folderPath = :folderPath
        ORDER BY m.receivedAt DESC LIMIT :limit
        """
    )
    suspend fun recentMessages(accountId: String, folderPath: String, limit: Int): List<MessageEntity>

    @Upsert
    suspend fun upsertAll(messages: List<MessageEntity>)

    @Upsert
    suspend fun upsert(message: MessageEntity)

    @Query(
        """
        UPDATE messages
        SET bodyLoaded = 1, bodyText = :text, bodyHtml = :html, snippet = :snippet,
            hasAttachments = :hasAttachments, attachmentCount = :attachmentCount,
            isRead = :isRead, bodyCachedAt = :cachedAt, lastAccessAt = :accessedAt
        WHERE id = :id
        """
    )
    suspend fun saveBody(
        id: String,
        text: String?,
        html: String?,
        snippet: String?,
        hasAttachments: Boolean,
        attachmentCount: Int,
        isRead: Boolean,
        cachedAt: Long,
        accessedAt: Long
    )

    @Query("UPDATE messages SET lastAccessAt = :at WHERE id = :id")
    suspend fun touchAccess(id: String, at: Long)

    @Query("UPDATE messages SET isRead = :read WHERE id = :id")
    suspend fun setRead(id: String, read: Boolean)

    @Query("UPDATE messages SET isRead = :read WHERE id IN (:ids)")
    suspend fun setReadBulk(ids: List<String>, read: Boolean)

    @Query("UPDATE messages SET isFlagged = :flagged WHERE id = :id")
    suspend fun setFlagged(id: String, flagged: Boolean)

    /** Both flags in one statement; the reconciler groups ids by state before calling this. */
    @Query("UPDATE messages SET isRead = :read, isFlagged = :flagged WHERE id IN (:ids)")
    suspend fun setFlagsBulk(ids: List<String>, read: Boolean, flagged: Boolean)

    @Query("UPDATE messages SET isRead = :read WHERE accountId = :accountId AND folderPath = :folderPath")
    suspend fun setReadForFolder(accountId: String, folderPath: String, read: Boolean)

    /**
     * Drops cached bodies that have not been opened since [cutoff], always keeping the [keep]
     * most recently read messages so the common "open it again" case stays offline-fast.
     */
    @Query(
        """
        UPDATE messages
        SET bodyLoaded = 0, bodyText = NULL, bodyHtml = NULL
        WHERE bodyLoaded = 1 AND lastAccessAt < :cutoff
          AND id NOT IN (
              SELECT id FROM messages WHERE bodyLoaded = 1
              ORDER BY lastAccessAt DESC LIMIT :keep
          )
        """
    )
    suspend fun evictBodies(cutoff: Long, keep: Int)

    @Query("SELECT COUNT(*) FROM messages WHERE bodyLoaded = 1")
    suspend fun loadedBodyCount(): Int

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteBulk(ids: List<String>)

    @Query("DELETE FROM messages WHERE accountId = :accountId AND folderPath = :folderPath")
    suspend fun deleteFolder(accountId: String, folderPath: String)

    @Query("DELETE FROM messages WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)

    @Query("DELETE FROM messages WHERE receivedAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    @Query("SELECT COUNT(*) FROM messages WHERE isRead = 0 AND folderPath = 'INBOX'")
    fun observeTotalUnread(): Flow<Int>
}
