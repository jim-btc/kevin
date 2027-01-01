package dev.kevin.android

import dev.kevin.android.ssh.PromptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V083Agy167SyncTest {

    @Test
    fun lowercaseAgy167DialogAndOverlayHintsMatchWholeItemsOnly() {
        assertTrue(PromptParser.isAgyDialogHint("↑/↓ navigate · enter select · esc cancel"))
        assertTrue(PromptParser.isAgyDialogHint("enter submit · esc go back"))
        assertTrue(PromptParser.isAgyDialogHint("↑/↓ Navigate · Enter Select"))
        assertTrue(PromptParser.isAgyDialogHint("f full diff · ↑/↓ navigate"))

        assertTrue(PromptParser.isAgyOverlayHint("esc close"))
        assertTrue(PromptParser.isAgyOverlayHint("esc go back · enter select"))

        // Lowercase prose should never be mistaken for an agy 1.6.7 hint row
        assertFalse(PromptParser.isAgyDialogHint("Press the enter submit button to continue."))
        assertFalse(PromptParser.isAgyOverlayHint("You can esc close the tab manually."))
        assertFalse(PromptParser.isAgyOverlayHint(""))
    }

    @Test
    fun agy167WorkingQueuedHintsPreventFalseIdleDetection() {
        assertTrue(PromptParser.isAgyWorkingHint("press ↑ to edit queued messages · esc to cancel"))
        assertTrue(PromptParser.isAgyWorkingHint("Press up to edit queued messages"))
        assertTrue(PromptParser.isAgyWorkingHint("esc to cancel"))
        assertFalse(PromptParser.isAgyWorkingHint("shift+tab to cycle · ? for shortcuts"))

        val workingWithQueuedHint = listOf(
            "Working on your request...",
            "────────────────────────────────────────",
            "> ",
            "────────────────────────────────────────",
            "press ↑ to edit queued messages · esc to cancel",
        )
        val snap = PromptParser.parseLines(workingWithQueuedHint)
        assertFalse(snap.isIdleTerminal)

        val slashOverlayLines = listOf(
            "  /compact   Compact conversation",
            "────────────────────────────────────────",
            "> ",
            "────────────────────────────────────────",
            "↑/↓ navigate · enter select · esc close",
        )
        val overlaySnap = PromptParser.parseLines(slashOverlayLines)
        assertFalse(overlaySnap.isIdleTerminal)
    }

    @Test
    fun agy167MultilineCommandApprovalKeepsBlankLinesAndHiddenNotice() {
        val lines = listOf(
            "Run command",
            "   python3 -c '",
            "   import sys",
            "",
            "   print(sys.version)",
            "   '",
            "   ⋯ (4 lines hidden)",
            "This command will run outside the sandbox.",
            "Run this command?",
            "❯ 1. Yes",
            "  2. Yes, and always allow `python3`",
            "  3. No",
            "↑/↓ navigate · enter select · tab amend · esc cancel",
        )

        val snap = PromptParser.parseLines(lines)
        assertEquals("Command Approval", snap.title)
        assertTrue(snap.isMonospacedDetail)
        assertTrue(snap.detailText.contains("import sys"))
        assertTrue(snap.detailText.contains("print(sys.version)"))
        assertTrue(snap.detailText.contains("⋯ (4 lines hidden)"))
        assertEquals(listOf("1", "2", "3"), snap.choices.map { it.key })
    }

    @Test
    fun truncationMarkDetectsHorizontalAndMidlineEllipses() {
        assertTrue(PromptParser.containsTruncationMark("git log --oneline…"))
        assertTrue(PromptParser.containsTruncationMark("⋯ (6 lines hidden)"))
        assertTrue(PromptParser.isAgyHiddenLinesNotice("⋯ (1 line hidden)"))
        assertTrue(PromptParser.isAgyHiddenLinesNotice("⋯ (12 lines hidden)"))
        assertFalse(PromptParser.containsTruncationMark("git status --short"))
        assertFalse(PromptParser.isAgyHiddenLinesNotice("normal output line"))
    }
}
