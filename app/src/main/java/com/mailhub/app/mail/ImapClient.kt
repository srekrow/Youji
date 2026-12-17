package com.mailhub.app.mail

import com.mailhub.app.core.DiagLog
import java.io.File
import java.util.Properties
import javax.mail.Address
import javax.mail.BodyPart
import javax.mail.FetchProfile
import javax.mail.Flags
import com.sun.mail.imap.IMAPFolder
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.MimeUtility
import javax.mail.internet.InternetAddress
import javax.mail.search.ComparisonTerm
import javax.mail.search.ReceivedDateTerm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Thin, fail-loud IMAP layer on top of JavaMail.
 *
 * Design notes
 * ------------
 * * Batch work (sync) uses one connection for the whole run; interactive work (open a message,
 *   download one attachment) reuses a short-lived authenticated session — see [sessionLock].
 *   A fresh TLS + LOGIN costs 0.8–2 s on mobile, which is what made "open a mail" feel slow.
 * * Header-first sync: `ENVELOPE` + `FLAGS` + `SIZE` are cheap. Bodies are fetched for the
 *   newest N messages so the inbox can show previews and the attachment gallery has content,
 *   and lazily for anything older.
 * * UIDVALIDITY is respected. When the server changes it, the local folder cache is rebuilt
 *   instead of mixing UIDs from two different sequences.
 * * 网易 (163/126/yeah) requires an `ID` command before `SELECT`, otherwise it answers
 *   "Unsafe Login". [sendImapId] handles that via the protocol channel.
 */
class ImapClient {

    suspend fun testConnection(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        provider: AccountType?
    ): ConnectionReport = withContext(Dispatchers.IO) {
        val steps = mutableListOf<CheckStep>()
        var imapOk = false
        var smtpOk = false

        try {
            withStore(cfg, email, credential) { store ->
                if (cfg.imapIdRequired) sendImapId(store)
                val inbox = store.getFolder("INBOX")
                inbox.open(Folder.READ_ONLY)
                val count = inbox.messageCount
                inbox.close(false)
                imapOk = true
                steps += CheckStep("IMAP 登录", true, "收件箱共 $count 封邮件")
            }
        } catch (t: Throwable) {
            val e = MailErrors.from(t, FailureStage.CONNECT, provider, cfg.imapHost)
            steps += CheckStep("IMAP 登录", false, "${e.title}：${e.message}")
            DiagLog.w("Imap", "testConnection imap failed", t)
        }

        try {
            SmtpSender(cfg, email, credential).verify()
            smtpOk = true
            steps += CheckStep("SMTP 发信权限", true, "服务器允许通过该账号发信")
        } catch (t: Throwable) {
            val e = MailErrors.from(t, FailureStage.SEND, provider, cfg.smtpHost)
            steps += CheckStep("SMTP 发信权限", false, "${e.title}：${e.message}")
            DiagLog.w("Imap", "testConnection smtp failed", t)
        }

        ConnectionReport(imapOk, smtpOk, steps)
    }

    suspend fun listFolders(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential
    ): List<RemoteFolder> = withContext(Dispatchers.IO) {
        withStore(cfg, email, credential) { store ->
            if (cfg.imapIdRequired) sendImapId(store)
            val root = store.defaultFolder ?: store.getFolder("")
            val all = root.list("*") ?: emptyArray()
            val folders = all.mapNotNull { f ->
                runCatching {
                    val selectable = (f.type and Folder.HOLDS_MESSAGES) != 0
                    val role = FolderRoles.guess(f.fullName, f.name, specialUseOf(f))
                    if (!selectable && role == FolderRoles.OTHER) return@runCatching null
                    // Deliberately *not* reading messageCount / uidValidity here: on a closed
                    // JavaMail folder each of those getters opens (SELECT) and closes it, so a
                    // 12-folder mailbox paid up to 36 extra round trips on every sync. The batch
                    // sync SELECTs every folder anyway and writes the real counters back.
                    RemoteFolder(
                        path = f.fullName,
                        displayName = f.name,
                        role = role,
                        delimiter = f.separator?.toString() ?: "/",
                        messageCount = 0,
                        unreadCount = 0,
                        uidValidity = -1L
                    )
                }.getOrNull()
            }
            dedupeRoles(folders).sortedWith(
                compareBy<RemoteFolder>(
                    { roleOrder(it.role) },
                    { it.path.lowercase() }
                )
            )
        }
    }

    /**
     * At most one folder may carry each system role.
     *
     * Providers that expose both `Sent` and `INBOX/Sent` (or keep a stale duplicate after a
     * rename) used to show two "已发送" entries, each holding half the mail. The shallowest,
     * shortest path wins; the loser keeps its own name as an ordinary folder so nothing
     * becomes unreachable.
     */
    private fun dedupeRoles(folders: List<RemoteFolder>): List<RemoteFolder> {
        val best = mutableMapOf<String, RemoteFolder>()
        folders.forEach { folder ->
            if (folder.role == FolderRoles.OTHER) return@forEach
            val current = best[folder.role]
            if (current == null || isBetterRoleHolder(folder, current)) best[folder.role] = folder
        }
        return folders.map { folder ->
            if (folder.role == FolderRoles.OTHER) folder
            else if (best[folder.role]?.path == folder.path) folder
            else folder.copy(role = FolderRoles.OTHER)
        }
    }

    private fun isBetterRoleHolder(candidate: RemoteFolder, current: RemoteFolder): Boolean {
        val candidateDepth = candidate.path.count { it == '/' }
        val currentDepth = current.path.count { it == '/' }
        if (candidateDepth != currentDepth) return candidateDepth < currentDepth
        if (candidate.path.length != current.path.length) return candidate.path.length < current.path.length
        return candidate.path.lowercase() < current.path.lowercase()
    }

    /** LIST attributes, e.g. `\\Sent`, `\\Archive`. Empty when the server does not advertise them. */
    private fun specialUseOf(folder: Folder): List<String> =
        runCatching {
            (folder as? com.sun.mail.imap.IMAPFolder)?.attributes?.toList().orEmpty()
        }.getOrDefault(emptyList())

    /**
     * Syncs many folders over **one** connection.
     *
     * Why batch: a foldered account easily has 8–12 selectable folders. Opening a fresh TLS
     * session per folder (the v1 behaviour) turned a full sync into a dozen handshakes and made
     * "sync everything" slow enough that only the inbox ever got refreshed. One login, then a
     * SELECT per folder, is what desktop clients do.
     */
    suspend fun syncFolders(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        requests: List<FolderSyncRequest>,
        deadlineAt: Long = Long.MAX_VALUE,
        onProgress: (folderPath: String) -> Unit = {}
    ): FolderSyncBatch = withContext(Dispatchers.IO) {
        val results = mutableListOf<FolderSyncData>()
        val failures = mutableListOf<FolderSyncFailure>()
        var truncated = false
        var cursor = 0
        var connection = 0

        // A dropped connection used to abort the whole batch, and the folders that had already
        // synced were never written — one flaky minute cost the entire account. Each connection
        // is now only responsible for the folders still queued, and a transport failure
        // reconnects once and carries on where it stopped.
        while (cursor < requests.size && connection < MAX_SYNC_CONNECTIONS && !truncated) {
            connection++
            try {
                withStore(cfg, email, credential) { store ->
                    if (cfg.imapIdRequired) sendImapId(store)
                    while (cursor < requests.size) {
                        // WorkManager kills a worker after ~10 minutes; a folder that is skipped
                        // keeps its old UID watermark, so nothing is lost — it is simply resumed
                        // next time.
                        if (System.currentTimeMillis() >= deadlineAt) {
                            truncated = true
                            return@withStore
                        }
                        val request = requests[cursor]
                        onProgress(request.path)
                        runCatching { syncOne(store, request) }
                            .onSuccess {
                                results += it
                                cursor++
                            }
                            .onFailure { t ->
                                // One unreadable folder must not abort the whole account.
                                DiagLog.w("Imap", "folder sync failed path=${request.path}", t)
                                failures += FolderSyncFailure(
                                    path = request.path,
                                    message = "${t.javaClass.simpleName}: ${t.message ?: "未知错误"}",
                                    cause = t
                                )
                                cursor++
                            }
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                DiagLog.w("Imap", "sync connection lost at folder #$cursor", t)
                // Never reconnect after a rejected login: the second attempt would only push the
                // account closer to the provider's "too many attempts" lockout (163/QQ are strict).
                val rejected = t is javax.mail.AuthenticationFailedException ||
                    (t.message ?: "").lowercase().let {
                        it.contains("authenticate") || it.contains("login failed") ||
                            it.contains("invalid credentials")
                    }
                if (rejected || connection >= MAX_SYNC_CONNECTIONS) {
                    requests.drop(cursor).forEach { pending ->
                        failures += FolderSyncFailure(
                            path = pending.path,
                            message = "${t.javaClass.simpleName}: ${t.message ?: "连接中断"}",
                            cause = t
                        )
                    }
                    cursor = requests.size
                }
            }
        }
        FolderSyncBatch(results, failures, truncated)
    }

    private fun syncOne(store: Store, request: FolderSyncRequest): FolderSyncData {
        val folder = openFolder(store, request.path)
        try {
            val uidValidity = runCatching { folder.uidValidity }.getOrDefault(-1L)
            val uidValidityChanged =
                request.savedUidValidity > 0 && uidValidity > 0 && request.savedUidValidity != uidValidity
            // A full pass reads the newest `limit` messages by sequence number. It is used for
            // the first sync, after UIDVALIDITY moved, and when the local cache is known to be
            // empty while the server still has mail.
            val fullPass = uidValidityChanged || request.forceFull || request.lastUid <= 0
            val startUid = if (fullPass) 0L else request.lastUid

            val fetched: List<Message> = runCatching {
                when {
                    startUid > 0 ->
                        (folder as UIDFolder).getMessagesByUID(startUid + 1, UIDFolder.LASTUID).toList()
                    else -> {
                        // First sync: ask for the newest slice by sequence number instead of
                        // materialising a stub object for every message in a 20k-mail folder.
                        val total = folder.messageCount
                        if (total <= 0) emptyList()
                        else {
                            val from = (total - request.limit + 1).coerceAtLeast(1)
                            folder.getMessages(from, total).toList()
                        }
                    }
                }
            }.getOrElse { emptyList() }

            val selected = if (fetched.size > request.limit) fetched.takeLast(request.limit) else fetched

            // The date window only exists to stop an *incremental* pass from dragging in a
            // decade of old mail. Applying it to a full pass is actively harmful: on Zoho (and
            // any long-lived filing folder) every message can predate the window, so the folder
            // opened empty while the folder list still showed the server's message count. The
            // newest `limit` messages are therefore always taken; only the incremental tail is
            // filtered.
            val windowStart = if (!fullPass && request.windowDays > 0) {
                System.currentTimeMillis() - request.windowDays * 24L * 60 * 60 * 1000
            } else Long.MIN_VALUE

            // Flags are mandatory (a message without a read state flickers on every sync).
            // ENVELOPE/SIZE are best-effort: some servers dislike the combination on huge sets.
            val baseProfile = FetchProfile().apply {
                add(FetchProfile.Item.FLAGS)
                add(UIDFolder.FetchProfileItem.UID)
            }
            val envelopeProfile = FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE)
                add(FetchProfile.Item.SIZE)
                add(FetchProfile.Item.CONTENT_INFO)
            }
            // One FETCH instead of two. JavaMail turns each FetchProfile into exactly one
            // `UID FETCH` command, so asking for flags and envelope separately doubled the round
            // trips per folder for no benefit. A server that rejects the combined item set falls
            // back to the split pair, which is the previous behaviour.
            val mergedProfile = FetchProfile().apply {
                add(FetchProfile.Item.FLAGS)
                add(UIDFolder.FetchProfileItem.UID)
                add(FetchProfile.Item.ENVELOPE)
                add(FetchProfile.Item.SIZE)
                add(FetchProfile.Item.CONTENT_INFO)
            }
            val merged = runCatching { folder.fetch(selected.toTypedArray(), mergedProfile) }
            if (merged.isFailure) {
                DiagLog.d(
                    "Imap",
                    "merged fetch rejected path=${request.path}, falling back to split: " +
                        "${merged.exceptionOrNull()?.javaClass?.simpleName}"
                )
                runCatching { folder.fetch(selected.toTypedArray(), baseProfile) }
                runCatching { folder.fetch(selected.toTypedArray(), envelopeProfile) }
            }

            val headers = mutableListOf<RemoteHeader>()
            // A full pass takes the watermark from what was actually read in the *new* UID
            // sequence. Keeping the old value after UIDVALIDITY moved left lastUid above every
            // new UID, so the next incremental pass (lastUid+1 … LASTUID) came back empty forever.
            var highestUid = if (fullPass) 0L else request.lastUid
            selected.forEach { msg ->
                val uid = runCatching { (folder as UIDFolder).getUID(msg) }.getOrDefault(-1L)
                if (uid <= 0) return@forEach
                if (uid > highestUid) highestUid = uid
                val sentAt = runCatching { msg.sentDate?.time }.getOrNull()
                    ?: runCatching { msg.receivedDate?.time }.getOrNull()
                    ?: System.currentTimeMillis()
                if (windowStart > Long.MIN_VALUE && sentAt < windowStart) {
                    // Keep the UID watermark moving even for messages we intentionally skip.
                    return@forEach
                }
                // IMAPMessage overrides getFrom/getRecipients/getSubject/getSentDate to read the
                // ENVELOPE, so this stays one round-trip per folder.
                val from = runCatching { msg.from?.firstOrNull() }.getOrNull()
                val to = runCatching { msg.getRecipients(Message.RecipientType.TO) }.getOrNull()
                val cc = runCatching { msg.getRecipients(Message.RecipientType.CC) }.getOrNull()
                val contentType = runCatching { msg.contentType ?: "" }.getOrDefault("")
                headers += RemoteHeader(
                    uid = uid,
                    messageId = null,
                    inReplyTo = null,
                    fromName = from?.let { decode(it) },
                    fromAddress = from?.let { formatAddress(it) },
                    to = to?.takeIf { it.isNotEmpty() }?.joinToString(", ") { formatAddress(it) },
                    cc = cc?.takeIf { it.isNotEmpty() }?.joinToString(", ") { formatAddress(it) },
                    subject = decodeText(runCatching { msg.subject }.getOrNull())?.takeIf { it.isNotBlank() },
                    sentAt = sentAt,
                    size = runCatching { msg.size.toLong() }.getOrDefault(0L),
                    isRead = runCatching { msg.isSet(Flags.Flag.SEEN) }.getOrDefault(false),
                    isFlagged = runCatching { msg.isSet(Flags.Flag.FLAGGED) }.getOrDefault(false),
                    isAnswered = runCatching { msg.isSet(Flags.Flag.ANSWERED) }.getOrDefault(false),
                    hasAttachments = contentType.contains("multipart/mixed", true)
                )
            }

            // A full pass that reads nothing while the server claims mail exists is never normal:
            // it means FETCH/UID failed for every message (silently, because each per-message
            // read above is best-effort). Failing the folder makes the sync report it instead of
            // pretending the folder is empty — the exact symptom that made this undiagnosable.
            val serverCount = runCatching { folder.messageCount }.getOrDefault(0)
            if (fullPass && headers.isEmpty() && serverCount > 0) {
                throw javax.mail.MessagingException(
                    "该文件夹在服务器上有 $serverCount 封邮件，但没有任何一封读取成功" +
                        "（SELECT 后 FETCH/UID 无有效响应）"
                )
            }
            DiagLog.d(
                "Imap",
                "sync ${request.path}: server=$serverCount selected=${selected.size} " +
                    "headers=${headers.size} full=$fullPass " +
                    "window=${if (windowStart == Long.MIN_VALUE) "off" else "${request.windowDays}d"} " +
                    "uidValidity=$uidValidity"
            )

            val prefetched = mutableMapOf<Long, LoadedMessage>()
            if (request.prefetchBodies > 0) {
                // Fill gaps only. Re-downloading and re-parsing the newest N bodies on every sync
                // was the largest fixed cost of a quiet mailbox: nothing had changed, yet each
                // run pulled them again. Messages already cached are skipped, so the end state of
                // the cache is unchanged.
                val tail = selected.takeLast(request.prefetchBodies).mapNotNull { msg ->
                    val uid = runCatching { (folder as UIDFolder).getUID(msg) }.getOrDefault(-1L)
                    if (uid <= 0 || uid in request.cachedBodyUids) null else uid to msg
                }
                tail.forEach { (uid, msg) ->
                    if (prefetched.containsKey(uid)) return@forEach
                    runCatching {
                        val parsed = MessageBodyParser().parse(msg)
                        prefetched[uid] = LoadedMessage(
                            textBody = parsed.text,
                            htmlBody = parsed.html,
                            attachments = parsed.attachments
                        )
                    }.onFailure { DiagLog.w("Imap", "prefetch body failed uid=$uid", it) }
                }
            }

            // Server-side deletions: only checked on an incremental pass, and only across the
            // UID range our cached window covers. Without this, mail deleted or moved from
            // another client stayed clickable in the list and failed on open with
            // "message no longer exists".
            val removedUids = if (!uidValidityChanged && startUid > 0 && request.knownUids.isNotEmpty()) {
                detectRemoved(folder, request.knownUids, highestUid)
            } else {
                emptyList()
            }

            val folderInfo = RemoteFolder(
                path = request.path,
                displayName = folder.name,
                role = FolderRoles.guess(request.path, folder.name, specialUseOf(folder)),
                delimiter = folder.separator?.toString() ?: "/",
                messageCount = runCatching { folder.messageCount }.getOrDefault(0),
                unreadCount = runCatching { folder.unreadMessageCount }.getOrDefault(0),
                uidValidity = uidValidity
            )

            return FolderSyncData(
                folder = folderInfo,
                headers = headers,
                prefetched = prefetched,
                fullResync = uidValidityChanged || (startUid <= 0 && request.lastUid > 0),
                highestUid = highestUid,
                removedUids = removedUids
            )
        } finally {
            runCatching { folder.close(false) }
        }
    }

    /**
     * Opens a folder for reading, re-resolving its name against a fresh LIST when SELECT fails.
     *
     * Several servers advertise a folder in LIST with one spelling and reject that exact string
     * in SELECT (Zoho echoes some folders with a different separator/case; other servers do the
     * same after a rename). Without this the folder stayed permanently empty — the sync recorded
     * a failure nobody looked at while the folder list kept showing the server's message count.
     */
    private fun openFolder(store: Store, path: String): IMAPFolder {
        val direct = store.getFolder(path) as? IMAPFolder
            ?: throw javax.mail.MessagingException("folder $path is not an IMAP folder")
        try {
            direct.open(Folder.READ_ONLY)
            return direct
        } catch (t: javax.mail.FolderNotFoundException) {
            DiagLog.w("Imap", "folder open failed, re-resolving path=$path", t)
        }

        val root = store.defaultFolder ?: store.getFolder("")
        val candidates = root.list("*").orEmpty()
        val leaf = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('.').lowercase()
        val match = candidates.firstOrNull { it.fullName.equals(path, ignoreCase = true) }
            ?: candidates.firstOrNull { it.name.equals(leaf, ignoreCase = true) }
            ?: throw javax.mail.FolderNotFoundException(direct, "服务器上找不到文件夹 $path")
        val resolved = match as? IMAPFolder
            ?: throw javax.mail.MessagingException("folder ${match.fullName} is not an IMAP folder")
        resolved.open(Folder.READ_ONLY)
        DiagLog.w("Imap", "folder path re-resolved: $path -> ${resolved.fullName}")
        return resolved
    }

    /**
     * Cached UIDs inside [known] that the server no longer has, restricted to a scan window.
     *
     * The probe is one `UID FETCH <set> (UID)` for the ~80 UIDs we actually hold. The span guard
     * stays: on a folder whose UIDs are sparse enough that the cached window covers more than
     * [DELETE_SCAN_SPAN] numbers, deletion detection is skipped and the rows simply age out —
     * changing that would start deleting local rows in folders the app has always left alone.
     *
     * Every candidate is then re-checked one by one with `getMessageByUID`. A batch that came
     * back short (server truncated the FETCH, a stub without a UID) would otherwise look like
     * "the user deleted everything elsewhere", and the caller deletes local rows on that basis —
     * which is how a folder could end up empty while the server still held its mail.
     */
    private fun detectRemoved(folder: IMAPFolder, known: List<Long>, highest: Long): List<Long> {
        val min = known.min()
        if (highest < min || highest - min > DELETE_SCAN_SPAN) return emptyList()
        // A UID *set* FETCH asks for exactly the rows we hold. The previous version asked for the
        // whole [min, highest] range and materialised a stub per message, so a 3000-mail folder
        // produced a multi-hundred-KB response on every sync — per folder, every 15 minutes.
        val existing = runCatching {
            (folder as UIDFolder).getMessagesByUID(known.distinct().toLongArray())
                .mapNotNull { msg -> runCatching { folder.getUID(msg) }.getOrNull() }
                .filter { it > 0 }
                .toHashSet()
        }.getOrNull() ?: return emptyList()

        val candidates = known.filter { it >= min && it !in existing }
        if (candidates.isEmpty()) return emptyList()
        // A large "deleted" set is far more likely a partial read than a real mass deletion.
        if (candidates.size > DELETE_MAX_CANDIDATES || candidates.size * 4 > known.size) {
            DiagLog.w(
                "Imap",
                "deletion scan looks unreliable (${candidates.size}/${known.size} missing) — skipped"
            )
            return emptyList()
        }
        return candidates.filter { uid ->
            runCatching { (folder as UIDFolder).getMessageByUID(uid) }.getOrNull() == null
        }
    }

    /** Server-side read/flag state for messages the user may have touched elsewhere. */
    suspend fun refreshFlags(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uids: List<Long>
    ): Map<Long, FlagState> = withContext(Dispatchers.IO) {
        if (uids.isEmpty()) return@withContext emptyMap()
        withFolder(cfg, email, credential, folderPath, Folder.READ_ONLY) { folder ->
            val msg = (folder as UIDFolder).getMessagesByUID(uids.distinct().toLongArray())
                .filterNotNull()
            val profile = FetchProfile().apply {
                add(FetchProfile.Item.FLAGS)
                add(UIDFolder.FetchProfileItem.UID)
            }
            runCatching { folder.fetch(msg.toTypedArray(), profile) }
            val wanted = uids.toHashSet()
            msg.mapNotNull { m ->
                val uid = runCatching { (folder as UIDFolder).getUID(m) }.getOrDefault(-1L)
                if (uid <= 0 || uid !in wanted) return@mapNotNull null
                uid to FlagState(
                    isRead = runCatching { m.isSet(Flags.Flag.SEEN) }.getOrDefault(false),
                    isFlagged = runCatching { m.isSet(Flags.Flag.FLAGGED) }.getOrDefault(false)
                )
            }.toMap()
        }
    }

    /**
     * Refreshes read/flag state for several folders over one connection.
     *
     * Incremental sync used to reconcile flags for the inbox only; a message read or starred on
     * another client stayed bold in every other folder forever.
     */
    suspend fun refreshFlagsMany(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        targets: Map<String, List<Long>>
    ): Map<String, Map<Long, FlagState>> = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) return@withContext emptyMap()
        withStore(cfg, email, credential) { store ->
            if (cfg.imapIdRequired) sendImapId(store)
            val out = mutableMapOf<String, Map<Long, FlagState>>()
            targets.forEach { (path, uids) ->
                if (uids.isEmpty()) return@forEach
                val folder = runCatching { store.getFolder(path) }.getOrNull() ?: return@forEach
                runCatching {
                    folder.open(Folder.READ_ONLY)
                    try {
                        // A UID *set* FETCH asks for exactly the rows we hold; the old
                        // [min, max] range materialised a stub for every UID in between.
                        val messages = (folder as UIDFolder)
                            .getMessagesByUID(uids.distinct().toLongArray())
                            .filterNotNull()
                        val profile = FetchProfile().apply {
                            add(FetchProfile.Item.FLAGS)
                            add(UIDFolder.FetchProfileItem.UID)
                        }
                        runCatching { folder.fetch(messages.toTypedArray(), profile) }
                        val wanted = uids.toHashSet()
                        out[path] = messages.mapNotNull { m ->
                            val uid = runCatching { folder.getUID(m) }.getOrDefault(-1L)
                            if (uid <= 0 || uid !in wanted) return@mapNotNull null
                            uid to FlagState(
                                isRead = runCatching { m.isSet(Flags.Flag.SEEN) }.getOrDefault(false),
                                isFlagged = runCatching { m.isSet(Flags.Flag.FLAGGED) }.getOrDefault(false)
                            )
                        }.toMap()
                    } finally {
                        runCatching { folder.close(false) }
                    }
                }.onFailure { DiagLog.w("Imap", "flag reconcile failed path=$path", it) }
            }
            out
        }
    }

    /** Creates [path] when it does not exist yet (archive / drafts on a bare account). */
    suspend fun ensureFolder(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        path: String
    ): Boolean = withContext(Dispatchers.IO) {
        withStore(cfg, email, credential) { store ->
            if (cfg.imapIdRequired) sendImapId(store)
            val folder = store.getFolder(path)
            if (folder.exists()) {
                true
            } else {
                folder.create(Folder.HOLDS_MESSAGES)
            }
        }
    }

    /**
     * APPENDs a message (a draft, in practice) and returns its UID when the server tells us.
     *
     * UIDPLUS is optional. When it is missing the last message in the folder is read back,
     * which is safe because the folder is open read-write and we just appended to it.
     */
    suspend fun appendMessage(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        message: javax.mail.internet.MimeMessage,
        asDraft: Boolean
    ): Long? = withContext(Dispatchers.IO) {
        withStore(cfg, email, credential) { store ->
            if (cfg.imapIdRequired) sendImapId(store)
            val folder = store.getFolder(folderPath) as? IMAPFolder
                ?: throw javax.mail.MessagingException("folder $folderPath is not an IMAP folder")
            if (!folder.exists()) folder.create(Folder.HOLDS_MESSAGES)
            folder.open(Folder.READ_WRITE)
            try {
                if (asDraft) runCatching { message.setFlag(Flags.Flag.DRAFT, true) }
                val appended = runCatching {
                    folder.appendUIDMessages(arrayOf<Message>(message))
                }.getOrNull()
                var uid = appended?.firstOrNull()?.uid ?: 0L
                if (uid <= 0L) {
                    val total = runCatching { folder.messageCount }.getOrDefault(0)
                    if (total > 0) {
                        uid = runCatching { folder.getUID(folder.getMessage(total)) }.getOrDefault(0L)
                    }
                }
                uid.takeIf { it > 0L }
            } finally {
                runCatching { folder.close(false) }
            }
        }
    }

    suspend fun loadMessage(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uid: Long,
        markSeen: Boolean
    ): LoadedMessage = withContext(Dispatchers.IO) {
        val mode = if (markSeen) Folder.READ_WRITE else Folder.READ_ONLY
        withReusableFolder(cfg, email, credential, folderPath, mode) { folder ->
            val msg = (folder as UIDFolder).getMessageByUID(uid)
                ?: throw java.io.FileNotFoundException("message uid=$uid no longer exists")
            if (markSeen) runCatching { msg.setFlag(Flags.Flag.SEEN, true) }
            val parsed = MessageBodyParser().parse(msg)
            LoadedMessage(parsed.text, parsed.html, parsed.attachments)
        }
    }

    suspend fun downloadAttachment(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uid: Long,
        partIndex: Int,
        target: File
    ): File = withContext(Dispatchers.IO) {
        withReusableFolder(cfg, email, credential, folderPath, Folder.READ_ONLY) { folder ->
            val msg = (folder as UIDFolder).getMessageByUID(uid)
                ?: throw java.io.FileNotFoundException("message uid=$uid no longer exists")
            val part = findLeafPart(msg, partIndex)
                ?: throw java.io.FileNotFoundException("attachment part $partIndex not found")
            target.parentFile?.mkdirs()
            part.inputStream.use { input ->
                target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            target
        }
    }

    suspend fun setSeen(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uid: Long,
        seen: Boolean
    ) = withContext(Dispatchers.IO) {
        // Shares the pooled session with reading, so marking \Seen does not cost another login.
        withReusableFolder(cfg, email, credential, folderPath, Folder.READ_WRITE) { folder ->
            (folder as UIDFolder).getMessageByUID(uid)?.setFlag(Flags.Flag.SEEN, seen)
            Unit
        }
    }

    suspend fun setFlagged(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uid: Long,
        flagged: Boolean
    ) = withContext(Dispatchers.IO) {
        withFolder(cfg, email, credential, folderPath, Folder.READ_WRITE) { folder ->
            (folder as UIDFolder).getMessageByUID(uid)?.setFlag(Flags.Flag.FLAGGED, flagged)
            Unit
        }
    }

    /**
     * Deletes one message **on the server**: flag it \Deleted, then EXPUNGE.
     *
     * The local row is dropped only after this returns. Doing it the other way round is what
     * makes "deleted" mail reappear: the remote UID is still there, so the next incremental
     * sync simply re-inserts it.
     *
     * `UID EXPUNGE` (RFC 4315) is preferred so other clients' pending deletions are left alone;
     * plain EXPUNGE is the fallback for servers without UIDPLUS.
     */
    suspend fun deleteMessage(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uid: Long
    ) = withContext(Dispatchers.IO) {
        withFolder(cfg, email, credential, folderPath, Folder.READ_WRITE) { folder ->
            val message = (folder as UIDFolder).getMessageByUID(uid)
                ?: throw java.io.FileNotFoundException("message uid=$uid no longer exists")
            message.setFlag(Flags.Flag.DELETED, true)
            val uidExpunged = runCatching { folder.expunge(arrayOf<Message>(message)) }.isSuccess
            if (!uidExpunged) folder.expunge()
            Unit
        }
    }

    /**
     * One connection, many flag updates.
     *
     * Batch actions from the list (select 20 mails → 标为已读) must not open 20 TLS sessions.
     * A single SELECT plus one `STORE` per message is what this does; servers coalesce it far
     * better than the client can.
     */
    suspend fun setSeenMany(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uids: List<Long>,
        seen: Boolean
    ) = withContext(Dispatchers.IO) {
        if (uids.isEmpty()) return@withContext
        withFolder(cfg, email, credential, folderPath, Folder.READ_WRITE) { folder ->
            uids.chunked(FLAG_BATCH).forEach { chunk ->
                val messages = (folder as UIDFolder).getMessagesByUID(chunk.toLongArray())
                    .filterNotNull()
                if (messages.isNotEmpty()) {
                    folder.setFlags(messages.toTypedArray(), Flags(Flags.Flag.SEEN), seen)
                }
            }
            Unit
        }
    }

    /** One connection, many deletions: flag every message `\Deleted`, then EXPUNGE once. */
    suspend fun deleteMessages(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        folderPath: String,
        uids: List<Long>
    ) = withContext(Dispatchers.IO) {
        if (uids.isEmpty()) return@withContext
        withFolder(cfg, email, credential, folderPath, Folder.READ_WRITE) { folder ->
            val messages = (folder as UIDFolder).getMessagesByUID(uids.toLongArray()).filterNotNull()
            if (messages.isEmpty()) return@withFolder
            val array = messages.toTypedArray()
            folder.setFlags(array, Flags(Flags.Flag.DELETED), true)
            val uidExpunged = runCatching { folder.expunge(array) }.isSuccess
            if (!uidExpunged) folder.expunge()
            Unit
        }
    }

    /**
     * Moves messages between two folders of the **same** account.
     *
     * Deliberately `UID COPY` + `\Deleted` + `EXPUNGE` instead of the RFC 6851 `MOVE` command:
     * this JavaMail build sends `UID MOVE` without checking the server's capability list, and
     * plenty of IMAP servers still answer it with `BAD`. Copy-then-expunge is the fallback every
     * client uses and works everywhere. The only residual risk is a duplicate in the target if
     * EXPUNGE fails after a successful COPY — the source message is then kept as well, so nothing
     * is silently lost.
     */
    suspend fun moveMessages(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        fromPath: String,
        toPath: String,
        uids: List<Long>
    ) = withContext(Dispatchers.IO) {
        if (uids.isEmpty() || fromPath == toPath) return@withContext
        withStore(cfg, email, credential) { store ->
            if (cfg.imapIdRequired) sendImapId(store)
            val source = store.getFolder(fromPath) as? IMAPFolder
                ?: throw javax.mail.MessagingException("folder $fromPath is not an IMAP folder")
            val target = store.getFolder(toPath)
            if (target == null || target.fullName.isBlank()) {
                throw javax.mail.FolderNotFoundException(target, "目标文件夹 $toPath 不存在")
            }
            source.open(Folder.READ_WRITE)
            try {
                val messages = (source as UIDFolder).getMessagesByUID(uids.toLongArray())
                    .filterNotNull()
                if (messages.isEmpty()) return@withStore
                val array = messages.toTypedArray()
                source.copyMessages(array, target)
                source.setFlags(array, Flags(Flags.Flag.DELETED), true)
                val uidExpunged = runCatching { source.expunge(array) }.isSuccess
                if (!uidExpunged) source.expunge()
            } finally {
                runCatching { source.close(false) }
            }
        }
    }

    // ---------------------------------------------------------------- session reuse

    private data class SessionKey(
        val host: String,
        val port: Int,
        val email: String,
        val oauth: Boolean,
        val credentialHash: Int
    )

    private class CachedSession(val store: Store) {
        var lastUsedAt: Long = System.currentTimeMillis()
        var idSent: Boolean = false
    }

    /**
     * One authenticated session per account, kept warm for [SESSION_IDLE_MS].
     *
     * Guarded by a single mutex: JavaMail's Store is not thread-safe, and interactive reads are
     * one-at-a-time anyway. A transport failure closes the session and retries once on a brand
     * new connection, which is what turns an occasional "Software caused connection abort" into
     * a silent success instead of an error banner.
     */
    private val sessionLock = Mutex()
    private val sessions = LinkedHashMap<SessionKey, CachedSession>()

    /** Drops every warm session — call when credentials change or an account is removed. */
    suspend fun closeSessions() = sessionLock.withLock {
        sessions.values.forEach { runCatching { it.store.close() } }
        sessions.clear()
    }

    private fun sessionKeyOf(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential
    ) = SessionKey(
        host = cfg.imapHost,
        port = cfg.imapPort,
        email = email.lowercase(),
        oauth = credential.isOAuth,
        credentialHash = credential.loginSecret.hashCode()
    )

    private suspend fun <T> withReusableFolder(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        path: String,
        mode: Int,
        block: (com.sun.mail.imap.IMAPFolder) -> T
    ): T = sessionLock.withLock {
        val key = sessionKeyOf(cfg, email, credential)
        var lastError: Throwable? = null

        for (attempt in 0..1) {
            try {
                val session = obtainSession(key, cfg, email, credential)
                val result = withFolderOn(session, cfg, path, mode, block)
                session.lastUsedAt = System.currentTimeMillis()
                return@withLock result
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                // A dead socket is worth one silent retry; a "message not found" is not, and the
                // warm session stays usable in that case.
                if (!isTransportFailure(t)) throw t
                lastError = t
                dropKey(key)
                if (attempt == 1) throw t
                DiagLog.w("Imap", "session dropped, reconnecting once", t)
            }
        }
        throw lastError ?: IllegalStateException("IMAP 会话重试失败")
    }

    private fun <T> withFolderOn(
        session: CachedSession,
        cfg: MailServerConfig,
        path: String,
        mode: Int,
        block: (com.sun.mail.imap.IMAPFolder) -> T
    ): T {
        val store = session.store
        if (cfg.imapIdRequired && !session.idSent) {
            sendImapId(store)
            session.idSent = true
        }
        val folder = store.getFolder(path) as? com.sun.mail.imap.IMAPFolder
            ?: throw javax.mail.MessagingException("folder $path is not an IMAP folder")
        folder.open(mode)
        try {
            return block(folder)
        } finally {
            runCatching { folder.close(false) }
        }
    }

    /** Returns a live session, either the warm one or a fresh login. */
    private fun obtainSession(
        key: SessionKey,
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential
    ): CachedSession {
        val warm = sessions[key]
        if (warm != null) {
            val idleFor = System.currentTimeMillis() - warm.lastUsedAt
            if (idleFor <= SESSION_IDLE_MS && runCatching { warm.store.isConnected }.getOrDefault(false)) {
                return warm
            }
            drop(key, warm)
        }
        val store = Session.getInstance(buildProperties(cfg, credential.isOAuth))
            .apply { debug = false }
            .getStore("imap")
        try {
            store.connect(cfg.imapHost, cfg.imapPort, email, credential.loginSecret)
        } catch (t: Throwable) {
            runCatching { store.close() }
            throw t
        }
        val session = CachedSession(store)
        sessions[key] = session
        trimSessions()
        return session
    }

    private fun drop(key: SessionKey, session: CachedSession) {
        if (sessions[key] === session) sessions.remove(key)
        runCatching { session.store.close() }
    }

    /** Forgets whatever is cached for [key]; used when an operation proves the socket is dead. */
    private fun dropKey(key: SessionKey) {
        val session = sessions.remove(key) ?: return
        runCatching { session.store.close() }
    }

    /** Keeps at most [MAX_SESSIONS] warm sockets; the least recently used one goes first. */
    private fun trimSessions() {
        while (sessions.size > MAX_SESSIONS) {
            val oldest = sessions.entries.minByOrNull { it.value.lastUsedAt } ?: return
            sessions.remove(oldest.key)
            runCatching { oldest.value.store.close() }
        }
    }

    private fun isTransportFailure(t: Throwable): Boolean {
        val text = generateSequence(t) { it.cause }
            .take(6)
            .joinToString(" ") { "${it.javaClass.name} ${it.message.orEmpty()}" }
            .lowercase()
        return text.contains("connection abort") ||
            text.contains("connection reset") ||
            text.contains("broken pipe") ||
            text.contains("socket closed") ||
            text.contains("socket is closed") ||
            text.contains("connection closed") ||
            text.contains("unexpected end of file") ||
            text.contains("java.io.eofexception") ||
            text.contains("java.net.socketexception") ||
            text.contains("java.net.sockettimeoutexception") ||
            // JavaMail wraps a dead socket in these even when the cause chain is thin.
            text.contains("folderclosedexception") ||
            text.contains("storeclosedexception") ||
            text.contains("folder is not open") ||
            text.contains("folder closed") ||
            text.contains("not connected") ||
            (text.contains("messagingexception") && text.contains("connection"))
    }

    // ---------------------------------------------------------------- plumbing

    private fun <T> withStore(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        block: (Store) -> T
    ): T {
        val session = Session.getInstance(buildProperties(cfg, credential.isOAuth)).apply { debug = false }
        val store = session.getStore("imap")
        try {
            store.connect(cfg.imapHost, cfg.imapPort, email, credential.loginSecret)
            return block(store)
        } finally {
            runCatching { if (store.isConnected) store.close() }
        }
    }

    private fun <T> withFolder(
        cfg: MailServerConfig,
        email: String,
        credential: MailCredential,
        path: String,
        mode: Int,
        block: (com.sun.mail.imap.IMAPFolder) -> T
    ): T = withStore(cfg, email, credential) { store ->
        if (cfg.imapIdRequired) sendImapId(store)
        val folder = store.getFolder(path) as? com.sun.mail.imap.IMAPFolder
            ?: throw javax.mail.MessagingException("folder $path is not an IMAP folder")
        folder.open(mode)
        try {
            block(folder)
        } finally {
            runCatching { folder.close(false) }
        }
    }

    private fun buildProperties(cfg: MailServerConfig, oauth: Boolean): Properties = Properties().apply {
        put("mail.transport.protocol", "smtp")

        put("mail.imap.connectiontimeout", "20000")
        put("mail.imap.timeout", "45000")
        put("mail.imap.writetimeout", "45000")
        put("mail.imap.fetchsize", "1048576")
        put("mail.imap.partialfetch", "true")
        put("mail.imap.peek", "true")
        put("mail.imap.ssl.checkserveridentity", "true")
        when (cfg.imapSecurity) {
            TransportSecurity.SSL -> put("mail.imap.ssl.enable", "true")
            TransportSecurity.STARTTLS -> {
                put("mail.imap.starttls.enable", "true")
                put("mail.imap.starttls.required", "true")
            }
            TransportSecurity.NONE -> put("mail.imap.ssl.enable", "false")
        }

        put("mail.smtp.connectiontimeout", "20000")
        put("mail.smtp.timeout", "45000")
        put("mail.smtp.writetimeout", "45000")
        put("mail.smtp.ssl.checkserveridentity", "true")
        when (cfg.smtpSecurity) {
            TransportSecurity.SSL -> put("mail.smtp.ssl.enable", "true")
            TransportSecurity.STARTTLS -> {
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.starttls.required", "true")
            }
            TransportSecurity.NONE -> put("mail.smtp.ssl.enable", "false")
        }

        if (oauth) {
            // Office 365 / Outlook.com only accept XOAUTH2 for IMAP; leaving LOGIN or PLAIN
            // enabled makes some servers answer "AUTHENTICATE failed" instead of trying SASL.
            put("mail.imap.auth.mechanisms", "XOAUTH2")
            put("mail.imap.auth.login.disable", "true")
            put("mail.imap.auth.plain.disable", "true")
            put("mail.smtp.auth.mechanisms", "XOAUTH2")
            put("mail.smtp.auth.login.disable", "true")
            put("mail.smtp.auth.plain.disable", "true")
        }
    }

    /**
     * 网易 requires the IMAP ID extension before SELECT. JavaMail has no public API for it, so
     * we run the raw command through the folder's protocol channel. Reflective lookup keeps the
     * build independent of a specific JavaMail patch level.
     */
    private fun sendImapId(store: Store) {
        runCatching {
            val folder = store.getFolder("INBOX") as? com.sun.mail.imap.IMAPFolder ?: return
            val payload = "ID (\"name\" \"Youji\" \"version\" \"1.0.0\" \"vendor\" \"Youji\")"
            folder.doCommand { protocol ->
                val target = protocol as? com.sun.mail.iap.Protocol
                if (target != null) {
                    val method = target.javaClass.methods.firstOrNull {
                        (it.name == "simpleCommand" || it.name == "command") &&
                            it.parameterTypes.size == 1 &&
                            it.parameterTypes[0] == String::class.java
                    }
                    method?.invoke(target, payload)
                }
                null
            }
        }.onFailure { DiagLog.w("Imap", "IMAP ID command failed", it) }
    }

    private fun findLeafPart(part: javax.mail.Part, wanted: Int): javax.mail.Part? {
        var cursor = 0
        var guard = 0
        var found: javax.mail.Part? = null

        // Mirrors MessageBodyParser.walk exactly (same depth/guard limits, same slot numbering,
        // same recursion into message/rfc822) so a partIndex parsed on one side resolves to the
        // same leaf on the other.
        fun walk(p: javax.mail.Part, depth: Int) {
            if (found != null || depth > 12 || guard++ > 400) return
            // Decide by header only — reading `content` on a leaf would stream the attachment.
            if (p.isMimeType("multipart/*")) {
                val multipart = runCatching { p.content as? Multipart }.getOrNull()
                if (multipart != null) {
                    for (i in 0 until multipart.count) walk(multipart.getBodyPart(i), depth + 1)
                    return
                }
            }
            if (p.isMimeType("message/rfc822")) {
                val nested = runCatching { p.content as? javax.mail.Message }.getOrNull()
                if (nested != null) {
                    walk(nested, depth + 1)
                    return
                }
                // Parser consumed a slot for the unreadable nested message and returned.
            }
            if (cursor == wanted) {
                found = p
            }
            cursor++
        }
        walk(part, 0)
        return found
    }

    private fun decode(address: Address): String? =
        if (address is InternetAddress) decodeText(address.personal) else null

    private fun formatAddress(address: Address): String =
        (address as? InternetAddress)?.address ?: address.toString()

    private fun normalizeMessageId(value: String?): String? =
        value?.trim()?.trim('<', '>')?.takeIf { it.isNotEmpty() }

    private fun roleOrder(role: String): Int = when (role) {
        "INBOX" -> 0; "SENT" -> 1; "DRAFTS" -> 2; "ARCHIVE" -> 3; "SPAM" -> 4; "TRASH" -> 5; else -> 6
    }

    companion object {
        /** UIDs per STORE command — keeps the command line well inside server limits. */
        private const val FLAG_BATCH = 200

        /** A warm session older than this is closed instead of reused; mobile NAT kills them anyway. */
        private const val SESSION_IDLE_MS = 90_000L

        /** Upper bound on warm sockets, so many accounts cannot exhaust server connection quotas. */
        private const val MAX_SESSIONS = 3

        /** One reconnect per batch: enough to survive a radio hiccup, not a retry storm. */
        private const val MAX_SYNC_CONNECTIONS = 2

        /**
         * Widest UID range we will scan for server-side deletions. A gap larger than this means
         * the folder is huge or the UID space is sparse; scanning it would cost more than the
         * stale rows it cleans up.
         */
        private const val DELETE_SCAN_SPAN = 5_000L

        /**
         * Most local rows one sync may declare "deleted on the server". Beyond this the scan is
         * treated as a partial read and skipped — wrongly deleting a folder's cache is much worse
         * than keeping a stale row for a while.
         */
        private const val DELETE_MAX_CANDIDATES = 20

        internal fun decodeText(value: String?): String? {
            if (value == null) return null
            return runCatching { MimeUtility.decodeText(value) }.getOrDefault(value)
        }
    }
}
