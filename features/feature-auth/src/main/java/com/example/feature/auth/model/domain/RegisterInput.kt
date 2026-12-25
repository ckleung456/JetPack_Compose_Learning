package com.example.feature.auth.model.domain

data class RegisterInput(
    val displayName: String,
    val email: String,
    val password: String,
    val submissionKey: String? = null
)
