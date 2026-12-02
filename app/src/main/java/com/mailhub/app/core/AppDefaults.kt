package com.mailhub.app.core

/**
 * Values baked into the build so a fresh install works with zero configuration.
 *
 * Anything here is a *default*, not a hard requirement — every entry can be overridden from
 * 设置, and the settings screen says so.
 */
object AppDefaults {

    /**
     * Public client application id used for Microsoft device-code sign-in
     * (Outlook.com / Microsoft 365). Registered as a "mobile and desktop application" with
     * "allow public client flows" enabled, so no client secret is involved.
     *
     * Overridable in 设置 → Microsoft 应用 ID.
     */
    const val MS_CLIENT_ID = "8fba8718-62c5-4862-8f22-4557e51c6950"

    /** Falls back to the built-in id when the user cleared the field. */
    fun msClientId(configured: String?): String =
        configured?.trim().takeUnless { it.isNullOrEmpty() } ?: MS_CLIENT_ID
}
