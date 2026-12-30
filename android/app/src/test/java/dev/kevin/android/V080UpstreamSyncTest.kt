package dev.kevin.android

import dev.kevin.android.model.ChatRowFilter
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.ui.findStickyUserPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for v0.8.0 upstream sync (`064a392`):
 * - Claude Code indexed compaction summary preview & classification (`7f091e3`, `03142ab`)
 * - Sticky active user prompt detection while scrolling long replies (`698274b`)
 */
class V080UpstreamSyncTest {

    @Test
    fun claudeCompactionSummaryStripsPreambleRemindersAndHeading() {
        val raw = """
            This session is being continued from a previous conversation that ran out of context. The summary below covers the earlier portion of the conversation.

            <system-reminder>
            Tools previously used: read_file, edit_file
            </system-reminder>
            Summary:

            1. Primary Request and Intent:
            Build a sticky user prompt bar and preview compaction summaries cleanly.
        """.trimIndent()

        val preview = ChatRowFilter.extractClaudeCompactionPreview(raw)
        assertEquals("Build a sticky user prompt bar and preview compaction summaries cleanly.", preview)
    }

    @Test
    fun indexedCompactionSummaryAfterBoundaryAttachesToContextCompactedDivider() {
        val rows = listOf(
            ProjectedTranscriptRow(seq = 1, role = "user", text = "Earlier question"),
            ProjectedTranscriptRow(seq = 2, role = "assistant", text = "Earlier reply"),
            ProjectedTranscriptRow(seq = 3, type = "system", role = "system", text = "Conversation compacted"),
            ProjectedTranscriptRow(
                seq = 4,
                role = "user",
                text = "This session is being continued from a previous conversation that ran out of context. The summary below covers the earlier portion of the conversation.\r\n<system-reminder>meta</system-reminder>\r\nSummary:\r\nWorked on SSH reconnect reliability.",
            ),
            ProjectedTranscriptRow(seq = 5, role = "user", text = "Now let's test it"),
        )

        val timeline = ChatRowFilter.buildTimeline(rows)
        val compacted = timeline.filterIsInstance<ChatTimelineItem.ContextCompacted>()
        assertEquals(1, compacted.size)
        assertEquals("Worked on SSH reconnect reliability.", compacted.first().detail)

        // Compaction summary must NOT appear as a UserMessage bubble
        val users = timeline.filterIsInstance<ChatTimelineItem.UserMessage>()
        assertEquals(listOf("Earlier question", "Now let's test it"), users.map { it.text })
    }

    @Test
    fun stickyUserPromptActivatesOnlyAfterUserBubbleScrollsPastTop() {
        val items: List<ChatTimelineItem> = listOf(
            ChatTimelineItem.UserMessage(seq = 1, text = "First prompt\nwith newline"),
            ChatTimelineItem.AssistantMessage(seq = 2, text = "Long assistant reply"),
            ChatTimelineItem.UserMessage(seq = 3, text = "Second prompt"),
            ChatTimelineItem.AssistantMessage(seq = 4, text = "Second long reply"),
        )

        // Sitting cleanly at item 0 -> no sticky duplicate
        assertNull(findStickyUserPrompt(items, firstVisibleItemIndex = 0, firstVisibleScrollOffset = 0, hasLoadOlderHeader = false))

        // Scrolled into first assistant reply -> pins "First prompt with newline"
        val sticky1 = findStickyUserPrompt(items, firstVisibleItemIndex = 1, firstVisibleScrollOffset = 0, hasLoadOlderHeader = false)
        assertNotNull(sticky1)
        assertEquals(0, sticky1!!.listIndex)
        assertEquals("First prompt with newline", sticky1.text)

        // With Load Older header present, indices shift by +1 cleanly
        val sticky2 = findStickyUserPrompt(items, firstVisibleItemIndex = 4, firstVisibleScrollOffset = 0, hasLoadOlderHeader = true)
        assertNotNull(sticky2)
        assertEquals(3, sticky2!!.listIndex)
        assertEquals("Second prompt", sticky2.text)
        assertTrue(sticky2.text.isNotBlank())
    }
}
