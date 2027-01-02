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
        versionCode = 12
        versionName = "2.2"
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
    // Local streaming speech recognition for incremental subtitle updates.
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
