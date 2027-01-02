package com.fot.core.p23.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class StoredFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun everyFileIsFoundOnceAndAMissingFolderHasNone() {
        val root = temp.newFolder()
        File(root, "a/b").mkdirs()
        File(root, "empty").mkdirs()
        listOf("one", "a/two", "a/b/three").forEach { File(root, it).writeText(it) }
        assertEquals(listOf("a/b/three", "a/two", "one"), root.filesBelow().map { it.relativeTo(root).invariantSeparatorsPath }.sorted().toList())
        assertEquals(listOf("one"), File(root, "one").filesBelow().map { it.name }.toList())
        assertEquals(0, File(root, "none").filesBelow().count())
    }

    /** A mission counted the files while the chat saved its own, and stopped. */
    @Test fun aFileThatIsRenamedOrDeletedMeanwhileStopsNothing() {
        val root = temp.newFolder()
        File(root, "stays").writeText("12345")
        val over = AtomicBoolean()
        val writer = thread {
            while (!over.get()) {
                val staged = File(root, "chat.json.tmp").apply { writeText("x") }
                staged.renameTo(File(root, "chat.json"))
                val folder = File(root, "staging").apply { mkdir() }
                File(folder, "part").writeText("x")
                folder.deleteRecursively()
            }
        }
        try {
            repeat(20_000) {
                val names = root.listFiles().orEmpty().flatMap { it.filesBelow() }.map { it.name }
                assertTrue("$names", "stays" in names)
            }
        } finally {
            over.set(true)
            writer.join()
        }
    }
}
