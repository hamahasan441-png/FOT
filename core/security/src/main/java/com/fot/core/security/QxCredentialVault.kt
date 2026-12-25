package com.fot.core.security

import android.content.Context
import android.util.AtomicFile
import com.fot.core.common.FotResult
import kotlinx.serialization.json.Json
import java.io.File

/** The place of one key. Each has its own Keystore key and file, so removing one leaves the others. */
enum class CredentialSlot(internal val alias: String, internal val file: String, internal val aad: String) {
    OPENROUTER("fot.qx.openrouter.v1", "qx-openrouter.sealed", "FOT/QX02/OpenRouter/v1"),
    ANTHROPIC("fot.ai.anthropic.v1", "ai-anthropic.sealed", "FOT/AI/Anthropic/v1"),
    OPENAI("fot.ai.openai.v1", "ai-openai.sealed", "FOT/AI/OpenAI/v1"),
    GEMINI("fot.ai.gemini.v1", "ai-gemini.sealed", "FOT/AI/Gemini/v1"),
    /** The session of the site, never the password. */
    MYFXBOOK("fot.data.myfxbook.v1", "data-myfxbook.sealed", "FOT/Data/Myfxbook/v1"),
}

/** The key that the owner entered for one AI provider, or the session of one data source. Never included in backup or export.
 * No network calls; callers must separately enforce explicit consent and budget.
 */
class QxCredentialVault(context: Context, slot: CredentialSlot = CredentialSlot.OPENROUTER) {
    private val cipher = CredentialCipher(AndroidKeystoreAesKeyProvider(), slot.alias)
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, slot.file))
    private val aad = slot.aad.toByteArray(Charsets.UTF_8)
    private val json = Json

    private companion object { val lock = Any() }

    // Settings and research can create separate vault instances over the same file and key.
    fun save(secret: ByteArray): Boolean = synchronized(lock) { saveLocked(secret) }
    fun read(): ByteArray? = synchronized(lock) { readLocked() }
    fun clear(): Boolean = synchronized(lock) { clearLocked() }
    /** True when something is stored. Only [read] tells whether it can be opened. */
    fun holds(): Boolean = synchronized(lock) { file.baseFile.exists() }

    private fun saveLocked(secret: ByteArray): Boolean {
        try {
            if (secret.size !in 16..512 || secret.any { it.toInt() !in 33..126 }) return false
            val sealed = (cipher.encrypt(secret, aad) as? FotResult.Success)?.value ?: return false
            val bytes = json.encodeToString(SealedCredential.serializer(), sealed).toByteArray(Charsets.UTF_8)
            val out = file.startWrite()
            try { out.write(bytes); file.finishWrite(out) }
            catch (_: Exception) { file.failWrite(out); return false }
            return true
        } catch (_: Exception) { return false }
        finally { secret.fill(0) }
    }

    /** Caller owns the returned bytes and must wipe them after use. */
    private fun readLocked(): ByteArray? = try {
        if (!cipher.hasKey()) null else file.openRead().use { input ->
            val bytes = ByteArray(4097)
            var size = 0
            while (size < bytes.size) {
                val n = input.read(bytes, size, bytes.size - size)
                if (n <= 0) break
                size += n
            }
            if (size > 4096) null else {
                val sealed = json.decodeFromString(SealedCredential.serializer(), String(bytes, 0, size, Charsets.UTF_8))
                (cipher.decrypt(sealed, aad) as? FotResult.Success)?.value
            }
        }
    } catch (_: Exception) { null }

    private fun clearLocked(): Boolean {
        val destroyed = cipher.destroyKey() is FotResult.Success
        file.delete()
        return destroyed && !file.baseFile.exists()
    }
}
