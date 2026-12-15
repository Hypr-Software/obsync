package com.hypr.obsync.data.prefs

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CryptoHelperInstrumentedTest {
    @Test
    fun encryptsWithAndroidKeystoreAndDecryptsBack() {
        val plaintext = "ghp_instrumented_secret_${System.currentTimeMillis()}"

        val encrypted = requireNotNull(CryptoHelper.encrypt(plaintext)) {
            "Expected Android Keystore ciphertext, but encryption failed"
        }

        assertTrue(
            "Expected Android Keystore ciphertext prefix, got: ${encrypted.take(8)}",
            encrypted.startsWith("ks:"),
        )
        assertFalse("Ciphertext must not contain the raw token", encrypted.contains(plaintext))
        assertEquals(plaintext, CryptoHelper.decrypt(encrypted))
    }
}
