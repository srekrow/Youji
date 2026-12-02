package com.mailhub.app.ui.compose

/**
 * Helpers for the plain-text recipient fields.
 *
 * The field stays a single comma-separated string (that is what every other mail client reads
 * back from a draft, and what the SMTP layer already parses), so completion has to work on the
 * *last fragment* of the text — the part the cursor is normally in.
 */

/** Individual addresses in a recipient field, separators removed. */
fun splitAddresses(raw: String): List<String> =
    raw.split(',', ';', '\n', ' ')
        .map { it.trim().trim('<', '>') }
        .filter { it.contains('@') }

/**
 * The fragment being typed: everything after the last separator. Empty means "not typing an
 * address right now", which is the signal the suggestion list uses to show recent contacts
 * instead of matches.
 */
fun recipientToken(raw: String): String =
    raw.substringAfterLast(',')
        .substringAfterLast(';')
        .substringAfterLast('\n')
        .substringAfterLast(' ')
        .trim()

/**
 * Puts [email] where the in-progress fragment is and starts a new one, so tapping a suggestion
 * never leaves a half-typed string glued to the address.
 */
fun appendRecipient(raw: String, email: String): String {
    val trimmed = raw.trimEnd()
    if (trimmed.isEmpty()) return "$email, "
    if (trimmed.last() == ',' || trimmed.last() == ';') return "$trimmed $email, "
    val cut = trimmed.indexOfLast { it == ',' || it == ';' || it == '\n' || it == ' ' }
    val head = if (cut >= 0) trimmed.substring(0, cut + 1) else ""
    return "$head$email, "
}

/** True when [email] already appears in [raw] — a suggestion for it would be a no-op. */
fun containsAddress(raw: String, email: String): Boolean {
    val needle = email.trim().lowercase()
    return splitAddresses(raw).any { it.lowercase() == needle }
}
