package com.fot.core.network

import com.fot.core.network.contract.DeviceRegistrationRequestDto
import com.fot.core.network.contract.DeviceRegistrationResponseDto
import com.fot.core.network.contract.HealthResponseDto
import com.fot.core.network.contract.RefreshRegistrationRequestDto
import com.fot.core.network.contract.RevokeRegistrationRequestDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

/**
 * Typed Retrofit API surface (contract v1). In Phase 2 no runtime caller invokes these methods
 * against a real host: the base URL is `.invalid` and the only active registration adapter is
 * the labelled LOCAL_MOCK in :core:security.
 */
interface FotApi {
    @GET("v1/health")
    suspend fun health(): Response<HealthResponseDto>

    @POST("v1/installations/register")
    suspend fun register(@Body body: DeviceRegistrationRequestDto): Response<DeviceRegistrationResponseDto>

    @POST("v1/installations/refresh")
    suspend fun refresh(@Body body: RefreshRegistrationRequestDto): Response<DeviceRegistrationResponseDto>

    @POST("v1/installations/revoke")
    suspend fun revoke(@Body body: RevokeRegistrationRequestDto): Response<Unit>
}
