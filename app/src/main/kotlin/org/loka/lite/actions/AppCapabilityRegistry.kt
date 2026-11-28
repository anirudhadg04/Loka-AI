package org.loka.lite.actions

import android.content.Intent
import android.net.Uri
import java.util.Locale

/** Explicit, allowlisted app-level actions. Add adapters only for app-supported public links/intents. */
object AppCapabilityRegistry {
    fun createSearchIntent(appQuery: String, searchQuery: String): Intent? {
        if (searchQuery.isBlank()) return null
        return when (normalize(appQuery)) {
            "playstore", "googleplay", "googleplaystore" -> {
                val uri = Uri.parse("https://play.google.com/store/search")
                    .buildUpon()
                    .appendQueryParameter("q", searchQuery.trim())
                    .appendQueryParameter("c", "apps")
                    .build()
                Intent(Intent.ACTION_VIEW, uri).setPackage(PLAY_STORE_PACKAGE)
            }
            else -> null
        }
    }

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .filter(Char::isLetterOrDigit)

    private const val PLAY_STORE_PACKAGE = "com.android.vending"
}
