package com.fot.core.network

import com.fot.core.common.ErrorCategory
import com.fot.core.common.FotError
import com.fot.core.common.FotResult
import com.fot.core.common.StructuredLogger
import com.fot.core.network.contract.DeviceRegistrationRequestDto
import com.fot.core.network.contract.DeviceRegistrationResponseDto
import com.fot.core.network.contract.HealthResponseDto
import com.fot.core.network.contract.RefreshRegistrationRequestDto
import com.fot.core.network.contract.RevokeRegistrationRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import retrofit2.Response

/**
 * Typed API client with explicit error mapping and bounded retries for safe operations only.
 *
 * Retry rule: only GET/HEAD requests are retried, only for retryable errors (timeout, network,
 * rate limit, 5xx), with exponential backoff and a hard attempt cap. POST requests (registration,
 * refresh, revoke) are never retried automatically and carry no order or trading operation.
 */
class FotApiClient(
    private val api: FotApi,
    private val logger: StructuredLogger,
    private val mapper: ApiErrorMapper = ApiErrorMapper(),
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val maxSafeGetAttempts: Int = ApiConfig.MAX_SAFE_GET_ATTEMPTS,
    private val baseBackoffMs: Long = ApiConfig.SAFE_RETRY_BASE_DELAY_MS,
) {
    init {
        require(maxSafeGetAttempts >= 1) { "maxSafeGetAttempts must be at least 1" }
    }

    suspend fun health(): FotResult<HealthResponseDto> = safeGet("v1/health") { api.health() }

    suspend fun register(request: DeviceRegistrationRequestDto): FotResult<DeviceRegistrationResponseDto> =
        execute("POST", "v1/installations/register", allowEmptyBody = false) { api.register(request) }

    suspend fun refresh(request: RefreshRegistrationRequestDto): FotResult<DeviceRegistrationResponseDto> =
        execute("POST", "v1/installations/refresh", allowEmptyBody = false) { api.refresh(request) }

    suspend fun revoke(request: RevokeRegistrationRequestDto): FotResult<Unit> =
        execute("POST", "v1/installations/revoke", allowEmptyBody = true) { api.revoke(request) }

    private suspend fun <T> safeGet(operation: String, call: suspend () -> Response<T>): FotResult<T> {
        var attempt = 1
        while (true) {
            val result = execute("GET", operation, allowEmptyBody = false, call = call)
            if (result is FotResult.Success) return result
            val error = (result as FotResult.Failure).error
            val retryable = error.retryable && error.category != ErrorCategory.TLS && error.category != ErrorCategory.CANCELLED
            if (!retryable || attempt >= maxSafeGetAttempts) {
                logger.warn("api", "Request failed: $operation (${error.code})", mapOf("attempts" to attempt.toString()), error.correlationId)
                return result
            }
            val delayMs = baseBackoffMs * (1L shl (attempt - 1))
            logger.info("api", "Retrying safe GET $operation", mapOf("attempt" to attempt.toString(), "delayMs" to delayMs.toString()), error.correlationId)
            sleeper(delayMs)
            attempt++
        }
    }

    private suspend fun <T> execute(
        method: String,
        operation: String,
        allowEmptyBody: Boolean,
        call: suspend () -> Response<T>,
    ): FotResult<T> = try {
        val response = call()
        if (response.isSuccessful) {
            val body = response.body()
            if (body == null && allowEmptyBody) {
                @Suppress("UNCHECKED_CAST")
                FotResult.Success(Unit as T)
            } else if (body == null) {
                FotResult.Failure(
                    FotError(
                        code = "EMPTY_RESPONSE",
                        message = "The service returned an empty response.",
                        category = ErrorCategory.PARSE,
                        retryable = false,
                    ),
                )
            } else {
                FotResult.Success(body)
            }
        } else {
            val rawError = runCatching { response.errorBody()?.string() }.getOrNull()
            val error = mapper.fromHttp(
                statusCode = response.code(),
                errorBody = rawError,
                retryAfterSeconds = response.headers()["Retry-After"]?.trim()?.toLongOrNull(),
                correlationIdHeader = response.headers()["X-Correlation-Id"],
            )
            logger.warn("api", "HTTP ${response.code()} for $operation", mapOf("method" to method, "code" to error.code), error.correlationId)
            FotResult.Failure(error)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (throwable: Throwable) {
        val error = mapper.fromThrowable(throwable)
        logger.warn("api", "$method $operation failed: ${throwable.javaClass.simpleName}", mapOf("code" to error.code))
        FotResult.Failure(error)
    }
}
