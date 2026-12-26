package com.example.feature.auth.usecase

import javax.inject.Inject

class CheckLoginFormUseCase @Inject constructor() {
    operator fun invoke(email: String, password: String): Boolean =
        email.isNotBlank() && password.isNotEmpty()
}
