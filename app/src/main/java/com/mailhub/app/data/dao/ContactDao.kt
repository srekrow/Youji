package com.mailhub.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.mailhub.app.data.entity.ContactCandidate
import com.mailhub.app.data.entity.ContactEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {

    @Query(
        """
        SELECT * FROM contacts
        ORDER BY useCount DESC, lastUsedAt DESC, lower(ifnull(name, email)) ASC
        """
    )
    fun observeAll(): Flow<List<ContactEntity>>

    @Query("SELECT COUNT(*) FROM contacts")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM contacts")
    suspend fun count(): Int

    /** Everything, for backup export. */
    @Query("SELECT * FROM contacts ORDER BY emailLower ASC")
    suspend fun getAll(): List<ContactEntity>

    /** What a blank recipient field suggests: the people you actually write to. */
    @Query("SELECT * FROM contacts ORDER BY lastUsedAt DESC, useCount DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ContactEntity>>

    /**
     * Recipient autocomplete. Prefix hits rank above substring hits, then frequency, then
     * recency — typing "zh" should offer zhang before some address that merely contains "zh".
     * Both patterns and the escape character are prepared by the caller.
     */
    @Query(
        """
        SELECT * FROM contacts
        WHERE emailLower LIKE :pattern ESCAPE '\'
           OR lower(ifnull(name, '')) LIKE :pattern ESCAPE '\'
        ORDER BY
            CASE WHEN emailLower LIKE :prefix ESCAPE '\'
                      OR lower(ifnull(name, '')) LIKE :prefix ESCAPE '\' THEN 0 ELSE 1 END,
            useCount DESC, lastUsedAt DESC
        LIMIT :limit
        """
    )
    fun search(pattern: String, prefix: String, limit: Int): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE emailLower = :emailLower LIMIT 1")
    suspend fun getByEmail(emailLower: String): ContactEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(contact: ContactEntity): Long

    /** Bulk insert used by the mail-history import; returns -1 for rows that already existed. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(contacts: List<ContactEntity>): List<Long>

    @Upsert
    suspend fun upsert(contact: ContactEntity)

    /** Counts one more use of an address that already exists. */
    @Query("UPDATE contacts SET useCount = useCount + 1, lastUsedAt = :now WHERE emailLower = :emailLower")
    suspend fun bumpUsage(emailLower: String, now: Long)

    /** Fills in a display name learned later (e.g. from a received message) without touching stats. */
    @Query(
        """
        UPDATE contacts SET name = :name
        WHERE emailLower = :emailLower AND (name IS NULL OR trim(name) = '')
        """
    )
    suspend fun fillName(emailLower: String, name: String)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun delete(id: String)

    /**
     * Senders that could still be imported: distinct, not already in the book, not your own
     * addresses, and not something that only ever wrote to you from spam or the bin.
     */
    @Query(
        """
        SELECT trim(m.fromAddress) AS address,
               MAX(NULLIF(trim(ifnull(m.fromName, '')), '')) AS name,
               COUNT(*) AS mailCount,
               MAX(m.receivedAt) AS lastAt
        FROM messages m
        WHERE m.fromAddress IS NOT NULL
          AND trim(m.fromAddress) <> ''
          AND instr(m.fromAddress, '@') > 1
          AND lower(trim(m.fromAddress)) NOT IN (SELECT lower(a.email) FROM accounts a)
          AND lower(trim(m.fromAddress)) NOT IN (SELECT c.emailLower FROM contacts c)
          AND NOT EXISTS (
                SELECT 1 FROM folders f
                WHERE f.accountId = m.accountId AND f.path = m.folderPath
                  AND f.role IN ('TRASH', 'SPAM', 'DRAFTS')
          )
        GROUP BY lower(trim(m.fromAddress))
        ORDER BY mailCount DESC, lastAt DESC
        LIMIT :limit
        """
    )
    suspend fun importCandidates(limit: Int): List<ContactCandidate>
}
