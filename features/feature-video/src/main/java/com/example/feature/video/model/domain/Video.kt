package com.example.feature.video.model.domain

import androidx.compose.runtime.Immutable

@Immutable
data class Video(
    val id: String,
    val title: String,
    val author: String,
    val description: String,
    val videoUrl: String,
    val thumbnailUrl: String?,
) {
    companion object {
        private const val M3U8_SUFFIX = ".m3u8"
        private const val DELIMITER = '?'
    }

    val isHls: Boolean get() = videoUrl.substringBefore(DELIMITER).endsWith(M3U8_SUFFIX, ignoreCase = true)
}
