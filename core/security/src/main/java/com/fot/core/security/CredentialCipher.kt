package com.fot.core.security

import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import kotlinx.serialization.Serializable
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted credential envelope stored at rest. Contains no key material; the AES key remains
 * in Android Keystore. Never log or back up this object together with a backup of the key.
 */
@Serializable
data class SealedCredential(
    val version: Int = VERSION,
    val algorithm: String = ALGORITHM,
    val ivHex: String,
    val ciphertextHex: String,
) {
    companion object {
        const val VERSION = 1
        const val ALGORITHM = "AES-256-GCM"
    }
}

/**
 * AES-256-GCM credential encryption using a Keystore-backed key provider. A fresh randomized IV
 * is generated per encryption and authenticated associated data binds ciphertext to its owner
 * and purpose. Phase 2 stores no credentials; this is the tested foundation for later phases.
 */
class CredentialCipher(
    private val keyProvider: AesKeyProvider,
    private val alias: String = DEFAULT_ALIAS,
) {
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray): FotResult<SealedCredential> {
        val key = when (val keyResult = keyProvider.getOrCreateKey(alias)) {
            is FotResult.Success -> keyResult.value
            is FotResult.Failure -> return FotResult.Failure(keyResult.error)
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(associatedData)
            val ciphertext = cipher.doFinal(plaintext)
            FotResult.Success(
                SealedCredential(
                    version = SealedCredential.VERSION,
                    algorithm = SealedCredential.ALGORITHM,
                    ivHex = FotHex.encode(cipher.iv),
                    ciphertextHex = FotHex.encode(ciphertext),
                ),
            )
        } catch (t: Throwable) {
            FotResult.Failure(
                FotError("CREDENTIAL_ENCRYPT_FAILED", "Credential material could not be encrypted.", ErrorCategory.UNKNOWN),
            )
        }
    }

    fun decrypt(sealed: SealedCredential, associatedData: ByteArray): FotResult<ByteArray> {
        if (sealed.version != SealedCredential.VERSION || sealed.algorithm != SealedCredential.ALGORITHM) {
            return FotResult.Failure(
                FotError("CREDENTIAL_UNSUPPORTED", "Stored credential format is not supported.", ErrorCategory.VALIDATION),
            )
        }
        val iv = FotHex.decode(sealed.ivHex)
        val ciphertext = FotHex.decode(sealed.ciphertextHex)
        if (iv == null || ciphertext == null || iv.size < MIN_IV_BYTES) {
            return integrityFailure()
        }
        val key = when (val keyResult = keyProvider.getOrCreateKey(alias)) {
            is FotResult.Success -> keyResult.value
            is FotResult.Failure -> return FotResult.Failure(keyResult.error)
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(associatedData)
            FotResult.Success(cipher.doFinal(ciphertext))
        } catch (badTag: AEADBadTagException) {
            integrityFailure()
        } catch (t: Throwable) {
            integrityFailure()
        }
    }

    fun hasKey(): Boolean = keyProvider.hasKey(alias)

    fun destroyKey(): FotResult<Unit> = keyProvider.deleteKey(alias)

    private fun integrityFailure(): FotResult.Failure = FotResult.Failure(
        FotError(
            code = "CREDENTIAL_INTEGRITY_FAILED",
            message = "Stored credential could not be decrypted. It may be corrupted, tampered with, or bound to another installation.",
            category = ErrorCategory.BLOCKED_BY_POLICY,
        ),
    )

    companion object {
        const val DEFAULT_ALIAS = "fot.credentials.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val MIN_IV_BYTES = 12
    }
}
