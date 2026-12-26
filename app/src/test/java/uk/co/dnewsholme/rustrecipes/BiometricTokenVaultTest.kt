package uk.co.dnewsholme.rustrecipes

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BiometricTokenVaultTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var provider: InMemoryKeyPairProvider
    private lateinit var vault: BiometricTokenVault

    private class InMemoryKeyPairProvider : BiometricTokenVault.KeyPairProvider {
        private var kp: KeyPair? = null
        var deleted = false

        override fun getOrCreatePublicKey(): PublicKey {
            if (kp == null) {
                kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            }
            return kp!!.public
        }

        override fun getPrivateKey(): PrivateKey? = kp?.private

        override fun deleteKey() {
            kp = null
            deleted = true
        }
    }

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        prefs = context.getSharedPreferences("biometric_vault_test", Context.MODE_PRIVATE)
        prefs.edit { clear() }
        provider = InMemoryKeyPairProvider()
        vault = BiometricTokenVault(provider)
    }

    @Test
    fun store_encryptsToken_removesPlaintext_andRoundTrips() {
        assertTrue(vault.storeToken(prefs, "rr_tok_secret_123", "tok-id-9"))
        assertTrue(vault.hasEncryptedToken(prefs))
        assertNull(prefs.getString(BiometricTokenVault.KEY_LEGACY_PLAINTEXT_TOKEN, null))
        assertEquals("tok-id-9", prefs.getString(BiometricTokenVault.KEY_BIOMETRIC_TOKEN_ID, null))

        val cipherRes = vault.createDecryptCipher(prefs)
        assertTrue(cipherRes is BiometricTokenVault.DecryptCipherResult.Ready)
        val cipher = (cipherRes as BiometricTokenVault.DecryptCipherResult.Ready).cipher
        assertEquals("rr_tok_secret_123", vault.decryptToken(prefs, cipher))
    }

    @Test
    fun migrateLegacyPlaintextIfNeeded_encryptsAndDeletesPlaintextAndSavedCookie() {
        prefs.edit {
            putBoolean(BiometricTokenVault.KEY_BIOMETRIC_LOCK, true)
            putString(BiometricTokenVault.KEY_LEGACY_PLAINTEXT_TOKEN, "legacy_token_xyz")
            putString(BiometricTokenVault.KEY_BIOMETRIC_SAVED_COOKIE, "admin_session=old")
            putString(BiometricTokenVault.KEY_BIOMETRIC_TOKEN_ID, "legacy-id")
        }

        assertTrue(vault.migrateLegacyPlaintextIfNeeded(prefs))
        assertTrue(vault.hasEncryptedToken(prefs))
        assertNull(prefs.getString(BiometricTokenVault.KEY_LEGACY_PLAINTEXT_TOKEN, null))
        assertNull(prefs.getString(BiometricTokenVault.KEY_BIOMETRIC_SAVED_COOKIE, null))

        val cipher = (vault.createDecryptCipher(prefs) as BiometricTokenVault.DecryptCipherResult.Ready).cipher
        assertEquals("legacy_token_xyz", vault.decryptToken(prefs, cipher))
    }

    @Test
    fun migrateLegacyPlaintextIfNeeded_removesLegacySecretsEvenOnFailure() {
        val failingVault = BiometricTokenVault(object : BiometricTokenVault.KeyPairProvider {
            override fun getOrCreatePublicKey(): PublicKey = throw IllegalStateException("keystore broken")
            override fun getPrivateKey(): PrivateKey? = null
            override fun deleteKey() {}
        })
        prefs.edit {
            putString(BiometricTokenVault.KEY_LEGACY_PLAINTEXT_TOKEN, "legacy_token_fail")
            putString(BiometricTokenVault.KEY_BIOMETRIC_SAVED_COOKIE, "admin_session=old")
        }

        assertFalse(failingVault.migrateLegacyPlaintextIfNeeded(prefs))
        assertNull(prefs.getString(BiometricTokenVault.KEY_LEGACY_PLAINTEXT_TOKEN, null))
        assertNull(prefs.getString(BiometricTokenVault.KEY_BIOMETRIC_SAVED_COOKIE, null))
    }

    @Test
    fun clear_removesCiphertextAndDeletesKey() {
        assertTrue(vault.storeToken(prefs, "rr_tok_abc", "id1"))
        vault.clear(prefs)

        assertFalse(vault.hasEncryptedToken(prefs))
        assertFalse(prefs.getBoolean(BiometricTokenVault.KEY_BIOMETRIC_LOCK, true))
        assertTrue(provider.deleted)
        assertTrue(vault.createDecryptCipher(prefs) is BiometricTokenVault.DecryptCipherResult.Missing)
        assertNotNull(prefs)
    }
}
