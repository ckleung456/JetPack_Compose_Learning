package com.example.feature.chat.module.local

import com.example.auth.mode.AppMode
import com.example.auth.mode.AppModeProvider
import com.example.auth.model.SessionState
import com.example.auth.session.SessionStateProvider
import com.example.feature.chat.model.domain.ChatIdentity
import com.example.feature.chat.model.domain.ChatProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import javax.inject.Singleton

/** Who "I" am in chat. */
interface ChatProfileRepository {
    companion object {
        /** Same limit as the server's (LIMITS.senderNameLength). */
        const val MAX_NAME_LENGTH = 24
    }

    val identity: Flow<ChatIdentity>

    /** Emits only while the identity is complete. */
    val profile: Flow<ChatProfile>

    /** Suspends until the identity is complete. */
    suspend fun current(): ChatProfile = profile.first()
}

/**
 * The identity for the current mode: the signed-in account with the server (its id, and the name chosen at
 * registration, the same on every device), or this install's own id and name without it.
 */
@Singleton
class ModeAwareChatProfileRepository @Inject constructor(
    private val modes: AppModeProvider,
    private val sessions: SessionStateProvider,
    private val local: LocalChatProfileRepository,
) : ChatProfileRepository {

    @OptIn(ExperimentalCoroutinesApi::class)
    override val identity: Flow<ChatIdentity> = modes.mode
        .distinctUntilChanged()
        .flatMapLatest { mode ->
            when (mode) {
                AppMode.LOCAL -> local.profile.map { profile ->
                    val name = profile.displayName
                    if (name == null) {
                        ChatIdentity.NeedsName
                    } else {
                        ChatIdentity.Ready(ChatProfile(profile.userId, name), isAccount = false)
                    }
                }

                AppMode.SERVER -> sessions.state.map { session ->
                    val user = (session as? SessionState.SignedIn)?.user
                    if (user == null) {
                        ChatIdentity.Unavailable
                    } else {
                        ChatIdentity.Ready(ChatProfile(user.id, user.displayName), isAccount = true)
                    }
                }

                AppMode.UNSET -> flowOf(ChatIdentity.Unavailable)
            }
        }
        .distinctUntilChanged()

    override val profile: Flow<ChatProfile> =
        identity.mapNotNull { (it as? ChatIdentity.Ready)?.profile }.distinctUntilChanged()
}
