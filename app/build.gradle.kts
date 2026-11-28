plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val sarvamApiKey: String = run {
    val envFile = rootProject.file(".env")
    val fromEnvFile = if (envFile.exists()) {
        envFile.readLines()
            .map { it.trim() }
            .firstOrNull { it.startsWith("SARVAM_API_KEY=") }
            ?.substringAfter("=")
            ?.trim()
            .orEmpty()
    } else ""
    fromEnvFile.ifEmpty { System.getenv("SARVAM_API_KEY").orEmpty() }
}

android {
    namespace = "org.loka.lite"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.loka.lite"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "SARVAM_API_KEY", "\"$sarvamApiKey\"")
        buildConfigField("String", "DISTRIBUTION_POLICY", "\"PRIVATE_DEV\"")
    }

    buildFeatures {
        buildConfig = true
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
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
