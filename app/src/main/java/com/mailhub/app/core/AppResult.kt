package com.mailhub.app.core

/**
 * A user-facing error model. Every failure that can reach the UI is converted into
 * this shape so screens never have to interpret raw exceptions.
 *
 * @param title short headline, e.g. "无法连接 IMAP 服务器"
 * @param message what happened, in plain language
 * @param hint actionable next step shown below the message
 * @param retryable whether the UI should offer a "重试" affordance
 * @param technical raw detail, collapsed by default (progressive disclosure)
 */
data class AppError(
    val title: String,
    val message: String,
    val hint: String? = null,
    val retryable: Boolean = true,
    val technical: String? = null
) {
    fun withTechnical(detail: String?): AppError = copy(technical = detail ?: technical)
}

sealed interface AppResult<out T> {
    data class Ok<T>(val value: T) : AppResult<T>
    data class Err(val error: AppError) : AppResult<Nothing>
}

inline fun <T> runCatchingApp(block: () -> T): AppResult<T> =
    try {
        AppResult.Ok(block())
    } catch (t: Throwable) {
        AppResult.Err(AppErrors.from(t))
    }

fun <T> AppResult<T>.getOrNull(): T? = (this as? AppResult.Ok)?.value

fun <T> AppResult<T>.errorOrNull(): AppError? = (this as? AppResult.Err)?.error
