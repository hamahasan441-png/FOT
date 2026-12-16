package com.fot.core.security

import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotClock
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.common.FixedClock
import com.fot.core.common.Secret
import com.fot.core.network.contract.AttestationProofDto
import com.fot.core.network.contract.DeviceRegistrationRequestDto
import com.fot.core.network.contract.DeviceRegistrationResponseDto

/**
 * Clearly-labelled LOCAL_MOCK registration adapter for Phase 2.
 *
 * - In-memory only; nothing is sent over the network and nothing is persisted.
 * - Deterministic token derivation per registration epoch; tokens are wrapped in [Secret].
 * - Implements register / refresh / revoke / status so lifecycle, refresh rotation and
 *   revocation can be tested end to end without a backend (D13-08 UNDECIDED).
 */
class LocalMockRegistrationAdapter(private val clock: FotClock = FixedClock) : IdentityRegistrationPort {
    override val backendLabel: String = BACKEND_LABEL

    private data class MockRecord(
        var state: String,
        var token: Secret<String>? = null,
        var refreshHandle: Secret<String>? = null,
        var tokenExpiresAtEpochMs: Long? = null,
        var revokedReason: String? = null,
        var generation: Int = 0,
    )

    private val lock = Any()
    private val records = LinkedHashMap<String, MockRecord>()
    private var issuedCounter = 0

    override suspend fun register(command: RegisterDeviceCommand): FotResult<RegistrationOutcome> = synchronized(lock) {
        if (command.installId.isBlank() || !command.installId.startsWith("inst_")) {
            return@synchronized invalid("installId must be a FOT installation identifier.")
        }
        if (command.publicKeySpkiHex.length < 32 || command.proofOfPossessionHex.length < 16) {
            return@synchronized invalid("Registration requires a public key and a proof-of-possession signature.")
        }
        val existing = records[command.installId]
        if (existing != null) {
            if (existing.state == STATE_REVOKED) {
                return@synchronized FotResult.Failure(
                    FotError(
                        code = "REGISTRATION_REVOKED",
                        message = "This installation identity was revoked. Reset local app data to create a new identity.",
                        category = ErrorCategory.UNAUTHORIZED,
                    ),
                )
            }
            return@synchronized FotResult.Success(RegisteredOutcome(existing, command.installId))
        }
        val record = MockRecord(state = STATE_ACTIVE)
        issueTokens(record, command.installId)
        records[command.installId] = record
        FotResult.Success(RegisteredOutcome(record, command.installId))
    }

    override suspend fun refresh(installId: String, refreshHandle: Secret<String>): FotResult<RegistrationOutcome> = synchronized(lock) {
        val record = records[installId]
            ?: return@synchronized FotResult.Failure(FotError("INSTALLATION_NOT_FOUND", "This installation is not registered.", ErrorCategory.NOT_FOUND))
        if (record.state == STATE_REVOKED) {
            return@synchronized FotResult.Success(
                RegistrationOutcome.Revoked(installId, record.revokedReason ?: "Revoked by local mock policy.", backendLabel),
            )
        }
        if (record.refreshHandle?.reveal() != refreshHandle.reveal()) {
            return@synchronized FotResult.Failure(
                FotError("REFRESH_HANDLE_INVALID", "Refresh handle is not valid for this installation.", ErrorCategory.UNAUTHORIZED),
            )
        }
        issueTokens(record, installId)
        FotResult.Success(RegisteredOutcome(record, installId))
    }

    override suspend fun revoke(installId: String, reason: String): FotResult<Unit> = synchronized(lock) {
        val record = records[installId]
            ?: return@synchronized FotResult.Failure(FotError("INSTALLATION_NOT_FOUND", "This installation is not registered.", ErrorCategory.NOT_FOUND))
        record.state = STATE_REVOKED
        record.revokedReason = reason.take(120).ifBlank { "Revoked." }
        record.token = null
        record.refreshHandle = null
        record.tokenExpiresAtEpochMs = null
        FotResult.Success(Unit)
    }

    override suspend fun status(installId: String): FotResult<RegistrationStatus> = synchronized(lock) {
        val record = records[installId]
            ?: return@synchronized FotResult.Failure(FotError("INSTALLATION_NOT_FOUND", "This installation is not registered.", ErrorCategory.NOT_FOUND))
        val status = if (record.state == STATE_REVOKED) {
            RegistrationStatus.Revoked(installId, record.revokedReason ?: "Revoked.", backendLabel)
        } else {
            RegistrationStatus.Active(installId, record.tokenExpiresAtEpochMs, backendLabel)
        }
        FotResult.Success(status)
    }

    private fun issueTokens(record: MockRecord, installId: String) {
        issuedCounter++
        record.generation++
        record.state = STATE_ACTIVE
        record.token = Secret("local_mock_tok_${installId.takeLast(8)}_${issuedCounter}")
        record.refreshHandle = Secret("local_mock_ref_${installId.takeLast(8)}_${issuedCounter}")
        record.tokenExpiresAtEpochMs = clock.nowEpochMs() + TOKEN_TTL_MS
    }

    private fun RegisteredOutcome(record: MockRecord, installId: String): RegistrationOutcome.Registered =
        RegistrationOutcome.Registered(
            RegisteredDevice(
                installId = installId,
                deviceToken = record.token ?: Secret(""),
                refreshHandle = record.refreshHandle ?: Secret(""),
                tokenExpiresAtEpochMs = record.tokenExpiresAtEpochMs ?: clock.nowEpochMs(),
                contractVersion = "v1",
                backendLabel = backendLabel,
            ),
        )

    private fun invalid(detail: String): FotResult<RegistrationOutcome> =
        FotResult.Failure(FotError("VALIDATION_ERROR", detail, ErrorCategory.VALIDATION))

    companion object {
        const val BACKEND_LABEL = "LOCAL_MOCK"
        const val TOKEN_TTL_MS = 30L * 24 * 60 * 60 * 1000
        private const val STATE_ACTIVE = "ACTIVE"
        private const val STATE_REVOKED = "REVOKED"
    }
}

/**
 * Remote registration adapter placeholder. Backend hosting is UNDECIDED (D13-08), so every call
 * returns a typed NOT_CONFIGURED failure and no network request is ever attempted.
 */
class NotConfiguredRegistrationAdapter : IdentityRegistrationPort {
    override val backendLabel: String = "NOT_CONFIGURED"

    private fun failure(): FotResult.Failure = FotResult.Failure(
        FotError.notConfigured("Backend registration is NOT_CONFIGURED (D13-08 UNDECIDED). No request was sent."),
    )

    override suspend fun register(command: RegisterDeviceCommand): FotResult<RegistrationOutcome> = failure()
    override suspend fun refresh(installId: String, refreshHandle: Secret<String>): FotResult<RegistrationOutcome> = failure()
    override suspend fun revoke(installId: String, reason: String): FotResult<Unit> = failure()
    override suspend fun status(installId: String): FotResult<RegistrationStatus> = failure()
}

// Wire mapping between the domain contract and the canonical API DTOs in :core:network.

fun RegisterDeviceCommand.toWireDto(): DeviceRegistrationRequestDto = DeviceRegistrationRequestDto(
    installId = installId,
    appVersion = appVersion,
    publicKeySpkiHex = publicKeySpkiHex,
    algorithm = algorithm,
    proofOfPossessionHex = proofOfPossessionHex,
    attestation = attestation?.let { AttestationProofDto(it.kind, it.certificateChainHex, it.nonce) },
)

fun DeviceRegistrationResponseDto.toOutcome(backendLabel: String): RegistrationOutcome = when (registrationState.uppercase()) {
    "PENDING_APPROVAL", "PENDING" -> RegistrationOutcome.PendingApproval(
        installId = installId,
        detail = "Registration is pending review.",
        backendLabel = backendLabel,
    )
    "REVOKED" -> RegistrationOutcome.Revoked(
        installId = installId,
        reason = "Registration revoked by server.",
        backendLabel = backendLabel,
    )
    else -> RegistrationOutcome.Registered(
        RegisteredDevice(
            installId = installId,
            deviceToken = Secret(deviceToken.orEmpty()),
            refreshHandle = Secret(refreshHandle.orEmpty()),
            tokenExpiresAtEpochMs = tokenExpiresAtEpochMs ?: serverTimeEpochMs,
            contractVersion = contractVersion,
            backendLabel = backendLabel,
        ),
    )
}
