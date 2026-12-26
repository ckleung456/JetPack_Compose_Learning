package com.example.presentation.biometric

import android.annotation.SuppressLint
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher

enum class BiometricPromptResult { SUCCEEDED, CANCELLED, FAILED }

data class BiometricPromptText(val title: String, val subtitle: String?, val cancel: String)

/**
 * Shows the system fingerprint/face prompt for [cipher] and reports how it ended. Platform plumbing only: the
 * ViewModel decides when to ask (by sending an event) and what to do with the result. The prompt needs a
 * [FragmentActivity]; anywhere else it reports [BiometricPromptResult.FAILED].
 */
@SuppressLint("ContextCastToActivity")
@Composable
fun rememberBiometricPrompt(onResult: (BiometricPromptResult) -> Unit): (Cipher, BiometricPromptText) -> Unit {
    val activity = LocalContext.current as? FragmentActivity
    val callback =
        rememberUpdatedState(onResult).let { state -> { r: BiometricPromptResult -> state.value(r) } }
    return { cipher, text ->
        if (activity == null) {
            callback(BiometricPromptResult.FAILED)
        } else {
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                        callback(BiometricPromptResult.SUCCEEDED)

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                        callback(
                            when (errorCode) {
                                BiometricPrompt.ERROR_USER_CANCELED,
                                BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                                BiometricPrompt.ERROR_CANCELED -> BiometricPromptResult.CANCELLED

                                else -> BiometricPromptResult.FAILED
                            }
                        )
                    // A non-matching finger: the prompt stays open and lets the user try again.
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(text.title)
                .apply { text.subtitle?.let(::setSubtitle) }
                .setNegativeButtonText(text.cancel)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }
    }
}
