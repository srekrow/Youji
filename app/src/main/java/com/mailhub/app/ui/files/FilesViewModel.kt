package com.mailhub.app.ui.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.AttachmentRow
import com.mailhub.app.data.repo.MailRepository
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class FilesViewModel(private val repo: MailRepository) : ViewModel() {

    private val _accountFilter = MutableStateFlow<String?>(null)
    val accountFilter: StateFlow<String?> = _accountFilter.asStateFlow()

    private val _onlyImages = MutableStateFlow(false)
    val onlyImages: StateFlow<Boolean> = _onlyImages.asStateFlow()

    private val _opening = MutableStateFlow<String?>(null)
    val opening: StateFlow<String?> = _opening.asStateFlow()

    private val _error = MutableStateFlow<AppError?>(null)
    val error: StateFlow<AppError?> = _error.asStateFlow()

    val accounts: StateFlow<List<AccountEntity>> = repo.accounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val attachments: StateFlow<List<AttachmentRow>> = combine(_accountFilter, _onlyImages) { account, images ->
        account to images
    }.flatMapLatest { (account, images) ->
        repo.attachments(account, images)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setAccount(accountId: String?) {
        _accountFilter.value = accountId
    }

    fun toggleOnlyImages() {
        _onlyImages.value = !_onlyImages.value
    }

    fun dismissError() {
        _error.value = null
    }

    /** Downloads (if needed) and hands the file back so the UI can preview or share it. */
    fun open(attachmentId: String, onReady: (File, String) -> Unit) {
        viewModelScope.launch {
            _opening.value = attachmentId
            val mime = attachments.value.firstOrNull { it.attachment.id == attachmentId }?.attachment?.mimeType.orEmpty()
            when (val result = repo.downloadAttachment(attachmentId)) {
                is AppResult.Ok -> onReady(result.value, mime)
                is AppResult.Err -> _error.value = result.error
            }
            _opening.value = null
        }
    }
}
