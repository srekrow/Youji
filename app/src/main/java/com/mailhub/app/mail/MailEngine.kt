package com.mailhub.app.mail

import androidx.room.withTransaction
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.core.DiagLog
import com.mailhub.app.core.prettyName
import com.mailhub.app.data.db.AppDatabase
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.AttachmentEntity
import com.mailhub.app.data.entity.FolderEntity
import com.mailhub.app.data.entity.MessageEntity
import com.mailhub.app.data.prefs.AppSettings
import com.mailhub.app.data.prefs.SettingsStore
import com.mailhub.app.data.repo.ContactStore
import com.mailhub.app.data.secure.SecureStore
import com.mailhub.app.mail.oauth.MicrosoftAuth
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncStatus(
    val isSyncing: Boolean = false,
    val label: String = "",
    val accountId: String? = null,
    val lastCompletedAt: Long? = null,
    val lastError: AppError? = null
)

/** What an automatic cache sweep did, so settings can report it honestly. */
data class CacheSweep(val filesDeleted: Int = 0, val bytesFreed: Long = 0L)

/**
 * Result of a multi-message action. Batch actions in mail are never all-or-nothing — one
 * folder can be read-only while the rest work — so the UI reports "3 成功，1 失败" instead of
 * pretending the whole thing failed.
 */
data class BatchOutcome(
    val requested: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val error: AppError? = null
) {
    val allOk: Boolean get() = failed == 0
}

/**
 * Orchestrates account lifecycle, incremental synchronisation and per-message actions.
 *
 * The UI never talks to JavaMail directly: everything returns [AppResult] with a
 * human-readable [AppError], so screens stay free of protocol concerns.
 */
class MailEngine(
    private val db: AppDatabase,
    private val secure: SecureStore,
    private val settingsStore: SettingsStore,
    private val cacheDir: File,
    private val microsoft: MicrosoftAuth,
    private val contacts: ContactStore,
    private val imap: ImapClient = ImapClient()
) {
    private val accountDao = db.accountDao()
    private val folderDao = db.folderDao()
    private val messageDao = db.messageDao()
    private val attachmentDao = db.attachmentDao()

    /** Fire-and-forget work that must not block the reader (e.g. pushing the \Seen flag). */
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val syncMutex = Mutex()
    private val _syncState = MutableStateFlow(SyncStatus())
    val syncState: StateFlow<SyncStatus> = _syncState.asStateFlow()

    // ------------------------------------------------------------------ accounts

    suspend fun testDraft(draft: AccountDraft): AppResult<ConnectionReport> {
        val problems = draft.validate()
        if (problems.isNotEmpty()) {
            return AppResult.Err(
                AppError("信息不完整", problems.first(), problems.drop(1).joinToString("；").ifBlank { null })
            )
        }
        val credential = if (draft.authKind == AuthKind.OAUTH2_DEVICE_CODE) {
            val tokens = draft.oauthTokens
                ?: return AppResult.Err(AppError("尚未授权", "请先完成 Microsoft 账号登录。"))
            MailCredential.OAuth(tokens.accessToken)
        } else {
            MailCredential.Password(draft.credential)
        }
        val report = imap.testConnection(draft.toServerConfig(), draft.email.trim(), credential, draft.type)

        // For OAuth, "server rejected the password" is almost never about a password. Decode the
        // token we actually sent and put the audience/scopes next to the failing step — that is
        // the difference between "it just doesn't work" and "you granted the permission on the
        // wrong API".
        if (!report.allOk && credential is MailCredential.OAuth) {
            val diagnosis = microsoft.diagnose(credential.accessToken)
            return AppResult.Ok(
                report.copy(
                    steps = report.steps.map { step ->
                        if (step.ok) step else step.copy(detail = "${step.detail}｜$diagnosis")
                    }
                )
            )
        }
        return AppResult.Ok(report)
    }

    suspend fun addAccount(draft: AccountDraft): AppResult<AccountEntity> {
        val problems = draft.validate()
        if (problems.isNotEmpty()) {
            return AppResult.Err(AppError("信息不完整", problems.first()))
        }
        val existing = accountDao.getAll()
        if (existing.any { it.email.equals(draft.email.trim(), ignoreCase = true) }) {
            return AppResult.Err(
                AppError("该邮箱已添加", "同一个邮箱地址只能添加一次。", "请在账号列表中直接编辑它。", retryable = false)
            )
        }

        val id = UUID.randomUUID().toString()
        val account = AccountEntity(
            id = id,
            type = draft.type.name,
            displayName = draft.displayName.ifBlank { draft.email.substringBefore('@') },
            email = draft.email.trim(),
            userName = draft.userName.ifBlank { draft.email.trim() },
            imapHost = draft.imapHost.trim(),
            imapPort = draft.imapPort,
            imapSecurity = draft.imapSecurity.name,
            smtpHost = draft.smtpHost.trim(),
            smtpPort = draft.smtpPort,
            smtpSecurity = draft.smtpSecurity.name,
            authKind = draft.authKind.name,
            imapIdRequired = draft.imapIdRequired,
            colorSeed = draft.colorSeed.takeIf { it > 0 } ?: (existing.size % 8),
            signature = draft.signature,
            sortOrder = existing.size
        )

        if (draft.authKind == AuthKind.OAUTH2_DEVICE_CODE) {
            secure.put(SecureStore.accountTokenKey(id), draft.oauthTokens?.let { microsoft.encode(it) })
            secure.remove(SecureStore.accountSecretKey(id))
        } else {
            secure.put(SecureStore.accountSecretKey(id), draft.credential)
            secure.remove(SecureStore.accountTokenKey(id))
        }

        accountDao.upsert(account)
        DiagLog.d("Engine", "account added type=${draft.type.name} host=${draft.imapHost}")
        // The wizard already proved the credentials with 测试连接; the first full sync can take a
        // while on a foldered mailbox, so it runs in the background instead of blocking "完成".
        ioScope.launch { syncAccount(id) }
        return AppResult.Ok(account)
    }

    suspend fun deleteAccount(accountId: String) {
        db.withTransaction {
            messageDao.deleteForAccount(accountId)
            attachmentDao.deleteForAccount(accountId)
            folderDao.deleteForAccount(accountId)
            db.groupDao().removeAccountEverywhere(accountId)
            accountDao.delete(accountId)
        }
        secure.remove(SecureStore.accountSecretKey(accountId))
        secure.remove(SecureStore.accountTokenKey(accountId))
        imap.closeSessions()
    }

    /**
     * Persists new OAuth tokens and drops warm sessions (the old access token may be baked into
     * one). Deliberately does **not** start a sync: the re-auth dialog should close as soon as the
     * token is stored, instead of staying on "等待确认…" for the length of a full mailbox sync.
     */
    suspend fun reauthorize(accountId: String, tokens: MicrosoftAuth.TokenSet) {
        secure.put(SecureStore.accountTokenKey(accountId), microsoft.encode(tokens))
        imap.closeSessions()
    }

    /** Resolves a usable credential, refreshing the OAuth access token when needed. */
    suspend fun credentialFor(account: AccountEntity): AppResult<MailCredential> {
        return when (account.auth) {
            AuthKind.OAUTH2_DEVICE_CODE -> {
                val raw = secure.get(SecureStore.accountTokenKey(account.id))
                    ?: return AppResult.Err(
                        AppError(
                            "需要重新授权",
                            "该账号的 Microsoft 授权已不存在（可能重装过应用）。",
                            "在账号详情页点击“重新授权”。",
                            retryable = false
                        )
                    )
                val tokens = microsoft.decode(raw)
                    ?: return AppResult.Err(AppError("授权信息损坏", "无法读取本地保存的授权。", "请重新授权。", retryable = false))
                if (tokens.isFresh) return AppResult.Ok(MailCredential.OAuth(tokens.accessToken))

                val refreshToken = tokens.refreshToken
                    ?: return AppResult.Err(
                        AppError("授权已过期", "没有可用的刷新令牌。", "请重新授权该账号。", retryable = false)
                    )
                val clientId = com.mailhub.app.core.AppDefaults.msClientId(
                    settingsStore.settings.first().msClientId
                )
                when (val refreshed = microsoft.refresh(clientId, refreshToken)) {
                    is AppResult.Ok -> {
                        secure.put(SecureStore.accountTokenKey(account.id), microsoft.encode(refreshed.value))
                        AppResult.Ok(MailCredential.OAuth(refreshed.value.accessToken))
                    }
                    is AppResult.Err -> refreshed
                }
            }

            else -> {
                val secret = secure.get(SecureStore.accountSecretKey(account.id))
                    ?: return AppResult.Err(
                        AppError(
                            "凭据缺失",
                            "本机没有保存该账号的${if (account.auth == AuthKind.APP_PASSWORD) "授权码" else "密码"}。",
                            "请删除后重新添加账号。",
                            retryable = false
                        )
                    )
                AppResult.Ok(MailCredential.Password(secret))
            }
        }
    }

    // ------------------------------------------------------------------ sync

    /**
     * Syncs every enabled account. [budgetMs] keeps a background run inside WorkManager's
     * execution window; accounts that do not get a turn keep their previous state and are
     * picked up on the next run.
     */
    suspend fun syncAll(budgetMs: Long = Long.MAX_VALUE): Int {
        val startedAt = System.currentTimeMillis()
        var ok = 0
        for (account in accountDao.getEnabled()) {
            if (System.currentTimeMillis() - startedAt >= budgetMs) break
            if (syncAccount(account.id) is AppResult.Ok) ok++
        }
        return ok
    }

    /**
     * Full account sync: folder index, then every selectable folder.
     *
     * v1 only ever refreshed the inbox, so sent/trash/drafts/custom folders stayed empty forever
     * — indistinguishable from "the server has no mail there". Folders are re-listed on every
     * sync so folders created on the server show up without re-adding the account.
     */
    suspend fun syncAccount(accountId: String): AppResult<Unit> = syncMutex.withLock {
        val account = accountDao.getById(accountId)
            ?: return@withLock AppResult.Err(AppError("账号不存在", "该账号已被删除。", retryable = false))
        val prefs = settingsStore.settings.first()

        _syncState.value = SyncStatus(true, "正在连接 ${account.displayName}…", accountId)

        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> {
                accountDao.markSyncError(account.id, c.error.title, System.currentTimeMillis())
                _syncState.value = SyncStatus(false, "", accountId, lastError = c.error)
                return@withLock AppResult.Err(c.error)
            }
        }

        val cfg = account.serverConfig()
        val provider = account.accountType

        try {
            // 1. folder index (tolerate failure: fall back to whatever we cached earlier)
            _syncState.value = SyncStatus(true, "正在读取文件夹…", accountId)
            var folders = folderDao.getByAccount(account.id)
            val remote = runCatching { imap.listFolders(cfg, account.email, credential) }
                .onFailure { DiagLog.w("Engine", "listFolders failed, using cached index", it) }
                .getOrNull()
            if (!remote.isNullOrEmpty()) {
                // Merge, never replace: FolderEntity carries the UID watermark. A blind upsert
                // would reset lastUid to 0 on every sync and re-download the whole window.
                // UIDVALIDITY is deliberately kept from the previous row so the sync itself can
                // notice a server-side change and rebuild the folder exactly once.
                val known = folders.associateBy { it.path }
                folderDao.upsertAll(
                    remote.map { folder ->
                        val prior = known[folder.path]
                        folder.toEntity(account.id).copy(
                            lastUid = prior?.lastUid ?: 0L,
                            uidValidity = if (prior != null && prior.uidValidity > 0) {
                                prior.uidValidity
                            } else {
                                folder.uidValidity
                            },
                            lastSyncAt = prior?.lastSyncAt,
                            isSubscribed = prior?.isSubscribed ?: true,
                            // LIST no longer opens every folder just to count it (that cost one
                            // SELECT per folder per sync); the counters come from the batch
                            // SELECT and are carried over until it runs.
                            messageCount = prior?.messageCount ?: 0,
                            unreadCount = prior?.unreadCount ?: 0
                        )
                    }
                )
                folders = folderDao.getByAccount(account.id)
            }

            if (folders.isEmpty()) {
                _syncState.value = SyncStatus(false, "", accountId)
                return@withLock AppResult.Err(
                    AppError(
                        "没有可同步的文件夹",
                        "服务器没有返回任何可读文件夹。",
                        "请确认该账号已在服务商后台开启 IMAP；若服务器地址填错，请到账号详情修改。"
                    )
                )
            }

            // 2. every subscribed folder over one connection. The inbox is mandatory: turning
            // it off would leave the app with nothing to show after a "sync everything".
            val syncable = folders.filter { it.isSubscribed || it.role == FolderRoles.INBOX }
            val ordered = syncable.sortedWith(
                compareBy<FolderEntity>({ roleWeight(it.role) }, { it.path.lowercase() })
            )
            val batch = imap.syncFolders(
                cfg = cfg,
                email = account.email,
                credential = credential,
                requests = ordered.map { requestFor(it, prefs, account.id) },
                deadlineAt = System.currentTimeMillis() + ACCOUNT_SYNC_BUDGET_MS
            ) { path ->
                val folder = ordered.firstOrNull { it.path == path }
                _syncState.value = SyncStatus(true, "正在同步 ${folder?.let { folderLabel(it) } ?: path}…", accountId)
            }

            if (!batch.anySuccess) {
                val first = batch.failures.firstOrNull()
                val error = MailErrors.from(
                    t = first?.cause ?: IllegalStateException(first?.message ?: "服务器没有返回任何邮件"),
                    stage = FailureStage.SYNC,
                    provider = provider,
                    host = cfg.imapHost
                ).let { decorateAuthError(it, account, credential) }
                accountDao.markSyncError(account.id, "${error.title}：${error.message}", System.currentTimeMillis())
                _syncState.value = SyncStatus(false, "", accountId, lastError = error)
                return@withLock AppResult.Err(error)
            }

            // 3. persist
            batch.results.forEach { data ->
                persistSync(account, data.folder.path, data)
                // Rows the server no longer has (deleted or moved elsewhere). Dropping them here
                // keeps the list honest instead of leaving a message that fails to open.
                data.removedUids.forEach { uid ->
                    dropLocalCopy(messageId(account.id, data.folder.path, uid))
                }
                folderDao.updateSyncState(
                    accountId = account.id,
                    path = data.folder.path,
                    lastUid = data.highestUid,
                    uidValidity = data.folder.uidValidity,
                    at = System.currentTimeMillis(),
                    count = data.folder.messageCount,
                    unread = data.folder.unreadCount
                )
            }

            // 4. reconcile read/flag state for messages this pass did not read (older ones)
            val freshFlags = batch.results.associate { data ->
                data.folder.path to data.headers.map { it.uid }.toSet()
            }
            runCatching {
                reconcileFlags(
                    account,
                    credential,
                    batch.results.map { it.folder.path },
                    freshFlags
                )
            }.onFailure { DiagLog.w("Engine", "flag reconcile skipped", it) }

            if (batch.failures.isNotEmpty()) {
                DiagLog.w(
                    "Engine",
                    "partial sync account=${account.email} failed=" +
                        batch.failures.joinToString { "${it.path}(${it.message})" }
                )
            }

            accountDao.markSyncSuccess(account.id, System.currentTimeMillis())
            _syncState.value = SyncStatus(
                isSyncing = false,
                label = when {
                    // Name the folder: "部分文件夹同步失败" alone gave the user no way to tell
                    // which folder was showing an empty list.
                    batch.failures.isNotEmpty() -> {
                        val named = batch.failures.firstOrNull()?.let { failure ->
                            folders.firstOrNull { it.path == failure.path }
                                ?.let { folderLabel(it) } ?: failure.path
                        }
                        if (batch.failures.size == 1) "「$named」同步失败" else "「$named」等 ${batch.failures.size} 个文件夹同步失败"
                    }
                    batch.truncated -> "已同步主要文件夹，其余下次继续"
                    else -> "同步完成"
                },
                accountId = null,
                lastCompletedAt = System.currentTimeMillis()
            )
            AppResult.Ok(Unit)
        } catch (t: Throwable) {
            val error = decorateAuthError(
                MailErrors.from(t, FailureStage.SYNC, provider, cfg.imapHost),
                account,
                credential
            )
            DiagLog.w("Engine", "sync failed account=${account.email}", t)
            accountDao.markSyncError(account.id, "${error.title}：${error.message}", System.currentTimeMillis())
            _syncState.value = SyncStatus(false, "", accountId, lastError = error)
            AppResult.Err(error)
        }
    }

    /**
     * One-off refresh of a single folder.
     *
     * Used when the user opens a folder that is excluded from automatic sync ("同步范围"):
     * excluding a folder means "do not pull it on every sync", not "make it unreadable".
     */
    suspend fun syncFolder(accountId: String, folderPath: String): AppResult<Unit> =
        syncMutex.withLock {
            val account = accountDao.getById(accountId)
                ?: return@withLock AppResult.Err(AppError("账号不存在", "该账号已被删除。", retryable = false))
            val folder = folderDao.get(accountId, folderPath)
                ?: return@withLock AppResult.Err(
                    AppError("文件夹不存在", "服务器上没有这个文件夹，请先完整同步一次。", retryable = true)
                )
            val credential = when (val c = credentialFor(account)) {
                is AppResult.Ok -> c.value
                is AppResult.Err -> return@withLock c
            }
            val prefs = settingsStore.settings.first()
            _syncState.value = SyncStatus(true, "正在同步 ${folderLabel(folder)}…", accountId)
            try {
                val batch = imap.syncFolders(
                    cfg = account.serverConfig(),
                    email = account.email,
                    credential = credential,
                    requests = listOf(requestFor(folder, prefs, accountId))
                )
                if (!batch.anySuccess) {
                    val failure = batch.failures.firstOrNull()
                    val error = MailErrors.from(
                        t = failure?.cause ?: IllegalStateException(failure?.message ?: "服务器没有返回任何邮件"),
                        stage = FailureStage.SYNC,
                        provider = account.accountType,
                        host = account.imapHost
                    ).let { decorateAuthError(it, account, credential) }
                    _syncState.value = SyncStatus(false, "", accountId, lastError = error)
                    return@withLock AppResult.Err(error)
                }
                batch.results.forEach { data ->
                    persistSync(account, data.folder.path, data)
                    data.removedUids.forEach { uid ->
                        dropLocalCopy(messageId(account.id, data.folder.path, uid))
                    }
                    folderDao.updateSyncState(
                        accountId = account.id,
                        path = data.folder.path,
                        lastUid = data.highestUid,
                        uidValidity = data.folder.uidValidity,
                        at = System.currentTimeMillis(),
                        count = data.folder.messageCount,
                        unread = data.folder.unreadCount
                    )
                }
                val freshFlags = batch.results.associate { data ->
                    data.folder.path to data.headers.map { it.uid }.toSet()
                }
                runCatching {
                    reconcileFlags(
                        account,
                        credential,
                        batch.results.map { it.folder.path },
                        freshFlags
                    )
                }
                _syncState.value = SyncStatus(
                    isSyncing = false,
                    label = "同步完成",
                    accountId = null,
                    lastCompletedAt = System.currentTimeMillis()
                )
                AppResult.Ok(Unit)
            } catch (t: Throwable) {
                val error = decorateAuthError(
                    MailErrors.from(t, FailureStage.SYNC, account.accountType, account.imapHost),
                    account,
                    credential
                )
                DiagLog.w("Engine", "single folder sync failed path=$folderPath", t)
                _syncState.value = SyncStatus(false, "", accountId, lastError = error)
                AppResult.Err(error)
            }
        }

    /**
     * Per-folder budget. The inbox is the hot path; sent/drafts get a smaller window and never
     * prefetch bodies (opening one is rare, and their bodies are often huge).
     */
    private suspend fun requestFor(
        folder: FolderEntity,
        prefs: AppSettings,
        accountId: String
    ): FolderSyncRequest {
        val limit = when (folder.role) {
            FolderRoles.INBOX -> prefs.syncMessageLimit
            FolderRoles.SENT, FolderRoles.DRAFTS -> minOf(prefs.syncMessageLimit, 100)
            else -> minOf(prefs.syncMessageLimit, 60)
        }
        // The local window doubles as the reference set for "was this deleted on the server".
        // One read serves both that and the "which bodies are already cached" answer, instead of
        // touching the table twice per folder per sync.
        val recent = if (folder.lastUid > 0) {
            runCatching {
                messageDao.recentMessages(accountId, folder.path, DELETE_CHECK_LIMIT)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val known = recent.map { it.uid }
        val cachedBodies = recent.filter { it.bodyLoaded }.map { it.uid }.toSet()
        // Self-heal: a folder the server says holds mail but whose local cache is empty cannot be
        // repaired by an incremental pass — the UID watermark sits past everything. Force one
        // full pass so the folder shows its mail again (this is what a user sees as "文件夹有
        // 邮件，打开却是空的").
        val stranded = folder.lastUid > 0 && folder.lastSyncAt != null && folder.messageCount > 0 &&
            runCatching { messageDao.countInFolder(accountId, folder.path) }.getOrDefault(1) == 0
        if (stranded) {
            DiagLog.w(
                "Engine",
                "folder cache empty but server has ${folder.messageCount} — forcing full resync " +
                    "account=$accountId path=${folder.path}"
            )
        }
        return FolderSyncRequest(
            path = folder.path,
            lastUid = folder.lastUid,
            savedUidValidity = folder.uidValidity,
            limit = limit.coerceAtLeast(20),
            windowDays = prefs.syncWindowDays,
            prefetchBodies = if (folder.role == FolderRoles.INBOX) PREFETCH_BODIES else 0,
            knownUids = known,
            cachedBodyUids = cachedBodies,
            forceFull = stranded
        )
    }

    private suspend fun persistSync(account: AccountEntity, folderPath: String, data: FolderSyncData) {
        val messages = mutableListOf<MessageEntity>()
        val attachments = mutableListOf<AttachmentEntity>()

        // Bodies and downloaded files are expensive; a header re-sync must never discard them.
        // Scoped to the UIDs arriving now: reading every row of the folder pulled all cached
        // body text through SQLite on each sync, which grows without bound as history piles up.
        val incomingUids = data.headers.map { it.uid }
        val cachedBodies = if (incomingUids.isEmpty()) emptyMap() else
            messageDao.bodySnapshotsFor(account.id, folderPath, incomingUids).associateBy { it.id }
        val cachedAttachments = if (incomingUids.isEmpty()) emptyMap() else
            attachmentDao.getForFolderUids(account.id, folderPath, incomingUids).associateBy { it.id }
        val now = System.currentTimeMillis()

        data.headers.forEach { header ->
            val id = messageId(account.id, folderPath, header.uid)
            val body = data.prefetched[header.uid]
            val prior = cachedBodies[id]
            val fileAttachments = body?.attachments.orEmpty().filter { !it.isInline }
            val snippet = body?.let { TextSummary.snippet(it.textBody, it.htmlBody) } ?: prior?.snippet

            messages += MessageEntity(
                id = id,
                accountId = account.id,
                folderPath = folderPath,
                uid = header.uid,
                messageId = header.messageId,
                inReplyTo = header.inReplyTo,
                threadKey = header.messageId ?: id,
                fromName = header.fromName,
                fromAddress = header.fromAddress,
                toAddresses = header.to,
                ccAddresses = header.cc,
                subject = header.subject,
                snippet = snippet,
                receivedAt = header.sentAt,
                size = header.size,
                isRead = header.isRead,
                isFlagged = header.isFlagged,
                isAnswered = header.isAnswered,
                hasAttachments = fileAttachments.isNotEmpty() || header.hasAttachments || prior?.hasAttachments == true,
                attachmentCount = if (fileAttachments.isNotEmpty()) fileAttachments.size else prior?.attachmentCount ?: 0,
                bodyLoaded = body != null || prior?.bodyLoaded == true,
                bodyText = body?.textBody ?: prior?.bodyText,
                bodyHtml = body?.htmlBody ?: prior?.bodyHtml,
                bodyCachedAt = if (body != null) now else prior?.bodyCachedAt ?: 0L,
                lastAccessAt = prior?.lastAccessAt ?: 0L
            )

            fileAttachments.forEach { parsed ->
                val attachmentId = "$id#${parsed.partIndex}"
                val previous = cachedAttachments[attachmentId]
                attachments += AttachmentEntity(
                    id = attachmentId,
                    messageId = id,
                    accountId = account.id,
                    folderPath = folderPath,
                    uid = header.uid,
                    partIndex = parsed.partIndex,
                    fileName = parsed.fileName,
                    mimeType = parsed.mimeType,
                    sizeBytes = parsed.sizeBytes,
                    contentId = parsed.contentId,
                    isInline = parsed.isInline,
                    state = previous?.state ?: "NONE",
                    localPath = previous?.localPath,
                    createdAt = previous?.createdAt ?: now
                )
            }
        }

        db.withTransaction {
            if (data.fullResync) {
                messageDao.deleteFolder(account.id, folderPath)
                attachmentDao.deleteForFolder(account.id, folderPath)
            }
            if (messages.isNotEmpty()) messageDao.upsertAll(messages)
            if (attachments.isNotEmpty()) {
                attachments.map { it.messageId }.distinct().forEach { attachmentDao.deleteForMessage(it) }
                attachmentDao.upsertAll(attachments)
            }
        }
    }

    /**
     * Pulls the current \Seen / \Flagged state for the newest cached messages of every folder
     * touched by this sync — flag changes made on a phone or web client are otherwise invisible.
     *
     * [freshUids] holds the UIDs the sync itself just read from the server. Those flags are
     * already current, so they are excluded: on a normal run the newest messages are all inside
     * the incremental window, the target set comes out empty, and the extra TLS + SELECT-per-
     * folder pass this used to cost is skipped entirely. Reading them again changed nothing
     * except the latency.
     */
    private suspend fun reconcileFlags(
        account: AccountEntity,
        credential: MailCredential,
        folderPaths: List<String>,
        freshUids: Map<String, Set<Long>> = emptyMap()
    ) {
        val targets = folderPaths.mapNotNull { path ->
            val fresh = freshUids[path].orEmpty()
            val uids = messageDao.recentMessages(account.id, path, FLAG_RECONCILE_LIMIT)
                .map { it.uid }
                .distinct()
                .filter { it !in fresh }
            if (uids.isEmpty()) null else path to uids
        }.toMap()
        if (targets.isEmpty()) return

        val flags = imap.refreshFlagsMany(
            cfg = account.serverConfig(),
            email = account.email,
            credential = credential,
            targets = targets
        )
        flags.forEach { (path, perUid) ->
            // Group by the resulting state so a folder costs at most four UPDATE statements
            // instead of two per message (30 messages × 8 folders = 480 statements before).
            perUid.entries
                .groupBy({ it.value }, { MailEngine.messageId(account.id, path, it.key) })
                .forEach { (state, ids) ->
                    messageDao.setFlagsBulk(ids, state.isRead, state.isFlagged)
                }
        }
    }

    // ------------------------------------------------------------------ messages

    /**
     * Opens a message for reading.
     *
     * If the body is already cached the server is **not** contacted at all — that was the main
     * "every open re-downloads the mail" complaint. Marking as read still pushes \Seen, but in
     * the background, so the reader never waits for it.
     */
    suspend fun loadFullMessage(
        messageId: String,
        markSeen: Boolean,
        forceRefresh: Boolean = false
    ): AppResult<MessageEntity> {
        val cached = messageDao.getById(messageId)
            ?: return AppResult.Err(AppError("邮件不存在", "该邮件可能已被清理。", retryable = false))
        val now = System.currentTimeMillis()

        val hasBody = cached.bodyLoaded && (cached.bodyHtml != null || cached.bodyText != null)
        if (!forceRefresh && hasBody) {
            messageDao.touchAccess(messageId, now)
            var result = cached.copy(lastAccessAt = now)
            if (markSeen && !cached.isRead) {
                messageDao.setRead(messageId, true)
                result = result.copy(isRead = true)
                ioScope.launch { pushSeen(cached, true) }
            }
            return AppResult.Ok(result)
        }

        val account = accountDao.getById(cached.accountId)
            ?: return AppResult.Err(AppError("账号不存在", "该账号已被删除。", retryable = false))
        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> return c
        }

        return try {
            val loaded = imap.loadMessage(
                cfg = account.serverConfig(),
                email = account.email,
                credential = credential,
                folderPath = cached.folderPath,
                uid = cached.uid,
                markSeen = markSeen
            )
            val fileAttachments = loaded.attachments.filter { !it.isInline }
            messageDao.saveBody(
                id = messageId,
                text = loaded.textBody,
                html = loaded.htmlBody,
                snippet = TextSummary.snippet(loaded.textBody, loaded.htmlBody),
                hasAttachments = fileAttachments.isNotEmpty(),
                attachmentCount = fileAttachments.size,
                isRead = markSeen || cached.isRead,
                cachedAt = now,
                accessedAt = now
            )
            val cachedFiles = attachmentDao.getForMessage(messageId).associateBy { it.id }
            attachmentDao.deleteForMessage(messageId)
            if (loaded.attachments.isNotEmpty()) {
                attachmentDao.upsertAll(
                    loaded.attachments.map { parsed ->
                        val id = "$messageId#${parsed.partIndex}"
                        val previous = cachedFiles[id]
                        AttachmentEntity(
                            id = id,
                            messageId = messageId,
                            accountId = cached.accountId,
                            folderPath = cached.folderPath,
                            uid = cached.uid,
                            partIndex = parsed.partIndex,
                            fileName = parsed.fileName,
                            mimeType = parsed.mimeType,
                            sizeBytes = parsed.sizeBytes,
                            contentId = parsed.contentId,
                            isInline = parsed.isInline,
                            state = previous?.state ?: "NONE",
                            localPath = previous?.localPath,
                            createdAt = previous?.createdAt ?: now
                        )
                    }
                )
            }
            messageDao.getById(messageId)?.let { AppResult.Ok(it) }
                ?: AppResult.Err(AppError("邮件不存在", "读取后邮件记录丢失。"))
        } catch (t: Throwable) {
            DiagLog.w("Engine", "load message failed id=$messageId", t)
            AppResult.Err(
                decorateAuthError(
                    MailErrors.from(t, FailureStage.SYNC, account.accountType, account.imapHost),
                    account,
                    credential
                )
            )
        }
    }

    /**
     * Deletes a message: server first (flag + EXPUNGE), local cache only on success.
     *
     * If the server already lost the message, the local copy is dropped too — the end state the
     * user asked for is the same, and keeping a row that can never be opened is worse.
     */
    suspend fun deleteMessage(messageId: String): AppResult<Unit> {
        val message = messageDao.getById(messageId)
            ?: return AppResult.Ok(Unit)
        val account = accountDao.getById(message.accountId)
            ?: return AppResult.Err(AppError("账号不存在", "该账号已被删除。", retryable = false))
        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> return c
        }

        return try {
            imap.deleteMessage(
                cfg = account.serverConfig(),
                email = account.email,
                credential = credential,
                folderPath = message.folderPath,
                uid = message.uid
            )
            dropLocalCopy(messageId)
            AppResult.Ok(Unit)
        } catch (t: java.io.FileNotFoundException) {
            // Already gone on the server (another client deleted it) — just clean up locally.
            dropLocalCopy(messageId)
            AppResult.Ok(Unit)
        } catch (t: Throwable) {
            DiagLog.w("Engine", "delete failed id=$messageId", t)
            AppResult.Err(
                decorateAuthError(
                    MailErrors.from(t, FailureStage.SYNC, account.accountType, account.imapHost),
                    account,
                    credential
                )
            )
        }
    }

    private suspend fun dropLocalCopy(messageId: String, deleteFiles: Boolean = true) {
        attachmentDao.getForMessage(messageId).forEach { attachment ->
            if (deleteFiles) {
                attachment.localPath?.let { path -> runCatching { File(path).delete() } }
            }
        }
        attachmentDao.deleteForMessage(messageId)
        messageDao.delete(messageId)
    }

    // ------------------------------------------------------------------ batch actions

    /**
     * Moves messages to [targetFolder].
     *
     * Refuses a cross-account batch outright: IMAP has no way to move between two servers, and
     * silently doing half the job (or copying through the local cache) would be worse than
     * saying no. The UI also disables 移动 in that case, so this is the second line of defence.
     */
    suspend fun moveMessages(ids: List<String>, targetFolder: String): BatchOutcome {
        if (ids.isEmpty()) return BatchOutcome()
        val messages = messageDao.getByIds(ids)
        if (messages.isEmpty()) return BatchOutcome(ids.size, 0, 0)

        val accountIds = messages.map { it.accountId }.distinct()
        if (accountIds.size > 1) {
            return BatchOutcome(
                requested = ids.size,
                failed = ids.size,
                error = AppError(
                    title = "无法移动",
                    message = "所选邮件来自 ${accountIds.size} 个不同的邮箱。",
                    hint = "IMAP 只能在同一个邮箱内部移动，请只选择同一邮箱的邮件。",
                    retryable = false
                )
            )
        }

        val account = accountDao.getById(accountIds.first())
            ?: return BatchOutcome(ids.size, failed = ids.size, error = AppError("账号不存在", "该账号已被删除。", retryable = false))
        val target = folderDao.get(account.id, targetFolder)
            ?: return BatchOutcome(
                ids.size,
                failed = ids.size,
                error = AppError("目标文件夹不存在", "服务器上没有这个文件夹，请先同步一次。", retryable = true)
            )
        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> return BatchOutcome(ids.size, failed = ids.size, error = c.error)
        }

        var done = 0
        var failed = 0
        var firstError: AppError? = null

        messages.groupBy { it.folderPath }.forEach { (fromPath, group) ->
            if (fromPath == target.path) {
                // Already there — count as done so the UI does not report a fake failure.
                done += group.size
                return@forEach
            }
            try {
                imap.moveMessages(
                    cfg = account.serverConfig(),
                    email = account.email,
                    credential = credential,
                    fromPath = fromPath,
                    toPath = target.path,
                    uids = group.map { it.uid }
                )
                group.forEach { dropLocalCopy(it.id) }
                done += group.size
            } catch (t: Throwable) {
                DiagLog.w("Engine", "move failed ${group.size} msg(s) $fromPath -> ${target.path}", t)
                failed += group.size
                if (firstError == null) {
                    firstError = decorateAuthError(
                        MailErrors.from(t, FailureStage.SYNC, account.accountType, account.imapHost),
                        account,
                        credential
                    )
                }
            }
        }

        // The moved copies live in the target folder under brand-new UIDs; a background sync
        // brings them into the list instead of blocking the UI on a second connection.
        if (done > 0) ioScope.launch { syncAccount(account.id) }
        return BatchOutcome(ids.size, done, failed, firstError)
    }

    // ------------------------------------------------------------------ archive

    /** The archive folder as last seen by a sync, if the provider exposes one. */
    suspend fun archiveFolder(accountId: String): FolderEntity? =
        folderDao.getByRole(accountId, FolderRoles.ARCHIVE)

    /**
     * Moves messages into the archive folder.
     *
     * IMAP has no "archive" verb — every provider models it as a folder (`\Archive` on Outlook,
     * `\All` on Gmail). When the account has neither, `Archive` is created once; if even that
     * is refused, the user is told plainly instead of the tap doing nothing.
     */
    suspend fun archiveMessages(ids: List<String>): BatchOutcome {
        if (ids.isEmpty()) return BatchOutcome()
        val messages = messageDao.getByIds(ids)
        if (messages.isEmpty()) return BatchOutcome(ids.size, 0, 0)

        val accountIds = messages.map { it.accountId }.distinct()
        if (accountIds.size > 1) {
            return BatchOutcome(
                requested = ids.size,
                failed = ids.size,
                error = AppError(
                    title = "无法归档",
                    message = "所选邮件来自 ${accountIds.size} 个不同的邮箱。",
                    hint = "归档只能在同一个邮箱内部完成，请只选择同一邮箱的邮件。",
                    retryable = false
                )
            )
        }
        val account = accountDao.getById(accountIds.first())
            ?: return BatchOutcome(
                ids.size,
                failed = ids.size,
                error = AppError("账号不存在", "该账号已被删除。", retryable = false)
            )
        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> return BatchOutcome(ids.size, failed = ids.size, error = c.error)
        }
        val target = ensureArchiveFolder(account, credential)
            ?: return BatchOutcome(
                ids.size,
                failed = ids.size,
                error = AppError(
                    title = "该邮箱不支持归档",
                    message = "服务器上没有归档文件夹，也不允许新建。",
                    hint = "可以用“移动”把邮件放到任意已有文件夹。",
                    retryable = false
                )
            )
        return moveMessages(ids, target.path)
    }

    private suspend fun ensureArchiveFolder(
        account: AccountEntity,
        credential: MailCredential
    ): FolderEntity? {
        folderDao.getByRole(account.id, FolderRoles.ARCHIVE)?.let { return it }
        val delimiter = folderDao.getByRole(account.id, FolderRoles.INBOX)?.delimiter ?: "/"
        val path = "Archive"
        val created = runCatching {
            imap.ensureFolder(account.serverConfig(), account.email, credential, path)
        }.onFailure { DiagLog.w("Engine", "ensure archive folder failed", it) }.getOrDefault(false)
        if (!created) return null

        val folder = FolderEntity(
            accountId = account.id,
            path = path,
            displayName = "Archive",
            role = FolderRoles.ARCHIVE,
            delimiter = delimiter
        )
        folderDao.upsert(folder)
        return folder
    }

    // ------------------------------------------------------------------ drafts

    /**
     * Stores the open draft in the server's Drafts folder.
     *
     * Before this a half-written mail existed only in the compose screen: leaving the app or
     * Android reclaiming the process lost it silently. Saving server-side also means the draft
     * shows up on the user's other clients, and in the app's own 草稿 folder.
     */
    suspend fun saveDraft(
        accountId: String,
        draftMessageId: String?,
        to: String,
        cc: String,
        bcc: String,
        subject: String,
        body: String,
        attachments: List<File>
    ): AppResult<String> = withContext(Dispatchers.IO) {
        // Building the MIME document reads every attachment from disk and the APPEND below is a
        // blocking socket. Keeping the whole sequence on IO means a click on 保存草稿 can never
        // surface NetworkOnMainThreadException (or a main-thread disk read).
        saveDraftOnIo(accountId, draftMessageId, to, cc, bcc, subject, body, attachments)
    }

    private suspend fun saveDraftOnIo(
        accountId: String,
        draftMessageId: String?,
        to: String,
        cc: String,
        bcc: String,
        subject: String,
        body: String,
        attachments: List<File>
    ): AppResult<String> {
        val account = accountDao.getById(accountId)
            ?: return AppResult.Err(AppError("账号不存在", "请重新选择发件账号。", retryable = false))
        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> return c
        }
        val drafts = runCatching { ensureDraftsFolder(account, credential) }
            .onFailure { DiagLog.w("Engine", "drafts folder lookup failed", it) }
            .getOrNull()
            ?: return AppResult.Err(
                AppError(
                    title = "草稿未能保存",
                    message = "服务器上没有「草稿」文件夹，也无法新建。",
                    hint = "可以先把正文复制出来；或在网页版邮箱里新建一个草稿文件夹后重试。",
                    retryable = false
                )
            )

        val toList = splitRecipients(to)
        val ccList = splitRecipients(cc)
        val bccList = splitRecipients(bcc)
        val html = textToHtml(body)

        return try {
            val sender = SmtpSender(account.serverConfig(), account.email, credential)
            val message = sender.buildMessage(
                to = toList,
                cc = ccList,
                bcc = bccList,
                subject = subject.ifBlank { "(无主题)" },
                textBody = body,
                htmlBody = html,
                attachments = attachments,
                requireRecipients = false
            )
            val uid = imap.appendMessage(
                cfg = account.serverConfig(),
                email = account.email,
                credential = credential,
                folderPath = drafts.path,
                message = message,
                asDraft = true
            )

            // Replace the previous copy of this draft, so editing twice does not leave two.
            // Its local attachment rows point at the same files the new draft still reuses, so
            // only the server copy and the rows go — never the files themselves.
            if (draftMessageId != null) {
                val previous = messageDao.getById(draftMessageId)
                if (previous != null) {
                    val removed = runCatching {
                        imap.deleteMessage(
                            cfg = account.serverConfig(),
                            email = account.email,
                            credential = credential,
                            folderPath = previous.folderPath,
                            uid = previous.uid
                        )
                    }
                    val failure = removed.exceptionOrNull()
                    if (failure != null && failure !is java.io.FileNotFoundException) {
                        DiagLog.w("Engine", "old draft not removed id=$draftMessageId", failure)
                    }
                }
                runCatching { dropLocalCopy(draftMessageId, deleteFiles = false) }
                    .onFailure { DiagLog.w("Engine", "old draft rows not removed id=$draftMessageId", it) }
            }

            if (uid == null) {
                // Server accepted the APPEND but does not expose UIDs (no UIDPLUS). The next
                // sync picks it up; there is nothing to point the UI at right now.
                ioScope.launch { syncAccount(account.id) }
                return AppResult.Ok("")
            }
            persistLocalDraft(account, drafts.path, uid, toList, ccList, subject, body, html, attachments)
            AppResult.Ok(messageId(account.id, drafts.path, uid))
        } catch (t: Throwable) {
            DiagLog.w("Engine", "save draft failed account=${account.email}", t)
            AppResult.Err(
                decorateAuthError(
                    // Drafts are an IMAP APPEND, not an SMTP submission: reporting this as
                    // "发送失败" told the user their mail had bounced when nothing was sent.
                    MailErrors.from(t, FailureStage.DRAFT, account.accountType, account.imapHost),
                    account,
                    credential
                )
            )
        }
    }

    private suspend fun ensureDraftsFolder(
        account: AccountEntity,
        credential: MailCredential
    ): FolderEntity? {
        folderDao.getByRole(account.id, FolderRoles.DRAFTS)?.let { return it }
        val delimiter = folderDao.getByRole(account.id, FolderRoles.INBOX)?.delimiter ?: "/"
        val path = "Drafts"
        val created = runCatching {
            imap.ensureFolder(account.serverConfig(), account.email, credential, path)
        }.onFailure { DiagLog.w("Engine", "ensure drafts folder failed", it) }.getOrDefault(false)
        if (!created) return null

        val folder = FolderEntity(
            accountId = account.id,
            path = path,
            displayName = "Drafts",
            role = FolderRoles.DRAFTS,
            delimiter = delimiter
        )
        folderDao.upsert(folder)
        return folder
    }

    /** Mirrors the appended draft locally so it is readable without waiting for a sync. */
    private suspend fun persistLocalDraft(
        account: AccountEntity,
        folderPath: String,
        uid: Long,
        to: List<String>,
        cc: List<String>,
        subject: String,
        body: String,
        html: String,
        attachments: List<File>
    ) {
        val id = messageId(account.id, folderPath, uid)
        val now = System.currentTimeMillis()
        messageDao.upsert(
            MessageEntity(
                id = id,
                accountId = account.id,
                folderPath = folderPath,
                uid = uid,
                fromName = account.displayName,
                fromAddress = account.email,
                toAddresses = to.joinToString(", ").ifBlank { null },
                ccAddresses = cc.joinToString(", ").ifBlank { null },
                subject = subject.ifBlank { "(无主题)" },
                snippet = TextSummary.snippet(body, null),
                receivedAt = now,
                isRead = true,
                hasAttachments = attachments.isNotEmpty(),
                attachmentCount = attachments.size,
                bodyLoaded = true,
                bodyText = body,
                bodyHtml = html,
                bodyCachedAt = now,
                lastAccessAt = now
            )
        )
        attachmentDao.deleteForMessage(id)
        if (attachments.isNotEmpty()) {
            attachmentDao.upsertAll(
                attachments.mapIndexed { index, file ->
                    AttachmentEntity(
                        // Local draft rows are written before the server's MIME leaf layout is
                        // known, so partIndex is a negative placeholder resolved on first
                        // download. index - size keeps rows ordered ASC (0 - n … -1) and the id
                        // stays unique per attachment.
                        id = "$id#local-$index",
                        messageId = id,
                        accountId = account.id,
                        folderPath = folderPath,
                        uid = uid,
                        partIndex = index - attachments.size,
                        fileName = file.prettyName(),
                        mimeType = mimeOf(file.name),
                        sizeBytes = file.length(),
                        state = "CACHED",
                        localPath = file.absolutePath,
                        createdAt = now
                    )
                }
            )
        }
    }

    /**
     * Re-opens a stored draft for editing: recipients, subject, body and every attachment.
     * Attachments come from the local cache when it survived, otherwise from the server.
     */    /**
     * Deletes a now-obsolete draft without blocking the caller.
     *
     * Runs on the engine's own scope on purpose: the compose screen navigates away the moment
     * sending succeeds, which cancels its viewModelScope mid-request.
     */
    fun discardDraftLater(messageId: String) {
        ioScope.launch {
            runCatching { deleteMessage(messageId) }
                .onFailure { DiagLog.w("Engine", "discard draft failed id=$messageId", it) }
        }
    }

    suspend fun draftPayload(draftMessageId: String): AppResult<DraftPayload> {
        val message = messageDao.getById(draftMessageId)
            ?: return AppResult.Err(AppError("草稿不存在", "该草稿可能已被删除。", retryable = false))
        val account = accountDao.getById(message.accountId)
            ?: return AppResult.Err(AppError("账号不存在", "该账号已被删除。", retryable = false))
        val folder = folderDao.get(message.accountId, message.folderPath)
        if (folder?.role != FolderRoles.DRAFTS) {
            return AppResult.Err(
                AppError("这不是草稿", "只有草稿文件夹里的邮件可以继续编辑。", retryable = false)
            )
        }

        val files = mutableListOf<File>()
        attachmentDao.getForMessage(draftMessageId)
            .filter { !it.isInline }
            .forEach { attachment ->
                when (val result = downloadAttachment(attachment.id)) {
                    is AppResult.Ok -> files += result.value
                    is AppResult.Err -> DiagLog.w(
                        "Engine", "draft attachment unavailable id=${attachment.id}", null
                    )
                }
            }

        return AppResult.Ok(
            DraftPayload(
                draftMessageId = draftMessageId,
                accountId = account.id,
                to = message.toAddresses.orEmpty(),
                cc = message.ccAddresses.orEmpty(),
                subject = message.subject.orEmpty().takeUnless { it == "(无主题)" }.orEmpty(),
                body = message.bodyText ?: plainFromHtml(message.bodyHtml),
                files = files
            )
        )
    }

    private fun splitRecipients(raw: String): List<String> =
        raw.split(',', ';', ' ').map { it.trim() }.filter { it.contains('@') }

    private fun plainFromHtml(html: String?): String =
        html.orEmpty()
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .trim()

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "txt", "md" -> "text/plain"
        "html" -> "text/html"
        else -> "application/octet-stream"
    }

    /**
     * Deletes many messages. Server first, per folder, in one connection each; a folder that
     * fails keeps its local rows so a retry can still target the same UIDs.
     */
    suspend fun deleteMessages(ids: List<String>): BatchOutcome {
        if (ids.isEmpty()) return BatchOutcome()
        val messages = messageDao.getByIds(ids)
        if (messages.isEmpty()) return BatchOutcome(ids.size, 0, 0)

        var done = 0
        var failed = 0
        var firstError: AppError? = null

        messages.groupBy { it.accountId to it.folderPath }.forEach { (key, group) ->
            val (accountId, folderPath) = key
            val account = accountDao.getById(accountId)
            if (account == null) {
                failed += group.size
                if (firstError == null) firstError = AppError("账号不存在", "该账号已被删除。", retryable = false)
                return@forEach
            }
            val credential = when (val c = credentialFor(account)) {
                is AppResult.Ok -> c.value
                is AppResult.Err -> {
                    failed += group.size
                    if (firstError == null) firstError = c.error
                    return@forEach
                }
            }
            try {
                imap.deleteMessages(
                    cfg = account.serverConfig(),
                    email = account.email,
                    credential = credential,
                    folderPath = folderPath,
                    uids = group.map { it.uid }
                )
                group.forEach { dropLocalCopy(it.id) }
                done += group.size
            } catch (t: java.io.FileNotFoundException) {
                // Already gone on the server — the end state the user asked for is reached.
                group.forEach { dropLocalCopy(it.id) }
                done += group.size
            } catch (t: Throwable) {
                DiagLog.w("Engine", "batch delete failed ${group.size} msg(s) in $folderPath", t)
                failed += group.size
                if (firstError == null) {
                    firstError = decorateAuthError(
                        MailErrors.from(t, FailureStage.SYNC, account.accountType, account.imapHost),
                        account,
                        credential
                    )
                }
            }
        }
        return BatchOutcome(ids.size, done, failed, firstError)
    }

    /**
     * Marks many messages read/unread. Local state is applied first so the list responds
     * immediately; the server push is per folder and a failure is reported without rolling the
     * UI back (the next sync reconciles whatever the server actually stored).
     */
    suspend fun setReadMany(ids: List<String>, read: Boolean): BatchOutcome {
        if (ids.isEmpty()) return BatchOutcome()
        messageDao.setReadBulk(ids, read)
        val messages = messageDao.getByIds(ids)
        if (messages.isEmpty()) return BatchOutcome(ids.size, ids.size, 0)

        var done = 0
        var failed = 0
        var firstError: AppError? = null

        messages.groupBy { it.accountId to it.folderPath }.forEach { (key, group) ->
            val (accountId, folderPath) = key
            val account = accountDao.getById(accountId) ?: run {
                failed += group.size
                if (firstError == null) firstError = AppError("账号不存在", "该账号已被删除。", retryable = false)
                return@forEach
            }
            val credential = when (val c = credentialFor(account)) {
                is AppResult.Ok -> c.value
                is AppResult.Err -> {
                    failed += group.size
                    if (firstError == null) firstError = c.error
                    return@forEach
                }
            }
            runCatching {
                imap.setSeenMany(
                    cfg = account.serverConfig(),
                    email = account.email,
                    credential = credential,
                    folderPath = folderPath,
                    uids = group.map { it.uid },
                    seen = read
                )
            }.onSuccess { done += group.size }
                .onFailure { t ->
                    DiagLog.w("Engine", "batch setSeen failed ${group.size} msg(s) in $folderPath", t)
                    failed += group.size
                    if (firstError == null) {
                        firstError = decorateAuthError(
                            MailErrors.from(t, FailureStage.SYNC, account.accountType, account.imapHost),
                            account,
                            credential
                        )
                    }
                }
        }
        return BatchOutcome(ids.size, done, failed, firstError)
    }

    suspend fun setRead(messageId: String, read: Boolean) {
        val message = messageDao.getById(messageId) ?: return
        messageDao.setRead(messageId, read)
        val account = accountDao.getById(message.accountId) ?: return
        val credential = credentialFor(account).let { if (it is AppResult.Ok) it.value else return }
        runCatching {
            imap.setSeen(account.serverConfig(), account.email, credential, message.folderPath, message.uid, read)
        }.onFailure { DiagLog.w("Engine", "setSeen failed (kept local state)", it) }
    }

    suspend fun setFlagged(messageId: String, flagged: Boolean) {
        val message = messageDao.getById(messageId) ?: return
        messageDao.setFlagged(messageId, flagged)
        val account = accountDao.getById(message.accountId) ?: return
        val credential = credentialFor(account).let { if (it is AppResult.Ok) it.value else return }
        runCatching {
            imap.setFlagged(account.serverConfig(), account.email, credential, message.folderPath, message.uid, flagged)
        }.onFailure { DiagLog.w("Engine", "setFlagged failed (kept local state)", it) }
    }

    suspend fun markFolderRead(accountId: String, folderPath: String) {
        // Collect the unread UIDs *before* flipping local state: querying `isRead = 0` after
        // setReadForFolder always came back empty, so nothing was ever pushed to the server.
        val unreadUids = messageDao.unreadUidsInFolder(accountId, folderPath)
        messageDao.setReadForFolder(accountId, folderPath, true)
        if (unreadUids.isEmpty()) return
        val account = accountDao.getById(accountId) ?: return
        val credential = credentialFor(account).let { if (it is AppResult.Ok) it.value else return }
        runCatching {
            imap.setSeenMany(
                cfg = account.serverConfig(),
                email = account.email,
                credential = credential,
                folderPath = folderPath,
                uids = unreadUids,
                seen = true
            )
        }.onFailure { DiagLog.w("Engine", "markFolderRead partial", it) }
    }

    private suspend fun pushSeen(message: MessageEntity, seen: Boolean) {
        runCatching {
            val account = accountDao.getById(message.accountId) ?: return
            val credential = (credentialFor(account) as? AppResult.Ok)?.value ?: return
            imap.setSeen(
                account.serverConfig(),
                account.email,
                credential,
                message.folderPath,
                message.uid,
                seen
            )
        }.onFailure { DiagLog.w("Engine", "async setSeen failed", it) }
    }

    /** Downloads attachment bytes into the app cache; returns the local file. */
    suspend fun downloadAttachment(attachmentId: String): AppResult<File> {
        val attachment = attachmentDao.getById(attachmentId)
            ?: return AppResult.Err(AppError("附件不存在", "记录已失效。", retryable = false))
        attachment.localPath?.let { path ->
            val existing = File(path)
            if (existing.exists() && existing.length() > 0) return AppResult.Ok(existing)
        }
        val account = accountDao.getById(attachment.accountId)
            ?: return AppResult.Err(AppError("账号不存在", "该账号已被删除。", retryable = false))
        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> return c
        }
        val target = File(attachmentCacheDir(), safeName("${attachment.id}-${attachment.fileName}"))
        return try {
            val partIndex = if (attachment.partIndex >= 0) {
                attachment.partIndex
            } else {
                resolveDraftPartIndex(account, credential, attachment).also { resolved ->
                    if (resolved >= 0) {
                        runCatching { attachmentDao.updatePartIndex(attachment.id, resolved) }
                    }
                }
            }
            if (partIndex < 0) {
                throw java.io.FileNotFoundException("attachment part not found for ${attachment.id}")
            }
            imap.downloadAttachment(
                cfg = account.serverConfig(),
                email = account.email,
                credential = credential,
                folderPath = attachment.folderPath,
                uid = attachment.uid,
                partIndex = partIndex,
                target = target
            )
            attachmentDao.updateCacheState(attachmentId, "CACHED", target.absolutePath)
            AppResult.Ok(target)
        } catch (t: Throwable) {
            attachmentDao.updateCacheState(attachmentId, "FAILED", null)
            DiagLog.w("Engine", "attachment download failed id=$attachmentId", t)
            AppResult.Err(MailErrors.from(t, FailureStage.ATTACHMENT, account.accountType, account.imapHost))
        }
    }

    /**
     * Local draft rows are stored before the server's MIME tree is parsed, so their partIndex
     * is a negative placeholder. Re-read the message once and match the stored file name to
     * the real leaf slot.
     */
    private suspend fun resolveDraftPartIndex(
        account: AccountEntity,
        credential: MailCredential,
        attachment: AttachmentEntity
    ): Int {
        val loaded = runCatching {
            imap.loadMessage(
                cfg = account.serverConfig(),
                email = account.email,
                credential = credential,
                folderPath = attachment.folderPath,
                uid = attachment.uid,
                markSeen = false
            )
        }.getOrNull() ?: return -1
        val candidates = loaded.attachments.filter { !it.isInline }
        val localIndex = attachment.id.substringAfterLast("#local-", "").toIntOrNull()
        val match = candidates.firstOrNull { it.fileName == attachment.fileName }
            ?: localIndex?.let { candidates.getOrNull(it) }
        return match?.partIndex ?: -1
    }

    // ------------------------------------------------------------------ cache

    /**
     * Automatic housekeeping: drop bodies nobody opened for [AppSettings.bodyCacheDays] days and
     * delete attachment files of the same age. A few hundred most-recently-read mails are always
     * kept, so the common "open it again" case stays offline-fast.
     */
    suspend fun sweepCache(): CacheSweep {
        val prefs = settingsStore.settings.first()
        val now = System.currentTimeMillis()
        val days = prefs.bodyCacheDays

        if (days > 0) {
            val cutoff = now - days * 24L * 60 * 60 * 1000
            runCatching { messageDao.evictBodies(cutoff, KEEP_RECENT_BODIES) }
                .onFailure { DiagLog.w("Engine", "body eviction failed", it) }
        }

        var files = 0
        var bytes = 0L
        // "不清理" (days <= 0) must mean no eviction at all; this used to clamp to one day and
        // silently delete attachment files anyway.
        if (days > 0) {
            val attachmentCutoff = now - days * 24L * 60 * 60 * 1000
            attachmentCacheDir().listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < attachmentCutoff) {
                    val size = file.length()
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        files++
                        bytes += size
                    }
                }
            }
        }

        // Forget paths whose file is no longer on disk (cleared by the system, or evicted above).
        runCatching {
            attachmentDao.cachedFiles().forEach { attachment ->
                val path = attachment.localPath ?: return@forEach
                if (!File(path).exists()) attachmentDao.updateCacheState(attachment.id, "NONE", null)
            }
        }.onFailure { DiagLog.w("Engine", "attachment path sweep failed", it) }

        if (files > 0) DiagLog.d("Engine", "cache sweep freed $bytes bytes in $files files")
        return CacheSweep(files, bytes)
    }

    suspend fun loadedBodyCount(): Int = runCatching { messageDao.loadedBodyCount() }.getOrDefault(0)

    /** Drops every cached body. Headers, flags and attachments metadata are untouched. */
    suspend fun clearBodyCache(): Int {
        val before = messageDao.loadedBodyCount()
        messageDao.evictBodies(Long.MAX_VALUE, 0)
        return before
    }

    fun attachmentCacheDir(): File = File(cacheDir, "attachments").apply { mkdirs() }

    suspend fun clearAttachmentCache() {
        runCatching { attachmentCacheDir().listFiles()?.forEach { it.delete() } }
        runCatching {
            attachmentDao.cachedFiles().forEach { attachmentDao.updateCacheState(it.id, "NONE", null) }
        }
    }

    // ------------------------------------------------------------------ send

    suspend fun send(
        accountId: String,
        to: String,
        cc: String,
        bcc: String,
        subject: String,
        body: String,
        attachments: List<File>
    ): AppResult<Unit> {
        val account = accountDao.getById(accountId)
            ?: return AppResult.Err(AppError("账号不存在", "请重新选择发件账号。", retryable = false))
        val credential = when (val c = credentialFor(account)) {
            is AppResult.Ok -> c.value
            is AppResult.Err -> return c
        }
        val signature = account.signature.takeIf { it.isNotBlank() }
        val plain = buildString {
            append(body)
            if (signature != null) append("\n\n-- \n").append(signature)
        }
        val html = buildString {
            append(textToHtml(body))
            if (signature != null) append("<br/><br/>-- <br/>").append(textToHtml(signature))
        }
        val sentPath = folderDao.getByRole(account.id, FolderRoles.SENT)?.path
        val toList = splitRecipients(to)
        val ccList = splitRecipients(cc)
        val bccList = splitRecipients(bcc)

        // SMTP/IMAP are blocking sockets — on the caller's (main) dispatcher this threw
        // NetworkOnMainThreadException before a single byte left the device.
        return try {
            val sender = SmtpSender(account.serverConfig(), account.email, credential)
            val message = withContext(Dispatchers.IO) {
                sender.send(
                    to = toList,
                    cc = ccList,
                    bcc = bccList,
                    subject = subject.ifBlank { "(无主题)" },
                    textBody = plain,
                    htmlBody = html,
                    attachments = attachments
                )
            }
            // Storing the Sent copy needs another login; it must not delay "已发送".
            if (sentPath != null) {
                ioScope.launch(Dispatchers.IO) { sender.appendToSent(message, sentPath) }
            }
            // Anyone you actually wrote to becomes a suggestion next time. Recorded only after
            // SMTP accepted the message — a failed send must not pollute the address book.
            val reached = (toList + ccList + bccList).map { null as String? to it }
            if (reached.isNotEmpty()) {
                ioScope.launch { runCatching { contacts.remember(reached, "sent") } }
            }
            AppResult.Ok(Unit)
        } catch (t: Throwable) {
            DiagLog.w("Engine", "send failed", t)
            AppResult.Err(
                decorateAuthError(
                    MailErrors.from(t, FailureStage.SEND, account.accountType, account.smtpHost),
                    account,
                    credential
                )
            )
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Turns "server said no" into "here is exactly which Microsoft switch is off".
     * Only applied to Microsoft OAuth accounts, where the raw error is famously misleading.
     */
    private fun decorateAuthError(
        error: AppError,
        account: AccountEntity,
        credential: MailCredential
    ): AppError {
        if (credential !is MailCredential.OAuth) return error
        if (account.accountType != AccountType.MICROSOFT_365 && account.accountType != AccountType.OUTLOOK_COM) {
            return error
        }
        val authRelated = error.title.contains("登录") || error.title.contains("授权") ||
            error.title.contains("发送") || error.title.contains("拒绝")
        if (!authRelated) return error

        val diagnosis = microsoft.diagnose(credential.loginSecret)
        return error.copy(
            message = "微软服务器拒绝了这次 OAuth2 登录——这不是密码问题，凭据是访问令牌。",
            hint = "① 应用注册里 IMAP.AccessAsUser.All 和 SMTP.Send 必须加在“Office 365 Exchange Online”" +
                "这个 API 下（加在 Microsoft Graph 下无效），并授予管理员同意；" +
                "② 账号需开启 IMAP（outlook.com：设置 → 邮件 → 转发和 IMAP）与 Authenticated SMTP；" +
                "③ IMAP 用 outlook.office365.com:993，SMTP 用 smtp.office365.com:587。",
            technical = listOfNotNull(error.technical, diagnosis).joinToString("\n")
        )
    }

    private fun folderLabel(folder: FolderEntity): String =
        if (folder.role == FolderRoles.OTHER) folder.displayName else FolderRoles.label(folder.role)

    private fun roleWeight(role: String): Int = when (role) {
        FolderRoles.INBOX -> 0
        FolderRoles.SENT -> 1
        FolderRoles.DRAFTS -> 2
        FolderRoles.ARCHIVE -> 3
        FolderRoles.SPAM -> 4
        FolderRoles.TRASH -> 5
        else -> 6
    }

    /** Escapes plain text before embedding it in the generated `text/html` alternative. */
    private fun textToHtml(text: String): String = buildString(text.length + 16) {
        text.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                '\n' -> append("<br/>")
                else -> append(c)
            }
        }
    }

    private fun safeName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(120)
        return cleaned.ifBlank { "attachment.bin" }
    }

    companion object {
        const val PREFETCH_BODIES = 12
        const val FLAG_RECONCILE_LIMIT = 30
        const val KEEP_RECENT_BODIES = 300

        /** Cached UIDs per folder used as the reference set for server-side deletion checks. */
        const val DELETE_CHECK_LIMIT = 80

        /** Per-account ceiling for a folder batch, kept well inside WorkManager's 10-minute cap. */
        const val ACCOUNT_SYNC_BUDGET_MS = 150_000L

        fun messageId(accountId: String, folderPath: String, uid: Long): String =
            "$accountId|$folderPath|$uid"
    }
}

private fun RemoteFolder.toEntity(accountId: String) = FolderEntity(
    accountId = accountId,
    path = path,
    displayName = displayName,
    role = role,
    delimiter = delimiter,
    messageCount = messageCount,
    unreadCount = unreadCount,
    uidValidity = uidValidity
)
