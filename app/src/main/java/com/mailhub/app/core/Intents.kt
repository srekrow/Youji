package com.mailhub.app.core

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Opens a URL in whatever browser the device has.
 *
 * Returns false instead of throwing when no browser is installed or the activity is blocked —
 * a device-code sign-in must still be completable by copying the link, so the caller needs a
 * boolean to fall back on rather than a crash.
 */
fun openUrl(context: Context, url: String): Boolean {
    if (url.isBlank()) return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (t: ActivityNotFoundException) {
        DiagLog.w("Intents", "没有可打开链接的应用 url=$url", t)
        false
    } catch (t: Throwable) {
        DiagLog.w("Intents", "打开链接失败 url=$url", t)
        false
    }
}
