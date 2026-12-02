package com.mailhub.app.mail

import javax.mail.BodyPart
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part

/**
 * Flattens a MIME tree into (best-effort) plain text, HTML, and attachment metadata.
 *
 * Attachment *bytes* are never read here: the leaf's disposition and filename come from the
 * part headers, which arrive with the multipart structure. Only text parts are streamed.
 */
class MessageBodyParser {

    data class Result(
        val text: String?,
        val html: String?,
        val attachments: List<ParsedAttachment>
    )

    private val plain = StringBuilder()
    private val html = StringBuilder()
    private val attachments = mutableListOf<ParsedAttachment>()
    private var index = 0
    private var guard = 0

    fun parse(message: Message): Result {
        walk(message, 0)
        return Result(
            text = plain.toString().trim().ifBlank { null },
            html = html.toString().trim().ifBlank { null },
            attachments = attachments.toList()
        )
    }

    private fun walk(part: Part, depth: Int) {
        if (depth > 12 || guard++ > 400) return

        if (part.isMimeType("multipart/*")) {
            val multipart = runCatching { part.content as? Multipart }.getOrNull() ?: return
            for (i in 0 until multipart.count) {
                walk(multipart.getBodyPart(i), depth + 1)
            }
            return
        }

        if (part.isMimeType("message/rfc822")) {
            val nested = runCatching { part.content as? Message }.getOrNull()
            if (nested != null) walk(nested, depth + 1) else index++
            return
        }

        val disposition = runCatching { part.disposition }.getOrNull()
        val fileName = runCatching { part.fileName }.getOrNull()
        val contentId = runCatching { part.getHeader("Content-ID")?.firstOrNull() }
            .getOrNull()?.trim()?.trim('<', '>')?.takeIf { it.isNotEmpty() }
        val mimeType = runCatching { part.contentType?.substringBefore(';')?.trim() }
            .getOrNull()?.lowercase() ?: "application/octet-stream"

        val isAttachment = Part.ATTACHMENT.equals(disposition, ignoreCase = true) ||
            (fileName != null && !Part.INLINE.equals(disposition, ignoreCase = true))
        val isInlineImage = contentId != null && mimeType.startsWith("image/")

        val slot = index++

        when {
            isAttachment || (isInlineImage && !part.isMimeType("text/*")) -> {
                val inline = Part.INLINE.equals(disposition, ignoreCase = true) || isInlineImage
                attachments += ParsedAttachment(
                    partIndex = slot,
                    fileName = fileName ?: defaultName(mimeType, slot),
                    mimeType = mimeType,
                    sizeBytes = runCatching { part.size.toLong() }.getOrDefault(-1L),
                    contentId = contentId,
                    isInline = inline
                )
            }

            part.isMimeType("text/plain") -> {
                val body = readText(part)
                if (body.isNotBlank()) {
                    if (plain.isNotEmpty()) plain.append("\n\n")
                    plain.append(body)
                }
            }

            part.isMimeType("text/html") -> {
                val body = readText(part)
                if (body.isNotBlank()) html.append(body)
            }

            part.isMimeType("text/*") -> {
                val body = readText(part)
                if (body.isNotBlank()) {
                    if (plain.isNotEmpty()) plain.append("\n\n")
                    plain.append(body)
                }
            }

            else -> {
                // Unknown leaf with a payload but no filename: surface it rather than dropping it.
                if (runCatching { part.size }.getOrDefault(0) > 0) {
                    attachments += ParsedAttachment(
                        partIndex = slot,
                        fileName = defaultName(mimeType, slot),
                        mimeType = mimeType,
                        sizeBytes = runCatching { part.size.toLong() }.getOrDefault(-1L),
                        contentId = contentId,
                        isInline = false
                    )
                }
            }
        }
    }

    private fun readText(part: Part): String {
        runCatching { part.content as? String }.getOrNull()?.let { return it }
        return runCatching {
            part.inputStream.use { stream -> stream.readBytes().toString(Charsets.UTF_8) }
        }.getOrDefault("")
    }

    private fun defaultName(mimeType: String, slot: Int): String {
        val ext = when {
            mimeType.contains("pdf") -> "pdf"
            mimeType.startsWith("image/") -> mimeType.substringAfter('/')
            mimeType.contains("word") -> "docx"
            mimeType.contains("sheet") || mimeType.contains("excel") -> "xlsx"
            mimeType.contains("zip") -> "zip"
            mimeType.startsWith("text/") -> "txt"
            else -> "bin"
        }
        return "attachment-$slot.$ext"
    }
}
