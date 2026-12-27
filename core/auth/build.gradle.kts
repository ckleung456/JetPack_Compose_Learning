plugins {
    alias(libs.plugins.myapp.android.library)
    alias(libs.plugins.myapp.android.hilt)
    alias(libs.plugins.jetbrains.kotlin.serialization)
}

android {
    namespace = "com.example.auth"
}

dependencies {
    api(project(":core:domain"))
    // OkHttp interceptors/authenticator and Retrofit types appear in this module's API.
    api(project(":core:network"))
    implementation(project(":core:shared-lib"))

    api(libs.okhttp3)
    implementation(libs.androidx.coroutines.core)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.biometric)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.okhttp3.mockwebserver)
    testImplementation(libs.okhttp3.tls)
}
