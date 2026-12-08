plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.livesub.app"
    compileSdk = 35

    buildFeatures { buildConfig = true }\n\n    defaultConfig {\n        val apiUrl = providers.gradleProperty("LIVESUB_API_URL").orElse("").get()\n        buildConfigField("String", "LIVESUB_API_URL", "\\"$apiUrl\\"")
        applicationId = "com.livesub.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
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
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
}
