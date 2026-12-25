plugins {
    alias(libs.plugins.myapp.android.feature)
}

android {
    namespace = "com.example.feature.settings"
}

dependencies {
    implementation(project(":feature-settings-api"))
    implementation(libs.kotlinx.immutable)
}
