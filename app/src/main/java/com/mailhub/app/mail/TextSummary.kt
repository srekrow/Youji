package com.mailhub.app.mail

/** Turns HTML/mail bodies into a one-line preview for list rows. */
object TextSummary {

    private val tag = Regex("<[^>]+>")
    private val styleBlock = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val whitespace = Regex("[\\s\\u00A0]+")

    fun fromText(text: String?, limit: Int = 160): String? {
        val normalized = text?.let { whitespace.replace(it, " ") }?.trim().orEmpty()
        if (normalized.isEmpty()) return null
        return normalized.take(limit)
    }

    fun fromHtml(html: String?, limit: Int = 160): String? {
        if (html.isNullOrBlank()) return null
        val stripped = styleBlock.replace(html, " ")
            .replace(Regex("(?i)<br\\s*/?>"), " ")
            .replace(Regex("(?i)</p>"), " ")
            .replace(tag, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        return fromText(stripped, limit)
    }

    fun snippet(text: String?, html: String?, limit: Int = 160): String? =
        fromText(text, limit) ?: fromHtml(html, limit)
}
