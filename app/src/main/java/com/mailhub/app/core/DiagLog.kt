package com.mailhub.app.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small append-only diagnostic log kept in the app's private storage.
 *
 * Two hard rules:
 * 1. Never log credentials — callers pass only hosts/user names, and [redact] additionally
 *    scrubs anything that looks like a bearer token or password.
 * 2. Bounded size, so a long-running install cannot fill the device.
 */
object DiagLog {

    private const val MAX_BYTES = 256 * 1024L
    private val lock = Any()
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val buffer = ArrayDeque<String>()

    @Volatile
    var logFile: File? = null

    fun init(dir: File) {
        logFile = File(dir, "diagnostics.log")
        if (logFile?.length() ?: 0L > MAX_BYTES) logFile?.delete()
    }

    fun d(tag: String, message: String) = write("D", tag, message)

    fun w(tag: String, message: String, t: Throwable? = null) =
        write("W", tag, message + (t?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""))

    fun e(tag: String, message: String, t: Throwable? = null) =
        write("E", tag, message + (t?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""))

    fun recent(limit: Int = 300): String = synchronized(lock) { buffer.takeLast(limit).joinToString("\n") }

    private fun write(level: String, tag: String, message: String) {
        val safe = redact(message)
        synchronized(lock) {
            // SimpleDateFormat is not thread-safe; format inside the lock, never before it.
            val line = "${stamp.format(Date())} $level/$tag: $safe"
            buffer.addLast(line)
            while (buffer.size > 500) buffer.removeFirst()
            runCatching {
                logFile?.appendText(line + "\n")
                val f = logFile
                if (f != null && f.length() > MAX_BYTES) {
                    val tail = f.readLines().takeLast(2000).joinToString("\n")
                    f.writeText(tail + "\n")
                }
            }
        }
    }

    private val secretPatterns = listOf(
        Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+"),
        Regex("(?i)(password|passwd|pwd|token|secret|authorization)(\\s*[=:]\\s*)\\S+"),
        Regex("(?i)gh[pousr]_[A-Za-z0-9]{16,}")
    )

    private fun redact(input: String): String {
        var out = input
        for (p in secretPatterns) out = p.replace(out) { m ->
            val tail = if (m.groupValues.size > 2) m.groupValues[2] else " "
            "${m.groupValues[1]}$tail***"
        }
        return out
    }
}
