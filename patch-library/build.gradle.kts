import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `maven-publish`
}

group = "app.morphe"
base.archivesName = "morphe-patches-library"

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11

    withSourcesJar()
    withJavadocJar()
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

val dexInput = configurations.create("dexInput") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    // Used by JsonGenerator.
    implementation(libs.gson)

    // Provided at runtime by the application that loads the patches, and added to patch projects
    // by the Morphe patches Gradle plugin, so it is not a dependency of the published library.
    compileOnly(libs.morphe.patcher)
    implementation(libs.smali)

    testImplementation(kotlin("test"))

    dexInput(project(":extensions:signature", configuration = "dexOutput"))
}

// Tests run outside the patcher, so they need the compile only dependencies at runtime.
configurations.testImplementation {
    extendsFrom(configurations.compileOnly.get())
}

tasks.test {
    useJUnitPlatform()
}

tasks.named<Jar>("jar") {
    dependsOn(":extensions:signature:generateDex")
    from(dexInput) {
        into("generated/extensions")
        rename("classes.dex", "signature.dex")
    }
}

publishing {
    publications {
        repositories {
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/MorpheApp/morphe-patches-library")
                credentials {
                    username = providers.gradleProperty("gpr.user").getOrElse(System.getenv("GITHUB_ACTOR"))
                    password = providers.gradleProperty("gpr.key").getOrElse(System.getenv("GITHUB_TOKEN"))
                }
            }
        }

        create<MavenPublication>("maven") {
            from(components["java"])

            groupId = "app.morphe"
            artifactId = "morphe-patches-library"
            version = project.version.toString()

            pom {
                name = "Morphe Patches Library"
                description = "Common patch utilities for Morphe patch bundles"
                url = "https://morphe.software"
                licenses {
                    license {
                        name = "GNU General Public License v3.0"
                    }
                }
                developers {
                    developer {
                        name = "MorpheApp"
                    }
                }
                scm {
                    url = "https://github.com/MorpheApp/morphe-patches-library"
                }
            }
        }
    }
}
