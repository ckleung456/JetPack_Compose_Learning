import com.example.myapplication.buildlogic.JPUSH_ROBOLECTRIC_JVM_ARGS
import com.example.myapplication.buildlogic.jpushManifestPlaceholders
import java.util.Properties

plugins {
    alias(libs.plugins.myapp.android.application)
    alias(libs.plugins.myapp.android.compose)
    alias(libs.plugins.myapp.android.hilt)
    alias(libs.plugins.myapp.android.room)
}

/** Optional push credentials from local.properties; blank when not set, which turns that push channel off. */
val pushKeys = listOf(
    "FIREBASE_APPLICATION_ID", "FIREBASE_API_KEY", "FIREBASE_PROJECT_ID", "FIREBASE_SENDER_ID", "HMS_APP_ID", "JPUSH_APPKEY",
)

val localProperties = Properties().apply {
    // Through providers, so the configuration cache notices edits to the file.
    providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.orNull
        ?.let { load(it.reader()) }
}
fun localProperty(key: String): String = localProperties.getProperty(key)?.trim().orEmpty()

android {
    namespace = "com.example.myapplication"

    defaultConfig {
        applicationId = "com.example.myapplication"
        versionCode = 1
        versionName = "1.0"

        //noinspection WrongGradleMethod
        pushKeys.forEach { key -> buildConfigField("String", key, "\"${localProperty(key)}\"") }
        manifestPlaceholders["HMS_APP_ID"] = localProperty("HMS_APP_ID")
        // JPush and the Xiaomi/OPPO/vivo/Honor/Meizu push keys, entered exactly as their consoles show them.
        manifestPlaceholders += jpushManifestPlaceholders(::localProperty)
    }

    // Push credentials for PushConfig.
    buildFeatures.buildConfig = true

    // Lets MigrationTestHelper read the exported schemas.
    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")
}

ksp {
    // Exported schemas give Room a history to write and test Migrations against.
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Robolectric loads JPush's receivers from the merged manifest; see JPUSH_ROBOLECTRIC_JVM_ARGS.
tasks.withType<Test>().configureEach { jvmArgs(JPUSH_ROBOLECTRIC_JVM_ARGS) }

dependencies {
    implementation(project(":core:location"))
    implementation(project(":core:presentation"))
    implementation(project(":feature-country"))
    implementation(project(":feature-doordash"))
    implementation(project(":feature-business"))
    implementation(project(":feature-assistant"))
    implementation(project(":feature-country-api"))
    implementation(project(":feature-doordash-api"))
    implementation(project(":feature-business-api"))
    implementation(project(":feature-video"))
    implementation(project(":feature-video-api"))
    implementation(project(":feature-chat"))
    implementation(project(":feature-chat-api"))
    implementation(project(":core:push"))
    implementation(project(":core:shared-lib"))
    implementation(project(":core:auth"))
    implementation(project(":feature-auth"))
    implementation(project(":feature-auth-api"))
    implementation(project(":feature-settings"))
    implementation(project(":feature-settings-api"))

    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    // Runs Hilt-injected workers (chat's background retries); see MyApplication.workManagerConfiguration.
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // nav 3
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.navigation3.runtime)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)

    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.room.testing)
}
