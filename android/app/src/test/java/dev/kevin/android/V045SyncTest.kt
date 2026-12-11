package dev.kevin.android

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.ChatRowFilter
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.CmuxSpan
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.ssh.CmuxClient
import dev.kevin.android.ssh.PromptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V045SyncTest {

    @Test
    fun promptParserParsesOmpPointerConfirmOffScreenAndTitledPanels() {
        val offScreenYesFocused = listOf(
            "│ git -C /Users/dev/repo worktree remove --force \"\$WT\"        │",
            "│ The command runs git in a directory this guard cannot resolve│",
            "│ Run it anyway?                                               │",
            "│   › Yes                                                      │",
            "│     No                                                       │",
            "│ ↑/↓ navigate  ⏎ select  ⎋ cancel                             │",
            "╰──────────────────────────────────────────────────────────────╯",
            "────────────────────────────────────────────────────────────────",
            "╰─ ",
        )
        val snapYes = PromptParser.parseLines(offScreenYesFocused)
        assertEquals("Run it anyway?", snapYes.title)
        assertEquals(2, snapYes.choices.size)
        assertEquals("Yes", snapYes.choices[0].label)
        assertEquals("enter", snapYes.choices[0].key)
        assertEquals(ChoiceStyle.APPROVE, snapYes.choices[0].style)
        assertEquals("Enter", snapYes.choices[0].badge)

        assertEquals("No", snapYes.choices[1].label)
        assertEquals("down+enter", snapYes.choices[1].key)
        assertEquals(ChoiceStyle.DECLINE, snapYes.choices[1].style)
        assertEquals("Esc", snapYes.choices[1].badge)

        // When No is focused with ›, Yes uses up+enter and No uses enter
        val offScreenNoFocused = listOf(
            "│ git -C /Users/dev/repo worktree remove --force \"\$WT\"        │",
            "│ The command runs git in a directory this guard cannot resolve│",
            "│ Run it anyway?                                               │",
            "│     Yes                                                      │",
            "│   › No                                                       │",
            "│ ↑/↓ navigate  ⏎ select  ⎋ cancel                             │",
            "╰──────────────────────────────────────────────────────────────╯",
        )
        val snapNo = PromptParser.parseLines(offScreenNoFocused)
        assertEquals(2, snapNo.choices.size)
        assertEquals("up+enter", snapNo.choices[0].key)
        assertEquals("enter", snapNo.choices[1].key)
        assertNotEquals(snapYes.fingerprint, snapNo.fingerprint)

        // Titled OMP extension panel via PromptParser.parse(CmuxGrid)
        val titledRows = listOf(
            "╭─ Git History Guard ──────────────────────────────────────────╮",
            "│ Rewriting main requires explicit confirmation.               │",
            "│ Run it anyway?                                               │",
            "│   › Yes                                                      │",
            "│     No                                                       │",
            "│ ↑/↓ navigate  ⏎ select  ⎋ cancel                             │",
            "╰──────────────────────────────────────────────────────────────╯",
        )
        val grid = CmuxGrid(
            rows = titledRows.size,
            columns = 64,
            rowSpans = titledRows.mapIndexed { r, text ->
                CmuxSpan(row = r, column = 0, text = text, cellWidth = text.length)
            },
        )
        val titledSnap = PromptParser.parse(grid)
        assertEquals("Git History Guard", titledSnap.title)
        assertEquals(listOf("Yes", "No"), titledSnap.choices.map { it.label })
        assertEquals(listOf("enter", "down+enter"), titledSnap.choices.map { it.key })
    }

    @Test
    fun promptParserParsesOmpSelectAndAllowToolPointerMenusAndSkipsCheckboxes() {
        val threeOptionSelect = listOf(
            "╭─ Choose Environment ─────────────────────────────────────────╮",
            "│ Select target environment:                                   │",
            "│   › Staging                                                  │",
            "│     Production                                               │",
            "│     Cancel                                                   │",
            "│ ↑/↓ navigate  ⏎ select  ⎋ cancel                             │",
            "╰──────────────────────────────────────────────────────────────╯",
        )
        val selectSnap = PromptParser.parseLines(threeOptionSelect)
        assertEquals("Choose Environment", selectSnap.title)
        assertEquals(listOf("Staging", "Production", "Cancel"), selectSnap.choices.map { it.label })
        assertEquals(listOf("enter", "down+enter", "down+down+enter"), selectSnap.choices.map { it.key })
        assertEquals(ChoiceStyle.DECLINE, selectSnap.choices[2].style)

        val allowTool = listOf(
            "╭─ Allow tool: bash (25s) ─────────────────────────────────────╮",
            "│ Command: ./gradlew testDebugUnitTest                         │",
            "│   › Approve                                                  │",
            "│     Approve bash for this session                            │",
            "│     Deny                                                     │",
            "│ ctrl+q approve · esc deny · ↑/↓ select                       │",
            "╰──────────────────────────────────────────────────────────────╯",
        )
        val allowSnap = PromptParser.parseLines(allowTool)
        assertEquals("Allow tool: bash", allowSnap.title)
        assertTrue(allowSnap.isMonospacedDetail)
        assertEquals(3, allowSnap.choices.size)
        assertEquals(ChoiceStyle.APPROVE, allowSnap.choices[0].style)
        assertEquals(ChoiceStyle.APPROVE_PERSISTENT, allowSnap.choices[1].style)
        assertEquals("Persists", allowSnap.choices[1].badge)
        assertEquals(ChoiceStyle.DECLINE, allowSnap.choices[2].style)

        // Multi-select checkbox menu must not parse into single-tap Enter choices
        val checkboxPanel = listOf(
            "│   › ☐ Feature A                                              │",
            "│     ☑ Feature B                                              │",
            "│ ↑/↓ navigate  space toggle  ⏎ submit                         │",
            "╰──────────────────────────────────────────────────────────────╯",
        )
        val checkboxSnap = PromptParser.parseLines(checkboxPanel)
        assertTrue(checkboxSnap.choices.isEmpty())
    }

    @Test
    fun cmuxClientParseKeySequenceRecognizesMultiStepNavigationKeys() {
        assertEquals(listOf("down", "enter"), CmuxClient.parseKeySequence("down+enter"))
        assertEquals(listOf("down", "down", "enter"), CmuxClient.parseKeySequence("down+down+enter"))
        assertEquals(listOf("up", "enter"), CmuxClient.parseKeySequence("up+enter"))
        assertNull(CmuxClient.parseKeySequence("enter"))
        assertNull(CmuxClient.parseKeySequence("1"))
        assertNull(CmuxClient.parseKeySequence("ctrl-c"))
    }

    @Test
    fun cmuxClientStripSpinnerGlyphsCoversAllHarnessesAndPreservesTitlesAndEmojis() {
        // Claude Code moon-phase, spark, and middle-dot frames
        assertEquals("Refactor Auth", CmuxClient.stripSpinnerGlyphs("◐ Refactor Auth"))
        assertEquals("Refactor Auth", CmuxClient.stripSpinnerGlyphs("◓ Refactor Auth"))
        assertEquals("agy", CmuxClient.stripSpinnerGlyphs("✳ agy"))
        assertEquals("Claude Task", CmuxClient.stripSpinnerGlyphs("✢ Claude Task"))
        assertEquals("Claude Task", CmuxClient.stripSpinnerGlyphs("✽ Claude Task"))
        assertEquals("Claude Task", CmuxClient.stripSpinnerGlyphs("· Claude Task"))
        assertEquals("·word", CmuxClient.stripSpinnerGlyphs("·word"))

        // Codex quarter-circle & braille
        assertEquals("Build API", CmuxClient.stripSpinnerGlyphs("◴ Build API"))
        assertEquals("Build API", CmuxClient.stripSpinnerGlyphs("◷ Build API"))
        assertEquals("Build API", CmuxClient.stripSpinnerGlyphs("⠋ Build API"))

        // Gemini / Agy diamond & star frames
        assertEquals("Ready", CmuxClient.stripSpinnerGlyphs("◇ Ready"))
        assertEquals("Thinking", CmuxClient.stripSpinnerGlyphs("✦ Thinking"))
        assertEquals("Generating", CmuxClient.stripSpinnerGlyphs("✧ Generating"))
        assertEquals("◇Word", CmuxClient.stripSpinnerGlyphs("◇Word"))

        // OpenCode harness-prefixed spinners
        assertEquals("OC | Build API", CmuxClient.stripSpinnerGlyphs("OC | ⠋ Build API"))
        assertEquals("OC |", CmuxClient.stripSpinnerGlyphs("OC | ⠹"))
        assertEquals("OC | Build API", CmuxClient.stripSpinnerGlyphs("OC | Build API"))

        // OMP / Pi harness-prefixed spinners
        assertEquals("π Refactor", CmuxClient.stripSpinnerGlyphs("π ⠇ Refactor"))
        assertEquals("π-work Fix bug", CmuxClient.stripSpinnerGlyphs("π-work ⠹ Fix bug"))
        assertEquals("π", CmuxClient.stripSpinnerGlyphs("π ⠋"))
        assertEquals("π Build", CmuxClient.stripSpinnerGlyphs("π Build"))

        // Preserve emojis, mid-title symbols, and handle all-spinner titles
        assertEquals("🚀 Deploy", CmuxClient.stripSpinnerGlyphs("🚀 Deploy"))
        assertEquals("🚀 Deploy", CmuxClient.stripSpinnerGlyphs("⠋ 🚀 Deploy"))
        assertEquals("Build · v2", CmuxClient.stripSpinnerGlyphs("Build · v2"))
        assertEquals("Auth → OAuth", CmuxClient.stripSpinnerGlyphs("◐ Auth → OAuth"))
        assertEquals("", CmuxClient.stripSpinnerGlyphs("⠋ ⠹"))

        // AgentItem delegates cleanly
        assertEquals("π Refactor", AgentItem.stripLeadingStatusGlyphs("π ⠇ Refactor"))
        assertEquals("OC | Tests", AgentItem.stripLeadingStatusGlyphs("OC | ⠸ Tests"))
    }

    @Test
    fun chatRowFilterEmitsContextCompactedTimelineMarkers() {
        val rows = listOf(
            ProjectedTranscriptRow(seq = 1, type = "user", role = "user", text = "Summarize changes"),
            ProjectedTranscriptRow(seq = 2, type = "system", role = "system", text = "Conversation compacted"),
            ProjectedTranscriptRow(seq = 3, type = "context_compacted", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 4, type = "assistant", role = "assistant", text = "Done."),
        )
        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(4, timeline.size)
        assertTrue(timeline[1] is ChatTimelineItem.ContextCompacted)
        assertTrue(timeline[2] is ChatTimelineItem.ContextCompacted)
        assertNull((timeline[1] as ChatTimelineItem.ContextCompacted).detail)
    }
}
