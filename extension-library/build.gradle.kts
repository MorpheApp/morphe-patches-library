import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar

plugins {
    alias(libs.plugins.android.library)
    signing
    alias(libs.plugins.maven.publish)
}

// Maven Central coordinates. Older versions are on GitHub Packages as app.morphe:morphe-extensions-library.
group = "io.github.morpheapp"
base.archivesName = "morphe-extensions-library"

android {
    namespace = "app.morphe.extension.library"
    compileSdk = 36

    defaultConfig {
        minSdk = 23
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    compileOnly(libs.annotation)
    testImplementation(libs.junit)
}

// Publishes io.github.morpheapp:morphe-extensions-library to Maven Central. The credentials are read from the
// mavenCentralUsername and mavenCentralPassword Gradle properties (ORG_GRADLE_PROJECT_<name> in CI).
mavenPublishing {
    configure(
        AndroidSingleVariantLibrary(
            javadocJar = JavadocJar.Javadoc(),
            sourcesJar = SourcesJar.Sources(),
            variant = "release",
        )
    )
    coordinates("io.github.morpheapp", "morphe-extensions-library", project.version.toString())
    publishToMavenCentral(automaticRelease = true)
    // Only releases have the signing key, so local builds publish unsigned.
    if (providers.gradleProperty("mavenCentralUsername").isPresent) {
        signAllPublications()
    }

    // Applies to all publications.
    pom {
        name = "Morphe Extensions Library"
        description = "Common extension utilities for Morphe patch bundles"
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

// The release component is created after the project is evaluated.
afterEvaluate {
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
                from(components["release"])
                groupId = "app.morphe"
                artifactId = "morphe-extensions-library"
            }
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
