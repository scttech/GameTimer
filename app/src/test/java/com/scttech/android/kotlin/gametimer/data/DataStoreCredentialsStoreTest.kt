package com.scttech.android.kotlin.gametimer.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.scttech.android.kotlin.gametimer.domain.device.kasa.KasaCredentials
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Reversible and obviously not the plain text, standing in for the Android Keystore (absent on the JVM). */
private class FakeSecretBox(var failToDecrypt: Boolean = false) : SecretBox {
    override fun encrypt(plain: String): String = "enc:" + plain.reversed()

    override fun decrypt(encoded: String): String {
        check(!failToDecrypt) { "key lost" }
        return encoded.removePrefix("enc:").reversed()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreCredentialsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun newPrefsFile(): File = folder.newFile("secrets.preferences_pb").also { it.delete() }

    private fun TestScope.newStore(box: SecretBox = FakeSecretBox(), file: File = newPrefsFile()) =
        DataStoreCredentialsStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file }),
            box,
        )

    @Test
    fun `nothing is saved at first`() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        assertNull(store.plugCredentials())
        assertNull(store.plugUsername.first())
    }

    @Test
    fun `a saved login comes back`() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        store.savePlugCredentials(KasaCredentials("parent@example.com", "s3cret"))
        val loaded = checkNotNull(store.plugCredentials())
        assertEquals("parent@example.com", loaded.username)
        assertEquals("s3cret", loaded.password)
        assertEquals("parent@example.com", store.plugUsername.first())
    }

    @Test
    fun `the password is not stored in the clear`() = runTest(UnconfinedTestDispatcher()) {
        val file = newPrefsFile()
        newStore(file = file).savePlugCredentials(KasaCredentials("parent@example.com", "s3cret-password"))
        val onDisk = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(onDisk.contains("s3cret-password"))
        assertTrue(onDisk.contains("parent@example.com"))
    }

    @Test
    fun `a password that cannot be decrypted counts as not saved`() = runTest(UnconfinedTestDispatcher()) {
        val box = FakeSecretBox()
        val store = newStore(box)
        store.savePlugCredentials(KasaCredentials("parent@example.com", "s3cret"))
        box.failToDecrypt = true
        assertNull(store.plugCredentials())
    }

    @Test
    fun `clearing removes the login`() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        store.savePlugCredentials(KasaCredentials("parent@example.com", "s3cret"))
        store.clearPlugCredentials()
        assertNull(store.plugCredentials())
        assertNull(store.plugUsername.first())
    }
}
