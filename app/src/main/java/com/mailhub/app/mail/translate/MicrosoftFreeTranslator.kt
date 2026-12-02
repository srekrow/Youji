package com.mailhub.app.mail.translate

import com.mailhub.app.core.AppError
import com.mailhub.app.core.DiagLog
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The keyless Microsoft channel — the same endpoint Edge's own translation feature calls.
 *
 * No subscription, no region, no token dance: `POST /translate/translatetext?to=…` with a JSON
 * array of strings answers with one translated entry per string, and detects the source language
 * for free when `from` is omitted. The older `edge.microsoft.com/translate/auth` token endpoint
 * this feature's predecessor relied on was retired upstream (it answers 404 for every caller),
 * which is exactly why this class talks to `translatetext` and why it must degrade gracefully:
 * an undocumented endpoint can disappear again at any time.
 *
 * A browser-like User-Agent is mandatory — the service rejects clients that do not look like a
 * browser with `400 Client Browser Version not supported`.
 */
internal class MicrosoftFreeTranslator(http: OkHttpClient) {

    private val client = http.newBuilder()
        // Translation is an interactive action: a minute-long hang is worse than a clear failure.
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun translate(text: String, target: String): EngineOutcome = withContext(Dispatchers.IO) {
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
            when (val outcome = requestBatch(batch, target)) {
                is EngineOutcome.Fail -> return@withContext outcome
                is EngineOutcome.Ok -> {
                    pieces += outcome.result.text
                    if (detected == null) detected = outcome.result.detected
                    characters += batch.sumOf { it.length }
                    done += batch.size
                    DiagLog.d("Translate", "ms-free $done/${chunks.size} ok (${characters} chars)")
                }
            }
        }

        val joined = pieces.joinToString("\n")
        if (joined.isBlank()) {
            return@withContext EngineOutcome.Fail(
                badResponse("翻译结果为空", null, "服务返回了空译文，可能被限流或正文格式不受支持。")
            )
        }

        EngineOutcome.Ok(
            TranslationResult(
                text = joined,
                detected = detected,
                target = target,
                characters = characters,
                engine = TranslationEngine.MICROSOFT_FREE
            )
        )
    }

    private fun requestBatch(batch: List<String>, target: String): EngineOutcome {
        val url = ENDPOINT.toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("to", target)
            ?.build()
            ?: return EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.UNAVAILABLE,
                    AppError(
                        title = "翻译地址无效",
                        message = "内置的微软翻译地址无法解析。",
                        hint = "这通常是应用安装包损坏，重新安装即可。",
                        retryable = false,
                        technical = ENDPOINT
                    )
                )
            )

        val body = buildJsonArray { batch.forEach { add(it) } }.toString()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val payload = response.body?.string().orEmpty()
                if (response.isSuccessful) parse(payload, batch.size, target)
                else httpError(response.code, payload)
            }
        } catch (e: IOException) {
            DiagLog.w("Translate", "ms-free request failed", e)
            EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.NETWORK,
                    AppError(
                        title = "连不上微软翻译",
                        message = "网络中断或请求超时。",
                        hint = "请检查网络后重试；公司网络可能拦截了 edge.microsoft.com，" +
                            "也可以在「设置 → 邮件翻译」配置 DeepL 备用通道。",
                        retryable = true,
                        technical = "${e.javaClass.simpleName}: ${e.message}"
                    )
                )
            )
        }
    }

    private fun parse(payload: String, expected: Int, target: String): EngineOutcome {
        if (payload.isBlank()) {
            return EngineOutcome.Fail(badResponse("翻译服务返回了空响应", null, null))
        }
        // A captive portal or corporate proxy answers 200 with HTML; saying so beats "无法解析".
        if (payload.trimStart().startsWith("<")) {
            return EngineOutcome.Fail(
                badResponse(
                    "翻译通道被拦截",
                    "服务返回的是网页而不是译文。",
                    "请换一个网络重试，或在「设置 → 邮件翻译」配置 DeepL 备用通道。"
                )
            )
        }

        val parsed = runCatching {
            val root = json.parseToJsonElement(payload).jsonArray
            val lines = root.map { element ->
                element.jsonObject["translations"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("text")?.jsonPrimitive?.content.orEmpty()
            }
            val detected = root.firstOrNull()?.jsonObject
                ?.get("detectedLanguage")?.jsonObject
                ?.get("language")?.jsonPrimitive?.content
            lines to detected
        }.getOrElse { error ->
            DiagLog.w("Translate", "ms-free bad response: ${payload.take(200)}", error)
            return EngineOutcome.Fail(
                EngineFailure(
                    FailureKind.UNAVAILABLE,
                    AppError(
                        title = "翻译结果无法解析",
                        message = "服务返回了无法识别的内容。",
                        hint = "可以重试一次；若持续出现请改用 DeepL。",
                        retryable = true,
                        technical = payload.take(300)
                    )
                )
            )
        }

        val (lines, detected) = parsed
        if (lines.size != expected) {
            DiagLog.w("Translate", "ms-free entry mismatch: expected $expected got ${lines.size}")
            return EngineOutcome.Fail(
                badResponse(
                    "译文条目不完整",
                    "发送 $expected 段，只收到 ${lines.size} 段译文。",
                    "可以重试一次；若持续出现请改用 DeepL。"
                )
            )
        }
        if (lines.all { it.isBlank() }) {
            return EngineOutcome.Fail(badResponse("翻译结果为空", "服务没有返回任何译文。", "稍后重试，或改用 DeepL。"))
        }

        return EngineOutcome.Ok(
            TranslationResult(
                text = lines.joinToString("\n"),
                detected = detected,
                target = target,
                characters = 0,
                engine = TranslationEngine.MICROSOFT_FREE
            )
        )
    }

    private fun httpError(code: Int, payload: String): EngineOutcome {
        val detail = runCatching {
            json.parseToJsonElement(payload).jsonObject["errors"]
                ?.jsonObject?.values?.firstOrNull()
                ?.let { (it as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content }
        }.getOrNull()?.take(160)

        DiagLog.w("Translate", "ms-free HTTP $code: ${payload.take(200)}")

        val failure = when (code) {
            401, 403, 404, 410 -> EngineFailure(
                FailureKind.UNAVAILABLE,
                AppError(
                    title = "微软免费翻译通道不可用",
                    message = "服务返回 HTTP $code，微软可能已关闭或调整了这个免密接口。",
                    hint = "到「设置 → 邮件翻译」填入 DeepL 免费版密钥即可改用 DeepL（每月 50 万字符免费）。",
                    retryable = true,
                    technical = "HTTP $code · $detail"
                )
            )
            400 -> EngineFailure(
                FailureKind.REJECTED,
                AppError(
                    title = "翻译请求被拒绝",
                    message = detail ?: "服务不接受这次请求，可能目标语言代码不受支持。",
                    hint = "换一种目标语言再试；仍失败可改用 DeepL。",
                    retryable = false,
                    technical = "HTTP 400 · $detail"
                )
            )
            429 -> EngineFailure(
                FailureKind.RATE_LIMITED,
                AppError(
                    title = "翻译请求太频繁",
                    message = "免费通道按来源 IP 限流，短时间内请求过多。",
                    hint = "等一分钟再试；经常遇到的话建议在设置里配置 DeepL 备用通道。",
                    retryable = true,
                    technical = "HTTP 429"
                )
            )
            in 500..599 -> EngineFailure(
                FailureKind.UNAVAILABLE,
                AppError(
                    title = "微软翻译暂时不可用",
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
                    message = detail ?: "微软翻译返回 HTTP $code。",
                    hint = "可以稍后重试，或在设置里改用 DeepL。",
                    retryable = true,
                    technical = "HTTP $code · $detail"
                )
            )
        }
        return EngineOutcome.Fail(failure)
    }

    private fun badResponse(title: String, message: String?, hint: String?): EngineFailure =
        EngineFailure(
            FailureKind.UNAVAILABLE,
            AppError(
                title = title,
                message = message ?: "服务返回了无法识别的内容。",
                hint = hint,
                retryable = true
            )
        )

    companion object {
        /**
         * Undocumented endpoint used by the Edge browser. Kept in one place so a future upstream
         * change only has to be fixed here.
         */
        const val ENDPOINT = "https://edge.microsoft.com/translate/translatetext"

        private const val TIMEOUT_SECONDS = 30L
        private const val MAX_TEXTS_PER_REQUEST = 5
        /** The endpoint is undocumented; keep requests small instead of probing its ceiling. */
        private const val MAX_CHARS_PER_REQUEST = 9_000

        /** Required — without a browser UA the endpoint answers 400. */
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36 Edg/128.0.0.0"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
