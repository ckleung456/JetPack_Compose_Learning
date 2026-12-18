package com.example.myapplication.buildlogic

/**
 * Manifest placeholders read by the JPush SDK and its vendor plugins in `:core:push`: the JPush AppKey and each phone
 * brand's own push keys (Xiaomi, OPPO, vivo, Honor, Meizu). Every module whose manifest merges `:core:push` must give
 * each of them a value, even a blank one; the app fills them from local.properties.
 */
val JPUSH_MANIFEST_KEYS: List<String> = listOf(
    "JPUSH_APPKEY",
    "XIAOMI_APPID", "XIAOMI_APPKEY",
    "OPPO_APPKEY", "OPPO_APPID", "OPPO_APPSECRET",
    "VIVO_APPKEY", "VIVO_APPID",
    "HONOR_APPID",
    "MEIZU_APPKEY", "MEIZU_APPID",
)

/** JPush's statistics channel name when local.properties doesn't set JPUSH_CHANNEL. */
const val JPUSH_DEFAULT_CHANNEL = "developer-default"

/**
 * Placeholder values for [JPUSH_MANIFEST_KEYS] plus JPUSH_CHANNEL. [value] supplies each one (e.g. from
 * local.properties); blank leaves that channel off.
 */
fun jpushManifestPlaceholders(value: (String) -> String = { "" }): Map<String, String> =
    JPUSH_MANIFEST_KEYS.associateWith(value) + ("JPUSH_CHANNEL" to value("JPUSH_CHANNEL").ifEmpty { JPUSH_DEFAULT_CHANNEL })

/**
 * JVM arguments for unit tests in modules whose merged manifest includes `:core:push`. Robolectric loads every
 * manifest receiver, and JPush's classes ship without the stack-map frames the desktop JVM verifier needs (they are
 * built with `-dontpreverify`; Android doesn't need them). Turning off verification of non-JDK classes lets them load.
 */
val JPUSH_ROBOLECTRIC_JVM_ARGS: List<String> = listOf("-XX:+UnlockDiagnosticVMOptions", "-XX:-BytecodeVerificationRemote")
