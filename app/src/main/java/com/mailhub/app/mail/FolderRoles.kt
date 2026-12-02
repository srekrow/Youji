package com.mailhub.app.mail

/**
 * Maps provider-specific folder names onto the small role vocabulary the UI understands.
 *
 * Two rules, both learned the hard way:
 *
 * 1. **IMAP SPECIAL-USE wins.** Outlook, Gmail, iCloud, QQ and Zoho all advertise
 *    `\Sent` / `\Drafts` / `\Trash` / `\Junk` / `\Archive` on LIST. That is the only
 *    language-independent signal available.
 * 2. **Never match the full path.** The old code tested `contains("inbox")` against
 *    `"INBOX/项目A"`, so every Outlook sub-folder under the inbox was promoted to INBOX —
 *    the folder list showed a dozen "收件箱", the aggregated inbox mixed in unrelated mail,
 *    and a sub-folder named like a sent folder produced a second "已发送".
 *
 * Matching therefore only ever looks at the *leaf* name (the last path segment / display
 * name), and INBOX is recognised by its protocol-mandated path only.
 */
object FolderRoles {
    const val INBOX = "INBOX"
    const val SENT = "SENT"
    const val DRAFTS = "DRAFTS"
    const val TRASH = "TRASH"
    const val SPAM = "SPAM"
    const val ARCHIVE = "ARCHIVE"
    const val OTHER = "OTHER"

    private val SENT_NAMES = setOf(
        "sent", "sent items", "sent messages", "sent mail", "sent mails",
        "已发送", "已发送邮件", "已寄出", "寄件备份", "寄件備份", "发件箱", "發件箱", "outbox"
    )

    private val DRAFT_NAMES = setOf(
        "drafts", "draft", "草稿", "草稿箱", "草稿邮件", "草稿郵件"
    )

    private val TRASH_NAMES = setOf(
        "trash", "trash bin", "deleted", "deleted items", "deleted messages",
        "已删除", "已删除邮件", "已刪除", "已刪除郵件", "垃圾桶", "回收站"
    )

    private val SPAM_NAMES = setOf(
        "spam", "junk", "junk email", "junk mail", "bulk mail",
        "垃圾邮件", "垃圾郵件", "垃圾箱", "广告邮件", "廣告郵件"
    )

    private val ARCHIVE_NAMES = setOf(
        "archive", "archives", "archived", "all mail", "all messages",
        "归档", "归档邮件", "歸檔", "存档", "封存", "所有邮件", "所有郵件"
    )

    /**
     * @param specialUse values from `IMAPFolder.getAttributes()` (e.g. `\Sent`, `\Archive`).
     */
    fun guess(
        path: String,
        displayName: String?,
        specialUse: List<String> = emptyList()
    ): String {
        roleFromSpecialUse(specialUse)?.let { return it }

        // IMAP mandates that the primary mailbox is literally "INBOX" whatever the locale.
        if (path.equals(INBOX, ignoreCase = true)) return INBOX

        // Display name first (it is what the provider localised), path leaf second.
        roleOfLeaf(leafOf(displayName))?.let { return it }
        roleOfLeaf(leafOf(path))?.let { return it }
        return OTHER
    }

    private fun roleFromSpecialUse(attributes: List<String>): String? {
        attributes.forEach { raw ->
            when (raw.trim().trimStart('\\').lowercase()) {
                "sent" -> return SENT
                "drafts" -> return DRAFTS
                "trash" -> return TRASH
                "junk" -> return SPAM
                // \Archive is Outlook's archive folder; \All is Gmail's "All Mail", which is
                // where Gmail puts a message when you archive it.
                "archive", "all" -> return ARCHIVE
            }
        }
        return null
    }

    private fun roleOfLeaf(leaf: String): String? = when (leaf) {
        in SENT_NAMES -> SENT
        in DRAFT_NAMES -> DRAFTS
        in TRASH_NAMES -> TRASH
        in SPAM_NAMES -> SPAM
        in ARCHIVE_NAMES -> ARCHIVE
        else -> null
    }

    /**
     * Last path segment, lower-cased. Handles both delimiters in the wild: Outlook uses `/`,
     * some Dovecot setups use `.` (`INBOX.Sent`).
     */
    private fun leafOf(raw: String?): String =
        raw.orEmpty()
            .trim()
            .trim('/', '\\')
            .substringAfterLast('/')
            .substringAfterLast('.')
            .trim()
            .lowercase()

    /** Human label for a role. Non-role folders keep their server name (see [labelOf]). */
    fun label(role: String): String = when (role) {
        INBOX -> "收件箱"
        SENT -> "已发送"
        DRAFTS -> "草稿"
        TRASH -> "已删除"
        SPAM -> "垃圾邮件"
        ARCHIVE -> "归档"
        else -> "文件夹"
    }

    /** What to show for a folder row: the friendly label for system roles, the name otherwise. */
    fun labelOf(role: String, displayName: String): String =
        if (role == OTHER) displayName else label(role)
}
