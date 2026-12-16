package com.scttech.android.kotlin.gametimer.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private class ReversingBox(var failToDecrypt: Boolean = false) : SecretBox {
    override fun encrypt(plain: String): String = "enc:" + plain.reversed()

    override fun decrypt(encoded: String): String {
        check(!failToDecrypt) { "key lost" }
        return encoded.removePrefix("enc:").reversed()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreTvPairingStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun file(): File = folder.newFile("secrets.preferences_pb").also { it.delete() }

    private fun TestScope.newStore(box: SecretBox = ReversingBox(), file: File = file()) =
        DataStoreTvPairingStore(PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file }), box)

    @Test
    fun `nothing is paired at first`() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        assertNull(store.load("10.0.0.9"))
        assertNull(store.pairedHost.first())
    }

    @Test
    fun `a pairing comes back for its address only`() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        store.save("10.0.0.9", TvPairing("client-key", "abcd"))
        val loaded = checkNotNull(store.load("10.0.0.9"))
        assertEquals("client-key", loaded.clientKey)
        assertEquals("abcd", loaded.certSha256)
        assertEquals("10.0.0.9", store.pairedHost.first())
        assertNull(store.load("10.0.0.10"))
    }

    @Test
    fun `a pairing without a certificate drops the old one`() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        store.save("10.0.0.9", TvPairing("k1", "abcd"))
        store.save("10.0.0.9", TvPairing("k2", null))
        assertNull(store.load("10.0.0.9")?.certSha256)
    }

    @Test
    fun `the client key is not stored in the clear`() = runTest(UnconfinedTestDispatcher()) {
        val file = file()
        newStore(file = file).save("10.0.0.9", TvPairing("super-secret-key", null))
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("super-secret-key"))
    }

    @Test
    fun `a key that cannot be decrypted counts as not paired`() = runTest(UnconfinedTestDispatcher()) {
        val box = ReversingBox()
        val store = newStore(box)
        store.save("10.0.0.9", TvPairing("k", null))
        box.failToDecrypt = true
        assertNull(store.load("10.0.0.9"))
    }

    @Test
    fun `clearing forgets everything`() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        store.save("10.0.0.9", TvPairing("k", "abcd"))
        store.clear()
        assertNull(store.load("10.0.0.9"))
        assertNull(store.pairedHost.first())
    }
}
