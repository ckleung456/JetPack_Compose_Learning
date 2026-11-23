plugins {
    alias(libs.plugins.myapp.android.feature)
}

android {
    namespace = "com.example.feature.video"
}

dependencies {
    implementation(project(":feature-video-api"))
    implementation(libs.kotlinx.immutable)

    // Playback: ExoPlayer + HLS, a disk cache (datasource + database) and Compose surfaces
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.database)
    implementation(libs.androidx.media3.ui.compose)

    // Feed paging
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)

    // Settings (autoplay, playback engine)
    implementation(libs.androidx.datastore.preferences)

    // Thumbnails
    implementation(libs.coil.compose)
    implementation(libs.coil.network)

    testImplementation(libs.androidx.paging.testing)
}
