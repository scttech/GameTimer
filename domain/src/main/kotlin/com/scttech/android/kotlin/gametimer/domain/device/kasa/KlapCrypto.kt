package com.scttech.android.kotlin.gametimer.domain.device.kasa

import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A TP-Link account login. Deliberately not a data class: `toString` must never print the password.
 */
class KasaCredentials(val username: String, val password: String) {
    override fun toString(): String = "KasaCredentials(username=$username, password=***)"

    companion object {
        /**
         * The login a Kasa device accepts before it has been bound to an account. These are the vendor's setup
         * credentials, as listed in python-kasa (`DEFAULT_CREDENTIALS["KASA"]`).
         */
        val SetupDefault = KasaCredentials("kasa@tp-link.net", "kasaSetup")
    }
}

/**
 * The hashes and cipher of KLAP, the encrypted local protocol of newer Kasa firmware, as implemented by
 * python-kasa's `KlapTransport` (the original, MD5-based variant used for `IOT.KLAP` devices). Pinned to
 * python-kasa's own output by `KlapCryptoTest`.
 */
internal object KlapCrypto {
    fun authHash(credentials: KasaCredentials): ByteArray =
        md5(md5(credentials.username.toByteArray()) + md5(credentials.password.toByteArray()))

    /** What the device proves it knows in the reply to handshake 1. */
    fun handshake1Hash(localSeed: ByteArray, authHash: ByteArray): ByteArray = sha256(localSeed + authHash)

    /** The body of handshake 2, proving we know it too. */
    fun handshake2Hash(remoteSeed: ByteArray, authHash: ByteArray): ByteArray = sha256(remoteSeed + authHash)

    fun md5(bytes: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(bytes)

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}

/** One encrypted KLAP session. Each request uses the next sequence number, which the device expects to see. */
internal class KlapSession(localSeed: ByteArray, remoteSeed: ByteArray, authHash: ByteArray) {
    private val key: ByteArray =
        KlapCrypto.sha256("lsk".toByteArray() + localSeed + remoteSeed + authHash).copyOf(16)
    private val iv: ByteArray
    private val signature: ByteArray =
        KlapCrypto.sha256("ldk".toByteArray() + localSeed + remoteSeed + authHash).copyOf(28)

    /** The sequence number of the last request. Starts from the last four bytes of the IV hash (signed). */
    var sequence: Int
        private set

    init {
        val fullIv = KlapCrypto.sha256("iv".toByteArray() + localSeed + remoteSeed + authHash)
        iv = fullIv.copyOf(12)
        sequence = ByteBuffer.wrap(fullIv, fullIv.size - 4, 4).int
    }

    /** Returns the request body (signature followed by ciphertext) and the sequence number it was made for. */
    fun encrypt(plain: ByteArray): Pair<ByteArray, Int> {
        sequence += 1
        return encryptFor(plain, sequence) to sequence
    }

    /** Encrypts for an explicit sequence number: what the device does when it answers a request. */
    fun encryptFor(plain: ByteArray, forSequence: Int): ByteArray {
        val cipherText = cipher(Cipher.ENCRYPT_MODE, forSequence).doFinal(plain)
        val sequenceBytes = ByteBuffer.allocate(4).putInt(forSequence).array()
        return KlapCrypto.sha256(signature + sequenceBytes + cipherText) + cipherText
    }

    /** Decrypts a response to the request that was made with [forSequence]. The 32 byte signature is skipped. */
    fun decrypt(body: ByteArray, forSequence: Int): ByteArray {
        require(body.size > SIGNATURE_BYTES) { "Response too short" }
        return cipher(Cipher.DECRYPT_MODE, forSequence).doFinal(body, SIGNATURE_BYTES, body.size - SIGNATURE_BYTES)
    }

    private fun cipher(mode: Int, sequence: Int): Cipher {
        val ivWithSequence = iv + ByteBuffer.allocate(4).putInt(sequence).array()
        return Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(ivWithSequence))
        }
    }

    private companion object {
        const val SIGNATURE_BYTES = 32
    }
}
