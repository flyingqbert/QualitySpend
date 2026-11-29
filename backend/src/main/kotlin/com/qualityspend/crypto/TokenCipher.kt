package com.qualityspend.crypto

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts Plaid access tokens before they are stored. Locally this is AES-256-GCM with a key
 * from TOKEN_ENCRYPTION_KEY; in Google Cloud it is swapped for Cloud KMS envelope encryption.
 */
interface TokenCipher {
    fun encrypt(plaintext: String): ByteArray
    fun decrypt(ciphertext: ByteArray): String
}

class AesGcmTokenCipher(key: ByteArray) : TokenCipher {
    private val keySpec = SecretKeySpec(key.copyOf().also { require(it.size == 32) { "key must be 32 bytes" } }, "AES")
    private val random = SecureRandom()

    /** Output layout: 1 version byte, 12-byte nonce, ciphertext + 16-byte tag. */
    override fun encrypt(plaintext: String): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        val body = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return byteArrayOf(VERSION) + nonce + body
    }

    override fun decrypt(ciphertext: ByteArray): String {
        require(ciphertext.size > 1 + NONCE_BYTES && ciphertext[0] == VERSION) { "unrecognized token format" }
        val nonce = ciphertext.copyOfRange(1, 1 + NONCE_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        return String(cipher.doFinal(ciphertext, 1 + NONCE_BYTES, ciphertext.size - 1 - NONCE_BYTES), Charsets.UTF_8)
    }

    private companion object {
        const val VERSION: Byte = 1
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        val AAD = "qualityspend:plaid-access-token".toByteArray()
    }
}
