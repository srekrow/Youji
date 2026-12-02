package com.mailhub.app.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.core.AppDefaults
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.repo.MailRepository
import com.mailhub.app.mail.AccountDraft
import com.mailhub.app.mail.AccountType
import com.mailhub.app.mail.AuthKind
import com.mailhub.app.mail.ConnectionReport
import com.mailhub.app.mail.TransportSecurity
import com.mailhub.app.mail.oauth.MicrosoftAuth
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class AddAccountUi(
    val step: Int = 0,
    val draft: AccountDraft = AccountDraft.fromPreset(AccountType.MICROSOFT_365),
    val testing: Boolean = false,
    val report: ConnectionReport? = null,
    val error: AppError? = null,
    val saving: Boolean = false,
    val deviceCode: MicrosoftAuth.DeviceCode? = null,
    val deviceBusy: Boolean = false,
    val deviceSecondsLeft: Int = 0,
    val clientId: String = "",
    val showAdvanced: Boolean = false,
    val useAppPassword: Boolean = false,
    val savedAccountId: String? = null
)

/**
 * Add-account wizard.
 *
 * Four steps instead of one 14-field form: provider → credentials → (optional) server details
 * → test. Advanced fields are collapsed by default (progressive disclosure), and the test step
 * reports each leg separately so a failure points at IMAP or SMTP instead of "something broke".
 */
class AddAccountViewModel(
    private val repo: MailRepository,
    private val microsoft: MicrosoftAuth
) : ViewModel() {

    private val _ui = MutableStateFlow(AddAccountUi())
    val ui: StateFlow<AddAccountUi> = _ui.asStateFlow()

    private var pollJob: Job? = null
    private var countdownJob: Job? = null

    init {
        viewModelScope.launch {
            val prefs = repo.settings.first()
            _ui.value = _ui.value.copy(clientId = AppDefaults.msClientId(prefs.msClientId))
        }
    }

    fun selectType(type: AccountType) {
        _ui.value = _ui.value.copy(
            draft = AccountDraft.fromPreset(type),
            useAppPassword = false,
            report = null,
            error = null,
            step = 1
        )
    }

    fun setEmail(value: String) {
        update { copy(draft = draft.copy(email = value.trim())) }
    }

    fun setDisplayName(value: String) {
        update { copy(draft = draft.copy(displayName = value)) }
    }

    fun setCredential(value: String) {
        update { copy(draft = draft.copy(credential = value)) }
    }

    fun setSignature(value: String) {
        update { copy(draft = draft.copy(signature = value)) }
    }

    fun setImapHost(value: String) = update { copy(draft = draft.copy(imapHost = value.trim())) }
    fun setImapPort(value: String) = update {
        copy(draft = draft.copy(imapPort = value.toIntOrNull() ?: draft.imapPort))
    }
    fun setImapSecurity(value: TransportSecurity) = update { copy(draft = draft.copy(imapSecurity = value)) }
    fun setSmtpHost(value: String) = update { copy(draft = draft.copy(smtpHost = value.trim())) }
    fun setSmtpPort(value: String) = update {
        copy(draft = draft.copy(smtpPort = value.toIntOrNull() ?: draft.smtpPort))
    }
    fun setSmtpSecurity(value: TransportSecurity) = update { copy(draft = draft.copy(smtpSecurity = value)) }
    fun setClientId(value: String) = update { copy(clientId = value.trim()) }
    fun toggleAdvanced() = update { copy(showAdvanced = !showAdvanced) }

    /** Switch between OAuth2 sign-in and app-password auth for Microsoft presets. */
    fun toggleAppPassword(useAppPassword: Boolean) {
        val draft = _ui.value.draft
        val authKind = if (useAppPassword) AuthKind.APP_PASSWORD else draft.type.authKind
        update {
            copy(
                useAppPassword = useAppPassword,
                draft = draft.copy(authKind = authKind, oauthTokens = if (useAppPassword) null else draft.oauthTokens),
                report = null,
                error = null
            )
        }
    }

    fun next() {
        val current = _ui.value
        when (current.step) {
            1 -> {
                val problems = validateCredentials(current)
                if (problems != null) {
                    _ui.value = current.copy(error = problems)
                    return
                }
                _ui.value = current.copy(step = 2, error = null)
            }
            2 -> {
                _ui.value = current.copy(step = 3, error = null, report = null)
                test()
            }
            else -> _ui.value = current.copy(step = (current.step + 1).coerceAtMost(3))
        }
    }

    fun back() {
        val current = _ui.value
        _ui.value = when {
            current.step == 0 -> current
            current.step == 3 -> current.copy(step = 2, report = null)
            else -> current.copy(step = current.step - 1, error = null, report = null)
        }
    }

    fun test() {
        val current = _ui.value
        viewModelScope.launch {
            _ui.value = _ui.value.copy(testing = true, error = null)
            when (val result = repo.testDraft(_ui.value.draft)) {
                is AppResult.Ok -> _ui.value = _ui.value.copy(testing = false, report = result.value)
                is AppResult.Err -> _ui.value = _ui.value.copy(testing = false, error = result.error)
            }
        }
    }

    fun save() {
        val current = _ui.value
        viewModelScope.launch {
            _ui.value = current.copy(saving = true, error = null)
            when (val result = repo.addAccount(_ui.value.draft)) {
                is AppResult.Ok -> _ui.value = _ui.value.copy(saving = false, savedAccountId = result.value.id)
                is AppResult.Err -> _ui.value = _ui.value.copy(saving = false, error = result.error)
            }
        }
    }

    fun dismissError() = update { copy(error = null) }

    fun startDeviceLogin() {
        // The app id ships with the build; the settings screen is the only place that changes it.
        val clientId = AppDefaults.msClientId(_ui.value.clientId)
        _ui.value = _ui.value.copy(clientId = clientId)
        viewModelScope.launch {
            repo.updateSettings { it.setMsClientId(clientId) }
            _ui.value = _ui.value.copy(deviceBusy = true, error = null)
            when (val result = microsoft.requestDeviceCode(clientId)) {
                is AppResult.Ok -> {
                    _ui.value = _ui.value.copy(deviceCode = result.value, deviceBusy = true)
                    poll(clientId, result.value)
                }
                is AppResult.Err -> _ui.value = _ui.value.copy(deviceBusy = false, error = result.error)
            }
        }
    }

    private fun poll(clientId: String, device: MicrosoftAuth.DeviceCode) {
        pollJob?.cancel()
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            var left = device.expiresIn
            while (left > 0 && _ui.value.deviceCode != null) {
                _ui.value = _ui.value.copy(deviceSecondsLeft = left)
                kotlinx.coroutines.delay(1000)
                left--
            }
        }
        pollJob = viewModelScope.launch {
            when (val result = microsoft.pollForToken(clientId, device)) {
                is AppResult.Ok -> {
                    _ui.value = _ui.value.copy(
                        deviceCode = null,
                        deviceBusy = false,
                        error = null,
                        draft = _ui.value.draft.copy(
                            authKind = AuthKind.OAUTH2_DEVICE_CODE,
                            oauthTokens = result.value
                        )
                    )
                }
                is AppResult.Err -> _ui.value = _ui.value.copy(deviceCode = null, deviceBusy = false, error = result.error)
            }
        }
    }

    fun cancelDeviceLogin() {
        pollJob?.cancel()
        countdownJob?.cancel()
        _ui.value = _ui.value.copy(deviceCode = null, deviceBusy = false)
    }

    private fun validateCredentials(ui: AddAccountUi): AppError? {
        val draft = ui.draft
        if (draft.email.isBlank() || !draft.email.contains('@')) {
            return AppError("邮箱地址不完整", "请填写形如 name@example.com 的完整地址。", retryable = false)
        }
        return when (draft.authKind) {
            AuthKind.OAUTH2_DEVICE_CODE -> if (draft.oauthTokens == null) {
                AppError(
                    "还需要完成授权",
                    "该服务商要求使用 OAuth2 登录。",
                    "点击“使用 Microsoft 账号登录”，在浏览器中输入设备码完成授权。",
                    retryable = false
                )
            } else null

            else -> if (draft.credential.isBlank()) {
                AppError(
                    "缺少${draft.type.credentialLabel}",
                    "${draft.type.shortLabel} 需要填写${draft.type.credentialLabel}。",
                    draft.type.setupSteps.firstOrNull(),
                    retryable = false
                )
            } else null
        }
    }

    private fun update(block: AddAccountUi.() -> AddAccountUi) {
        _ui.value = _ui.value.block()
    }

    override fun onCleared() {
        pollJob?.cancel()
        countdownJob?.cancel()
        super.onCleared()
    }
}
