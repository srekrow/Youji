package com.mailhub.app.core

import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Generic fallback mapper for non-mail failures (file IO, WebDAV, JSON...).
 * Mail-specific failures go through @see com.mailhub.app.mail.MailErrors.
 */
object AppErrors {

    fun from(t: Throwable): AppError {
        val detail = "${t.javaClass.simpleName}: ${t.message}"
        return when (t) {
            is UnknownHostException -> AppError(
                title = "网络不可用",
                message = "域名解析失败。",
                hint = "请检查网络连接后重试。",
                technical = detail
            )
            is SocketTimeoutException -> AppError(
                title = "网络超时",
                message = "服务器响应超时。",
                hint = "请切换网络后重试。",
                technical = detail
            )
            is SecurityException -> AppError(
                title = "权限不足",
                message = "系统拒绝了该操作。",
                hint = "请检查应用权限设置。",
                retryable = false,
                technical = detail
            )
            is java.io.IOException -> AppError(
                title = "读写失败",
                message = t.message?.take(160) ?: "本地文件操作失败。",
                hint = "请确认存储空间充足后重试。",
                technical = detail
            )
            else -> AppError(
                title = "操作失败",
                message = t.message?.take(200) ?: "发生未知错误。",
                hint = "可以稍后重试；若持续出现，请在“设置 → 诊断日志”查看详情。",
                technical = detail
            )
        }
    }
}
