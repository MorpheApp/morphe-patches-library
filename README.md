# Morphe Patches Library

Common utilities and shared code for Morphe patch bundles.

The library is published to Maven Central as two artifacts:

- `io.github.morpheapp:morphe-patches-library`: patches and utilities for patch code, such as
  `sharedExtensionPatch`, `resourceMappingPatch` and the instruction helpers in `app.morphe.util`.
- `io.github.morpheapp:morphe-extensions-library`: Android code for extensions, such as `Logger`,
  `Utils`, `ResourceUtils` and the settings classes in `app.morphe.extension.shared`.

Versions up to 2.3.5 are only on GitHub Packages, as `app.morphe:morphe-patches-library` and
`app.morphe:morphe-extensions-library`. Downloading those needs a GitHub token.

## Usage

These steps assume a project made from the
[Morphe patches template](https://github.com/MorpheApp/morphe-patches-template),
which uses the `software.morphe.patches` Gradle plugin. The plugin adds Maven Central and JitPack
(for smali) to the project, so no GitHub token is needed.

### 1. Add the library

Add the library to `gradle/libs.versions.toml`, using the
[latest version](https://central.sonatype.com/artifact/io.github.morpheapp/morphe-patches-library).
Both artifacts are released together and share one version:

```toml
[versions]
morphe-patches-library = "2.4.0"

[libraries]
morphe-patches-library = { module = "io.github.morpheapp:morphe-patches-library", version.ref = "morphe-patches-library" }
morphe-extensions-library = { module = "io.github.morpheapp:morphe-extensions-library", version.ref = "morphe-patches-library" }
```

In `patches/build.gradle.kts`, add the patches library. The plugin bundles it into the patches
file. Morphe Patcher is not a dependency of the library: the plugin adds it to the project, and the
application that loads the patches provides it at runtime.

```kotlin
dependencies {
    implementation(libs.morphe.patches.library)
}
```

### 2. Add a "shared" extension

`sharedExtensionPatch` always adds the extension file `extensions/shared.mpe`, and its hooks call
`app.morphe.extension.shared.Utils.setContext()` in that extension. Create an extension project at
`extensions/shared` that bundles the extensions library:

```kotlin
// extensions/shared/build.gradle.kts
dependencies {
    implementation(libs.morphe.extensions.library)
}

android {
    namespace = "app.morphe.extension"
}
```

Other extensions use the extensions library with `compileOnly`, so its classes are only added to
the app once, by the shared extension:

```kotlin
// extensions/extension/build.gradle.kts
dependencies {
    compileOnly(libs.morphe.extensions.library)
}
```

### 3. Hook the application context

Create the shared extension patch for the app. Pass a hook for the activity that starts first,
usually the main activity in the app's `AndroidManifest.xml`, so the extension code has a context.
Pass extension names to also add those extensions:

```kotlin
import app.morphe.patches.all.misc.extension.activityOnCreateExtensionHook
import app.morphe.patches.all.misc.extension.sharedExtensionPatch

val sharedExtensionPatch = sharedExtensionPatch(
    "extension", // Also adds extensions/extension.mpe.
    activityOnCreateExtensionHook("/MainActivity;"),
)
```

Patches that call extension code depend on it:

```kotlin
val examplePatch = patch(
    name = "Example Patch",
    description = "Example patch to start with.",
) {
    compatibleWith(COMPATIBILITY_EXAMPLE)

    dependsOn(sharedExtensionPatch)

    execute {
        // ...
    }
}
```

Extension code can then use the shared classes:

```java
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public final class ExamplePatch {
    public static boolean showAds() {
        try {
            Logger.printDebug(() -> "Hiding ads in " + Utils.getContext().getPackageName());
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "showAds failure", ex);
            return true;
        }
    }
}
```

### Local development

To test library changes in a patches project, check out this repository next to the patches
project and include it as a composite build in the patches project's `settings.gradle.kts`.
Gradle then uses the local library in place of the published one:

```kotlin
file("../morphe-patches-library").let { libDir ->
    if (libDir.exists()) {
        includeBuild(libDir) {
            dependencySubstitution {
                substitute(module("io.github.morpheapp:morphe-patches-library")).using(project(":patch-library"))
                substitute(module("io.github.morpheapp:morphe-extensions-library")).using(project(":extension-library"))
            }
        }
    }
}
```
