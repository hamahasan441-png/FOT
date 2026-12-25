package com.fot.core.p23.omega

import com.fot.core.p23.omega.dna.SearchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SearchStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `the lists of one mission are deleted and those of others stay`() {
        val one = "11111111-1111-1111-1111-111111111111"; val other = "11111111-1111-1111-1111-111111111112"
        listOf("$one-1.json" to 10, "$one-2.json" to 20, "$one-1.json.bak" to 5, "$other-1.json" to 7).forEach { (name, n) -> File(folder.root, name).writeBytes(ByteArray(n)) }
        val store = SearchStore(folder.root)
        assertEquals(35L, store.bytes(one))
        assertEquals(35L, store.delete(one))
        assertEquals(0L, store.bytes(one))
        assertEquals(0L, store.delete("../" + other))
        assertEquals(7L, store.bytes(other))
        assertTrue(File(folder.root, "$other-1.json").isFile)
        assertEquals(0L, SearchStore(File(folder.root, "none")).delete(one))
    }
}
