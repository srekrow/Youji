package com.mailhub.app.mail.oauth

import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.core.DiagLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Microsoft identity platform — OAuth2 **device code** flow.
 *
 * Why device code and not the authorization-code flow:
 *  * no redirect URI / custom scheme to register, no embedded browser juggling;
 *  * works for both work/school tenants and personal accounts (tenant = `common`);
 *  * a public client (no secret) is exactly what a mobile app should be;
 *  * the user simply types a short code on microsoft.com/devicelogin.
 *
 * The build ships with a public client id baked in ([com.mailhub.app.core.AppDefaults.MS_CLIENT_ID]),
 * so signing in needs no setup at all. Anyone using their own Azure registration can swap it in
 * 设置 → Microsoft 应用 ID; that field is the only place the id is edited.
 */
class MicrosoftAuth(private val http: OkHttpClient) {

    @Serializable
    data class DeviceCode(
        @SerialName("device_code") val deviceCode: String,
        @SerialName("user_code") val userCode: String,
        @SerialName("verification_uri") val verificationUri: String,
        @SerialName("expires_in") val expiresIn: Int = 900,
        val interval: Int = 5,
        val message: String? = null
    )

    @Serializable
    data class TokenSet(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600,
        val obtainedAt: Long = System.currentTimeMillis()
    ) {
        val expiresAt: Long get() = obtainedAt + expiresIn * 1000
        val isFresh: Boolean get() = expiresAt - 90_000 > System.currentTimeMillis()
    }

    @Serializable
    private data class TokenResponse(
        @SerialName("access_token") val accessToken: String? = null,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long? = null,
        val error: String? = null,
        @SerialName("error_description") val errorDescription: String? = null
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val scopes = listOf(
        "offline_access",
        "openid",
        "profile",
        "email",
        "https://outlook.office.com/IMAP.AccessAsUser.All",
        "https://outlook.office.com/SMTP.Send"
    ).joinToString(" ")

    suspend fun requestDeviceCode(clientId: String): AppResult<DeviceCode> = withContext(Dispatchers.IO) {
        try {
            val body = FormBody.Builder()
                .add("client_id", clientId)
                .add("scope", scopes)
                .build()
            val request = Request.Builder()
                .url("https://login.microsoftonline.com/common/oauth2/v2.0/devicecode")
                .post(body)
                .build()
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    AppResult.Err(
                        AppError(
                            title = "无法启动微软登录",
                            message = "身份平台返回 ${response.code}。",
                            hint = permissionHint(text)
                                ?: "请确认填写的应用（客户端）ID 正确，且已启用“允许公共客户端流”。",
                            technical = text.take(300)
                        )
                    )
                } else {
                    AppResult.Ok(json.decodeFromString<DeviceCode>(text))
                }
            }
        } catch (t: Throwable) {
            DiagLog.w("MSAuth", "device code request failed", t)
            AppResult.Err(AppError("网络错误", "无法连接微软登录服务。", "请检查网络后重试。", technical = t.message))
        }
    }

    /**
     * Polls the token endpoint until the user finishes signing in, honouring `interval`
     * and `slow_down` as required by the spec.
     */
    suspend fun pollForToken(
        clientId: String,
        device: DeviceCode,
        onTick: (secondsLeft: Int) -> Unit = {}
    ): AppResult<TokenSet> = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + device.expiresIn * 1000L
        var interval = device.interval.coerceAtLeast(5)

        suspend fun pollOnce(): AppResult<TokenSet>? {
            return try {
                val body = FormBody.Builder()
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                    .add("client_id", clientId)
                    .add("device_code", device.deviceCode)
                    .build()
                val request = Request.Builder()
                    .url("https://login.microsoftonline.com/common/oauth2/v2.0/token")
                    .post(body)
                    .build()
                http.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    val parsed = runCatching { json.decodeFromString<TokenResponse>(text) }.getOrNull()
                    if (parsed == null) {
                        return@use AppResult.Err(
                            AppError("登录失败", "无法解析身份平台响应。", technical = text.take(200))
                        )
                    }
                    if (parsed.accessToken != null) {
                        return@use AppResult.Ok(
                            TokenSet(
                                accessToken = parsed.accessToken,
                                refreshToken = parsed.refreshToken,
                                expiresIn = parsed.expiresIn ?: 3600
                            )
                        )
                    }
                    // null = "keep polling"
                    val outcome: AppResult<TokenSet>? = when (parsed.error) {
                        "authorization_pending" -> null
                        "slow_down" -> {
                            interval += 5
                            null
                        }
                        "authorization_declined" -> AppResult.Err(
                            AppError("已取消授权", "你在微软登录页面拒绝了本次授权。")
                        )
                        "expired_token" -> AppResult.Err(
                            AppError("设备码已过期", "请在 15 分钟内完成登录。", "重新点击登录获取新的设备码。")
                        )
                        null -> null
                        else -> AppResult.Err(
                            AppError(
                                "登录未完成",
                                parsed.errorDescription?.take(160) ?: "身份平台返回 ${parsed.error}。",
                                "请重试；若持续失败，请确认租户允许用户同意该应用。",
                                technical = text.take(300)
                            )
                        )
                    }
                    val specificHint = permissionHint(text)
                    if (outcome is AppResult.Err && specificHint != null) {
                        AppResult.Err(outcome.error.copy(hint = specificHint))
                    } else {
                        outcome
                    }
                }
            } catch (t: Throwable) {
                DiagLog.w("MSAuth", "token poll failed", t)
                AppResult.Err(
                    AppError("网络错误", "轮询授权状态时断网。", "请检查网络后重试。", technical = t.message)
                )
            }
        }

        while (System.currentTimeMillis() < deadline) {
            delay(interval * 1000L)
            onTick(((deadline - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0))
            val result = pollOnce()
            if (result != null) return@withContext result
        }
        AppResult.Err(AppError("登录超时", "设备码已过期。", "请重新点击登录。"))
    }

    suspend fun refresh(clientId: String, refreshToken: String): AppResult<TokenSet> =
        withContext(Dispatchers.IO) {
            try {
                val body = FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("client_id", clientId)
                    .add("refresh_token", refreshToken)
                    .add("scope", scopes)
                    .build()
                val request = Request.Builder()
                    .url("https://login.microsoftonline.com/common/oauth2/v2.0/token")
                    .post(body)
                    .build()
                http.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    val parsed = runCatching { json.decodeFromString<TokenResponse>(text) }.getOrNull()
                    if (response.isSuccessful && parsed?.accessToken != null) {
                        AppResult.Ok(
                            TokenSet(
                                accessToken = parsed.accessToken,
                                refreshToken = parsed.refreshToken ?: refreshToken,
                                expiresIn = parsed.expiresIn ?: 3600
                            )
                        )
                    } else {
                        AppResult.Err(
                            AppError(
                                "登录已过期",
                                "微软授权已失效，需要重新登录该账号。",
                                "在账号详情页选择“重新授权”。",
                                retryable = false,
                                technical = (parsed?.errorDescription ?: text).take(300)
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                AppResult.Err(
                    AppError("网络错误", "刷新授权时连接失败。", "请检查网络后重试。", technical = t.message)
                )
            }
        }

    fun encode(tokens: TokenSet): String = json.encodeToString(TokenSet.serializer(), tokens)

    fun decode(raw: String): TokenSet? = runCatching {
        json.decodeFromString(TokenSet.serializer(), raw)
    }.getOrNull()

    /**
     * Maps the identity platform's own error codes to the exact portal switch to flip.
     *
     * The one that catches everybody: granted `IMAP.AccessAsUser.All` / `SMTP.Send` on the
     * Microsoft Graph API instead of on Office 365 Exchange Online. The app then cannot get a
     * token for the outlook.office.com resource at all (or gets one without the scopes), and
     * IMAP/SMTP both answer "authentication failed".
     */
    private fun permissionHint(raw: String): String? = when {
        raw.contains("AADSTS65001") || raw.contains("invalid_scope") ||
            raw.contains("AADSTS65004") || raw.contains("consent") ->
            "应用还没有拿到邮件协议权限。请在 Entra 门户 → 应用 → API 权限 → 添加权限 → " +
                "搜索并选择“Office 365 Exchange Online”（不是 Microsoft Graph），勾选 " +
                "IMAP.AccessAsUser.All 与 SMTP.Send，然后点“代表组织授予管理员同意”。"
        raw.contains("AADSTS7000218") || raw.contains("AADSTS7000215") ->
            "该应用被当成机密客户端。请到“身份验证”页启用“允许公共客户端流”，设备码流程不需要客户端密码。"
        raw.contains("AADSTS50020") || raw.contains("AADSTS50034") ->
            "这个微软账号不在该应用支持的账户类型内。应用注册的“支持的账户类型”需包含“任何组织目录中的账户和个人 Microsoft 账户”。"
        raw.contains("AADSTS700016") ->
            "找不到这个应用 ID。请核对“设置 → Microsoft 应用 ID”是否填了正确的应用程序(客户端) ID。"
        else -> null
    }

    /**
     * Reads the access token's own claims so a failed IMAP/SMTP login can say *which* switch is
     * wrong instead of "authentication failed".
     *
     * The classic failure is granting `IMAP.AccessAsUser.All` / `SMTP.Send` on the **Microsoft
     * Graph** API rather than on **Office 365 Exchange Online**. Sign-in then succeeds and the
     * token looks fine, but it carries no `IMAP`/`SMTP` scope for the outlook.office.com resource,
     * so Exchange rejects both the IMAP `AUTHENTICATE XOAUTH2` and the SMTP login.
     *
     * Access tokens are JWTs, so this is a local base64 decode — no network, no signature check
     * (we are not validating the token, only describing it).
     */
    fun diagnose(accessToken: String): String {
        val claims = decodeClaims(accessToken)
            ?: return "令牌诊断：无法解析访问令牌（不是 JWT，或已被截断）。"

        val audience = claims["aud"]?.let { element ->
            when (element) {
                is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(",")
                else -> (element as? JsonPrimitive)?.contentOrNull
            }
        }
        val scopes = ((claims["scp"] as? JsonPrimitive)?.contentOrNull
            ?: (claims["roles"] as? JsonPrimitive)?.contentOrNull)
            ?.split(' ', ',')
            ?.filter { it.isNotBlank() }
            .orEmpty()

        val problems = buildList {
            if (audience == null) add("令牌没有 aud 声明")
            else if (!audience.contains("outlook", ignoreCase = true)) {
                add("受众是 $audience，IMAP/SMTP 需要 outlook.office.com")
            }
            if (scopes.isNotEmpty() && scopes.none { it.contains("IMAP", ignoreCase = true) }) {
                add("缺少 IMAP.AccessAsUser.All")
            }
            if (scopes.isNotEmpty() && scopes.none { it.contains("SMTP", ignoreCase = true) }) {
                add("缺少 SMTP.Send")
            }
        }

        return buildString {
            append("令牌诊断：aud=").append(audience ?: "未知")
            append("；scope=").append(if (scopes.isEmpty()) "（无）" else scopes.joinToString(" "))
            append(
                if (problems.isEmpty()) "；令牌权限看起来正确，问题更可能在服务器端开关（IMAP 未启用 / SMTP AUTH 已关闭）"
                else "；⚠ " + problems.joinToString("；")
            )
        }
    }

    private fun decodeClaims(accessToken: String): JsonObject? = runCatching {
        val payload = accessToken.split('.').getOrNull(1) ?: return@runCatching null
        val bytes = android.util.Base64.decode(
            payload,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
        )
        json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as? JsonObject
    }.getOrNull()
}
