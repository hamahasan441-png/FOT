package com.fot.core.p23.backup

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

/**
 * A file that only its password opens. The key comes from the password by PBKDF2 with HMAC-SHA-256 (RFC 8018), and
 * the content stands in pieces of AES-256-GCM, so a large file never has to fit into memory. The nonce of a piece holds
 * its number and whether it is the last one (the STREAM construction, Hoang and others, 2015). No piece can
 * therefore be left out, moved or cut off without notice.
 */
internal object BackupLock {
    /** The first piece does not open: another password, or damage at the start of the file. */
    class WrongPassword : IOException("wrong password")

    /** The advice of OWASP for this function. */
    const val ROUNDS = 600_000
    private const val MAX_ROUNDS = 5_000_000
    private const val PIECE = 1 shl 16
    private const val TAG = 16
    private const val SALT = 16
    private const val PREFIX = 7
    private val MAGIC = "FOTLOCK1".toByteArray(Charsets.US_ASCII)
    private val HEADER = MAGIC.size + 4 + SALT + PREFIX

    /** Whether [input] begins like a locked file. It stays at its start. The stream must know how to go back. */
    fun isLocked(input: InputStream): Boolean {
        input.mark(MAGIC.size)
        val start = input.upTo(MAGIC.size)
        input.reset()
        return start.contentEquals(MAGIC)
    }

    /** What is written to the result reaches [out] locked. Closing it writes the last piece. */
    fun lock(out: OutputStream, password: CharArray, rounds: Int = ROUNDS): OutputStream {
        val header = ByteBuffer.allocate(HEADER).put(MAGIC).putInt(rounds).put(ByteArray(SALT + PREFIX).also { SecureRandom().nextBytes(it) }).array()
        val pieces = Pieces(header, password)
        out.write(header)
        return object : OutputStream() {
            private val buffer = ByteArray(PIECE)
            private var filled = 0
            private var closed = false

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (closed) throw IOException("closed")
                var at = off
                while (at < off + len) {
                    // A full piece waits until more comes, because only then it is known that it is not the last.
                    if (filled == PIECE) send(last = false)
                    val n = minOf(PIECE - filled, off + len - at)
                    b.copyInto(buffer, filled, at, at + n)
                    filled += n
                    at += n
                }
            }

            private fun send(last: Boolean) {
                out.write(pieces.next(Cipher.ENCRYPT_MODE, last).doFinal(buffer, 0, filled))
                filled = 0
            }

            override fun close() {
                if (closed) return
                closed = true
                out.use { send(last = true) }
            }
        }
    }

    /** The content of a locked file. Reading to the end is the only proof that the whole file is there. */
    fun open(input: InputStream, password: CharArray): InputStream {
        val header = input.upTo(HEADER)
        if (header.size < HEADER || !header.copyOf(MAGIC.size).contentEquals(MAGIC)) throw IOException("no locked file")
        if (ByteBuffer.wrap(header).getInt(MAGIC.size) !in 1..MAX_ROUNDS) throw IOException("damaged header")
        val pieces = Pieces(header, password)
        return object : InputStream() {
            private var piece = ByteArray(0)
            private var at = 0
            private var ended = false
            private var ahead: ByteArray = input.upTo(PIECE + TAG)

            /** False at the end of the file. */
            private fun fill(): Boolean {
                while (at == piece.size) {
                    if (ended) return false
                    val now = ahead
                    ahead = if (now.size == PIECE + TAG) input.upTo(PIECE + TAG) else ByteArray(0)
                    ended = ahead.isEmpty()
                    val first = pieces.count == 0
                    piece = try { pieces.next(Cipher.DECRYPT_MODE, last = ended).doFinal(now) } catch (_: GeneralSecurityException) { throw if (first) WrongPassword() else IOException("damaged piece") }
                    at = 0
                }
                return true
            }

            override fun read(): Int = if (fill()) piece[at++].toInt() and 0xff else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!fill()) return -1
                val n = minOf(len, piece.size - at)
                piece.copyInto(b, off, at, at + n)
                at += n
                return n
            }

            override fun close() = input.close()
        }
    }

    private class Pieces(private val header: ByteArray, password: CharArray) {
        private val key: SecretKeySpec
        private val prefix = header.copyOfRange(HEADER - PREFIX, HEADER)
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        var count = 0
            private set

        init {
            val salt = header.copyOfRange(MAGIC.size + 4, MAGIC.size + 4 + SALT)
            key = SecretKeySpec(derive(password, salt, ByteBuffer.wrap(header).getInt(MAGIC.size)), "AES")
        }

        fun next(mode: Int, last: Boolean): Cipher {
            if (count == Int.MAX_VALUE) throw IOException("too large")
            val nonce = ByteBuffer.allocate(12).put(prefix).putInt(count++).put(if (last) 1 else 0).array()
            cipher.init(mode, key, GCMParameterSpec(TAG * 8, nonce))
            cipher.updateAAD(header)
            return cipher
        }
    }

    /** PBKDF2 with HMAC-SHA-256 and one block of 32 bytes. Android has it under a name only from version 8 on. */
    internal fun derive(password: CharArray, salt: ByteArray, rounds: Int): ByteArray {
        // The same letters can be written in two ways, and the other phone may have another keyboard.
        val secret = Normalizer.normalize(String(password), Normalizer.Form.NFC).toByteArray()
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        val u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        repeat(rounds - 1) {
            mac.update(u)
            mac.doFinal(u, 0)
            for (i in out.indices) out[i] = out[i] xor u[i]
        }
        return out
    }

    /** Up to [n] bytes, fewer only at the end. */
    private fun InputStream.upTo(n: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(n, PIECE + TAG))
        val part = ByteArray(minOf(n, 1 shl 13))
        while (out.size() < n) {
            val got = read(part, 0, minOf(part.size, n - out.size()))
            if (got < 0) break
            out.write(part, 0, got)
        }
        return out.toByteArray()
    }
}
