package com.mailhub.app

import android.app.Application
import android.content.Context
import com.mailhub.app.backup.BackupManager
import com.mailhub.app.core.DiagLog
import com.mailhub.app.data.db.AppDatabase
import com.mailhub.app.data.prefs.SettingsStore
import com.mailhub.app.data.repo.ContactStore
import com.mailhub.app.data.repo.MailRepository
import com.mailhub.app.data.secure.SecureStore
import com.mailhub.app.mail.ImapClient
import com.mailhub.app.mail.MailEngine
import com.mailhub.app.mail.oauth.MicrosoftAuth
import com.mailhub.app.mail.translate.TranslationService
import com.mailhub.app.mail.work.SyncScheduler
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Manual DI: one container per process, no annotation processor needed. */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val db: AppDatabase = AppDatabase.get(appContext)
    val secure: SecureStore = SecureStore(appContext)
    val settings: SettingsStore = SettingsStore(appContext)
    val microsoft: MicrosoftAuth = MicrosoftAuth(okHttp)
    val imap: ImapClient = ImapClient()
    val contacts: ContactStore = ContactStore(db)
    val translator: TranslationService = TranslationService(okHttp)

    val engine: MailEngine = MailEngine(
        db = db,
        secure = secure,
        settingsStore = settings,
        cacheDir = appContext.cacheDir,
        microsoft = microsoft,
        contacts = contacts,
        imap = imap
    )

    val backup: BackupManager = BackupManager(
        db = db,
        secure = secure,
        settingsStore = settings,
        http = okHttp,
        appVersion = BuildConfig.VERSION_NAME
    )

    val repo: MailRepository = MailRepository(
        db = db,
        settingsStore = settings,
        secure = secure,
        engine = engine,
        backup = backup,
        contacts = contacts,
        translator = translator
    )
}

/** Process-wide accessor for ViewModels; set once from [YoujiApp]. */
object AppGraph {
    lateinit var container: AppContainer
        private set

    fun install(container: AppContainer) {
        this.container = container
    }
}

class YoujiApp : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        DiagLog.init(cacheDir)
        container = AppContainer(this)
        AppGraph.install(container)

        // Apply the user's saved sync settings instead of a hardcoded 15-minute schedule: the
        // old ensureScheduled() reset autoSync/interval/wifiOnly on every cold start.
        appScope.launch {
            val prefs = runCatching { container.settings.snapshot() }
                .onFailure { DiagLog.w("App", "sync settings read failed, using defaults", it) }
                .getOrDefault(com.mailhub.app.data.prefs.AppSettings())
            runCatching {
                SyncScheduler.schedule(
                    context = this@YoujiApp,
                    intervalMinutes = prefs.syncIntervalMinutes,
                    wifiOnly = prefs.wifiOnly,
                    enabled = prefs.autoSync
                )
            }.onFailure { DiagLog.w("App", "sync schedule init failed", it) }
        }

        // Housekeeping on cold start: drop bodies nobody opened for N days, plus stale
        // attachment files. Cheap (two UPDATE/DELETE passes) and keeps the DB from growing
        // without bound on a mailbox that has been read for months.
        appScope.launch {
            runCatching { container.engine.sweepCache() }
                .onFailure { DiagLog.w("App", "startup cache sweep failed", it) }
        }

        DiagLog.d("App", "邮集 ${BuildConfig.VERSION_NAME} started")
    }
}
