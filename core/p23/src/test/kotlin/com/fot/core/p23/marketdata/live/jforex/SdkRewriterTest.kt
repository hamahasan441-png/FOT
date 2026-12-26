package com.fot.core.p23.marketdata.live.jforex

import com.fot.core.p23.marketdata.live.jforex.shim.management.InstanceAlreadyExistsException
import com.fot.core.p23.marketdata.live.jforex.shim.management.InstanceNotFoundException
import com.fot.core.p23.marketdata.live.jforex.shim.management.MalformedObjectNameException
import com.fot.core.p23.marketdata.live.jforex.shim.management.ObjectName
import com.fot.core.p23.marketdata.live.jforex.shim.management.PlatformServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class SdkRewriterTest {
    private val user = DesktopJavaUser::class.java
    private val original = user.getResourceAsStream(user.simpleName + ".class")!!.readBytes()

    /** Loads [bytes] as [user] where the desktop packages are missing, as on a phone. Everything else comes from the test. */
    private fun onAPhone(bytes: ByteArray): Callable<*> {
        val loader = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(getClassLoadingLock(name)) {
                findLoadedClass(name)?.let { return it }
                if (name == user.name) return defineClass(name, bytes, 0, bytes.size)
                if (MISSING.any { name.startsWith(it) }) throw ClassNotFoundException("Android has no $name.")
                super.loadClass(name, resolve)
            }
        }
        return loader.loadClass(user.name).getDeclaredConstructor().newInstance() as Callable<*>
    }

    @Test
    fun theUnchangedClassFailsAsOnThePhone() {
        val failure = runCatching { onAPhone(original).call() }.exceptionOrNull()
        assertTrue("$failure", failure is NoClassDefFoundError)
        // The verifier of the desktop loads the caught types first; Android stops at the first call, ManagementFactory.
        assertTrue("$failure", MISSING.any { failure!!.message!!.contains(it.replace('.', '/')) })
    }

    @Test
    fun theRewrittenClassRunsOnTheStandIns() {
        val rewritten = SdkRewriter.rewriteClass(original)!!
        val answer = onAPhone(rewritten).call().toString().split("|")
        assertEquals(PlatformServer::class.java.name, answer[0])
        assertEquals("true", answer[1]) // registered
        assertEquals("true", answer[2]) // no statistics of the processor on a phone
        assertEquals("true", answer[3]) // the heap of the runtime
        assertEquals(SdkRewriter.SHIM.replace('/', '.') + "rmi.RemoteException", answer[4])
        assertEquals("not found", answer[5]) // caught as the stand-in of NamingException
        // Entries of two slots in the constant pool are read correctly.
        assertEquals("1234567890123", answer[6])
        assertEquals("2.718281828459045", answer[7])
        // A name with dots is text for a lookup by reflection, which Netty does with a fallback. It stays.
        assertEquals("java.lang.management.ManagementFactory", answer[8])
    }

    @Test
    fun noDesktopNameIsLeftAndEverythingElseStays() {
        val rewritten = SdkRewriter.rewriteClass(original)!!
        val text = String(rewritten, Charsets.ISO_8859_1)
        for ((from, to) in SdkRewriter.RENAMED) {
            assertFalse(from, text.contains(from))
            assertTrue(to.startsWith("com/fot/"))
        }
        assertTrue(text.contains(SdkRewriter.SHIM + "lang/management/ManagementFactory"))
        // Header and version stay.
        assertArrayEquals(original.copyOf(8), rewritten.copyOf(8))
    }

    @Test
    fun aClassWithoutDesktopNamesIsLeftAlone() {
        val plain = DesktopJavaUser.Check::class.java
        assertNull(SdkRewriter.rewriteClass(plain.getResourceAsStream("DesktopJavaUser\$Check.class")!!.readBytes()))
    }

    @Test
    fun aJarIsRewrittenEntryByEntry() {
        val dir = Files.createTempDirectory("rewrite").toFile()
        val jar = File(dir, "sdk.jar")
        val junk = byteArrayOf(1, 2, 3)
        val notes = "java/lang/management/ stays in a text file".toByteArray()
        ZipOutputStream(jar.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".toByteArray())
            put("com/fot/DesktopJavaUser.class", original)
            put("notes.txt", notes)
            put("broken/Broken.class", junk)
        }
        val out = File(dir, "out.jar")
        assertEquals(1, SdkRewriter.rewriteJar(jar, out))
        ZipFile(out).use { zip ->
            assertEquals(listOf("META-INF/MANIFEST.MF", "com/fot/DesktopJavaUser.class", "notes.txt", "broken/Broken.class"), zip.entries().toList().map { it.name })
            assertArrayEquals(notes, zip.getInputStream(zip.getEntry("notes.txt")).readBytes())
            assertArrayEquals(junk, zip.getInputStream(zip.getEntry("broken/Broken.class")).readBytes())
            assertArrayEquals(SdkRewriter.rewriteClass(original), zip.getInputStream(zip.getEntry("com/fot/DesktopJavaUser.class")).readBytes())
        }
        dir.deleteRecursively()
    }

    @Test
    fun theStandInServerKeepsBeansAsTheOriginalDoes() {
        val name = ObjectName("fot.test:name=b,type=a")
        assertEquals("fot.test:name=b,type=a", ObjectName("fot.test:type=a,name=b").getCanonicalName())
        assertEquals(name, ObjectName.getInstance("fot.test:type=a,name=b"))
        PlatformServer.registerMBean(Any(), name)
        try {
            PlatformServer.registerMBean(Any(), name)
            fail("A second bean under one name")
        } catch (_: InstanceAlreadyExistsException) {
        }
        PlatformServer.unregisterMBean(name)
        assertFalse(PlatformServer.isRegistered(name))
        try {
            PlatformServer.unregisterMBean(name)
            fail("An unknown bean was removed")
        } catch (_: InstanceNotFoundException) {
        }
        try {
            ObjectName("no colon")
            fail("A name without a domain")
        } catch (_: MalformedObjectNameException) {
        }
    }

    private companion object {
        val MISSING = listOf("java.lang.management.", "javax.management.", "java.rmi.", "javax.naming.", "sun.security.action.")
    }
}
