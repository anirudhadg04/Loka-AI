plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val geminiApiKey: String = run {
    val envFile = rootProject.file(".env")
    val fromEnvFile = if (envFile.exists()) {
        envFile.readLines()
            .map { it.trim() }
            .firstOrNull { it.startsWith("GEMINI_API_KEY=") }
            ?.substringAfter("=")
            ?.trim()
            .orEmpty()
    } else ""
    fromEnvFile.ifEmpty { System.getenv("GEMINI_API_KEY").orEmpty() }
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
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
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
