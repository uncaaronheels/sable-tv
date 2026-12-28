package com.aaron.nasmoviestv.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Secrets (NAS passwords, Xtream passwords, M3U URLs, TMDB key, Real-Debrid tokens, recorder tokens) in
 * EncryptedSharedPreferences (AES-256 GCM, key in the Android Keystore). The Keychain equivalent of the iOS app.
 */
class SecureStore(context: Context) {
    private val prefs: SharedPreferences by lazy {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context, "nasmovies_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    // A transient Keystore error must never delete all IPTV, NAS and debrid credentials.
    fun get(key: String): String? = try { prefs.getString(key, null) } catch (e: Exception) {
        Log.w("SecureStore", "Secure preferences are unavailable", e)
        null
    }
    fun set(key: String, value: String?) {
        try { prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
        catch (e: Exception) { throw IllegalStateException("Secure settings are unavailable. Restart the device and try again.", e) }
    }

    companion object {
        fun smbPassword(sourceId: String) = "smb-$sourceId"
        fun playlist(id: String) = "playlist-$id"
        fun guideUrl(id: String) = "guide-$id"
        const val TMDB_KEY = "tmdb-key"
        const val REAL_DEBRID = "real-debrid"
    }
}
