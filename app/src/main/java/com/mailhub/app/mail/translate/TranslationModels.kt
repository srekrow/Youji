package com.mailhub.app.mail.translate

import com.mailhub.app.core.AppError

/** One translated message body, plus what the service says it was written in. */
data class TranslationResult(
    val text: String,
    /** Language code detected by the service (`en`, `ja`, …), or null when it did not say. */
    val detected: String?,
    val target: String,
    val characters: Int,
    val engine: TranslationEngine = TranslationEngine.MICROSOFT_FREE,
    /**
     * Set when the configured engine failed and another one produced this text — the reader
     * deserves to know which service actually handled their mail.
     */
    val fallbackFrom: TranslationEngine? = null,
    val fallbackReason: String? = null
)

/**
 * The two channels this app can use. Order matters: [MICROSOFT_FREE] is the default because it
 * needs no account, no key and no quota management.
 */
enum class TranslationEngine(val id: String, val label: String, val shortLabel: String) {
    MICROSOFT_FREE(
        id = "microsoft_free",
        label = "微软翻译（免费，无需密钥）",
        shortLabel = "微软免费"
    ),
    DEEPL(
        id = "deepl",
        label = "DeepL（需要免费版 API Key）",
        shortLabel = "DeepL"
    );

    /** DeepL is the only channel that needs a credential. */
    val requiresKey: Boolean get() = this == DEEPL

    companion object {
        /** Unknown or legacy ids fall back to the keyless default rather than breaking translation. */
        fun fromId(id: String?): TranslationEngine =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: MICROSOFT_FREE
    }
}

/** Everything a translation call needs, assembled by the repository from prefs + vault. */
data class TranslationConfig(
    val engine: TranslationEngine = TranslationEngine.MICROSOFT_FREE,
    val target: String = "zh-Hans",
    /** Read from the vault at call time; never stored in preferences or logged. */
    val deepLKey: String = "",
    /** Blank means "pick the host from the key suffix" (`:fx` → api-free). */
    val deepLBaseUrl: String = ""
)

/**
 * Why a channel failed. The distinction exists so the service can decide whether switching to
 * the other channel is worth a request, and so the UI can tell "you forgot the key" apart from
 * "Microsoft turned the endpoint off again".
 */
internal enum class FailureKind {
    NOT_CONFIGURED,
    UNAVAILABLE,
    REJECTED,
    RATE_LIMITED,
    QUOTA_EXCEEDED,
    NETWORK,
    EMPTY
}

internal data class EngineFailure(val kind: FailureKind, val error: AppError)

internal sealed interface EngineOutcome {
    data class Ok(val result: TranslationResult) : EngineOutcome
    data class Fail(val failure: EngineFailure) : EngineOutcome
}

/**
 * Paragraph-preserving splitter shared by both channels.
 *
 * Both services bill and limit by characters, and both choke on a single enormous request, so a
 * long newsletter is cut on line boundaries — a translated letter should still read like a
 * letter instead of one wall of text.
 */
internal object TextChunks {

    const val BUDGET = 4500

    fun split(text: String, budget: Int = BUDGET): List<String> {
        if (text.length <= budget) return listOf(text)
        val out = mutableListOf<String>()
        val buffer = StringBuilder()
        text.split('\n').forEach { line ->
            if (line.length > budget) {
                if (buffer.isNotEmpty()) {
                    out += buffer.toString()
                    buffer.clear()
                }
                line.chunked(budget).forEach { out += it }
                return@forEach
            }
            if (buffer.length + line.length + 1 > budget) {
                out += buffer.toString()
                buffer.clear()
            }
            buffer.append(line).append('\n')
        }
        if (buffer.isNotEmpty()) out += buffer.toString().trimEnd('\n')
        return out.filter { it.isNotBlank() }
    }

    /**
     * Groups chunks into requests that respect both an item count and a character ceiling.
     *
     * Character ceilings matter more than item counts: 10 chunks of Chinese text is ~135 KB of
     * UTF-8, which DeepL answers with 413 even though "10 texts" is under its documented limit.
     * A single oversized chunk is still sent alone rather than dropped.
     */
    fun batch(chunks: List<String>, maxItems: Int, maxChars: Int): List<List<String>> {
        if (chunks.isEmpty()) return emptyList()
        val out = mutableListOf<List<String>>()
        var start = 0
        while (start < chunks.size) {
            var end = start
            var chars = 0
            while (end < chunks.size && end - start < maxItems) {
                val next = chunks[end].length
                if (end > start && chars + next > maxChars) break
                chars += next
                end++
            }
            out += chunks.subList(start, end)
            start = end
        }
        return out
    }
}

/** Languages offered in the picker. Codes are the ones both services accept (Microsoft style). */
object TranslationLanguages {
    val options: List<Pair<String, String>> = listOf(
        "zh-Hans" to "简体中文",
        "zh-Hant" to "繁體中文",
        "en" to "English",
        "ja" to "日本語",
        "ko" to "한국어",
        "fr" to "Français",
        "de" to "Deutsch",
        "es" to "Español",
        "ru" to "Русский",
        "pt" to "Português",
        "it" to "Italiano",
        "ar" to "العربية"
    )

    fun label(code: String?): String {
        if (code.isNullOrBlank()) return "未知"
        return options.firstOrNull { it.first.equals(code, ignoreCase = true) }?.second
            ?: languageName(code)
    }

    /** Names for codes outside [options] (detection can return anything). */
    private fun languageName(code: String): String = when (code.lowercase().substringBefore('-')) {
        "zh" -> "中文"
        "en" -> "英语"
        "ja" -> "日语"
        "ko" -> "韩语"
        "fr" -> "法语"
        "de" -> "德语"
        "es" -> "西班牙语"
        "ru" -> "俄语"
        "pt" -> "葡萄牙语"
        "it" -> "意大利语"
        "ar" -> "阿拉伯语"
        "nl" -> "荷兰语"
        "th" -> "泰语"
        "vi" -> "越南语"
        "tr" -> "土耳其语"
        "pl" -> "波兰语"
        "hi" -> "印地语"
        "id" -> "印尼语"
        else -> code.uppercase()
    }
}
