package com.mailhub.app.mail.translate

import com.mailhub.app.core.AppError
import com.mailhub.app.core.DiagLog
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * DeepL API (v2), aimed at the free tier: keys issued by the free plan end in `:fx` and are only
 * valid on `api-free.deepl.com`, while paid keys live on `api.deepl.com`. Picking the host from
 * the key suffix removes the most common "403 Forbidden" support question.
 *
 * This is the fallback channel: it costs the user a signup, so it is only used when the keyless
 * Microsoft channel is unavailable, or when the user explicitly chooses it.
 */
internal class DeepLTranslator(http: OkHttpClient) {

    private val client = http.newBuilder()
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun translate(
        text: String,
        target: String,
        rawKey: String,
        baseUrl: String
    ): EngineOutcome = withContext(Dispatchers.IO) {
        val key = sanitizeKey(rawKey)
        if (key.isBlank()) {
            return@withContext EngineOutcome.Fail(
                EngineFailure(FailureKind.NOT_CONFIGURED, missingKeyError())
            )
        }
        if (text.isBlank()) {
            return@withContext EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.EMPTY,
                    AppError("没有可翻译的内容", "这段正文是空的。", retryable = false)
                )
            )
        }

        val chunks = TextChunks.split(text)
        val batches = TextChunks.batch(chunks, MAX_TEXTS_PER_REQUEST, MAX_CHARS_PER_REQUEST)
        val pieces = mutableListOf<String>()
        var detected: String? = null
        var characters = 0
        var done = 0

        batches.forEach { batch ->
            when (val outcome = requestBatch(batch, target, key, baseUrl)) {
                is EngineOutcome.Fail -> return@withContext outcome
                is EngineOutcome.Ok -> {
                    pieces += outcome.result.text
                    if (detected == null) detected = outcome.result.detected
                    characters += batch.sumOf { it.length }
                    done += batch.size
                    DiagLog.d("Translate", "deepl $done/${chunks.size} ok (${characters} chars)")
                }
            }
        }

        val joined = pieces.joinToString("\n")
        if (joined.isBlank()) {
            return@withContext EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.UNAVAILABLE,
                    AppError(
                        title = "翻译结果为空",
                        message = "DeepL 没有返回任何译文。",
                        hint = "稍后重试；若持续出现请检查密钥是否仍然有效。",
                        retryable = true
                    )
                )
            )
        }

        EngineOutcome.Ok(
            TranslationResult(
                text = joined,
                detected = detected,
                target = target,
                characters = characters,
                engine = TranslationEngine.DEEPL
            )
        )
    }

    private fun requestBatch(
        batch: List<String>,
        target: String,
        key: String,
        baseUrl: String
    ): EngineOutcome {
        val base = baseUrl.trim().trimEnd('/').ifBlank { hostFor(key) }
        val url = "$base/v2/translate".toHttpUrlOrNull()
            ?: return EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.NOT_CONFIGURED,
                    AppError(
                        title = "DeepL 地址不正确",
                        message = "无法解析「$base」。",
                        hint = "设置 → 邮件翻译 → 服务地址，留空会自动选择 api-free.deepl.com。",
                        retryable = false
                    )
                )
            )

        val body = buildJsonObject {
            put("text", buildJsonArray { batch.forEach { add(it) } })
            put("target_lang", deepLTarget(target))
        }.toString()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "DeepL-Auth-Key $key")
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Accept", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val payload = response.body?.string().orEmpty()
                if (response.isSuccessful) parse(payload, batch.size, target)
                else httpError(response.code, payload, key, base)
            }
        } catch (e: IOException) {
            DiagLog.w("Translate", "deepl request failed", e)
            EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.NETWORK,
                    AppError(
                        title = "连不上 DeepL",
                        message = "网络中断或请求超时。",
                        hint = "请检查网络后重试；部分地区需要代理才能访问 api-free.deepl.com。",
                        retryable = true,
                        technical = "${e.javaClass.simpleName}: ${e.message}"
                    )
                )
            )
        }
    }

    private fun parse(payload: String, expected: Int, target: String): EngineOutcome {
        if (payload.isBlank()) {
            return EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.UNAVAILABLE,
                    AppError(
                        title = "DeepL 返回了空响应",
                        message = "服务没有返回任何内容。",
                        hint = "稍后重试。",
                        retryable = true
                    )
                )
            )
        }

        val parsed = runCatching {
            val items = json.parseToJsonElement(payload).jsonObject["translations"]?.jsonArray
                ?: error("missing translations")
            val lines = items.map {
                it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty()
            }
            val detected = items.firstOrNull()?.jsonObject
                ?.get("detected_source_language")?.jsonPrimitive?.content
            lines to detected
        }.getOrElse { error ->
            DiagLog.w("Translate", "deepl bad response: ${payload.take(200)}", error)
            return EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.UNAVAILABLE,
                    AppError(
                        title = "翻译结果无法解析",
                        message = "DeepL 返回了无法识别的内容。",
                        hint = "稍后重试；若持续出现请检查服务地址是否填错。",
                        retryable = true,
                        technical = payload.take(300)
                    )
                )
            )
        }

        val (lines, detected) = parsed
        if (lines.size != expected) {
            return EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.UNAVAILABLE,
                    AppError(
                        title = "译文条目不完整",
                        message = "发送 $expected 段，只收到 ${lines.size} 段译文。",
                        hint = "重试一次即可。",
                        retryable = true
                    )
                )
            )
        }

        return EngineOutcome.Ok(
            TranslationResult(
                text = lines.joinToString("\n"),
                detected = detected?.lowercase(),
                target = target,
                characters = 0,
                engine = TranslationEngine.DEEPL
            )
        )
    }

    private fun httpError(code: Int, payload: String, key: String, base: String): EngineOutcome {
        val detail = runCatching {
            json.parseToJsonElement(payload).jsonObject["message"]?.jsonPrimitive?.content
        }.getOrNull()?.take(200)

        DiagLog.w("Translate", "deepl HTTP $code: ${payload.take(200)}")

        val failure = when (code) {
            403 -> EngineFailure(
                FailureKind.REJECTED,
                AppError(
                    title = "DeepL 拒绝了密钥",
                    message = detail ?: "密钥无效，或与当前服务地址不匹配。",
                    hint = if (key.endsWith(":fx")) {
                        "免费版密钥以 :fx 结尾，只能访问 api-free.deepl.com；请在设置里清空「服务地址」让它自动选择。"
                    } else {
                        "付费密钥访问 api.deepl.com；免费密钥（:fx 结尾）访问 api-free.deepl.com。" +
                            "在「设置 → 邮件翻译」里清空服务地址即可自动匹配。"
                    },
                    retryable = false,
                    technical = "HTTP 403 · $base · $detail"
                )
            )
            400 -> EngineFailure(
                FailureKind.REJECTED,
                AppError(
                    title = "DeepL 拒绝了请求",
                    message = detail ?: "请求参数不合法，可能目标语言不受支持。",
                    hint = "换一种目标语言再试。",
                    retryable = false,
                    technical = "HTTP 400 · $detail"
                )
            )
            413 -> EngineFailure(
                FailureKind.REJECTED,
                AppError(
                    title = "正文太长",
                    message = "单次请求超过了 DeepL 的长度限制。",
                    hint = "可以先复制关键段落单独翻译。",
                    retryable = false,
                    technical = "HTTP 413"
                )
            )
            429 -> EngineFailure(
                FailureKind.RATE_LIMITED,
                AppError(
                    title = "DeepL 请求太频繁",
                    message = "短时间内请求过多，服务要求放慢速度。",
                    hint = "等一分钟再试。",
                    retryable = true,
                    technical = "HTTP 429"
                )
            )
            456 -> EngineFailure(
                FailureKind.QUOTA_EXCEEDED,
                AppError(
                    title = "DeepL 免费额度已用完",
                    message = "本月 50 万字符的免费额度已经用尽。",
                    hint = "下个计费周期会自动恢复；也可以升级 DeepL API 套餐。",
                    retryable = false,
                    technical = "HTTP 456"
                )
            )
            in 500..599 -> EngineFailure(
                FailureKind.UNAVAILABLE,
                AppError(
                    title = "DeepL 暂时不可用",
                    message = "服务侧返回 $code。",
                    hint = "稍后重试即可，邮件本身没有受到影响。",
                    retryable = true,
                    technical = "HTTP $code · $detail"
                )
            )
            else -> EngineFailure(
                FailureKind.UNAVAILABLE,
                AppError(
                    title = "翻译失败",
                    message = detail ?: "DeepL 返回 HTTP $code。",
                    hint = "稍后重试；若持续出现请到设置里点「测试连接」确认配置。",
                    retryable = true,
                    technical = "HTTP $code · $detail"
                )
            )
        }
        return EngineOutcome.Fail(failure)
    }

    companion object {
        const val FREE_HOST = "https://api-free.deepl.com"
        const val PRO_HOST = "https://api.deepl.com"

        private const val TIMEOUT_SECONDS = 45L
        private const val MAX_TEXTS_PER_REQUEST = 10
        /** DeepL caps a request at 128 KiB of body; 20 000 chars of Chinese stays well under it. */
        private const val MAX_CHARS_PER_REQUEST = 20_000
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** Free keys carry a `:fx` suffix; everything else is a paid key. */
        fun hostFor(key: String): String = if (key.trim().endsWith(":fx")) FREE_HOST else PRO_HOST

        /** Accepts keys pasted with quotes, a stray `DeepL-Auth-Key ` prefix, or trailing spaces. */
        fun sanitizeKey(raw: String): String = raw
            .trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .removePrefix("DeepL-Auth-Key")
            .trim()

        fun missingKeyError(): AppError = AppError(
            title = "还没有配置 DeepL 密钥",
            message = "DeepL 方案需要免费版 API Key。",
            hint = "到 deepl.com/pro-api 注册免费版（每月 50 万字符），把「Authentication Key」" +
                "填到「设置 → 邮件翻译」；或改回无需密钥的微软免费通道。",
            retryable = false
        )

        /** Our picker uses Microsoft-style codes; DeepL wants its own spelling. */
        fun deepLTarget(code: String): String = when (code.trim().lowercase()) {
            "zh", "zh-hans", "zh-cn" -> "ZH-HANS"
            "zh-hant", "zh-tw" -> "ZH-HANT"
            "en", "en-us" -> "EN-US"
            "en-gb" -> "EN-GB"
            "pt", "pt-pt" -> "PT-PT"
            "pt-br" -> "PT-BR"
            else -> code.trim().substringBefore('-').uppercase()
        }
    }
}
