plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.livesub.app"
    compileSdk = 35

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        val apiUrl = providers.gradleProperty("LIVESUB_API_URL")
            .orElse("https://livesub-translation.kavishkaakalanka274.workers.dev").get()
        buildConfigField("String", "LIVESUB_API_URL", "\"$apiUrl\"")
        applicationId = "com.livesub.app"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("LIVESUB_VERSION_CODE").orElse("12").get().toInt()
        versionName = providers.gradleProperty("LIVESUB_VERSION_NAME").orElse("2.2").get()
    }

    signingConfigs {
        create("ciDebug") {
            storeFile = rootProject.file(".ci/livesub-debug.keystore")
            storePassword = "livesub-ci"
            keyAlias = "livesub"
            keyPassword = "livesub-ci"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("ciDebug")
        }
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
    implementation("androidx.core:core-ktx:1.15.0")
    // Local streaming speech recognition for incremental subtitle updates.
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
