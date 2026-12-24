package com.fot.core.p23.marketdata.live.jforex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files

/**
 * Runs the reflection of [JForexEngine] against the real SDK, up to the login. It needs the downloaded SDK in the folder
 * that FOT_JFOREX_SDK names and is skipped without it, because the SDK is not part of FOT.
 */
class JForexEngineSdkCheck {
    @Test
    fun theEngineFindsEverythingItNeedsInTheSdk() {
        val dir = System.getenv("FOT_JFOREX_SDK")?.let(::File)
        assumeTrue("FOT_JFOREX_SDK is not set", dir?.isDirectory == true)
        val jars = JForexSdk.LOCKED.map { File(dir, it.name) }
        assertTrue(jars.filterNot { it.isFile }.toString(), jars.all { it.isFile })
        val loader = URLClassLoader(jars.map { it.toURI().toURL() }.toTypedArray(), null)
        val engine = JForexEngine(loader, Files.createTempDirectory("jforex").toFile(), demo = true)
        assertEquals(BankMarket.State.DISCONNECTED, engine.state)
        val failed = runCatching { engine.login("nobody", "nothing") }.exceptionOrNull()
        println("login without an account: $failed")
        assertTrue(failed != null)
        engine.close()
    }
}
