package dev.kevin.android.ssh

import dev.kevin.android.model.HelperStatusesFile
import dev.kevin.android.model.HelperSummariesFile
import dev.kevin.android.model.ProjectedPageResponse
import dev.kevin.android.model.ProjectedSinceResponse
import dev.kevin.android.model.ProjectedTailResponse
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.model.WatermarkRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class InventorySnapshot(
    val summaries: HelperSummariesFile? = null,
    val statuses: HelperStatusesFile? = null,
)

data class UnreadDeltaEvent(
    val revision: Int,
    val markAllReadAt: Long,
    val watermarks: Map<String, WatermarkRow>,
)

/**
 * RFC 6455 WebSocket client for Kevin's Mac `kevind` daemon (`/v1/ws`),
 * tunneled over localhost via [UnixSocketBridge].
 */
class KevindClient(
    private val scope: CoroutineScope,
    private val localPort: Int,
) : Closeable {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        // Bounded RFC 6455 ping/pong cadence detects half-open blackholes in <= 8s instead of 20s+
        .pingInterval(8, TimeUnit.SECONDS)
        .build()

    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val reconnectAttempt = AtomicInteger(0)

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var closed = false
    private var reconnectJob: Job? = null

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _inventory = MutableStateFlow(InventorySnapshot())
    val inventory: StateFlow<InventorySnapshot> = _inventory

    private val _unread = MutableStateFlow(UnreadDeltaEvent(0, 0L, emptyMap()))
    val unread: StateFlow<UnreadDeltaEvent> = _unread

    private val _chatUpdates = MutableSharedFlow<ProjectedSinceResponse>(extraBufferCapacity = 64)
    val chatUpdates: SharedFlow<ProjectedSinceResponse> = _chatUpdates

    private val _swarmUpdates = MutableSharedFlow<SwarmRoomSnapshot>(extraBufferCapacity = 32)
    val swarmUpdates: SharedFlow<SwarmRoomSnapshot> = _swarmUpdates

    fun start() {
        closed = false
        connectOnce()
    }

    /**
     * Immediately attempts to reconnect if currently disconnected (cancelling any backoff delay).
     */
    fun reconnectNow() {
        if (closed || _connected.value) return
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt.set(0)
        connectOnce()
    }

    /**
     * Tears down a potentially half-open/zombie WebSocket after app resume or RPC timeout
     * and opens a fresh connection immediately.
     */
    fun forceReconnect() {
        if (closed) return
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt.set(0)
        _connected.value = false
        val oldWs = webSocket
        webSocket = null
        val err = IllegalStateException("kevind WebSocket reset for reconnect")
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
        runCatching { oldWs?.cancel() }
        connectOnce()
    }

    private fun connectOnce() {
        if (closed) return
        val req = Request.Builder()
            .url("ws://127.0.0.1:$localPort/v1/ws")
            .build()

        webSocket = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt.set(0)
                _connected.value = true
                scope.launch(Dispatchers.IO) {
                    runCatching { subscribeInventory() }
                    runCatching { subscribeUnread() }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleFrame(text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleDisconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handleDisconnect()
            }
        })
    }

    private fun handleDisconnect() {
        _connected.value = false
        val err = IllegalStateException("kevind WebSocket disconnected")
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
        if (!closed && reconnectJob?.isActive != true) {
            val attempt = reconnectAttempt.getAndIncrement()
            val baseMs = when {
                attempt <= 0 -> 400L
                attempt == 1 -> 1_000L
                attempt == 2 -> 2_000L
                else -> 3_500L
            }
            val jitterMs = (Math.random() * baseMs * 0.25).toLong()
            reconnectJob = scope.launch(Dispatchers.IO) {
                delay(baseMs + jitterMs)
                if (isActive && !closed) {
                    connectOnce()
                }
            }
        }
    }

    private fun handleFrame(text: String) {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val id = root["id"]?.jsonPrimitive?.content
        if (id != null) {
            val deferred = pending.remove(id) ?: return
            val ok = root["ok"]?.jsonPrimitive?.booleanOrNull ?: false
            if (ok) {
                deferred.complete(root["data"] ?: JsonObject(emptyMap()))
            } else {
                val msg = root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content ?: "kevind RPC error"
                deferred.completeExceptionally(IllegalStateException(msg))
            }
            return
        }

        // Push event
        val ch = root["ch"]?.jsonPrimitive?.content.orEmpty()
        val ev = root["ev"]?.jsonPrimitive?.content.orEmpty()
        val data = root["data"] ?: return

        when {
            ch == "inventory" && ev == "inventory.delta" -> applyInventoryPayload(data)
            ch == "unread" && ev == "unread.delta" -> applyUnreadPush(data)
            ch == "chat" && ev == "chat.rows" -> {
                runCatching { json.decodeFromJsonElement<ProjectedSinceResponse>(data) }
                    .onSuccess { _chatUpdates.tryEmit(it) }
            }
            ch == "swarm" && ev == "swarm.delta" -> {
                runCatching { json.decodeFromJsonElement<SwarmRoomSnapshot>(data) }
                    .onSuccess { _swarmUpdates.tryEmit(it) }
            }
        }
    }

    suspend fun rpc(ch: String, op: String, data: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 10_000): JsonElement {
        val ws = webSocket ?: error("kevind not connected")
        val id = "ka-${nextId.getAndIncrement()}"
        val deferred = CompletableDeferred<JsonElement>()
        pending[id] = deferred

        val payload = buildJsonObject {
            put("id", id)
            put("ch", ch)
            put("op", op)
            put("data", data)
        }
        val sent = ws.send(payload.toString())
        if (!sent) {
            pending.remove(id)
            error("Failed to send kevind frame")
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (t: Throwable) {
            pending.remove(id)
            throw t
        }
    }

    suspend fun subscribeInventory(): InventorySnapshot {
        val data = rpc("inventory", "subscribe")
        applyInventoryPayload(data)
        return _inventory.value
    }

    suspend fun subscribeUnread(): UnreadDeltaEvent {
        val data = rpc("unread", "subscribe")
        applyUnreadSnapshot(data)
        return _unread.value
    }

    suspend fun markRead(agentId: String, atMs: Long = System.currentTimeMillis()) {
        val data = rpc(
            "unread",
            "set",
            buildJsonObject {
                put("op", "markRead")
                put("agentId", agentId)
                put("unread", false)
                put("at", atMs)
            },
        )
        applyUnreadSnapshot(data)
    }

    suspend fun markUnread(agentId: String, atMs: Long = System.currentTimeMillis()) {
        val data = rpc(
            "unread",
            "set",
            buildJsonObject {
                put("op", "markUnread")
                put("agentId", agentId)
                put("unread", true)
                put("at", atMs)
            },
        )
        applyUnreadSnapshot(data)
    }

    suspend fun markAllRead(atMs: Long = System.currentTimeMillis()) {
        val data = rpc("unread", "markAll", buildJsonObject { put("at", atMs) })
        applyUnreadSnapshot(data)
    }

    suspend fun subscribeChat(path: String, limit: Int = 60, timeoutMs: Long = 10_000L): ProjectedTailResponse {
        val data = rpc(
            "chat",
            "subscribe",
            buildJsonObject {
                put("path", path)
                put("limit", limit)
            },
            timeoutMs = timeoutMs,
        )
        return json.decodeFromJsonElement(data)
    }

    suspend fun unsubscribeChat(path: String) {
        runCatching {
            rpc("chat", "unsubscribe", buildJsonObject { put("path", path) })
        }
    }

    suspend fun pageChat(path: String, before: Int, limit: Int = 50): ProjectedPageResponse {
        val data = rpc(
            "chat",
            "page",
            buildJsonObject {
                put("path", path)
                put("before", before)
                put("limit", limit)
            },
        )
        return json.decodeFromJsonElement(data)
    }

    suspend fun fetchBlobBase64(path: String, offset: Long, length: Int): String? {
        val data = rpc(
            "chat",
            "blob",
            buildJsonObject {
                put("path", path)
                put("offset", offset)
                put("length", length)
            },
        )
        return data.jsonObject["data"]?.jsonPrimitive?.content
    }

    suspend fun subscribeSwarm(brainDir: String, afterRev: Int = 0): SwarmRoomSnapshot {
        val data = rpc(
            "swarm",
            "subscribe",
            buildJsonObject {
                put("brain", brainDir)
                if (afterRev > 0) put("afterRev", afterRev)
            },
        )
        return json.decodeFromJsonElement(data)
    }

    suspend fun unsubscribeSwarm(brainDir: String) {
        runCatching {
            rpc("swarm", "unsubscribe", buildJsonObject { put("brain", brainDir) })
        }
    }

    private fun applyInventoryPayload(data: JsonElement) {
        val obj = runCatching { data.jsonObject }.getOrNull() ?: return
        val summaries = obj["summaries"]?.takeUnless { it is JsonPrimitive }?.let {
            runCatching { json.decodeFromJsonElement<HelperSummariesFile>(it) }.getOrNull()
        }
        val statuses = obj["statuses"]?.takeUnless { it is JsonPrimitive }?.let {
            runCatching { json.decodeFromJsonElement<HelperStatusesFile>(it) }.getOrNull()
        }
        _inventory.value = InventorySnapshot(
            summaries = summaries ?: _inventory.value.summaries,
            statuses = statuses ?: _inventory.value.statuses,
        )
    }

    private fun applyUnreadSnapshot(data: JsonElement) {
        val obj = runCatching { data.jsonObject }.getOrNull() ?: return
        val rev = obj["revision"]?.jsonPrimitive?.content?.toIntOrNull() ?: _unread.value.revision
        val markAll = obj["markAllReadAt"]?.jsonPrimitive?.longOrNull ?: _unread.value.markAllReadAt
        val merged = _unread.value.watermarks.toMutableMap()
        obj["watermarks"]?.jsonObject?.forEach { (k, v) ->
            runCatching { json.decodeFromJsonElement<WatermarkRow>(v) }
                .onSuccess { row -> merged[k] = row }
        }
        _unread.value = UnreadDeltaEvent(rev, markAll, merged)
    }

    private fun applyUnreadPush(data: JsonElement) {
        val obj = runCatching { data.jsonObject }.getOrNull() ?: return
        val rev = obj["revision"]?.jsonPrimitive?.content?.toIntOrNull() ?: _unread.value.revision
        val markAll = obj["markAllReadAt"]?.jsonPrimitive?.longOrNull ?: _unread.value.markAllReadAt
        val merged = _unread.value.watermarks.toMutableMap()
        obj["changed"]?.jsonArray?.forEach { elem ->
            runCatching { json.decodeFromJsonElement<WatermarkRow>(elem) }
                .onSuccess { row ->
                    if (row.agentId.isNotEmpty()) merged[row.agentId] = row
                }
        }
        _unread.value = UnreadDeltaEvent(rev, markAll, merged)
    }

    override fun close() {
        closed = true
        reconnectJob?.cancel()
        runCatching { webSocket?.close(1000, "closed") }
        webSocket = null
        _connected.value = false
        httpClient.connectionPool.evictAll()
        httpClient.dispatcher.executorService.shutdown()
    }
}
