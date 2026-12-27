package com.example.myapplication.buildlogic

import org.gradle.api.Project
import java.util.Properties

/**
 * local.properties keys that are real credentials for development only. The secrets plugin would copy every key into
 * every feature's BuildConfig, for every build type, and anything in a release BuildConfig can be read out of the APK.
 * So feature modules leave these out (see AndroidFeatureConventionPlugin), the module that needs one sets it for its
 * debug build itself ([localSecret]), and release builds fail if one comes back ([nonEmptySecrets]).
 *
 * YELP_API_TOKEN: the Business tab's fallback when the server sends no Yelp key with the session.
 */
val DEBUG_ONLY_SECRETS = listOf("YELP_API_TOKEN")

/**
 * A Gradle property (-PKEY=…, e.g. from CI), else local.properties, else "". Read through providers (config cache).
 * Surrounding quotes are dropped ([unquote]), as the secrets plugin's users write `KEY="value"` too.
 */
fun Project.localSecret(key: String): String {
    providers.gradleProperty(key).orNull?.let(::unquote)?.takeIf { it.isNotEmpty() }?.let { return it }
    val text = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.orNull
        ?: return ""
    return unquote(Properties().apply { load(text.reader()) }.getProperty(key).orEmpty())
}

/**
 * A properties value without the double quotes around it, if it has them. The secrets plugin pastes values into
 * BuildConfig as they are, so `KEY="abc"` worked there; [buildConfigString] escapes quotes, which would make them part
 * of the value.
 */
fun unquote(value: String): String {
    val trimmed = value.trim()
    return if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
        trimmed.substring(1, trimmed.length - 1).trim()
    } else {
        trimmed
    }
}

/** [value] as the Java string literal a buildConfigField of type String takes. */
fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/**
 * Which of [DEBUG_ONLY_SECRETS] have a non-empty value among [fields] (BuildConfig field name to its Java literal).
 * Only names are returned, so a failing build never prints the secret.
 */
fun nonEmptySecrets(fields: Map<String, String>): List<String> =
    DEBUG_ONLY_SECRETS.filter { key ->
        val literal = fields[key]?.trim() ?: return@filter false
        literal.removeSurrounding("\"").isNotEmpty() && literal != "null"
    }
