package com.mailhub.app.mail.translate

import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.core.DiagLog
import okhttp3.OkHttpClient

/**
 * Chooses which channel translates a body, and decides when switching channels is worth it.
 *
 * Policy: Microsoft's keyless channel is the default because it needs nothing from the user.
 * If it fails and a DeepL key is configured, DeepL is tried automatically — a reader who has
 * already paid the setup cost of a key should not see an error dialog because an undocumented
 * Microsoft endpoint went away again. The reverse is deliberately *not* done: an explicit DeepL
 * choice is respected even when DeepL errors out.
 */
class TranslationService(http: OkHttpClient) {

    private val microsoft = MicrosoftFreeTranslator(http)
    private val deepL = DeepLTranslator(http)

    suspend fun translate(text: String, config: TranslationConfig): AppResult<TranslationResult> {
        if (text.isBlank()) {
            return AppResult.Err(
                AppError("没有可翻译的内容", "这封邮件的正文是空的。", retryable = false)
            )
        }

        val target = config.target.trim().ifBlank { "zh-Hans" }
        val request = config.copy(target = target)
        val primary = request.engine

        val first = attempt(primary, text, request)
        if (first is EngineOutcome.Ok) return AppResult.Ok(first.result)
        val failure = (first as EngineOutcome.Fail).failure

        val canFallBack = primary == TranslationEngine.MICROSOFT_FREE &&
            DeepLTranslator.sanitizeKey(request.deepLKey).isNotBlank()

        if (!canFallBack) {
            DiagLog.d("Translate", "engine=$primary failed (${failure.kind}); no fallback configured")
            return AppResult.Err(failure.error)
        }

        DiagLog.d("Translate", "engine=$primary failed (${failure.kind}); trying DeepL")
        return when (val second = attempt(TranslationEngine.DEEPL, text, request)) {
            is EngineOutcome.Ok -> AppResult.Ok(
                second.result.copy(
                    fallbackFrom = primary,
                    fallbackReason = failure.error.title
                )
            )
            is EngineOutcome.Fail -> AppResult.Err(
                failure.error.copy(
                    hint = listOfNotNull(
                        failure.error.hint,
                        "已自动改用 DeepL，同样失败：${second.failure.error.message}"
                    ).joinToString(" ")
                )
            )
        }
    }

    /**
     * Round trip used by 「测试连接」. Runs with the settings the user just typed, not the stored
     * ones, so the result describes what they are about to save.
     */
    suspend fun test(
        engine: TranslationEngine,
        target: String,
        deepLKey: String,
        deepLBaseUrl: String
    ): AppResult<String> {
        val config = TranslationConfig(
            engine = engine,
            target = target,
            deepLKey = deepLKey,
            deepLBaseUrl = deepLBaseUrl
        )
        return when (val result = translate(SAMPLE, config)) {
            is AppResult.Ok -> AppResult.Ok(result.value.text)
            is AppResult.Err -> result
        }
    }

    private suspend fun attempt(
        engine: TranslationEngine,
        text: String,
        config: TranslationConfig
    ): EngineOutcome = when (engine) {
        TranslationEngine.MICROSOFT_FREE -> microsoft.translate(text, config.target)
        TranslationEngine.DEEPL -> deepL.translate(
            text = text,
            target = config.target,
            rawKey = config.deepLKey,
            baseUrl = config.deepLBaseUrl
        )
    }

    private companion object {
        const val SAMPLE = "Hello, this is a test of the translation channel."
    }
}
