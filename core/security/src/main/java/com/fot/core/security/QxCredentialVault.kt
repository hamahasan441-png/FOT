package com.fot.core.security

import android.content.Context
import android.util.AtomicFile
import com.fot.core.common.FotResult
import kotlinx.serialization.json.Json
import java.io.File

/** User-entered OpenRouter credential only. Never included in backup or export.
 * No network calls; callers must separately enforce explicit consent and budget.
 */
class QxCredentialVault(context: Context) {
    private val cipher = CredentialCipher(AndroidKeystoreAesKeyProvider(), "fot.qx.openrouter.v1")
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "qx-openrouter.sealed"))
    private val aad = "FOT/QX02/OpenRouter/v1".toByteArray(Charsets.UTF_8)
    private val json = Json

    private companion object { val lock = Any() }

    // Settings and research can create separate vault instances over the same file and key.
    fun save(secret: ByteArray): Boolean = synchronized(lock) { saveLocked(secret) }
    fun read(): ByteArray? = synchronized(lock) { readLocked() }
    fun clear(): Boolean = synchronized(lock) { clearLocked() }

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
