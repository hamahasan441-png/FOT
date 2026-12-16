package com.fot.core.security

import com.fot.core.common.AppDispatchers
import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotClock
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.common.FixedClock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Non-secret installation identity metadata. The private key lives in Android Keystore and is
 * never represented here. This record is stored in no-backup storage, not in cloud backup.
 */
@Serializable
data class InstallIdentity(
    val installId: String,
    val publicKeySpkiHex: String,
    val createdAtEpochMs: Long,
    val keyAlias: String,
    val algorithm: String = "EC_P256",
) {
    override fun toString(): String =
        "InstallIdentity(installId=$installId, algorithm=$algorithm, keyAlias=$keyAlias, createdAtEpochMs=$createdAtEpochMs, publicKeySpkiHex=${publicKeySpkiHex.take(16)}…)"
}

/** Storage for the non-secret identity metadata. Never stores private key material or tokens. */
interface InstallIdentityStateStore {
    fun read(): InstallIdentity?
    fun write(identity: InstallIdentity): FotResult<Unit>
    fun clear()
}

/**
 * File-backed metadata store intended for a path inside noBackupFilesDir. Writes are atomic
 * (temporary file + rename). Missing or corrupt files read as null so the manager can fail safe.
 */
class FileInstallIdentityStateStore(private val file: File, private val json: Json = Json { ignoreUnknownKeys = true }) : InstallIdentityStateStore {
    override fun read(): InstallIdentity? {
        if (!file.exists()) return null
        return runCatching { json.decodeFromString(InstallIdentity.serializer(), file.readText()) }.getOrNull()
    }

    override fun write(identity: InstallIdentity): FotResult<Unit> = runCatching {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        try {
            temp.writeText(json.encodeToString(identity))
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
        FotResult.Success(Unit)
    }.getOrElse {
        FotResult.Failure(
            FotError("IDENTITY_STORE_WRITE_FAILED", "Could not save installation identity metadata on this device.", ErrorCategory.UNKNOWN),
        )
    }

    override fun clear() {
        runCatching { if (file.exists()) file.delete() }
        runCatching { File(file.parentFile, "${file.name}.tmp").delete() }
    }
}

/** In-memory store for tests. */
class InMemoryInstallIdentityStore : InstallIdentityStateStore {
    var stored: InstallIdentity? = null
    var failWrites: Boolean = false
    override fun read(): InstallIdentity? = stored
    override fun write(identity: InstallIdentity): FotResult<Unit> {
        if (failWrites) return FotResult.Failure(FotError("IDENTITY_STORE_WRITE_FAILED", "Storage unavailable.", ErrorCategory.UNKNOWN))
        stored = identity
        return FotResult.Success(Unit)
    }
    override fun clear() {
        stored = null
    }
}

sealed interface IdentityProvisionResult {
    data class Provisioned(val identity: InstallIdentity, val createdNow: Boolean) : IdentityProvisionResult
    data class Failed(val error: FotError) : IdentityProvisionResult
}

/**
 * Secure installation identity lifecycle without any conventional login.
 *
 * - First launch: generates an EC P-256 signing key in Android Keystore (via [InstallKeyProvider])
 *   and derives a stable installId from the public key and creation time.
 * - Later launches: verifies that the stored metadata still matches the Keystore public key.
 * - Failure states are explicit; a mismatch or missing key never silently produces a usable identity.
 * - [resetIdentity] is the recovery path (equivalent to clearing app data) and creates a new identity.
 */
class InstallIdentityManager(
    private val keyProvider: InstallKeyProvider,
    private val stateStore: InstallIdentityStateStore,
    private val clock: FotClock = FixedClock,
    private val alias: String = DEFAULT_ALIAS,
) {
    fun loadOrProvision(): IdentityProvisionResult {
        val hasKey = keyProvider.hasKey(alias)
        val stored = stateStore.read()

        if (hasKey) {
            if (stored == null) {
                return IdentityProvisionResult.Failed(
                    FotError(
                        code = "INSTALL_IDENTITY_METADATA_MISSING",
                        message = "The installation key exists but its local metadata is missing. Reset local app data to recover.",
                        category = ErrorCategory.BLOCKED_BY_POLICY,
                    ),
                )
            }
            val publicKey = keyProvider.publicKey(alias)
            val matches = stored.keyAlias == alias && publicKey != null && publicKey.spkiHex() == stored.publicKeySpkiHex
            return if (matches) {
                IdentityProvisionResult.Provisioned(stored, createdNow = false)
            } else {
                IdentityProvisionResult.Failed(
                    FotError(
                        code = "INSTALL_IDENTITY_INVALID",
                        message = "Stored installation identity does not match the device key. Reset local app data to recover.",
                        category = ErrorCategory.BLOCKED_BY_POLICY,
                    ),
                )
            }
        }

        // No Keystore key: any leftover metadata is stale (for example after Keystore reset). Re-provision.
        if (stored != null) stateStore.clear()
        val material = when (val created = keyProvider.createKey(alias)) {
            is FotResult.Success -> created.value
            is FotResult.Failure -> return IdentityProvisionResult.Failed(created.error)
        }
        val now = clock.nowEpochMs()
        val identity = InstallIdentity(
            installId = deriveInstallId(material.spkiDer, now),
            publicKeySpkiHex = material.spkiHex(),
            createdAtEpochMs = now,
            keyAlias = alias,
            algorithm = material.algorithm,
        )
        return when (val write = stateStore.write(identity)) {
            is FotResult.Success -> IdentityProvisionResult.Provisioned(identity, createdNow = true)
            is FotResult.Failure -> {
                // Do not leave a key without metadata; remove it so state stays recoverable.
                keyProvider.deleteKey(alias)
                IdentityProvisionResult.Failed(write.error)
            }
        }
    }

    /** Recovery: deletes the device key and metadata, then provisions a brand-new identity. */
    fun resetIdentity(): IdentityProvisionResult {
        keyProvider.deleteKey(alias)
        stateStore.clear()
        return loadOrProvision()
    }

    /** Signs a server-issued nonce with the installation key (ECDSA P-256 / SHA-256). */
    fun signProofOfPossession(payload: ByteArray): FotResult<ByteArray> = keyProvider.sign(alias, payload)

    fun currentIdentity(): InstallIdentity? {
        val stored = stateStore.read() ?: return null
        val publicKey = keyProvider.publicKey(alias) ?: return null
        return stored.takeIf { it.keyAlias == alias && publicKey.spkiHex() == it.publicKeySpkiHex }
    }

    companion object {
        const val DEFAULT_ALIAS = "fot.install.identity.v1"

        fun deriveInstallId(spkiDer: ByteArray, createdAtEpochMs: Long): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            digest.update(spkiDer)
            digest.update(createdAtEpochMs.toString().toByteArray(Charsets.UTF_8))
            return "inst_" + FotHex.encode(digest.digest().copyOf(16))
        }
    }
}

@Suppress("unused")
private val unusedDispatchers: Class<AppDispatchers> = AppDispatchers::class.java
