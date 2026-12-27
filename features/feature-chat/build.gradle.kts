import com.example.myapplication.buildlogic.JPUSH_ROBOLECTRIC_JVM_ARGS
import com.example.myapplication.buildlogic.jpushManifestPlaceholders

plugins {
    alias(libs.plugins.myapp.android.feature)
    alias(libs.plugins.myapp.android.room)
}

android {
    namespace = "com.example.feature.chat"

    // Blank JPush keys, so the unit-test manifest (which merges :core:push) builds; the app sets the real ones.
    defaultConfig.manifestPlaceholders += jpushManifestPlaceholders()
}

secrets {
    // CHAT_RELAY_WS_URL falls back to the placeholder here when local.properties doesn't set it.
    defaultPropertiesFileName = "local.defaults.properties"
}

// Robolectric loads JPush's receivers from the merged manifest; see JPUSH_ROBOLECTRIC_JVM_ARGS.
tasks.withType<Test>().configureEach { jvmArgs(JPUSH_ROBOLECTRIC_JVM_ARGS) }

dependencies {
    implementation(project(":feature-chat-api"))
    implementation(project(":core:push"))
    implementation(project(":core:auth"))

    implementation(libs.kotlinx.immutable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.okhttp3)
    // Background retries of joins and leaves: REST calls from a WorkManager job.
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.okhttp3.mockwebserver)
    testImplementation(libs.okhttp3.tls)
    testImplementation(libs.androidx.work.testing)
    // An in-memory database of just the chat tables for repository tests.
    kspTest(libs.androidx.room.compiler)
}
