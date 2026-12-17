package dev.kevin.android.data

import android.content.Context
import dev.kevin.android.model.ProjectedTranscriptRow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Crash-safe, append-only local disk cache for projected Chat transcripts
 * (`ProjectedTranscriptRow`), keyed by `SHA-256("$hostId|$transcriptPath").ndjson`.
 *
 * Designed so opening any cached Chat session renders immediately before `kevind`
 * catches up, while live tail deltas append in O(delta) without rewriting the file
 * until compaction threshold is exceeded.
 */
class ChatTranscriptDiskCache(
    private val cacheRootDir: File,
) {
    private data class KeyState(
        val maxSeq: Int?,
        val lineCount: Int,
    )

    private data class ReadResult(
        val rows: List<ProjectedTranscriptRow>,
        val lineCount: Int,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private val adminLock = Any()
    private val hostIndexLock = Any()
    private val keyLocks = ConcurrentHashMap<String, Any>()
    private val keyStates = ConcurrentHashMap<String, KeyState>()
    private val accessCounter = AtomicLong(0L)
    private val accessOrder = ConcurrentHashMap<String, Long>()
    private val hostKeys = ConcurrentHashMap<String, MutableSet<String>>()

    private val hostDir: File
        get() = File(cacheRootDir, ".hosts")

    /**
     * Loads all valid cached rows for `(hostId, transcriptPath)`.
     * Tolerates blank or truncated/corrupt trailing NDJSON lines, deduplicates by
     * `seq` keeping the latest occurrence, and returns rows sorted by `seq` ascending.
     */
    fun loadRows(hostId: String, transcriptPath: String): List<ProjectedTranscriptRow> {
        val keyHash = cacheKey(hostId, transcriptPath)
        val file = ndjsonFile(keyHash)
        synchronized(lockFor(keyHash)) {
            if (!file.isFile) {
                keyStates.remove(keyHash)
                return emptyList()
            }
            val parsed = readNdjsonFile(file)
            keyStates[keyHash] = KeyState(
                maxSeq = parsed.rows.lastOrNull()?.seq,
                lineCount = parsed.lineCount,
            )
            touchAccess(keyHash, file)
            return parsed.rows
        }
    }

    /**
     * Replaces the cached transcript for `(hostId, transcriptPath)`, keeping at most
     * the latest [MAX_ROWS_PER_FILE] rows sorted by `seq` ascending, written
     * atomically via temp file + rename, then prunes LRU files above [MAX_CACHED_FILES].
     */
    fun replaceRows(hostId: String, transcriptPath: String, rows: List<ProjectedTranscriptRow>) {
        val keyHash = cacheKey(hostId, transcriptPath)
        val targetFile = ndjsonFile(keyHash)
        var shouldPrune = false
        synchronized(lockFor(keyHash)) {
            val normalized = normalizeForReplace(rows)
            if (normalized.isEmpty()) {
                targetFile.delete()
                keyStates.remove(keyHash)
                accessOrder.remove(keyHash)
                return
            }
            cacheRootDir.mkdirs()
            writeAtomically(targetFile, normalized)
            keyStates[keyHash] = KeyState(
                maxSeq = normalized.last().seq,
                lineCount = normalized.size,
            )
            touchAccess(keyHash, targetFile)
            registerHostKey(hostId, keyHash)
            shouldPrune = true
        }
        if (shouldPrune) {
            pruneLruIfNeeded()
        }
    }

    /**
     * Appends only rows whose `seq` is strictly greater than the cached max `seq`
     * in O(delta) without rewriting the file, compacting via atomic rewrite only
     * when total lines exceed [COMPACT_THRESHOLD_ROWS].
     */
    fun appendRows(hostId: String, transcriptPath: String, newRows: List<ProjectedTranscriptRow>) {
        if (newRows.isEmpty()) return
        val keyHash = cacheKey(hostId, transcriptPath)
        val targetFile = ndjsonFile(keyHash)
        var createdNewFile = false
        synchronized(lockFor(keyHash)) {
            if (!targetFile.isFile) {
                val normalized = normalizeForReplace(newRows)
                if (normalized.isEmpty()) return
                cacheRootDir.mkdirs()
                writeAtomically(targetFile, normalized)
                keyStates[keyHash] = KeyState(
                    maxSeq = normalized.last().seq,
                    lineCount = normalized.size,
                )
                touchAccess(keyHash, targetFile)
                registerHostKey(hostId, keyHash)
                createdNewFile = true
            } else {
                val state = keyStates[keyHash] ?: run {
                    val parsed = readNdjsonFile(targetFile)
                    KeyState(
                        maxSeq = parsed.rows.lastOrNull()?.seq,
                        lineCount = parsed.lineCount,
                    ).also { keyStates[keyHash] = it }
                }
                val currentMaxSeq = state.maxSeq
                val deltaBySeq = LinkedHashMap<Int, ProjectedTranscriptRow>()
                for (row in newRows) {
                    if (currentMaxSeq == null || row.seq > currentMaxSeq) {
                        deltaBySeq[row.seq] = row
                    }
                }
                if (deltaBySeq.isEmpty()) {
                    return
                }
                val delta = deltaBySeq.values.sortedBy { it.seq }
                val projectedLines = state.lineCount + delta.size
                if (projectedLines > COMPACT_THRESHOLD_ROWS) {
                    val existingRows = readNdjsonFile(targetFile).rows
                    val merged = normalizeForReplace(existingRows + delta)
                    if (merged.isEmpty()) {
                        targetFile.delete()
                        keyStates.remove(keyHash)
                        accessOrder.remove(keyHash)
                        return
                    }
                    writeAtomically(targetFile, merged)
                    keyStates[keyHash] = KeyState(
                        maxSeq = merged.last().seq,
                        lineCount = merged.size,
                    )
                    touchAccess(keyHash, targetFile)
                    registerHostKey(hostId, keyHash)
                } else {
                    val needsLeadingNewline = fileNeedsTrailingNewline(targetFile)
                    FileOutputStream(targetFile, true).bufferedWriter(Charsets.UTF_8).use { writer ->
                        if (needsLeadingNewline) {
                            writer.write("\n")
                        }
                        for (row in delta) {
                            writer.write(json.encodeToString(row))
                            writer.write("\n")
                        }
                        writer.flush()
                    }
                    keyStates[keyHash] = KeyState(
                        maxSeq = delta.last().seq,
                        lineCount = projectedLines,
                    )
                    touchAccess(keyHash, targetFile)
                    registerHostKey(hostId, keyHash)
                }
            }
        }
        if (createdNewFile) {
            pruneLruIfNeeded()
        }
    }

    /** Deletes all cached transcript files associated with [hostId]. */
    fun clearHost(hostId: String) {
        val hostHash = sha256Hex(hostId)
        synchronized(adminLock) {
            val keysToDelete = synchronized(hostIndexLock) {
                val set = hostKeys[hostHash] ?: loadHostKeysFromDisk(hostHash)
                set.toList().sorted()
            }
            for (keyHash in keysToDelete) {
                synchronized(lockFor(keyHash)) {
                    ndjsonFile(keyHash).delete()
                    keyStates.remove(keyHash)
                    accessOrder.remove(keyHash)
                }
            }
            synchronized(hostIndexLock) {
                hostKeys.remove(hostHash)
                File(hostDir, "$hostHash.keys").delete()
            }
        }
    }

    /** Deletes all cached transcript files and host index metadata. */
    fun clearAll() {
        synchronized(adminLock) {
            val files = cacheRootDir.listFiles()?.toList().orEmpty()
            val ndjsonHashes = files
                .filter { it.isFile && it.name.endsWith(NDJSON_SUFFIX) }
                .map { it.name.removeSuffix(NDJSON_SUFFIX) }
                .sorted()
            for (keyHash in ndjsonHashes) {
                synchronized(lockFor(keyHash)) {
                    ndjsonFile(keyHash).delete()
                    keyStates.remove(keyHash)
                    accessOrder.remove(keyHash)
                }
            }
            files.filter { it.isFile && it.name.endsWith(TEMP_SUFFIX) }.forEach { it.delete() }
            keyStates.clear()
            accessOrder.clear()
            synchronized(hostIndexLock) {
                hostKeys.clear()
                hostDir.listFiles()?.forEach { it.delete() }
                hostDir.delete()
            }
        }
    }

    private fun lockFor(keyHash: String): Any = keyLocks.computeIfAbsent(keyHash) { Any() }

    private fun ndjsonFile(keyHash: String): File = File(cacheRootDir, "$keyHash$NDJSON_SUFFIX")

    private fun normalizeForReplace(rows: List<ProjectedTranscriptRow>): List<ProjectedTranscriptRow> {
        if (rows.isEmpty()) return emptyList()
        val bySeq = LinkedHashMap<Int, ProjectedTranscriptRow>(rows.size)
        for (row in rows) {
            bySeq[row.seq] = row
        }
        val sorted = bySeq.values.sortedBy { it.seq }
        return if (sorted.size > MAX_ROWS_PER_FILE) {
            sorted.subList(sorted.size - MAX_ROWS_PER_FILE, sorted.size)
        } else {
            sorted
        }
    }

    private fun readNdjsonFile(file: File): ReadResult {
        val bySeq = LinkedHashMap<Int, ProjectedTranscriptRow>()
        var lineCount = 0
        runCatching {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        lineCount++
                        val row = runCatching {
                            json.decodeFromString<ProjectedTranscriptRow>(trimmed)
                        }.getOrNull()
                        if (row != null) {
                            bySeq[row.seq] = row
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        return ReadResult(
            rows = bySeq.values.sortedBy { it.seq },
            lineCount = lineCount,
        )
    }

    private fun writeAtomically(targetFile: File, rows: List<ProjectedTranscriptRow>) {
        val parent = targetFile.parentFile ?: cacheRootDir
        if (!parent.exists()) {
            parent.mkdirs()
        }
        val tempFile = File(parent, "${targetFile.name}.${UUID.randomUUID()}$TEMP_SUFFIX")
        try {
            FileOutputStream(tempFile).bufferedWriter(Charsets.UTF_8).use { writer ->
                for (row in rows) {
                    writer.write(json.encodeToString(row))
                    writer.write("\n")
                }
                writer.flush()
            }
            try {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun fileNeedsTrailingNewline(file: File): Boolean {
        val length = file.length()
        if (length <= 0L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(length - 1L)
                raf.read() != '\n'.code
            }
        }.getOrDefault(false)
    }

    private fun touchAccess(keyHash: String, file: File) {
        accessOrder[keyHash] = accessCounter.incrementAndGet()
        val now = System.currentTimeMillis()
        if (now > file.lastModified()) {
            file.setLastModified(now)
        }
    }

    private fun pruneLruIfNeeded() {
        synchronized(adminLock) {
            val ndjsonFiles = cacheRootDir.listFiles { file ->
                file.isFile && file.name.endsWith(NDJSON_SUFFIX)
            }?.toList().orEmpty()
            if (ndjsonFiles.size <= MAX_CACHED_FILES) return

            val excess = ndjsonFiles.size - MAX_CACHED_FILES
            val sortedOldestFirst = ndjsonFiles.sortedWith(
                compareBy<File>(
                    { it.lastModified() },
                    { accessOrder[it.name.removeSuffix(NDJSON_SUFFIX)] ?: 0L },
                    { it.name },
                )
            )
            val victims = sortedOldestFirst.take(excess)
            val evictedHashes = ArrayList<String>(victims.size)
            for (victim in victims) {
                val victimHash = victim.name.removeSuffix(NDJSON_SUFFIX)
                synchronized(lockFor(victimHash)) {
                    victim.delete()
                    keyStates.remove(victimHash)
                    accessOrder.remove(victimHash)
                }
                evictedHashes.add(victimHash)
            }
            if (evictedHashes.isNotEmpty()) {
                synchronized(hostIndexLock) {
                    val evictedSet = evictedHashes.toSet()
                    hostKeys.values.forEach { it.removeAll(evictedSet) }
                }
            }
        }
    }

    private fun registerHostKey(hostId: String, keyHash: String) {
        val hostHash = sha256Hex(hostId)
        synchronized(hostIndexLock) {
            val set = hostKeys.getOrPut(hostHash) { loadHostKeysFromDisk(hostHash) }
            if (set.add(keyHash)) {
                if (!hostDir.exists()) {
                    hostDir.mkdirs()
                }
                val idxFile = File(hostDir, "$hostHash.keys")
                FileOutputStream(idxFile, true).bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(keyHash)
                    writer.write("\n")
                    writer.flush()
                }
            }
        }
    }

    private fun loadHostKeysFromDisk(hostHash: String): MutableSet<String> {
        val idxFile = File(hostDir, "$hostHash.keys")
        if (!idxFile.isFile) return LinkedHashSet()
        return runCatching {
            idxFile.readLines(Charsets.UTF_8)
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toCollection(LinkedHashSet())
        }.getOrElse { LinkedHashSet() }
    }

    companion object {
        const val MAX_ROWS_PER_FILE = 500
        const val MAX_CACHED_FILES = 40
        const val COMPACT_THRESHOLD_ROWS = 750

        private const val NDJSON_SUFFIX = ".ndjson"
        private const val TEMP_SUFFIX = ".tmp"

        fun forContext(context: Context): ChatTranscriptDiskCache =
            ChatTranscriptDiskCache(File(context.filesDir, "chat_cache"))

        fun cacheKey(hostId: String, transcriptPath: String): String =
            sha256Hex("$hostId|$transcriptPath")

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
            val hex = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                hex.append(HEX_CHARS[v ushr 4])
                hex.append(HEX_CHARS[v and 0x0F])
            }
            return hex.toString()
        }

        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
