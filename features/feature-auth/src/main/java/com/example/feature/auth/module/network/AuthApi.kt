package com.example.feature.auth.module.network

import com.example.feature.auth.model.network.ChangePasswordRequestDto
import com.example.feature.auth.model.network.DeleteAccountRequestDto
import com.example.feature.auth.model.network.DeviceRequestDto
import com.example.feature.auth.model.network.LoginRequestDto
import com.example.feature.auth.model.network.LogoutRequestDto
import com.example.feature.auth.model.network.RefreshRequestDto
import com.example.feature.auth.model.network.RegisterRequestDto
import com.example.feature.auth.model.network.TokenBundleDto
import com.example.feature.auth.model.network.UpdateMeRequestDto
import com.example.feature.auth.model.network.UserDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.HTTP
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

interface AuthApi {
    @POST("v1/auth/register")
    suspend fun register(
        @Body body: RegisterRequestDto,
        @Header("Idempotency-Key") idempotencyKey: String?, // Retrofit leaves the header out when null.
    ): Response<TokenBundleDto>

    @POST("v1/auth/login")
    suspend fun login(@Body body: LoginRequestDto): Response<TokenBundleDto>

    @POST("v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequestDto): Response<TokenBundleDto>
}

interface AccountApi {
    @POST("v1/auth/logout")
    suspend fun logout(@Body body: LogoutRequestDto): Response<Unit>

    @POST("v1/auth/logout-all")
    suspend fun logoutAll(@Body body: Map<String, String>): Response<Unit>

    @PATCH("v1/me")
    suspend fun updateMe(@Body body: UpdateMeRequestDto): Response<UserDto>

    @POST("v1/auth/password")
    suspend fun changePassword(@Body body: ChangePasswordRequestDto): Response<TokenBundleDto>

    @HTTP(method = "DELETE", path = "v1/me", hasBody = true)
    suspend fun deleteMe(@Body body: DeleteAccountRequestDto): Response<Unit>

    @PUT("v1/devices/{deviceId}")
    suspend fun registerDevice(
        @Path("deviceId") deviceId: String,
        @Body body: DeviceRequestDto
    ): Response<Unit>
}
