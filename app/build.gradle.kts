import com.example.myapplication.buildlogic.BUILT_IN_CLEARTEXT_HOSTS
import com.example.myapplication.buildlogic.JPUSH_ROBOLECTRIC_JVM_ARGS
import com.example.myapplication.buildlogic.ServerEndpoints
import com.example.myapplication.buildlogic.cleartextHostProblems
import com.example.myapplication.buildlogic.cleartextHosts
import com.example.myapplication.buildlogic.jpushManifestPlaceholders
import com.example.myapplication.buildlogic.secureEndpointProblems
import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.myapp.android.application)
    alias(libs.plugins.myapp.android.compose)
    alias(libs.plugins.myapp.android.hilt)
    alias(libs.plugins.myapp.android.room)
}

/** Optional push credentials from local.properties; blank when not set, which turns that push channel off. */
val pushKeys = listOf(
    "FIREBASE_APPLICATION_ID",
    "FIREBASE_API_KEY",
    "FIREBASE_PROJECT_ID",
    "FIREBASE_SENDER_ID",
    "HMS_APP_ID",
    "JPUSH_APPKEY",
)

val localProperties = Properties().apply {
    // Through providers, so the configuration cache notices edits to the file.
    providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.orNull
        ?.let { load(it.reader()) }
}

fun localProperty(key: String): String = localProperties.getProperty(key)?.trim().orEmpty()

val defaultProperties = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("local.defaults.properties")).asText.orNull
        ?.let { load(it.reader()) }
}

/**
 * A Gradle property (-PKEY=… or ORG_GRADLE_PROJECT_KEY, e.g. from CI secrets), else local.properties, else the
 * committed local.defaults.properties, else [fallback].
 */
fun serverProperty(key: String, fallback: String = ""): String =
    providers.gradleProperty(key).orNull?.trim().orEmpty()
        .ifEmpty { localProperty(key) }
        .ifEmpty { defaultProperties.getProperty(key)?.trim().orEmpty() }
        .ifEmpty { fallback }

/**
 * The app's own server for each build type (see docs/features/auth.md, "TLS and certificate pinning"):
 *
 *   debug     the local server (AUTH_API_BASE_URL, CHAT_RELAY_WS_URL), plain HTTP allowed to its host if that host
 *             is on the local network; no pins
 *   staging   https/wss with pins (STAGING_*); defaults to the local server on :8443 (npm run tls:dev)
 *   release   https/wss with pins (RELEASE_*); no defaults: set them for a production build
 *
 * SERVER_ONLY: staging and release always use the server, with no first-launch question, no no-server mode and no
 * server option in Settings or the assistant (ServerConfig.serverOnly). Only debug can choose.
 *
 * Staging and release must use TLS and carry at least two pins (the live key and a spare); packaging them fails
 * otherwise. Unit tests of those variants don't need them.
 */
val serverEndpoints = mapOf(
    "debug" to ServerEndpoints(
        apiBaseUrl = serverProperty("AUTH_API_BASE_URL"),
        webSocketUrl = serverProperty("CHAT_RELAY_WS_URL"),
        pins = emptyList(),
    ),
    "staging" to ServerEndpoints(
        apiBaseUrl = serverProperty("STAGING_API_BASE_URL", "https://10.0.2.2:8443/"),
        webSocketUrl = serverProperty("STAGING_CHAT_RELAY_WS_URL", "wss://10.0.2.2:8443/ws"),
        pins = serverProperty("STAGING_SERVER_PINS").split(',').map { it.trim() }
            .filter { it.isNotEmpty() },
    ),
    "release" to ServerEndpoints(
        apiBaseUrl = serverProperty("RELEASE_API_BASE_URL"),
        webSocketUrl = serverProperty("RELEASE_CHAT_RELAY_WS_URL"),
        pins = serverProperty("RELEASE_SERVER_PINS").split(',').map { it.trim() }
            .filter { it.isNotEmpty() },
    ),
)

fun com.android.build.api.dsl.ApplicationBuildType.serverFields(endpoints: ServerEndpoints, serverOnly: Boolean) {
    buildConfigField("boolean", "SERVER_ONLY", "$serverOnly")
    buildConfigField("String", "SERVER_API_BASE_URL", "\"${endpoints.apiBaseUrl}\"")
    buildConfigField("String", "SERVER_WS_URL", "\"${endpoints.webSocketUrl}\"")
    buildConfigField("String", "SERVER_PINS", "\"${endpoints.pins.joinToString(",")}\"")
}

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
        // No cleartext anywhere (res/xml/network_security_config.xml). Debug and staging generate their own below.
        manifestPlaceholders["networkSecurityConfig"] = "@xml/network_security_config"
    }

    buildTypes {
        debug {
            serverFields(serverEndpoints.getValue("debug"), serverOnly = false)
            // Generated below: cleartext to the local machine and to the debug server's host (if it's local), only.
            manifestPlaceholders["networkSecurityConfig"] = "@xml/network_security_config_debug"
        }
        release { serverFields(serverEndpoints.getValue("release"), serverOnly = true) }
        // A debuggable build that behaves like release on the network: TLS only, pinned. Libraries have no staging
        // variant, so they use their debug one. Same application id as debug, so it replaces a debug install.
        create("staging") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
            serverFields(serverEndpoints.getValue("staging"), serverOnly = true)
            // Generated below: TLS only, and trusts the local test CA (STAGING_CA_CERT) for the staging host.
            manifestPlaceholders["networkSecurityConfig"] = "@xml/network_security_config_staging"
        }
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

/** Fails the build when a TLS build type's server isn't https/wss with at least two pins. */
abstract class CheckServerEndpoints : DefaultTask() {
    @get:Input
    abstract val variantName: Property<String>
    @get:Input
    abstract val apiBaseUrl: Property<String>
    @get:Input
    abstract val webSocketUrl: Property<String>
    @get:Input
    abstract val pins: ListProperty<String>
    @get:OutputFile
    abstract val marker: RegularFileProperty

    @TaskAction
    fun check() {
        val problems = secureEndpointProblems(
            ServerEndpoints(
                apiBaseUrl.get(),
                webSocketUrl.get(),
                pins.get()
            )
        )
        if (problems.isNotEmpty()) {
            val prefix = variantName.get().uppercase()
            throw GradleException(
                "The ${variantName.get()} build must reach the server over TLS with pinned keys. Set " +
                        "${prefix}_API_BASE_URL, ${prefix}_CHAT_RELAY_WS_URL and ${prefix}_SERVER_PINS in " +
                        "local.properties (see docs/features/auth.md):\n" + problems.joinToString("\n") { "  - $it" }
            )
        }
        marker.get().asFile.writeText("ok\n")
    }
}

/**
 * A generated network security config, `xml/<fileName>.xml`: no cleartext, except to [cleartextHosts]; and, when
 * [caCert] is set, the system CAs plus that CA for [caHost]. Fails when a cleartext host may be on the internet (see
 * cleartextHostProblems in build-logic). Pinning is on top of this, in OkHttp.
 */
abstract class NetworkSecurityConfigTask : DefaultTask() {
    @get:Input
    abstract val fileName: Property<String>
    @get:Input
    abstract val cleartextHosts: ListProperty<String>
    @get:Input
    abstract val checkedHosts: ListProperty<String>
    @get:Input
    @get:Optional
    abstract val caHost: Property<String>
    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val caCert: RegularFileProperty
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val problems = cleartextHostProblems(checkedHosts.get())
        if (problems.isNotEmpty()) {
            throw GradleException(
                "The debug build allows cleartext only to the local network. Fix AUTH_API_BASE_URL and " +
                        "CHAT_RELAY_WS_URL (see docs/configuration.md):\n" + problems.joinToString("\n") { "  - $it" }
            )
        }
        val out = outputDir.get().asFile.apply { deleteRecursively() }
        val name = fileName.get()
        val cleartext = cleartextHosts.get().takeIf { it.isNotEmpty() }?.let { hosts ->
            """
    <domain-config cleartextTrafficPermitted="true">
${hosts.joinToString("\n") { "        <domain includeSubdomains=\"false\">$it</domain>" }}
    </domain-config>"""
        }.orEmpty()
        val ca = caCert.orNull?.asFile
        val trustAnchors = if (ca == null) "" else {
            val raw = name.removePrefix("network_security_config_") + "_ca"
            File(out, "raw").mkdirs()
            ca.copyTo(File(out, "raw/$raw.pem"), overwrite = true)
            """
    <domain-config cleartextTrafficPermitted="false">
        <domain includeSubdomains="false">${caHost.get()}</domain>
        <trust-anchors>
            <certificates src="system" />
            <certificates src="@raw/$raw" />
        </trust-anchors>
    </domain-config>"""
        }
        File(out, "xml").mkdirs()
        File(out, "xml/$name.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by $path; see NetworkSecurityConfigTask in app/build.gradle.kts. -->
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />$cleartext$trustAnchors
</network-security-config>
"""
        )
    }
}

/** Debug: cleartext to the local machine, and to the debug server's host when it's on the local network. */
val debugNetworkSecurityConfig =
    tasks.register<NetworkSecurityConfigTask>("generateDebugNetworkSecurityConfig") {
        val configured = cleartextHosts(serverEndpoints.getValue("debug"))
        fileName = "network_security_config_debug"
        cleartextHosts = (BUILT_IN_CLEARTEXT_HOSTS + configured).distinct()
        checkedHosts = configured
        outputDir = layout.buildDirectory.dir("generated/res/debugNetworkSecurityConfig")
    }

/**
 * Staging: no cleartext, and for the staging host, the system CAs plus the local test CA from STAGING_CA_CERT
 * (written by `npm run tls:dev` in server/chat-relay) when it is set.
 */
val stagingNetworkSecurityConfig =
    tasks.register<NetworkSecurityConfigTask>("generateStagingNetworkSecurityConfig") {
        fileName = "network_security_config_staging"
        cleartextHosts = emptyList()
        checkedHosts = emptyList()
        caHost = URI(serverEndpoints.getValue("staging").apiBaseUrl).host.orEmpty()
        serverProperty("STAGING_CA_CERT").takeIf { it.isNotEmpty() }?.let { caCert = file(it) }
        outputDir = layout.buildDirectory.dir("generated/res/stagingNetworkSecurityConfig")
    }

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(debugNetworkSecurityConfig, NetworkSecurityConfigTask::outputDir)
    }
    onVariants(selector().withBuildType("staging")) { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(stagingNetworkSecurityConfig, NetworkSecurityConfigTask::outputDir)
    }
    onVariants { variant ->
        val endpoints = serverEndpoints[variant.buildType] ?: return@onVariants
        if (variant.buildType == "debug") return@onVariants
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val check = tasks.register<CheckServerEndpoints>("check${name}ServerEndpoints") {
            variantName = variant.name
            apiBaseUrl = endpoints.apiBaseUrl
            webSocketUrl = endpoints.webSocketUrl
            pins = endpoints.pins
            marker =
                layout.buildDirectory.file("intermediates/serverEndpoints/${variant.name}/checked")
        }
        // Packaging (assemble, bundle, install, instrumented tests) needs it; unit tests don't.
        tasks.matching { it.name == "package$name" || it.name == "package${name}Bundle" }
            .configureEach { dependsOn(check) }
    }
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
