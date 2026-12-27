package com.example.feature.auth.module.network

import com.example.auth.network.isInsecureConnection
import com.example.auth.model.AuthError
import com.example.auth.model.AuthField
import com.example.auth.model.AuthGrant
import com.example.auth.model.AuthUser
import com.example.domain.Result
import com.example.feature.auth.model.network.ErrorEnvelopeDto
import com.example.feature.auth.model.network.TokenBundleDto
import com.example.feature.auth.model.network.UserDto
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException

fun UserDto.toUser(): AuthUser? {
    return AuthUser(
        id = id ?: return null,
        email = email.orEmpty(),
        displayName = displayName ?: return null
    )
}

fun TokenBundleDto.toGrant(): AuthGrant? {
    return AuthGrant(
        user = user?.toUser() ?: return null,
        accessToken = accessToken ?: return null,
        accessExpiresAt = accessExpiresAt ?: return null,
        refreshToken = refreshToken ?: return null,
        refreshExpiresAt = refreshExpiresAt ?: return null,
        yelpApiKey = yelp?.apiKey?.takeIf { it.isNotBlank() },
    )
}

private val gson = Gson()
private val MALFORMED = AuthError.Server(code = "malformed_response", message = null)

internal suspend fun <T, R> authCall(
    map: (T?) -> R?,
    call: suspend () -> Response<T>
): Result<R, AuthError> = try {
    val response = call()
    if (response.isSuccessful) {
        map(response.body())?.let { Result.Success(it) } ?: Result.Error(MALFORMED)
    } else {
        Result.Error(response.toAuthError())
    }
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    // A failed pin or certificate check is an IOException too, but not "offline": it won't fix itself.
    Result.Error(if (e.isInsecureConnection()) AuthError.InsecureConnection else AuthError.Network)
} catch (e: RuntimeException) {
    Result.Error(AuthError.Server(code = "client_error", message = e.message))
}

internal fun Response<*>.toAuthError(): AuthError {
    val error = runCatching {
        gson.fromJson(
            errorBody()?.string(),
            ErrorEnvelopeDto::class.java
        )?.error
    }.getOrNull()
    val code = error?.code.orEmpty()
    return when {
        code() == 429 -> AuthError.RateLimited(
            retryAfterSeconds = headers()["Retry-After"]?.toLongOrNull() ?: 60
        )

        code == "invalid_credentials" -> AuthError.InvalidCredentials
        code == "wrong_password" -> AuthError.WrongPassword
        code == "email_taken" -> AuthError.EmailTaken
        // A register replay (same Idempotency-Key) whose password doesn't match the account the first attempt made:
        // for the user, that email already has an account.
        code == "idempotency_key_reused" -> AuthError.EmailTaken
        code == "request_in_progress" -> AuthError.RequestInProgress
        code == "invalid_email" -> AuthError.Validation(AuthField.EMAIL)
        code == "invalid_display_name" -> AuthError.Validation(AuthField.DISPLAY_NAME)
        code() == 401 -> AuthError.SessionExpired // invalid/revoked token, refresh token reused or expired
        else -> AuthError.Server(code = code.ifEmpty { "http_${code()}" }, message = error?.message)
    }
}
