package com.fot.core.p23.marketdata.live.jforex

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The JForex SDK is a desktop program. On its way to a login it calls parts of desktop Java that Android does not have:
 * `java.lang.management` and `javax.management` for statistics of the program, `java.rmi` for one exception, `javax.naming`
 * for a lookup and `sun.security.action` for one system property. On a phone the first call ends the login with
 * `NoClassDefFoundError: java/lang/management/ManagementFactory`.
 *
 * Before D8 turns the SDK into Android code, this changes the name of each such class in the class files of the SDK to a
 * stand-in of FOT (package [SHIM]). The stand-ins answer as a desktop Java does on which nothing watches the program:
 * statistics are kept nowhere, the heap is the one of Android, and a lookup finds nothing. No price, login or order code
 * of the SDK is changed. Only names in the constant pool of a class file change, so every other byte stays as it is.
 */
object SdkRewriter {
    /** Changes when the rewriting changes, so that a phone turns the SDK into Android code again. */
    const val VERSION = 1

    /** The package of the stand-ins, as a class file names it. The SDK loads `com.fot.` from FOT. */
    const val SHIM = "com/fot/core/p23/marketdata/live/jforex/shim/"

    /** Desktop packages that Android lacks, and the stand-ins that take their place. */
    val RENAMED: List<Pair<String, String>> = listOf(
        "java/lang/management/" to SHIM + "lang/management/",
        "javax/management/" to SHIM + "management/",
        "javax/naming/" to SHIM + "naming/",
        "java/rmi/" to SHIM + "rmi/",
        "sun/security/action/" to SHIM + "security/action/",
    )

    private val patterns = RENAMED.map { (from, to) -> from.toByteArray(Charsets.US_ASCII) to to.toByteArray(Charsets.US_ASCII) }

    /** [bytes] of one class file with the names changed, or null when it names none of [RENAMED]. */
    fun rewriteClass(bytes: ByteArray): ByteArray? {
        val input = DataInputStream(bytes.inputStream())
        require(input.readInt() == MAGIC) { "Not a class file." }
        val version = input.readInt()
        val count = input.readUnsignedShort()
        val pool = ByteArrayOutputStream(bytes.size + 256)
        val out = DataOutputStream(pool)
        var changed = false
        var index = 1
        while (index < count) {
            val tag = input.readUnsignedByte()
            out.writeByte(tag)
            when (tag) {
                UTF8 -> {
                    val raw = ByteArray(input.readUnsignedShort()).also(input::readFully)
                    // Modified UTF-8 keeps every ASCII byte as it is and never uses one inside a longer letter.
                    val renamed = rename(raw)
                    if (renamed !== raw) changed = true
                    check(renamed.size <= 0xFFFF) { "A name became too long." }
                    out.writeShort(renamed.size)
                    out.write(renamed)
                }
                INTEGER, FLOAT -> copy(input, out, 4)
                LONG, DOUBLE -> { copy(input, out, 8); index++ }
                CLASS, STRING, METHOD_TYPE, MODULE, PACKAGE -> copy(input, out, 2)
                FIELD, METHOD, INTERFACE_METHOD, NAME_AND_TYPE, DYNAMIC, INVOKE_DYNAMIC -> copy(input, out, 4)
                METHOD_HANDLE -> copy(input, out, 3)
                else -> throw IllegalArgumentException("Unknown entry $tag in the constant pool.")
            }
            index++
        }
        if (!changed) return null
        val rest = input.readBytes()
        return ByteArrayOutputStream(bytes.size + 256).apply {
            DataOutputStream(this).apply { writeInt(MAGIC); writeInt(version); writeShort(count) }
            write(pool.toByteArray())
            write(rest)
        }.toByteArray()
    }

    /**
     * Writes [jar] to [out] with every class file rewritten. Other files are copied. Returns how many class files changed.
     * Streams entry by entry, so a large jar needs little memory.
     */
    fun rewriteJar(jar: File, out: File): Int {
        var changed = 0
        ZipInputStream(jar.inputStream().buffered()).use { zin ->
            ZipOutputStream(out.outputStream().buffered()).use { zout ->
                val seen = HashSet<String>()
                while (true) {
                    val entry = zin.nextEntry ?: break
                    if (!seen.add(entry.name)) continue
                    val bytes = zin.readBytes()
                    val written = if (!entry.isDirectory && entry.name.endsWith(".class")) {
                        runCatching { rewriteClass(bytes) }.getOrNull()?.also { changed++ } ?: bytes
                    } else bytes
                    zout.putNextEntry(ZipEntry(entry.name).apply { entry.time.takeIf { it >= 0 }?.let { time = it } })
                    zout.write(written)
                    zout.closeEntry()
                }
            }
        }
        return changed
    }

    private fun rename(raw: ByteArray): ByteArray {
        var current = raw
        for ((from, to) in patterns) {
            if (indexOf(current, from, 0) < 0) continue
            val out = ByteArrayOutputStream(current.size + 64)
            var start = 0
            while (true) {
                val at = indexOf(current, from, start)
                if (at < 0) break
                out.write(current, start, at - start)
                out.write(to)
                start = at + from.size
            }
            out.write(current, start, current.size - start)
            current = out.toByteArray()
        }
        return current
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray, from: Int): Int {
        outer@ for (i in from..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun copy(input: DataInputStream, out: DataOutputStream, n: Int) {
        val b = ByteArray(n)
        input.readFully(b)
        out.write(b)
    }

    private const val MAGIC = 0xCAFEBABE.toInt()
    private const val UTF8 = 1
    private const val INTEGER = 3
    private const val FLOAT = 4
    private const val LONG = 5
    private const val DOUBLE = 6
    private const val CLASS = 7
    private const val STRING = 8
    private const val FIELD = 9
    private const val METHOD = 10
    private const val INTERFACE_METHOD = 11
    private const val NAME_AND_TYPE = 12
    private const val METHOD_HANDLE = 15
    private const val METHOD_TYPE = 16
    private const val DYNAMIC = 17
    private const val INVOKE_DYNAMIC = 18
    private const val MODULE = 19
    private const val PACKAGE = 20
}
