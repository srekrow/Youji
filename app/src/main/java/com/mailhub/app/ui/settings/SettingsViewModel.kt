package com.mailhub.app.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.data.prefs.AppSettings
import com.mailhub.app.data.repo.MailRepository
import com.mailhub.app.mail.work.SyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val repo: MailRepository,
    private val appContext: Context
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val syncState = repo.syncState

    private val _diagnostics = MutableStateFlow<String?>(null)
    val diagnostics: StateFlow<String?> = _diagnostics.asStateFlow()

    private val _cacheCleared = MutableStateFlow(false)
    val cacheCleared: StateFlow<Boolean> = _cacheCleared.asStateFlow()

    private val _cachedBodies = MutableStateFlow(0)
    val cachedBodies: StateFlow<Int> = _cachedBodies.asStateFlow()

    /**
     * DeepL key, loaded only for the settings dialog. It is read from the vault synchronously so
     * the field is populated before the dialog is first drawn, and never leaves this screen.
     */
    private val _deepLKey = MutableStateFlow("")
    val deepLKey: StateFlow<String> = _deepLKey.asStateFlow()

    private val _translatorTest = MutableStateFlow<TranslatorTest>(TranslatorTest.Idle)
    val translatorTest: StateFlow<TranslatorTest> = _translatorTest.asStateFlow()

    /** Whether the optional DeepL fallback has a key at all — the screen shows a status line. */
    private val _deepLConfigured = MutableStateFlow(false)
    val deepLConfigured: StateFlow<Boolean> = _deepLConfigured.asStateFlow()

    init {
        _deepLConfigured.value = !repo.deepLKey().isNullOrBlank()
    }

    fun loadDeepLKey() {
        _deepLKey.value = repo.deepLKey().orEmpty()
    }

    /** Persists engine + optional DeepL credentials in one shot; the dialog has a single 保存. */
    fun saveTranslationSettings(engineId: String, key: String, endpoint: String) {
        val trimmedKey = key.trim()
        viewModelScope.launch {
            // Vault writes encrypt and rewrite a file — never on the main thread.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                repo.setTranslatorEngine(engineId)
                repo.setTranslatorDeepLEndpoint(endpoint.trim())
                repo.setDeepLKey(trimmedKey.ifBlank { null })
            }
            _deepLKey.value = trimmedKey
            _deepLConfigured.value = trimmedKey.isNotBlank()
            _translatorTest.value = TranslatorTest.Idle
        }
    }

    fun setTranslatorTarget(code: String) = update { it.setTranslatorTarget(code) }

    /** Tests what is typed in the dialog right now, including an unsaved key. */
    fun testTranslator(engineId: String, key: String, endpoint: String) {
        viewModelScope.launch {
            _translatorTest.value = TranslatorTest.Running
            val outcome = repo.testTranslation(
                engine = engineId,
                target = settings.value.translatorTarget,
                deepLKey = key.trim(),
                deepLEndpoint = endpoint.trim()
            )
            _translatorTest.value = when (outcome) {
                is com.mailhub.app.core.AppResult.Ok -> TranslatorTest.Ok(outcome.value)
                is com.mailhub.app.core.AppResult.Err -> TranslatorTest.Failed(outcome.error.message)
            }
        }
    }

    fun resetTranslatorTest() {
        _translatorTest.value = TranslatorTest.Idle
    }

    fun setTheme(mode: String) = update { it.setThemeMode(mode) }

    fun setAutoSync(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateSettings { it.setAutoSync(enabled) }
            reschedule()
        }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            repo.updateSettings { it.setWifiOnly(enabled) }
            reschedule()
        }
    }

    fun setInterval(minutes: Int) {
        viewModelScope.launch {
            repo.updateSettings { it.setSyncInterval(minutes) }
            reschedule()
        }
    }

    fun setWindow(days: Int) = update { it.setSyncWindow(days) }
    fun setLimit(limit: Int) = update { it.setSyncLimit(limit) }
    fun setMarkReadOnOpen(value: Boolean) = update { it.setMarkReadOnOpen(value) }
    fun setCompactList(value: Boolean) = update { it.setCompactList(value) }
    fun setBlockRemoteImages(value: Boolean) = update { it.setBlockRemoteImages(value) }
    fun setShowBadges(value: Boolean) = update { it.setShowBadges(value) }
    fun setMsClientId(value: String) = update { it.setMsClientId(value) }
    fun setBodyCacheDays(days: Int) = update { it.setBodyCacheDays(days) }

    fun refreshCacheStats() {
        viewModelScope.launch { _cachedBodies.value = repo.loadedBodyCount() }
    }

    fun clearBodyCache() {
        viewModelScope.launch {
            repo.clearBodyCache()
            _cachedBodies.value = 0
            _cacheCleared.value = true
        }
    }

    fun syncNow() {
        viewModelScope.launch { repo.syncAll() }
    }

    /**
     * Reads the in-memory ring buffer synchronously — it is a few hundred strings, and doing it
     * in a coroutine left the dialog on “加载中…” whenever that job was slow or never landed.
     */
    fun loadDiagnostics() {
        _diagnostics.value = runCatching { repo.recentDiagnostics() }
            .getOrElse { "读取日志失败：${it.message ?: it.javaClass.simpleName}" }
    }

    fun closeDiagnostics() {
        _diagnostics.value = null
    }

    fun clearAttachmentCache() {
        viewModelScope.launch {
            repo.clearAttachmentCache()
            _cacheCleared.value = true
        }
    }

    fun ackCacheCleared() {
        _cacheCleared.value = false
    }

    private fun update(block: suspend (com.mailhub.app.data.prefs.SettingsStore) -> Unit) {
        viewModelScope.launch { repo.updateSettings(block) }
    }

    private suspend fun reschedule() {
        // The StateFlow can still hold the pre-write value right after updateSettings() returns;
        // read the persisted snapshot so a toggle takes effect immediately instead of one change late.
        val current = runCatching { repo.currentSettings() }.getOrElse { settings.value }
        SyncScheduler.schedule(
            context = appContext,
            intervalMinutes = current.syncIntervalMinutes,
            wifiOnly = current.wifiOnly,
            enabled = current.autoSync
        )
    }
}

/** State of the "测试连接" round trip in the translation dialog. */
sealed interface TranslatorTest {
    data object Idle : TranslatorTest
    data object Running : TranslatorTest
    data class Ok(val sample: String) : TranslatorTest
    data class Failed(val reason: String) : TranslatorTest
}
