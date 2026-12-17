package dev.kevin.android.ssh

import dev.kevin.android.model.SwarmBoardPost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single message decoded from a live `swarm --json watch` NDJSON stream.
 */
data class SwarmBoardMessage(
    val id: String = "",
    val seq: Int = 0,
    val sender: String = "",
    val recipients: String = "",
    val text: String = "",
    val ts: String? = null,
    val topic: String? = null,
    val kind: String? = null,
    val replyTo: String? = null,
    val mentions: List<String> = emptyList(),
) {
    val author: String get() = sender
    val body: String get() = text
    val message: String get() = text

    fun toSwarmBoardPost(seqFallback: Int = seq): SwarmBoardPost {
        val resolvedSeq = if (seq > 0) seq else seqFallback
        return SwarmBoardPost(
            seq = resolvedSeq,
            rev = resolvedSeq,
            streamId = id,
            agent = sender,
            text = text,
            time = ts,
            kind = kind,
            channel = topic?.takeIf { it.isNotBlank() } ?: "main",
            author = sender,
            from = sender,
            to = recipients,
            body = text,
            message = text,
            topic = topic,
            replyTo = replyTo,
            ts = ts,
        )
    }
}

/**
 * Builds the shell command to run `<cli> --room='<roomId>' --json watch -n <count>`,
 * auto-resolving `swarm` or `pvt-swarm` if [cliPath] is blank.
 */
fun buildWatchCommand(
    cliPath: String,
    roomId: String,
    count: Int = 60,
): String = SwarmWatchStream.buildWatchCommand(cliPath = cliPath, roomId = roomId, count = count)

/**
 * Parses one NDJSON line emitted by `swarm --json watch`, returning `null` for blank,
 * malformed, or heartbeat/non-message lines.
 */
fun parseWatchLine(line: String): SwarmBoardMessage? = SwarmWatchStream.parseWatchLine(line)

/**
 * Persistent live `swarm watch` NDJSON streamer over [SshSessionManager.openExecStream].
 *
 * Inspired by upstream `SwarmRoomsClient.swift` and `SwarmHiveStore.swift`: keeps one
 * exec channel open per room and cleanly tears down both the channel and coroutine on [stop].
 */
class SwarmWatchStream(
    private val ssh: SshSessionManager,
    private val scope: CoroutineScope,
) {
    private class WatchSession(
        val stopped: AtomicBoolean = AtomicBoolean(false),
    ) {
        @Volatile
        var stream: ExecStream? = null
    }

    private val lock = Any()

    @Volatile
    private var watchJob: Job? = null

    @Volatile
    private var activeSession: WatchSession? = null

    val isWatching: Boolean
        get() = watchJob?.isActive == true

    /**
     * Starts streaming live board messages for [roomId]. Calling while already watching
     * stops the previous stream first.
     */
    fun startWatching(
        cliPath: String,
        roomId: String,
        onMessage: (SwarmBoardMessage) -> Unit,
        onDisconnected: (Throwable?) -> Unit,
    ) {
        val command = buildWatchCommand(cliPath = cliPath, roomId = roomId)
        stop()

        val session = WatchSession()
        val job = scope.launch(Dispatchers.IO) {
            var disconnectError: Throwable? = null
            try {
                val stream = ssh.openExecStream(command)
                if (!isActive || session.stopped.get()) {
                    runCatching { stream.close() }
                    return@launch
                }
                session.stream = stream
                consumeInputStream(
                    input = stream.input,
                    isActive = { isActive && !session.stopped.get() },
                    onMessage = onMessage,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                disconnectError = err
            } finally {
                runCatching { session.stream?.close() }
                session.stream = null
                synchronized(lock) {
                    if (activeSession === session) {
                        activeSession = null
                        watchJob = null
                    }
                }
                if (!session.stopped.get()) {
                    onDisconnected(disconnectError)
                }
            }
        }

        synchronized(lock) {
            activeSession = session
            watchJob = job
        }
    }

    /**
     * Cleanly closes any active [ExecStream] and cancels the reader coroutine without
     * invoking `onDisconnected`.
     */
    fun stop() {
        val previousSession: WatchSession?
        val previousJob: Job?
        synchronized(lock) {
            previousSession = activeSession
            previousJob = watchJob
            activeSession = null
            watchJob = null
        }
        previousSession?.stopped?.set(true)
        runCatching { previousSession?.stream?.close() }
        previousJob?.cancel()
    }

    internal fun consumeInputStream(
        input: InputStream,
        isActive: () -> Boolean,
        onMessage: (SwarmBoardMessage) -> Unit,
    ) {
        BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
            while (isActive()) {
                val line = reader.readLine() ?: break
                if (!isActive()) break
                parseWatchLine(line)?.let(onMessage)
            }
        }
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private val HEARTBEAT_KINDS = setOf("heartbeat", "ping", "keepalive")

        /**
         * Resolves `swarm` or `pvt-swarm` from PATH or `$HOME/.local/bin` without starting a server.
         */
        fun buildResolveCliCommand(): String = """
            export PATH="${'$'}PATH:${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin"
            command -v swarm 2>/dev/null || command -v pvt-swarm 2>/dev/null || ([ -x "${'$'}HOME/.local/bin/swarm" ] && echo "${'$'}HOME/.local/bin/swarm") || ([ -x "${'$'}HOME/.local/bin/pvt-swarm" ] && echo "${'$'}HOME/.local/bin/pvt-swarm")
        """.trimIndent()

        fun buildWatchCommand(
            cliPath: String,
            roomId: String,
            count: Int = 60,
            redisUrl: String? = null,
            keyPrefix: String? = null,
        ): String {
            val trimmedRoom = roomId.trim()
            require(trimmedRoom.isNotEmpty() && '\u0000' !in trimmedRoom) {
                "Room ID must be non-empty"
            }
            val boundedCount = count.coerceIn(1, 500)
            val trimmedCli = cliPath.trim()
            require('\u0000' !in trimmedCli) { "CLI path contains NUL byte" }

            val envPrefix = buildString {
                redisUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { url ->
                    append("SWARM_REDIS_URL=").append(shellQuote(url)).append(' ')
                }
                keyPrefix?.trim()?.takeIf { it.isNotEmpty() }?.let { prefix ->
                    append("SWARM_KEY_PREFIX=").append(shellQuote(prefix)).append(' ')
                }
            }
            val quotedRoom = shellQuote(trimmedRoom)
            val pathExport = "export PATH=\"\${'$'}PATH:\${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin\""

            return if (trimmedCli.isNotEmpty()) {
                "$pathExport; $envPrefix${shellQuote(trimmedCli)} --room=$quotedRoom --json watch -n $boundedCount"
            } else {
                """
                    $pathExport
                    SWARM_BIN=${'$'}(command -v swarm 2>/dev/null || command -v pvt-swarm 2>/dev/null || ([ -x "${'$'}HOME/.local/bin/swarm" ] && echo "${'$'}HOME/.local/bin/swarm") || ([ -x "${'$'}HOME/.local/bin/pvt-swarm" ] && echo "${'$'}HOME/.local/bin/pvt-swarm"))
                    [ -z "${'$'}SWARM_BIN" ] && exit 127
                    $envPrefix"${'$'}SWARM_BIN" --room=$quotedRoom --json watch -n $boundedCount
                """.trimIndent()
            }
        }

        fun parseWatchLine(line: String): SwarmBoardMessage? {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null

            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
            if (isHeartbeatOrControlNoise(obj)) return null

            val rawId = obj.str("id") ?: obj.str("stream_id") ?: obj.str("streamId")
            val seqValue = obj.int("seq") ?: obj.int("rev") ?: rawId?.toIntOrNull() ?: 0
            val resolvedId = rawId ?: seqValue.takeIf { it > 0 }?.toString() ?: ""

            val sender = obj.str("sender")
                ?: obj.str("author")
                ?: obj.str("from")
                ?: obj.str("agent")
                ?: ""
            val recipients = obj.str("to") ?: obj.str("recipients") ?: ""
            val text = obj.rawText("text")
                ?: obj.rawText("body")
                ?: obj.rawText("message")
                ?: ""
            val ts = obj.strOrNumber("ts")
                ?: obj.strOrNumber("timestamp")
                ?: obj.str("time")
            val topic = obj.str("topic") ?: obj.str("channel")
            val kind = obj.str("kind")
            val replyTo = obj.str("reply_to") ?: obj.str("replyTo")
            val mentions = parseMentions(obj)

            if (sender.isBlank() && text.isBlank()) return null

            return SwarmBoardMessage(
                id = resolvedId,
                seq = seqValue,
                sender = sender,
                recipients = recipients,
                text = text,
                ts = ts,
                topic = topic,
                kind = kind,
                replyTo = replyTo,
                mentions = mentions,
            )
        }

        private fun isHeartbeatOrControlNoise(obj: JsonObject): Boolean {
            val marker = (obj.str("type") ?: obj.str("event") ?: obj.str("kind"))?.lowercase()
            if (marker != null && marker in HEARTBEAT_KINDS) return true
            val hbFlag = (obj["heartbeat"] as? JsonPrimitive)?.booleanOrNull
            if (hbFlag == true) return true
            if ("ping" in obj && obj.str("text") == null && obj.str("body") == null && obj.str("message") == null) {
                return true
            }
            return false
        }

        private fun parseMentions(obj: JsonObject): List<String> {
            val el = obj["mentions"] ?: return emptyList()
            if (el is JsonNull) return emptyList()
            return when (el) {
                is JsonArray -> el.mapNotNull { item ->
                    (item as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                }
                is JsonPrimitive -> el.contentOrNull
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList()
                else -> emptyList()
            }
        }

        private fun JsonObject.str(key: String): String? {
            val el = this[key] as? JsonPrimitive ?: return null
            if (el is JsonNull) return null
            return el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        }

        private fun JsonObject.rawText(key: String): String? {
            val el = this[key] as? JsonPrimitive ?: return null
            if (el is JsonNull) return null
            val value = el.contentOrNull ?: return null
            if (value == "null" && el.isString.not()) return null
            return value.takeIf { it.isNotEmpty() }
        }

        private fun JsonObject.strOrNumber(key: String): String? {
            val el = this[key] as? JsonPrimitive ?: return null
            if (el is JsonNull) return null
            return el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        }

        private fun JsonObject.int(key: String): Int? {
            val el = this[key] as? JsonPrimitive ?: return null
            return el.intOrNull
        }

        private fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\\''") + "'"
    }
}
