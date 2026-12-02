package com.mailhub.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Attachment metadata parsed from BODYSTRUCTURE / MIME parts.
 * [localPath] is filled once bytes are downloaded into the app cache for preview.
 */
@Entity(
    tableName = "attachments",
    indices = [Index("messageId"), Index("accountId"), Index("mimeType")]
)
data class AttachmentEntity(
    @PrimaryKey val id: String,
    val messageId: String,
    val accountId: String,
    val folderPath: String,
    val uid: Long,
    /** Walking index of the MIME part inside the message, used to fetch bytes on demand. */
    val partIndex: Int,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val contentId: String? = null,
    val isInline: Boolean = false,
    /** NONE | CACHED | FAILED */
    val state: String = "NONE",
    val localPath: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val extension: String
        get() = fileName.substringAfterLast('.', "").lowercase()
}
