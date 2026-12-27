package com.example.feature.auth.module.network

import com.example.auth.data.AccountRemoteRepository
import com.example.auth.data.AuthRemoteRepository
import com.example.auth.model.AuthError
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.auth.model.PushChannel
import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.auth.model.network.ChangePasswordRequestDto
import com.example.feature.auth.model.network.DeleteAccountRequestDto
import com.example.feature.auth.model.network.DeviceRequestDto
import com.example.feature.auth.model.network.LoginRequestDto
import com.example.feature.auth.model.network.LogoutRequestDto
import com.example.feature.auth.model.network.RefreshRequestDto
import com.example.feature.auth.model.network.RegisterRequestDto
import com.example.feature.auth.model.network.UpdateMeRequestDto
import javax.inject.Inject

class AuthRemoteRepositoryImpl @Inject constructor(
    private val api: AuthApi,
) : AuthRemoteRepository {

    override suspend fun register(
        email: String,
        password: String,
        displayName: String,
        deviceId: String,
        idempotencyKey: String?,
    ): Result<AuthGrant, AuthError> =
        authCall({ it?.toGrant() }) {
            api.register(
                RegisterRequestDto(
                    email,
                    password,
                    displayName,
                    deviceId
                ), idempotencyKey
            )
        }

    override suspend fun login(
        email: String,
        password: String,
        deviceId: String
    ): Result<AuthGrant, AuthError> =
        authCall({ it?.toGrant() }) { api.login(LoginRequestDto(email, password, deviceId)) }

    override suspend fun refresh(refreshToken: String): Result<AuthGrant, AuthError> =
        authCall({ it?.toGrant() }) { api.refresh(RefreshRequestDto(refreshToken)) }
}

class AccountRemoteRepositoryImpl @Inject constructor(
    private val api: AccountApi,
) : AccountRemoteRepository {

    override suspend fun logout(deviceId: String): EmptyResult<AuthError> =
        authCall({ Unit }) { api.logout(LogoutRequestDto(deviceId)) }

    override suspend fun logoutAll(): EmptyResult<AuthError> =
        authCall({ Unit }) { api.logoutAll(emptyMap()) }

    override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> =
        authCall({ it?.toUser() }) { api.updateMe(UpdateMeRequestDto(displayName)) }

    override suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        deviceId: String,
    ): Result<AuthGrant, AuthError> =
        authCall({ it?.toGrant() }) {
            api.changePassword(ChangePasswordRequestDto(currentPassword, newPassword, deviceId))
        }

    override suspend fun deleteAccount(password: String): EmptyResult<AuthError> =
        authCall({ Unit }) { api.deleteMe(DeleteAccountRequestDto(password)) }

    override suspend fun registerDevice(
        deviceId: String,
        channel: PushChannel,
        token: String,
        appVersion: String,
    ): EmptyResult<AuthError> =
        authCall({ Unit }) {
            api.registerDevice(
                deviceId,
                DeviceRequestDto(channel.wireName, token, appVersion)
            )
        }
}
