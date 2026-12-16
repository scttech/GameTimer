package com.scttech.android.kotlin.gametimer

import com.scttech.android.kotlin.gametimer.data.KeystoreSecretBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Needs a real Android Keystore, so it runs on a device or emulator, not on the JVM. */
class KeystoreSecretBoxTest {
    private val box = KeystoreSecretBox(alias = "gametimer_test_key")

    @Test
    fun encryptedTextDecryptsBack() {
        val encrypted = box.encrypt("s3cret-password")
        assertFalse(encrypted.contains("s3cret"))
        assertEquals("s3cret-password", box.decrypt(encrypted))
    }

    @Test
    fun eachEncryptionUsesAFreshIv() {
        assertNotEquals(box.encrypt("same"), box.encrypt("same"))
    }
}
