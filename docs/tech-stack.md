# Tech stack and requirements

[← Back to README](../README.md)

## Requirements

- Android Studio with AGP 9.4 support
- JDK 17+ to run Gradle (the code targets Java 17)
- Android SDK platform 37 (compileSdk 37); minSdk 24, targetSdk 36
- Node.js 22.13+, only to run the relay server

## Libraries

| Area | Library | Version |
| --- | --- | --- |
| Language | Kotlin | 2.4.21 |
| Build | Android Gradle Plugin / Gradle / KSP | 9.4.0 / 9.9.2 / 2.3.14 |
| Assistant | Jetpack AppFunctions | 1.0.0 |
| UI | Jetpack Compose (BOM) + Material 3 | 2025.12.01 |
| Navigation | Navigation 3 | 1.0.0 |
| DI | Hilt | 2.60.1 |
| Persistence | Room / DataStore Preferences | 2.7.2 / 1.2.1 |
| Biometrics | AndroidX Biometric (fingerprint sign-in) | 1.1.0 |
| Video | Media3 (ExoPlayer, HLS, datasource, database, ui-compose) | 1.11.1 |
| Paging | Paging 3 (runtime, compose, testing) | 3.5.3 |
| Networking | Retrofit / OkHttp (incl. WebSocket, certificate pinning; okhttp-tls in tests) | 3.0.0 / 4.12.0 |
| Background work | WorkManager / AndroidX Hilt Work (pending join/leave retries) | 2.10.1 / 1.3.0 |
| Push | Firebase Cloud Messaging (BOM) / HMS Push Kit / JPush (+ Xiaomi, OPPO, vivo, Honor, Meizu plugins) | 34.0.0 / 6.12.0.300 / 6.3.1 |
| Images | Coil | 3.4.0 |
| Async | Kotlin Coroutines (+ Play Services) | 1.11.0 |
| Location | Play Services Location | 21.4.0 |
| Serialization | Kotlinx Serialization | 1.9.0 |
| Relay server | Node.js (built-in `node:sqlite`) + TypeScript, Fastify, `ws`, optional `pg` / `ioredis` / `jose`, `firebase-admin`, vitest | Node 22.13+ |
| Testing | JUnit 4, kotlinx-coroutines-test, Turbine | 4.13.2 / 1.11.0 / 1.2.0 |
| UI testing | Robolectric, Compose UI Test, Espresso | 4.16 / BOM / 3.7.0 |
