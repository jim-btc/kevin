package dev.kevin.android

import androidx.compose.ui.text.LinkAnnotation
import dev.kevin.android.model.ChatRowFilter
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.CmuxSpan
import dev.kevin.android.model.CmuxStyle
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.model.ToolSummaryWire
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.ssh.PromptParser
import dev.kevin.android.ssh.SshSessionManager
import dev.kevin.android.ui.TerminalLinkResolver
import dev.kevin.android.ui.formatWorkingElapsed
import dev.kevin.android.ui.normalizeEmptyWebLinks
import dev.kevin.android.ui.parseInlineMarkdown
import dev.kevin.android.ui.shortQuotaWindowLabel
import dev.kevin.android.viewmodel.KevinViewModel
import dev.kevin.android.viewmodel.PendingChatEcho
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V046ChatFixesTest {

    @Test
    fun backgroundTaskCompletionFoldsIntoAdjacentToolGroupInsteadOfChatProse() {
        val rows = listOf(
            ProjectedTranscriptRow(
                seq = 1,
                role = "assistant",
                tools = listOf(ToolSummaryWire(name = "run_command", summary = "python3 build.py")),
            ),
            ProjectedTranscriptRow(
                seq = 2,
                role = "system",
                type = "system_message",
                text = """
                    Task id "9e89c91f-c7a0-42be-91a7-7598be17c43c/task-2413" finished with result:
                    Duration: 17s
                    Command exited with code 0.

                    Command output:
                    {"status": "ok"}

                    Log: file:///Users/dev/.gemini/brain/abc/.system_generated/tasks/task-2413.log
                """.trimIndent(),
            ),
            ProjectedTranscriptRow(
                seq = 3,
                role = "assistant",
                tools = listOf(ToolSummaryWire(name = "read_file", summary = "output.json")),
            ),
            ProjectedTranscriptRow(
                seq = 4,
                role = "assistant",
                text = "Build finished cleanly.",
            ),
        )

        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(2, timeline.size)
        val group = timeline[0] as ChatTimelineItem.ToolGroup
        assertEquals(3, group.entries.size)
        assertEquals("Background task", group.entries[1].name)
        assertEquals("exit 0 · 17s", group.entries[1].summary)
        assertTrue(group.entries[1].isResult)

        val reply = timeline[1] as ChatTimelineItem.AssistantMessage
        assertEquals("Build finished cleanly.", reply.text)
    }

    @Test
    fun internalQuotaAndSwarmSystemMessagesAreSuppressed() {
        val rows = listOf(
            ProjectedTranscriptRow(
                seq = 1,
                role = "system",
                type = "system",
                text = "<SYSTEM_MESSAGE>\n[quota] model gemini-4 is low on quota (17% remaining)\n</SYSTEM_MESSAGE>",
            ),
            ProjectedTranscriptRow(
                seq = 2,
                role = "system",
                type = "system",
                text = "[Message] timestamp=2026-12-12T05:00:00Z sender=system priority=HIGH content=[swarm] new board message #8",
            ),
            ProjectedTranscriptRow(
                seq = 3,
                role = "assistant",
                text = "Ready to proceed.",
            ),
        )

        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(1, timeline.size)
        assertEquals("Ready to proceed.", (timeline[0] as ChatTimelineItem.AssistantMessage).text)
    }

    @Test
    fun reconcilePendingEchoesDropsConfirmedMessagesAndKeepsQueuedOnes() {
        val now = 10_000L
        val echoes = listOf(
            PendingChatEcho(id = "e1", text = "first message", sentAtMs = now, minSeqExclusive = 5, isSending = false),
            PendingChatEcho(id = "e2", text = "queued follow up", sentAtMs = now, minSeqExclusive = 5, isSending = false, isQueued = true),
        )
        val rows = listOf(
            ProjectedTranscriptRow(seq = 5, role = "assistant", text = "Working..."),
            ProjectedTranscriptRow(seq = 6, role = "user", text = "first   message"),
        )

        val remaining = KevinViewModel.reconcilePendingEchoes(echoes, rows, nowMs = now + 2_000L)
        assertEquals(1, remaining.size)
        assertEquals("e2", remaining[0].id)
    }

    @Test
    fun prunePendingEchoesBySurfaceKeepsActiveSessionsAndDropsClosedOrExpiredOnes() {
        val now = 100_000L
        val bySurface = mapOf(
            "surface-a" to listOf(
                PendingChatEcho(id = "a1", text = "still queued", sentAtMs = now - 60_000L, minSeqExclusive = 4, isSending = false, isQueued = true),
            ),
            "surface-b" to listOf(
                PendingChatEcho(id = "b1", text = "closed pane msg", sentAtMs = now - 5_000L, minSeqExclusive = 1, isSending = false, isQueued = true),
            ),
            "surface-c" to listOf(
                PendingChatEcho(id = "c1", text = "expired msg", sentAtMs = now - 20 * 60_000L, minSeqExclusive = 1, isSending = false, isQueued = true),
            ),
        )

        val pruned = KevinViewModel.prunePendingEchoesBySurface(
            current = bySurface,
            activeSurfaceIds = setOf("surface-a", "surface-c"),
            nowMs = now,
        )
        assertEquals(setOf("surface-a"), pruned.keys)
        assertEquals("a1", pruned["surface-a"]?.single()?.id)

        // Transient empty inventory during reconnect should never wipe pending echoes
        val preserved = KevinViewModel.prunePendingEchoesBySurface(
            current = bySurface,
            activeSurfaceIds = emptySet(),
            nowMs = now,
        )
        assertEquals(bySurface, preserved)
    }

    @Test
    fun cmuxGridDeltaPreservesResolvedSpanColorsWhenProducerRenumbersStyleIds() {
        val blue = CmuxStyle(id = 1, foreground = "#4A9EFF", bold = true)
        val spinnerYellow = CmuxStyle(id = 1, foreground = "#FFD166", bold = false)

        val frame1 = CmuxGrid(
            rows = 4,
            styles = listOf(blue),
            rowSpans = listOf(
                CmuxSpan(row = 0, column = 0, text = "Main.kt", styleId = 1),
                CmuxSpan(row = 3, column = 0, text = "Working...", styleId = 0),
            ),
        ).mergeWith(null)

        // Frame 2 delta only updates row 3, and cmux re-numbers styleId=1 to yellow!
        val frame2Delta = CmuxGrid(
            rows = 4,
            styles = listOf(spinnerYellow),
            rowSpansDelta = true,
            dirtyRows = listOf(3),
            rowSpans = listOf(
                CmuxSpan(row = 3, column = 0, text = "Thinking...", styleId = 1),
            ),
        )

        val merged = frame2Delta.mergeWith(frame1)
        val row0 = merged.rowSpans.first { it.row == 0 }
        val row3 = merged.rowSpans.first { it.row == 3 }
        assertEquals("#4A9EFF", row0.resolvedStyle?.foreground)
        assertEquals(true, row0.resolvedStyle?.bold)
        assertEquals("#FFD166", row3.resolvedStyle?.foreground)
    }

    @Test
    fun isEchoAlreadyInPromptDetectsPoppedDraftAndIgnoresEarlierTurns() {
        val poppedGrid = CmuxGrid(
            rows = 8,
            rowSpans = listOf(
                CmuxSpan(row = 1, column = 0, text = "Interrupted · What should Claude do instead?"),
                CmuxSpan(row = 2, column = 0, text = "────────────────────────────────────────"),
                CmuxSpan(row = 3, column = 0, text = "> actually use option B instead and keep"),
                CmuxSpan(row = 4, column = 0, text = "  existing unit tests green"),
                CmuxSpan(row = 5, column = 0, text = "────────────────────────────────────────"),
                CmuxSpan(row = 6, column = 0, text = "  Opus 5.5 | Ctx 6% | shift+tab to cycle"),
            ),
        )
        assertEquals(
            "actually use option B instead and keep existing unit tests green",
            KevinViewModel.extractPromptDraftText(poppedGrid),
        )
        assertTrue(
            KevinViewModel.isEchoAlreadyInPrompt(
                poppedGrid,
                "actually use option B instead and keep existing unit tests green",
            ),
        )

        // When the CLI discarded the queued message and left an empty bottom prompt,
        // an older user turn higher on screen must NOT trigger a false positive.
        val clearedGrid = CmuxGrid(
            rows = 8,
            rowSpans = listOf(
                CmuxSpan(row = 1, column = 0, text = "> actually use option B instead"),
                CmuxSpan(row = 2, column = 0, text = "Interrupted"),
                CmuxSpan(row = 3, column = 0, text = "────────────────────────────────────────"),
                CmuxSpan(row = 4, column = 0, text = "> "),
                CmuxSpan(row = 5, column = 0, text = "────────────────────────────────────────"),
                CmuxSpan(row = 6, column = 0, text = "  Opus 5.5 | Ctx 6%"),
            ),
        )
        assertEquals("", KevinViewModel.extractPromptDraftText(clearedGrid))
        assertFalse(KevinViewModel.isEchoAlreadyInPrompt(clearedGrid, "actually use option B instead"))
    }

    @Test
    fun normalizeEmptyWebLinksAndParseInlineMarkdownMakeChatLinksClickable() {
        val raw = """
            Open [](https://example.com/auth?a=1) or [  ](https://example.com/wiki/Foo_(bar)).
            Keep `[](https://ignored.example/inline)` and ![img](https://ignored.example/pic.png).
            ```
            [](https://ignored.example/fenced)
            ```
        """.trimIndent()
        val normalized = normalizeEmptyWebLinks(raw)
        assertTrue(normalized.contains("<https://example.com/auth?a=1>"))
        assertTrue(normalized.contains("<https://example.com/wiki/Foo_(bar)>"))
        assertTrue(normalized.contains("`[](https://ignored.example/inline)`"))
        assertTrue(normalized.contains("![img](https://ignored.example/pic.png)"))
        assertTrue(normalized.contains("[](https://ignored.example/fenced)"))

        val parsed = parseInlineMarkdown("See [](https://a.test/one), [Docs](https://b.test/two), and https://c.test/three.")
        assertEquals("See https://a.test/one, Docs, and https://c.test/three.", parsed.text)
        val urls = parsed.getLinkAnnotations(0, parsed.length)
            .mapNotNull { (it.item as? LinkAnnotation.Url)?.url }
        assertEquals(
            listOf("https://a.test/one", "https://b.test/two", "https://c.test/three"),
            urls,
        )
    }

    @Test
    fun terminalLinkResolverJoinsOmpPaddedZeroIndentAndBoxBorderedWrappedUrls() {
        val part1 = "https://eu-west-1.signin.aws/platform/authorize?request_uri=urn%3Aietf%3Aparams%3Aoauth%3Arequest_uri%3AAAAAADmt"
        val part2 = "leS0xNTY2OTY3OTkzQQpJVy-dtdArhlSxoCjp-NpyS1vn3_pOt1RWDr_y7jhDp3ChqTQy4-lSANdlDzWlC3F8pl5UHPQNFFPvmuxbFLfxHi9kSf"
        val part3 = "m1SZDJWhqYYiaiRh19VBQashg2RwvxarTbxvC29MvZv3Kxn8jL5VpUDJ4rVBQdlKZNBjeWurajOsA0Eckk1z7u6v8hIeYaho9qVWsPEPLjVMrVT"
        val part4 = "tailSegment99"
        val expected = part1 + part2 + part3 + part4

        // 1. OMP padded layout (2-space left margin, right margin < gridColumns)
        val paddedLines = listOf(
            "  Fresh AWS SSO link:",
            "",
            "  $part1",
            "  $part2",
            "  $part3",
            "  $part4",
        )
        for (row in 2..5) {
            assertEquals(expected, TerminalLinkResolver.urlAt(paddedLines, row = row, column = 6, gridColumns = 116))
        }
        assertNull(TerminalLinkResolver.urlAt(paddedLines, row = 3, column = 0, gridColumns = 116))
        assertNull(TerminalLinkResolver.urlAt(paddedLines, row = 5, column = 30, gridColumns = 116))

        // 2. Zero-indent right-margined bare URL
        val unindentedLines = listOf(part1, part2, part3, part4)
        for (row in unindentedLines.indices) {
            assertEquals(expected, TerminalLinkResolver.urlAt(unindentedLines, row = row, column = 5, gridColumns = 116))
        }

        // 3. Box-bordered TUI lines (`│ ` prefix)
        val boxedLines = listOf("│ $part1", "│ $part2", "│ $part3", "│ $part4")
        assertEquals(expected, TerminalLinkResolver.urlAt(boxedLines, row = 2, column = 10, gridColumns = 116))

        // 4. Stacked independent URLs must never merge
        val stacked = listOf(
            "  https://first.example.com/some/very/long/path/that/nears/margin/item-one",
            "  https://second.example.com/some/very/long/path/that/nears/margin/item-two",
        )
        assertEquals(
            "https://first.example.com/some/very/long/path/that/nears/margin/item-one",
            TerminalLinkResolver.urlAt(stacked, row = 0, column = 10, gridColumns = 76),
        )
        assertEquals(
            "https://second.example.com/some/very/long/path/that/nears/margin/item-two",
            TerminalLinkResolver.urlAt(stacked, row = 1, column = 10, gridColumns = 76),
        )
    }

    @Test
    fun compressedCmuxBootstrapRoundTripsRawDeflateAndShrinksPayload() {
        val sampleProgram = buildString {
            repeat(60) { idx ->
                append("def handler_$idx(event):\n    return {'ok': True, 'idx': $idx, 'status': 'connected'}\n")
            }
        }
        val launcher = CmuxClient.compressBootstrapLauncher(sampleProgram)
        assertTrue(launcher.startsWith("import base64,zlib;exec(zlib.decompress(base64.b64decode(\""))
        assertTrue(launcher.endsWith("\"),-15))"))
        assertTrue("Expected compressed launcher to be smaller than raw script", launcher.length < sampleProgram.length / 2)

        val b64 = launcher.substringAfter("b64decode(\"").substringBefore("\")")
        val compressedBytes = java.util.Base64.getDecoder().decode(b64)
        val inflater = java.util.zip.Inflater(true)
        try {
            inflater.setInput(compressedBytes)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            assertEquals(sampleProgram, out.toString(Charsets.UTF_8.name()))
        } finally {
            inflater.end()
        }
    }

    @Test
    fun shortQuotaWindowLabelExtractsCompactWindowTokens() {
        assertEquals("5h", shortQuotaWindowLabel("5-hour rolling"))
        assertEquals("7d", shortQuotaWindowLabel("7-day weekly"))
        assertEquals("24h", shortQuotaWindowLabel("Daily quota"))
        assertEquals("pro", shortQuotaWindowLabel("Gemini Pro"))
    }

    @Test
    fun formatWorkingElapsedShowsSecondsAndMinutesCleanly() {
        assertEquals("", formatWorkingElapsed(0))
        assertEquals("", formatWorkingElapsed(1))
        assertEquals("5s", formatWorkingElapsed(5))
        assertEquals("1m 14s", formatWorkingElapsed(74))
    }

    @Test
    fun cachedCmuxBootstrapScriptIsCompactAndUsesContentHashedModule() {
        val sampleProgram = "def main(args):\n    print('ok')\n" + "# pad\n".repeat(200)
        val hash = CmuxClient.programHash(sampleProgram)
        assertEquals(16, hash.length)

        val script = CmuxClient.buildCachedBootstrapScript("android-1", sampleProgram)
        assertTrue("Expected compact cached launcher (~1.3 KB)", script.length < 2_200)
        assertTrue(script.contains("cmux_loop_$hash"))
        assertTrue(script.contains("need_script"))
        assertTrue(script.contains("py_compile.compile"))

        val payloadLine = CmuxClient.compressedPayloadLine(sampleProgram)
        assertTrue(payloadLine.endsWith("\n"))
        assertFalse(payloadLine.trimEnd('\n').contains('\n'))
    }

    @Test
    fun promptParserRecognizesAgyFileAccessDialogWithWrappedPath() {
        val lines = listOf(
            "────────────────────────────────────────────",
            "File access",
            "Read: /Users/dev/projects/kevin/android/app/src/main/",
            "java/dev/kevin/android/ssh/PromptParser.kt",
            "",
            "Allow access to this file?",
            "> 1. Yes, allow access",
            "  2. Yes, allow access (Persist to kevin)",
            "  3. No, deny access",
            "────────────────────────────────────────────",
        )
        val parsed = PromptParser.parseLines(lines)
        assertEquals("File Access Approval", parsed.title)
        assertTrue(parsed.isMonospacedDetail)
        assertEquals(
            "Read: /Users/dev/projects/kevin/android/app/src/main/java/dev/kevin/android/ssh/PromptParser.kt",
            parsed.detailText,
        )
        assertEquals(3, parsed.choices.size)
        assertEquals(ChoiceStyle.APPROVE, parsed.choices[0].style)
        assertEquals(ChoiceStyle.APPROVE_PERSISTENT, parsed.choices[1].style)
        assertEquals(ChoiceStyle.DECLINE, parsed.choices[2].style)
    }

    @Test
    fun generateSshKeyPairProducesValidEcdsaKeyLoadableByJsch() {
        val kp = SshSessionManager.generateSshKeyPair("kevin-test")
        assertTrue(kp.privateKeyOpenSsh.startsWith("-----BEGIN "))
        assertTrue(kp.privateKeyOpenSsh.contains("PRIVATE KEY-----"))
        assertTrue(kp.publicKeyLine.startsWith("ecdsa-sha2-nistp256 "))
        assertTrue(kp.publicKeyLine.endsWith(" kevin-test"))

        val jsch = com.jcraft.jsch.JSch()
        jsch.addIdentity("test-ecdsa", kp.privateKeyOpenSsh.toByteArray(Charsets.UTF_8), null, null)
        assertEquals(1, jsch.identityNames.size)
    }
}
