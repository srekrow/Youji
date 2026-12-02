package com.mailhub.app.backup

import kotlinx.serialization.Serializable

/**
 * Backup schema. Versioned so a future app build can migrate old files instead of refusing them.
 *
 * Credentials are optional: the whole payload is encrypted with a user passphrase, so including
 * them only raises the value of the backup file, never its portability.
 */
@Serializable
data class BackupPayload(
    val schema: Int = 3,
    val createdAt: Long = System.currentTimeMillis(),
    val appVersion: String = "",
    val settings: BackupSettings = BackupSettings(),
    val accounts: List<BackupAccount> = emptyList(),
    val groups: List<BackupGroup> = emptyList(),
    val links: List<BackupLink> = emptyList(),
    /** Local address book — part of "how this app is set up", not part of the mail. */
    val contacts: List<BackupContact> = emptyList(),
    /** Per-account folders the user turned *off* for automatic sync. */
    val folders: List<BackupFolderSubscription> = emptyList(),
    val includeSecrets: Boolean = false,
    val secrets: Map<String, String> = emptyMap()
)

@Serializable
data class BackupSettings(
    val themeMode: String = "system",
    val autoSync: Boolean = true,
    val syncIntervalMinutes: Int = 15,
    val syncWindowDays: Int = 30,
    val syncMessageLimit: Int = 200,
    val compactList: Boolean = false,
    val blockRemoteImages: Boolean = true,
    val markReadOnOpen: Boolean = true,
    // Added in schema 2 — defaults keep older backups restorable.
    val wifiOnly: Boolean = false,
    val showAccountBadges: Boolean = true,
    val bodyCacheDays: Int = 30,
    val msClientId: String = "",
    val translatorTarget: String = "zh-Hans",
    // Added in schema 3 — the Azure-era region/endpoint fields are gone; unknown keys in old
    // backups are ignored by the deserializer.
    val translatorEngine: String = "microsoft_free",
    val translatorDeepLEndpoint: String = ""
)

@Serializable
data class BackupContact(
    val email: String,
    val name: String? = null,
    val useCount: Int = 1,
    val lastUsedAt: Long = 0L,
    val source: String = "manual"
)

@Serializable
data class BackupFolderSubscription(
    val accountId: String,
    /** Fallback matcher: ids change when an account is recreated on another device. */
    val accountEmail: String = "",
    val path: String,
    val subscribed: Boolean = false
)

@Serializable
data class BackupAccount(
    val id: String,
    val type: String,
    val displayName: String,
    val email: String,
    val userName: String,
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: String,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: String,
    val authKind: String,
    val imapIdRequired: Boolean,
    val colorSeed: Int,
    val signature: String,
    val isEnabled: Boolean
)

@Serializable
data class BackupGroup(
    val id: String,
    val name: String,
    val colorSeed: Int,
    val sortOrder: Int
)

@Serializable
data class BackupLink(val groupId: String, val accountId: String)

data class BackupResult(
    val fileName: String,
    val bytes: Int,
    val accountCount: Int,
    val contactCount: Int = 0,
    val folderCount: Int = 0
)

data class RestoreSummary(
    val accountsAdded: Int,
    val accountsSkipped: Int,
    val groupsAdded: Int,
    val credentialsRestored: Int,
    val contactsAdded: Int = 0,
    val foldersApplied: Int = 0
)
