package org.loka.lite.web

import java.io.File

/** Runtime configuration. Every value is optional so the container starts with no .env file at all. */
data class ServerConfig(
    val host: String,
    val port: Int,
    val dataDir: File,
    val apkFile: File?,
    val sarvamApiKey: String,
    val sarvamBackupApiKey: String
) {
    val sarvamConfigured: Boolean get() = sarvamApiKey.isNotBlank() || sarvamBackupApiKey.isNotBlank()

    companion object {
        private val PLACEHOLDER_KEYS = setOf(
            "", "your_sarvam_api_key_here", "your_key_here", "changeme", "placeholder"
        )

        fun fromEnvironment(env: Map<String, String> = System.getenv()): ServerConfig {
            fun value(name: String) = env[name]?.trim().orEmpty()
            fun secret(name: String) = value(name).takeUnless { it.lowercase() in PLACEHOLDER_KEYS }.orEmpty()

            val port = value("PORT").toIntOrNull()?.takeIf { it in 1..65535 } ?: 3000
            val apk = value("APK_PATH").ifEmpty { "releases/loka-ai-v1.0.apk" }
            return ServerConfig(
                host = value("HOST").ifEmpty { "0.0.0.0" },
                port = port,
                dataDir = File(value("DATA_DIR").ifEmpty { "data" }),
                apkFile = File(apk).takeIf { it.isFile },
                sarvamApiKey = secret("SARVAM_API_KEY"),
                sarvamBackupApiKey = secret("SARVAM_BACKUP_API_KEY")
            )
        }
    }
}
