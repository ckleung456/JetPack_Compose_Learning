package com.example.auth.biometric

import com.example.auth.mode.AppMode
import com.example.auth.mode.ModeChangeHook
import javax.inject.Inject

/** Leaving (or entering) server mode forgets the saved password: fingerprint sign-in is set up again after a sign in. */
class BiometricModeChangeHook @Inject constructor(
    private val store: BiometricCredentialStore,
) : ModeChangeHook {
    override suspend fun onModeChanged(from: AppMode, to: AppMode) = store.clear()
}
