rootProject.name = "morphe-patches-library"

pluginManagement {
    repositories {
        mavenLocal()
        gradlePluginPortal()
        google()
        // Obtain baksmali/smali from source builds - https://github.com/iBotPeaches/smali
        // Remove when official smali releases come out again.
        maven { url = uri("https://jitpack.io") }
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositories {
        mavenLocal()
        mavenCentral()
        google()
        maven {
            url = uri("https://jitpack.io")
            content {
                includeGroup("com.github.MorpheApp.smali")
                includeGroup("com.github.MorpheApp")
                includeGroup("com.github.REAndroid")
            }
        }
    }
}

include(":extension-library")
include(":extensions:signature")
include(":patch-library")

// Include morphe-patcher as composite build if it exists locally
mapOf(
    "morphe-patcher" to "io.github.morpheapp:morphe-patcher",
).forEach { (libraryPath, libraryName) ->
    val libDir = file("../$libraryPath")
    if (libDir.exists()) {
        includeBuild(libDir) {
            dependencySubstitution {
                substitute(module(libraryName)).using(project(":"))
            }
        }
    }
}

