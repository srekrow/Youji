package com.mailhub.app.data.repo

import com.mailhub.app.core.DiagLog
import com.mailhub.app.data.db.AppDatabase
import com.mailhub.app.data.entity.ContactCandidate
import com.mailhub.app.data.entity.ContactEntity
import java.util.UUID
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The local address book. Owned separately from [MailRepository] because the mail engine also
 * needs it (it records every address a message was sent to) and the engine must not depend on
 * the repository that wraps it.
 */
class ContactStore(private val db: AppDatabase) {

    private val dao = db.contactDao()

    /**
     * Records addresses you just wrote to.
     *
     * Existing rows only get their usage counter bumped — never their display name, which the
     * user may have edited by hand. Names are only filled in when the row has none yet.
     */
    suspend fun remember(entries: List<Pair<String?, String>>, source: String = "sent") {
        if (entries.isEmpty()) return
        val now = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            entries.forEach { (rawName, rawEmail) ->
                val email = rawEmail.trim().trim('<', '>')
                if (!email.contains('@') || email.startsWith("@") || email.endsWith("@")) return@forEach
                val lower = email.lowercase()
                val name = rawName?.trim()?.takeIf { it.isNotBlank() && it != email }
                runCatching {
                    val existing = dao.getByEmail(lower)
                    if (existing == null) {
                        dao.insertIgnore(
                            ContactEntity(
                                id = UUID.randomUUID().toString(),
                                name = name,
                                email = email,
                                emailLower = lower,
                                useCount = 1,
                                lastUsedAt = now,
                                source = source,
                                createdAt = now
                            )
                        )
                    } else {
                        dao.bumpUsage(lower, now)
                        if (name != null) dao.fillName(lower, name)
                    }
                }.onFailure { DiagLog.w("Contacts", "remember failed", it) }
            }
        }
    }

    /** Adds or edits one address from the contacts screen. Returns an error message, or null. */
    suspend fun save(id: String?, name: String?, email: String): String? = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!isPlausibleEmail(cleanEmail)) return@withContext "邮箱地址格式不正确"
        val lower = cleanEmail.lowercase()
        val cleanName = name?.trim()?.takeIf { it.isNotBlank() }
        val now = System.currentTimeMillis()
        val existing = dao.getByEmail(lower)
        if (existing != null && existing.id != id) {
            // Same address under a different row: merge instead of creating a duplicate that the
            // unique index would silently drop anyway.
            dao.bumpUsage(lower, now)
            if (cleanName != null) dao.fillName(lower, cleanName)
            if (id != null) dao.delete(id)
            return@withContext null
        }
        if (existing == null) {
            dao.upsert(
                ContactEntity(
                    id = id ?: UUID.randomUUID().toString(),
                    name = cleanName,
                    email = cleanEmail,
                    emailLower = lower,
                    useCount = 1,
                    lastUsedAt = now,
                    source = "manual",
                    createdAt = now
                )
            )
        } else {
            dao.upsert(existing.copy(name = cleanName, email = cleanEmail, lastUsedAt = now))
        }
        null
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) { dao.delete(id) }

    suspend fun count(): Int = withContext(Dispatchers.IO) { dao.count() }

    /**
     * Senders already present in synced mail but missing from the address book.
     *
     * Returned as candidates rather than imported straight away: a mailbox's sender list is full
     * of newsletters, no-reply robots and one-off notifications, and silently dumping all of it
     * into the address book makes recipient completion worse, not better.
     */
    suspend fun importCandidates(limit: Int = 500): List<ContactCandidate> =
        withContext(Dispatchers.IO) { dao.importCandidates(limit) }

    /**
     * Imports exactly the rows the user ticked. Inserted through the DAO in batches inside one
     * transaction, so the contacts screen refreshes itself and a mid-way failure rolls back.
     */
    suspend fun importSelected(candidates: List<ContactCandidate>): Int {
        if (candidates.isEmpty()) return 0
        val now = System.currentTimeMillis()
        return withContext(Dispatchers.IO) {
            db.withTransaction {
                candidates.chunked(200).sumOf { chunk ->
                    dao.insertIgnoreAll(
                        chunk.map { candidate ->
                            ContactEntity(
                                id = UUID.randomUUID().toString(),
                                name = candidate.name?.trim()?.takeIf { it.isNotBlank() },
                                email = candidate.address.trim(),
                                emailLower = candidate.address.trim().lowercase(),
                                useCount = candidate.mailCount.coerceIn(1, 50),
                                lastUsedAt = candidate.lastAt.takeIf { it > 0 } ?: now,
                                source = "received",
                                createdAt = now
                            )
                        }
                    ).count { it > 0 }
                }
            }
        }
    }

    companion object {
        /**
         * Deliberately loose: one `@`, something on both sides, a dot in the domain. Rejecting
         * more than that only produces false negatives (IDN domains, `.museum`, plus-tags).
         */
        fun isPlausibleEmail(value: String): Boolean {
            val at = value.indexOf('@')
            if (at <= 0 || at == value.length - 1) return false
            if (value.count { it == '@' } != 1) return false
            if (value.any { it.isWhitespace() }) return false
            val domain = value.substring(at + 1)
            return domain.contains('.') && !domain.startsWith('.') && !domain.endsWith('.')
        }
    }
}
