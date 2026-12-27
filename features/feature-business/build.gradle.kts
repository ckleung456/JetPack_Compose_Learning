import com.example.myapplication.buildlogic.buildConfigString
import com.example.myapplication.buildlogic.localSecret

plugins {
    alias(libs.plugins.myapp.android.feature)
}

android {
    namespace = "com.example.feature.business"

    // The Yelp key for when the server sends none with the session: debug builds only (the app's staging build uses
    // this module's debug variant). Release builds carry none, so no key can be read out of a release APK.
    buildTypes {
        debug { buildConfigField("String", "YELP_API_TOKEN", buildConfigString(localSecret("YELP_API_TOKEN"))) }
        release { buildConfigField("String", "YELP_API_TOKEN", "\"\"") }
    }
}

dependencies {
    implementation(project(":feature-business-api"))
    implementation(project(":core:auth"))
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.kotlinx.immutable)
    implementation(libs.androidx.datastore.preferences)
}
