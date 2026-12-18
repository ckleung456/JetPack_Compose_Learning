plugins {
    alias(libs.plugins.myapp.android.library)
    alias(libs.plugins.myapp.android.hilt)
}

android {
    namespace = "com.example.push"
}

dependencies {
    api(project(":core:domain"))
    implementation(project(":core:shared-lib"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.coroutines.core)
    implementation(libs.androidx.coroutines.play.services)

    // Google: FCM (global). Initialized by hand from PushConfig, so no google-services plugin/json is required.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.play.services.base)

    // Huawei: HMS Push Kit (Huawei phones without Google Play services, incl. mainland China).
    implementation(libs.hms.push)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
