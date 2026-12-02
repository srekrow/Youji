package com.mailhub.app.data.secure

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mailhub.app.core.DiagLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Credential vault.
 *
 * Secrets (SMTP/IMAP passwords, OAuth refresh tokens) never touch the Room database or
 * SharedPreferences in clear text. They are encrypted with a non-exportable AES-256-GCM key
 * held by the Android Keystore, then written to a private file.
 *
 * The Keystore key is hardware-backed on most devices (TEE / StrongBox where available),
 * so extracting the ciphertext from a rooted device or a backup does not reveal the secret.
 */
class SecureStore(context: Context) {

    private val file = java.io.File(context.filesDir, "vault.bin")
    private val alias = "mailhub_vault_v1"
    private val lock = Any()
    private var cache: MutableMap<String, String>? = null

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun secretKey(): SecretKey {
        val ks = keyStore()
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }

    private fun load(): MutableMap<String, String> = synchronized(lock) {
        cache?.let { return it }
        val map = mutableMapOf<String, String>()
        runCatching {
            if (file.exists()) {
                val raw = Base64.decode(file.readBytes(), Base64.NO_WRAP)
                if (raw.size > 12) {
                    val iv = raw.copyOfRange(0, 12)
                    val body = raw.copyOfRange(12, raw.size)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
                    val plain = cipher.doFinal(body).toString(Charsets.UTF_8)
                    plain.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                        val idx = line.indexOf('=')
                        if (idx > 0) map[line.substring(0, idx)] = line.substring(idx + 1)
                    }
                }
            }
        }.onFailure { DiagLog.w("SecureStore", "vault read failed", it) }
        cache = map
        map
    }

    private fun persist(map: Map<String, String>) {
        runCatching {
            val plain = map.entries.joinToString("\n") { "${it.key}=${it.value}" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val payload = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            file.writeBytes(Base64.encode(payload, Base64.NO_WRAP))
        }.onFailure { DiagLog.e("SecureStore", "vault write failed", it) }
    }

    fun put(key: String, value: String?) {
        synchronized(lock) {
            val map = load()
            if (value == null) map.remove(key) else map[key] = value
            persist(map)
        }
    }

    fun get(key: String): String? = load()[key]

    fun remove(key: String) = put(key, null)

    fun clearAll() {
        synchronized(lock) {
            cache = mutableMapOf()
            runCatching { file.delete() }
            runCatching { keyStore().deleteEntry(alias) }
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"

        fun accountSecretKey(accountId: String) = "account:$accountId:secret"
        fun accountTokenKey(accountId: String) = "account:$accountId:token"
        const val WEBDAV_PASSWORD = "webdav:password"

        /** DeepL API key (optional fallback channel) — a credential, so it lives in the vault. */
        const val TRANSLATOR_DEEPL_KEY = "translator:deepl:key"
    }
}
