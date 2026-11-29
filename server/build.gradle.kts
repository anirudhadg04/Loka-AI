import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.0.21"
    application
}

// The web preview runs the Android app's own engine. These packages have no android.* imports,
// so they are compiled straight from app/src/main/kotlin instead of being copied or re-implemented.
val appSources = layout.projectDirectory.dir("../app/src/main/kotlin")
val sharedAppSources = listOf(
    "org/loka/lite/engine/**",
    "org/loka/lite/accessibility/UiAutomationModels.kt",
    "org/loka/lite/news/RestrictedNewsGateway.kt",
    "org/loka/lite/nlu/SarvamNluClient.kt",
    "org/loka/lite/nlu/UiPlannerClient.kt",
    "org/loka/lite/speech/AssistantLanguage.kt",
    "org/loka/lite/speech/AssistantReplyStrings.kt",
    "org/loka/lite/speech/SarvamSpeechClient.kt",
    "org/loka/lite/speech/SnakeGameStrings.kt",
    "org/loka/lite/speech/UiStrings.kt",
)

sourceSets {
    main {
        kotlin {
            srcDir(appSources)
            include("org/loka/lite/web/**")
            include(sharedAppSources)
        }
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Android ships org.json in the platform; on the JVM it is a regular library.
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

application {
    mainClass.set("org.loka.lite.web.LokaWebServerKt")
    applicationName = "loka-web"
}

// Reuse the Android app's launcher artwork as the page icon.
tasks.processResources {
    from(layout.projectDirectory.file("../app/src/main/assets/loka_app_icon.svg")) {
        into("static")
    }
}

tasks.test {
    useJUnit()
}
