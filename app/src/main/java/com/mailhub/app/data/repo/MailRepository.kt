package com.mailhub.app.data.repo

import com.mailhub.app.backup.BackupManager
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.db.AppDatabase
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.AccountCounters
import com.mailhub.app.data.entity.AttachmentRow
import com.mailhub.app.data.entity.ContactCandidate
import com.mailhub.app.data.entity.ContactEntity
import com.mailhub.app.data.entity.FolderEntity
import com.mailhub.app.data.entity.GroupWithCount
import com.mailhub.app.data.entity.MessageEntity
import com.mailhub.app.data.entity.MessageRow
import com.mailhub.app.data.prefs.AppSettings
import com.mailhub.app.data.prefs.SettingsStore
import com.mailhub.app.data.secure.SecureStore
import com.mailhub.app.mail.AccountDraft
import com.mailhub.app.mail.MailEngine
import com.mailhub.app.mail.translate.TranslationConfig
import com.mailhub.app.mail.translate.TranslationEngine
import com.mailhub.app.mail.translate.TranslationResult
import com.mailhub.app.mail.translate.TranslationService
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * Read/write facade over Room for the UI. All protocol work is delegated to [MailEngine],
 * so screens can depend on this single class.
 */
class MailRepository(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
    private val secure: SecureStore,
    val engine: MailEngine,
    val backup: BackupManager,
    val contacts: ContactStore,
    val translator: TranslationService
) {
    val settings: Flow<AppSettings> = settingsStore.settings
    val syncState get() = engine.syncState

    // ---------------------------------------------------------------- observe

    fun accounts(): Flow<List<AccountEntity>> = db.accountDao().observeAll()
    fun enabledAccounts(): Flow<List<AccountEntity>> = db.accountDao().observeEnabled()
    fun counters(): Flow<List<AccountCounters>> = db.accountDao().observeCounters()
    fun account(id: String): Flow<AccountEntity?> = db.accountDao().observeById(id)
    fun folders(accountId: String): Flow<List<FolderEntity>> = db.folderDao().observeByAccount(accountId)
    fun groups(): Flow<List<GroupWithCount>> = db.groupDao().observeGroups()

    fun unified(
        onlyUnread: Boolean = false,
        onlyFlagged: Boolean = false,
        onlyAttachments: Boolean = false,
        limit: Int = 400
    ): Flow<List<MessageRow>> = db.messageDao().observeUnified(
        folderPath = "INBOX",
        onlyUnread = if (onlyUnread) 1 else 0,
        onlyFlagged = if (onlyFlagged) 1 else 0,
        onlyAttachments = if (onlyAttachments) 1 else 0,
        limit = limit,
        offset = 0
    )

    /** Aggregated view by folder role (INBOX / SENT / …) across every enabled account. */
    fun unifiedByRole(
        role: String,
        onlyUnread: Boolean = false,
        onlyFlagged: Boolean = false,
        onlyAttachments: Boolean = false,
        limit: Int = 400
    ): Flow<List<MessageRow>> = db.messageDao().observeUnifiedByRole(
        role = role,
        onlyUnread = if (onlyUnread) 1 else 0,
        onlyFlagged = if (onlyFlagged) 1 else 0,
        onlyAttachments = if (onlyAttachments) 1 else 0,
        limit = limit,
        offset = 0
    )

    fun forAccount(
        accountId: String,
        folderPath: String,
        onlyUnread: Boolean = false,
        onlyFlagged: Boolean = false,
        onlyAttachments: Boolean = false,
        limit: Int = 400
    ): Flow<List<MessageRow>> = db.messageDao().observeForAccount(
        accountId = accountId,
        folderPath = folderPath,
        onlyUnread = if (onlyUnread) 1 else 0,
        onlyFlagged = if (onlyFlagged) 1 else 0,
        onlyAttachments = if (onlyAttachments) 1 else 0,
        limit = limit,
        offset = 0
    )

    fun forGroup(
        groupId: String,
        onlyUnread: Boolean = false,
        onlyFlagged: Boolean = false,
        onlyAttachments: Boolean = false,
        limit: Int = 400
    ): Flow<List<MessageRow>> = db.messageDao().observeForGroup(
        groupId = groupId,
        folderPath = "INBOX",
        onlyUnread = if (onlyUnread) 1 else 0,
        onlyFlagged = if (onlyFlagged) 1 else 0,
        onlyAttachments = if (onlyAttachments) 1 else 0,
        limit = limit,
        offset = 0
    )

    fun forGroupByRole(
        groupId: String,
        role: String,
        onlyUnread: Boolean = false,
        onlyFlagged: Boolean = false,
        onlyAttachments: Boolean = false,
        limit: Int = 400
    ): Flow<List<MessageRow>> = db.messageDao().observeForGroupByRole(
        groupId = groupId,
        role = role,
        onlyUnread = if (onlyUnread) 1 else 0,
        onlyFlagged = if (onlyFlagged) 1 else 0,
        onlyAttachments = if (onlyAttachments) 1 else 0,
        limit = limit,
        offset = 0
    )

    fun search(query: String, onlyUnread: Boolean = false): Flow<List<MessageRow>> =
        db.messageDao().search(query, if (onlyUnread) 1 else 0, 120)

    fun message(id: String): Flow<MessageEntity?> = db.messageDao().observeById(id)
    suspend fun messageOnce(id: String): MessageEntity? = db.messageDao().getById(id)

    fun attachments(accountId: String?, onlyImages: Boolean = false): Flow<List<AttachmentRow>> =
        db.attachmentDao().observeAll(accountId, if (onlyImages) 1 else 0, 500)

    fun attachmentCount(): Flow<Int> = db.attachmentDao().observeCount()
    fun attachmentsForMessage(messageId: String) = db.attachmentDao().observeForMessage(messageId)
    fun totalUnread(): Flow<Int> = db.messageDao().observeTotalUnread()

    // ---------------------------------------------------------------- groups

    suspend fun groupsWithMembers(): List<Pair<GroupWithCount, List<String>>> {
        val groups = db.groupDao().getAll()
        return groups.map { group ->
            val memberIds = db.groupDao().getAccountIds(group.id)
            GroupWithCount(
                id = group.id,
                name = group.name,
                colorSeed = group.colorSeed,
                sortOrder = group.sortOrder,
                accountCount = memberIds.size
            ) to memberIds
        }
    }

    suspend fun saveGroup(groupId: String?, name: String, colorSeed: Int, accountIds: List<String>) {
        val id = groupId ?: UUID.randomUUID().toString()
        db.groupDao().upsert(
            com.mailhub.app.data.entity.GroupEntity(
                id = id,
                name = name.trim(),
                colorSeed = colorSeed,
                sortOrder = db.groupDao().getAll().size
            )
        )
        db.groupDao().clearMembers(id)
        if (accountIds.isNotEmpty()) {
            db.groupDao().insertMembers(
                accountIds.map { com.mailhub.app.data.entity.GroupAccountCrossRef(id, it) }
            )
        }
    }

    suspend fun deleteGroup(groupId: String) = db.groupDao().delete(groupId)

    suspend fun folder(accountId: String, path: String): FolderEntity? =
        db.folderDao().get(accountId, path)

    // ---------------------------------------------------------------- contacts

    fun contactList(): Flow<List<ContactEntity>> = db.contactDao().observeAll()
    fun contactCount(): Flow<Int> = db.contactDao().observeCount()

    /**
     * Recipient suggestions for the compose screen.
     *
     * An empty query means "recently used", so a brand-new mail already offers the handful of
     * people you write to — the fastest possible path to a recipient is tapping a name.
     */
    fun suggestContacts(query: String, limit: Int = 8): Flow<List<ContactEntity>> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return db.contactDao().observeRecent(limit)
        val escaped = escapeLike(q)
        return db.contactDao().search(
            pattern = "%$escaped%",
            prefix = "$escaped%",
            limit = limit
        )
    }

    suspend fun saveContact(id: String?, name: String?, email: String): String? =
        contacts.save(id, name, email)

    suspend fun deleteContact(id: String) = contacts.delete(id)

    /** Senders that can still be imported, ordered by how much mail they sent. */
    suspend fun contactImportCandidates(limit: Int = 500): List<ContactCandidate> =
        contacts.importCandidates(limit)

    /** Imports only the rows the user ticked; returns how many were actually added. */
    suspend fun importContacts(picked: List<ContactCandidate>): Int = contacts.importSelected(picked)

    suspend fun rememberContacts(entries: List<Pair<String?, String>>) =
        contacts.remember(entries, source = "manual")

    /** `%`, `_` and `\` are LIKE wildcards — a query containing them must be literal. */
    private fun escapeLike(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    // ---------------------------------------------------------------- translation

    /**
     * Translates one body. The engine choice comes from preferences; the DeepL key comes from the
     * vault at call time so it never sits in DataStore, logs, or a crash dump. Callers only see
     * text in, text out.
     */
    suspend fun translateText(text: String, target: String? = null): AppResult<TranslationResult> {
        val prefs = settingsStore.settings.first()
        return translator.translate(
            text = text,
            config = TranslationConfig(
                engine = TranslationEngine.fromId(prefs.translatorEngine),
                target = target?.takeIf { it.isNotBlank() } ?: prefs.translatorTarget,
                deepLKey = secure.get(SecureStore.TRANSLATOR_DEEPL_KEY).orEmpty(),
                deepLBaseUrl = prefs.translatorDeepLEndpoint
            )
        )
    }

    /** Tests the values currently typed in the settings dialog, not the stored ones. */
    suspend fun testTranslation(
        engine: String,
        target: String,
        deepLKey: String,
        deepLEndpoint: String
    ): AppResult<String> = translator.test(
        engine = TranslationEngine.fromId(engine),
        target = target,
        deepLKey = deepLKey,
        deepLBaseUrl = deepLEndpoint
    )

    suspend fun setTranslatorEngine(id: String) =
        settingsStore.setTranslatorEngine(TranslationEngine.fromId(id).id)

    suspend fun setTranslatorDeepLEndpoint(value: String) =
        settingsStore.setTranslatorDeepLEndpoint(value)

    fun deepLKey(): String? = secure.get(SecureStore.TRANSLATOR_DEEPL_KEY)
    fun setDeepLKey(value: String?) = secure.put(SecureStore.TRANSLATOR_DEEPL_KEY, value)

    // ---------------------------------------------------------------- actions

    suspend fun testDraft(draft: AccountDraft) = engine.testDraft(draft)
    suspend fun addAccount(draft: AccountDraft) = engine.addAccount(draft)
    suspend fun deleteAccount(accountId: String) = engine.deleteAccount(accountId)
    suspend fun setAccountEnabled(accountId: String, enabled: Boolean) =
        db.accountDao().setEnabled(accountId, enabled)
    suspend fun setSignature(accountId: String, signature: String) =
        db.accountDao().setSignature(accountId, signature)

    suspend fun setDisplayName(accountId: String, name: String) =
        db.accountDao().setDisplayName(accountId, name.trim())

    /**
     * Turns automatic syncing on/off for one folder. The inbox ignores this — a mailbox with
     * no inbox would look empty after every sync.
     */
    suspend fun setFolderSubscribed(accountId: String, path: String, subscribed: Boolean) =
        db.folderDao().setSubscribed(accountId, path, subscribed)

    suspend fun syncAll(): Int = engine.syncAll()
    suspend fun syncAccount(accountId: String): AppResult<Unit> = engine.syncAccount(accountId)
    suspend fun syncFolder(accountId: String, folderPath: String): AppResult<Unit> =
        engine.syncFolder(accountId, folderPath)
    suspend fun openMessage(messageId: String, forceRefresh: Boolean = false): AppResult<MessageEntity> =
        engine.loadFullMessage(
            messageId = messageId,
            markSeen = settingsStore.settings.first().markReadOnOpen,
            forceRefresh = forceRefresh
        )
    suspend fun deleteMessage(messageId: String) = engine.deleteMessage(messageId)
    suspend fun setRead(messageId: String, read: Boolean) = engine.setRead(messageId, read)
    suspend fun setFlagged(messageId: String, flagged: Boolean) = engine.setFlagged(messageId, flagged)

    // ---------------------------------------------------------------- batch

    suspend fun deleteMessages(ids: List<String>) = engine.deleteMessages(ids)
    suspend fun setReadMany(ids: List<String>, read: Boolean) = engine.setReadMany(ids, read)
    suspend fun moveMessages(ids: List<String>, targetFolder: String) =
        engine.moveMessages(ids, targetFolder)
    suspend fun moveMessage(messageId: String, targetFolder: String) =
        engine.moveMessages(listOf(messageId), targetFolder)

    /** Moves messages into the account's archive folder, creating one when the provider has none. */
    suspend fun archiveMessages(ids: List<String>) = engine.archiveMessages(ids)
    suspend fun archiveFolder(accountId: String) = engine.archiveFolder(accountId)

    suspend fun saveDraft(
        accountId: String,
        draftMessageId: String?,
        to: String,
        cc: String,
        bcc: String,
        subject: String,
        body: String,
        attachments: List<File>
    ) = engine.saveDraft(accountId, draftMessageId, to, cc, bcc, subject, body, attachments)

    suspend fun draftPayload(messageId: String) = engine.draftPayload(messageId)
    suspend fun accountCountFor(ids: List<String>): Int =
        db.messageDao().accountIdsFor(ids).size
    suspend fun markFolderRead(accountId: String, folderPath: String) =
        engine.markFolderRead(accountId, folderPath)
    suspend fun downloadAttachment(id: String) = engine.downloadAttachment(id)
    suspend fun send(
        accountId: String,
        to: String,
        cc: String,
        bcc: String,
        subject: String,
        body: String,
        attachments: List<File>
    ) = engine.send(accountId, to, cc, bcc, subject, body, attachments)

    suspend fun updateSettings(block: suspend (SettingsStore) -> Unit) = block(settingsStore)
    suspend fun currentSettings() = settingsStore.snapshot()
    suspend fun webdavPassword(): String? = secure.get(SecureStore.WEBDAV_PASSWORD)
    suspend fun setWebdavPassword(value: String?) = secure.put(SecureStore.WEBDAV_PASSWORD, value)
    suspend fun clearAttachmentCache() = engine.clearAttachmentCache()
    suspend fun clearBodyCache(): Int = engine.clearBodyCache()
    suspend fun sweepCache() = engine.sweepCache()
    suspend fun loadedBodyCount(): Int = engine.loadedBodyCount()
    fun attachmentCacheDir(): File = engine.attachmentCacheDir()
    fun recentDiagnostics(): String = com.mailhub.app.core.DiagLog.recent()
}
