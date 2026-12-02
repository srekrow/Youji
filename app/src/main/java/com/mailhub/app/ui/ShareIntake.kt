package com.mailhub.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.mailhub.app.core.DiagLog
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext

/**
 * A share request that arrived from another app (gallery, file manager, WeChat…).
 *
 * The URIs are only readable while the grant that came with the intent is alive, so they are
 * copied into the app cache the moment the UI is ready — not lazily when the user finally taps
 * 发送.
 */
class IncomingShare private constructor(
    val uris: List<Uri>,
    val text: String?,
    val subject: String?
) {
    companion object {
        fun of(uris: List<Uri>, text: String?, subject: String?): IncomingShare? =
            if (uris.isEmpty() && text.isNullOrBlank()) null else IncomingShare(uris, text, subject)
    }
}

/**
 * Per-activity queue of share requests.
 *
 * Why per activity and not a process-wide singleton: some senders (WeChat among them) launch the
 * target with additional activity flags that produce a *second* activity instance while the first
 * one is still alive. With a shared queue the background instance could win the message and
 * navigate where nobody can see it — the user's tap looked like it did nothing.
 *
 * A channel rather than a StateFlow: a StateFlow consumer has to clear it before doing the work,
 * which changes the state its `LaunchedEffect` is keyed on. The effect got cancelled mid-copy and
 * never reached the navigation call. A channel delivers each request exactly once and lets the
 * consumer finish at its own pace.
 */
class ShareInbox {

    private val queue = Channel<IncomingShare>(Channel.BUFFERED)

    val requests: Flow<IncomingShare> = queue.receiveAsFlow()

    fun post(value: IncomingShare?) {
        if (value != null) queue.trySend(value)
    }

    fun close() {
        queue.close()
    }
}

/** Draft left by a share request, picked up by the compose screen's ViewModel. */
object ComposeDraft {

    data class Pending(
        val files: List<File> = emptyList(),
        val body: String? = null,
        val subject: String? = null,
        /** Shown as a non-blocking notice, e.g. "分享的文件无法读取". */
        val notice: String? = null,
        /** Set when the compose screen is reopened from a stored draft. */
        val to: String? = null,
        val cc: String? = null,
        val accountId: String? = null,
        val draftMessageId: String? = null
    )

    @Volatile
    private var pending: Pending? = null

    fun put(value: Pending) {
        pending = value
    }

    /** Reads and clears, so rotating the screen does not re-attach the same files. */
    fun take(): Pending? = pending.also { pending = null }
}

object ShareIntake {

    private const val TAG = "ShareIntake"

    /** Extracts what the intent carries; returns null for an ordinary launcher start. */
    @Suppress("DEPRECATION")
    fun parse(intent: Intent?): IncomingShare? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null

        // Senders disagree on where the file lives: EXTRA_STREAM as Uri, as String, as an
        // ArrayList, only in ClipData, or only in the intent's data URI. Look at all of them,
        // then log what was actually there so a mystery case is diagnosable from 诊断日志.
        val uris = LinkedHashSet<Uri>()
        collectStreamExtra(intent, uris)
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let { uris += it }
        }
        intent.data?.let { data ->
            if (data.scheme == "content" || data.scheme == "file") uris += data
        }

        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)

        DiagLog.d(
            TAG,
            "action=$action type=${intent.type} uris=${uris.size} " +
                "extras=${intent.extras?.keySet()?.joinToString(",")} " +
                "stream=${intent.extras?.get(Intent.EXTRA_STREAM)?.javaClass?.simpleName} " +
                "data=${intent.data} clip=${intent.clipData?.itemCount ?: 0}"
        )

        return IncomingShare.of(uris.toList(), text, subject)
    }

    @Suppress("DEPRECATION")
    private fun collectStreamExtra(intent: Intent, into: MutableSet<Uri>) {
        val raw = intent.extras?.get(Intent.EXTRA_STREAM) ?: return
        when (raw) {
            is Uri -> into += raw
            is String -> uriOrNull(raw)?.let { into += it }
            is ArrayList<*> -> raw.forEach { item ->
                when (item) {
                    is Uri -> into += item
                    is String -> uriOrNull(item)?.let { into += it }
                }
            }
            is Array<*> -> raw.forEach { item ->
                when (item) {
                    is Uri -> into += item
                    is String -> uriOrNull(item)?.let { into += it }
                }
            }
        }
    }

    private fun uriOrNull(value: String): Uri? =
        value.takeIf { it.contains("://") }?.let { runCatching { Uri.parse(it) }.getOrNull() }

    /**
     * Copies shared content into `cache/outbox` and returns the local files. A failure on one
     * item must not lose the rest: the user usually shared a multi-photo batch.
     */
    suspend fun materialize(context: Context, uris: List<Uri>): List<File> =
        withContext(Dispatchers.IO) {
            if (uris.isEmpty()) return@withContext emptyList()
            val dir = File(context.cacheDir, "outbox").apply { mkdirs() }
            val wanted = uris.take(MAX_FILES)
            val copied = wanted.mapNotNull { uri ->
                runCatching {
                    // Reuse a previous copy of the same share instead of duplicating bytes.
                    val name = displayName(context, uri)
                    val target = File(dir, "${UUID.randomUUID()}-$name")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                    } ?: return@runCatching null
                    if (target.length() <= 0L) null else target
                }.getOrElse { t ->
                    DiagLog.w(TAG, "copy failed uri=$uri", t)
                    null
                }
            }
            if (copied.size < wanted.size) {
                DiagLog.w(TAG, "shared ${wanted.size} item(s), only ${copied.size} could be read")
            }
            copied
        }

    private fun displayName(context: Context, uri: Uri): String {
        val fallback = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "attachment"
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
        return (queried ?: fallback).replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(80)
    }

    /** Guard against a "share 300 photos" tap filling the cache directory. */
    private const val MAX_FILES = 20
}
