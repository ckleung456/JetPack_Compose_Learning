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

/** Account actions features can trigger (chat's menu: rename, sign out). Implemented by [AccountService]. */
interface AccountActions {
    suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError>

    suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError>
}
