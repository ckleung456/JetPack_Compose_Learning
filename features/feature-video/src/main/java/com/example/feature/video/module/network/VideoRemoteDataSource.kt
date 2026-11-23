package com.example.feature.video.module.network

import com.example.feature.video.model.network.VideoPageDto

/** The remote feed API. Swap [FakeVideoRemoteDataSource] for a Retrofit-backed implementation to go live. */
interface VideoRemoteDataSource {
    /** Up to [limit] videos starting at [offset]. Throws on a network or server error. */
    suspend fun getVideos(offset: Int, limit: Int): VideoPageDto
}
