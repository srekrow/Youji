package com.mailhub.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One address in the local address book.
 *
 * `emailLower` is the identity: providers treat addresses case-insensitively, so a unique index
 * on the folded form is the only way to stop "Zhang@qq.com" and "zhang@qq.com" becoming two
 * entries. `useCount` + `lastUsedAt` feed the recipient suggestions — what you wrote to
 * yesterday should sit above what you wrote to two years ago.
 */
@Entity(
    tableName = "contacts",
    indices = [
        Index(value = ["emailLower"], unique = true),
        Index("lastUsedAt")
    ]
)
data class ContactEntity(
    @PrimaryKey val id: String,
    val name: String? = null,
    val email: String,
    /** Lower-cased [email]; the dedupe key and what search matches against. */
    val emailLower: String,
    val useCount: Int = 1,
    /** Last time this address was written to (or explicitly saved). */
    val lastUsedAt: Long = 0L,
    /** `manual` (added by hand), `sent` (recorded on send), `received` (imported from mail). */
    val source: String = "manual",
    val createdAt: Long = 0L
) {
    /** What to show on one line: the display name when known, the address otherwise. */
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: email
}
