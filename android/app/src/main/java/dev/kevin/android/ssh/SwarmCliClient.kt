package dev.kevin.android.ssh

import dev.kevin.android.model.SwarmBoardPost
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.model.SwarmRoomSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Discovers and reads Redis-backed `swarm` CLI rooms over SSH
 * (`swarm --json rooms`, `swarm --room=<r> --json roster`, `swarm --room=<r> --json tail`).
 *
 * Automatically inspects local Redis listeners (default 6379 plus any active
 * `redis-server 127.0.0.1:<port>` or `--url redis://127.0.0.1:<port>` process)
 * and discovers key prefixes via `redis-cli --scan`.
 */
object SwarmCliClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun discoverRooms(ssh: SshSessionManager): List<SwarmRoomSnapshot> {
        if (!ssh.isConnected) return emptyList()
        val cmd = """
            export PATH="${'$'}PATH:${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin"
            SWARM_BIN=${'$'}(command -v swarm 2>/dev/null || ([ -x "${'$'}HOME/.local/bin/swarm" ] && echo "${'$'}HOME/.local/bin/swarm"))
            [ -z "${'$'}SWARM_BIN" ] && exit 0
            PORTS=${'$'}( (echo 6379; ps -eo args 2>/dev/null | sed -nE 's/.*redis-server[^0-9]*127\.0\.0\.1:([0-9]+).*/\1/p; s/.*--url[= ]+redis:\/\/127\.0\.0\.1:([0-9]+).*/\1/p') | sort -u )
            for p in ${'$'}PORTS; do
              PREFIXES=""
              if command -v redis-cli >/dev/null 2>&1; then
                PREFIXES=${'$'}( (redis-cli -h 127.0.0.1 -p "${'$'}p" --scan --pattern "*:stream:*" 2>/dev/null; redis-cli -h 127.0.0.1 -p "${'$'}p" --scan --pattern "*:meta:*" 2>/dev/null; redis-cli -h 127.0.0.1 -p "${'$'}p" --scan --pattern "*:member:*" 2>/dev/null) | cut -d: -f1 | sort -u )
              fi
              if [ -z "${'$'}PREFIXES" ]; then
                PREFIXES="swarm"
              fi
              for pref in ${'$'}PREFIXES; do
                out=${'$'}(SWARM_ARCHIVE_IDLE_HOURS=0 SWARM_REDIS_URL="redis://127.0.0.1:${'$'}p/0" SWARM_KEY_PREFIX="${'$'}pref" "${'$'}SWARM_BIN" --json rooms 2>/dev/null)
                if [ -n "${'$'}out" ] && [ "${'$'}out" != "[]" ]; then
                  printf '===REDIS:redis://127.0.0.1:%s/0 PREFIX:%s===\n%s\n' "${'$'}p" "${'$'}pref" "${'$'}out"
                fi
              done
            done
        """.trimIndent()
        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return emptyList()
        return parseDiscoveredRooms(res.stdout)
    }

    suspend fun loadRoomDetail(
        ssh: SshSessionManager,
        room: SwarmRoomSnapshot,
        tailCount: Int = 80,
    ): SwarmRoomSnapshot {
        val roomId = room.roomId?.takeIf { it.isNotBlank() } ?: return room
        val redisUrl = room.redisUrl?.takeIf { it.isNotBlank() } ?: "redis://127.0.0.1:6379/0"
        val keyPrefix = room.keyPrefix?.takeIf { it.isNotBlank() } ?: "swarm"
        if (!ssh.isConnected) return room

        val cmd = """
            export PATH="${'$'}PATH:${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin"
            SWARM_BIN=${'$'}(command -v swarm 2>/dev/null || ([ -x "${'$'}HOME/.local/bin/swarm" ] && echo "${'$'}HOME/.local/bin/swarm"))
            [ -z "${'$'}SWARM_BIN" ] && exit 0
            echo "===ROSTER==="
            SWARM_REDIS_URL=${shellQuote(redisUrl)} SWARM_KEY_PREFIX=${shellQuote(keyPrefix)} "${'$'}SWARM_BIN" --room=${shellQuote(roomId)} --json roster 2>/dev/null || echo "[]"
            echo ""
            echo "===TAIL==="
            SWARM_REDIS_URL=${shellQuote(redisUrl)} SWARM_KEY_PREFIX=${shellQuote(keyPrefix)} "${'$'}SWARM_BIN" --room=${shellQuote(roomId)} --json tail -n $tailCount 2>/dev/null || true
        """.trimIndent()

        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return room
        return parseRoomDetail(room, res.stdout)
    }

    suspend fun sendMessage(
        ssh: SshSessionManager,
        room: SwarmRoomSnapshot,
        message: String,
        targetAgent: String? = null,
        fromName: String = "phone",
    ): Result<Unit> = runCatching {
        if (!ssh.isConnected) error("SSH session not connected")
        val trimmedMessage = message.trim()
        require(trimmedMessage.isNotEmpty()) { "Message cannot be empty" }
        val cmd = buildSendMessageCommand(room, targetAgent, fromName)
            ?: error("Room ID is missing")
        val res = ssh.execOneShot(
            command = cmd,
            timeoutMs = 10_000,
            stdinBytes = trimmedMessage.toByteArray(Charsets.UTF_8),
        )
        if (res.exitCode != 0) {
            val detail = res.stderr.trim().ifBlank { res.stdout.trim() }
            error(detail.ifBlank { "swarm send failed (exit ${res.exitCode})" })
        }
    }

    suspend fun fetchWorkerLogs(
        ssh: SshSessionManager,
        room: SwarmRoomSnapshot,
        agentName: String,
        lines: Int = 80,
    ): String {
        if (!ssh.isConnected) return ""
        val cmd = buildFetchWorkerLogsCommand(room, agentName, lines) ?: return ""
        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return ""
        return res.stdout.trim()
    }

    fun buildSendMessageCommand(
        room: SwarmRoomSnapshot,
        targetAgent: String? = null,
        fromName: String = "phone",
    ): String? {
        val roomId = room.roomId?.takeIf { it.isNotBlank() } ?: return null
        val redisUrl = room.redisUrl?.takeIf { it.isNotBlank() } ?: "redis://127.0.0.1:6379/0"
        val keyPrefix = room.keyPrefix?.takeIf { it.isNotBlank() } ?: "swarm"
        val cleanFrom = fromName.trim().removePrefix("@").ifBlank { "phone" }
        val cleanTarget = targetAgent?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
        val toFlag = if (cleanTarget != null) " --to=${shellQuote("@$cleanTarget")}" else ""
        return """
            export PATH="${'$'}PATH:${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin"
            SWARM_BIN=${'$'}(command -v swarm 2>/dev/null || ([ -x "${'$'}HOME/.local/bin/swarm" ] && echo "${'$'}HOME/.local/bin/swarm"))
            [ -z "${'$'}SWARM_BIN" ] && { echo "swarm CLI not found" >&2; exit 127; }
            SWARM_REDIS_URL=${shellQuote(redisUrl)} SWARM_KEY_PREFIX=${shellQuote(keyPrefix)} "${'$'}SWARM_BIN" --room=${shellQuote(roomId)} send --from=${shellQuote(cleanFrom)}$toFlag -
        """.trimIndent()
    }

    fun buildFetchWorkerLogsCommand(
        room: SwarmRoomSnapshot,
        agentName: String,
        lines: Int = 80,
    ): String? {
        val roomId = room.roomId?.takeIf { it.isNotBlank() } ?: return null
        val cleanAgent = agentName.trim().removePrefix("@").takeIf { it.isNotEmpty() } ?: return null
        val redisUrl = room.redisUrl?.takeIf { it.isNotBlank() } ?: "redis://127.0.0.1:6379/0"
        val keyPrefix = room.keyPrefix?.takeIf { it.isNotBlank() } ?: "swarm"
        val boundedLines = lines.coerceIn(1, 500)
        return """
            export PATH="${'$'}PATH:${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin"
            SWARM_BIN=${'$'}(command -v swarm 2>/dev/null || ([ -x "${'$'}HOME/.local/bin/swarm" ] && echo "${'$'}HOME/.local/bin/swarm"))
            [ -z "${'$'}SWARM_BIN" ] && exit 0
            SWARM_REDIS_URL=${shellQuote(redisUrl)} SWARM_KEY_PREFIX=${shellQuote(keyPrefix)} "${'$'}SWARM_BIN" --room=${shellQuote(roomId)} logs -n $boundedLines ${shellQuote(cleanAgent)} 2>&1
        """.trimIndent()
    }

    fun parseDiscoveredRooms(output: String): List<SwarmRoomSnapshot> {
        val rooms = mutableListOf<SwarmRoomSnapshot>()
        val headerRegex = Regex("""^===REDIS:(\S+)\s+PREFIX:(\S+)===$""")
        var currentUrl: String? = null
        var currentPrefix: String? = null
        val payloadBuf = StringBuilder()

        fun flushSection() {
            val url = currentUrl ?: return
            val pref = currentPrefix ?: return
            val raw = payloadBuf.toString().trim()
            payloadBuf.clear()
            if (raw.isEmpty() || !raw.startsWith("[")) return

            val arr = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return
            for (el in arr) {
                val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
                val roomId = obj.str("room") ?: continue
                val title = obj.str("title").orEmpty()
                val present = obj["present"]?.jsonPrimitive?.intOrNull ?: 0
                val working = obj["working"]?.jsonPrimitive?.intOrNull ?: 0
                val blocked = obj["blocked"]?.jsonPrimitive?.intOrNull ?: 0
                val messages = obj["messages"]?.jsonPrimitive?.intOrNull ?: 0
                val stalled = obj["stalled"]?.jsonPrimitive?.booleanOrNull ?: false
                val lastActivityMs = obj["last_activity_ms"]?.jsonPrimitive?.longOrNull ?: 0L

                rooms.add(
                    SwarmRoomSnapshot(
                        brain = "cli:$url:$pref:$roomId",
                        swarmDir = "$pref:$roomId",
                        title = title.ifBlank { roomId },
                        rev = messages,
                        head = messages,
                        sourceKind = "swarm_cli",
                        redisUrl = url,
                        keyPrefix = pref,
                        roomId = roomId,
                        summaryPresent = present,
                        summaryWorking = working,
                        summaryBlocked = blocked,
                        summaryMessages = messages,
                        summaryStalled = stalled,
                        lastActivityMs = lastActivityMs,
                    ),
                )
            }
        }

        for (line in output.lines()) {
            val match = headerRegex.matchEntire(line.trim())
            if (match != null) {
                flushSection()
                currentUrl = match.groupValues[1]
                currentPrefix = match.groupValues[2]
            } else {
                payloadBuf.append(line).append('\n')
            }
        }
        flushSection()

        return rooms.sortedByDescending { it.lastActivityMs }
    }

    fun parseRoomDetail(room: SwarmRoomSnapshot, output: String): SwarmRoomSnapshot {
        val rosterIdx = output.indexOf("===ROSTER===")
        val tailIdx = output.indexOf("===TAIL===")
        val rosterRaw = if (rosterIdx >= 0) {
            val start = rosterIdx + "===ROSTER===".length
            val end = if (tailIdx > start) tailIdx else output.length
            output.substring(start, end).trim()
        } else {
            ""
        }
        val tailRaw = if (tailIdx >= 0) {
            output.substring(tailIdx + "===TAIL===".length).trim()
        } else {
            ""
        }

        val posts = mutableListOf<SwarmBoardPost>()
        val postCounts = mutableMapOf<String, Int>()
        var seqCounter = 0
        for (line in tailRaw.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("{")) continue
            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: continue
            seqCounter += 1
            val id = obj.str("id").orEmpty()
            val sender = obj.str("from").orEmpty()
            val recipients = obj.str("to").orEmpty()
            val body = obj.str("body").orEmpty()
            val topic = obj.str("topic")
            val kind = obj.str("kind")
            val replyTo = obj.str("reply_to")
            if (sender.isNotBlank()) {
                postCounts[sender] = (postCounts[sender] ?: 0) + 1
            }
            posts.add(
                SwarmBoardPost(
                    seq = seqCounter,
                    rev = seqCounter,
                    streamId = id,
                    agent = sender,
                    from = sender,
                    to = recipients,
                    text = body,
                    body = body,
                    topic = topic,
                    channel = topic ?: "main",
                    kind = kind,
                    replyTo = replyTo,
                    time = formatStreamIdTime(id),
                ),
            )
        }

        val members = mutableListOf<SwarmMember>()
        if (rosterRaw.startsWith("[")) {
            val arr = runCatching { json.parseToJsonElement(rosterRaw).jsonArray }.getOrNull()
            if (arr != null) {
                for (el in arr) {
                    val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
                    val name = obj.str("agent") ?: continue
                    val present = obj["present"]?.jsonPrimitive?.booleanOrNull ?: false
                    val rawState = obj.str("state")?.lowercase()
                    val isKilled = !present || rawState == "retired"
                    val isBlocked = rawState == "blocked"
                    val status = when {
                        isKilled -> "killed"
                        isBlocked -> "error"
                        rawState == "working" -> "working"
                        else -> "waiting"
                    }
                    val role = obj.str("role")?.ifBlank { null }
                        ?: if (name == "coordinator") "coordinator" else "worker"
                    members.add(
                        SwarmMember(
                            name = name,
                            role = role,
                            model = obj.str("model"),
                            harness = obj.str("harness"),
                            track = obj.str("track"),
                            status = status,
                            isKilled = isKilled,
                            isStuck = isBlocked,
                            verified = obj["verified"]?.jsonPrimitive?.booleanOrNull ?: false,
                            posts = postCounts[name] ?: 0,
                            activity = obj.str("doing"),
                            updatedAt = obj.str("state_at"),
                        ),
                    )
                }
            }
        }

        // If roster was empty (e.g. finished/quiet workers) but posts exist, synthesize authors so Hive/Cards aren't blank
        val resolvedMembers = if (members.isEmpty() && postCounts.isNotEmpty()) {
            postCounts.entries.map { (author, count) ->
                SwarmMember(
                    name = author,
                    role = if (author == "coordinator") "coordinator" else "worker",
                    status = "waiting",
                    posts = count,
                )
            }
        } else {
            members
        }

        val latestActivityMs = posts.lastOrNull()?.streamId
            ?.substringBefore('-')
            ?.toLongOrNull()
            ?.takeIf { it > 1_000_000_000_000L }
            ?: room.lastActivityMs

        return room.copy(
            rev = maxOf(room.rev, posts.size),
            head = maxOf(room.head, posts.size),
            members = resolvedMembers,
            posts = posts,
            summaryMessages = maxOf(room.summaryMessages, posts.size),
            lastActivityMs = latestActivityMs,
        )
    }

    private fun JsonObject.str(key: String): String? {
        val el = this[key] ?: return null
        if (el is JsonNull) return null
        return el.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
    }

    private fun formatStreamIdTime(streamId: String): String? {
        val ms = streamId.substringBefore('-').toLongOrNull() ?: return null
        if (ms < 1_000_000_000_000L) return null
        return runCatching {
            SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
        }.getOrNull()
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"
}
