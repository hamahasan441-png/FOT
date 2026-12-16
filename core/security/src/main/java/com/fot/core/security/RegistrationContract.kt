package com.fot.core.security

import com.fot.core.common.FotResult
import com.fot.core.common.Secret

/**
 * Proof of device integrity for registration (Play Integrity or Key Attestation). NOT CONFIGURED
 * in Phase 2 because it requires an approved backend, cloud project and D13-08 hosting decision.
 */
data class AttestationProof(
    val kind: String,
    val certificateChainHex: List<String>,
    val nonce: String,
)

/**
 * Registration command sent to an [IdentityRegistrationPort]. The proof of possession is a
 * signature by the Android Keystore installation key over the server-issued nonce.
 */
data class RegisterDeviceCommand(
    val installId: String,
    val appVersion: String,
    val publicKeySpkiHex: String,
    val algorithm: String,
    val proofOfPossessionHex: String,
    val attestation: AttestationProof? = null,
)

/** Registered device material. Tokens are wrapped in [Secret] so they never print or log. */
data class RegisteredDevice(
    val installId: String,
    val deviceToken: Secret<String>,
    val refreshHandle: Secret<String>,
    val tokenExpiresAtEpochMs: Long,
    val contractVersion: String,
    val backendLabel: String,
)

sealed interface RegistrationOutcome {
    data class Registered(val device: RegisteredDevice) : RegistrationOutcome
    data class PendingApproval(val installId: String, val detail: String, val backendLabel: String) : RegistrationOutcome
    data class Revoked(val installId: String, val reason: String, val backendLabel: String) : RegistrationOutcome
}

sealed interface RegistrationStatus {
    data class Active(val installId: String, val tokenExpiresAtEpochMs: Long?, val backendLabel: String) : RegistrationStatus
    data class Pending(val installId: String, val backendLabel: String) : RegistrationStatus
    data class Revoked(val installId: String, val reason: String, val backendLabel: String) : RegistrationStatus
}

/**
 * Installation registration contract. The only active implementation in Phase 2 is the
 * clearly-labelled in-memory LOCAL_MOCK adapter; no network request is made and no production
 * backend endpoint is claimed to exist (D13-08 UNDECIDED).
 *
 * Lifecycle:
 * 1. register: send installId + public key + proof of possession (and attestation when configured).
 * 2. refresh: rotate token using the refresh handle before expiry; server may revoke at any time.
 * 3. revoke: on explicit reset or server decision; revoked installations must re-provision locally.
 */
interface IdentityRegistrationPort {
    val backendLabel: String
    suspend fun register(command: RegisterDeviceCommand): FotResult<RegistrationOutcome>
    suspend fun refresh(installId: String, refreshHandle: Secret<String>): FotResult<RegistrationOutcome>
    suspend fun revoke(installId: String, reason: String): FotResult<Unit>
    suspend fun status(installId: String): FotResult<RegistrationStatus>
}
