package com.hypr.obsync.data.prefs

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object CryptoHelper {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "obsync_github_token_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH = 128
    private const val PREFIX_KEYSTORE = "ks:"
    private const val PREFIX_FALLBACK = "fb:"

    private fun getOrCreateKey(): SecretKey? {
        return runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return@runCatching existing

            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                KEYSTORE_PROVIDER,
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        }.getOrNull()
    }

    /**
     * Encrypts [plainText] with the Keystore-backed AES-256-GCM key. Returns null when the key
     * cannot be obtained or encryption fails, so callers fail closed instead of silently
     * downgrading to plaintext. An empty input is treated as "nothing to store" and returns null.
     */
    fun encrypt(plainText: String): String? {
        if (plainText.isEmpty()) return null
        val key = getOrCreateKey() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val buffer = ByteBuffer.allocate(4 + iv.size + encrypted.size)
            buffer.putInt(iv.size)
            buffer.put(iv)
            buffer.put(encrypted)
            PREFIX_KEYSTORE + Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
        }.getOrNull()
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        return when {
            stored.startsWith(PREFIX_KEYSTORE) -> {
                runCatching {
                    val key = getOrCreateKey() ?: return ""
                    val raw = Base64.decode(stored.removePrefix(PREFIX_KEYSTORE), Base64.NO_WRAP)
                    val buffer = ByteBuffer.wrap(raw)
                    val ivSize = buffer.int
                    val iv = ByteArray(ivSize)
                    buffer.get(iv)
                    val cipherText = ByteArray(buffer.remaining())
                    buffer.get(cipherText)
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH, iv))
                    String(cipher.doFinal(cipherText), Charsets.UTF_8)
                }.getOrDefault("")
            }

            stored.startsWith(PREFIX_FALLBACK) -> {
                runCatching {
                    String(Base64.decode(stored.removePrefix(PREFIX_FALLBACK), Base64.NO_WRAP), Charsets.UTF_8)
                }.getOrDefault("")
            }

            else -> stored
        }
    }
}
