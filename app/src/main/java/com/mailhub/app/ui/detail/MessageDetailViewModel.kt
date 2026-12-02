package com.mailhub.app.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.AttachmentEntity
import com.mailhub.app.data.entity.MessageEntity
import com.mailhub.app.data.repo.MailRepository
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MessageDetailViewModel(
    private val repo: MailRepository,
    private val messageId: String
) : ViewModel() {

    val message: StateFlow<MessageEntity?> = repo.message(messageId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val attachments: StateFlow<List<AttachmentEntity>> = repo.attachmentsForMessage(messageId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val account: StateFlow<AccountEntity?> = message
        .flatMapLatest { msg -> msg?.let { repo.account(it.accountId) } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Folders of this message's own account — the only valid move targets. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val folders: StateFlow<List<com.mailhub.app.data.entity.FolderEntity>> = message
        .flatMapLatest { msg -> msg?.let { repo.folders(it.accountId) } ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<AppError?>(null)
    val error: StateFlow<AppError?> = _error.asStateFlow()

    private val _downloading = MutableStateFlow<String?>(null)
    val downloading: StateFlow<String?> = _downloading.asStateFlow()

    private val _preview = MutableStateFlow<PreviewState>(PreviewState.None)
    val preview: StateFlow<PreviewState> = _preview.asStateFlow()

    private val _deleting = MutableStateFlow(false)
    val deleting: StateFlow<Boolean> = _deleting.asStateFlow()

    private val _moving = MutableStateFlow(false)
    val moving: StateFlow<Boolean> = _moving.asStateFlow()

    private val _archiving = MutableStateFlow(false)
    val archiving: StateFlow<Boolean> = _archiving.asStateFlow()

    private val _loadingDraft = MutableStateFlow(false)
    val loadingDraft: StateFlow<Boolean> = _loadingDraft.asStateFlow()

    private val _translation = MutableStateFlow<TranslationState>(TranslationState.None)
    val translation: StateFlow<TranslationState> = _translation.asStateFlow()

    /** True while the reader shows the translation instead of the original body. */
    private val _showTranslation = MutableStateFlow(false)
    val showTranslation: StateFlow<Boolean> = _showTranslation.asStateFlow()

    /**
     * What the error banner's 重试 should re-run. Reloading the body after a failed translation
     * would look like a retry but never translate anything.
     */
    private var retryAction: (() -> Unit)? = null

    /** True when the open message sits in the account's Drafts folder. */
    val isDraft: Boolean
        get() {
            val current = message.value ?: return false
            return folders.value.any {
                it.path == current.folderPath && it.role == com.mailhub.app.mail.FolderRoles.DRAFTS
            }
        }

    /** True when the body came from the local cache, so the UI can say so. */
    val fromCache: Boolean
        get() = message.value?.let { it.bodyLoaded && (it.bodyHtml != null || it.bodyText != null) } == true

    init {
        load()
    }

    fun load(forceRefresh: Boolean = false) {
        retryAction = { load(forceRefresh) }
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            when (val result = repo.openMessage(messageId, forceRefresh)) {
                is AppResult.Ok -> Unit
                is AppResult.Err -> _error.value = result.error
            }
            _loading.value = false
        }
    }

    /** Re-reads the body from the server even though a cached copy exists. */
    fun reload() = load(forceRefresh = true)

    fun retryLastFailure() {
        val action = retryAction
        if (action != null) action() else reload()
    }

    /**
     * Translates the body through whichever channel is configured — the keyless Microsoft one by
     * default, DeepL as a fallback.
     *
     * The plain-text body is what gets translated (HTML is flattened first), so formatting is
     * lost in the translated view — that is the trade-off for readable, accurately translated
     * prose instead of machine-translated markup.
     */
    fun translate(target: String? = null) {
        if (_translation.value is TranslationState.Loading) return
        val msg = message.value ?: return
        val source = msg.bodyText?.takeIf { it.isNotBlank() }
            ?: htmlToPlain(msg.bodyHtml).takeIf { it.isNotBlank() }
            ?: msg.snippet.orEmpty()
        retryAction = { translate(target) }
        viewModelScope.launch {
            _translation.value = TranslationState.Loading
            _error.value = null
            when (val result = repo.translateText(source, target)) {
                is AppResult.Ok -> {
                    _translation.value = TranslationState.Done(result.value)
                    _showTranslation.value = true
                }
                is AppResult.Err -> {
                    _translation.value = TranslationState.None
                    _error.value = result.error
                }
            }
        }
    }

    fun toggleTranslation() {
        if (_translation.value is TranslationState.Done) {
            _showTranslation.value = !_showTranslation.value
        }
    }

    fun dismissTranslation() {
        _translation.value = TranslationState.None
        _showTranslation.value = false
    }

    /**
     * Server-first delete. [onDeleted] only runs after the IMAP \Deleted + EXPUNGE succeeded —
     * the reader then returns to the list instead of sliding to a neighbouring message.
     */
    fun delete(onDeleted: () -> Unit) {
        if (_deleting.value) return
        viewModelScope.launch {
            _deleting.value = true
            _error.value = null
            when (val result = repo.deleteMessage(messageId)) {
                is AppResult.Ok -> onDeleted()
                is AppResult.Err -> _error.value = result.error.copy(
                    retryable = false,
                    hint = "邮件仍保留在原文件夹，请检查网络或授权后重试。"
                )
            }
            _deleting.value = false
        }
    }

    fun toggleStar() {
        val current = message.value ?: return
        viewModelScope.launch { repo.setFlagged(current.id, !current.isFlagged) }
    }

    fun markUnread() {
        viewModelScope.launch { repo.setRead(messageId, false) }
    }

    /**
     * Moves the open message to another folder of the same account and returns to the list —
     * staying on a reader for a message that no longer sits in the current folder is confusing.
     */
    fun moveTo(targetFolder: String, onMoved: () -> Unit) {
        if (_moving.value) return
        viewModelScope.launch {
            _moving.value = true
            _error.value = null
            val outcome = repo.moveMessage(messageId, targetFolder)
            when {
                outcome.failed == 0 && outcome.succeeded > 0 -> onMoved()
                outcome.error != null -> _error.value = outcome.error!!.copy(
                    hint = "邮件仍保留在原文件夹，未被删除。"
                )
                else -> Unit
            }
            _moving.value = false
        }
    }

    /** Files the message away and returns to the list — an archived mail no longer belongs here. */
    fun archive(onArchived: () -> Unit) {
        if (_archiving.value) return
        viewModelScope.launch {
            _archiving.value = true
            _error.value = null
            val outcome = repo.archiveMessages(listOf(messageId))
            when {
                outcome.failed == 0 && outcome.succeeded > 0 -> onArchived()
                outcome.error != null -> _error.value = outcome.error!!.copy(retryable = false)
                else -> Unit
            }
            _archiving.value = false
        }
    }

    /**
     * Reopens a stored draft in the compose screen: recipients, subject, body and attachments
     * are restored, and the original draft is deleted once the new version is saved or sent.
     */
    fun continueEditing(onReady: (com.mailhub.app.mail.DraftPayload) -> Unit) {
        if (_loadingDraft.value) return
        viewModelScope.launch {
            _loadingDraft.value = true
            _error.value = null
            when (val result = repo.draftPayload(messageId)) {
                is AppResult.Ok -> onReady(result.value)
                is AppResult.Err -> _error.value = result.error
            }
            _loadingDraft.value = false
        }
    }

    fun download(attachment: AttachmentEntity) {        viewModelScope.launch {
            _downloading.value = attachment.id
            when (val result = repo.downloadAttachment(attachment.id)) {
                is AppResult.Ok -> _preview.value = PreviewState.Ready(attachment, result.value)
                is AppResult.Err -> {
                    _error.value = result.error
                    _preview.value = PreviewState.None
                }
            }
            _downloading.value = null
        }
    }

    fun dismissPreview() {
        _preview.value = PreviewState.None
    }

    fun dismissError() {
        _error.value = null
    }

    sealed interface PreviewState {
        data object None : PreviewState
        data class Ready(val attachment: AttachmentEntity, val file: File) : PreviewState
    }

    sealed interface TranslationState {
        data object None : TranslationState
        data object Loading : TranslationState
        data class Done(val result: com.mailhub.app.mail.translate.TranslationResult) : TranslationState
    }
}

/** Flattens HTML for translation when a message has markup but no stored plain-text part. */
private fun htmlToPlain(html: String?): String = html.orEmpty()
    .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
    .replace(Regex("(?i)<br\\s*/?>"), "\n")
    .replace(Regex("(?i)</(p|div|tr|li|h[1-6]|blockquote)>"), "\n")
    .replace(Regex("<[^>]+>"), "")
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace(Regex("\n{3,}"), "\n\n")
    .trim()
