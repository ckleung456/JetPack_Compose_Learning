plugins {
    alias(libs.plugins.myapp.android.feature)
}

android {
    namespace = "com.example.feature.assistant"
}

dependencies {
    implementation(libs.kotlinx.immutable)

    // Feature contracts (routes, typed requests, queries); never the feature implementations.
    implementation(project(":feature-country-api"))
    implementation(project(":feature-doordash-api"))
    implementation(project(":feature-business-api"))
    implementation(project(":feature-video-api"))
    implementation(project(":feature-settings-api"))
    implementation(project(":feature-auth-api"))

    // AppFunctions: exposes the assistant's functions to system agents (Android 16+)
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)
}
