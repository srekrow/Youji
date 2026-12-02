package com.mailhub.app.ui.compose

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.ContactEntity
import com.mailhub.app.data.repo.MailRepository
import com.mailhub.app.ui.ComposeDraft
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ComposeUi(
    val accountId: String = "",
    val to: String = "",
    val cc: String = "",
    val bcc: String = "",
    val subject: String = "",
    val body: String = "",
    val attachments: List<File> = emptyList(),
    val sending: Boolean = false,
    val error: AppError? = null,
    /** Non-blocking hint from a share hand-off (e.g. "有 1 个文件没能读取"). */
    val notice: String? = null,
    val sent: Boolean = false,
    val showCcBcc: Boolean = false,
    val savingDraft: Boolean = false,
    /** Server-side draft this screen is editing; replaced on save, deleted on send. */
    val draftMessageId: String? = null
)

class ComposeViewModel(
    private val repo: MailRepository,
    initialAccountId: String?,
    initialTo: String?,
    initialSubject: String?
) : ViewModel() {

    val accounts: StateFlow<List<AccountEntity>> = repo.accounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // A draft seeded by an external share ("send this photo by mail").
    private val shared = ComposeDraft.take()

    private val _ui = MutableStateFlow(
        ComposeUi(
            accountId = initialAccountId.orEmpty().ifBlank { shared?.accountId.orEmpty() },
            to = initialTo.orEmpty().ifBlank { shared?.to.orEmpty() },
            cc = shared?.cc.orEmpty(),
            subject = initialSubject?.takeIf { it.isNotBlank() }.orEmpty()
                .ifBlank { shared?.subject.orEmpty() },
            body = shared?.body.orEmpty(),
            attachments = shared?.files.orEmpty(),
            notice = shared?.notice,
            draftMessageId = shared?.draftMessageId
        )
    )
    val ui: StateFlow<ComposeUi> = _ui.asStateFlow()

    /** Whole address book, for the picker sheet and the "already saved" marker. */
    val allContacts: StateFlow<List<ContactEntity>> = repo.contactList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val recipientQuery = MutableStateFlow(recipientToken(_ui.value.to))

    /**
     * Candidates shown under the 收件人 field.
     *
     * A blank query returns the addresses used most recently — that is the whole point of the
     * feature: opening a new mail and tapping a name should be faster than typing anything.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val suggestions: StateFlow<List<ContactEntity>> = recipientQuery
        .flatMapLatest { query -> repo.suggestContacts(query, if (query.isBlank()) 5 else 8) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectAccount(id: String) = update { copy(accountId = id) }

    fun setTo(value: String) {
        update { copy(to = value) }
        recipientQuery.value = recipientToken(value)
    }

    fun setCc(value: String) = update { copy(cc = value) }
    fun setBcc(value: String) = update { copy(bcc = value) }
    fun setSubject(value: String) = update { copy(subject = value) }
    fun setBody(value: String) = update { copy(body = value) }
    fun toggleCcBcc() = update { copy(showCcBcc = !showCcBcc) }
    fun dismissError() = update { copy(error = null) }
    fun dismissNotice() = update { copy(notice = null) }

    /** Appends one address, replacing whatever fragment was half-typed. */
    fun addRecipient(email: String) {
        if (email.isBlank()) return
        update { copy(to = appendRecipient(to, email)) }
        recipientQuery.value = ""
    }

    /** Multi-select from the picker sheet — one state update, one recomposition. */
    fun addRecipients(emails: List<String>) {
        if (emails.isEmpty()) return
        var text = _ui.value.to
        emails.forEach { text = appendRecipient(text, it) }
        update { copy(to = text) }
        recipientQuery.value = ""
    }

    /**
     * Saves an address the user typed but never wrote to — the second half of "quick add":
     * completing from the address book, and putting a new person into it without leaving the
     * compose screen.
     */
    fun rememberAddress(email: String, name: String? = null) {
        val clean = email.trim().trim('<', '>')
        if (clean.isBlank()) return
        viewModelScope.launch {
            val problem = repo.saveContact(null, name, clean)
            if (problem != null) {
                update { copy(error = AppError("联系人没有保存", problem, retryable = false)) }
            } else {
                update { copy(notice = "已加入联系人：$clean") }
            }
        }
    }


    /**
     * What the error banner's 重试 should re-run.
     *
     * The banner used to be wired straight to [send], so a failed 保存草稿 offered "重试" and then
     * *sent* the mail — the worst possible outcome for a mis-click.
     */
    private var lastAttempt: (() -> Unit)? = null

    fun retryLastAction() {
        lastAttempt?.invoke()
    }

    fun attach(file: File) {
        update { copy(attachments = attachments + file) }
    }

    fun removeAttachment(file: File) {
        update { copy(attachments = attachments - file) }
    }

    fun removeAllAttachments() = update { copy(attachments = emptyList()) }

    fun send() {
        val current = _ui.value
        val accountId = current.accountId.ifBlank { accounts.value.firstOrNull()?.id.orEmpty() }
        lastAttempt = ::send
        if (accountId.isBlank()) {
            update { copy(error = AppError("没有可用的发件账号", "请先添加一个邮箱账号。", retryable = false)) }
            return
        }
        if (current.to.isBlank()) {
            update { copy(error = AppError("缺少收件人", "请填写至少一个收件人地址。", retryable = false)) }
            return
        }
        viewModelScope.launch {
            _ui.value = _ui.value.copy(sending = true, error = null, accountId = accountId)
            val outcome = runCatching {
                repo.send(
                    accountId = accountId,
                    to = _ui.value.to,
                    cc = _ui.value.cc,
                    bcc = _ui.value.bcc,
                    subject = _ui.value.subject,
                    body = _ui.value.body,
                    attachments = _ui.value.attachments
                )
            }.getOrElse { t ->
                AppResult.Err(
                    AppError(
                        title = "发送失败",
                        message = t.message?.take(160) ?: "发送过程中出现未预期的错误。",
                        hint = "邮件没有被确认送达，请重试；正文与附件仍在写信页。",
                        technical = "${t.javaClass.simpleName}: ${t.message}"
                    )
                )
            }
            when (outcome) {
                is AppResult.Ok -> {
                    val previousDraft = _ui.value.draftMessageId
                    _ui.value = _ui.value.copy(sending = false, sent = true)
                    // The mail is on its way; the stored draft is now obsolete. Deleted on the
                    // engine's scope because this screen is about to be popped.
                    if (previousDraft != null) repo.engine.discardDraftLater(previousDraft)
                }
                is AppResult.Err -> _ui.value = _ui.value.copy(sending = false, error = outcome.error)
            }
        }
    }

    /**
     * Stores the draft on the server so a half-written mail survives leaving the app — and is
     * visible in the 草稿 folder and on other clients. Saving again replaces the same draft
     * instead of piling up copies.
     */
    fun saveDraft() {
        val current = _ui.value
        val accountId = current.accountId.ifBlank { accounts.value.firstOrNull()?.id.orEmpty() }
        lastAttempt = ::saveDraft
        if (accountId.isBlank()) {
            update { copy(error = AppError("没有可用的发件账号", "请先添加一个邮箱账号。", retryable = false)) }
            return
        }
        if (current.to.isBlank() && current.subject.isBlank() &&
            current.body.isBlank() && current.attachments.isEmpty()
        ) {
            update { copy(error = AppError("草稿是空的", "写一点内容再保存。", retryable = false)) }
            return
        }
        viewModelScope.launch {
            _ui.value = _ui.value.copy(savingDraft = true, error = null, accountId = accountId)
            // The engine reports protocol failures as values; this guard is only for anything
            // unexpected (a cancelled scope, a local IO error) so the button can never stay stuck
            // on "保存中" and the text stays in the box either way.
            val result = runCatching {
                repo.saveDraft(
                    accountId = accountId,
                    draftMessageId = _ui.value.draftMessageId,
                    to = _ui.value.to,
                    cc = _ui.value.cc,
                    bcc = _ui.value.bcc,
                    subject = _ui.value.subject,
                    body = _ui.value.body,
                    attachments = _ui.value.attachments
                )
            }.getOrElse { t ->
                AppResult.Err(
                    AppError(
                        title = "草稿未保存",
                        message = t.message?.take(160) ?: "本地写入草稿时出错。",
                        hint = "内容仍在写信页；请重试，或先复制正文。",
                        technical = "${t.javaClass.simpleName}: ${t.message}"
                    )
                )
            }
            _ui.value = when (result) {
                is AppResult.Ok -> {
                    val savedId = result.value.ifBlank { _ui.value.draftMessageId.orEmpty() }
                    _ui.value.copy(
                        savingDraft = false,
                        draftMessageId = savedId.takeIf { it.isNotBlank() },
                        notice = "草稿已保存到服务器「草稿」文件夹。"
                    )
                }
                is AppResult.Err -> _ui.value.copy(savingDraft = false, error = result.error)
            }
        }
    }

    private fun update(block: ComposeUi.() -> ComposeUi) {
        _ui.value = _ui.value.block()
    }
}
