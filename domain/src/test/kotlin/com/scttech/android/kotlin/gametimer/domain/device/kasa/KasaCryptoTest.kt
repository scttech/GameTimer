package com.scttech.android.kotlin.gametimer.domain.device.kasa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

private fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/**
 * Every expected value here was produced by python-kasa itself (`KlapTransport`, `KlapEncryptionSession` and
 * `XorEncryption`), so these tests pin the port to the reference implementation instead of to my reading of it.
 */
class KasaCryptoTest {
    private val credentials = KasaCredentials("user@example.com", "correct horse battery")
    private val localSeed = ByteArray(16) { it.toByte() }
    private val remoteSeed = ByteArray(16) { (it + 16).toByte() }

    @Test
    fun `auth hash and both handshake hashes match python-kasa`() {
        val auth = KlapCrypto.authHash(credentials)
        assertEquals("7dd357da58ac20b4e758f7665cb03d4e", auth.toHex())
        assertEquals(
            "d79d9df971db7ba677d37f20eef5b4f352ecdc306223d56c93a2efb819b596f0",
            KlapCrypto.handshake1Hash(localSeed, auth).toHex(),
        )
        assertEquals(
            "1c9ce547d790eb9c29bf6ee6d622465287ced13f010c03b16bf07dc402c668bb",
            KlapCrypto.handshake2Hash(remoteSeed, auth).toHex(),
        )
    }

    @Test
    fun `session encryption matches python-kasa, including the sequence number`() {
        val session = KlapSession(localSeed, remoteSeed, KlapCrypto.authHash(credentials))
        assertEquals(920865430, session.sequence)

        val (first, seq1) = session.encrypt("""{"system":{"get_sysinfo":{}}}""".toByteArray())
        assertEquals(920865431, seq1)
        assertEquals(
            "f5128641474002b6dcfc3104cdb339f6ab1b79965d118b41a3bf5be5c2e87f419924dbe0d998733d5f0b21840ddd986a" +
                "7e9a49ea6137cc39410d957d6aa3b61a",
            first.toHex(),
        )

        val (second, seq2) = session.encrypt("""{"system":{"set_relay_state":{"state":0}}}""".toByteArray())
        assertEquals(920865432, seq2)
        assertEquals(
            "794d160a8299fda2836bd185c4da4cb739a7ba444bd914f0532849c70e9eea148f490213120cdae84a191ce6eef1eb9d" +
                "7579278480e1b4442ff7fa82c469570e5ac4a52f265f4161928987e98e647079",
            second.toHex(),
        )
    }

    @Test
    fun `a reply made by python-kasa decrypts`() {
        val session = KlapSession(localSeed, remoteSeed, KlapCrypto.authHash(credentials))
        val reply = hex(
            "d0065a92cbca5f43a2fc5b8164f3c6d839ff40bf56ea6b21daeb1cdc2d4e869c9924dbe0d998733d5f0b21840ddd986a" +
                "524c4c3e536c78f368f1691eed69616e4a0942c471c8fe8ce3126faecb18ca3ff2826a8c8d8ae21620c2ea424faf03ba",
        )
        val plain = session.decrypt(reply, 920865431)
        assertEquals("""{"system":{"get_sysinfo":{"relay_state":1,"err_code":0}}}""", String(plain))
    }

    @Test
    fun `encryptFor and decrypt round trip for any sequence`() {
        val session = KlapSession(localSeed, remoteSeed, KlapCrypto.authHash(credentials))
        val message = """{"hello":"wörld"}""".toByteArray()
        assertArrayEquals(message, session.decrypt(session.encryptFor(message, 7), 7))
    }

    @Test
    fun `the password is never printed`() {
        assertFalse(credentials.toString().contains("horse"))
    }

    @Test
    fun `legacy xor encoding matches python-kasa`() {
        assertEquals(
            "0000001dd0f281f88bff9af7d5ef94b6d1b4c09fec95e68fe187e8caf08bf68bf6",
            LegacyTransport.encrypt("""{"system":{"get_sysinfo":{}}}""").toHex(),
        )
        assertEquals(
            "0000002ad0f281f88bff9af7d5ef94b6c5a0d48bf99cf091e8b7c4b0d1a5c0e2d8a381f286e793f6d4eedfa2dfa2",
            LegacyTransport.encrypt("""{"system":{"set_relay_state":{"state":1}}}""").toHex(),
        )
        val body = hex("d0f281f88bff9af7d5ef94b6d1b4c09fec95e68fe187e8caf08bf68bf6")
        assertEquals("""{"system":{"get_sysinfo":{}}}""", LegacyTransport.decrypt(body))
    }
}
