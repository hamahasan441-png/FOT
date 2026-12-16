package com.fot.core.network.contract

import kotlinx.serialization.Serializable

/**
 * Standard FOT error envelope (contract v1). Every non-2xx JSON response from a future FOT
 * backend uses this shape. Messages are user-safe and never contain secrets.
 */
@Serializable
data class ApiErrorBody(
    val code: String,
    val message: String,
    val correlationId: String? = null,
    val retryable: Boolean = false,
)

@Serializable
data class ApiErrorEnvelope(val error: ApiErrorBody)

/** GET v1/health response. Used only when a backend exists (D13-08 UNDECIDED). */
@Serializable
data class HealthResponseDto(
    val status: String,
    val contractVersion: String,
    val serverTimeEpochMs: Long,
    val services: Map<String, String> = emptyMap(),
)

@Serializable
data class AttestationProofDto(
    val kind: String,
    val certificateChainHex: List<String>,
    val nonce: String,
)

/**
 * POST v1/installations/register request. Proof of possession is an ECDSA P-256 signature
 * (SHA-256) by the Android Keystore installation key over a server-issued registration nonce.
 */
@Serializable
data class DeviceRegistrationRequestDto(
    val installId: String,
    val platform: String = "android",
    val appVersion: String,
    val publicKeySpkiHex: String,
    val algorithm: String,
    val proofOfPossessionHex: String,
    val attestation: AttestationProofDto? = null,
)

/**
 * POST v1/installations/register and /refresh response. Token fields are sensitive and are
 * redacted from toString(); they must never be persisted in ordinary preferences or logs.
 */
@Serializable
data class DeviceRegistrationResponseDto(
    val installId: String,
    val registrationState: String,
    val deviceToken: String? = null,
    val refreshHandle: String? = null,
    val tokenExpiresAtEpochMs: Long? = null,
    val serverTimeEpochMs: Long,
    val contractVersion: String = "v1",
) {
    override fun toString(): String =
        "DeviceRegistrationResponseDto(installId=$installId, registrationState=$registrationState, " +
            "deviceToken=[REDACTED], refreshHandle=[REDACTED], " +
            "tokenExpiresAtEpochMs=$tokenExpiresAtEpochMs, serverTimeEpochMs=$serverTimeEpochMs, contractVersion=$contractVersion)"
}

@Serializable
data class RefreshRegistrationRequestDto(
    val installId: String,
    val refreshHandle: String,
) {
    override fun toString(): String = "RefreshRegistrationRequestDto(installId=$installId, refreshHandle=[REDACTED])"
}

@Serializable
data class RevokeRegistrationRequestDto(
    val installId: String,
    val reason: String,
)
