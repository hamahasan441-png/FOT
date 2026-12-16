package com.fot.app

import android.content.Context
import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotClock
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.common.InMemoryDiagnosticsSink
import com.fot.core.common.LocalOnlyCrashReporter
import com.fot.core.common.CrashReporter
import com.fot.core.common.ServiceHealth
import com.fot.core.common.ServiceState
import com.fot.core.common.StructuredLogger
import com.fot.core.common.SystemClock
import com.fot.core.database.FotDatabase
import com.fot.core.database.OutboxHandler
import com.fot.core.database.OutboxItem
import com.fot.core.database.OutboxOperation
import com.fot.core.database.OutboxProcessor
import com.fot.core.database.OutboxRepository
import com.fot.core.database.RoomOutboxRepository
import com.fot.core.database.preferences.DataStorePreferencesRepository
import com.fot.core.database.preferences.PreferencesRepository
import com.fot.core.database.preferences.fotPreferences
import com.fot.core.database.work.OutboxWorkScheduler
import com.fot.core.network.ApiConfig
import com.fot.core.network.FotApiClient
import com.fot.core.network.FotHttpClientFactory
import com.fot.core.network.FotRetrofitFactory
import com.fot.core.security.AndroidKeystoreInstallKeyProvider
import com.fot.core.security.FileInstallIdentityStateStore
import com.fot.core.security.FotHex
import com.fot.core.security.IdentityProvisionResult
import com.fot.core.security.IdentityRegistrationPort
import com.fot.core.security.InstallIdentity
import com.fot.core.security.InstallIdentityManager
import com.fot.core.security.LocalMockRegistrationAdapter
import com.fot.core.security.RegisterDeviceCommand
import com.fot.core.security.RegistrationOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object FotAppInfo {
    const val VERSION_NAME = "0.2.2-phase2.2-autonomous-quant"
    const val VERSION_LABEL = "0.2.2-p2.2-autonomous-quant"
    const val DATA_POSTURE = "DEMO / SYNTHETIC only"
}

/** UI-level state of the secure installation identity, computed locally without any login. */
sealed interface InstallIdentityUiState {
    data object NotInitialised : InstallIdentityUiState
    data class Ready(
        val installId: String,
        val algorithm: String,
        val createdAtEpochMs: Long,
        val backendLabel: String,
    ) : InstallIdentityUiState
    data class Failed(val code: String, val message: String) : InstallIdentityUiState
}

/** Manual dependency injection container (chosen after compatibility review; no DI framework). */
interface AppContainer {
    val applicationScope: CoroutineScope
    val diagnosticsSink: InMemoryDiagnosticsSink
    val logger: StructuredLogger
    val crashReporter: CrashReporter
    val preferencesRepository: PreferencesRepository
    val database: FotDatabase
    val outboxRepository: OutboxRepository
    val outboxProcessor: OutboxProcessor
    val identityManager: InstallIdentityManager
    val registrationPort: IdentityRegistrationPort
    val apiClient: FotApiClient
    val backendHealth: ServiceHealth
    val outboxScheduler: OutboxWorkScheduler
    val identityState: InstallIdentityUiState

    /** Loads or provisions the Keystore installation identity. No network. Idempotent. */
    fun bootstrap()

    /** Schedules outbox work and enqueues the LOCAL_MOCK registration item. Called when the UI starts. */
    fun startBackgroundFoundation()
}

class DefaultAppContainer(context: Context, private val clock: FotClock = SystemClock) : AppContainer {
    private val appContext: Context = context.applicationContext
    private val bootstrapped = AtomicBoolean(false)
    private val backgroundStarted = AtomicBoolean(false)

    override val diagnosticsSink: InMemoryDiagnosticsSink = InMemoryDiagnosticsSink(maxEvents = 300)
    override val logger: StructuredLogger = StructuredLogger(diagnosticsSink, clock)
    override val crashReporter: CrashReporter = LocalOnlyCrashReporter(diagnosticsSink, clock)
    override val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val preferencesRepository: PreferencesRepository = DataStorePreferencesRepository(appContext.fotPreferences())

    override val database: FotDatabase by lazy { FotDatabase.build(appContext) }

    override val outboxRepository: OutboxRepository by lazy { RoomOutboxRepository(database.outboxDao()) }

    override val identityManager: InstallIdentityManager = InstallIdentityManager(
        keyProvider = AndroidKeystoreInstallKeyProvider(),
        stateStore = FileInstallIdentityStateStore(File(appContext.noBackupFilesDir, "install/identity.json")),
        clock = clock,
    )

    /** Only the in-memory, clearly-labelled LOCAL_MOCK adapter is wired. Remote registration is NOT_CONFIGURED. */
    override val registrationPort: IdentityRegistrationPort = LocalMockRegistrationAdapter(clock)

    override val apiClient: FotApiClient by lazy {
        val client = FotHttpClientFactory.create(logger)
        val api = FotRetrofitFactory.create(ApiConfig.PLACEHOLDER_BASE_URL, client)
        FotApiClient(api, logger)
    }

    override val backendHealth: ServiceHealth = ServiceHealth(
        service = "backend",
        state = ServiceState.NOT_CONFIGURED,
        detail = "No backend endpoint is approved (D13-08 UNDECIDED). API base URL is the reserved placeholder https://backend.not-configured.invalid/; zero requests are made.",
        observedAtEpochMs = clock.nowEpochMs(),
    )

    override val outboxScheduler: OutboxWorkScheduler = OutboxWorkScheduler(appContext)

    override var identityState: InstallIdentityUiState = InstallIdentityUiState.NotInitialised
        private set

    override val outboxProcessor: OutboxProcessor by lazy {
        OutboxProcessor(
            repository = outboxRepository,
            handlers = mapOf(
                OutboxOperation.REGISTER_INSTALLATION.wireName to OutboxHandler { item -> handleRegistration(item) },
            ),
            clock = clock,
        )
    }

    @Synchronized
    override fun bootstrap() {
        if (!bootstrapped.compareAndSet(false, true)) return
        val result = runCatching { identityManager.loadOrProvision() }.getOrElse {
            IdentityProvisionResult.Failed(
                FotError("IDENTITY_UNAVAILABLE", "Installation identity could not be initialised on this device.", ErrorCategory.UNKNOWN),
            )
        }
        when (result) {
            is IdentityProvisionResult.Provisioned -> {
                val identity = result.identity
                identityState = InstallIdentityUiState.Ready(
                    installId = identity.installId,
                    algorithm = identity.algorithm,
                    createdAtEpochMs = identity.createdAtEpochMs,
                    backendLabel = registrationPort.backendLabel,
                )
                logger.info(
                    tag = "identity",
                    message = "Installation identity ready (Android Keystore, no login)",
                    fields = mapOf(
                        "installId" to identity.installId,
                        "createdNow" to result.createdNow.toString(),
                        "algorithm" to identity.algorithm,
                        "backend" to registrationPort.backendLabel,
                    ),
                )
            }
            is IdentityProvisionResult.Failed -> {
                identityState = InstallIdentityUiState.Failed(result.error.code, result.error.message)
                logger.error("identity", "Installation identity unavailable", mapOf("code" to result.error.code))
            }
        }
        logger.info(
            tag = "app",
            message = "FOT Phase 2 foundation initialised",
            fields = mapOf("version" to FotAppInfo.VERSION_NAME, "backend" to "NOT_CONFIGURED", "data" to "DEMO_SYNTHETIC"),
        )
    }

    override fun startBackgroundFoundation() {
        if (!backgroundStarted.compareAndSet(false, true)) return
        applicationScope.launch {
            runCatching {
                outboxScheduler.schedulePeriodic()
                val identity = (identityState as? InstallIdentityUiState.Ready)?.let { identityManager.currentIdentity() }
                if (identity != null) {
                    val payload = """{"installId":"${identity.installId}","appVersion":"${FotAppInfo.VERSION_NAME}","nonce":"local-mock-registration"}"""
                    val enqueued = outboxRepository.enqueue(
                        operation = OutboxOperation.REGISTER_INSTALLATION.wireName,
                        payloadJson = payload,
                        idempotencyKey = "register:${identity.installId}",
                        nowEpochMs = clock.nowEpochMs(),
                    )
                    logger.info(
                        tag = "outbox",
                        message = "Registration item queued for LOCAL_MOCK processing",
                        fields = mapOf("enqueued" to enqueued.isSuccess.toString(), "installId" to identity.installId),
                    )
                    outboxScheduler.enqueueImmediate()
                } else {
                    logger.warn("outbox", "No installation identity available; registration not queued")
                }
            }.onFailure { error ->
                logger.warn("outbox", "Background foundation scheduling failed: ${error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun handleRegistration(@Suppress("UNUSED_PARAMETER") item: OutboxItem): FotResult<Unit> {
        val identity: InstallIdentity = identityManager.currentIdentity()
            ?: return FotResult.Failure(
                FotError("INSTALL_IDENTITY_MISSING", "No installation identity is available for registration.", ErrorCategory.BLOCKED_BY_POLICY),
            )
        val nonce = "fot-registration:${identity.installId}"
        val proof = when (val signed = identityManager.signProofOfPossession(nonce.toByteArray(Charsets.UTF_8))) {
            is FotResult.Success -> signed.value
            is FotResult.Failure -> return signed
        }
        val command = RegisterDeviceCommand(
            installId = identity.installId,
            appVersion = FotAppInfo.VERSION_NAME,
            publicKeySpkiHex = identity.publicKeySpkiHex,
            algorithm = identity.algorithm,
            proofOfPossessionHex = FotHex.encode(proof),
        )
        return when (val outcome = registrationPort.register(command)) {
            is FotResult.Failure -> outcome
            is FotResult.Success -> when (val value = outcome.value) {
                is RegistrationOutcome.Registered -> {
                    logger.info(
                        tag = "registration",
                        message = "Installation registered with LOCAL_MOCK adapter (no network request)",
                        fields = mapOf("installId" to identity.installId, "backend" to value.device.backendLabel),
                    )
                    FotResult.Success(Unit)
                }
                is RegistrationOutcome.PendingApproval -> FotResult.Failure(
                    FotError("REGISTRATION_PENDING", "Registration is pending review.", ErrorCategory.UNAUTHORIZED, retryable = true),
                )
                is RegistrationOutcome.Revoked -> FotResult.Failure(
                    FotError("REGISTRATION_REVOKED", "Registration was revoked. Reset local app data to recover.", ErrorCategory.UNAUTHORIZED),
                )
            }
        }
    }
}
