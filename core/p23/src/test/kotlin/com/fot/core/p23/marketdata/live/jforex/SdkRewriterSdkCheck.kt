package com.fot.core.p23.marketdata.live.jforex

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files

/**
 * Builds the transport client of the real SDK, which the SDK does once the login server has answered. On a phone it ended
 * the login with `NoClassDefFoundError: java/lang/management/ManagementFactory`. Here the desktop packages are refused, as
 * on a phone. It needs the downloaded SDK in the folder that FOT_JFOREX_SDK names and is skipped without it.
 */
class SdkRewriterSdkCheck {
    private fun transportClient(jars: List<File>): Throwable? {
        val loader = object : URLClassLoader(jars.map { it.toURI().toURL() }.toTypedArray(), javaClass.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(getClassLoadingLock(name)) {
                findLoadedClass(name)?.let { return it }
                if (MISSING.any { name.startsWith(it) }) throw ClassNotFoundException("Android has no $name.")
                if (name.startsWith("java.") || name.startsWith("kotlin.") || name.startsWith("com.fot.")) return super.loadClass(name, resolve)
                runCatching { findClass(name) }.getOrElse { super.loadClass(name, resolve) }
            }
        }
        return runCatching {
            val builder = loader.loadClass("com.dukascopy.dds4.transport.client.netty.TransportClient").getMethod("builder").invoke(null)!!
            builder.javaClass.getMethod("withNeedJmxBean", Boolean::class.javaPrimitiveType).invoke(builder, true)
            builder.javaClass.getMethod("build").invoke(builder)
        }.exceptionOrNull()?.let { e -> generateSequence(e) { it.cause }.let { chain -> chain.firstOrNull { it is LinkageError } ?: chain.last() } }
    }

    @Test
    fun theTransportClientNeedsTheRewriting() {
        val dir = System.getenv("FOT_JFOREX_SDK")?.let(::File)
        assumeTrue("FOT_JFOREX_SDK is not set", dir?.isDirectory == true)
        // As JForexEngine does: the log library of the SDK would otherwise write files into the working folder.
        System.setProperty("log4j.defaultInitOverride", "true")
        val jars = JForexSdk.LOCKED.map { File(dir, it.name) }.filter { it.isFile }
        val unchanged = transportClient(jars)
        assertTrue("$unchanged", unchanged is NoClassDefFoundError && "java/lang/management/ManagementFactory" in unchanged.message.orEmpty())
        val out = Files.createTempDirectory("rewritten").toFile()
        val rewritten = jars.map { File(out, it.name).also { o -> SdkRewriter.rewriteJar(it, o) } }
        val failure = transportClient(rewritten)
        assertTrue("$failure", failure == null)
        out.deleteRecursively()
    }

    private companion object {
        val MISSING = listOf("java.lang.management.", "javax.management.", "java.rmi.", "javax.naming.", "sun.security.action.")
    }
}
