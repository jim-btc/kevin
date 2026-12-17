package dev.kevin.android

import dev.kevin.android.data.ChatTranscriptDiskCache
import dev.kevin.android.model.BlobRef
import dev.kevin.android.model.ImageRefWire
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.model.ToolSummaryWire
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ChatTranscriptDiskCacheTest {

    private lateinit var tempDir: File
    private lateinit var cache: ChatTranscriptDiskCache

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("chat-transcript-cache-test-").toFile()
        cache = ChatTranscriptDiskCache(tempDir)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun coldMissReturnsEmptyListAndCreatesNoFiles() {
        val rows = cache.loadRows("host-1", "/home/dev/project/session.jsonl")
        assertTrue(rows.isEmpty())
        val ndjsonFiles = tempDir.listFiles { f -> f.name.endsWith(".ndjson") }?.toList().orEmpty()
        assertTrue(ndjsonFiles.isEmpty())
    }

    @Test
    fun cacheKeyUsesSha256OfHostAndPath() {
        val hostId = "host-alpha"
        val path = "/home/dev/.claude/projects/demo/session.jsonl"
        val expectedHash = sha256Hex("$hostId|$path")

        assertEquals(expectedHash, ChatTranscriptDiskCache.cacheKey(hostId, path))

        cache.replaceRows(hostId, path, listOf(sampleRow(seq = 1, text = "hello")))

        val expectedFile = File(tempDir, "$expectedHash.ndjson")
        assertTrue("Expected cache file at ${expectedFile.name}", expectedFile.isFile)
        assertFalse(expectedFile.name.contains(hostId))
        assertFalse(expectedFile.name.contains("session"))
    }

    @Test
    fun replaceAndReloadPreservesAllFieldsDedupsAndSortsBySeq() {
        val hostId = "host-1"
        val path = "/home/dev/work/transcript.jsonl"
        val input = listOf(
            ProjectedTranscriptRow(
                seq = 3,
                byteOff = 300L,
                byteLen = 120,
                type = "assistant",
                role = "assistant",
                ts = "2026-12-17T12:00:03Z",
                text = "Line 1\nLine 2 with unicode ✓",
                tools = listOf(
                    ToolSummaryWire(
                        name = "read_file",
                        summary = "Main.kt",
                        blob = BlobRef(offset = 1024L, length = 256, bytes = 256),
                    )
                ),
                images = listOf(
                    ImageRefWire(blob = BlobRef(offset = 2048L, length = 512, bytes = 512))
                ),
            ),
            sampleRow(seq = 1, text = "first"),
            sampleRow(seq = 2, text = "stale-2"),
            sampleRow(seq = 2, text = "latest-2"),
        )

        cache.replaceRows(hostId, path, input)

        // Reload via a brand new cache instance to prove on-disk persistence
        val freshCache = ChatTranscriptDiskCache(tempDir)
        val loaded = freshCache.loadRows(hostId, path)

        assertEquals(listOf(1, 2, 3), loaded.map { it.seq })
        assertEquals("first", loaded[0].text)
        assertEquals("latest-2", loaded[1].text)
        assertEquals(input[0], loaded[2])
    }

    @Test
    fun appendRowsAppendsOnlyStrictlyGreaterSeqAndDeduplicatesDelta() {
        val hostId = "host-1"
        val path = "/home/dev/work/append.jsonl"
        cache.replaceRows(hostId, path, (1..5).map { sampleRow(seq = it, text = "init-$it") })

        val file = File(tempDir, "${ChatTranscriptDiskCache.cacheKey(hostId, path)}.ndjson")
        val initialInode = runCatching { Files.getAttribute(file.toPath(), "unix:ino") }.getOrNull()
        val initialBytes = file.readBytes()

        // Append overlapping older seqs + duplicate seq=6 + new seq=7
        cache.appendRows(
            hostId,
            path,
            listOf(
                sampleRow(seq = 4, text = "should-ignore-4"),
                sampleRow(seq = 5, text = "should-ignore-5"),
                sampleRow(seq = 6, text = "stale-6"),
                sampleRow(seq = 7, text = "row-7"),
                sampleRow(seq = 6, text = "latest-6"),
            ),
        )

        val loaded = cache.loadRows(hostId, path)
        assertEquals((1..7).toList(), loaded.map { it.seq })
        assertEquals("init-4", loaded[3].text)
        assertEquals("init-5", loaded[4].text)
        assertEquals("latest-6", loaded[5].text)
        assertEquals("row-7", loaded[6].text)

        // Confirm O(delta) append-only write left existing prefix untouched (same inode)
        val afterBytes = file.readBytes()
        assertTrue(afterBytes.size > initialBytes.size)
        assertEquals(initialBytes.toList(), afterBytes.take(initialBytes.size))
        if (initialInode != null) {
            val afterInode = Files.getAttribute(file.toPath(), "unix:ino")
            assertEquals(initialInode, afterInode)
        }

        // Calling appendRows again with only seq <= 7 is a no-op
        val sizeBeforeNoOp = file.length()
        cache.appendRows(hostId, path, listOf(sampleRow(seq = 6, text = "dup"), sampleRow(seq = 7, text = "dup")))
        assertEquals(sizeBeforeNoOp, file.length())
    }

    @Test
    fun appendRowsCompactsOnlyWhenExceeding750Rows() {
        val hostId = "host-compact"
        val path = "/home/dev/work/long.jsonl"
        cache.replaceRows(hostId, path, (1..500).map { sampleRow(seq = it, text = "r-$it") })

        val file = File(tempDir, "${ChatTranscriptDiskCache.cacheKey(hostId, path)}.ndjson")
        // Grow from 500 -> 750 rows (at threshold, should NOT compact yet)
        cache.appendRows(hostId, path, (501..750).map { sampleRow(seq = it, text = "r-$it") })
        assertEquals(750, file.readLines().count { it.isNotBlank() })
        assertEquals(750, cache.loadRows(hostId, path).size)

        // Grow from 750 -> 751 (> COMPACT_THRESHOLD_ROWS) -> compacts via replaceRows to 500
        cache.appendRows(hostId, path, listOf(sampleRow(seq = 751, text = "r-751")))
        assertEquals(500, file.readLines().count { it.isNotBlank() })

        val loaded = cache.loadRows(hostId, path)
        assertEquals(500, loaded.size)
        assertEquals(252, loaded.first().seq)
        assertEquals(751, loaded.last().seq)
    }

    @Test
    fun corruptTrailingLineRecoveryAndSubsequentAppend() {
        val hostId = "host-corrupt"
        val path = "/home/dev/work/corrupt.jsonl"
        cache.replaceRows(hostId, path, (1..3).map { sampleRow(seq = it, text = "ok-$it") })

        // Simulate mid-write crash leaving a partial JSON line without trailing newline
        val file = File(tempDir, "${ChatTranscriptDiskCache.cacheKey(hostId, path)}.ndjson")
        file.appendText("""{"seq":4,"text":"truncated-without-closing-brace""")

        val freshCache = ChatTranscriptDiskCache(tempDir)
        val recovered = freshCache.loadRows(hostId, path)
        assertEquals(listOf(1, 2, 3), recovered.map { it.seq })
        assertEquals(listOf("ok-1", "ok-2", "ok-3"), recovered.map { it.text })

        // Subsequent append after a partial trailing line without newline still works cleanly
        freshCache.appendRows(hostId, path, listOf(sampleRow(seq = 4, text = "ok-4"), sampleRow(seq = 5, text = "ok-5")))
        val afterAppend = freshCache.loadRows(hostId, path)
        assertEquals(listOf(1, 2, 3, 4, 5), afterAppend.map { it.seq })
        assertEquals("ok-4", afterAppend[3].text)
        assertEquals("ok-5", afterAppend[4].text)
    }

    @Test
    fun replaceRowsCapsToLatest500Rows() {
        val hostId = "host-cap"
        val path = "/home/dev/work/cap.jsonl"
        val rows = (1..650).map { sampleRow(seq = it, text = "msg-$it") }.shuffled()

        cache.replaceRows(hostId, path, rows)

        val loaded = cache.loadRows(hostId, path)
        assertEquals(ChatTranscriptDiskCache.MAX_ROWS_PER_FILE, loaded.size)
        assertEquals(151, loaded.first().seq)
        assertEquals(650, loaded.last().seq)
        assertEquals((151..650).toList(), loaded.map { it.seq })
    }

    @Test
    fun lruEvictionKeepsAtMost40FilesAndPreservesRecentlyLoadedFile() {
        val hostId = "host-lru"
        // Write 40 files: path-0 .. path-39
        for (i in 0 until ChatTranscriptDiskCache.MAX_CACHED_FILES) {
            cache.replaceRows(hostId, "/home/dev/s-$i.jsonl", listOf(sampleRow(seq = i + 1, text = "s-$i")))
        }
        assertEquals(40, countNdjsonFiles())

        // Touch path-0 via loadRows so path-1 becomes least recently used
        val touched = cache.loadRows(hostId, "/home/dev/s-0.jsonl")
        assertEquals(1, touched.size)

        // Write 41st file -> should evict path-1, keeping path-0 and path-40
        cache.replaceRows(hostId, "/home/dev/s-40.jsonl", listOf(sampleRow(seq = 41, text = "s-40")))
        assertEquals(40, countNdjsonFiles())

        assertEquals(1, cache.loadRows(hostId, "/home/dev/s-0.jsonl").size)
        assertTrue("Expected s-1 to be evicted as LRU", cache.loadRows(hostId, "/home/dev/s-1.jsonl").isEmpty())
        assertEquals(1, cache.loadRows(hostId, "/home/dev/s-40.jsonl").size)

        // Write several more and verify file count stays capped at 40
        for (i in 41..45) {
            cache.replaceRows(hostId, "/home/dev/s-$i.jsonl", listOf(sampleRow(seq = i + 1, text = "s-$i")))
        }
        assertEquals(40, countNdjsonFiles())
    }

    @Test
    fun clearHostAndClearAllRemoveTargetedEntries() {
        cache.replaceRows("host-a", "/p/1.jsonl", listOf(sampleRow(seq = 1, text = "a1")))
        cache.replaceRows("host-a", "/p/2.jsonl", listOf(sampleRow(seq = 2, text = "a2")))
        cache.replaceRows("host-b", "/p/1.jsonl", listOf(sampleRow(seq = 3, text = "b1")))

        // Clear via a fresh cache instance to verify persisted host index works
        val freshCache = ChatTranscriptDiskCache(tempDir)
        freshCache.clearHost("host-a")

        assertTrue(freshCache.loadRows("host-a", "/p/1.jsonl").isEmpty())
        assertTrue(freshCache.loadRows("host-a", "/p/2.jsonl").isEmpty())
        assertEquals(listOf(3), freshCache.loadRows("host-b", "/p/1.jsonl").map { it.seq })

        freshCache.clearAll()
        assertTrue(freshCache.loadRows("host-b", "/p/1.jsonl").isEmpty())
        assertEquals(0, countNdjsonFiles())
    }

    @Test
    fun concurrentReadsAppendsAndReplacesStayConsistent() {
        val hostId = "host-concurrent"
        val path = "/home/dev/work/concurrent.jsonl"
        cache.replaceRows(hostId, path, listOf(sampleRow(seq = 1, text = "seed")))

        val pool = Executors.newFixedThreadPool(6)
        try {
            val tasks = (0 until 6).map { worker ->
                Callable {
                    for (step in 1..40) {
                        val seq = worker * 100 + step + 1
                        when (step % 5) {
                            0 -> cache.loadRows(hostId, path)
                            else -> cache.appendRows(hostId, path, listOf(sampleRow(seq = seq, text = "w$worker-$step")))
                        }
                    }
                    cache.loadRows(hostId, path)
                }
            }
            val futures = pool.invokeAll(tasks)
            for (f in futures) {
                val snapshot = f.get(10, TimeUnit.SECONDS)
                assertTrue(snapshot.isNotEmpty())
                assertEquals(snapshot.map { it.seq }.sorted().distinct(), snapshot.map { it.seq })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun countNdjsonFiles(): Int =
        tempDir.listFiles { f -> f.isFile && f.name.endsWith(".ndjson") }?.size ?: 0

    private fun sampleRow(seq: Int, text: String): ProjectedTranscriptRow =
        ProjectedTranscriptRow(
            seq = seq,
            byteOff = seq * 64L,
            byteLen = text.length + 16,
            type = "assistant",
            role = "assistant",
            text = text,
        )

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
