package com.fot.core.security

import com.fot.core.common.FotResult
import javax.crypto.SecretKey

/** Public half of an installation signing key. Public keys are not secret and may be registered. */
data class InstallKeyMaterial(
    val algorithm: String,
    val spkiDer: ByteArray,
) {
    fun spkiHex(): String = FotHex.encode(spkiDer)

    override fun equals(other: Any?): Boolean =
        other is InstallKeyMaterial && algorithm == other.algorithm && spkiDer.contentEquals(other.spkiDer)

    override fun hashCode(): Int = 31 * algorithm.hashCode() + spkiDer.contentHashCode()
}

/**
 * Abstraction over non-exportable installation signing keys (EC P-256 in Android Keystore in
 * production). The private key never leaves the provider; callers can only sign or read the
 * public key.
 */
interface InstallKeyProvider {
    fun hasKey(alias: String): Boolean
    fun createKey(alias: String): FotResult<InstallKeyMaterial>
    fun publicKey(alias: String): InstallKeyMaterial?
    fun sign(alias: String, payload: ByteArray): FotResult<ByteArray>
    fun deleteKey(alias: String): FotResult<Unit>
}

/**
 * Abstraction over AES-256-GCM keys used to encrypt credential material at rest. In production
 * the key is generated and held by Android Keystore and is never exportable.
 */
interface AesKeyProvider {
    fun hasKey(alias: String): Boolean
    fun getOrCreateKey(alias: String): FotResult<SecretKey>
    fun deleteKey(alias: String): FotResult<Unit>
}
