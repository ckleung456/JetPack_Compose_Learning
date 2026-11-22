plugins {
    alias(libs.plugins.myapp.android.feature)
    alias(libs.plugins.myapp.android.room)
}

android {
    namespace = "com.example.feature.doordash"
}

dependencies {
    implementation(project(":feature-doordash-api"))
}
