package com.fot.core.p23.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class BackupLockTest {
    private val password = "a long pass phrase"
    private fun lock(content: ByteArray, with: String = password) = ByteArrayOutputStream().also { out ->
        // In parts of another size than the pieces.
        BackupLock.lock(out, with.toCharArray(), rounds = 10).use { o -> var at = 0; while (at < content.size) { val n = minOf(50_001, content.size - at); o.write(content, at, n); at += n } }
    }.toByteArray()
    private fun open(file: ByteArray, with: String = password) = BackupLock.open(ByteArrayInputStream(file), with.toCharArray()).use { it.readBytes() }
    private fun bytes(n: Int) = ByteArray(n).also { Random(n.toLong()).nextBytes(it) }

    @Test
    fun `the key is that of the standard`() {
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        // RFC 7914, section 11, the first 32 bytes.
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", hex(BackupLock.derive("passwd".toCharArray(), "salt".toByteArray(), 1)))
        assertEquals("4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56", hex(BackupLock.derive("Password".toCharArray(), "NaCl".toByteArray(), 80_000)))
        val other = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec("وشەی نهێنی 12".toCharArray(), bytes(16), 777, 256)).encoded
        assertArrayEquals(other, BackupLock.derive("وشەی نهێنی 12".toCharArray(), bytes(16), 777))
        assertArrayEquals("two ways to write one letter", BackupLock.derive("caf\u00e9".toCharArray(), bytes(16), 5), BackupLock.derive("cafe\u0301".toCharArray(), bytes(16), 5))
    }

    @Test
    fun `every length comes back`() {
        val piece = 1 shl 16
        for (n in listOf(0, 1, piece - 1, piece, piece + 1, 3 * piece, 200_000)) {
            val file = lock(bytes(n))
            assertArrayEquals("$n", bytes(n), open(file))
            assertTrue(BackupLock.isLocked(ByteArrayInputStream(file)))
        }
        assertFalse(BackupLock.isLocked(ByteArrayInputStream("PK".toByteArray())))
        val text = "fot/drawings.json".repeat(20)
        assertFalse("nothing readable is left", text.take(17) in String(lock(text.toByteArray()), Charsets.ISO_8859_1))
        assertFalse("the same content never gives the same file", lock(bytes(100)).contentEquals(lock(bytes(100))))
    }

    @Test
    fun `another password and every change are noticed`() {
        val piece = (1 shl 16) + 16
        val file = lock(bytes(200_000))
        val header = file.size - 200_000 - 4 * 16
        assertThrows(BackupLock.WrongPassword::class.java) { open(file, "a long pass phrasE") }
        fun damaged(what: String, bytes: ByteArray) = assertThrows(what, IOException::class.java) { open(bytes) }
        for (at in listOf(0, 9, 13, header - 1, header, header + piece + 5, file.size - 1)) damaged("byte $at", file.copyOf().also { it[at] = (it[at] + 1).toByte() })
        damaged("cut inside a piece", file.copyOf(file.size - 1))
        damaged("cut between two pieces", file.copyOf(header + 2 * piece))
        damaged("a piece is missing", file.copyOf(header + piece) + file.copyOfRange(header + 2 * piece, file.size))
        damaged("two pieces change places", file.copyOf(header) + file.copyOfRange(header + piece, header + 2 * piece) + file.copyOfRange(header, header + piece) + file.copyOfRange(header + 2 * piece, file.size))
        damaged("something was added", file + 1)
        damaged("only the start", file.copyOf(20))
        damaged("a made-up number of rounds", file.copyOf().also { it[8] = 127 })
    }
}
