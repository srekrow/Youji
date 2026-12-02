package com.mailhub.app.data.entity

import androidx.room.Embedded

/** Message plus the few account fields the list rows need (avatar colour, sender label). */
data class MessageRow(
    @Embedded val message: MessageEntity,
    val accountEmail: String,
    val accountName: String,
    val accountColor: Int,
    val accountType: String
)

/**
 * Only the body-related columns. A header re-sync upserts whole rows, so we read the cached
 * body back first and merge it in — otherwise every sync would silently throw away bodies the
 * user already paid bandwidth for.
 */
data class BodySnapshot(
    val id: String,
    val bodyLoaded: Boolean,
    val bodyText: String?,
    val bodyHtml: String?,
    val snippet: String?,
    val hasAttachments: Boolean,
    val attachmentCount: Int,
    val bodyCachedAt: Long,
    val lastAccessAt: Long
)

/** Attachment plus enough message context to render the "所有附件" gallery. */
data class AttachmentRow(
    @Embedded val attachment: AttachmentEntity,
    val accountEmail: String,
    val accountColor: Int,
    val subject: String?,
    val receivedAt: Long,
    val fromAddress: String?
)

/**
 * A sender seen in synced mail but not yet in the address book, with just enough signal
 * (how many mails, how recently) for the user to decide whether they want it imported.
 */
data class ContactCandidate(
    val address: String,
    val name: String?,
    val mailCount: Int,
    val lastAt: Long
) {
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: address
}
