package com.quorfee.quinnie.phone.storage

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Authenticated encryption primitive backing [AndroidKeystoreSecretStore].
 */
interface SecretCipher {
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray
    fun decrypt(envelope: ByteArray, associatedData: ByteArray): ByteArray
}

/**
 * AES-256-GCM authenticated encryption using a [SecretKey] supplied by [secretKeyProvider].
 *
 * Envelope format: `[1-byte version=1][1-byte ivLength][iv bytes][ciphertext + 128-bit GCM tag]`.
 * Binds [associatedData] (the `keystoreRef`) via GCM AAD to prevent cross-entry ciphertext swaps.
 */
class AesGcmSecretCipher(
    private val secretKeyProvider: () -> SecretKey,
) : SecretCipher {

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKeyProvider())
        if (associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        val iv = cipher.iv
        require(iv.size in 1..255) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext)

        val envelope = ByteArray(2 + iv.size + ciphertext.size)
        envelope[0] = ENVELOPE_VERSION
        envelope[1] = iv.size.toByte()
        System.arraycopy(iv, 0, envelope, 2, iv.size)
        System.arraycopy(ciphertext, 0, envelope, 2 + iv.size, ciphertext.size)
        return envelope
    }

    override fun decrypt(envelope: ByteArray, associatedData: ByteArray): ByteArray {
        require(envelope.size >= 3) { "Encrypted secret envelope is truncated" }
        val version = envelope[0]
        require(version == ENVELOPE_VERSION) { "Unsupported secret envelope version: $version" }
        val ivLen = envelope[1].toInt() and 0xFF
        require(envelope.size > 2 + ivLen) { "Encrypted secret envelope has invalid IV length: $ivLen" }

        val iv = envelope.copyOfRange(2, 2 + ivLen)
        val ciphertext = envelope.copyOfRange(2 + ivLen, envelope.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKeyProvider(), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        return cipher.doFinal(ciphertext)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val ENVELOPE_VERSION: Byte = 1
    }
}

/**
 * Hardware/TEE-backed 256-bit AES-GCM key provider using Android's native `AndroidKeyStore`.
 * Key material never leaves the Android Keystore.
 */
class AndroidKeystoreKeyProvider(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) {
    fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            return existing.secretKey
        }

        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "quinnie_master_secret_key_v1"
    }
}
