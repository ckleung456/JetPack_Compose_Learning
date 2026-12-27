import com.example.myapplication.buildlogic.JPUSH_ROBOLECTRIC_JVM_ARGS
import com.example.myapplication.buildlogic.jpushManifestPlaceholders

plugins {
    alias(libs.plugins.myapp.android.feature)
}

android {
    namespace = "com.example.feature.auth"

    // Blank JPush keys, so the unit-test manifest (which merges :core:push) builds; the app sets the real ones.
    defaultConfig.manifestPlaceholders += jpushManifestPlaceholders()
}

secrets {
    // AUTH_API_BASE_URL falls back to the emulator default here when local.properties doesn't set it.
    defaultPropertiesFileName = "local.defaults.properties"
}

// Robolectric loads JPush's receivers from the merged manifest; see JPUSH_ROBOLECTRIC_JVM_ARGS.
tasks.withType<Test>().configureEach { jvmArgs(JPUSH_ROBOLECTRIC_JVM_ARGS) }

dependencies {
    implementation(project(":feature-auth-api"))
    implementation(project(":core:auth"))
    implementation(project(":core:push"))

    implementation(libs.okhttp3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.okhttp3.mockwebserver)
    testImplementation(libs.okhttp3.tls)
    testImplementation(libs.androidx.datastore.preferences)
}
