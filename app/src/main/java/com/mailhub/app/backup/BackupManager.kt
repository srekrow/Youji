package com.mailhub.app.backup

import androidx.room.withTransaction
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.core.DiagLog
import com.mailhub.app.data.db.AppDatabase
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.ContactEntity
import com.mailhub.app.data.entity.GroupAccountCrossRef
import com.mailhub.app.data.entity.GroupEntity
import com.mailhub.app.data.prefs.SettingsStore
import com.mailhub.app.data.secure.SecureStore
import com.mailhub.app.mail.translate.TranslationEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/**
 * Exports/imports the app configuration over WebDAV.
 *
 * What is backed up: accounts (server settings, provider type, signature), groups and their
 * membership, and the app preferences. Message bodies are *not* backed up — mail lives on the
 * server, and copying it into a WebDAV folder would be both huge and a privacy hazard.
 */
class BackupManager(
    private val db: AppDatabase,
    private val secure: SecureStore,
    private val settingsStore: SettingsStore,
    private val http: OkHttpClient,
    private val appVersion: String
) {
    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun client(url: String, user: String, password: String) = WebDavClient(url, user, password, http)

    suspend fun testConnection(url: String, user: String, password: String): AppResult<String> {
        if (url.isBlank()) {
            return AppResult.Err(AppError("请填写地址", "WebDAV 地址不能为空。", "例如 https://dav.jianguoyun.com/dav/"))
        }
        return client(url, user, password).testConnection()
    }

    suspend fun backup(
        url: String,
        user: String,
        password: String,
        directory: String,
        passphrase: String,
        includeCredentials: Boolean
    ): AppResult<BackupResult> = withContext(Dispatchers.IO) {
        val client = client(url, user, password)
        val dir = directory.trim('/').ifBlank { "mailhub" }

        client.ensureDirectory(dir) // non-fatal if it exists
        val payload = buildPayload(includeCredentials)
        val bytes = json.encodeToString(BackupPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
        val encrypted = BackupCrypto.encrypt(bytes, passphrase.toCharArray())

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "mailhub-backup-$stamp.mhbk"

        when (val uploaded = client.upload("$dir/$fileName", encrypted)) {
            is AppResult.Err -> uploaded
            is AppResult.Ok -> {
                settingsStore.setLastBackupAt(System.currentTimeMillis())
                DiagLog.d(
                    "Backup",
                    "exported ${payload.accounts.size} accounts, ${payload.contacts.size} contacts, " +
                        "${encrypted.size} bytes"
                )
                AppResult.Ok(
                    BackupResult(
                        fileName = fileName,
                        bytes = encrypted.size,
                        accountCount = payload.accounts.size,
                        contactCount = payload.contacts.size,
                        folderCount = payload.folders.size
                    )
                )
            }
        }
    }

    suspend fun listBackups(
        url: String,
        user: String,
        password: String,
        directory: String
    ): AppResult<List<RemoteEntry>> {
        val dir = directory.trim('/').ifBlank { "mailhub" }
        return when (val listed = client(url, user, password).list(dir)) {
            is AppResult.Ok -> AppResult.Ok(
                listed.value
                    .filter { !it.isDirectory && it.name.endsWith(".mhbk") }
                    .sortedByDescending { it.name }
            )
            is AppResult.Err -> listed
        }
    }

    suspend fun restore(
        url: String,
        user: String,
        password: String,
        entry: RemoteEntry,
        passphrase: String
    ): AppResult<RestoreSummary> = withContext(Dispatchers.IO) {
        val blob = when (val downloaded = client(url, user, password).download(entry.path)) {
            is AppResult.Ok -> downloaded.value
            is AppResult.Err -> return@withContext downloaded
        }
        val plain = BackupCrypto.decrypt(blob, passphrase.toCharArray())
            ?: return@withContext AppResult.Err(
                AppError(
                    "无法解密备份",
                    "口令不正确，或文件已损坏。",
                    "备份使用导出时设置的口令加密，请重试。",
                    retryable = true
                )
            )
        val payload = runCatching {
            json.decodeFromString(BackupPayload.serializer(), plain.toString(Charsets.UTF_8))
        }.getOrElse {
            return@withContext AppResult.Err(
                AppError("备份格式不兼容", "无法解析备份内容。", "请确认该文件由「邮集」导出。", retryable = false)
            )
        }

        applyPayload(payload)
    }

    private suspend fun buildPayload(includeCredentials: Boolean): BackupPayload {
        val prefs = settingsStore.settings.first()
        val accounts = db.accountDao().getAll()
        val groups = db.groupDao().getAll()
        val links = db.groupDao().getAllLinks()
        val contacts = db.contactDao().getAll()
        val emailById = accounts.associate { it.id to it.email }

        // Only the opt-outs are stored: "subscribed" is the default, so backing up every folder
        // of every account would bloat the file with rows that restore to nothing.
        val unsubscribed = db.folderDao().unsubscribed().map { folder ->
            BackupFolderSubscription(
                accountId = folder.accountId,
                accountEmail = emailById[folder.accountId].orEmpty(),
                path = folder.path,
                subscribed = false
            )
        }

        val secrets = if (includeCredentials) {
            val map = accounts.mapNotNull { account ->
                val key = if (account.authKind == "OAUTH2_DEVICE_CODE") {
                    SecureStore.accountTokenKey(account.id)
                } else {
                    SecureStore.accountSecretKey(account.id)
                }
                secure.get(key)?.let { account.id to it }
            }.toMap().toMutableMap()
            // The translation key is a credential too, so it follows the same checkbox
            // instead of sitting in plain preferences.
            secure.get(SecureStore.TRANSLATOR_DEEPL_KEY)?.let { map[DEEPL_SECRET_ID] = it }
            map
        } else {
            emptyMap()
        }

        return BackupPayload(
            createdAt = System.currentTimeMillis(),
            appVersion = appVersion,
            settings = BackupSettings(
                themeMode = prefs.themeMode,
                autoSync = prefs.autoSync,
                syncIntervalMinutes = prefs.syncIntervalMinutes,
                syncWindowDays = prefs.syncWindowDays,
                syncMessageLimit = prefs.syncMessageLimit,
                compactList = prefs.compactList,
                blockRemoteImages = prefs.blockRemoteImages,
                markReadOnOpen = prefs.markReadOnOpen,
                wifiOnly = prefs.wifiOnly,
                showAccountBadges = prefs.showAccountBadges,
                bodyCacheDays = prefs.bodyCacheDays,
                msClientId = prefs.msClientId,
                translatorTarget = prefs.translatorTarget,
                translatorEngine = prefs.translatorEngine,
                translatorDeepLEndpoint = prefs.translatorDeepLEndpoint
            ),
            accounts = accounts.map { it.toBackup() },
            groups = groups.map { BackupGroup(it.id, it.name, it.colorSeed, it.sortOrder) },
            links = links.map { BackupLink(it.groupId, it.accountId) },
            contacts = contacts.map {
                BackupContact(
                    email = it.email,
                    name = it.name,
                    useCount = it.useCount,
                    lastUsedAt = it.lastUsedAt,
                    source = it.source
                )
            },
            folders = unsubscribed,
            includeSecrets = includeCredentials && secrets.isNotEmpty(),
            secrets = secrets
        )
    }

    private suspend fun applyPayload(payload: BackupPayload): AppResult<RestoreSummary> {
        val existingAccounts = db.accountDao().getAll()
        val existingEmails = existingAccounts.map { it.email.lowercase() }.toSet()
        var added = 0
        var skipped = 0
        var credentials = 0

        payload.accounts.forEach { backup ->
            if (backup.email.lowercase() in existingEmails) {
                skipped++
                return@forEach
            }
            // Keep the original id when free so group links and secrets still line up.
            val id = backup.id.ifBlank { UUID.randomUUID().toString() }
            db.accountDao().upsert(
                AccountEntity(
                    id = id,
                    type = backup.type,
                    displayName = backup.displayName,
                    email = backup.email,
                    userName = backup.userName,
                    imapHost = backup.imapHost,
                    imapPort = backup.imapPort,
                    imapSecurity = backup.imapSecurity,
                    smtpHost = backup.smtpHost,
                    smtpPort = backup.smtpPort,
                    smtpSecurity = backup.smtpSecurity,
                    authKind = backup.authKind,
                    imapIdRequired = backup.imapIdRequired,
                    colorSeed = backup.colorSeed,
                    signature = backup.signature,
                    isEnabled = backup.isEnabled
                )
            )
            payload.secrets[backup.id]?.let { secret ->
                val key = if (backup.authKind == "OAUTH2_DEVICE_CODE") {
                    SecureStore.accountTokenKey(id)
                } else {
                    SecureStore.accountSecretKey(id)
                }
                secure.put(key, secret)
                credentials++
            }
            added++
        }

        val existingGroups = db.groupDao().getAll()
        var groupsAdded = 0
        payload.groups.forEach { group ->
            val match = existingGroups.firstOrNull { it.name == group.name }
            if (match == null) {
                db.groupDao().upsert(
                    GroupEntity(
                        id = group.id.ifBlank { UUID.randomUUID().toString() },
                        name = group.name,
                        colorSeed = group.colorSeed,
                        sortOrder = group.sortOrder
                    )
                )
                groupsAdded++
            }
        }

        val validGroups = db.groupDao().getAll().map { it.id }.toSet()
        val validAccounts = db.accountDao().getAll().map { it.id }.toSet()
        val refs = payload.links
            .filter { it.groupId in validGroups && it.accountId in validAccounts }
            .map { GroupAccountCrossRef(it.groupId, it.accountId) }
        if (refs.isNotEmpty()) db.groupDao().insertMembers(refs)

        // Optional DeepL key. An old backup may still carry an Azure key under the previous id —
        // restoring that into the DeepL slot would only produce a 403 later, so it is ignored.
        payload.secrets[DEEPL_SECRET_ID]?.takeIf { it.isNotBlank() }?.let {
            secure.put(SecureStore.TRANSLATOR_DEEPL_KEY, it)
            credentials++
        }

        payload.settings.let { s ->
            settingsStore.setThemeMode(s.themeMode)
            settingsStore.setAutoSync(s.autoSync)
            settingsStore.setSyncInterval(s.syncIntervalMinutes)
            settingsStore.setSyncWindow(s.syncWindowDays)
            settingsStore.setSyncLimit(s.syncMessageLimit)
            settingsStore.setCompactList(s.compactList)
            settingsStore.setBlockRemoteImages(s.blockRemoteImages)
            settingsStore.setMarkReadOnOpen(s.markReadOnOpen)
            settingsStore.setWifiOnly(s.wifiOnly)
            settingsStore.setShowBadges(s.showAccountBadges)
            settingsStore.setBodyCacheDays(s.bodyCacheDays)
            if (s.msClientId.isNotBlank()) settingsStore.setMsClientId(s.msClientId)
            if (s.translatorTarget.isNotBlank()) settingsStore.setTranslatorTarget(s.translatorTarget)
            settingsStore.setTranslatorEngine(TranslationEngine.fromId(s.translatorEngine).id)
            settingsStore.setTranslatorDeepLEndpoint(s.translatorDeepLEndpoint)
        }

        // Address book: merged by address (the unique index enforces it). Existing rows keep
        // their own names and counters — a restore must never undo edits made since the backup.
        val contactsAdded = if (payload.contacts.isEmpty()) 0 else {
            val now = System.currentTimeMillis()
            val rows = payload.contacts
                .filter { it.email.contains('@') }
                .distinctBy { it.email.lowercase() }
                .map {
                    ContactEntity(
                        id = UUID.randomUUID().toString(),
                        name = it.name?.takeIf { name -> name.isNotBlank() },
                        email = it.email.trim(),
                        emailLower = it.email.trim().lowercase(),
                        useCount = it.useCount.coerceAtLeast(1),
                        lastUsedAt = it.lastUsedAt.takeIf { at -> at > 0 } ?: now,
                        source = it.source.ifBlank { "manual" },
                        createdAt = now
                    )
                }
            db.withTransaction {
                rows.chunked(200).sumOf { chunk -> db.contactDao().insertIgnoreAll(chunk).count { it > 0 } }
            }
        }

        // Sync scope: re-apply the opt-outs. Folders only exist after a sync, so missing rows are
        // skipped silently — the setting simply has nothing to attach to yet.
        var foldersApplied = 0
        if (payload.folders.isNotEmpty()) {
            val accountsById = db.accountDao().getAll().associateBy { it.id }
            val accountsByEmail = db.accountDao().getAll().associateBy { it.email.lowercase() }
            payload.folders.forEach { entry ->
                val account = accountsById[entry.accountId]
                    ?: accountsByEmail[entry.accountEmail.lowercase()]
                    ?: return@forEach
                val exists = db.folderDao().get(account.id, entry.path) != null
                if (exists) {
                    db.folderDao().setSubscribed(account.id, entry.path, entry.subscribed)
                    foldersApplied++
                }
            }
        }

        settingsStore.setLastRestoreAt(System.currentTimeMillis())

        DiagLog.d(
            "Backup",
            "restored accounts=$added skipped=$skipped groups=$groupsAdded " +
                "contacts=$contactsAdded folders=$foldersApplied"
        )
        return AppResult.Ok(
            RestoreSummary(
                accountsAdded = added,
                accountsSkipped = skipped,
                groupsAdded = groupsAdded,
                credentialsRestored = credentials,
                contactsAdded = contactsAdded,
                foldersApplied = foldersApplied
            )
        )
    }

    private fun AccountEntity.toBackup() = BackupAccount(
        id = id,
        type = type,
        displayName = displayName,
        email = email,
        userName = userName,
        imapHost = imapHost,
        imapPort = imapPort,
        imapSecurity = imapSecurity,
        smtpHost = smtpHost,
        smtpPort = smtpPort,
        smtpSecurity = smtpSecurity,
        authKind = authKind,
        imapIdRequired = imapIdRequired,
        colorSeed = colorSeed,
        signature = signature,
        isEnabled = isEnabled
    )

    companion object {
        /** Pseudo account id under which the DeepL key travels inside `secrets`. */
        private const val DEEPL_SECRET_ID = "settings:deeplKey"
    }
}
