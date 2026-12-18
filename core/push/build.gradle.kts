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
    // Reads the JSON extras of JPush notifications.
    implementation(libs.kotlinx.serialization.json)

    // Google: FCM (global). Initialized by hand from PushConfig, so no google-services plugin/json is required.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.play.services.base)

    // Huawei: HMS Push Kit (Huawei phones without Google Play services, incl. mainland China).
    implementation(libs.hms.push)

    // JPush with vendor channels: Xiaomi, OPPO, vivo, Honor and Meizu phones in mainland China, which have neither
    // Google Play services nor HMS. jcore is pinned because jpush asks for it with an open range.
    implementation(libs.jpush)
    implementation(libs.jpush.jcore)
    implementation(libs.jpush.plugin.xiaomi)
    implementation(libs.jpush.plugin.oppo)
    implementation(libs.jpush.plugin.vivo)
    implementation(libs.jpush.plugin.honor)
    implementation(libs.jpush.plugin.meizu)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
