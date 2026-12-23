package com.fot.core.p23

import com.fot.core.p23.ai.P23GatewayHttpClient
import com.fot.core.p23.ai.RemoteCallResult
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/** The optional gateway gets the token of the owner, so nothing is sent on and nothing endless is read. */
class GatewayTransportSafetyTest {
    private val elsewhere = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/health") { it.responseHeaders.add("Location", "/elsewhere"); it.sendResponseHeaders(302, -1); it.close() }
        createContext("/elsewhere") { elsewhere.incrementAndGet(); it.sendResponseHeaders(200, -1); it.close() }
        createContext("/v1/models") { x ->
            x.sendResponseHeaders(200, 0)
            runCatching { x.responseBody.use { out -> val block = ByteArray(65_536) { ' '.code.toByte() }; repeat(100) { out.write(block) } } }
        }
        start()
    }

    @After fun stop() = server.stop(0)

    @Test fun aRedirectIsNotFollowedAndAnEndlessAnswerIsRefused() {
        val client = P23GatewayHttpClient("http://127.0.0.1:${server.address.port}")
        assertEquals(302, (client.health() as RemoteCallResult.Failure).httpStatus)
        assertEquals(0, elsewhere.get())
        val big = client.listModels() as RemoteCallResult.Failure
        assertEquals("SIZE_LIMIT", big.code)
        assertTrue(big.message, big.message.contains("4 MB"))
    }
}
