package com.mailhub.app.mail

import com.mailhub.app.core.AppError
import java.io.FileNotFoundException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.mail.AuthenticationFailedException
import javax.mail.MessagingException
import javax.net.ssl.SSLException

enum class FailureStage { CONNECT, AUTH, SYNC, SEND, DRAFT, ATTACHMENT, UNKNOWN }

/**
 * Translates protocol exceptions into messages a normal person can act on.
 *
 * This is the single place where provider quirks (网易 IMAP ID, QQ 授权码, 微软基本认证停用)
 * become guidance instead of stack traces. Raw text is preserved in [AppError.technical] and
 * only revealed behind the "技术详情" disclosure.
 */
object MailErrors {

    fun from(
        t: Throwable,
        stage: FailureStage,
        provider: AccountType? = null,
        host: String? = null
    ): AppError {
        val raw = (t.message ?: "").lowercase()
        val detail = "${t.javaClass.simpleName}: ${t.message}"
        val providerHint = providerHint(provider)

        fun err(title: String, message: String, hint: String?, retry: Boolean = true) =
            AppError(title, message, hint, retry, detail)

        return when {
            // Android blocks socket I/O on the UI thread and the raw exception says nothing a
            // user can act on. Every protocol call is dispatched to IO now, so this only ever
            // means a code path regressed — say so instead of printing the class name.
            t is android.os.NetworkOnMainThreadException -> err(
                title = "操作被系统拦截",
                message = "这次网络请求发生在界面线程上，被 Android 直接拒绝了（没有发出任何数据）。",
                hint = "这不是账号或网络问题，请重试；若每次都出现，请把“设置 → 诊断日志”反馈给开发者。",
                retry = true
            )

            t is AuthenticationFailedException || raw.contains("authenticationfailed") ||
                raw.contains("authenticate failed") || raw.contains("invalid credentials") ||
                raw.contains("login failed") || raw.contains("auth failed") -> err(
                title = "登录被服务器拒绝",
                message = "服务器不接受当前的账号或密码。",
                hint = providerHint ?: "请检查账号密码；国内邮箱通常需要使用“授权码”而不是登录密码。"
            )

            raw.contains("unsafe login") || raw.contains("unsafe_login") -> err(
                title = "网易邮箱安全校验未通过",
                message = "服务器要求客户端先发送 IMAP ID 命令。",
                hint = "本应用会自动发送该命令；若仍失败，请在网易邮箱设置中确认已开启 IMAP 并重新生成授权码。"
            )

            raw.contains("too many") && (raw.contains("login") || raw.contains("connect")) -> err(
                title = "登录尝试过于频繁",
                message = "服务器暂时限制了该账号的登录频率。",
                hint = "请等待 10–30 分钟后再试，并确认没有其他客户端在反复重试。"
            )

            raw.contains("basic authentication") || raw.contains("basic auth") -> err(
                title = "服务器已停用基本身份验证",
                message = "该邮箱要求使用 OAuth2 授权登录。",
                hint = providerHint ?: "请返回账号设置，改用“使用 Microsoft 账号登录”。",
                retry = false
            )

            t is UnknownHostException || raw.contains("unknown host") -> err(
                title = "找不到邮件服务器",
                message = "域名解析失败${host?.let { "：$it" } ?: ""}。",
                hint = "请检查网络连接，或确认高级设置中的服务器地址拼写正确。"
            )

            t is SocketTimeoutException || raw.contains("timeout") -> err(
                title = "连接超时",
                message = "服务器在预期时间内没有响应。",
                hint = "可能是网络不稳定或端口被拦截；请切换网络后重试，或确认端口（IMAP 993 / SMTP 465 或 587）可用。"
            )

            t is ConnectException || raw.contains("connection refused") -> err(
                title = "无法建立连接",
                message = "服务器拒绝了连接请求。",
                hint = "请确认端口与加密方式匹配（SSL 用 993/465，STARTTLS 用 143/587）。"
            )

            // Mobile networks drop sockets mid-session ("Software caused connection abort",
            // "Connection reset by peer"…). The client already retries once on a fresh socket,
            // so this branch only shows up when the retry failed too.
            raw.contains("connection abort") || raw.contains("connection reset") ||
                raw.contains("broken pipe") || raw.contains("socket closed") ||
                raw.contains("connection closed") || raw.contains("unexpected end of file") ||
                t is java.io.EOFException || t is java.net.SocketException -> err(
                title = "连接被中断",
                message = "传输过程中与服务器的连接断开了，通常是网络切换、基站切换或服务器关闭了空闲连接。",
                hint = "客户端已自动换连接重试一次；仍然失败时请切换网络（例如从移动数据切到 Wi-Fi）后再试。"
            )

            t is SSLException || raw.contains("ssl") || raw.contains("certificate") ||
                raw.contains("certpathvalidator") -> err(
                title = "安全连接失败",
                message = "TLS 握手或证书校验未通过。",
                hint = "请确认加密方式选择正确；自建服务器请使用受信任的证书。"
            )

            t is FileNotFoundException -> err(
                title = "附件已被服务器清理",
                message = "该附件在服务器上不再存在。",
                hint = "邮件可能已被移动或删除，请刷新后重试。",
                retry = false
            )

            t is MessagingException && (raw.contains("folder is not open") || raw.contains("folder closed")) -> err(
                title = "会话已断开",
                message = "与服务器的连接在操作过程中中断。",
                hint = "点击重试即可重新建立连接。"
            )

            stage == FailureStage.DRAFT -> err(
                title = "草稿未保存",
                message = t.message?.take(160) ?: "服务器没有接受这次草稿存储。",
                hint = "草稿是存到服务器「草稿」文件夹的，需要联网且服务器允许新建邮件；" +
                    "如果邮箱已满或只读，请清理后再试。正文仍保留在写信页，不会丢。"
            )

            stage == FailureStage.SEND -> err(
                title = "发送失败",
                message = t.message?.take(160) ?: "SMTP 服务器返回错误。",
                hint = "请确认 SMTP 地址与端口正确，并检查发件人地址是否被服务器允许。"
            )

            stage == FailureStage.ATTACHMENT -> err(
                title = "附件下载失败",
                message = t.message?.take(160) ?: "读取附件内容时出错。",
                hint = "请重试；较大的附件在网络不稳定时更容易失败。"
            )

            else -> err(
                title = "邮件操作失败",
                message = t.message?.take(200) ?: "发生未知错误。",
                hint = "可以稍后重试；若持续出现，请在“设置 → 诊断日志”中查看详情。"
            )
        }
    }

    private fun providerHint(provider: AccountType?): String? = when (provider) {
        AccountType.QQ_MAIL ->
            "QQ 邮箱必须使用“授权码”：网页版邮箱 → 设置 → 账号 → 开启 IMAP/SMTP 后获取。"
        AccountType.NETEASE_163, AccountType.NETEASE_126, AccountType.NETEASE_YEAH ->
            "网易邮箱需先开启 IMAP/SMTP，并使用“客户端授权密码”，不能用网页登录密码。"
        AccountType.MICROSOFT_365, AccountType.OUTLOOK_COM ->
            "微软已停用密码登录，请改用“使用 Microsoft 账号登录”完成 OAuth2 授权。"
        AccountType.ZOHO_INTL, AccountType.ZOHO_CN ->
            "Zoho 需要应用专用密码（App Password），并确认管理员已允许 IMAP 访问。"
        AccountType.FEISHU_CN, AccountType.FEISHU_INTL ->
            "飞书/Lark 需要在邮箱设置中开启第三方客户端并生成专用密码。"
        AccountType.TENCENT_EXMAIL ->
            "腾讯企业邮需要使用客户端专用密码，并在管理后台开启 IMAP/SMTP。"
        else -> null
    }
}
