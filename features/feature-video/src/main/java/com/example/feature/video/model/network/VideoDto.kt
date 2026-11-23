package com.example.feature.video.model.network

import com.example.feature.video.model.domain.Video

/** A video as the (fake) remote API returns it. */
data class VideoDto(
    val id: String,
    val title: String,
    val author: String,
    val description: String,
    val url: String,
    val thumbnailUrl: String?,
)

/**
 * One page of the feed.
 *
 * @param nextOffset where the next page starts, or `null` at the end of the feed.
 * @param total how many videos the feed has, if the API knows; lets the list show placeholders for the rest.
 */
data class VideoPageDto(
    val videos: List<VideoDto>,
    val offset: Int,
    val nextOffset: Int?,
    val total: Int?,
)

fun VideoDto.toDomain() = Video(
    id = id,
    title = title,
    author = author,
    description = description,
    videoUrl = url,
    thumbnailUrl = thumbnailUrl,
)
