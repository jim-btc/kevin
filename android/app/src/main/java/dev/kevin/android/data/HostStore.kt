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

    fun getHostKeyFingerprint(hostKeyId: String): String? {
        val normalized = normalizeHostKeyId(hostKeyId)
        if (normalized.isEmpty()) return null
        return loadAllHostKeyFingerprints()[normalized]
    }

    fun saveHostKeyFingerprint(hostKeyId: String, fingerprint: String) {
        val normalized = normalizeHostKeyId(hostKeyId)
        val cleanFp = fingerprint.trim()
        if (normalized.isEmpty() || cleanFp.isEmpty()) return
        val updated = loadAllHostKeyFingerprints().toMutableMap()
        updated[normalized] = cleanFp
        prefs.edit().putString(KEY_HOST_KEY_FINGERPRINTS, json.encodeToString(updated)).apply()
    }

    fun clearHostKeyFingerprint(hostKeyId: String) {
        val normalized = normalizeHostKeyId(hostKeyId)
        if (normalized.isEmpty()) return
        val current = loadAllHostKeyFingerprints()
        if (!current.containsKey(normalized)) return
        val updated = current.toMutableMap().apply { remove(normalized) }
        prefs.edit().putString(KEY_HOST_KEY_FINGERPRINTS, json.encodeToString(updated)).apply()
    }

    fun loadAllHostKeyFingerprints(): Map<String, String> {
        val raw = prefs.getString(KEY_HOST_KEY_FINGERPRINTS, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    fun loadPinnedSurfaceIds(): Set<String> {
        val raw = prefs.getString(KEY_PINNED_SURFACE_IDS, null) ?: return emptySet()
        return runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet())
    }

    fun setPinnedSurfaceIds(ids: Set<String>) {
        prefs.edit().putString(KEY_PINNED_SURFACE_IDS, json.encodeToString(ids)).apply()
    }

    fun loadCustomTitles(): Map<String, String> {
        val raw = prefs.getString(KEY_CUSTOM_TITLES, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    fun setCustomTitles(titles: Map<String, String>) {
        prefs.edit().putString(KEY_CUSTOM_TITLES, json.encodeToString(titles)).apply()
    }

    companion object {
        private const val PREFS_NAME = "kevin_android_secure_prefs"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_HOSTS = "host_profiles_v1"
        private const val KEY_LAST_HOST_ID = "last_host_id"
        private const val KEY_BG_ALERTS = "background_alerts_enabled"
        private const val KEY_HOST_KEY_FINGERPRINTS = "host_key_fingerprints_v1"
        private const val KEY_PINNED_SURFACE_IDS = "pinned_surface_ids_v1"
        private const val KEY_CUSTOM_TITLES = "custom_titles_v1"

        fun hostKeyId(host: String, port: Int): String = "${host.trim().lowercase()}:$port"

        private fun normalizeHostKeyId(hostKeyId: String): String = hostKeyId.trim().lowercase()
    }
}
