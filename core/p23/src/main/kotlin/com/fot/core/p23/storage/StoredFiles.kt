package com.fot.core.p23.storage

import java.io.File

/**
 * Every file at or below this one. FOT writes a file under another name first and then renames it, so a file can be gone
 * between two looks at it. Such a file is left out here. `walkTopDown` of Kotlin ends with an error then, where assertions
 * are checked, as in every test.
 */
fun File.filesBelow(): Sequence<File> = sequence {
    val inside = listFiles()
    if (inside != null) inside.forEach { yieldAll(it.filesBelow()) } else if (isFile) yield(this@filesBelow)
}
