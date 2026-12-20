package com.quorfee.quinnie.phone.storage

import android.content.Context
import android.content.SharedPreferences
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Base64

/**
 * Key-value persistence holding ONLY Base64-encoded AES-256-GCM ciphertexts (never plaintext).
 */
interface EncryptedBlobStorage {
    fun read(key: String): String?
    fun write(key: String, encodedBlob: String)
    fun remove(key: String)
    fun contains(key: String): Boolean
}

internal class SharedPreferencesEncryptedBlobStorage(
    private val prefs: SharedPreferences,
) : EncryptedBlobStorage {
    override fun read(key: String): String? = prefs.getString(key, null)

    override fun write(key: String, encodedBlob: String) {
        prefs.edit().putString(key, encodedBlob).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun contains(key: String): Boolean = prefs.contains(key)
}

/**
 * Android Keystore-backed [SecretStore] (ADR-004, R2).
 *
 * Encrypts every token with a 256-bit AES-GCM key held in `AndroidKeyStore`, binding
 * `keystoreRef` as GCM AAD, and stores only the Base64-encoded ciphertext envelope in a
 * dedicated private SharedPreferences file completely separate from non-secret config.
 */
class AndroidKeystoreSecretStore(
    private val cipher: SecretCipher,
    private val blobStorage: EncryptedBlobStorage,
) : SecretStore {

    private val mutex = Mutex()

    override suspend fun putSecret(keystoreRef: String, secret: String): Unit = mutex.withLock {
        val ref = normalizeRef(keystoreRef)
        require(secret.isNotBlank()) { "Secret value must not be blank" }
        withContext(Dispatchers.IO) {
            val envelope = cipher.encrypt(
                plaintext = secret.toByteArray(Charsets.UTF_8),
                associatedData = ref.toByteArray(Charsets.UTF_8),
            )
            val encoded = Base64.getEncoder().encodeToString(envelope)
            blobStorage.write(ref, encoded)
        }
    }

    override suspend fun getSecret(keystoreRef: String): String? = mutex.withLock {
        val ref = normalizeRef(keystoreRef)
        withContext(Dispatchers.IO) {
            val encoded = blobStorage.read(ref) ?: return@withContext null
            val envelope = Base64.getDecoder().decode(encoded)
            val plaintext = cipher.decrypt(
                envelope = envelope,
                associatedData = ref.toByteArray(Charsets.UTF_8),
            )
            String(plaintext, Charsets.UTF_8)
        }
    }

    override suspend fun deleteSecret(keystoreRef: String): Unit = mutex.withLock {
        val ref = normalizeRef(keystoreRef)
        withContext(Dispatchers.IO) {
            blobStorage.remove(ref)
        }
    }

    override suspend fun hasSecret(keystoreRef: String): Boolean = mutex.withLock {
        val ref = normalizeRef(keystoreRef)
        withContext(Dispatchers.IO) {
            blobStorage.contains(ref)
        }
    }

    private fun normalizeRef(keystoreRef: String): String {
        val trimmed = keystoreRef.trim()
        require(trimmed.isNotBlank()) { "keystoreRef must not be blank" }
        return trimmed
    }

    companion object {
        const val SECRETS_PREFS_NAME = "quinnie_keystore_secrets"

        fun create(context: Context): AndroidKeystoreSecretStore {
            val appContext = context.applicationContext
            val keyProvider = AndroidKeystoreKeyProvider()
            val cipher = AesGcmSecretCipher(keyProvider::getOrCreateKey)
            val prefs = appContext.getSharedPreferences(SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
            return AndroidKeystoreSecretStore(
                cipher = cipher,
                blobStorage = SharedPreferencesEncryptedBlobStorage(prefs),
            )
        }
    }
}
