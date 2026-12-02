package com.mailhub.app.backup

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-based envelope for backup files.
 *
 * PBKDF2-HMAC-SHA256 (120k iterations, 16-byte salt) → AES-256-GCM.
 * Layout: "MHBK" magic | version(1) | salt(16) | iv(12) | ciphertext+tag.
 * A wrong passphrase fails the GCM tag check instead of silently producing garbage.
 */
object BackupCrypto {

    private const val MAGIC = "MHBK"
    private const val VERSION: Byte = 1
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    fun encrypt(plain: ByteArray, passphrase: CharArray): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val key = derive(passphrase, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val body = cipher.doFinal(plain)

        return MAGIC.toByteArray(Charsets.US_ASCII) +
            byteArrayOf(VERSION) +
            salt + iv + body
    }

    fun decrypt(blob: ByteArray, passphrase: CharArray): ByteArray? {
        if (blob.size < MAGIC.length + 1 + SALT_BYTES + IV_BYTES + 16) return null
        val magic = String(blob.copyOfRange(0, MAGIC.length), Charsets.US_ASCII)
        if (magic != MAGIC || blob[MAGIC.length] != VERSION) return null

        var offset = MAGIC.length + 1
        val salt = blob.copyOfRange(offset, offset + SALT_BYTES); offset += SALT_BYTES
        val iv = blob.copyOfRange(offset, offset + IV_BYTES); offset += IV_BYTES
        val body = blob.copyOfRange(offset, blob.size)

        return runCatching {
            val key = derive(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            cipher.doFinal(body)
        }.getOrNull()
    }

    fun looksEncrypted(blob: ByteArray): Boolean =
        blob.size > 5 && String(blob.copyOfRange(0, MAGIC.length), Charsets.US_ASCII) == MAGIC

    private fun derive(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val raw = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(raw, "AES")
    }
}
