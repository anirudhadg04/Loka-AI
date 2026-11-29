// Standalone JVM build for the Loka AI web preview. It is intentionally separate from the
// Android build so Docker can compile it without the Android SDK.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "loka-web"
