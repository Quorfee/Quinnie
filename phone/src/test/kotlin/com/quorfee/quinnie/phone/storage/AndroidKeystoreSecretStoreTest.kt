package com.quorfee.quinnie.phone.storage

import com.quorfee.quinnie.shared.model.CredentialKind
import com.quorfee.quinnie.shared.model.CredentialRef
import com.quorfee.quinnie.shared.model.Profile
import com.quorfee.quinnie.shared.model.QuinnieConfig
import com.quorfee.quinnie.shared.storage.JsonFileConfigStore
import com.quorfee.quinnie.shared.storage.SecretStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class AndroidKeystoreSecretStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryBlobStorage : EncryptedBlobStorage {
        val map = mutableMapOf<String, String>()
        override fun read(key: String): String? = map[key]
        override fun write(key: String, encodedBlob: String) {
            map[key] = encodedBlob
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun contains(key: String): Boolean = map.containsKey(key)
    }

    private fun testAes256Cipher(): AesGcmSecretCipher {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return AesGcmSecretCipher { key }
    }

    @Test
    fun encryptsSecretsWithFreshIvAndSeparatesFromNonSecretConfig() = runBlocking {
        val blobs = InMemoryBlobStorage()
        val secretStore = AndroidKeystoreSecretStore(testAes256Cipher(), blobs)
        val configFile = File(tempFolder.root, PhoneStorage.CONFIG_FILE_NAME)
        val configStore = JsonFileConfigStore(configFile)

        val ref = SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)
        val rawPat = "github_pat_11EXAMPLE_SUPER_SECRET_TOKEN"

        assertFalse(secretStore.hasSecret(ref))
        assertNull(secretStore.getSecret(ref))

        secretStore.putSecret(ref, rawPat)
        assertTrue(secretStore.hasSecret(ref))
        assertEquals(rawPat, secretStore.getSecret(ref))

        val firstBlob = blobs.read(ref)!!
        assertFalse("Ciphertext blob must never contain plaintext token", firstBlob.contains(rawPat))

        // Overwriting the same secret rotates IV so ciphertext differs
        secretStore.putSecret(ref, rawPat)
        val secondBlob = blobs.read(ref)!!
        assertNotEquals(firstBlob, secondBlob)
        assertEquals(rawPat, secretStore.getSecret(ref))

        // Save non-secret config pointing only to keystoreRef (ADR-004)
        val profile = Profile(
            id = "personal",
            name = "Personal",
            forge = "github",
            credentials = listOf(CredentialRef("personal", CredentialKind.FORGE_TOKEN, ref)),
        )
        configStore.save(QuinnieConfig(profiles = listOf(profile)))
        val rawConfigText = configFile.readText()
        assertTrue(rawConfigText.contains(ref))
        assertFalse("Plaintext token must never appear in config file", rawConfigText.contains(rawPat))

        // Delete removes entry cleanly
        secretStore.deleteSecret(ref)
        assertFalse(secretStore.hasSecret(ref))
        assertNull(secretStore.getSecret(ref))
    }

    @Test
    fun gcmAadRejectsCrossEntryCiphertextSwap() = runBlocking {
        val blobs = InMemoryBlobStorage()
        val secretStore = AndroidKeystoreSecretStore(testAes256Cipher(), blobs)

        val refA = SecretStore.keystoreRefFor("personal", CredentialKind.FORGE_TOKEN)
        val refB = SecretStore.keystoreRefFor("work", CredentialKind.FORGE_TOKEN)
        secretStore.putSecret(refA, "token-for-personal")

        // Simulate tampering: copy encrypted blob from refA under refB
        blobs.write(refB, blobs.read(refA)!!)

        try {
            secretStore.getSecret(refB)
            fail("Expected AEADBadTagException due to keystoreRef AAD mismatch")
        } catch (_: AEADBadTagException) {
            // expected
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankSecretValue() = runBlocking {
        val secretStore = AndroidKeystoreSecretStore(testAes256Cipher(), InMemoryBlobStorage())
        secretStore.putSecret("quinnie.personal.forge_token", "   ")
    }
}
