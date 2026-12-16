import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Launcher logo is stored base64-encoded in the repo (ci/ic_launcher_logo.png.b64)
// and materialized into res/drawable-nodpi at configuration time, same trick
// as the debug keystore, so the binary never needs a separate upload path.
val launcherLogo = file("src/main/res/drawable-nodpi/ic_launcher_logo.png")
if (!launcherLogo.exists()) {
    launcherLogo.parentFile.mkdirs()
    val encodedLogo = rootProject.file("ci/ic_launcher_logo.png.b64").readText()
    launcherLogo.writeBytes(Base64.getMimeDecoder().decode(encodedLogo))
}

val keystorePropertiesFile = rootProject.file("signing/keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.ridedistance.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ridedistance.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"

        vectorDrawables.useSupportLibrary = true
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Fixed, public debug keystore (password "android", like every Android
        // debug key) so CI-built debug APKs always share one signature and
        // install over each other. Without this, each CI runner generates a
        // fresh debug key and every update fails with a signature conflict.
        // NEVER use this for release builds.
        getByName("debug") {
            // Keystore is stored base64-encoded in the repo (ci/debug.p12.b64)
            // and materialized here so every machine/CI runner signs debug
            // builds with the exact same key.
            val debugKeystore = rootProject.file("ci/debug.p12")
            if (!debugKeystore.exists()) {
                val encoded = rootProject.file("ci/debug.p12.b64").readText()
                debugKeystore.writeBytes(Base64.getMimeDecoder().decode(encoded))
            }
            storeFile = debugKeystore
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "PKCS12"
        }
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Minify/shrink like release and ship only arm64 native libs so the
            // CI debug APK stays small (~15 MB instead of ~60 MB universal).
            // Same ProGuard rules as release, which already builds this way.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            ndk {
                abiFilters += "arm64-v8a"
            }
            applicationIdSuffix = ""
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // BuildConfig.VERSION_NAME drives the in-app update check.
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/*.kotlin_module"
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Unbundled ML Kit text recognition: the OCR model is downloaded
    // by Google Play, so the APK stays small. Used on-device only, to
    // read the ride-distance bubble inDrive draws on its map canvas
    // (it is not present in the accessibility text tree).
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
    // ModuleInstall API (proactive OCR model download); already a
    // transitive dependency of ML Kit, declared for the direct use.
    implementation("com.google.android.gms:play-services-base:18.5.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")


    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
