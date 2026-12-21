package com.fot.core.p23.qx

import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.AiExecutionResult
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiGatewayClient
import com.fot.core.p23.ai.RemoteCallResult

/**
 * Opt-in model-selection boundary for QX callers. Reuses the existing gateway transport;
 * does not configure a provider or change legacy routing. Only the exact manually
 * selected model is accepted. No retry or model fallback is initiated by this wrapper.
 */
class QxFixedModelGateway(private val gateway: AiGatewayClient) {
    fun execute(selectedModelId: String, request: AiExecutionRequest): RemoteCallResult<AiExecutionResult> {
        if (selectedModelId.isBlank() || selectedModelId != selectedModelId.trim()) {
            return RemoteCallResult.Failure("QX_MODEL_REQUIRED", "Select an exact model ID before requesting AI.")
        }
        if (request.modelOverride != null && request.modelOverride != selectedModelId) {
            return RemoteCallResult.Failure("QX_MODEL_CONFLICT", "Request model differs from the selected model.")
        }
        if (!gateway.configured) {
            return RemoteCallResult.Failure("QX_PROVIDER_NOT_CONFIGURED", "No AI gateway is configured.")
        }
        val fixed = request.copy(
            modelOverride = selectedModelId,
            privacy = request.privacy.copy(allowFallbacks = false),
        )
        return when (val response = gateway.execute(fixed)) {
            is RemoteCallResult.Failure -> response
            is RemoteCallResult.Success -> {
                val result = response.value.result
                    ?: return RemoteCallResult.Failure("QX_MISSING_RESULT", "Gateway did not return an AI result.")
                if (result.requestId != fixed.requestId || result.taskKind != fixed.taskKind) {
                    return RemoteCallResult.Failure("QX_RESPONSE_MISMATCH", "Response does not match the request.")
                }
                if (result.status == AiExecutionStatus.FALLBACK_USED || result.fallbackChain.isNotEmpty()) {
                    return RemoteCallResult.Failure("QX_FALLBACK_REJECTED", "An unexpected model fallback was reported.")
                }
                if (result.status != AiExecutionStatus.OK) {
                    return RemoteCallResult.Failure("QX_AI_" + result.status.name, "AI request did not complete successfully.")
                }
                if (result.modelId != selectedModelId) {
                    return RemoteCallResult.Failure("QX_MODEL_MISMATCH", "Returned model differs from the exact selected model.")
                }
                RemoteCallResult.Success(result)
            }
        }
    }
}
