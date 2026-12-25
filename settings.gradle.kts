pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // Huawei Mobile Services (HMS Push Kit) for Huawei phones without Google Play services.
        maven("https://developer.huawei.com/repo/") {
            content { includeGroupByRegex("com\\.huawei.*") }
        }
        // Honor Push, pulled in by JPush's Honor vendor plugin.
        maven("https://developer.hihonor.com/repo") {
            content { includeGroupByRegex("com\\.hihonor.*") }
        }
    }
}

rootProject.name = "My Application"
include(":app")
include(":feature-country")
project(":feature-country").projectDir = file("features/feature-country")
include(":feature-doordash")
project(":feature-doordash").projectDir = file("features/feature-doordash")
include(":feature-business")
project(":feature-business").projectDir = file("features/feature-business")
include(":core:location")
include(":core:presentation")
include(":core:domain")
include(":core:shared-lib")
include(":core:network")
include(":feature-assistant")
project(":feature-assistant").projectDir = file("features/feature-assistant")
include(":feature-country-api")
project(":feature-country-api").projectDir = file("features/feature-country-api")
include(":feature-doordash-api")
project(":feature-doordash-api").projectDir = file("features/feature-doordash-api")
include(":feature-business-api")
project(":feature-business-api").projectDir = file("features/feature-business-api")
include(":feature-video")
project(":feature-video").projectDir = file("features/feature-video")
include(":feature-video-api")
project(":feature-video-api").projectDir = file("features/feature-video-api")
include(":core:push")
include(":feature-chat")
project(":feature-chat").projectDir = file("features/feature-chat")
include(":feature-chat-api")
project(":feature-chat-api").projectDir = file("features/feature-chat-api")
include(":core:auth")
include(":feature-auth")
project(":feature-auth").projectDir = file("features/feature-auth")
include(":feature-auth-api")
project(":feature-auth-api").projectDir = file("features/feature-auth-api")
include(":feature-settings")
project(":feature-settings").projectDir = file("features/feature-settings")
include(":feature-settings-api")
project(":feature-settings-api").projectDir = file("features/feature-settings-api")
