package dev.kevin.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dev.kevin.android.model.HostProfile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class HostStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val prefs: SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrElse {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getOrCreateClientId(): String {
        val existing = prefs.getString(KEY_CLIENT_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "android-" + UUID.randomUUID().toString().lowercase().take(16)
        prefs.edit().putString(KEY_CLIENT_ID, created).apply()
        return created
    }

    fun loadHosts(): List<HostProfile> {
        val raw = prefs.getString(KEY_HOSTS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<HostProfile>>(raw) }.getOrDefault(emptyList())
    }

    fun saveHosts(hosts: List<HostProfile>) {
        prefs.edit().putString(KEY_HOSTS, json.encodeToString(hosts)).apply()
    }

    fun upsertHost(profile: HostProfile): List<HostProfile> {
        val current = loadHosts().toMutableList()
        val idx = current.indexOfFirst { it.id == profile.id }
        if (idx >= 0) {
            current[idx] = profile
        } else {
            current.add(profile)
        }
        saveHosts(current)
        return current
    }

    fun deleteHost(hostId: String): List<HostProfile> {
        val updated = loadHosts().filterNot { it.id == hostId }
        saveHosts(updated)
        return updated
    }

    fun getLastHostId(): String? = prefs.getString(KEY_LAST_HOST_ID, null)

    fun setLastHostId(hostId: String?) {
        prefs.edit().putString(KEY_LAST_HOST_ID, hostId).apply()
    }

    fun isBackgroundAlertsEnabled(): Boolean = prefs.getBoolean(KEY_BG_ALERTS, false)

    fun setBackgroundAlertsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BG_ALERTS, enabled).apply()
    }

    companion object {
        private const val PREFS_NAME = "kevin_android_secure_prefs"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_HOSTS = "host_profiles_v1"
        private const val KEY_LAST_HOST_ID = "last_host_id"
        private const val KEY_BG_ALERTS = "background_alerts_enabled"
    }
}
