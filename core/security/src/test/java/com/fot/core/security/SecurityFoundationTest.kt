package com.fot.core.security

import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotClock
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.common.Secret
import com.fot.core.network.contract.DeviceRegistrationResponseDto
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private class FakeInstallKeyProvider : InstallKeyProvider {
    val keys = mutableMapOf<String, KeyPair>()
    var createCalls = 0

    override fun hasKey(alias: String): Boolean = keys.containsKey(alias)

    override fun createKey(alias: String): FotResult<InstallKeyMaterial> {
        createCalls++
        keys.remove(alias)
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        keys[alias] = pair
        return FotResult.Success(InstallKeyMaterial("EC_P256", pair.public.encoded))
    }

    override fun publicKey(alias: String): InstallKeyMaterial? =
        keys[alias]?.public?.encoded?.let { InstallKeyMaterial("EC_P256", it) }

    override fun sign(alias: String, payload: ByteArray): FotResult<ByteArray> {
        val pair = keys[alias] ?: return FotResult.Failure(
            FotError("KEYSTORE_KEY_MISSING", "Installation key is missing.", ErrorCategory.BLOCKED_BY_POLICY),
        )
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(payload)
        return FotResult.Success(signer.sign())
    }

    override fun deleteKey(alias: String): FotResult<Unit> {
        keys.remove(alias)
        return FotResult.Success(Unit)
    }

    fun verify(alias: String, payload: ByteArray, signature: ByteArray): Boolean {
        val pair = keys[alias] ?: return false
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(pair.public)
        verifier.update(payload)
        return verifier.verify(signature)
    }

    fun replaceKey(alias: String) {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        keys[alias] = generator.generateKeyPair()
    }
}

private class FakeAesKeyProvider : AesKeyProvider {
    private val keys = mutableMapOf<String, SecretKey>()

    override fun hasKey(alias: String): Boolean = keys.containsKey(alias)

    override fun getOrCreateKey(alias: String): FotResult<SecretKey> = FotResult.Success(
        keys.getOrPut(alias) {
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        },
    )

    override fun deleteKey(alias: String): FotResult<Unit> {
        keys.remove(alias)
        return FotResult.Success(Unit)
    }
}

private class MutableClock(var now: Long) : FotClock {
    override fun nowEpochMs(): Long = now
}

class SecurityFoundationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val clock = MutableClock(1_797_292_800_000L)

    private fun command(installId: String = "inst_0123456789abcdef0123456789abcdef") = RegisterDeviceCommand(
        installId = installId,
        appVersion = "0.2.0-phase2",
        publicKeySpkiHex = "ab".repeat(48),
        algorithm = "EC_P256",
        proofOfPossessionHex = "cd".repeat(36),
    )

    // ---- Hex ----

    @Test
    fun hex_round_trips_and_rejects_invalid_input() {
        val bytes = byteArrayOf(0, 1, 15, 16, 127, -1, -128)
        val hex = FotHex.encode(bytes)
        assertEquals("00010f107fff80", hex)
        assertTrue(bytes.contentEquals(FotHex.decode(hex)))
        assertNull(FotHex.decode("abc"))
        assertNull(FotHex.decode("zz"))
        assertEquals(0, FotHex.decode("")!!.size)
    }

    // ---- Install identity lifecycle ----

    @Test
    fun first_launch_provisions_identity_and_later_launches_reuse_it() {
        val provider = FakeInstallKeyProvider()
        val store = InMemoryInstallIdentityStore()
        val manager = InstallIdentityManager(provider, store, clock)

        val first = manager.loadOrProvision()
        assertTrue(first is IdentityProvisionResult.Provisioned)
        val provisioned = first as IdentityProvisionResult.Provisioned
        assertTrue(provisioned.createdNow)
        assertTrue(provisioned.identity.installId.matches(Regex("inst_[0-9a-f]{32}")))
        assertEquals(InstallIdentityManager.DEFAULT_ALIAS, provisioned.identity.keyAlias)
        assertEquals("EC_P256", provisioned.identity.algorithm)
        assertEquals(1, provider.createCalls)
        assertEquals(clock.now, provisioned.identity.createdAtEpochMs)

        clock.now += 60_000
        val second = manager.loadOrProvision() as IdentityProvisionResult.Provisioned
        assertFalse(second.createdNow)
        assertEquals(provisioned.identity, second.identity)
        assertEquals(1, provider.createCalls)
        assertEquals(provisioned.identity, manager.currentIdentity())
        assertFalse(provisioned.identity.toString().contains(provisioned.identity.publicKeySpkiHex))
    }

    @Test
    fun identity_is_stable_from_public_key_and_creation_time() {
        val key = ByteArray(64) { it.toByte() }
        val a = InstallIdentityManager.deriveInstallId(key, 1_797_292_800_000L)
        val b = InstallIdentityManager.deriveInstallId(key, 1_797_292_800_000L)
        val c = InstallIdentityManager.deriveInstallId(key, 1_797_292_800_001L)
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertTrue(a.matches(Regex("inst_[0-9a-f]{32}")))
    }

    @Test
    fun reset_identity_rotates_key_and_install_id() {
        val provider = FakeInstallKeyProvider()
        val store = InMemoryInstallIdentityStore()
        val manager = InstallIdentityManager(provider, store, clock)
        val original = (manager.loadOrProvision() as IdentityProvisionResult.Provisioned).identity
        clock.now += 5_000
        val reset = manager.resetIdentity() as IdentityProvisionResult.Provisioned
        assertTrue(reset.createdNow)
        assertNotEquals(original.installId, reset.identity.installId)
        assertNotEquals(original.publicKeySpkiHex, reset.identity.publicKeySpkiHex)
        assertEquals(2, provider.createCalls)
    }

    @Test
    fun key_present_without_metadata_fails_closed() {
        val provider = FakeInstallKeyProvider()
        provider.createKey(InstallIdentityManager.DEFAULT_ALIAS)
        val manager = InstallIdentityManager(provider, InMemoryInstallIdentityStore(), clock)
        val result = manager.loadOrProvision()
        assertTrue(result is IdentityProvisionResult.Failed)
        assertEquals("INSTALL_IDENTITY_METADATA_MISSING", (result as IdentityProvisionResult.Failed).error.code)
        assertEquals(ErrorCategory.BLOCKED_BY_POLICY, result.error.category)
        assertNull(manager.currentIdentity())
    }

    @Test
    fun metadata_mismatch_with_device_key_fails_closed() {
        val provider = FakeInstallKeyProvider()
        val store = InMemoryInstallIdentityStore()
        val manager = InstallIdentityManager(provider, store, clock)
        manager.loadOrProvision()
        provider.replaceKey(InstallIdentityManager.DEFAULT_ALIAS)
        val result = manager.loadOrProvision()
        assertTrue(result is IdentityProvisionResult.Failed)
        assertEquals("INSTALL_IDENTITY_INVALID", (result as IdentityProvisionResult.Failed).error.code)
        assertNull(manager.currentIdentity())
    }

    @Test
    fun missing_key_with_leftover_metadata_reprovisions_new_identity() {
        val provider = FakeInstallKeyProvider()
        val store = InMemoryInstallIdentityStore()
        val manager = InstallIdentityManager(provider, store, clock)
        val first = (manager.loadOrProvision() as IdentityProvisionResult.Provisioned).identity
        provider.deleteKey(InstallIdentityManager.DEFAULT_ALIAS)
        clock.now += 10_000
        val second = manager.loadOrProvision() as IdentityProvisionResult.Provisioned
        assertTrue(second.createdNow)
        assertNotEquals(first.installId, second.identity.installId)
        assertEquals(second.identity, store.stored)
        assertEquals(2, provider.createCalls)
    }

    @Test
    fun metadata_write_failure_removes_orphan_key() {
        val provider = FakeInstallKeyProvider()
        val store = InMemoryInstallIdentityStore().apply { failWrites = true }
        val manager = InstallIdentityManager(provider, store, clock)
        val result = manager.loadOrProvision()
        assertTrue(result is IdentityProvisionResult.Failed)
        assertEquals("IDENTITY_STORE_WRITE_FAILED", (result as IdentityProvisionResult.Failed).error.code)
        assertFalse(provider.hasKey(InstallIdentityManager.DEFAULT_ALIAS))
    }

    @Test
    fun proof_of_possession_is_verifiable_and_requires_the_key() {
        val provider = FakeInstallKeyProvider()
        val manager = InstallIdentityManager(provider, InMemoryInstallIdentityStore(), clock)
        manager.loadOrProvision()
        val nonce = "server-nonce-2026-12-15".toByteArray()
        val signed = manager.signProofOfPossession(nonce)
        assertTrue(signed is FotResult.Success)
        val signature = (signed as FotResult.Success).value
        assertTrue(provider.verify(InstallIdentityManager.DEFAULT_ALIAS, nonce, signature))
        assertFalse(provider.verify(InstallIdentityManager.DEFAULT_ALIAS, "other-nonce".toByteArray(), signature))
        provider.deleteKey(InstallIdentityManager.DEFAULT_ALIAS)
        val failed = manager.signProofOfPossession(nonce)
        assertTrue(failed is FotResult.Failure)
        assertEquals("KEYSTORE_KEY_MISSING", (failed as FotResult.Failure).error.code)
    }

    @Test
    fun file_state_store_round_trips_and_treats_corruption_as_missing() {
        val file = File(tempFolder.root, "no_backup/fot-install.json")
        val store = FileInstallIdentityStateStore(file)
        assertNull(store.read())
        val identity = InstallIdentity("inst_0123456789abcdef0123456789abcdef", "aa".repeat(40), 1_797_292_800_000L, "alias")
        assertTrue(store.write(identity) is FotResult.Success)
        assertEquals(identity, store.read())
        file.writeText("{corrupt")
        assertNull(store.read())
        store.clear()
        assertFalse(file.exists())
    }

    @Test
    fun file_state_store_write_failure_preserves_existing_metadata() {
        val file = File(tempFolder.root, "no_backup/fot-install-fail.json")
        val store = FileInstallIdentityStateStore(file)
        val first = InstallIdentity("inst_0123456789abcdef0123456789abcdef", "aa".repeat(40), 1_797_292_800_000L, "alias")
        assertTrue(store.write(first) is FotResult.Success)
        val blocker = File(tempFolder.root, "no_backup/fot-install-fail.json.tmp")
        assertTrue(blocker.mkdirs())
        assertTrue(File(blocker, "block").createNewFile())
        val second = first.copy(installId = "inst_fedcba9876543210fedcba9876543210")
        assertTrue(store.write(second) is FotResult.Failure)
        assertEquals(first, store.read())
        blocker.deleteRecursively()
        assertTrue(store.write(second) is FotResult.Success)
        assertEquals(second, store.read())
    }

    // ---- Registration contract & adapters ----

    @Test
    fun local_mock_registration_lifecycle_rotate_refresh_and_revoke() = runBlocking {
        val adapter = LocalMockRegistrationAdapter(clock)
        assertEquals("LOCAL_MOCK", adapter.backendLabel)
        val registered = adapter.register(command()) as FotResult.Success
        val outcome = registered.value as RegistrationOutcome.Registered
        assertEquals("LOCAL_MOCK", outcome.device.backendLabel)
        assertEquals("v1", outcome.device.contractVersion)
        assertEquals(clock.now + LocalMockRegistrationAdapter.TOKEN_TTL_MS, outcome.device.tokenExpiresAtEpochMs)
        val firstToken = outcome.device.deviceToken.reveal()
        assertTrue(firstToken.startsWith("local_mock_tok_"))
        assertFalse(outcome.device.toString().contains(firstToken))
        assertFalse(outcome.device.toString().contains(outcome.device.refreshHandle.reveal()))
        assertEquals("Secret([REDACTED])", outcome.device.deviceToken.toString())

        // Re-registering the same installation is idempotent in local mock (no token churn).
        val again = (adapter.register(command()) as FotResult.Success).value as RegistrationOutcome.Registered
        assertEquals(firstToken, again.device.deviceToken.reveal())

        // Status reports active.
        val status = (adapter.status(command().installId) as FotResult.Success).value
        assertTrue(status is RegistrationStatus.Active)

        // Wrong refresh handle is rejected without leaking anything.
        val wrongHandle = adapter.refresh(command().installId, Secret("wrong-handle"))
        assertTrue(wrongHandle is FotResult.Failure)
        assertEquals(ErrorCategory.UNAUTHORIZED, (wrongHandle as FotResult.Failure).error.category)

        // Correct handle rotates both token and refresh handle and extends expiry.
        clock.now += 86_400_000
        val refreshed = (adapter.refresh(command().installId, outcome.device.refreshHandle) as FotResult.Success).value as RegistrationOutcome.Registered
        assertNotEquals(firstToken, refreshed.device.deviceToken.reveal())
        assertNotEquals(outcome.device.refreshHandle.reveal(), refreshed.device.refreshHandle.reveal())
        assertEquals(clock.now + LocalMockRegistrationAdapter.TOKEN_TTL_MS, refreshed.device.tokenExpiresAtEpochMs)

        // Old refresh handle no longer works.
        val staleHandle = adapter.refresh(command().installId, outcome.device.refreshHandle)
        assertTrue(staleHandle is FotResult.Failure)

        // Revocation clears tokens and blocks silent re-registration.
        assertTrue(adapter.revoke(command().installId, "owner_reset") is FotResult.Success)
        val revokedStatus = (adapter.status(command().installId) as FotResult.Success).value as RegistrationStatus.Revoked
        assertEquals("owner_reset", revokedStatus.reason)
        val refreshAfterRevoke = (adapter.refresh(command().installId, refreshed.device.refreshHandle) as FotResult.Success).value
        assertTrue(refreshAfterRevoke is RegistrationOutcome.Revoked)
        val reRegister = adapter.register(command())
        assertTrue(reRegister is FotResult.Failure)
        assertEquals("REGISTRATION_REVOKED", (reRegister as FotResult.Failure).error.code)
        assertEquals(ErrorCategory.UNAUTHORIZED, reRegister.error.category)
    }

    @Test
    fun local_mock_rejects_invalid_commands_and_unknown_installations() = runBlocking {
        val adapter = LocalMockRegistrationAdapter(clock)
        val badId = adapter.register(command(installId = "bad-id"))
        assertTrue(badId is FotResult.Failure)
        assertEquals("VALIDATION_ERROR", (badId as FotResult.Failure).error.code)
        val shortKey = adapter.register(command().copy(publicKeySpkiHex = "aa"))
        assertTrue(shortKey is FotResult.Failure)
        assertEquals(ErrorCategory.VALIDATION, (shortKey as FotResult.Failure).error.category)
        assertEquals("INSTALLATION_NOT_FOUND", (adapter.status("inst_unknown") as FotResult.Failure).error.code)
        assertEquals("INSTALLATION_NOT_FOUND", (adapter.refresh("inst_unknown", Secret("x")) as FotResult.Failure).error.code)
        assertEquals("INSTALLATION_NOT_FOUND", (adapter.revoke("inst_unknown", "x") as FotResult.Failure).error.code)
    }

    @Test
    fun not_configured_adapter_returns_typed_failure_and_never_claims_success() = runBlocking {
        val adapter = NotConfiguredRegistrationAdapter()
        assertEquals("NOT_CONFIGURED", adapter.backendLabel)
        val results = listOf(
            adapter.register(command()),
            adapter.refresh(command().installId, Secret("handle")),
            adapter.revoke(command().installId, "reason"),
            adapter.status(command().installId),
        )
        results.forEach { result ->
            assertTrue(result is FotResult.Failure)
            val error = (result as FotResult.Failure).error
            assertEquals("NOT_CONFIGURED", error.code)
            assertEquals(ErrorCategory.NOT_CONFIGURED, error.category)
            assertFalse(error.retryable)
            assertTrue(error.message.contains("D13-08"))
        }
    }

    @Test
    fun wire_mapping_keeps_tokens_secret_and_maps_states() {
        val dto = command().toWireDto()
        assertEquals(command().installId, dto.installId)
        assertEquals("android", dto.platform)
        assertEquals(command().publicKeySpkiHex, dto.publicKeySpkiHex)

        val registered = DeviceRegistrationResponseDto(
            installId = "inst_1",
            registrationState = "REGISTERED",
            deviceToken = "wire-token-secret",
            refreshHandle = "wire-refresh-secret",
            tokenExpiresAtEpochMs = 123L,
            serverTimeEpochMs = 100L,
        ).toOutcome("REMOTE") as RegistrationOutcome.Registered
        assertEquals("wire-token-secret", registered.device.deviceToken.reveal())
        assertFalse(registered.device.toString().contains("wire-token-secret"))
        assertFalse(registered.device.toString().contains("wire-refresh-secret"))
        assertEquals("REMOTE", registered.device.backendLabel)

        val pending = DeviceRegistrationResponseDto("inst_1", "PENDING_APPROVAL", serverTimeEpochMs = 1).toOutcome("REMOTE")
        assertTrue(pending is RegistrationOutcome.PendingApproval)
        val revoked = DeviceRegistrationResponseDto("inst_1", "REVOKED", serverTimeEpochMs = 1).toOutcome("REMOTE")
        assertTrue(revoked is RegistrationOutcome.Revoked)
    }

    // ---- Credential cipher ----

    @Test
    fun credential_cipher_round_trips_with_bound_associated_data() {
        val provider = FakeAesKeyProvider()
        val cipher = CredentialCipher(provider)
        val plaintext = "broker-credential-placeholder".toByteArray()
        val aad = "install:inst_1|provider:demo".toByteArray()

        val encrypted = cipher.encrypt(plaintext, aad)
        assertTrue(encrypted is FotResult.Success)
        val sealed = (encrypted as FotResult.Success).value
        assertEquals(SealedCredential.VERSION, sealed.version)
        assertEquals("AES-256-GCM", sealed.algorithm)
        assertFalse(sealed.ciphertextHex.contains(FotHex.encode(plaintext)))
        assertFalse(sealed.toString().contains(FotHex.encode(plaintext)))

        val decrypted = cipher.decrypt(sealed, aad)
        assertTrue(decrypted is FotResult.Success)
        assertTrue(plaintext.contentEquals((decrypted as FotResult.Success).value))

        // Fresh IV per encryption.
        val second = (cipher.encrypt(plaintext, aad) as FotResult.Success).value
        assertNotEquals(sealed.ivHex, second.ivHex)
        assertNotEquals(sealed.ciphertextHex, second.ciphertextHex)

        // Wrong associated data fails authentication.
        val wrongAad = cipher.decrypt(sealed, "install:inst_OTHER".toByteArray())
        assertTrue(wrongAad is FotResult.Failure)
        assertEquals("CREDENTIAL_INTEGRITY_FAILED", (wrongAad as FotResult.Failure).error.code)
        assertEquals(ErrorCategory.BLOCKED_BY_POLICY, wrongAad.error.category)

        // Tampered ciphertext fails authentication.
        val tamperedHex = flipLastNibble(sealed.ciphertextHex)
        val tampered = cipher.decrypt(sealed.copy(ciphertextHex = tamperedHex), aad)
        assertTrue(tampered is FotResult.Failure)
        assertEquals("CREDENTIAL_INTEGRITY_FAILED", (tampered as FotResult.Failure).error.code)

        // Malformed envelope is rejected.
        val badHex = cipher.decrypt(sealed.copy(ivHex = "zz"), aad)
        assertTrue(badHex is FotResult.Failure)
        assertEquals("CREDENTIAL_INTEGRITY_FAILED", (badHex as FotResult.Failure).error.code)
        val badVersion = cipher.decrypt(sealed.copy(version = 99), aad)
        assertTrue(badVersion is FotResult.Failure)
        assertEquals("CREDENTIAL_UNSUPPORTED", (badVersion as FotResult.Failure).error.code)
    }

    @Test
    fun credential_cipher_cannot_decrypt_after_key_is_destroyed() {
        val provider = FakeAesKeyProvider()
        val cipher = CredentialCipher(provider)
        val aad = "install:inst_1".toByteArray()
        val sealed = (cipher.encrypt("secret-value".toByteArray(), aad) as FotResult.Success).value
        assertTrue(cipher.hasKey())
        assertTrue(cipher.destroyKey() is FotResult.Success)
        assertFalse(cipher.hasKey())
        val result = cipher.decrypt(sealed, aad)
        assertTrue(result is FotResult.Failure)
        assertEquals("CREDENTIAL_INTEGRITY_FAILED", (result as FotResult.Failure).error.code)
    }

    private fun flipLastNibble(hex: String): String {
        val last = hex.last()
        val replacement = if (last == '0') '1' else '0'
        return hex.dropLast(1) + replacement
    }

    @Test
    fun android_keystore_provider_classes_are_present_and_named_for_documentation() {
        // Construction does not touch AndroidKeyStore until a method is invoked.
        assertNotNull(AndroidKeystoreInstallKeyProvider())
        assertNotNull(AndroidKeystoreAesKeyProvider())
        assertEquals("AndroidKeyStore", AndroidKeystoreInstallKeyProvider.ANDROID_KEYSTORE)
        assertEquals("EC_P256", AndroidKeystoreInstallKeyProvider.ALGORITHM_LABEL)
    }

    @Test
    fun every_ai_provider_has_a_key_and_a_file_of_its_own() {
        val slots = CredentialSlot.entries
        assertEquals(slots.size, slots.map { it.alias }.distinct().size)
        assertEquals(slots.size, slots.map { it.file }.distinct().size)
        assertEquals(slots.size, slots.map { it.aad }.distinct().size)
        // A key that the owner saved before this version stays readable.
        assertEquals(listOf("fot.qx.openrouter.v1", "qx-openrouter.sealed", "FOT/QX02/OpenRouter/v1"), CredentialSlot.OPENROUTER.let { listOf(it.alias, it.file, it.aad) })
    }
}
