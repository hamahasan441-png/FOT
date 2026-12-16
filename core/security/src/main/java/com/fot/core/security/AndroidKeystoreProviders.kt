package com.fot.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Android Keystore implementation of the installation identity key provider.
 *
 * The key is generated inside "AndroidKeyStore" as an EC P-256 key pair for signing and
 * verification only (non-exportable, hardware-backed where the device supports it). It is not
 * bound to user authentication so background registration refresh can sign proofs while the
 * screen is locked; the key is deleted on reset or uninstall and never enters backups.
 *
 * Direct execution requires an Android runtime; JVM tests cover [InstallIdentityManager] with a
 * fake provider, and on-device verification is recorded in the Phase 2 test report.
 */
class AndroidKeystoreInstallKeyProvider : InstallKeyProvider {
    private val keyStore: KeyStore
        get() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun hasKey(alias: String): Boolean = runCatching { keyStore.containsAlias(alias) }.getOrDefault(false)

    override fun createKey(alias: String): FotResult<InstallKeyMaterial> {
        return try {
            val store = keyStore
            if (store.containsAlias(alias)) store.deleteEntry(alias)
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
            generator.initialize(spec)
            val keyPair = generator.generateKeyPair()
            FotResult.Success(InstallKeyMaterial(ALGORITHM_LABEL, keyPair.public.encoded))
        } catch (t: Throwable) {
            FotResult.Failure(
                FotError(
                    code = "KEYSTORE_CREATE_FAILED",
                    message = "Could not create the installation key in Android Keystore.",
                    category = ErrorCategory.UNKNOWN,
                    retryable = false,
                ),
            )
        }
    }

    override fun publicKey(alias: String): InstallKeyMaterial? = runCatching {
        keyStore.getCertificate(alias)?.publicKey?.encoded?.let { InstallKeyMaterial(ALGORITHM_LABEL, it) }
    }.getOrNull()

    override fun sign(alias: String, payload: ByteArray): FotResult<ByteArray> {
        return try {
            val entry = keyStore.getEntry(alias, null) as? KeyStore.PrivateKeyEntry
                ?: return FotResult.Failure(
                    FotError("KEYSTORE_KEY_MISSING", "Installation key is missing. Reset local app data to re-provision.", ErrorCategory.BLOCKED_BY_POLICY),
                )
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(entry.privateKey)
            signer.update(payload)
            FotResult.Success(signer.sign())
        } catch (t: Throwable) {
            FotResult.Failure(
                FotError("KEYSTORE_SIGN_FAILED", "Could not sign the proof with the installation key.", ErrorCategory.UNKNOWN),
            )
        }
    }

    override fun deleteKey(alias: String): FotResult<Unit> = runCatching {
        val store = keyStore
        if (store.containsAlias(alias)) store.deleteEntry(alias)
        FotResult.Success(Unit)
    }.getOrElse {
        FotResult.Failure(FotError("KEYSTORE_DELETE_FAILED", "Could not delete the installation key.", ErrorCategory.UNKNOWN))
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALGORITHM_LABEL = "EC_P256"
    }
}

/**
 * Android Keystore AES-256-GCM key provider for encrypting credential material at rest.
 * Randomized encryption is required; IVs are generated per encryption by the cipher and stored
 * alongside the ciphertext, never reused. No credential is stored by the app in Phase 2.
 */
class AndroidKeystoreAesKeyProvider : AesKeyProvider {
    private val keyStore: KeyStore
        get() = KeyStore.getInstance(AndroidKeystoreInstallKeyProvider.ANDROID_KEYSTORE).apply { load(null) }

    override fun hasKey(alias: String): Boolean = runCatching { keyStore.containsAlias(alias) }.getOrDefault(false)

    override fun getOrCreateKey(alias: String): FotResult<SecretKey> {
        return try {
            val store = keyStore
            (store.getKey(alias, null) as? SecretKey)?.let { return FotResult.Success(it) }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, AndroidKeystoreInstallKeyProvider.ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            generator.init(spec)
            FotResult.Success(generator.generateKey())
        } catch (t: Throwable) {
            FotResult.Failure(
                FotError("KEYSTORE_AES_FAILED", "Could not create the credential encryption key in Android Keystore.", ErrorCategory.UNKNOWN),
            )
        }
    }

    override fun deleteKey(alias: String): FotResult<Unit> = runCatching {
        val store = keyStore
        if (store.containsAlias(alias)) store.deleteEntry(alias)
        FotResult.Success(Unit)
    }.getOrElse {
        FotResult.Failure(FotError("KEYSTORE_DELETE_FAILED", "Could not delete the credential key.", ErrorCategory.UNKNOWN))
    }
}
