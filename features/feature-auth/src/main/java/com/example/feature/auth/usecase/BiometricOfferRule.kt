package com.example.feature.auth.usecase

import com.example.auth.biometric.BiometricCredentialStore
import kotlinx.coroutines.flow.first
import javax.inject.Inject

class BiometricOfferRule @Inject constructor(
    private val store: BiometricCredentialStore,
) {
    suspend fun shouldOffer(email: String): Boolean =
        store.isDeviceCapable() && store.enrolledEmail.first() != email && !store.declined.first()
}
