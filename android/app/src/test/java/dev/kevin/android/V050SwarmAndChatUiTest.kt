package dev.kevin.android

import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.ssh.SshSessionManager
import dev.kevin.android.ssh.SwarmBoardMessage
import dev.kevin.android.ssh.SwarmWatchStream
import dev.kevin.android.ssh.buildWatchCommand
import dev.kevin.android.ssh.parseWatchLine
import dev.kevin.android.ui.ChatTurnNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class V050SwarmAndChatUiTest {

    // --- buildWatchCommand tests ---

    @Test
    fun buildWatchCommandQuotesCliRoomAndCountSafely() {
        val cmd = buildWatchCommand(
            cliPath = "/opt/homebrew/bin/swarm",
            roomId = "sprint-050",
            count = 60,
        )
        assertTrue(cmd.contains("'/opt/homebrew/bin/swarm' --room='sprint-050' --json watch -n 60"))

        val pvtCmd = buildWatchCommand(
            cliPath = "pvt-swarm",
            roomId = "room-alpha",
            count = 25,
        )
        assertTrue(pvtCmd.contains("'pvt-swarm' --room='room-alpha' --json watch -n 25"))
    }

    @Test
    fun buildWatchCommandEscapesShellMetacharactersAndSingleQuotes() {
        val unsafeRoom = "team's; rm -rf /; $(whoami) `id`"
        val unsafeCli = "/Users/dev/my tools/pvt-swarm'v2"

        val cmd = buildWatchCommand(
            cliPath = unsafeCli,
            roomId = unsafeRoom,
            count = 40,
        )

        assertTrue(cmd.contains("'/Users/dev/my tools/pvt-swarm'\\''v2'"))
        assertTrue(cmd.contains("--room='team'\\''s; rm -rf /; \$(whoami) `id`' --json watch -n 40"))
    }

    @Test
    fun buildWatchCommandClampsCountResolvesBlankCliAndRejectsBlankRoom() {
        val clampedLow = buildWatchCommand(cliPath = "swarm", roomId = "r1", count = 0)
        assertTrue(clampedLow.contains("--json watch -n 1"))

        val clampedHigh = buildWatchCommand(cliPath = "swarm", roomId = "r1", count = 9999)
        assertTrue(clampedHigh.contains("--json watch -n 500"))

        val autoResolved = buildWatchCommand(cliPath = "  ", roomId = "r1", count = 60)
        assertTrue(autoResolved.contains("command -v swarm"))
        assertTrue(autoResolved.contains("command -v pvt-swarm"))
        assertTrue(autoResolved.contains("--room='r1' --json watch -n 60"))

        var threw = false
        try {
            buildWatchCommand(cliPath = "swarm", roomId = "   ")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException for blank roomId", threw)
    }

    // --- parseWatchLine tests ---

    @Test
    fun parseWatchLineDecodesStandardSwarmCliRecord() {
        val line = """
            {"id":"1734000000000-0","from":"worker-1","to":"phone","body":"Tests passed","topic":"main","kind":"note","reply_to":"1733999999000-0"}
        """.trimIndent()

        val msg = parseWatchLine(line)
        assertNotNull(msg)
        msg!!
        assertEquals("1734000000000-0", msg.id)
        assertEquals(0, msg.seq)
        assertEquals("worker-1", msg.sender)
        assertEquals("worker-1", msg.author)
        assertEquals("phone", msg.recipients)
        assertEquals("Tests passed", msg.text)
        assertEquals("Tests passed", msg.body)
        assertEquals("main", msg.topic)
        assertEquals("note", msg.kind)
        assertEquals("1733999999000-0", msg.replyTo)

        val post = msg.toSwarmBoardPost(seqFallback = 7)
        assertEquals(7, post.seq)
        assertEquals("1734000000000-0", post.streamId)
        assertEquals("worker-1", post.displayAuthor)
        assertEquals("Tests passed", post.displayBody)
    }

    @Test
    fun parseWatchLineSupportsAliasFieldsTimestampAndMentions() {
        val arrayMentionsLine = """
            {"seq":42,"author":"coordinator","message":"@backend please verify","timestamp":"2026-12-17T13:55:00Z","mentions":["backend","verifier"]}
        """.trimIndent()

        val msg1 = parseWatchLine(arrayMentionsLine)
        assertNotNull(msg1)
        msg1!!
        assertEquals(42, msg1.seq)
        assertEquals("42", msg1.id)
        assertEquals("coordinator", msg1.sender)
        assertEquals("@backend please verify", msg1.text)
        assertEquals("2026-12-17T13:55:00Z", msg1.ts)
        assertEquals(listOf("backend", "verifier"), msg1.mentions)

        val csvMentionsLine = """
            {"id":"43","sender":"qa-bot","text":"Looks good","ts":1734443700,"mentions":"coordinator, swarm-watch-ui"}
        """.trimIndent()
        val msg2 = parseWatchLine(csvMentionsLine)
        assertNotNull(msg2)
        msg2!!
        assertEquals(43, msg2.seq)
        assertEquals("qa-bot", msg2.sender)
        assertEquals("Looks good", msg2.text)
        assertEquals("1734443700", msg2.ts)
        assertEquals(listOf("coordinator", "swarm-watch-ui"), msg2.mentions)
    }

    @Test
    fun parseWatchLineIgnoresBlankHeartbeatAndMalformedLines() {
        val junkLines = listOf(
            "",
            "   \t  ",
            "Watching room sprint-050...",
            "shell banner",
            "{\"id\":\"truncated",
            "[1, 2, 3]",
            "null",
            "42",
            "\"string\"",
            "{}",
            """{"type":"heartbeat","ts":"2026-12-17T13:55:00Z"}""",
            """{"event":"heartbeat"}""",
            """{"kind":"ping","from":"server"}""",
            """{"heartbeat":true,"sender":"daemon","text":"ignored"}""",
            """{"ping":12345}""",
            """{"ok":true}""",
        )

        for (raw in junkLines) {
            assertNull("Expected null for line: $raw", parseWatchLine(raw))
        }
    }

    @Test
    fun swarmWatchStreamConsumesInputStreamAndSkipsNoiseSafely() {
        val payload = listOf(
            "connecting...",
            """{"type":"heartbeat"}""",
            """{"seq":1,"sender":"coordinator","text":"Begin work","mentions":["worker-1"]}""",
            """{"broken_json":""",
            """{"seq":2,"author":"worker-1","body":"Done 🚲","ts":"2026-12-17T14:00:00Z"}""",
            "",
        ).joinToString("\n") + "\n"

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val watcher = SwarmWatchStream(ssh = SshSessionManager(), scope = scope)
        val received = mutableListOf<SwarmBoardMessage>()

        watcher.consumeInputStream(
            input = ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)),
            isActive = { true },
            onMessage = { received.add(it) },
        )

        assertEquals(2, received.size)
        assertEquals(1, received[0].seq)
        assertEquals("coordinator", received[0].sender)
        assertEquals(listOf("worker-1"), received[0].mentions)
        assertEquals(2, received[1].seq)
        assertEquals("Done 🚲", received[1].text)

        watcher.stop()
        assertFalse(watcher.isWatching)
        scope.cancel()
    }

    // --- ChatTurnNavigator tests ---

    @Test
    fun chatTurnNavigatorHandlesEmptyAndSingleTurnLists() {
        assertNull(ChatTurnNavigator.findPreviousTurnIndex(emptyList(), firstVisibleIndex = 0))
        assertNull(ChatTurnNavigator.findNextTurnIndex(emptyList(), firstVisibleIndex = 0))

        val single = listOf(3)
        // Above the only turn
        assertNull(ChatTurnNavigator.findPreviousTurnIndex(single, firstVisibleIndex = 0))
        assertEquals(3, ChatTurnNavigator.findNextTurnIndex(single, firstVisibleIndex = 0))

        // Exactly on the only turn
        assertNull(ChatTurnNavigator.findPreviousTurnIndex(single, firstVisibleIndex = 3))
        assertNull(ChatTurnNavigator.findNextTurnIndex(single, firstVisibleIndex = 3))

        // Scrolled into assistant output below the only turn
        assertEquals(3, ChatTurnNavigator.findPreviousTurnIndex(single, firstVisibleIndex = 5))
        assertNull(ChatTurnNavigator.findNextTurnIndex(single, firstVisibleIndex = 5))
    }

    @Test
    fun chatTurnNavigatorStepsThroughMultipleTurnsAndUnsortedDuplicates() {
        val turns = listOf(1, 4, 9, 14)

        // Before first turn (e.g. "load earlier" header at 0)
        assertNull(ChatTurnNavigator.findPreviousTurnIndex(turns, firstVisibleIndex = 0))
        assertEquals(1, ChatTurnNavigator.findNextTurnIndex(turns, firstVisibleIndex = 0))

        // Landed on turn 4 -> up goes to 1, down goes to 9
        assertEquals(1, ChatTurnNavigator.findPreviousTurnIndex(turns, firstVisibleIndex = 4))
        assertEquals(9, ChatTurnNavigator.findNextTurnIndex(turns, firstVisibleIndex = 4))

        // Between turns (reading assistant output at index 7) -> up goes to 4, down goes to 9
        assertEquals(4, ChatTurnNavigator.findPreviousTurnIndex(turns, firstVisibleIndex = 7))
        assertEquals(9, ChatTurnNavigator.findNextTurnIndex(turns, firstVisibleIndex = 7))

        // At last turn 14 -> up goes to 9, down is null
        assertEquals(9, ChatTurnNavigator.findPreviousTurnIndex(turns, firstVisibleIndex = 14))
        assertNull(ChatTurnNavigator.findNextTurnIndex(turns, firstVisibleIndex = 14))

        // Past last turn (reading long final response at index 18) -> up goes to 14, down is null
        assertEquals(14, ChatTurnNavigator.findPreviousTurnIndex(turns, firstVisibleIndex = 18))
        assertNull(ChatTurnNavigator.findNextTurnIndex(turns, firstVisibleIndex = 18))

        // Unsorted / duplicate input remains deterministic
        val messy = listOf(14, 4, 9, 4, 1)
        assertEquals(4, ChatTurnNavigator.findPreviousTurnIndex(messy, firstVisibleIndex = 7))
        assertEquals(9, ChatTurnNavigator.findNextTurnIndex(messy, firstVisibleIndex = 7))
    }

    @Test
    fun chatTurnNavigatorCollectsUserTurnIndicesWithOffset() {
        val timeline = listOf(
            ChatTimelineItem.UserMessage(seq = 1, text = "First"),
            ChatTimelineItem.ToolGroup(firstSeq = 2, lastSeq = 2, entries = emptyList()),
            ChatTimelineItem.AssistantMessage(seq = 3, text = "Reply 1"),
            ChatTimelineItem.UserMessage(seq = 4, text = "Second"),
            ChatTimelineItem.ContextCompacted(seq = 5),
            ChatTimelineItem.UserMessage(seq = 6, text = "Third"),
        )

        assertEquals(listOf(0, 3, 5), ChatTurnNavigator.collectUserTurnIndices(timeline))
        assertEquals(listOf(1, 4, 6), ChatTurnNavigator.collectUserTurnIndices(timeline, indexOffset = 1))
        assertEquals(emptyList<Int>(), ChatTurnNavigator.collectUserTurnIndices(emptyList(), indexOffset = 1))
    }
}
