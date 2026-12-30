package com.fot.core.p23.marketdata.live.jforex

import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchRequest
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** One file of the SDK: where it comes from and its SHA-256. */
data class SdkFile(val url: String, val sha256: String) {
    val name: String get() = url.substringAfterLast('/')
}

/**
 * The official JForex SDK, which the owner downloads from Dukascopy into the app. FOT holds no part of it: the files come
 * from the public repository of the bank and from Maven Central, and each one must have the SHA-256 that `sdk.lock` names.
 */
class JForexSdk(private val dir: File, private val transport: DownloadTransport, val files: List<SdkFile> = LOCKED) {
    val installed: Boolean get() = files.all { File(dir, it.name).isFile }

    val jars: List<File> get() = files.map { File(dir, it.name) }

    /** Downloads what is missing. [progress] gets the number of files that are there. Throws with a text for the owner. */
    fun install(progress: (done: Int, of: Int) -> Unit = { _, _ -> }) {
        dir.mkdirs()
        val verified = files.filter { matches(File(dir, it.name), it) }.toSet()
        var done = verified.size
        progress(done, files.size)
        for (file in files) {
            val target = File(dir, file.name)
            if (file in verified) continue
            val part = File(dir, file.name + ".part")
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                transport.execute(FetchRequest(file.url)).use { response ->
                    if (response.status == 429) throw IOException("Dukascopy refuses more downloads now. Wait some minutes and press the button again. Finished files are kept.")
                    if (response.status != 200) throw IOException("${file.name} could not be downloaded (HTTP ${response.status}).")
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = response.body.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_FILE_BYTES) throw IOException("${file.name} is larger than expected.")
                            digest.update(buffer, 0, read)
                            out.write(buffer, 0, read)
                        }
                    }
                }
                if (hex(digest.digest()) != file.sha256) throw IOException("${file.name} is not the expected file. Nothing of it is used.")
                if (!part.renameTo(target)) throw IOException("${file.name} could not be stored.")
            } finally {
                part.delete()
            }
            progress(++done, files.size)
        }
    }

    companion object {
        const val BANK_REPOSITORY = "https://www.dukascopy.com/client/jforexlib/publicrepo/"
        const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2/"
        private const val MAX_FILE_BYTES = 32L * 1024 * 1024

        /** Parts of the desktop program that reading prices never needs: the script editor, its compiler and the window docking. */
        private val NOT_NEEDED = setOf("DDS2-TextEditor", "ecj", "CleanDocking")

        val LOCKED: List<SdkFile> by lazy {
            val text = requireNotNull(JForexSdk::class.java.getResourceAsStream("/jforex/sdk.lock")).bufferedReader().readText()
            parse(text).filter { f -> NOT_NEEDED.none { f.name.startsWith("$it-") } }
        }

        fun parse(text: String): List<SdkFile> = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
            val (sum, url) = line.split(Regex("\\s+"), limit = 2)
            require(Regex("[0-9a-f]{64}").matches(sum)) { "Not a SHA-256: $sum" }
            require(url.startsWith(BANK_REPOSITORY) || url.startsWith(MAVEN_CENTRAL)) { "Not an allowed source: $url" }
            require(Regex("[A-Za-z0-9._-]+\\.jar").matches(url.substringAfterLast('/'))) { "Not a file name: $url" }
            SdkFile(url, sum)
        }.toList()

        /** A previous attempt can leave a corrupt cache even when every name is present. */
        fun verify(jars: List<File>) {
            require(jars.size == LOCKED.size) { "Incomplete Dukascopy SDK. Use Repair SDK." }
            jars.zip(LOCKED).forEach { (jar, expected) ->
                if (jar.name != expected.name || !matches(jar, expected))
                    throw IOException("The cached file ${expected.name} is damaged. Use Repair SDK.")
            }
        }

        private fun matches(file: File, expected: SdkFile): Boolean {
            if (!file.isFile || file.length() !in 1..MAX_FILE_BYTES) return false
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return hex(digest.digest()) == expected.sha256
        }

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    }
}
