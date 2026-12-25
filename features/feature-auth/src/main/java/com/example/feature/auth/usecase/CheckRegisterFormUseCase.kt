package com.example.feature.auth.usecase

import javax.inject.Inject

/** Whether the registration form can be sent: every field filled. */
class CheckRegisterFormUseCase @Inject constructor() {
    operator fun invoke(displayName: String, email: String, password: String): Boolean =
        displayName.isNotBlank() && email.isNotBlank() && password.isNotEmpty()
}
