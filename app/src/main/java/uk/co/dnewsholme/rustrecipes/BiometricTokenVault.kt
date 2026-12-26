package uk.co.dnewsholme.rustrecipes

import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Hardware-backed vault for the biometric sign-in API token.
 *
 * Uses a hybrid envelope:
 * - A random 256-bit AES-GCM key encrypts the API token.
 * - An RSA-2048 OAEP keypair in AndroidKeyStore (requiring BIOMETRIC_STRONG authentication
 *   for every private-key decrypt) wraps the AES key.
 * - Because the public key never requires user auth, saving/migrating a token works silently,
 *   while unwrapping/reading it requires a genuine BiometricPrompt CryptoObject unlock.
 */
class BiometricTokenVault(
    private val keyPairProvider: KeyPairProvider = AndroidKeyStoreProvider()
) {
    interface KeyPairProvider {
        fun getOrCreatePublicKey(): PublicKey
        fun getPrivateKey(): PrivateKey?
        fun deleteKey()
    }

    sealed class DecryptCipherResult {
        data class Ready(val cipher: Cipher) : DecryptCipherResult()
        data object KeyInvalidated : DecryptCipherResult()
        data object Missing : DecryptCipherResult()
        data class Error(val message: String) : DecryptCipherResult()
    }

    fun hasEncryptedToken(prefs: SharedPreferences): Boolean {
        return !prefs.getString(KEY_WRAPPED_AES_KEY, null).isNullOrBlank() &&
            !prefs.getString(KEY_GCM_IV, null).isNullOrBlank() &&
            !prefs.getString(KEY_CIPHERTEXT, null).isNullOrBlank()
    }

    fun storeToken(prefs: SharedPreferences, token: String, tokenId: String): Boolean {
        val clean = token.trim()
        if (clean.isEmpty()) return false
        return try {
            val publicKey = keyPairProvider.getOrCreatePublicKey()
            val aesKeyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }

            val wrappedKey = try {
                val aesCipher = Cipher.getInstance(AES_TRANSFORMATION)
                aesCipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(aesKeyBytes, "AES"),
                    GCMParameterSpec(128, iv)
                )
                val ciphertext = aesCipher.doFinal(clean.toByteArray(Charsets.UTF_8))

                val rsaCipher = Cipher.getInstance(RSA_TRANSFORMATION)
                rsaCipher.init(Cipher.ENCRYPT_MODE, publicKey, OAEP_SPEC)
                val wrapped = rsaCipher.doFinal(aesKeyBytes)

                prefs.edit {
                    putBoolean(KEY_BIOMETRIC_LOCK, true)
                    putString(KEY_BIOMETRIC_TOKEN_ID, tokenId.trim())
                    putString(KEY_WRAPPED_AES_KEY, Base64.encodeToString(wrapped, Base64.NO_WRAP))
                    putString(KEY_GCM_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    putString(KEY_CIPHERTEXT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                    remove(KEY_LEGACY_PLAINTEXT_TOKEN)
                    remove(KEY_BIOMETRIC_SAVED_COOKIE)
                }
                wrapped
            } finally {
                aesKeyBytes.fill(0)
            }
            wrappedKey.isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    fun migrateLegacyPlaintextIfNeeded(prefs: SharedPreferences): Boolean {
        val hadSavedCookie = prefs.contains(KEY_BIOMETRIC_SAVED_COOKIE)
        if (hadSavedCookie) {
            prefs.edit { remove(KEY_BIOMETRIC_SAVED_COOKIE) }
        }
        val legacy = prefs.getString(KEY_LEGACY_PLAINTEXT_TOKEN, null)
        if (legacy.isNullOrBlank()) return false
        if (hasEncryptedToken(prefs)) {
            prefs.edit { remove(KEY_LEGACY_PLAINTEXT_TOKEN) }
            return true
        }
        val tokenId = prefs.getString(KEY_BIOMETRIC_TOKEN_ID, "").orEmpty()
        val migrated = storeToken(prefs, legacy, tokenId)
        if (!migrated) {
            prefs.edit { remove(KEY_LEGACY_PLAINTEXT_TOKEN) }
        }
        return migrated
    }

    fun createDecryptCipher(prefs: SharedPreferences): DecryptCipherResult {
        if (!hasEncryptedToken(prefs)) return DecryptCipherResult.Missing
        val privateKey = try {
            keyPairProvider.getPrivateKey()
        } catch (_: Exception) {
            null
        } ?: return DecryptCipherResult.Missing

        return try {
            val rsaCipher = Cipher.getInstance(RSA_TRANSFORMATION)
            rsaCipher.init(Cipher.DECRYPT_MODE, privateKey, OAEP_SPEC)
            DecryptCipherResult.Ready(rsaCipher)
        } catch (_: KeyPermanentlyInvalidatedException) {
            clear(prefs)
            DecryptCipherResult.KeyInvalidated
        } catch (e: Exception) {
            DecryptCipherResult.Error(e.message ?: "Unable to initialize biometric key.")
        }
    }

    fun decryptToken(prefs: SharedPreferences, unlockedCipher: Cipher): String? {
        val wrappedB64 = prefs.getString(KEY_WRAPPED_AES_KEY, null) ?: return null
        val ivB64 = prefs.getString(KEY_GCM_IV, null) ?: return null
        val ctB64 = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        return try {
            val wrappedKey = Base64.decode(wrappedB64, Base64.NO_WRAP)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val ciphertext = Base64.decode(ctB64, Base64.NO_WRAP)

            val aesKeyBytes = unlockedCipher.doFinal(wrappedKey)
            val aesCipher = Cipher.getInstance(AES_TRANSFORMATION)
            aesCipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(aesKeyBytes, "AES"),
                GCMParameterSpec(128, iv)
            )
            String(aesCipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun clear(prefs: SharedPreferences) {
        prefs.edit {
            putBoolean(KEY_BIOMETRIC_LOCK, false)
            remove(KEY_LEGACY_PLAINTEXT_TOKEN)
            remove(KEY_BIOMETRIC_TOKEN_ID)
            remove(KEY_BIOMETRIC_SAVED_COOKIE)
            remove(KEY_WRAPPED_AES_KEY)
            remove(KEY_GCM_IV)
            remove(KEY_CIPHERTEXT)
        }
        try {
            keyPairProvider.deleteKey()
        } catch (_: Exception) {
        }
    }

    class AndroidKeyStoreProvider : KeyPairProvider {
        private fun loadKeyStore(): KeyStore =
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        override fun getOrCreatePublicKey(): PublicKey {
            val ks = loadKeyStore()
            ks.getCertificate(KEY_ALIAS)?.publicKey?.let { return it }

            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE)
            val specBuilder = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .setUserAuthenticationRequired(true)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                specBuilder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            } else {
                @Suppress("DEPRECATION")
                specBuilder.setUserAuthenticationValidityDurationSeconds(-1)
            }
            specBuilder.setInvalidatedByBiometricEnrollment(true)

            kpg.initialize(specBuilder.build())
            return kpg.generateKeyPair().public
        }

        override fun getPrivateKey(): PrivateKey? {
            val ks = loadKeyStore()
            return ks.getKey(KEY_ALIAS, null) as? PrivateKey
        }

        override fun deleteKey() {
            val ks = loadKeyStore()
            if (ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "rustrecipes_biometric_rsa_v1"
        private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val RSA_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"

        val OAEP_SPEC: OAEPParameterSpec = OAEPParameterSpec(
            "SHA-256",
            "MGF1",
            MGF1ParameterSpec.SHA1,
            PSource.PSpecified.DEFAULT
        )

        const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        const val KEY_BIOMETRIC_SAVED_COOKIE = "biometric_saved_cookie"
        const val KEY_LEGACY_PLAINTEXT_TOKEN = "biometric_api_token"
        const val KEY_BIOMETRIC_TOKEN_ID = "biometric_api_token_id"
        const val KEY_WRAPPED_AES_KEY = "biometric_token_wrapped_key"
        const val KEY_GCM_IV = "biometric_token_iv"
        const val KEY_CIPHERTEXT = "biometric_token_ct"
    }
}
