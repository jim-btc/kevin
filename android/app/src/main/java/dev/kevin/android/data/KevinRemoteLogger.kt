package dev.kevin.android.data

import dev.kevin.android.ssh.SshSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.ArrayDeque

@Serializable
data class RemoteLogRecord(
    val ts: String,
    val level: String,
    val cat: String,
    val msg: String,
    val fields: Map<String, String> = emptyMap(),
)

/**
 * Lightweight, thread-safe structured NDJSON diagnostic logger and remote Mac log streamer.
 *
 * Buffers up to [MAX_BUFFERED_EVENTS] redacted NDJSON records in memory and streams batches
 * of up to [MAX_FLUSH_BATCH] lines to `~/.kevin/logs/android-YYYY-MM-DD.jsonl` over SSH stdin.
 */
class KevinRemoteLogger(
    private val clock: () -> Instant = { Instant.now() },
    initialEnabled: Boolean = true,
) {
    private data class BufferedEvent(
        val utcDate: String,
        val line: String,
    )

    private val bufferLock = Any()
    private val flushMutex = Mutex()
    private val buffer = ArrayDeque<BufferedEvent>(MAX_BUFFERED_EVENTS)
    private var enabled: Boolean = initialEnabled

    /**
     * Records a structured diagnostic event into the in-memory ring buffer.
     * Scrubs secrets (private key blocks, sensitive field keys, and bearer tokens)
     * before buffering. Never throws and never performs blocking I/O.
     */
    fun log(
        level: String,
        category: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        runCatching {
            val now = clock()
            val timestamp = DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(ChronoUnit.SECONDS))
            val utcDate = UTC_DATE_FORMATTER.format(now)
            val normalizedLevel = level.trim().uppercase().ifBlank { LEVEL_INFO }
            val normalizedCategory = category.trim().lowercase().ifBlank { "app" }
            val safeMessage = truncate(redactText(message), MAX_MESSAGE_LENGTH)
            val safeFields = sanitizeFields(fields)

            val record = RemoteLogRecord(
                ts = timestamp,
                level = normalizedLevel,
                cat = normalizedCategory,
                msg = safeMessage,
                fields = safeFields,
            )
            val jsonLine = ndjson.encodeToString(record)

            synchronized(bufferLock) {
                val cap = if (enabled) MAX_BUFFERED_EVENTS else DISABLED_TAIL_CAP
                while (buffer.size >= cap) {
                    buffer.removeFirst()
                }
                buffer.addLast(BufferedEvent(utcDate = utcDate, line = jsonLine))
            }
        }
    }

    /**
     * Enables or disables remote streaming. When disabled, trims the buffer to a tiny
     * in-memory tail ([DISABLED_TAIL_CAP]) and prevents [flushToHost] from emitting SSH traffic.
     */
    fun setEnabled(enabled: Boolean) {
        synchronized(bufferLock) {
            this.enabled = enabled
            if (!enabled) {
                while (buffer.size > DISABLED_TAIL_CAP) {
                    buffer.removeFirst()
                }
            }
        }
    }

    fun isEnabled(): Boolean = synchronized(bufferLock) { enabled }

    fun bufferedCount(): Int = synchronized(bufferLock) { buffer.size }

    /**
     * Builds a safe POSIX shell command that creates `~/.kevin/logs` (`0700`) and appends
     * stdin to `~/.kevin/logs/android-$utcDate.jsonl` (`0600`).
     *
     * @throws IllegalArgumentException if [utcDate] does not match `^\d{4}-\d{2}-\d{2}$`.
     */
    fun buildRemoteAppendCommand(utcDate: String): String =
        Companion.buildRemoteAppendCommand(utcDate)

    /**
     * Drains up to [MAX_FLUSH_BATCH] queued NDJSON lines and pipes them over [execStdin].
     * If flushing fails or throws, unsent lines are restored at the head of the queue
     * while respecting the ring buffer capacity.
     *
     * @return the number of lines successfully flushed.
     */
    suspend fun flushToHost(
        execStdin: suspend (command: String, stdinBytes: ByteArray) -> Boolean,
    ): Int = flushMutex.withLock {
        val batch: List<BufferedEvent> = synchronized(bufferLock) {
            if (!enabled || buffer.isEmpty()) return@withLock 0
            val count = minOf(MAX_FLUSH_BATCH, buffer.size)
            List(count) { buffer.removeFirst() }
        }

        val groups = groupByConsecutiveDate(batch)
        var sentTotal = 0

        for ((idx, group) in groups.withIndex()) {
            val utcDate = group.first().utcDate
            val cmd = runCatching { buildRemoteAppendCommand(utcDate) }.getOrNull()
            val payload = group.joinToString(separator = "\n", postfix = "\n") { it.line }
                .toByteArray(Charsets.UTF_8)

            val succeeded = if (cmd == null) {
                false
            } else {
                try {
                    execStdin(cmd, payload)
                } catch (ce: CancellationException) {
                    requeueAtHead(groups.drop(idx).flatten())
                    throw ce
                } catch (_: Throwable) {
                    false
                }
            }

            if (!succeeded) {
                requeueAtHead(groups.drop(idx).flatten())
                return@withLock sentTotal
            }
            sentTotal += group.size
        }

        sentTotal
    }

    /**
     * Convenience overload that streams pending log lines using [SshSessionManager.execOneShot].
     */
    suspend fun flushToHost(
        ssh: SshSessionManager,
        timeoutMs: Long = 10_000L,
    ): Int = flushToHost { command, stdinBytes ->
        runCatching {
            ssh.execOneShot(command, timeoutMs = timeoutMs, stdinBytes = stdinBytes).exitCode == 0
        }.getOrDefault(false)
    }

    /**
     * Returns up to [limit] most recent formatted NDJSON lines in chronological order.
     */
    fun recentLines(limit: Int = 50): List<String> {
        if (limit <= 0) return emptyList()
        return synchronized(bufferLock) {
            val count = buffer.size
            if (count == 0) return@synchronized emptyList()
            val skip = (count - limit).coerceAtLeast(0)
            buffer.asSequence().drop(skip).map { it.line }.toList()
        }
    }

    private fun requeueAtHead(unsent: List<BufferedEvent>) {
        if (unsent.isEmpty()) return
        synchronized(bufferLock) {
            val cap = if (enabled) MAX_BUFFERED_EVENTS else DISABLED_TAIL_CAP
            val availableForUnsent = (cap - buffer.size).coerceAtLeast(0)
            val toRestore = if (unsent.size > availableForUnsent) {
                unsent.takeLast(availableForUnsent)
            } else {
                unsent
            }
            for (i in toRestore.lastIndex downTo 0) {
                buffer.addFirst(toRestore[i])
            }
            while (buffer.size > cap) {
                buffer.removeFirst()
            }
        }
    }

    private fun groupByConsecutiveDate(events: List<BufferedEvent>): List<List<BufferedEvent>> {
        if (events.isEmpty()) return emptyList()
        val groups = mutableListOf<MutableList<BufferedEvent>>()
        var currentDate = events.first().utcDate
        var currentGroup = mutableListOf<BufferedEvent>()
        for (event in events) {
            if (event.utcDate != currentDate) {
                groups.add(currentGroup)
                currentDate = event.utcDate
                currentGroup = mutableListOf(event)
            } else {
                currentGroup.add(event)
            }
        }
        groups.add(currentGroup)
        return groups
    }

    companion object {
        const val MAX_BUFFERED_EVENTS = 500
        const val DISABLED_TAIL_CAP = 20
        const val MAX_FLUSH_BATCH = 100
        const val MAX_MESSAGE_LENGTH = 8_192
        const val MAX_FIELD_VALUE_LENGTH = 4_096

        const val REDACTED = "[REDACTED]"
        const val REDACTED_PRIVATE_KEY = "[REDACTED PRIVATE KEY]"

        const val LEVEL_INFO = "INFO"
        const val LEVEL_WARN = "WARN"
        const val LEVEL_ERROR = "ERROR"

        const val CAT_SSH = "ssh"
        const val CAT_FAST_EDGE = "fast-edge"
        const val CAT_CMUX = "cmux"
        const val CAT_KEVIND = "kevind"
        const val CAT_CHAT = "chat"
        const val CAT_PROMPT = "prompt"

        private val ndjson = Json { encodeDefaults = true }
        private val UTC_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val UTC_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)

        private val PRIVATE_KEY_BLOCK_REGEX = Regex(
            pattern = "-----BEGIN [A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?-----",
            options = setOf(RegexOption.IGNORE_CASE),
        )
        private val PRIVATE_KEY_UNCLOSED_REGEX = Regex(
            pattern = "-----BEGIN [A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?-----[\\s\\S]*$",
            options = setOf(RegexOption.IGNORE_CASE),
        )
        private val BEARER_OR_BASIC_REGEX = Regex(
            pattern = "\\b(Bearer|Basic)\\s+(?!\\[REDACTED\\])[^\\s,;'\")\\]}]+",
            options = setOf(RegexOption.IGNORE_CASE),
        )
        private val INLINE_SECRET_KV_REGEX = Regex(
            pattern = "\\b(password|passwd|passphrase|secret|token|access_token|refresh_token|api_key|apikey|authorization)\\b(\\s*[:=]\\s*)(?!\\[REDACTED\\])(?!Bearer\\s+\\[REDACTED\\])(?!Basic\\s+\\[REDACTED\\])(\"[^\"]*\"|'[^']*'|[^\\s,;]+)",
            options = setOf(RegexOption.IGNORE_CASE),
        )

        fun buildRemoteAppendCommand(utcDate: String): String {
            require(UTC_DATE_REGEX.matches(utcDate)) {
                "Invalid UTC date '$utcDate': expected YYYY-MM-DD"
            }
            val logsDir = "\"\$HOME/.kevin/logs\""
            val logFile = "\"\$HOME/.kevin/logs/android-$utcDate.jsonl\""
            return "umask 077 && mkdir -p $logsDir && chmod 700 $logsDir && touch $logFile && chmod 600 $logFile && cat >> $logFile"
        }

        fun sanitizeFields(fields: Map<String, String>): Map<String, String> {
            if (fields.isEmpty()) return emptyMap()
            val sanitized = LinkedHashMap<String, String>(fields.size)
            for ((rawKey, rawValue) in fields) {
                val key = rawKey.trim()
                if (key.isEmpty()) continue
                sanitized[key] = if (isSensitiveFieldKey(key)) {
                    REDACTED
                } else {
                    truncate(redactText(rawValue), MAX_FIELD_VALUE_LENGTH)
                }
            }
            return sanitized
        }

        fun isSensitiveFieldKey(key: String): Boolean {
            val lower = key.trim().lowercase()
            if (lower.isEmpty()) return false
            if (
                lower.contains("password") ||
                lower.contains("passwd") ||
                lower.contains("passphrase") ||
                lower.contains("secret") ||
                lower.contains("authorization") ||
                lower.contains("private_key") ||
                lower.contains("privatekey") ||
                lower.contains("api_key") ||
                lower.contains("apikey")
            ) {
                return true
            }
            val segments = splitKeySegments(key)
            return "token" in segments &&
                "count" !in segments &&
                "total" !in segments &&
                "limit" !in segments &&
                "usage" !in segments
        }

        fun redactText(input: String): String {
            if (input.isEmpty()) return input
            var out = PRIVATE_KEY_BLOCK_REGEX.replace(input, REDACTED_PRIVATE_KEY)
            out = PRIVATE_KEY_UNCLOSED_REGEX.replace(out, REDACTED_PRIVATE_KEY)
            out = BEARER_OR_BASIC_REGEX.replace(out) { match ->
                "${match.groupValues[1]} $REDACTED"
            }
            out = INLINE_SECRET_KV_REGEX.replace(out) { match ->
                "${match.groupValues[1]}${match.groupValues[2]}$REDACTED"
            }
            return out
        }

        private fun splitKeySegments(key: String): List<String> {
            if (key.isEmpty()) return emptyList()
            val segments = mutableListOf<String>()
            val current = StringBuilder()
            for (ch in key) {
                if (!ch.isLetterOrDigit()) {
                    if (current.isNotEmpty()) {
                        segments.add(current.toString().lowercase())
                        current.setLength(0)
                    }
                } else if (ch.isUpperCase() && current.isNotEmpty() && current.last().isLowerCase()) {
                    segments.add(current.toString().lowercase())
                    current.setLength(0)
                    current.append(ch)
                } else {
                    current.append(ch)
                }
            }
            if (current.isNotEmpty()) {
                segments.add(current.toString().lowercase())
            }
            return segments
        }

        private fun truncate(value: String, maxLength: Int): String =
            if (value.length <= maxLength) value else value.take(maxLength) + "…"
    }
}
