package com.mailhub.app.data.entity

import androidx.room.Entity
import androidx.room.Index

/**
 * IMAP folder discovered from the server.
 *
 * [role] normalises provider-specific folder names ("已发送", "Sent Items", "INBOX.Sent")
 * into a small set the UI can rely on.
 */
@Entity(
    tableName = "folders",
    primaryKeys = ["accountId", "path"],
    indices = [Index("accountId")]
)
data class FolderEntity(
    val accountId: String,
    /** Raw IMAP path, e.g. "INBOX/Work" */
    val path: String,
    val displayName: String,
    /** INBOX | SENT | DRAFTS | TRASH | ARCHIVE | SPAM | OTHER */
    val role: String,
    val delimiter: String,
    val messageCount: Int = 0,
    val unreadCount: Int = 0,
    /** Highest UID we have successfully synced. */
    val lastUid: Long = 0L,
    val uidValidity: Long = -1L,
    val lastSyncAt: Long? = null,
    val isSubscribed: Boolean = true
) {
    val isSystemRole: Boolean get() = role != "OTHER"
}
