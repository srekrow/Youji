package com.mailhub.app.mail

import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.mail.oauth.MicrosoftAuth

/** Typed view over the persisted account row. */
val AccountEntity.accountType: AccountType
    get() = AccountType.fromName(type)

val AccountEntity.auth: AuthKind
    get() = AuthKind.fromName(authKind)

fun AccountEntity.serverConfig(): MailServerConfig = MailServerConfig(
    imapHost = imapHost,
    imapPort = imapPort,
    imapSecurity = TransportSecurity.fromName(imapSecurity),
    smtpHost = smtpHost,
    smtpPort = smtpPort,
    smtpSecurity = TransportSecurity.fromName(smtpSecurity),
    imapIdRequired = imapIdRequired
)

/**
 * Everything the "添加账号" wizard collects. Kept separate from the entity so the UI can
 * build/validate a draft before anything is persisted or any secret is written.
 */
data class AccountDraft(
    val type: AccountType,
    val email: String,
    val displayName: String = "",
    val userName: String = "",
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: TransportSecurity,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: TransportSecurity,
    val authKind: AuthKind,
    val credential: String = "",
    val oauthTokens: MicrosoftAuth.TokenSet? = null,
    val imapIdRequired: Boolean = false,
    val signature: String = "",
    val colorSeed: Int = 0
) {
    fun toServerConfig(): MailServerConfig = MailServerConfig(
        imapHost = imapHost.trim(),
        imapPort = imapPort,
        imapSecurity = imapSecurity,
        smtpHost = smtpHost.trim(),
        smtpPort = smtpPort,
        smtpSecurity = smtpSecurity,
        imapIdRequired = imapIdRequired
    )

    fun validate(): List<String> = buildList {
        if (email.isBlank() || !email.contains('@')) add("请填写完整的邮箱地址")
        if (imapHost.isBlank()) add("请填写 IMAP 服务器地址")
        if (smtpHost.isBlank()) add("请填写 SMTP 服务器地址")
        if (imapPort !in 1..65535) add("IMAP 端口不合法")
        if (smtpPort !in 1..65535) add("SMTP 端口不合法")
        if (authKind == AuthKind.OAUTH2_DEVICE_CODE) {
            if (oauthTokens == null) add("请先完成 Microsoft 账号授权")
        } else if (credential.isBlank()) {
            add("请填写${if (authKind == AuthKind.APP_PASSWORD) "授权码" else "密码"}")
        }
    }

    companion object {
        fun fromPreset(type: AccountType): AccountDraft = AccountDraft(
            type = type,
            email = "",
            imapHost = type.imapHost,
            imapPort = type.imapPort,
            imapSecurity = type.imapSecurity,
            smtpHost = type.smtpHost,
            smtpPort = type.smtpPort,
            smtpSecurity = type.smtpSecurity,
            authKind = type.authKind,
            imapIdRequired = type.imapIdRequired
        )
    }
}
