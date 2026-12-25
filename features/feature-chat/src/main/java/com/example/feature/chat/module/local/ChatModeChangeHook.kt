package com.example.feature.chat.module.local

import com.example.auth.mode.AppMode
import com.example.auth.mode.ModeChangeHook
import javax.inject.Inject

/**
 * On a switch between the server and no server: the two use different identities (the account vs. this install's
 * id) and different rooms, so start chat empty, as after a sign out.
 */
class ChatModeChangeHook @Inject constructor(
    private val signOut: ChatSignOutHook,
) : ModeChangeHook {
    override suspend fun onModeChanged(from: AppMode, to: AppMode) = signOut.onSignedOut()
}
