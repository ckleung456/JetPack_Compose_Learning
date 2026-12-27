package com.example.feature.auth.model.domain

sealed interface ChangePassword {
    data class Input(val currentPassword: String, val newPassword: String)
    data class Output(val reEnrollBiometric: Boolean)
}