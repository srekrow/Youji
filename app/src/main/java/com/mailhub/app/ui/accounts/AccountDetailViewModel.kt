package com.mailhub.app.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.FolderEntity
import com.mailhub.app.data.repo.MailRepository
import com.mailhub.app.mail.AuthKind
import com.mailhub.app.mail.auth
import com.mailhub.app.mail.oauth.MicrosoftAuth
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ReauthState(
    val busy: Boolean = false,
    val code: MicrosoftAuth.DeviceCode? = null,
    val secondsLeft: Int = 0,
    val error: AppError? = null,
    val done: Boolean = false
)

class AccountDetailViewModel(
    private val repo: MailRepository,
    private val accountId: String,
    private val microsoft: MicrosoftAuth
) : ViewModel() {

    val account: StateFlow<AccountEntity?> = repo.account(accountId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val folders: StateFlow<List<FolderEntity>> = repo.folders(accountId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncState = repo.syncState

    private val _reauth = MutableStateFlow(ReauthState())
    val reauth: StateFlow<ReauthState> = _reauth.asStateFlow()

    private var pollJob: Job? = null

    fun sync() {
        viewModelScope.launch { repo.syncAccount(accountId) }
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { repo.setAccountEnabled(accountId, enabled) }
    }

    /** Renames the account locally; nothing about the mailbox itself changes. */
    fun saveDisplayName(value: String) {
        val name = value.trim()
        if (name.isEmpty()) return
        viewModelScope.launch { repo.setDisplayName(accountId, name) }
    }

    fun saveSignature(value: String) {
        viewModelScope.launch { repo.setSignature(accountId, value) }
    }

    /** Folder-level sync switch. The inbox is forced on by the sync engine and by the UI. */
    fun setFolderSubscribed(path: String, subscribed: Boolean) {
        viewModelScope.launch { repo.setFolderSubscribed(accountId, path, subscribed) }
    }

    fun setAllFoldersSubscribed(subscribed: Boolean) {
        viewModelScope.launch {
            folders.value
                .filter { it.role != com.mailhub.app.mail.FolderRoles.INBOX }
                .forEach { repo.setFolderSubscribed(accountId, it.path, subscribed) }
        }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            repo.deleteAccount(accountId)
            onDeleted()
        }
    }

    fun needsReauth(): Boolean = account.value?.auth == AuthKind.OAUTH2_DEVICE_CODE

    fun startReauth() {
        viewModelScope.launch {
            val clientId = com.mailhub.app.core.AppDefaults.msClientId(
                repo.settings.first().msClientId
            )
            _reauth.value = ReauthState(busy = true)
            when (val result = microsoft.requestDeviceCode(clientId)) {
                is AppResult.Ok -> {
                    _reauth.value = ReauthState(
                        busy = true,
                        code = result.value,
                        secondsLeft = result.value.expiresIn
                    )
                    poll(clientId, result.value)
                }
                is AppResult.Err -> _reauth.value = ReauthState(error = result.error)
            }
        }
    }

    private fun poll(clientId: String, device: MicrosoftAuth.DeviceCode) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            // onTick keeps the dialog honest about how long the code is still valid; without it
            // the countdown sat at 0:00 and the panel looked frozen while polling continued.
            val result = microsoft.pollForToken(clientId, device) { secondsLeft ->
                val current = _reauth.value
                if (current.code?.userCode == device.userCode) {
                    _reauth.value = current.copy(secondsLeft = secondsLeft)
                }
            }
            when (result) {
                is AppResult.Ok -> {
                    repo.engine.reauthorize(accountId, result.value)
                    // "授权完成" must not wait for a full mailbox sync; the sync runs on its own
                    // and reports progress through the shared sync state.
                    _reauth.value = ReauthState(done = true)
                    viewModelScope.launch { repo.syncAccount(accountId) }
                }
                is AppResult.Err -> _reauth.value = ReauthState(error = result.error)
            }
        }
    }

    fun cancelReauth() {
        pollJob?.cancel()
        _reauth.value = ReauthState()
    }

    fun dismissError() {
        _reauth.value = _reauth.value.copy(error = null)
    }
}
