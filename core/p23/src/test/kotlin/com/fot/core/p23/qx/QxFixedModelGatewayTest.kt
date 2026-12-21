package com.fot.core.p23.qx

import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.AiExecutionResult
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiGatewayClient
import com.fot.core.p23.ai.AiMessage
import com.fot.core.p23.ai.AiTaskKind
import com.fot.core.p23.ai.GatewayExecutePayload
import com.fot.core.p23.ai.GatewayHealthPayload
import com.fot.core.p23.ai.GatewayModelsPayload
import com.fot.core.p23.ai.PrivacyApplied
import com.fot.core.p23.ai.RemoteCallResult
import org.junit.Assert.*
import org.junit.Test

class QxFixedModelGatewayTest {
    private val request = AiExecutionRequest("request-1", AiTaskKind.MAIN_REASONING,
        listOf(AiMessage("user", "Research question")))
    private fun result(model: String = "user/model", status: AiExecutionStatus = AiExecutionStatus.OK,
                       chain: List<String> = emptyList()) = AiExecutionResult(
        requestId = request.requestId, taskKind = request.taskKind, modelId = model,
        status = status, content = "fixture", fallbackChain = chain, auditId = "fixture",
        privacyApplied = PrivacyApplied(true, true, false, false, true, "fixture"),
    )
    private class Gateway(private val result: AiExecutionResult, override val configured: Boolean = true) : AiGatewayClient {
        override val baseUrl = "https://fixture.invalid"
        var lastRequest: AiExecutionRequest? = null
        override fun health(): RemoteCallResult<GatewayHealthPayload> = RemoteCallResult.Failure("unused", "unused")
        override fun listModels(): RemoteCallResult<GatewayModelsPayload> = RemoteCallResult.Failure("unused", "unused")
        override fun execute(request: AiExecutionRequest): RemoteCallResult<GatewayExecutePayload> {
            lastRequest = request
            return RemoteCallResult.Success(GatewayExecutePayload("OK", result))
        }
    }

    @Test fun exactSelectionDisablesFallback() {
        val gateway = Gateway(result())
        val response = QxFixedModelGateway(gateway).execute("user/model", request)
        assertTrue(response is RemoteCallResult.Success)
        assertEquals("user/model", gateway.lastRequest?.modelOverride)
        assertEquals(false, gateway.lastRequest?.privacy?.allowFallbacks)
    }

    @Test fun missingSelectionConflictingOverrideAndUnconfiguredProviderMakeNoCall() {
        val gateway = Gateway(result())
        val fixed = QxFixedModelGateway(gateway)
        assertTrue(fixed.execute("", request) is RemoteCallResult.Failure)
        assertTrue(fixed.execute("user/model", request.copy(modelOverride = "other/model")) is RemoteCallResult.Failure)
        assertNull(gateway.lastRequest)
        val unconfigured = Gateway(result(), false)
        assertTrue(QxFixedModelGateway(unconfigured).execute("user/model", request) is RemoteCallResult.Failure)
        assertNull(unconfigured.lastRequest)
    }

    @Test fun rejectsUnexpectedModelOrFallbackEvenIfGatewayReturnsContent() {
        for (r in listOf(result("other/model"), result(status = AiExecutionStatus.FALLBACK_USED),
            result(chain = listOf("user/model", "other/model")), result(status = AiExecutionStatus.ERROR))) {
            assertTrue(QxFixedModelGateway(Gateway(r)).execute("user/model", request) is RemoteCallResult.Failure)
        }
    }
}
