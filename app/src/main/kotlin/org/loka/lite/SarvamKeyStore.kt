package org.loka.lite

import android.content.Context

/**
 * Resolves Sarvam API keys from user-entered SharedPreferences first,
 * falling back to compile-time BuildConfig values when unset.
 */
object SarvamKeyStore {
    private const val PREFS_NAME = "loka_preferences"
    private const val KEY_PRIMARY = "user_sarvam_api_key"
    private const val KEY_BACKUP = "user_sarvam_backup_api_key"

    fun getApiKey(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val userKey = prefs.getString(KEY_PRIMARY, null)?.trim().orEmpty()
        return userKey.ifEmpty { BuildConfig.SARVAM_API_KEY.trim() }
    }

    fun getBackupApiKey(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val userKey = prefs.getString(KEY_BACKUP, null)?.trim().orEmpty()
        return userKey.ifEmpty { BuildConfig.SARVAM_BACKUP_API_KEY.trim() }
    }

    fun hasUserKey(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_PRIMARY, null).isNullOrBlank()
    }

    fun saveKeys(context: Context, primaryKey: String, backupKey: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_PRIMARY, primaryKey.trim())
            .putString(KEY_BACKUP, backupKey.trim())
            .apply()
    }

    fun clearKeys(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_PRIMARY)
            .remove(KEY_BACKUP)
            .apply()
    }
}
