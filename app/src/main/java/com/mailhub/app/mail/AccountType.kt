package com.mailhub.app.mail

/** Socket security used for IMAP/SMTP. */
enum class TransportSecurity(val label: String) {
    SSL("SSL/TLS"),
    STARTTLS("STARTTLS"),
    NONE("无加密（不推荐）");

    companion object {
        fun fromName(name: String?): TransportSecurity =
            entries.firstOrNull { it.name == name } ?: SSL
    }
}

/**
 * How an account proves who it is.
 *
 * - [OAUTH2_DEVICE_CODE] — modern auth, no password stored, refresh token in the Keystore vault.
 * - [APP_PASSWORD] — provider-issued app password / 授权码 (QQ、网易、Zoho、飞书).
 * - [PASSWORD] — plain mailbox password (self-hosted / custom).
 */
enum class AuthKind(val label: String) {
    OAUTH2_DEVICE_CODE("OAuth2 授权登录"),
    APP_PASSWORD("授权码 / 应用专用密码"),
    PASSWORD("邮箱密码");

    companion object {
        fun fromName(name: String?): AuthKind =
            entries.firstOrNull { it.name == name } ?: PASSWORD
    }
}

enum class ProviderCategory(val label: String) {
    MICROSOFT("微软"),
    CHINA("国内服务商"),
    INTERNATIONAL("国际服务商"),
    CUSTOM("其他")
}

/**
 * Provider presets.
 *
 * Hosts and ports come from each provider's published client-configuration docs. For
 * enterprises on a custom domain the IMAP host is frequently `imap.<your-domain>`; every
 * preset field is therefore editable in the "高级设置" step instead of being hard-coded.
 */
enum class AccountType(
    val label: String,
    val shortLabel: String,
    val category: ProviderCategory,
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: TransportSecurity,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: TransportSecurity,
    val authKind: AuthKind,
    val imapIdRequired: Boolean,
    val brandColor: Long,
    val summary: String,
    val setupSteps: List<String>,
    val credentialLabel: String = "密码"
) {
    MICROSOFT_365(
        label = "Microsoft 365 工作邮箱",
        shortLabel = "Microsoft 365",
        category = ProviderCategory.MICROSOFT,
        imapHost = "outlook.office365.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.office365.com",
        smtpPort = 587,
        smtpSecurity = TransportSecurity.STARTTLS,
        authKind = AuthKind.OAUTH2_DEVICE_CODE,
        imapIdRequired = false,
        brandColor = 0xFF0F6CBD,
        summary = "微软已在 2022 年停用基本身份验证，必须使用 OAuth2 授权。",
        setupSteps = listOf(
            "2020 年后新建的租户默认关闭 SMTP AUTH：管理员需在 M365 管理中心 → 用户 → 邮件 → " +
                "管理电子邮件应用里勾选“经过身份验证的 SMTP”（或 Set-CASMailbox -SmtpClientAuthenticationDisabled \$false）。",
            "点“使用 Microsoft 账号登录”，在浏览器中输入设备码完成授权。",
            "若组织限制第三方应用，需要管理员同意该应用；条件访问策略也不能拦截旧版身份验证协议。"
        ),
        credentialLabel = "应用密码（可选）"
    ),
    OUTLOOK_COM(
        label = "Outlook.com / Hotmail",
        shortLabel = "Outlook",
        category = ProviderCategory.MICROSOFT,
        // 微软官方设置页给出的 IMAP 主机就是 outlook.office365.com（imap-mail.outlook.com 只服务
        // 旧的基本认证，不宣告 XOAUTH2，用它做 OAuth2 登录会直接失败）。SMTP 官方表里写的是
        // smtp-mail.outlook.com:587，同一套 Exchange Online 服务，这里用 smtp.office365.com，
        // 与微软 OAuth2 文档一致；两者都可在“高级设置”里改。
        imapHost = "outlook.office365.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.office365.com",
        smtpPort = 587,
        smtpSecurity = TransportSecurity.STARTTLS,
        authKind = AuthKind.OAUTH2_DEVICE_CODE,
        imapIdRequired = false,
        brandColor = 0xFF0078D4,
        summary = "Outlook.com 已强制 OAuth2；IMAP 默认关闭，需要先在网页版设置里打开。",
        setupSteps = listOf(
            "网页版 Outlook → 设置 → 邮件 → 转发和 IMAP → 打开“允许设备和应用使用 IMAP”。",
            "点“使用 Microsoft 账号登录”，按提示输入设备码完成授权。",
            "应用注册必须在“Office 365 Exchange Online”下授予 IMAP.AccessAsUser.All 与 SMTP.Send，" +
                "加在 Microsoft Graph 下无效。"
        ),
        credentialLabel = "应用密码（可选）"
    ),
    FEISHU_CN(
        label = "飞书邮箱（中国版）",
        shortLabel = "飞书",
        category = ProviderCategory.CHINA,
        imapHost = "imap.feishu.cn",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.feishu.cn",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFF3370FF,
        summary = "需在飞书邮箱设置中开启 IMAP/SMTP 并生成专用密码。",
        setupSteps = listOf(
            "飞书邮箱 → 设置 → 第三方客户端 → 开启 IMAP/SMTP 服务。",
            "生成“客户端专用密码”，用它代替登录密码。",
            "企业自定义域名邮箱的服务器地址可能是 imap.<你的域名>，可在高级设置修改。"
        ),
        credentialLabel = "客户端专用密码"
    ),
    FEISHU_INTL(
        label = "飞书邮箱 / Lark（国际版）",
        shortLabel = "Lark",
        category = ProviderCategory.INTERNATIONAL,
        imapHost = "imap.larksuite.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.larksuite.com",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFF00B4D8,
        summary = "Lark 国际版同样使用专用密码；企业域名邮箱请以管理员提供的服务器为准。",
        setupSteps = listOf(
            "Lark Mail → Settings → Third-party clients → 开启 IMAP/SMTP。",
            "生成 app password 并用它登录。",
            "若连接失败，请在高级设置把服务器改为 imap.<你的域名> / smtp.<你的域名>。"
        ),
        credentialLabel = "App password"
    ),
    QQ_MAIL(
        label = "QQ 邮箱",
        shortLabel = "QQ 邮箱",
        category = ProviderCategory.CHINA,
        imapHost = "imap.qq.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.qq.com",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFF12B7F5,
        summary = "必须使用“授权码”登录，QQ 密码无效。",
        setupSteps = listOf(
            "网页版 QQ 邮箱 → 设置 → 账号 → 开启 IMAP/SMTP 服务。",
            "按提示短信验证后获得 16 位授权码。",
            "把授权码填入密码栏（不是 QQ 登录密码）。"
        ),
        credentialLabel = "授权码"
    ),
    TENCENT_EXMAIL(
        label = "腾讯企业邮",
        shortLabel = "企业邮",
        category = ProviderCategory.CHINA,
        imapHost = "imap.exmail.qq.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.exmail.qq.com",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFF1D4ED8,
        summary = "企业邮需在管理后台开启 IMAP/SMTP，并使用客户端专用密码。",
        setupSteps = listOf(
            "企业微信/腾讯企业邮管理后台 → 安全设置 → 开启 IMAP/SMTP。",
            "在个人设置中生成客户端专用密码。",
            "若域名邮箱已绑定企业微信，请使用完整邮箱地址登录。"
        ),
        credentialLabel = "客户端专用密码"
    ),
    NETEASE_163(
        label = "网易 163 邮箱",
        shortLabel = "163",
        category = ProviderCategory.CHINA,
        imapHost = "imap.163.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.163.com",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = true,
        brandColor = 0xFFD93025,
        summary = "需要授权码；网易要求客户端在登录后发送 IMAP ID 命令，否则报 “Unsafe Login”。",
        setupSteps = listOf(
            "网页版邮箱 → 设置 → POP3/SMTP/IMAP → 开启 IMAP/SMTP。",
            "新增“客户端授权密码”，用它作为密码。",
            "本应用会在登录后自动发送 IMAP ID 命令，无需手动处理。"
        ),
        credentialLabel = "授权码"
    ),
    NETEASE_126(
        label = "网易 126 邮箱",
        shortLabel = "126",
        category = ProviderCategory.CHINA,
        imapHost = "imap.126.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.126.com",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = true,
        brandColor = 0xFFB3261E,
        summary = "与 163 相同：必须使用授权码，并自动发送 IMAP ID。",
        setupSteps = listOf(
            "网页版邮箱 → 设置 → POP3/SMTP/IMAP → 开启 IMAP/SMTP。",
            "生成客户端授权密码。",
            "本应用会自动处理网易的 IMAP ID 校验。"
        ),
        credentialLabel = "授权码"
    ),
    NETEASE_YEAH(
        label = "网易 yeah.net 邮箱",
        shortLabel = "yeah",
        category = ProviderCategory.CHINA,
        imapHost = "imap.yeah.net",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.yeah.net",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = true,
        brandColor = 0xFFE8590C,
        summary = "网易系邮箱，使用授权码并自动完成 IMAP ID 校验。",
        setupSteps = listOf(
            "开启 IMAP/SMTP 并生成授权码。",
            "用授权码登录即可。"
        ),
        credentialLabel = "授权码"
    ),
    ALIYUN_MAIL(
        label = "阿里邮箱",
        shortLabel = "阿里邮箱",
        category = ProviderCategory.CHINA,
        imapHost = "imap.aliyun.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.aliyun.com",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFFFF6A00,
        summary = "阿里邮箱默认开启 IMAP；企业版请确认管理员已允许客户端登录。",
        setupSteps = listOf(
            "使用完整邮箱地址 + 登录密码。",
            "若开启了三方客户端限制，请在网页版生成专用密码。"
        )
    ),
    ZOHO_INTL(
        label = "Zoho Mail（国际版）",
        shortLabel = "Zoho",
        category = ProviderCategory.INTERNATIONAL,
        imapHost = "imap.zoho.com",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.zoho.com",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFFE42527,
        summary = "需在 Zoho 账号安全设置中生成 App Password（两步验证账号必须使用）。",
        setupSteps = listOf(
            "Zoho Accounts → Security → App Passwords → 生成。",
            "若使用自定义域名，服务器可用 imap.zoho.com / smtp.zoho.com。",
            "企业版需管理员在 Mail Admin 中允许 IMAP。"
        ),
        credentialLabel = "App password"
    ),
    ZOHO_CN(
        label = "Zoho Mail（中国版）",
        shortLabel = "Zoho CN",
        category = ProviderCategory.CHINA,
        imapHost = "imap.zoho.com.cn",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "smtp.zoho.com.cn",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.APP_PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFFC62828,
        summary = "中国版使用 zoho.com.cn 站点，同样建议使用应用专用密码。",
        setupSteps = listOf(
            "在 zoho.com.cn 账号安全中心生成应用专用密码。",
            "服务器：imap.zoho.com.cn / smtp.zoho.com.cn（端口 993 / 465）。"
        ),
        credentialLabel = "应用专用密码"
    ),
    CUSTOM(
        label = "自定义 / 企业邮箱",
        shortLabel = "自定义",
        category = ProviderCategory.CUSTOM,
        imapHost = "",
        imapPort = 993,
        imapSecurity = TransportSecurity.SSL,
        smtpHost = "",
        smtpPort = 465,
        smtpSecurity = TransportSecurity.SSL,
        authKind = AuthKind.PASSWORD,
        imapIdRequired = false,
        brandColor = 0xFF6B7280,
        summary = "填入服务商提供的 IMAP / SMTP 地址，支持 SSL、STARTTLS 与无加密。",
        setupSteps = listOf(
            "向邮箱管理员索取 IMAP/SMTP 服务器地址与端口。",
            "常见：IMAP 993(SSL) / SMTP 465(SSL) 或 587(STARTTLS)。",
            "若服务器使用自签证书，请让管理员更换为受信任证书。"
        )
    );

    val supportsOAuth: Boolean get() = authKind == AuthKind.OAUTH2_DEVICE_CODE

    companion object {
        fun fromName(name: String?): AccountType =
            entries.firstOrNull { it.name == name } ?: CUSTOM
    }
}
