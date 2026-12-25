package com.fot.core.p23.storage

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/** A file of lines that are only added and never changed. Without a [file] the lines live as long as the app. */
class LineFile(private val file: File?) {
    private val held = ArrayList<String>()

    /** All lines that are not empty. A crash can leave a cut one, so the reader has to check each of them. */
    @Synchronized fun lines(): List<String> = when {
        file == null -> held.toList()
        file.exists() -> file.readLines().filter { it.isNotBlank() }
        else -> emptyList()
    }

    /** Adds [new] and waits until they are on the storage. False when that did not work. */
    @Synchronized fun add(new: List<String>): Boolean {
        val to = file ?: return held.addAll(new) || new.isEmpty()
        return runCatching {
            to.parentFile?.mkdirs()
            FileOutputStream(to, true).use { out ->
                // A cut line before must not take the first new one with it.
                val start = if (to.length() > 0 && !endsWithLine(to)) "\n" else ""
                out.write((start + new.joinToString("") { it + "\n" }).toByteArray())
                out.fd.sync()
            }
        }.isSuccess
    }

    private fun endsWithLine(file: File) = RandomAccessFile(file, "r").use { it.seek(it.length() - 1); it.read() == '\n'.code }
}
