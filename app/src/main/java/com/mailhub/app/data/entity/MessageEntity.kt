package com.mailhub.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A message *header*. Bodies are fetched lazily the first time the user opens a message
 * (see `ImapClient.loadMessage`), which keeps the initial sync fast and small even with
 * thousands of messages.
 */
@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["accountId", "folderPath"]),
        Index(value = ["accountId", "folderPath", "uid"]),
        Index("receivedAt"),
        Index("isRead")
    ]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val folderPath: String,
    val uid: Long,

    val messageId: String? = null,
    val inReplyTo: String? = null,
    val threadKey: String? = null,

    val fromName: String? = null,
    val fromAddress: String? = null,
    val toAddresses: String? = null,
    val ccAddresses: String? = null,

    val subject: String? = null,
    val snippet: String? = null,
    val receivedAt: Long = 0L,
    val size: Long = 0L,

    val isRead: Boolean = false,
    val isFlagged: Boolean = false,
    val isAnswered: Boolean = false,
    val hasAttachments: Boolean = false,
    val attachmentCount: Int = 0,

    val bodyLoaded: Boolean = false,
    val bodyText: String? = null,
    val bodyHtml: String? = null,

    /** When the body was last pulled from the server (0 = never). */
    val bodyCachedAt: Long = 0L,

    /**
     * Last time the reader was opened. Drives LRU eviction of cached bodies so a long-idle
     * mailbox does not keep growing the database.
     */
    val lastAccessAt: Long = 0L,

    /** Cached server-side flags hash so we can skip redundant writes. */
    val flagsHash: Int = 0
)
