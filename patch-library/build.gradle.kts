import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import com.vanniktech.maven.publish.SourcesJar
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    signing
    alias(libs.plugins.maven.publish)
}

// Maven Central coordinates. Older versions are on GitHub Packages as app.morphe:morphe-patches-library.
group = "io.github.morpheapp"
base.archivesName = "morphe-patches-library"

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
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

// Publishes io.github.morpheapp:morphe-patches-library to Maven Central. The credentials are read from the
// mavenCentralUsername and mavenCentralPassword Gradle properties (ORG_GRADLE_PROJECT_<name> in CI).
mavenPublishing {
    configure(KotlinJvm(javadocJar = JavadocJar.Empty(), sourcesJar = SourcesJar.Sources()))
    coordinates("io.github.morpheapp", "morphe-patches-library", project.version.toString())
    publishToMavenCentral(automaticRelease = true)
    // Only releases have the signing key, so local builds publish unsigned.
    if (providers.gradleProperty("mavenCentralUsername").isPresent) {
        signAllPublications()
    }

    // Applies to all publications.
    pom {
        name = "Morphe Patches Library"
        description = "Common patch utilities for Morphe patch bundles"
        url = "https://morphe.software"

        licenses {
            license {
                name = "GNU General Public License v3.0"
                url = "https://www.gnu.org/licenses/gpl-3.0.en.html"
            }
        }
        developers {
            developer {
                id = "Morphe"
                name = "Morphe"
                email = "contact@morphe.software"
            }
        }
        scm {
            connection = "scm:git:git://github.com/MorpheApp/morphe-patches-library.git"
            developerConnection = "scm:git:git@github.com:MorpheApp/morphe-patches-library.git"
            url = "https://github.com/MorpheApp/morphe-patches-library"
        }
    }
}

publishing {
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

    publications {
        // Kept under the old group so existing projects keep resolving new versions from GitHub Packages.
        create<MavenPublication>("gitHubPackages") {
            from(components["java"])
            groupId = "app.morphe"
            artifactId = "morphe-patches-library"
        }
    }
}

// Maven Central only gets the io.github.morpheapp publication, GitHub Packages only the app.morphe one.
tasks.withType<PublishToMavenRepository>().configureEach {
    onlyIf {
        (repository.name == "GitHubPackages") == (publication.groupId == "app.morphe")
    }
}

signing {
    useGpgCmd()
}

// Both publications share the same artifacts, so their signing tasks write the same signature files.
tasks.withType<AbstractPublishToMaven>().configureEach {
    dependsOn(tasks.withType<Sign>())
}
