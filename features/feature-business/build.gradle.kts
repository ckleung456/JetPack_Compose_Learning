plugins {
    alias(libs.plugins.myapp.android.feature)
}

android {
    namespace = "com.example.feature.business"
}

dependencies {
    implementation(project(":feature-business-api"))
    implementation(project(":core:auth"))
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.kotlinx.immutable)
    implementation(libs.androidx.datastore.preferences)
}
