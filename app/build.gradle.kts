// GitHub Actions sets an absent secret to an EMPTY STRING rather than leaving it
// unset, so a plain `?:` fallback never fires and the build signs with "" as the
// password. Blank has to count as absent.
fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * Version comes from the environment so CI can stamp builds, with sane defaults
 * for a local `./gradlew assembleDebug`.
 *
 *  - Release workflow passes the tag, e.g. VERSION_NAME=1.2.0
 *  - Dev workflow passes something like 1.0-dev.57+ab12cd3
 *  - VERSION_CODE must increase monotonically or Android refuses the update,
 *    so CI passes the run number.
 */
val versionNameFromEnv: String = env("VERSION_NAME") ?: "1.0-local"
val versionCodeFromEnv: Int = env("VERSION_CODE")?.toIntOrNull() ?: 1

android {
    namespace = "dev.hrutvik.devtile"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.hrutvik.devtile"
        minSdk = 24
        targetSdk = 35
        versionCode = versionCodeFromEnv
        versionName = versionNameFromEnv
    }

    signingConfigs {
        create("shared") {
            // A committed key, so every build — yours, CI's, this year's and next
            // year's — carries the same signature. That matters more than usual
            // here: a signature change forces an uninstall, and uninstalling
            // drops the WRITE_SECURE_SETTINGS grant and every saved network.
            //
            // CI overrides it with secrets when they exist; see .github/workflows.
            val envStore = env("KEYSTORE_FILE")
            storeFile = file(envStore ?: "../keystore/devtile.jks")
            storePassword = env("KEYSTORE_PASSWORD") ?: "devtile"
            keyAlias = env("KEY_ALIAS") ?: "devtile"
            keyPassword = env("KEY_PASSWORD") ?: "devtile"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
        debug {
            // Same key as release, so a debug build installs over a release one
            // without an uninstall. Different applicationId would defeat that.
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
