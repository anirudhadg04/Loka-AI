plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun readEnvOrProperty(envFile: File, key: String): String {
    val fromEnvFile = if (envFile.exists()) {
        envFile.readLines()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter("=")
            ?.trim()
            .orEmpty()
    } else ""
    return fromEnvFile.ifEmpty { System.getenv(key).orEmpty() }
}

val envFile = rootProject.file(".env")
val sarvamApiKey: String = readEnvOrProperty(envFile, "SARVAM_API_KEY")
val sarvamBackupApiKey: String = readEnvOrProperty(envFile, "SARVAM_BACKUP_API_KEY")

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
        buildConfigField("String", "SARVAM_BACKUP_API_KEY", "\"$sarvamBackupApiKey\"")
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
