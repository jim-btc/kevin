package dev.kevin.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dev.kevin.android.coordinator.KevEndpointConfig
import dev.kevin.android.model.HostProfile
import dev.kevin.android.ssh.FastEdgePeer
import dev.kevin.android.ssh.NoiseIK
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64
import java.util.UUID

@Serializable
private data class StoredFastEdgePeer(
    val port: Int,
    val serverPublicKeyBase64: String,
)

@Serializable
data class PromptSnippet(
    val id: String,
    val title: String,
    val body: String,
    val category: String = "General",
)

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

    fun isRemoteLogsEnabled(): Boolean = prefs.getBoolean(KEY_REMOTE_LOGS, false)

    fun setRemoteLogsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMOTE_LOGS, enabled).apply()
    }

    fun isShowSwimlanesEnabled(): Boolean = prefs.getBoolean(KEY_SHOW_SWIMLANES, true)

    fun setShowSwimlanesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_SWIMLANES, enabled).apply()
    }

    fun getOrCreateFastEdgeDeviceKeyPair(): NoiseIK.KeyPair {
        val existingB64 = prefs.getString(KEY_FAST_EDGE_DEVICE_PRIV, null)
        if (!existingB64.isNullOrBlank()) {
            val loaded = runCatching {
                val raw = Base64.getDecoder().decode(existingB64.trim())
                if (raw.size == 32) NoiseIK.KeyPair.fromPrivateKey(raw) else null
            }.getOrNull()
            if (loaded != null) return loaded
        }
        val generated = NoiseIK.KeyPair.generate()
        val encoded = Base64.getEncoder().encodeToString(generated.privateKey)
        prefs.edit().putString(KEY_FAST_EDGE_DEVICE_PRIV, encoded).apply()
        return generated
    }

    fun getFastEdgePeer(hostId: String): FastEdgePeer? {
        val key = hostId.trim()
        if (key.isEmpty()) return null
        val stored = loadAllFastEdgePeers()[key] ?: return null
        return FastEdgePeer(stored.port, stored.serverPublicKeyBase64)
            .takeIf { it.serverPublicKeyBytesOrNull() != null }
    }

    fun saveFastEdgePeer(hostId: String, peer: FastEdgePeer) {
        val key = hostId.trim()
        if (key.isEmpty() || peer.serverPublicKeyBytesOrNull() == null) return
        val updated = loadAllFastEdgePeers().toMutableMap()
        updated[key] = StoredFastEdgePeer(peer.port, peer.serverPublicKeyBase64)
        prefs.edit().putString(KEY_FAST_EDGE_PEERS, json.encodeToString(updated)).apply()
    }

    fun clearFastEdgePeer(hostId: String) {
        val key = hostId.trim()
        if (key.isEmpty()) return
        val current = loadAllFastEdgePeers()
        if (!current.containsKey(key)) return
        val updated = current.toMutableMap().apply { remove(key) }
        prefs.edit().putString(KEY_FAST_EDGE_PEERS, json.encodeToString(updated)).apply()
    }

    private fun loadAllFastEdgePeers(): Map<String, StoredFastEdgePeer> {
        val raw = prefs.getString(KEY_FAST_EDGE_PEERS, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, StoredFastEdgePeer>>(raw) }.getOrDefault(emptyMap())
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

    fun loadSnippets(): List<PromptSnippet> {
        val raw = prefs.getString(KEY_PROMPT_SNIPPETS, null) ?: return DEFAULT_SNIPPETS
        return runCatching { json.decodeFromString<List<PromptSnippet>>(raw) }.getOrDefault(DEFAULT_SNIPPETS)
    }

    fun saveSnippets(snippets: List<PromptSnippet>) {
        prefs.edit().putString(KEY_PROMPT_SNIPPETS, json.encodeToString(snippets)).apply()
    }

    fun upsertSnippet(snippet: PromptSnippet): List<PromptSnippet> {
        val current = loadSnippets().toMutableList()
        val idx = current.indexOfFirst { it.id == snippet.id }
        if (idx >= 0) {
            current[idx] = snippet
        } else {
            current.add(snippet)
        }
        saveSnippets(current)
        return current
    }

    fun deleteSnippet(snippetId: String): List<PromptSnippet> {
        val updated = loadSnippets().filterNot { it.id == snippetId }
        saveSnippets(updated)
        return updated
    }

    fun loadKevConfig(): KevEndpointConfig {
        val raw = prefs.getString(KEY_KEV_CONFIG, null) ?: return KevEndpointConfig()
        return runCatching { json.decodeFromString<KevEndpointConfig>(raw) }.getOrDefault(KevEndpointConfig())
    }

    fun saveKevConfig(config: KevEndpointConfig) {
        prefs.edit().putString(KEY_KEV_CONFIG, json.encodeToString(config)).apply()
    }

    fun isAgyWrapperPrompted(hostId: String): Boolean {
        val id = hostId.trim()
        if (id.isEmpty()) return true
        val raw = prefs.getString(KEY_AGY_WRAPPER_PROMPTED_HOSTS, null) ?: return false
        val set = runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet())
        return id in set
    }

    fun markAgyWrapperPrompted(hostId: String) {
        val id = hostId.trim()
        if (id.isEmpty()) return
        val raw = prefs.getString(KEY_AGY_WRAPPER_PROMPTED_HOSTS, null)
        val current = raw?.let { runCatching { json.decodeFromString<Set<String>>(it) }.getOrDefault(emptySet()) }
            ?: emptySet()
        prefs.edit().putString(KEY_AGY_WRAPPER_PROMPTED_HOSTS, json.encodeToString(current + id)).apply()
    }

    /**
     * Persisted set of host IDs whose connection errors have been acknowledged/dismissed by the user
     * until that host connects cleanly, is manually retried, edited, or deleted
     * (ported from upstream `STRML/kevin` commit `92206e3`).
     */
    fun loadAcknowledgedErrorHostIds(): Set<String> {
        val raw = prefs.getString(KEY_ACKNOWLEDGED_ERROR_HOST_IDS, null) ?: return emptySet()
        return runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet())
    }

    fun acknowledgeHostError(hostId: String): Set<String> {
        val updated = applyAcknowledgeHostError(loadAcknowledgedErrorHostIds(), hostId)
        prefs.edit().putString(KEY_ACKNOWLEDGED_ERROR_HOST_IDS, json.encodeToString(updated)).apply()
        return updated
    }

    fun clearAcknowledgedHostError(hostId: String): Set<String> {
        val current = loadAcknowledgedErrorHostIds()
        val updated = applyClearAcknowledgedHostError(current, hostId)
        if (updated != current) {
            prefs.edit().putString(KEY_ACKNOWLEDGED_ERROR_HOST_IDS, json.encodeToString(updated)).apply()
        }
        return updated
    }

    companion object {
        private const val PREFS_NAME = "kevin_android_secure_prefs"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_HOSTS = "host_profiles_v1"
        private const val KEY_LAST_HOST_ID = "last_host_id"
        private const val KEY_BG_ALERTS = "background_alerts_enabled"
        private const val KEY_REMOTE_LOGS = "remote_logs_enabled_v1"
        private const val KEY_FAST_EDGE_DEVICE_PRIV = "fast_edge_device_priv_v1"
        private const val KEY_FAST_EDGE_PEERS = "fast_edge_peers_v1"
        private const val KEY_HOST_KEY_FINGERPRINTS = "host_key_fingerprints_v1"
        private const val KEY_PINNED_SURFACE_IDS = "pinned_surface_ids_v1"
        private const val KEY_CUSTOM_TITLES = "custom_titles_v1"
        private const val KEY_PROMPT_SNIPPETS = "prompt_snippets_v1"
        private const val KEY_KEV_CONFIG = "kev_endpoint_config_v1"
        private const val KEY_SHOW_SWIMLANES = "show_swimlanes_v1"
        private const val KEY_AGY_WRAPPER_PROMPTED_HOSTS = "agy_wrapper_prompted_hosts_v1"
        private const val KEY_ACKNOWLEDGED_ERROR_HOST_IDS = "acknowledged_error_host_ids_v1"

        val DEFAULT_SNIPPETS: List<PromptSnippet> = listOf(
            PromptSnippet(
                id = "default-run-tests",
                title = "Run tests & fix",
                body = "Run the test suite, inspect any failures, and fix them cleanly.",
                category = "Testing",
            ),
            PromptSnippet(
                id = "default-review-diff",
                title = "Review diff",
                body = "Review the current git diff for bugs, edge cases, and unnecessary changes, then summarize.",
                category = "Review",
            ),
            PromptSnippet(
                id = "default-explain-changes",
                title = "Explain changes",
                body = "Give me a concise summary of what changed, why, and what still needs verification.",
                category = "Review",
            ),
            PromptSnippet(
                id = "default-check-edge-cases",
                title = "Check edge cases",
                body = "Audit the changes for race conditions, null/empty states, and error handling gaps.",
                category = "Review",
            ),
            PromptSnippet(
                id = "default-commit-cleanly",
                title = "Commit cleanly",
                body = "Check git status and diff, make sure no secrets or temporary files are staged, and prepare a clean commit.",
                category = "Git",
            ),
        )

        fun hostKeyId(host: String, port: Int): String = "${host.trim().lowercase()}:$port"

        private fun normalizeHostKeyId(hostKeyId: String): String = hostKeyId.trim().lowercase()

        fun applyAcknowledgeHostError(current: Set<String>, hostId: String): Set<String> {
            val id = hostId.trim()
            return if (id.isEmpty()) current else current + id
        }

        fun applyClearAcknowledgedHostError(current: Set<String>, hostId: String): Set<String> {
            val id = hostId.trim()
            return if (id.isEmpty() || id !in current) current else current - id
        }

        fun shouldShowHostErrorBanner(hostId: String?, acknowledgedHostIds: Set<String>): Boolean {
            val id = hostId?.trim().orEmpty()
            return id.isEmpty() || id !in acknowledgedHostIds
        }
    }
}
