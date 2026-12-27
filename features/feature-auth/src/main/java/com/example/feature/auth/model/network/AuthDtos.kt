package com.example.feature.auth.model.network

import com.google.gson.annotations.SerializedName

data class RegisterRequestDto(
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String,
    @SerializedName("displayName") val displayName: String,
    @SerializedName("deviceId") val deviceId: String,
)

data class LoginRequestDto(
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String,
    @SerializedName("deviceId") val deviceId: String,
)

data class RefreshRequestDto(@SerializedName("refreshToken") val refreshToken: String)

data class LogoutRequestDto(@SerializedName("deviceId") val deviceId: String)

data class ChangePasswordRequestDto(
    @SerializedName("currentPassword") val currentPassword: String,
    @SerializedName("newPassword") val newPassword: String,
    @SerializedName("deviceId") val deviceId: String,
)

data class DeleteAccountRequestDto(@SerializedName("password") val password: String)

data class UpdateMeRequestDto(@SerializedName("displayName") val displayName: String)

data class DeviceRequestDto(
    @SerializedName("provider") val provider: String,
    @SerializedName("token") val token: String,
    @SerializedName("appVersion") val appVersion: String,
)

data class UserDto(
    @SerializedName("id") val id: String?,
    @SerializedName("email") val email: String?,
    @SerializedName("displayName") val displayName: String?,
)

data class YelpGrantDto(
    @SerializedName("apiKey") val apiKey: String?,
    @SerializedName("expiresAt") val expiresAt: Long?,
)

data class TokenBundleDto(
    @SerializedName("accessToken") val accessToken: String?,
    @SerializedName("accessExpiresAt") val accessExpiresAt: Long?,
    @SerializedName("refreshToken") val refreshToken: String?,
    @SerializedName("refreshExpiresAt") val refreshExpiresAt: Long?,
    @SerializedName("user") val user: UserDto?,
    @SerializedName("yelp") val yelp: YelpGrantDto?,
)

data class ErrorEnvelopeDto(@SerializedName("error") val error: ErrorDto?)

data class ErrorDto(
    @SerializedName("code") val code: String?,
    @SerializedName("message") val message: String?,
)
