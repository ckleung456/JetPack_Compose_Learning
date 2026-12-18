plugins {
    alias(libs.plugins.myapp.android.feature)
    alias(libs.plugins.myapp.android.room)
}

android {
    namespace = "com.example.feature.chat"
}

secrets {
    // CHAT_RELAY_WS_URL falls back to the placeholder here when local.properties doesn't set it.
    defaultPropertiesFileName = "local.defaults.properties"
}

dependencies {
    implementation(project(":feature-chat-api"))
    implementation(project(":core:push"))

    implementation(libs.kotlinx.immutable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.okhttp3)

    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.okhttp3.mockwebserver)
    // An in-memory database of just the chat tables for repository tests.
    kspTest(libs.androidx.room.compiler)
}
