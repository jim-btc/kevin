package dev.kevin.android.ssh

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.CmuxWorkspaceGroup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStreamReader
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater

sealed interface CmuxConnectionStatus {
    data object Disconnected : CmuxConnectionStatus
    data object Connecting : CmuxConnectionStatus
    data class Connected(val generation: Long, val socketPath: String) : CmuxConnectionStatus
    data class Unavailable(val reason: String, val detail: String) : CmuxConnectionStatus
}

/**
 * Runs Kevin's exact `cmux_host_loop.py` over a single SSH `/bin/sh -s` exec channel
 * and speaks its NDJSON command/event protocol.
 */
class CmuxClient(
    private val scope: CoroutineScope,
    private val ssh: SshSessionManager,
    private val hostId: String,
    private val hostName: String,
    private val clientId: String,
    private val hostLoopPythonSource: String,
    private val fastEdgeHost: String? = null,
    private val fastEdgePeer: FastEdgePeer? = null,
    private val fastEdgeDeviceKeyPair: NoiseIK.KeyPair? = null,
    private val onLog: ((level: String, cat: String, msg: String, fields: Map<String, String>) -> Unit)? = null,
) : Closeable {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val writeMutex = Mutex()
    private val attachMutex = Mutex()
    private val nextCmdId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
    private val gridWaiters = ConcurrentHashMap<String, CopyOnWriteArrayList<CompletableDeferred<CmuxGrid>>>()

    @Volatile
    private var execStream: ExecStream? = null

    @Volatile
    private var fastEdgeSession: FastEdgeSession? = null

    @Volatile
    private var currentGen: Long = 0L

    @Volatile
    private var hostClockOffsetSec: Double = 0.0

    @Volatile
    private var lastInboundAtMs: Long = 0L

    private val attachments = ConcurrentHashMap<String, String>() // surfaceId -> attachmentId
    private val workspacesById = LinkedHashMap<String, JsonObject>()
    private var workspaceOrder = listOf<String>()
    private val groupsById = LinkedHashMap<String, CmuxWorkspaceGroup>()
    private var groupOrder = listOf<String>()

    private var readerJob: Job? = null
    private var pingJob: Job? = null

    private val _status = MutableStateFlow<CmuxConnectionStatus>(CmuxConnectionStatus.Disconnected)
    val status: StateFlow<CmuxConnectionStatus> = _status

    private val _usingFastEdge = MutableStateFlow(false)
    val usingFastEdge: StateFlow<Boolean> = _usingFastEdge

    private val _rawAgents = MutableStateFlow<List<AgentItem>>(emptyList())
    val rawAgents: StateFlow<List<AgentItem>> = _rawAgents

    private val _grids = MutableStateFlow<Map<String, CmuxGrid>>(emptyMap())
    val grids: StateFlow<Map<String, CmuxGrid>> = _grids

    suspend fun start() {
        close()
        _status.value = CmuxConnectionStatus.Connecting
        lastInboundAtMs = System.currentTimeMillis()

        // 1. Try 2-RTT Noise IK TCP Fast-Edge first when paired, transparently falling back to SSH
        val feHost = fastEdgeHost?.trim()?.takeIf { it.isNotEmpty() }
        val fePeer = fastEdgePeer
        val feKey = fastEdgeDeviceKeyPair
        if (feHost != null && fePeer != null && feKey != null) {
            val startedMs = System.currentTimeMillis()
            val feResult = runCatching {
                FastEdgeSession.connectAsync(
                    host = feHost,
                    peer = fePeer,
                    clientId = clientId,
                    deviceKeyPair = feKey,
                    scriptHash = programHash(hostLoopPythonSource),
                    hostLoopPythonSource = hostLoopPythonSource,
                    timeoutMs = 2_000,
                )
            }
            val fe = feResult.getOrNull()
            if (fe != null) {
                val elapsedMs = System.currentTimeMillis() - startedMs
                fastEdgeSession = fe
                _usingFastEdge.value = true
                lastInboundAtMs = System.currentTimeMillis()
                onLog?.invoke(
                    "INFO",
                    "fast-edge",
                    "Connected via 2-RTT Noise IK Fast-Edge",
                    mapOf(
                        "port" to fePeer.port.toString(),
                        "ms" to elapsedMs.toString(),
                        "streamDeflate" to fe.streamDeflateEnabled.toString(),
                        "scriptCached" to fe.scriptCached.toString(),
                    ),
                )
                readerJob = scope.launch(Dispatchers.IO) {
                    readLoopFastEdge(fe)
                }
                startPingWatchdog { runCatching { fe.close() } }
                return
            } else {
                onLog?.invoke(
                    "WARN",
                    "fast-edge",
                    "Fast-Edge dial failed, falling back to SSH",
                    mapOf("err" to (feResult.exceptionOrNull()?.message ?: "unknown")),
                )
            }
        }

        // 2. Standard SSH cached .pyc bootstrap fallback
        _usingFastEdge.value = false
        val stream = ssh.openExecStream("/bin/sh -s")
        execStream = stream
        lastInboundAtMs = System.currentTimeMillis()

        val bootstrap = buildCachedBootstrapScript(clientId, hostLoopPythonSource)
        writeMutex.withLock {
            stream.output.write(bootstrap.toByteArray(Charsets.UTF_8))
            stream.output.flush()
        }

        readerJob = scope.launch(Dispatchers.IO) {
            readLoop(stream)
        }
        startPingWatchdog { runCatching { stream.close() } }
    }

    private fun startPingWatchdog(closeTransport: () -> Unit) {
        pingJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(4_000)
                val staleMs = System.currentTimeMillis() - lastInboundAtMs
                if (_status.value is CmuxConnectionStatus.Connected && staleMs > LIVENESS_BLACKHOLE_MS) {
                    onLog?.invoke("WARN", "cmux", "Half-open blackhole detected", mapOf("staleMs" to staleMs.toString()))
                    closeTransport()
                    break
                }
                val ok = runCatching { writeLine("""{"cmd":"ping"}""") }.isSuccess
                if (!ok) {
                    closeTransport()
                    break
                }
            }
        }
    }

    private suspend fun readLoopFastEdge(session: FastEdgeSession) {
        try {
            while (true) {
                val line = session.readLine() ?: break
                lastInboundAtMs = System.currentTimeMillis()
                if (line.isBlank() || !line.startsWith("{")) continue
                handleEventLine(line)
            }
        } catch (_: Throwable) {
        } finally {
            finishReadLoop()
        }
    }

    private suspend fun readLoop(stream: ExecStream) {
        val reader = BufferedReader(InputStreamReader(stream.input, Charsets.UTF_8), 65536)
        try {
            while (true) {
                val line = reader.readLine() ?: break
                lastInboundAtMs = System.currentTimeMillis()
                if (line.isBlank() || !line.startsWith("{")) continue
                handleEventLine(line)
            }
        } catch (_: Throwable) {
        } finally {
            finishReadLoop()
        }
    }

    private fun finishReadLoop() {
        val err = IllegalStateException("cmux host loop closed")
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
        cancelGridWaiters()
        attachments.clear()
        _usingFastEdge.value = false
        if (_status.value !is CmuxConnectionStatus.Unavailable) {
            _status.value = CmuxConnectionStatus.Disconnected
        }
    }

    private fun handleEventLine(line: String) {
        val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        obj["now"]?.jsonPrimitive?.doubleOrNull?.let { hostNow ->
            val localMono = System.nanoTime() / 1_000_000_000.0
            hostClockOffsetSec = hostNow - localMono
        }

        when (obj["t"]?.jsonPrimitive?.content) {
            "need_script" -> {
                val payload = compressedPayloadLine(hostLoopPythonSource)
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val s = execStream ?: return@runCatching
                        writeMutex.withLock {
                            s.output.write(payload.toByteArray(Charsets.UTF_8))
                            s.output.flush()
                        }
                    }
                }
            }

            "connected" -> {
                val gen = obj["gen"]?.jsonPrimitive?.longOrNull ?: 1L
                val sock = obj["socket"]?.jsonPrimitive?.content.orEmpty()
                currentGen = gen
                attachments.clear()
                _status.value = CmuxConnectionStatus.Connected(gen, sock)
            }

            "unavailable" -> {
                val reason = obj["reason"]?.jsonPrimitive?.content ?: "unavailable"
                val detail = obj["detail"]?.jsonPrimitive?.content ?: "cmux is not running on this Mac"
                _status.value = CmuxConnectionStatus.Unavailable(reason, detail)
            }

            "inventory" -> {
                handleInventory(obj)
            }

            "grid", "screen" -> {
                val surfaceId = obj["surface_id"]?.jsonPrimitive?.content ?: return
                val gridElem = obj["grid"] ?: obj["screen"] ?: return
                runCatching { json.decodeFromJsonElement<CmuxGrid>(gridElem) }.onSuccess { incoming ->
                    var mergedGrid: CmuxGrid? = null
                    _grids.update { currentMap ->
                        val merged = incoming.mergeWith(currentMap[surfaceId])
                        mergedGrid = merged
                        currentMap + (surfaceId to merged)
                    }
                    mergedGrid?.let { completeGridWaiters(surfaceId, it) }
                }
            }

            "detached" -> {
                val surfaceId = obj["surface_id"]?.jsonPrimitive?.content ?: return
                attachments.remove(surfaceId)
            }

            "result" -> {
                val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return
                val deferred = pending.remove(id) ?: return
                val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false
                if (ok) {
                    deferred.complete(obj)
                } else {
                    val errMsg = obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                        ?: "cmux command failed"
                    deferred.completeExceptionally(IllegalStateException(errMsg))
                }
            }
        }
    }

    private fun handleInventory(obj: JsonObject) {
        val isDelta = obj["delta"]?.jsonPrimitive?.booleanOrNull == true
        val wsArray = obj["workspaces"]?.jsonArray ?: JsonArray(emptyList())
        val groupsArray = obj["groups"]?.jsonArray

        synchronized(workspacesById) {
            if (groupsArray != null) {
                groupsById.clear()
                val gOrder = mutableListOf<String>()
                for (gElem in groupsArray) {
                    val g = gElem.jsonObject
                    val gid = g.strOrNull("id") ?: continue
                    val gName = g.strOrNull("name").orEmpty()
                    val gCollapsed = g["is_collapsed"]?.jsonPrimitive?.booleanOrNull == true
                    val gPinned = g["is_pinned"]?.jsonPrimitive?.booleanOrNull == true
                    groupsById[gid] = CmuxWorkspaceGroup(gid, gName, gCollapsed, gPinned)
                    gOrder.add(gid)
                }
                groupOrder = gOrder
            }

            if (!isDelta) {
                workspacesById.clear()
                val order = mutableListOf<String>()
                for (elem in wsArray) {
                    val ws = elem.jsonObject
                    val id = ws["id"]?.jsonPrimitive?.content ?: continue
                    workspacesById[id] = ws
                    order.add(id)
                }
                workspaceOrder = order
            } else {
                val ids = obj["workspace_ids"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }
                for (elem in wsArray) {
                    val ws = elem.jsonObject
                    val id = ws["id"]?.jsonPrimitive?.content ?: continue
                    workspacesById[id] = ws
                }
                if (ids != null) {
                    workspaceOrder = ids
                    workspacesById.keys.retainAll(ids.toSet())
                }
            }

            val parsed = mutableListOf<AgentItem>()
            for (wsId in workspaceOrder) {
                val ws = workspacesById[wsId] ?: continue
                val wsTitle = ws.strOrNull("title").orEmpty()
                val wsCwd = ws.strOrNull("current_directory").orEmpty()
                val wsUnread = ws["has_unread"]?.jsonPrimitive?.booleanOrNull == true
                val wsPinned = ws["is_pinned"]?.jsonPrimitive?.booleanOrNull == true
                val wsGroupId = ws.strOrNull("group_id")
                val wsGroup = wsGroupId?.let { groupsById[it] }
                val wsGroupOrder = wsGroupId?.let { gid ->
                    val idx = groupOrder.indexOf(gid)
                    if (idx >= 0) idx else Int.MAX_VALUE - 1
                } ?: Int.MAX_VALUE
                val wsLastActivityMs = ((ws["last_activity_at"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000.0).toLong()
                val terminals = ws["terminals"]?.jsonArray ?: continue

                for (tElem in terminals) {
                    val t = tElem.jsonObject
                    val surfaceId = t.strOrNull("id") ?: continue
                    val title = t.strOrNull("title").orEmpty()
                    val cwd = t.strOrNull("current_directory") ?: wsCwd
                    val repoName = t.strOrNull("repo_name")
                    val agentSource = t.strOrNull("agent_source")
                    val agentState = t.strOrNull("agent_state")
                    val tty = t.strOrNull("tty")
                    val fgPid = t["foreground_pid"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.intOrNull
                    val fgStart = t.strOrNull("foreground_start")
                    val outputAtMs = t["output_at_ms"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.longOrNull ?: 0L

                    val sumObj = t["summary"] as? JsonObject
                    val summary = sumObj?.let { s ->
                        val text = s.strOrNull("text").orEmpty()
                        val k = s.strOrNull("k").orEmpty()
                        val at = s["at"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.longOrNull ?: outputAtMs
                        if (text.isNotEmpty() || k.isNotEmpty()) AgentSummary(k, text, at) else null
                    }

                    val status = AgentStatus.resolve(
                        agentState = agentState,
                        summaryKind = summary?.kind,
                        hasAgentSource = !agentSource.isNullOrBlank(),
                    )
                    val lastActivity = maxOf(summary?.atMs ?: 0L, outputAtMs, wsLastActivityMs)

                    parsed.add(
                        AgentItem(
                            hostId = hostId,
                            hostName = hostName,
                            workspaceId = wsId,
                            workspaceTitle = wsTitle,
                            groupId = wsGroupId,
                            groupName = wsGroup?.name?.takeIf { it.isNotBlank() },
                            groupOrder = wsGroupOrder,
                            groupCollapsedByDefault = wsGroup?.isCollapsed == true,
                            isPinned = wsPinned || (wsGroup?.isPinned == true),
                            surfaceId = surfaceId,
                            title = title,
                            cwd = cwd,
                            repoName = repoName,
                            agentSource = agentSource,
                            status = status,
                            summary = summary,
                            isUnread = wsUnread,
                            waitingSinceMs = summary?.atMs ?: lastActivity,
                            lastActivityMs = lastActivity,
                            tty = tty,
                            foregroundPid = fgPid,
                            foregroundStart = fgStart,
                            rawAgentState = agentState,
                        )
                    )
                }
            }
            if (!hasEquivalentInventoryRows(_rawAgents.value, parsed)) {
                _rawAgents.value = parsed
            }
        }
    }

    private fun hostDeadline(secondsAhead: Double = 9.5): Double {
        val localMono = System.nanoTime() / 1_000_000_000.0
        return localMono + hostClockOffsetSec + secondsAhead
    }

    private suspend fun writeLine(jsonLine: String) {
        val fe = fastEdgeSession
        if (fe != null && !fe.isClosed) {
            writeMutex.withLock {
                fe.writeLine(jsonLine)
            }
            return
        }
        val stream = execStream ?: error("cmux loop not running")
        writeMutex.withLock {
            stream.output.write((jsonLine + "\n").toByteArray(Charsets.UTF_8))
            stream.output.flush()
        }
    }

    private suspend fun sendCommand(
        cmd: String,
        timeoutMs: Long = 10_000,
        builder: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
    ): JsonObject {
        val gen = currentGen
        if (gen <= 0L) error("cmux not connected yet")
        val id = nextCmdId.getAndIncrement()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred

        val payload = buildJsonObject {
            put("id", id)
            put("gen", gen)
            put("cmd", cmd)
            put("deadline", hostDeadline(timeoutMs / 1000.0 * 0.95))
            builder()
        }
        writeLine(payload.toString())
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (t: Throwable) {
            pending.remove(id)
            throw t
        }
    }

    suspend fun attach(surfaceId: String, cols: Int? = null, rows: Int? = null, takeViewport: Boolean = false): String =
        attachMutex.withLock {
            attachments[surfaceId]?.let { existing ->
                if (cols != null && rows != null) {
                    runCatching { resizeViewportInternal(surfaceId, existing, cols, rows, takeViewport) }
                }
                return@withLock existing
            }
            val res = sendCommand("attach") {
                put("surface_id", surfaceId)
                if (cols != null && rows != null && !isSliverViewport(cols, rows)) {
                    put("columns", cols.coerceIn(20, 300))
                    put("rows", rows.coerceIn(5, 120))
                    put("take", takeViewport)
                }
            }
            val attachment = res["attachment"]?.jsonPrimitive?.content ?: error("Missing attachment ID")
            attachments[surfaceId] = attachment
            attachment
        }

    private suspend fun resizeViewportInternal(surfaceId: String, att: String, cols: Int, rows: Int, take: Boolean) {
        if (isSliverViewport(cols, rows)) return
        sendCommand("viewport") {
            put("surface_id", surfaceId)
            put("attachment", att)
            put("columns", cols.coerceIn(20, 300))
            put("rows", rows.coerceIn(5, 120))
            put("take", take)
        }
    }

    suspend fun detach(surfaceId: String) {
        val att = attachments.remove(surfaceId) ?: return
        runCatching {
            sendCommand("detach") {
                put("surface_id", surfaceId)
                put("attachment", att)
            }
        }
    }

    suspend fun refreshInventory() {
        runCatching { sendCommand("refresh") }
    }

    suspend fun resizeViewport(surfaceId: String, cols: Int, rows: Int, take: Boolean = true) {
        if (isSliverViewport(cols, rows)) return
        val att = attachments[surfaceId] ?: attach(surfaceId, cols, rows, take)
        resizeViewportInternal(surfaceId, att, cols, rows, take)
    }

    suspend fun clearViewport(surfaceId: String) {
        val att = attachments[surfaceId] ?: return
        runCatching {
            sendCommand("clear_viewport") {
                put("surface_id", surfaceId)
                put("attachment", att)
            }
        }
    }

    suspend fun sendInput(surfaceId: String, text: String, paste: Boolean = false) {
        val att = attachments[surfaceId] ?: attach(surfaceId)
        sendCommand("input") {
            put("surface_id", surfaceId)
            put("attachment", att)
            put("text", text)
            if (paste) put("paste", true)
        }
    }

    suspend fun sendKey(surfaceId: String, key: String) {
        val att = attachments[surfaceId] ?: attach(surfaceId)
        sendCommand("key") {
            put("surface_id", surfaceId)
            put("attachment", att)
            put("key", key)
        }
    }

    suspend fun scroll(surfaceId: String, lines: Int, col: Int = 0, row: Int = 0) {
        val att = attachments[surfaceId] ?: attach(surfaceId)
        sendCommand("scroll") {
            put("surface_id", surfaceId)
            put("attachment", att)
            put("lines", lines.coerceIn(-10, 10))
            put("column", col)
            put("row", row)
        }
    }

    suspend fun settle(surfaceId: String) {
        val att = attachments[surfaceId] ?: attach(surfaceId)
        sendCommand("settle") {
            put("surface_id", surfaceId)
            put("attachment", att)
        }
    }

    private fun registerGridWaiter(surfaceId: String): CompletableDeferred<CmuxGrid> {
        val deferred = CompletableDeferred<CmuxGrid>()
        gridWaiters.compute(surfaceId) { _, existing ->
            (existing ?: CopyOnWriteArrayList()).apply { add(deferred) }
        }
        return deferred
    }

    private fun removeGridWaiter(surfaceId: String, deferred: CompletableDeferred<CmuxGrid>) {
        gridWaiters.computeIfPresent(surfaceId) { _, list ->
            list.remove(deferred)
            if (list.isEmpty()) null else list
        }
    }

    private fun completeGridWaiters(surfaceId: String, grid: CmuxGrid) {
        val waiters = gridWaiters.remove(surfaceId) ?: return
        for (waiter in waiters) {
            waiter.complete(grid)
        }
    }

    private fun cancelGridWaiters() {
        val lists = gridWaiters.values.toList()
        gridWaiters.clear()
        for (list in lists) {
            for (waiter in list) {
                waiter.cancel()
            }
        }
    }

    suspend fun waitForGrid(
        surfaceId: String,
        requireFresh: Boolean = false,
        timeoutMs: Long = 1_500L,
    ): CmuxGrid? {
        if (!requireFresh) {
            _grids.value[surfaceId]?.let { return it }
        }
        val waiter = registerGridWaiter(surfaceId)
        if (!requireFresh) {
            _grids.value[surfaceId]?.let { existing ->
                removeGridWaiter(surfaceId, waiter)
                return existing
            }
        }
        return try {
            withTimeoutOrNull(timeoutMs) { waiter.await() } ?: _grids.value[surfaceId]
        } finally {
            removeGridWaiter(surfaceId, waiter)
        }
    }

    suspend fun readLiveGrid(surfaceId: String): CmuxGrid? {
        attach(surfaceId)
        val waiter = registerGridWaiter(surfaceId)
        return try {
            val settled = runCatching { settle(surfaceId) }.isSuccess
            if (!settled) {
                _grids.value[surfaceId]?.let { return it }
            }
            withTimeoutOrNull(1_500L) { waiter.await() } ?: _grids.value[surfaceId]
        } finally {
            removeGridWaiter(surfaceId, waiter)
        }
    }

    /**
     * Sends a chat message cleanly via bracketed paste + Enter
     * (matching Kevin iOS `CmuxChatTyping`).
     *
     * Retries transient disconnects BEFORE writing (`sendInput`) for up to 6s
     * so sending right as the app wakes/reconnects succeeds without duplicating text
     * (ported from upstream `STRML/kevin` commits `d6d44ba` and `4f89152`).
     */
    suspend fun sendChatMessage(surfaceId: String, message: String) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return
        val deadlineMs = System.currentTimeMillis() + CHAT_SEND_RECONNECT_WAIT_MS
        var grid: CmuxGrid? = null
        while (true) {
            val readResult = runCatching { readLiveGrid(surfaceId) }
            if (readResult.isSuccess) {
                grid = readResult.getOrNull()
                break
            }
            val err = readResult.exceptionOrNull()
            val transient = isTransientDisconnectError(err) || _status.value !is CmuxConnectionStatus.Connected
            if (!transient || System.currentTimeMillis() >= deadlineMs) {
                throw err ?: IllegalStateException("cmux not connected")
            }
            delay(250L)
        }
        val usePaste = grid?.hasBracketedPaste() == true
        val standaloneImage = isStandaloneImagePath(trimmed)
        val beforeMediaCount = if (standaloneImage && grid != null) {
            PromptParser.parseAgyAttachedMediaCount(grid.extractScreenLines())
        } else {
            0
        }
        sendInput(surfaceId, trimmed, paste = usePaste)
        if (standaloneImage) {
            // Antigravity CLI collapses pasted image paths into a `▸ 📎 N media attached`
            // chip above the composer box while leaving `>` empty (upstream `a838cbb`).
            // Give the CLI a brief settle window to attach the chip before submitting Enter.
            val settleDeadline = System.currentTimeMillis() + AGY_MEDIA_SETTLE_MS
            var observedMediaAfterPaste = beforeMediaCount
            delay(120)
            while (System.currentTimeMillis() < settleDeadline) {
                val afterGrid = runCatching { readLiveGrid(surfaceId) }.getOrNull()
                val afterCount = afterGrid?.let { PromptParser.parseAgyAttachedMediaCount(it.extractScreenLines()) } ?: 0
                if (afterCount > beforeMediaCount) {
                    observedMediaAfterPaste = afterCount
                    break
                }
                delay(60)
            }
            sendKey(surfaceId, "enter")
            // If an `agy` media chip was observed and is still sitting unsubmitted after Enter,
            // send one single retry Enter (avoiding duplicates once submitted).
            if (observedMediaAfterPaste > beforeMediaCount) {
                delay(160)
                val verifyGrid = runCatching { readLiveGrid(surfaceId) }.getOrNull()
                val verifyCount = verifyGrid?.let { PromptParser.parseAgyAttachedMediaCount(it.extractScreenLines()) } ?: 0
                if (verifyCount == observedMediaAfterPaste) {
                    sendKey(surfaceId, "enter")
                }
            }
        } else {
            delay(40)
            sendKey(surfaceId, "enter")
        }
    }

    private fun isTransientDisconnectError(err: Throwable?): Boolean {
        val msg = err?.message?.lowercase().orEmpty()
        return msg.contains("not connected") ||
            msg.contains("closed") ||
            msg.contains("broken pipe") ||
            msg.contains("eof") ||
            msg.contains("timeout") ||
            msg.contains("reset")
    }

    /**
     * Re-reads the live screen and verifies the fingerprint before sending a prompt choice key,
     * ensuring we never send blind keystrokes if a prompt changed or dismissed.
     */
    suspend fun submitVerifiedChoice(surfaceId: String, expectedFingerprint: String, keyToSend: String): Result<Unit> {
        return runCatching {
            val freshGrid = readLiveGrid(surfaceId) ?: error("Unable to read live terminal screen")
            val freshPrompt = PromptParser.parse(freshGrid)
            if (freshPrompt.fingerprint != expectedFingerprint) {
                error("Screen changed — refreshed prompt before sending keys")
            }
            val keySequence = parseKeySequence(keyToSend)
            if (keySequence != null) {
                keySequence.forEachIndexed { idx, key ->
                    if (idx > 0) delay(30)
                    sendKey(surfaceId, key)
                }
            } else if (keyToSend.length == 1 && (keyToSend[0].isDigit() || keyToSend[0].isLetter())) {
                sendInput(surfaceId, keyToSend, paste = false)
                if (keyToSend.equals("y", true) || keyToSend.equals("n", true)) {
                    delay(25)
                    sendKey(surfaceId, "enter")
                }
            } else {
                sendKey(surfaceId, keyToSend)
            }
        }
    }

    /**
     * Verifies the live screen fingerprint, presses `Tab` on an `agy` command-approval prompt
     * to open its inline amend note field (`Yes, and tell Antigravity CLI what to do next`),
     * pastes [note], and submits `Enter` (inspired by upstream `agy-209-167-perm-run-command-amend`).
     */
    suspend fun submitVerifiedAmendNote(
        surfaceId: String,
        expectedFingerprint: String,
        note: String,
        optionOffset: Int = 0,
    ): Result<Unit> {
        return runCatching {
            val cleanNote = note.trim()
            if (cleanNote.isEmpty()) error("Enter an amend note before submitting")
            val freshGrid = readLiveGrid(surfaceId) ?: error("Unable to read live terminal screen")
            val freshPrompt = PromptParser.parse(freshGrid)
            if (freshPrompt.fingerprint != expectedFingerprint) {
                error("Screen changed; refreshed prompt before sending amend note")
            }
            repeat(optionOffset.coerceAtLeast(0)) {
                sendKey(surfaceId, "down")
                delay(30)
            }
            sendKey(surfaceId, "tab")
            delay(140)
            sendInput(surfaceId, cleanNote, paste = freshGrid.hasBracketedPaste())
            delay(60)
            sendKey(surfaceId, "enter")
        }
    }

    suspend fun createTerminal(
        workspaceId: String? = null,
        cwd: String? = null,
        argv: List<String> = emptyList(),
    ): Pair<String, String> {
        val cleanWorkspace = workspaceId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanCwd = cwd?.trim()?.takeIf { it.isNotEmpty() }
        val res = sendCommand("create_terminal", timeoutMs = 15_000) {
            if (cleanWorkspace != null) put("workspace_id", cleanWorkspace)
            if (cleanCwd != null) put("cwd", cleanCwd)
            if (argv.isNotEmpty()) {
                putJsonArray("argv") { argv.forEach { add(it) } }
            }
        }
        val createdWorkspaceId = res.strOrNull("workspace_id") ?: error("Missing workspace_id")
        val createdSurfaceId = res.strOrNull("surface_id") ?: error("Missing surface_id")
        return createdWorkspaceId to createdSurfaceId
    }

    suspend fun createWorkspace(
        title: String? = null,
        cwd: String? = null,
        argv: List<String> = emptyList(),
    ): Pair<String, String> {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val cleanCwd = cwd?.trim()?.takeIf { it.isNotEmpty() }
        val res = sendCommand("create_workspace", timeoutMs = 15_000) {
            if (cleanTitle != null) put("title", cleanTitle)
            if (cleanCwd != null) put("cwd", cleanCwd)
            if (argv.isNotEmpty()) {
                putJsonArray("argv") { argv.forEach { add(it) } }
            }
        }
        val createdWorkspaceId = res.strOrNull("workspace_id") ?: error("Missing workspace_id")
        val createdSurfaceId = res.strOrNull("surface_id") ?: error("Missing surface_id")
        return createdWorkspaceId to createdSurfaceId
    }

    suspend fun closeSurface(surfaceId: String, force: Boolean = false) {
        val att = attachments[surfaceId] ?: attach(surfaceId)
        sendCommand("close") {
            put("surface_id", surfaceId)
            put("attachment", att)
            put("force", force)
        }
        attachments.remove(surfaceId)
        _grids.update { it - surfaceId }
    }

    suspend fun closeWorkspace(workspaceId: String, force: Boolean = false) {
        sendCommand("close") {
            put("workspace_id", workspaceId)
            put("force", force)
        }
        val workspaceSurfaceIds = _rawAgents.value
            .filter { it.workspaceId == workspaceId }
            .map { it.surfaceId }
        if (workspaceSurfaceIds.isNotEmpty()) {
            workspaceSurfaceIds.forEach { attachments.remove(it) }
            _grids.update { it - workspaceSurfaceIds.toSet() }
        }
    }

    suspend fun stopAgent(surfaceId: String, agentSource: String?) {
        val keys = stopKeysForAgent(agentSource)
        keys.forEachIndexed { index, key ->
            if (index > 0) delay(120)
            sendKey(surfaceId, key)
        }
    }

    override fun close() {
        pingJob?.cancel()
        readerJob?.cancel()
        cancelGridWaiters()
        attachments.clear()
        runCatching { fastEdgeSession?.close() }
        fastEdgeSession = null
        runCatching { execStream?.close() }
        execStream = null
        currentGen = 0L
        _usingFastEdge.value = false
        _status.value = CmuxConnectionStatus.Disconnected
    }

    companion object {
        fun hasEquivalentInventoryRows(a: List<AgentItem>, b: List<AgentItem>): Boolean {
            if (a.size != b.size) return false
            for (i in a.indices) {
                val x = a[i]
                val y = b[i]
                if (x === y) continue
                if (x.hostId != y.hostId ||
                    x.hostName != y.hostName ||
                    x.workspaceId != y.workspaceId ||
                    x.workspaceTitle != y.workspaceTitle ||
                    x.groupId != y.groupId ||
                    x.groupName != y.groupName ||
                    x.groupOrder != y.groupOrder ||
                    x.groupCollapsedByDefault != y.groupCollapsedByDefault ||
                    x.isPinned != y.isPinned ||
                    x.surfaceId != y.surfaceId ||
                    x.title != y.title ||
                    x.cwd != y.cwd ||
                    x.repoName != y.repoName ||
                    x.agentSource != y.agentSource ||
                    x.status != y.status ||
                    x.isUnread != y.isUnread ||
                    x.sessionId != y.sessionId ||
                    x.transcriptPath != y.transcriptPath ||
                    x.tty != y.tty ||
                    x.foregroundPid != y.foregroundPid ||
                    x.foregroundStart != y.foregroundStart ||
                    x.rawAgentState != y.rawAgentState ||
                    x.customTitle != y.customTitle
                ) {
                    return false
                }
                if (x.status == AgentStatus.WORKING) {
                    if (x.summary?.kind != y.summary?.kind || x.summary?.text != y.summary?.text) {
                        return false
                    }
                } else {
                    if (x.summary != y.summary ||
                        x.waitingSinceMs != y.waitingSinceMs ||
                        x.lastActivityMs != y.lastActivityMs
                    ) {
                        return false
                    }
                }
            }
            return true
        }
        fun stopKeysForAgent(agentSource: String?): List<String> {
            val normalized = agentSource?.trim()?.lowercase().orEmpty()
            return when {
                normalized == "claude" ||
                    normalized.startsWith("claude") ||
                    normalized == "agy" ||
                    normalized == "antigravity" ||
                    normalized.startsWith("antigravity") -> listOf("escape", "escape")
                else -> listOf("ctrl-c")
            }
        }

        private val SEQUENCE_KEY_TOKENS = setOf(
            "up", "down", "left", "right", "enter", "escape", "tab", "space",
        )

        fun parseKeySequence(keyToSend: String): List<String>? {
            if (!keyToSend.contains('+')) return null
            val parts = keyToSend.split('+').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            return if (parts.size > 1 && parts.all { it in SEQUENCE_KEY_TOKENS }) parts else null
        }

        private val ALWAYS_STRIPPED_GLYPH_POINTS = setOf(
            0x2722, 0x2731, 0x2733, 0x2736, 0x273B, 0x273D, // ✢✱✳✶✻✽ spark frames (Claude)
        )

        private val SEPARATED_STATUS_GLYPH_POINTS = setOf(
            0x00B7, // · middle-dot frame (Claude)
            0x25C7, // ◇ ready/idle diamond (Gemini CLI)
            0x2726, // ✦ active star frame (Gemini CLI / OpenCode)
            0x2727, // ✧ active star frame (Gemini CLI / OpenCode)
        )

        private fun isAlwaysStrippedLeadingGlyph(cp: Int): Boolean =
            cp in 0x2800..0x28FF || // braille spinner frames (OMP, Pi, Codex, Claude, Gemini, OpenCode)
                cp in 0x25D0..0x25D3 || // ◐◑◒◓ moon-phase spinner (Claude)
                cp in 0x25F4..0x25F7 || // ◴◵◶◷ quarter-circle spinner (Codex / CLI spinners)
                cp in 0x25CB..0x25CF || // ○◌◍◎● circle frames
                cp in ALWAYS_STRIPPED_GLYPH_POINTS

        private fun isSeparatedLeadingStatusGlyph(cp: Int): Boolean =
            cp in SEPARATED_STATUS_GLYPH_POINTS

        private fun isAnyLeadingStatusGlyph(cp: Int): Boolean =
            isAlwaysStrippedLeadingGlyph(cp) || isSeparatedLeadingStatusGlyph(cp)

        private fun dropLeadingStatusGlyphs(input: String): String {
            var idx = 0
            while (idx < input.length) {
                val cp = Character.codePointAt(input, idx)
                val cc = Character.charCount(cp)
                if (Character.isWhitespace(cp) || isAlwaysStrippedLeadingGlyph(cp)) {
                    idx += cc
                    continue
                }
                if (isSeparatedLeadingStatusGlyph(cp)) {
                    val nextIdx = idx + cc
                    val atEndOrSeparated = nextIdx >= input.length ||
                        Character.isWhitespace(Character.codePointAt(input, nextIdx)) ||
                        isAnyLeadingStatusGlyph(Character.codePointAt(input, nextIdx))
                    if (atEndOrSeparated) {
                        idx = nextIdx
                        continue
                    }
                }
                break
            }
            return input.substring(idx)
        }

        private fun splitHarnessPrefix(text: String): Pair<String, String>? {
            if (text.startsWith("OC |")) {
                if (text.length <= 4 || !Character.isWhitespace(Character.codePointAt(text, 4))) {
                    return null
                }
                var restIdx = 4
                while (restIdx < text.length && Character.isWhitespace(Character.codePointAt(text, restIdx))) {
                    restIdx += Character.charCount(Character.codePointAt(text, restIdx))
                }
                return "OC |" to text.substring(restIdx)
            }
            if (!text.startsWith("π")) return null
            var end = 1
            if (end < text.length && text[end] == '-') {
                var cursor = end + 1
                while (cursor < text.length && !Character.isWhitespace(Character.codePointAt(text, cursor))) {
                    cursor += Character.charCount(Character.codePointAt(text, cursor))
                }
                if (cursor <= end + 1) return null
                end = cursor
            }
            if (end >= text.length || !Character.isWhitespace(Character.codePointAt(text, end))) {
                return null
            }
            var restIdx = end
            while (restIdx < text.length && Character.isWhitespace(Character.codePointAt(text, restIdx))) {
                restIdx += Character.charCount(Character.codePointAt(text, restIdx))
            }
            return text.substring(0, end) to text.substring(restIdx)
        }

        private fun dropHarnessPrefixedSpinners(text: String): String? {
            val (prefix, afterPrefix) = splitHarnessPrefix(text) ?: return null
            var idx = 0
            var dropped = false
            while (idx < afterPrefix.length) {
                val cp = Character.codePointAt(afterPrefix, idx)
                val cc = Character.charCount(cp)
                if (isAnyLeadingStatusGlyph(cp)) {
                    val nextIdx = idx + cc
                    val atEndOrSeparated = nextIdx >= afterPrefix.length ||
                        Character.isWhitespace(Character.codePointAt(afterPrefix, nextIdx)) ||
                        isAnyLeadingStatusGlyph(Character.codePointAt(afterPrefix, nextIdx))
                    if (atEndOrSeparated) {
                        dropped = true
                        idx = nextIdx
                        while (idx < afterPrefix.length && Character.isWhitespace(Character.codePointAt(afterPrefix, idx))) {
                            idx += Character.charCount(Character.codePointAt(afterPrefix, idx))
                        }
                        continue
                    }
                }
                break
            }
            if (!dropped) return null
            val remainder = afterPrefix.substring(idx)
            return if (remainder.isEmpty()) prefix else "$prefix $remainder"
        }

        /**
         * Strips leading and harness-prefixed animated spinner glyphs across Claude Code,
         * Codex, Gemini/Agy, OpenCode (`OC | ⠋`), and OMP/Pi (`π ⠇`, `π-profile ⠹`),
         * matching upstream `TerminalTitleGlyphs.strip`, while preserving normal emojis
         * and mid-title symbols.
         */
        fun stripSpinnerGlyphs(title: String): String {
            val stripped = dropLeadingStatusGlyphs(title)
            return (dropHarnessPrefixedSpinners(stripped) ?: stripped).trimEnd()
        }

        private fun JsonObject.strOrNull(key: String): String? {
            val el = this[key] ?: return null
            if (el is JsonNull) return null
            return el.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
        }

        private fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\\''") + "'"

        private const val LIVENESS_BLACKHOLE_MS = 15_000L

        /**
         * 16-hex-char SHA-256 content hash of [pythonProgram], matching upstream
         * `CmuxHostLoop.programHash` so the Mac caches the `.py` + `.pyc` bytecode and
         * repeat reconnects ship ~1.3 KB instead of re-uploading the full compressed script.
         */
        internal fun programHash(pythonProgram: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(pythonProgram.toByteArray(Charsets.UTF_8))
            return digest.take(8).joinToString("") { "%02x".format(it) }
        }

        internal fun compressProgramBase64(pythonProgram: String): String {
            val raw = pythonProgram.toByteArray(Charsets.UTF_8)
            val deflater = Deflater(Deflater.BEST_COMPRESSION, /* nowrap = */ true)
            return try {
                deflater.setInput(raw)
                deflater.finish()
                val out = ByteArrayOutputStream(raw.size / 3 + 64)
                val buf = ByteArray(4096)
                while (!deflater.finished()) {
                    val n = deflater.deflate(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                Base64.getEncoder().encodeToString(out.toByteArray())
            } finally {
                deflater.end()
            }
        }

        internal fun compressedPayloadLine(pythonProgram: String): String =
            compressProgramBase64(pythonProgram) + "\n"

        /**
         * Raw-deflate + base64 launcher matching upstream Wave 3 (`CmuxHostLoop.swift`),
         * shrinking the ~115 KB Python host loop upload by ~3.5x on SSH connect/reconnect.
         */
        internal fun compressBootstrapLauncher(pythonProgram: String): String {
            val raw = pythonProgram.toByteArray(Charsets.UTF_8)
            if (raw.size < 256) return pythonProgram
            return runCatching {
                val b64 = compressProgramBase64(pythonProgram)
                "import base64,zlib;exec(zlib.decompress(base64.b64decode(\"$b64\"),-15))"
            }.getOrDefault(pythonProgram)
        }

        /**
         * Compact (~1.3 KB) `/bin/sh -s` cached launcher matching upstream `CmuxHostLoop.cachedScript`:
         * on cache hit executes the precompiled `~/.local/state/kevin/loop-cache/cmux_loop_<hash>.py`
         * (`__pycache__` `.pyc` bytecode) immediately; on miss emits `{"t":"need_script"}` and reads one
         * raw-deflate+base64 payload line from stdin.
         */
        fun buildCachedBootstrapScript(clientId: String, pythonProgram: String): String {
            val sysPy = shellQuote("/usr/bin/python3")
            val others = listOf("/opt/homebrew/bin/python3", "/usr/local/bin/python3")
                .joinToString(" ") { shellQuote(it) }
            val hash = programHash(pythonProgram)
            val mod = "cmux_loop_$hash"
            val hitRunner = "import sys;sys.path.insert(0,sys.argv[1]);import $mod as m;raise SystemExit(m.main(sys.argv[2:]))"
            val missRunner = """
                import base64,os,py_compile,sys,zlib
                d,f=sys.argv[1],sys.argv[2]
                sys.stdout.write('{"t":"need_script","hash":"$hash"}\n');sys.stdout.flush()
                b=sys.stdin.buffer.readline()
                if not b: raise SystemExit(0)
                raw=zlib.decompress(base64.b64decode(b),-15)
                try:
                 os.makedirs(d,mode=0o700,exist_ok=True)
                 t=f+'.tmp.'+str(os.getpid())
                 fd=os.open(t,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600)
                 try: os.write(fd,raw)
                 finally: os.close(fd)
                 os.replace(t,f)
                 py_compile.compile(f,doraise=False)
                 for n in os.listdir(d):
                  if n.startswith('cmux_loop_') and n.endswith('.py') and n!='$mod.py':
                   try: os.unlink(os.path.join(d,n))
                   except OSError: pass
                except OSError: pass
                ns={'__name__':'$mod'}
                exec(compile(raw,f,'exec'),ns)
                raise SystemExit(ns['main'](sys.argv[3:]))
            """.trimIndent()
            return buildString {
                append("{\n")
                append("p=\n")
                append("for c in $others; do\n")
                append("if [ -x \"\$c\" ]; then p=\$c; break; fi\n")
                append("done\n")
                append("if [ -z \"\$p\" ] && /usr/bin/xcode-select -p >/dev/null 2>&1 && [ -x $sysPy ]; then\n")
                append("p=$sysPy\n")
                append("fi\n")
                append("if [ -z \"\$p\" ]; then\n")
                append("printf '%s\\n' '{\"t\":\"unavailable\",\"reason\":\"python_missing\"}'\n")
                append("exit 0\n")
                append("fi\n")
                append("d=\"\${XDG_STATE_HOME:-\$HOME/.local/state}/kevin/loop-cache\"\n")
                append("f=\"\$d/$mod.py\"\n")
                append("if [ -f \"\$f\" ] && [ ! -L \"\$f\" ] && [ -O \"\$f\" ]; then\n")
                append("exec \"\$p\" -I -u -c ")
                append(shellQuote(hitRunner))
                append(" \"\$d\" loop ")
                append(shellQuote(clientId))
                append("\nfi\n")
                append("exec \"\$p\" -I -u -c ")
                append(shellQuote(missRunner))
                append(" \"\$d\" \"\$f\" loop ")
                append(shellQuote(clientId))
                append("\n}\n")
            }
        }

        fun buildBootstrapScript(clientId: String, pythonProgram: String): String {
            val sysPy = shellQuote("/usr/bin/python3")
            val others = listOf("/opt/homebrew/bin/python3", "/usr/local/bin/python3")
                .joinToString(" ") { shellQuote(it) }
            val launcher = compressBootstrapLauncher(pythonProgram)
            return buildString {
                append("{\n")
                append("p=\n")
                append("if /usr/bin/xcode-select -p >/dev/null 2>&1 && [ -x $sysPy ]; then\n")
                append("p=$sysPy\n")
                append("else\n")
                append("for c in $others; do\n")
                append("if [ -x \"\$c\" ]; then p=\$c; break; fi\n")
                append("done\n")
                append("fi\n")
                append("if [ -z \"\$p\" ]; then\n")
                append("printf '%s\\n' '{\"t\":\"unavailable\",\"reason\":\"python_missing\"}'\n")
                append("exit 0\n")
                append("fi\n")
                append("exec \"\$p\" -I -u -c ")
                append(shellQuote(launcher))
                append(" loop ")
                append(shellQuote(clientId))
                append("\n}\n")
            }
        }

        const val MIN_VIEWPORT_COLS: Int = 10
        const val MIN_VIEWPORT_ROWS: Int = 2
        const val CHAT_SEND_RECONNECT_WAIT_MS: Long = 6_000L
        const val AGY_MEDIA_SETTLE_MS: Long = 450L

        private val STANDALONE_IMAGE_PATH = Regex(
            """^(?:file://)?(?:/|~/)\S+\.(?:png|jpe?g|webp|gif|heic|bmp)$""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Returns true when a chat send consists solely of a pasted local image path
         * (e.g. `/tmp/kevin-uploads/12345.png`), which Antigravity CLI collapses into a
         * `▸ 📎 N media attached` chip above the composer box before submission
         * (ported from upstream `STRML/kevin` commit `a838cbb`).
         */
        fun isStandaloneImagePath(message: String): Boolean {
            val trimmed = message.trim()
            if (trimmed.isEmpty() || trimmed.contains('\n') || trimmed.contains('\r')) return false
            return STANDALONE_IMAGE_PATH.matches(trimmed)
        }

        /**
         * Guards transient sliver dimensions (`< 10x2`, e.g. `81x1` during layout or keyboard
         * animations) from being sent to cmux (ported from upstream `STRML/kevin` commit `cc6b4b7`).
         */
        fun isSliverViewport(cols: Int, rows: Int): Boolean =
            cols < MIN_VIEWPORT_COLS || rows < MIN_VIEWPORT_ROWS

        /**
         * Builds a shell-safe macOS command to sync an agent rename from Android back to
         * desktop `cmux` via `cmux rename-tab` (and `cmux rename-workspace` when the workspace
         * holds only a single pane so the sidebar title matches too).
         */
        fun buildMacCmuxRenameCommand(
            surfaceId: String,
            workspaceId: String?,
            title: String,
            renameWorkspace: Boolean,
        ): String? {
            val cleanSurface = surfaceId.trim()
            val cleanTitle = title.trim().replace(Regex("""[\r\n]+"""), " ")
            if (cleanSurface.isEmpty() || cleanTitle.isEmpty()) return null
            val cleanWorkspace = workspaceId?.trim()?.takeIf { it.isNotEmpty() }
            val wsFlag = if (cleanWorkspace != null) " --workspace ${shellQuote(cleanWorkspace)}" else ""
            val quotedSurface = shellQuote(cleanSurface)
            val quotedTitle = shellQuote(cleanTitle)
            return buildString {
                append("CMUX_BIN=\"\$(command -v cmux 2>/dev/null || true)\"\n")
                append("if [ -z \"\$CMUX_BIN\" ] && [ -x /Applications/cmux.app/Contents/Resources/bin/cmux ]; then ")
                append("CMUX_BIN=/Applications/cmux.app/Contents/Resources/bin/cmux; fi\n")
                append("if [ -z \"\$CMUX_BIN\" ] && [ -x \"\$HOME/Applications/cmux.app/Contents/Resources/bin/cmux\" ]; then ")
                append("CMUX_BIN=\"\$HOME/Applications/cmux.app/Contents/Resources/bin/cmux\"; fi\n")
                append("[ -n \"\$CMUX_BIN\" ] || exit 127\n")
                append("\"\$CMUX_BIN\" rename-tab$wsFlag --surface $quotedSurface -- $quotedTitle")
                if (renameWorkspace && cleanWorkspace != null) {
                    append(" && \"\$CMUX_BIN\" rename-workspace --workspace ${shellQuote(cleanWorkspace)} -- $quotedTitle")
                }
            }
        }
    }
}
