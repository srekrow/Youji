package com.mailhub.app.core

import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Attachments picked from the system picker or shared from another app are stored under a
 * UUID-prefixed cache name so two files called `photo.jpg` never collide. The recipient must
 * not see that prefix, and neither should the UI.
 */
private val UUID_PREFIX = Regex(
    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}-"
)

fun File.prettyName(): String = name.replaceFirst(UUID_PREFIX, "").ifBlank { name }

/**
 * Attachment size for humans: "820 KB" is readable, "839680" is not. One decimal is kept below
 * 10 MB, where the difference between 2.3 and 2.4 MB still matters to the reader.
 */
fun File.readableSize(): String {
    val bytes = length().coerceAtLeast(0L)
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "${kb.roundToInt()} KB"
    val mb = kb / 1024.0
    return if (mb < 10) String.format(Locale.US, "%.1f MB", mb) else "${mb.roundToInt()} MB"
}
