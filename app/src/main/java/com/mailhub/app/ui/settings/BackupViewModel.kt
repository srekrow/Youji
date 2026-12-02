package com.mailhub.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.backup.RemoteEntry
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.prefs.AppSettings
import com.mailhub.app.data.repo.MailRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BackupUi(
    val url: String = "",
    val user: String = "",
    val password: String = "",
    val directory: String = "mailhub",
    val passphrase: String = "",
    val includeCredentials: Boolean = false,
    val testing: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val error: AppError? = null
)

class BackupViewModel(private val repo: MailRepository) : ViewModel() {

    val settings: StateFlow<AppSettings> = repo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _ui = MutableStateFlow(BackupUi())
    val ui: StateFlow<BackupUi> = _ui.asStateFlow()

    private val _backups = MutableStateFlow<List<RemoteEntry>>(emptyList())
    val backups: StateFlow<List<RemoteEntry>> = _backups.asStateFlow()

    init {
        viewModelScope.launch {
            val prefs = repo.settings.first()
            val password = repo.webdavPassword().orEmpty()
            _ui.value = _ui.value.copy(
                url = prefs.webdavUrl,
                user = prefs.webdavUser,
                password = password,
                directory = prefs.webdavPath.ifBlank { "mailhub" }
            )
        }
    }

    fun setUrl(value: String) = update { copy(url = value.trim()) }
    fun setUser(value: String) = update { copy(user = value.trim()) }
    fun setPassword(value: String) = update { copy(password = value) }
    fun setDirectory(value: String) = update { copy(directory = value.trim()) }
    fun setPassphrase(value: String) = update { copy(passphrase = value) }
    fun setIncludeCredentials(value: Boolean) = update { copy(includeCredentials = value) }
    fun dismissMessage() = update { copy(message = null) }
    fun dismissError() = update { copy(error = null) }

    fun testConnection() {
        viewModelScope.launch {
            persistSettings()
            _ui.value = _ui.value.copy(testing = true, error = null, message = null)
            when (val result = repo.backup.testConnection(_ui.value.url, _ui.value.user, _ui.value.password)) {
                is AppResult.Ok -> _ui.value = _ui.value.copy(testing = false, message = "连接成功：${result.value}")
                is AppResult.Err -> _ui.value = _ui.value.copy(testing = false, error = result.error)
            }
        }
    }

    fun backup() {
        val ui = _ui.value
        if (ui.passphrase.length < 6) {
            _ui.value = ui.copy(
                error = AppError(
                    "口令太短",
                    "备份文件用口令加密，太短容易被猜到。",
                    "请设置至少 6 位口令，并妥善保存——忘记后无法恢复备份。",
                    retryable = false
                )
            )
            return
        }
        viewModelScope.launch {
            persistSettings()
            _ui.value = _ui.value.copy(busy = true, error = null, message = null)
            when (val result = repo.backup.backup(
                url = _ui.value.url,
                user = _ui.value.user,
                password = _ui.value.password,
                directory = _ui.value.directory,
                passphrase = _ui.value.passphrase,
                includeCredentials = _ui.value.includeCredentials
            )) {
                is AppResult.Ok -> {
                    val done = result.value
                    _ui.value = _ui.value.copy(
                        busy = false,
                        message = "已上传 ${done.fileName}（${done.accountCount} 个账号、" +
                            "${done.contactCount} 位联系人、${done.folderCount} 项同步范围，" +
                            "${done.bytes / 1024} KB）"
                    )
                    listBackups()
                }
                is AppResult.Err -> _ui.value = _ui.value.copy(busy = false, error = result.error)
            }
        }
    }

    fun listBackups() {
        viewModelScope.launch {
            when (val result = repo.backup.listBackups(
                _ui.value.url, _ui.value.user, _ui.value.password, _ui.value.directory
            )) {
                is AppResult.Ok -> _backups.value = result.value
                is AppResult.Err -> _ui.value = _ui.value.copy(error = result.error)
            }
        }
    }

    fun restore(entry: RemoteEntry) {
        if (_ui.value.passphrase.isBlank()) {
            _ui.value = _ui.value.copy(
                error = AppError("需要口令", "请输入导出该备份时设置的口令。", retryable = false)
            )
            return
        }
        viewModelScope.launch {
            _ui.value = _ui.value.copy(busy = true, error = null, message = null)
            when (val result = repo.backup.restore(
                url = _ui.value.url,
                user = _ui.value.user,
                password = _ui.value.password,
                entry = entry,
                passphrase = _ui.value.passphrase
            )) {
                is AppResult.Ok -> {
                    val s = result.value
                    _ui.value = _ui.value.copy(
                        busy = false,
                        message = "恢复完成：新增 ${s.accountsAdded} 个账号（跳过 ${s.accountsSkipped} 个已存在）、" +
                            "${s.groupsAdded} 个分组、${s.contactsAdded} 位联系人、" +
                            "${s.foldersApplied} 项同步范围、${s.credentialsRestored} 条凭据。"
                    )
                }
                is AppResult.Err -> _ui.value = _ui.value.copy(busy = false, error = result.error)
            }
        }
    }

    private suspend fun persistSettings() {
        val ui = _ui.value
        repo.updateSettings {
            it.setWebdavUrl(ui.url)
            it.setWebdavUser(ui.user)
            it.setWebdavPath(ui.directory)
        }
        repo.setWebdavPassword(ui.password.ifBlank { null })
    }

    private fun update(block: BackupUi.() -> BackupUi) {
        _ui.value = _ui.value.block()
    }
}
