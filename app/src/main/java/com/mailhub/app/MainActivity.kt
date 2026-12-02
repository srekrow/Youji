package com.mailhub.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mailhub.app.data.prefs.AppSettings
import com.mailhub.app.ui.AppRoot
import com.mailhub.app.ui.ShareInbox
import com.mailhub.app.ui.ShareIntake
import com.mailhub.app.ui.theme.YoujiTheme

class MainActivity : ComponentActivity() {

    /**
     * Share requests belong to this activity instance. A process-wide queue let a second
     * instance (WeChat and friends can spawn one) steal the message from the visible one.
     */
    private val shareInbox = ShareInbox()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as YoujiApp).container

        // A share from another app is turned into a draft; the UI picks it up once composed.
        consumeShare(intent)

        setContent {
            val settings by container.settings.settings
                .collectAsStateWithLifecycle(initialValue = AppSettings())
            YoujiTheme(themeMode = settings.themeMode) {
                AppRoot(container = container, shareRequests = shareInbox.requests)
            }
        }
    }

    /** singleTop: sharing a second file while 邮集 is open reuses this instance. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeShare(intent)
    }

    override fun onDestroy() {
        shareInbox.close()
        super.onDestroy()
    }

    /**
     * Consumes a share exactly once. The intent stays attached to the activity, so without
     * clearing it a rotation (or process-state restore) would re-open the compose screen and
     * attach the same files again.
     */
    private fun consumeShare(intent: Intent?) {
        val request = ShareIntake.parse(intent) ?: return
        shareInbox.post(request)
        intent?.action = null
    }
}
