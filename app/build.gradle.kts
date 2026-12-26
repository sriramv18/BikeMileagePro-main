plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sriram.bikemileagepro"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sriram.bikemileagepro"
        minSdk = 26
        targetSdk = 35

        manifestPlaceholders["appLabel"] = "MotorPulse"
        versionCode = System.getenv("MOTORPULSE_CODE")?.toInt() ?: 57
        versionName = "1.1.38"
    }

    // A CI preview has a temporary certificate and cannot update the signed testing app.
    if (System.getenv("BIKE_MILEAGE_PREVIEW") == "true") {
        buildTypes.getByName("debug").apply {
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            manifestPlaceholders["appLabel"] = "MotorPulse Preview"
        }
    } else if (System.getenv("BIKE_MILEAGE_TEST_APK") == "true") {
        sourceSets.getByName("debug").manifest.srcFile("src/testing/AndroidManifest.xml")
        buildTypes.getByName("debug").apply {
            isDebuggable = false
            applicationIdSuffix = ".testing"
        }
    }

    // GitHub Actions supplies a persistent debug keystore through environment variables.
    // Local builds continue to use Android's normal local debug keystore when these are absent.
    val persistentDebugKeystore = System.getenv("ANDROID_SIGNING_KEYSTORE")
    if (!persistentDebugKeystore.isNullOrBlank()) {
        signingConfigs {
            create("persistentDebug") {
                storeFile = file(persistentDebugKeystore)
                storePassword = System.getenv("ANDROID_SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_SIGNING_KEY_PASSWORD")
            }
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("persistentDebug")
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.maplibre.gl:android-sdk:11.13.5")
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
