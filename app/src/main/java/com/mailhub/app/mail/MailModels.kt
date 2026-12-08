package com.mailhub.app.mail

/** Server endpoints for one account, decoupled from the persisted entity. */
data class MailServerConfig(
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: TransportSecurity,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: TransportSecurity,
    val imapIdRequired: Boolean = false
)

/**
 * What we hand to JavaMail.
 *
 * OAuth access tokens are short-lived and never persisted in plain text — they are resolved
 * on demand by [com.mailhub.app.mail.oauth.MicrosoftAuth].
 */
sealed class MailCredential {
    abstract val loginSecret: String

    data class Password(val secret: String) : MailCredential() {
        override val loginSecret: String get() = secret
    }

    data class OAuth(val accessToken: String) : MailCredential() {
        override val loginSecret: String get() = accessToken
    }

    val isOAuth: Boolean get() = this is OAuth
}

data class RemoteFolder(
    val path: String,
    val displayName: String,
    val role: String,
    val delimiter: String,
    val messageCount: Int,
    val unreadCount: Int,
    val uidValidity: Long
)

data class RemoteHeader(
    val uid: Long,
    val messageId: String?,
    val inReplyTo: String?,
    val fromName: String?,
    val fromAddress: String?,
    val to: String?,
    val cc: String?,
    val subject: String?,
    val sentAt: Long,
    val size: Long,
    val isRead: Boolean,
    val isFlagged: Boolean,
    val isAnswered: Boolean,
    val hasAttachments: Boolean
)

data class ParsedAttachment(
    val partIndex: Int,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val contentId: String?,
    val isInline: Boolean
)

data class LoadedMessage(
    val textBody: String?,
    val htmlBody: String?,
    val attachments: List<ParsedAttachment>
)

data class FolderSyncData(
    val folder: RemoteFolder,
    val headers: List<RemoteHeader>,
    val prefetched: Map<Long, LoadedMessage>,
    val fullResync: Boolean,
    val highestUid: Long,
    /**
     * UIDs that were cached locally but no longer exist on the server (deleted or moved from
     * another client). Only populated for incremental syncs, where the check is cheap.
     */
    val removedUids: List<Long> = emptyList()
)

/** One folder to refresh inside a batch sync. */
data class FolderSyncRequest(
    val path: String,
    val lastUid: Long,
    val savedUidValidity: Long,
    val limit: Int,
    val windowDays: Int,
    val prefetchBodies: Int,
    /** UIDs already cached locally — the reference set for detecting server-side deletions. */
    val knownUids: List<Long> = emptyList(),
    /**
     * Local UIDs whose body is already on disk.
     *
     * Body prefetch used to re-download and re-parse the newest N messages on every sync, even
     * when nothing had arrived. The list lets the fetcher fill gaps only; the resulting cache
     * state is identical (every one of the newest N still ends up with a body).
     */
    val cachedBodyUids: Set<Long> = emptySet(),
    /**
     * Ignore the UID watermark and re-read the newest [limit] messages.
     *
     * Used to self-heal a folder whose local cache ended up empty while the server still holds
     * mail (a failed delete-detection pass used to be able to strip a folder completely, and the
     * watermark then prevented it from ever coming back).
     */
    val forceFull: Boolean = false
)

/** Everything the compose screen needs to continue an existing server-side draft. */
data class DraftPayload(
    val draftMessageId: String,
    val accountId: String,
    val to: String,
    val cc: String,
    val subject: String,
    val body: String,
    val files: List<java.io.File>
)

/**
 * A folder that could not be refreshed.
 *
 * [cause] is kept so the caller can run it through [MailErrors] — mapping the *message text* back
 * into "登录被拒绝 / 连接超时" loses every branch that keys on the exception type.
 */
data class FolderSyncFailure(
    val path: String,
    val message: String,
    val cause: Throwable? = null
)

/**
 * Result of a batch sync. Per-folder failures are reported instead of thrown: a broken folder
 * (e.g. a shared mailbox without permission) must not cost the user their inbox.
 */
data class FolderSyncBatch(
    val results: List<FolderSyncData>,
    val failures: List<FolderSyncFailure>,
    /** True when the per-account time budget ran out; the rest is picked up on the next sync. */
    val truncated: Boolean = false
) {
    val anySuccess: Boolean get() = results.isNotEmpty()
}

data class FlagState(val isRead: Boolean, val isFlagged: Boolean)

/** Per-step outcome used by the "测试连接" screen so users see exactly which leg failed. */
data class CheckStep(
    val label: String,
    val ok: Boolean,
    val detail: String
)

data class ConnectionReport(
    val imapOk: Boolean,
    val smtpOk: Boolean,
    val steps: List<CheckStep>
) {
    val allOk: Boolean get() = imapOk && smtpOk
}
