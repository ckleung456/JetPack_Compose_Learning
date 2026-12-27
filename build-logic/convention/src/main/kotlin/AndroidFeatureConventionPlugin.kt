import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.example.myapplication.buildlogic.DEBUG_ONLY_SECRETS
import com.example.myapplication.buildlogic.addDependency
import com.example.myapplication.buildlogic.applyPlugin
import com.example.myapplication.buildlogic.nonEmptySecrets
import com.google.android.libraries.mapsplatform.secrets_gradle_plugin.SecretsPluginExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.project

/**
 * A feature module: Android library + Compose + Hilt + Navigation 3 routes (kotlinx.serialization) +
 * settings from local.properties exposed as BuildConfig fields (except [DEBUG_ONLY_SECRETS]), plus the core modules
 * and test libraries every feature uses. Features may depend only on :core modules (enforced by `myapp.module.rules`).
 */
class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) { configure() }
    }

    private fun Project.configure() {
        applyPlugin("myapp-android-library")
        applyPlugin("myapp-android-compose")
        applyPlugin("myapp-android-hilt")
        applyPlugin("jetbrains-kotlin-serialization")
        applyPlugin("google-secrets-gradle")

        extensions.configure<LibraryExtension> {
            buildFeatures.buildConfig = true
        }

        // Credentials meant for debug builds stay out of every BuildConfig; the module that needs one sets it for debug.
        extensions.configure<SecretsPluginExtension> {
            ignoreList.addAll(DEBUG_ONLY_SECRETS)
        }
        checkReleaseHasNoDebugSecrets()

        dependencies.apply {
            add("implementation", project(":core:presentation"))
            add("implementation", project(":core:network")) // also exposes :core:domain and Retrofit via api
            add("implementation", project(":core:shared-lib"))
        }

        listOf(
            "androidx-core-ktx",
            "androidx-lifecycle-runtime-compose",
            "androidx-compose-ui",
            "androidx-compose-material3",
            "androidx-compose-material-icons",
            "androidx-navigation3-runtime",
            "androidx-hilt-lifecycle-viewmodel-compose",
            "kotlinx-serialization-core",
            "okhttp3-logging",
        ).forEach { addDependency("implementation", it) }

        listOf(
            "kotlinx-coroutines-test",
            "turbine",
            "robolectric",
            "androidx-junit",
            "androidx-compose-ui-test-junit4",
        ).forEach { addDependency("testImplementation", it) }

        addDependency("androidTestImplementation", "androidx-compose-ui-test-junit4")
    }

    /**
     * Fails a release build whose BuildConfig carries one of [DEBUG_ONLY_SECRETS] with a value: anything in a release
     * BuildConfig can be read out of the APK. Only the field names are reported, never the values.
     */
    private fun Project.checkReleaseHasNoDebugSecrets() {
        extensions.configure<LibraryAndroidComponentsExtension> {
            onVariants(selector().withBuildType("release")) { variant ->
                val fields = variant.buildConfigFields ?: return@onVariants
                val leaked = fields.map { all -> nonEmptySecrets(all.mapValues { (_, field) -> field.value.toString() }) }
                val variantLabel = variant.name
                val variantName = variantLabel.replaceFirstChar { it.uppercase() }
                val modulePath = path
                val check = tasks.register("check${variantName}DebugOnlySecrets") {
                    group = "verification"
                    description = "Fails if a debug-only credential is in this variant's BuildConfig."
                    inputs.property("leaked", leaked)
                    // Only plain values in the action, so the configuration cache can store it.
                    doLast { failIfLeaked(leaked.get(), modulePath, variantLabel) }
                }
                tasks.matching { it.name == "pre${variantName}Build" }.configureEach { dependsOn(check) }
            }
        }
    }
}

/** Top level, so the task action captures no plugin or project object. */
private fun failIfLeaked(names: List<String>, modulePath: String, variant: String) {
    if (names.isEmpty()) return
    throw GradleException(
        "$modulePath: ${names.joinToString()} would ship in the $variant APK's BuildConfig. " +
            "Set it for debug builds only (see DebugOnlySecrets.kt)."
    )
}
