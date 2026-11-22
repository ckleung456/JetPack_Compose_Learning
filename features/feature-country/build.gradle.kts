plugins {
    alias(libs.plugins.myapp.android.feature)
    alias(libs.plugins.kotlin.parcelize)
}

android {
    namespace = "com.example.feature.country"
}

dependencies {
    implementation(project(":feature-country-api"))
    implementation(libs.kotlinx.immutable)
}
