package com.mailhub.app.data.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One configured mailbox. Credentials are deliberately NOT stored here — they live in
 * [com.mailhub.app.data.secure.SecureStore] behind an Android-Keystore-backed AES-GCM key,
 * so a database dump alone never yields a usable password or refresh token.
 */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    /** [com.mailhub.app.mail.AccountType] name */
    val type: String,
    val displayName: String,
    val email: String,
    val userName: String,

    val imapHost: String,
    val imapPort: Int,
    /** SSL | STARTTLS | NONE */
    val imapSecurity: String,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: String,

    /** OAUTH2_DEVICE_CODE | APP_PASSWORD | PASSWORD */
    val authKind: String,
    val imapIdRequired: Boolean = false,

    /** Included in the unified inbox. Users can park an account without deleting it. */
    val isEnabled: Boolean = true,
    val colorSeed: Int,
    val sortOrder: Int = 0,

    val signature: String = "",

    /** Last successful full sync; drives the "上次同步" label in account settings. */
    val lastSyncAt: Long? = null,
    val lastSyncError: String? = null,
    val lastSyncErrorAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class AccountCounters(
    val accountId: String,
    val unreadInbox: Int
)
