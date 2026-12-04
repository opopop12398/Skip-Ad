pluginManagement {
    repositories {
        mavenCentral()
        maven("https://dl.google.com/dl/android/maven2") {
            name = "Google"
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://jitpack.io")
        gradlePluginPortal()
    }
}

plugins {
    // 镜像环境取不到该插件（仅用于自动下载 JDK），本机已备 JDK 21
    // id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "gkd"

include(
    ":gkd-android",
    ":gkd-a11y-fixture",
    ":gkd-aidl",
    ":gkd-app",
    ":gkd-db",
    ":gkd-hidden-api",
    ":gkd-selector",
)

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://dl.google.com/dl/android/maven2") {
            name = "Google"
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://jitpack.io")
    }
}
