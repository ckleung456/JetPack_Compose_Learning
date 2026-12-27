package com.example.auth.session

import com.example.auth.model.AuthError
import com.example.auth.model.AuthUser
import com.example.auth.model.SessionState
import com.example.domain.EmptyResult
import com.example.domain.Result
import kotlinx.coroutines.flow.StateFlow

/** Read-only view of the session for features (chat shows the signed-in user's id and name). */
interface SessionStateProvider {
    val state: StateFlow<SessionState>
}

/** Changes to the account that ask for its password again. Implemented by [AccountService]. */
interface AccountSecurity {
    /**
     * Changes the password. Every other device is signed out; this one keeps its session, with the new tokens. A saved
     * fingerprint credential is deleted, since it holds the old password.
     */
    suspend fun changePassword(currentPassword: String, newPassword: String): Result<AuthUser, AuthError>

    /** Deletes the account on the server, then signs out here (chat data is cleared) and deletes fingerprint sign-in. */
    suspend fun deleteAccount(password: String): EmptyResult<AuthError>
}

/** Account actions features can trigger (chat's menu: rename, sign out). Implemented by [AccountService]. */
interface AccountActions {
    suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError>

    suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError>
}
