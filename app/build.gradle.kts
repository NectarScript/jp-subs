plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jpsubs.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jpsubs.app"
        minSdk = 29          // Android 10+: needed for capturing other apps' audio
        targetSdk = 34
        versionCode = 4
        versionName = "2.2"
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild { cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release") } }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the standard debug key so the APK installs directly on your phone.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Models are copied out of the APK with openFd(), which needs them stored uncompressed.
    androidResources { noCompress += listOf("bin") }
    // Unpack native libraries on install so the engine can pick the best CPU variant from that folder.
    packaging { jniLibs { useLegacyPackaging = true } }

    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
