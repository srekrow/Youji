package com.mailhub.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mailhub_settings")

data class AppSettings(
    val themeMode: String = "system",
    val autoSync: Boolean = true,
    val syncIntervalMinutes: Int = 15,
    val syncWindowDays: Int = 30,
    val syncMessageLimit: Int = 200,
    /** Cached message bodies older than this (days since last opened) are evicted automatically. */
    val bodyCacheDays: Int = 30,
    val wifiOnly: Boolean = false,
    val markReadOnOpen: Boolean = true,
    val compactList: Boolean = false,
    val blockRemoteImages: Boolean = true,
    val showAccountBadges: Boolean = true,
    /** Public-client application id used for Microsoft device-code sign-in. */
    val msClientId: String = com.mailhub.app.core.AppDefaults.MS_CLIENT_ID,
    /** Target language for the built-in translation feature (BCP-47, e.g. `zh-Hans`). */
    val translatorTarget: String = "zh-Hans",
    /** `microsoft_free` (keyless, default) or `deepl` (free-tier API key). */
    val translatorEngine: String = "microsoft_free",
    /** Blank lets DeepL pick its host from the key suffix (`:fx` → api-free.deepl.com). */
    val translatorDeepLEndpoint: String = "",
    val webdavUrl: String = "",
    val webdavUser: String = "",
    val webdavPath: String = "mailhub/",
    val lastBackupAt: Long = 0L,
    val lastRestoreAt: Long = 0L,
    val onboardingDone: Boolean = false
)

class SettingsStore(private val context: Context) {

    private object K {
        val themeMode = stringPreferencesKey("theme_mode")
        val autoSync = booleanPreferencesKey("auto_sync")
        val syncInterval = intPreferencesKey("sync_interval")
        val syncWindow = intPreferencesKey("sync_window_days")
        val syncLimit = intPreferencesKey("sync_message_limit")
        val bodyCacheDays = intPreferencesKey("body_cache_days")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val markReadOnOpen = booleanPreferencesKey("mark_read_on_open")
        val compactList = booleanPreferencesKey("compact_list")
        val blockRemoteImages = booleanPreferencesKey("block_remote_images")
        val showBadges = booleanPreferencesKey("show_account_badges")
        val msClientId = stringPreferencesKey("ms_client_id")
        val translatorTarget = stringPreferencesKey("translator_target")
        val translatorEngine = stringPreferencesKey("translator_engine")
        val translatorDeepLEndpoint = stringPreferencesKey("translator_deepl_endpoint")
        val webdavUrl = stringPreferencesKey("webdav_url")
        val webdavUser = stringPreferencesKey("webdav_user")
        val webdavPath = stringPreferencesKey("webdav_path")
        val lastBackupAt = longPreferencesKey("last_backup_at")
        val lastRestoreAt = longPreferencesKey("last_restore_at")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            themeMode = p[K.themeMode] ?: "system",
            autoSync = p[K.autoSync] ?: true,
            syncIntervalMinutes = p[K.syncInterval] ?: 15,
            syncWindowDays = p[K.syncWindow] ?: 30,
            syncMessageLimit = p[K.syncLimit] ?: 200,
            bodyCacheDays = p[K.bodyCacheDays] ?: 30,
            wifiOnly = p[K.wifiOnly] ?: false,
            markReadOnOpen = p[K.markReadOnOpen] ?: true,
            compactList = p[K.compactList] ?: false,
            blockRemoteImages = p[K.blockRemoteImages] ?: true,
            showAccountBadges = p[K.showBadges] ?: true,
            msClientId = p[K.msClientId]?.takeIf { it.isNotBlank() }
                ?: com.mailhub.app.core.AppDefaults.MS_CLIENT_ID,
            translatorTarget = p[K.translatorTarget]?.takeIf { it.isNotBlank() } ?: "zh-Hans",
            translatorEngine = p[K.translatorEngine]?.takeIf { it.isNotBlank() } ?: "microsoft_free",
            translatorDeepLEndpoint = p[K.translatorDeepLEndpoint].orEmpty(),
            webdavUrl = p[K.webdavUrl] ?: "",
            webdavUser = p[K.webdavUser] ?: "",
            webdavPath = p[K.webdavPath] ?: "mailhub/",
            lastBackupAt = p[K.lastBackupAt] ?: 0L,
            lastRestoreAt = p[K.lastRestoreAt] ?: 0L,
            onboardingDone = p[K.onboardingDone] ?: false
        )
    }

    suspend fun setThemeMode(value: String) = put { it[K.themeMode] = value }
    suspend fun setAutoSync(value: Boolean) = put { it[K.autoSync] = value }
    suspend fun setSyncInterval(value: Int) = put { it[K.syncInterval] = value }
    suspend fun setSyncWindow(value: Int) = put { it[K.syncWindow] = value }
    suspend fun setSyncLimit(value: Int) = put { it[K.syncLimit] = value }
    suspend fun setBodyCacheDays(value: Int) = put { it[K.bodyCacheDays] = value.coerceIn(0, 365) }
    suspend fun setWifiOnly(value: Boolean) = put { it[K.wifiOnly] = value }
    suspend fun setMarkReadOnOpen(value: Boolean) = put { it[K.markReadOnOpen] = value }
    suspend fun setCompactList(value: Boolean) = put { it[K.compactList] = value }
    suspend fun setBlockRemoteImages(value: Boolean) = put { it[K.blockRemoteImages] = value }
    suspend fun setShowBadges(value: Boolean) = put { it[K.showBadges] = value }
    suspend fun setMsClientId(value: String) = put { it[K.msClientId] = value.trim() }
    suspend fun setTranslatorTarget(value: String) = put { it[K.translatorTarget] = value.trim() }
    suspend fun setTranslatorEngine(value: String) = put { it[K.translatorEngine] = value.trim() }
    suspend fun setTranslatorDeepLEndpoint(value: String) =
        put { it[K.translatorDeepLEndpoint] = value.trim().trimEnd('/') }
    suspend fun setWebdavUrl(value: String) = put { it[K.webdavUrl] = value.trim() }
    suspend fun setWebdavUser(value: String) = put { it[K.webdavUser] = value.trim() }
    suspend fun setWebdavPath(value: String) = put { it[K.webdavPath] = value.trim() }
    suspend fun setLastBackupAt(value: Long) = put { it[K.lastBackupAt] = value }
    suspend fun setLastRestoreAt(value: Long) = put { it[K.lastRestoreAt] = value }
    suspend fun setOnboardingDone(value: Boolean) = put { it[K.onboardingDone] = value }

    /** Reads the persisted values once; callers that reschedule work after a write need this. */
    suspend fun snapshot(): AppSettings = settings.first()

    private suspend fun put(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }
}
