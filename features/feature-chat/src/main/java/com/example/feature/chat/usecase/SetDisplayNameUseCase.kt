package com.example.feature.chat.usecase

import com.example.feature.chat.module.local.ChatProfileRepository
import javax.inject.Inject

/** Saves the name others see; returns false when it is blank or too long. */
class SetDisplayNameUseCase @Inject constructor(private val profiles: ChatProfileRepository) {
    suspend operator fun invoke(name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > ChatProfileRepository.MAX_NAME_LENGTH) return false
        profiles.setDisplayName(clean)
        return true
    }
}
