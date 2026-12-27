package com.fot.core.p23.omega.ai.phone

import com.fot.core.p23.omega.ai.AiModelRef
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhoneModelStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val folder by lazy { File(temp.root, "phone_model") }
    private var free = 10_000_000_000L
    private fun store() = PhoneModelStore(folder, { 7L }) { free }
    private fun body(seed: Int, size: Int = 2_500_000) = "LITERTLM".toByteArray() + ByteArray(size) { (it * seed % 251).toByte() }
    private fun PhoneModelStore.take(name: String, bytes: ByteArray, size: Long? = bytes.size.toLong()) = import(name, size, { ByteArrayInputStream(bytes) })
    private fun refusal(r: PhoneImport) = (r as PhoneImport.Refused).reason
    private fun files() = folder.listFiles().orEmpty().map { it.name }.filter { it.endsWith(".litertlm") || it.endsWith(".part") }

    @Test fun aFileIsCopiedAndStaysAfterARestart() {
        val bytes = body(3)
        var seen = 0L
        // A source may bring its first bytes one by one.
        val slow = object : InputStream() {
            var at = 0
            override fun read() = if (at < bytes.size) bytes[at++].toInt() and 255 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (at >= bytes.size) return -1; val n = if (at < 9) 1 else minOf(len, 100_000, bytes.size - at); System.arraycopy(bytes, at, b, off, n); at += n; return n }
        }
        val model = (store().import("primary:Download/My model (1)_ekv8192.litertlm", null, { slow }, progress = { seen = it }) as PhoneImport.Done).file
        assertEquals(bytes.size.toLong(), seen)
        assertEquals(8_192, model.context)
        assertNull(model.known)
        assertTrue(model.id, model.id.startsWith("primary-Download-My-model--1-_ekv8192-") || model.id.startsWith("My-model--1-_ekv8192-"))
        assertEquals("the name can be stored in the settings", model.ref, AiModelRef.parse(model.ref.text))
        val again = store()
        assertEquals(model, again.file())
        assertTrue(bytes.contentEquals(again.path(model).readBytes()))
        assertEquals("GPU failed", again.gpuProblem("GPU failed")!!.gpuProblem)
        assertEquals("GPU failed", store().file()!!.gpuProblem)
        again.path(model).appendText("x")
        assertNull("a file that changed is no model", store().file())
        assertTrue(store().delete())
        assertNull(store().file())
        assertTrue(files().isEmpty())
    }

    @Test fun theSameNameWithOtherContentIsAnotherModel() {
        val a = (store().take("m.litertlm", body(3)) as PhoneImport.Done).file
        val b = (store().take("m.litertlm", body(5)) as PhoneImport.Done).file
        assertFalse(a.id == b.id)
        assertEquals("only one stays", 1, files().size)
        assertEquals(b, store().file())
    }

    @Test fun whatIsNoModelIsRefusedAndTheOldOneStays() {
        val old = (store().take("good.litertlm", body(3)) as PhoneImport.Done).file
        assertTrue("ends with" in refusal(store().take("model.gguf", body(4))))
        assertTrue("4096" in refusal(store().take("LFM3-1.7B_mixed_int4_ekv2048.litertlm", body(4))))
        for (chip in listOf("LFM3-1.7B_Qualcomm_SM8850", "LFM3-1.7B_Google_Tensor_G6", "x_mt6985")) assertTrue(chip, "AI chip" in refusal(store().take("$chip.litertlm", body(4))))
        assertTrue("page was saved" in refusal(store().take("a.litertlm", "<!DOCTYPE html><html>".toByteArray())))
        assertTrue("page was saved" in refusal(store().take("a.litertlm", "LIT".toByteArray())))
        assertTrue("empty" in refusal(store().take("a.litertlm", ByteArray(0))))
        assertTrue("not whole" in refusal(store().take("a.litertlm", body(4), size = 9_999_999)))
        assertTrue("did not finish" in refusal(store().take(KnownPhoneModel.LFM3.file, body(4))))
        assertTrue("cannot be opened" in refusal(store().import("a.litertlm", null, { null })))
        assertTrue("to its end" in refusal(store().import("a.litertlm", null, { object : InputStream() { override fun read(): Int = throw IOException("gone") } })))
        var calls = 0
        assertTrue("stopped" in refusal(store().import("a.litertlm", null, { ByteArrayInputStream(body(4)) }, cancelled = { ++calls > 1 })))
        free = 400_000_000
        assertTrue("free space" in refusal(store().take("a.litertlm", body(4))))
        assertEquals(old, store().file())
        assertEquals(listOf("good-" + old.sha256.take(8) + ".litertlm"), files())
    }
}
