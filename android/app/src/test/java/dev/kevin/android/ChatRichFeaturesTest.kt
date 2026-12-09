package dev.kevin.android

import dev.kevin.android.model.BlobRef
import dev.kevin.android.model.ChatImageRef
import dev.kevin.android.model.ChatRowFilter
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ImageRefWire
import dev.kevin.android.model.InlineEditDiff
import dev.kevin.android.model.InteractiveQuestion
import dev.kevin.android.model.InteractiveQuestionOption
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.model.ToolSummaryWire
import dev.kevin.android.ui.SlashCommandDisplayItem
import dev.kevin.android.ui.filterSlashCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRichFeaturesTest {

    @Test
    fun askUserQuestionParsesStructuredOptionsHeadersAndMultiSelect() {
        val claudePayload = """
            {
              "questions": [
                {
                  "header": "Target",
                  "question": "Which build flavor should we ship?",
                  "multiSelect": false,
                  "options": [
                    {"label": "Release", "description": "Minified production APK"},
                    {"label": "Debug", "description": "Fast incremental build"}
                  ]
                },
                {
                  "header": "Checks",
                  "question": "Which checks should run?",
                  "multiSelect": true,
                  "options": [
                    {"label": "Unit tests"},
                    {"label": "Lint"}
                  ]
                }
              ]
            }
        """.trimIndent()

        val agyPayload = """
            {
              "questions": [
                {
                  "question": "Continue with migration?",
                  "is_multi_select": false,
                  "options": ["(Recommended) Yes", "No"]
                }
              ]
            }
        """.trimIndent()

        val rows = listOf(
            ProjectedTranscriptRow(
                seq = 10,
                type = "assistant",
                role = "assistant",
                text = "",
                tools = listOf(ToolSummaryWire(name = "AskUserQuestion", summary = claudePayload)),
            ),
            ProjectedTranscriptRow(
                seq = 11,
                type = "PLANNER_RESPONSE",
                role = "assistant",
                text = "",
                tools = listOf(ToolSummaryWire(name = "ask_question", summary = agyPayload)),
            ),
        )

        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(2, timeline.size)

        val claudeMsg = timeline[0] as ChatTimelineItem.AssistantMessage
        assertEquals(
            listOf("Which build flavor should we ship?\nWhich checks should run?"),
            claudeMsg.questions,
        )
        assertEquals(
            listOf(
                InteractiveQuestion(
                    prompt = "Which build flavor should we ship?",
                    header = "Target",
                    multiSelect = false,
                    options = listOf(
                        InteractiveQuestionOption(1, "Release", "Minified production APK"),
                        InteractiveQuestionOption(2, "Debug", "Fast incremental build"),
                    ),
                ),
                InteractiveQuestion(
                    prompt = "Which checks should run?",
                    header = "Checks",
                    multiSelect = true,
                    options = listOf(
                        InteractiveQuestionOption(1, "Unit tests", null),
                        InteractiveQuestionOption(2, "Lint", null),
                    ),
                ),
            ),
            claudeMsg.interactiveQuestions,
        )

        val agyMsg = timeline[1] as ChatTimelineItem.AssistantMessage
        assertEquals(1, agyMsg.interactiveQuestions.size)
        assertEquals("Continue with migration?", agyMsg.interactiveQuestions[0].prompt)
        assertFalse(agyMsg.interactiveQuestions[0].multiSelect)
        assertEquals(
            listOf(
                InteractiveQuestionOption(1, "(Recommended) Yes"),
                InteractiveQuestionOption(2, "No"),
            ),
            agyMsg.interactiveQuestions[0].options,
        )
    }

    @Test
    fun toolCallsExtractInlineEditDiffForEditEditFileReplaceAndWrite() {
        val longContent = (1..50).joinToString("\n") { "line $it" }

        val rows = listOf(
            ProjectedTranscriptRow(
                seq = 20,
                type = "assistant",
                role = "assistant",
                text = "",
                tools = listOf(
                    ToolSummaryWire(
                        name = "Edit",
                        summary = """{"file_path":"/Users/dev/app/Main.kt","old_string":"val x = 1","new_string":"val x = 2"}""",
                    ),
                    ToolSummaryWire(
                        name = "edit_file",
                        summary = """{"Path":"/Users/dev/app/Theme.kt","Target":"Color(0xFF000000)","Replacement":"Color(0xFF0D1117)"}""",
                    ),
                    ToolSummaryWire(
                        name = "replace_file_content",
                        summary = """{"TargetFile":"/Users/dev/app/View.kt","TargetContent":"oldLine()","ReplacementContent":"newLine()"}""",
                    ),
                    ToolSummaryWire(
                        name = "multi_replace_file_content",
                        summary = """{"TargetFile":"/Users/dev/app/Multi.kt","ReplacementChunks":[{"TargetContent":"a","ReplacementContent":"b"},{"TargetContent":"c","ReplacementContent":"d"}]}""",
                    ),
                    ToolSummaryWire(
                        name = "write_file",
                        summary = """{"Path":"/Users/dev/app/NewFile.kt","Content":${kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.serializer<String>(), longContent)}}""",
                    ),
                    ToolSummaryWire(
                        name = "read_file",
                        summary = """{"Path":"/Users/dev/app/Other.kt"}""",
                    ),
                ),
            ),
        )

        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(1, timeline.size)
        val group = timeline[0] as ChatTimelineItem.ToolGroup
        assertEquals(6, group.entries.size)

        assertEquals(
            InlineEditDiff("/Users/dev/app/Main.kt", "val x = 1", "val x = 2"),
            group.entries[0].editDiff,
        )
        assertEquals(
            InlineEditDiff("/Users/dev/app/Theme.kt", "Color(0xFF000000)", "Color(0xFF0D1117)"),
            group.entries[1].editDiff,
        )
        assertEquals(
            InlineEditDiff("/Users/dev/app/View.kt", "oldLine()", "newLine()"),
            group.entries[2].editDiff,
        )
        assertEquals(
            InlineEditDiff("/Users/dev/app/Multi.kt", "a\nc", "b\nd"),
            group.entries[3].editDiff,
        )

        val writeDiff = group.entries[4].editDiff
        assertNotNull(writeDiff)
        assertEquals("/Users/dev/app/NewFile.kt", writeDiff!!.filePath)
        assertEquals("", writeDiff.oldText)
        assertEquals(40, writeDiff.newText.lines().size)
        assertEquals("line 1", writeDiff.newText.lines().first())
        assertEquals("line 40", writeDiff.newText.lines().last())

        assertNull(group.entries[5].editDiff)
    }

    @Test
    fun markdownImageLinksBlobBlocksAndPlainPathsExtractChatImageRefs() {
        val rows = listOf(
            ProjectedTranscriptRow(
                seq = 30,
                type = "user",
                role = "user",
                text = "Check this screenshot ![ui bug](file:///Users/dev/screenshots/bug.png)",
                images = listOf(
                    ImageRefWire(blob = BlobRef(offset = 1024L, length = 4096, bytes = 3072)),
                ),
            ),
            ProjectedTranscriptRow(
                seq = 31,
                type = "assistant",
                role = "assistant",
                text = "",
                tools = listOf(
                    ToolSummaryWire(
                        name = "capture_image",
                        summary = """{"kind":"image","blobId":"blob-99","filePath":"/Users/dev/out/render.webp","alt":"Render"}""",
                    ),
                ),
            ),
            ProjectedTranscriptRow(
                seq = 32,
                type = "GENERIC",
                role = "tool",
                text = "Saved output image to /Users/dev/tmp/result.JPG successfully.",
                tools = listOf(ToolSummaryWire(name = "result", summary = "Saved output image")),
            ),
            ProjectedTranscriptRow(
                seq = 33,
                type = "assistant",
                role = "assistant",
                text = "Here is the chart: ![loss curve](/Users/dev/charts/loss.png) and also /Users/dev/charts/acc.jpeg",
            ),
        )

        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(3, timeline.size)

        val userMsg = timeline[0] as ChatTimelineItem.UserMessage
        assertEquals(
            listOf(
                ChatImageRef(blobId = "1024:4096", blobOffset = 1024L, blobLength = 4096),
                ChatImageRef(localPath = "/Users/dev/screenshots/bug.png", alt = "ui bug"),
            ),
            userMsg.images,
        )

        val toolGroup = timeline[1] as ChatTimelineItem.ToolGroup
        assertEquals(2, toolGroup.entries.size)
        assertEquals(
            listOf(
                ChatImageRef(
                    blobId = "blob-99",
                    localPath = "/Users/dev/out/render.webp",
                    alt = "Render",
                ),
            ),
            toolGroup.entries[0].images,
        )
        assertEquals(
            listOf(ChatImageRef(localPath = "/Users/dev/tmp/result.JPG")),
            toolGroup.entries[1].images,
        )

        val assistantMsg = timeline[2] as ChatTimelineItem.AssistantMessage
        assertEquals(
            listOf(
                ChatImageRef(localPath = "/Users/dev/charts/loss.png", alt = "loss curve"),
                ChatImageRef(localPath = "/Users/dev/charts/acc.jpeg"),
            ),
            assistantMsg.images,
        )
    }

    @Test
    fun existingChatRowFilterFilteringAndImageOnlyRowsWorkAsExpected() {
        val rows = listOf(
            ProjectedTranscriptRow(seq = 1, type = "last-prompt", role = "system", text = "ignored"),
            ProjectedTranscriptRow(seq = 2, type = "progress", role = "system", text = "50%"),
            ProjectedTranscriptRow(seq = 3, type = "user", role = "user", text = "<system-reminder>secret</system-reminder>"),
            ProjectedTranscriptRow(
                seq = 4,
                type = "user",
                role = "user",
                text = "",
                images = listOf(ImageRefWire(blob = BlobRef(offset = 10L, length = 20, bytes = 15))),
            ),
            ProjectedTranscriptRow(
                seq = 5,
                type = "assistant",
                role = "assistant",
                text = "<local-command-stdout>noise</local-command-stdout>All done.",
            ),
        )

        val displayable = ChatRowFilter.filterDisplayable(rows)
        assertEquals(listOf(4, 5), displayable.map { it.seq })

        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(2, timeline.size)
        val userImageOnly = timeline[0] as ChatTimelineItem.UserMessage
        assertEquals("", userImageOnly.text)
        assertEquals(1, userImageOnly.images.size)
        val assistantMsg = timeline[1] as ChatTimelineItem.AssistantMessage
        assertEquals("All done.", assistantMsg.text)
        assertTrue(assistantMsg.interactiveQuestions.isEmpty())
    }

    @Test
    fun slashCommandFilterPrioritizesPrefixMatchesAndStopsAfterWhitespace() {
        val commands = listOf(
            SlashCommandDisplayItem("/help", "Show available commands", "built-in"),
            SlashCommandDisplayItem("/compact", "Compact conversation context", "built-in"),
            SlashCommandDisplayItem("/review-pr", "Review pull request diff", "skill"),
            SlashCommandDisplayItem("/recompact", "Custom recompact skill", "skill"),
        )

        assertEquals(commands, filterSlashCommands("/", commands))
        assertEquals(
            listOf("/compact", "/recompact"),
            filterSlashCommands("/comp", commands).map { it.command },
        )
        assertEquals(
            listOf("/review-pr"),
            filterSlashCommands("/pull", commands).map { it.command },
        )
        assertTrue(filterSlashCommands("/compact ", commands).isEmpty())
        assertTrue(filterSlashCommands("compact", commands).isEmpty())
    }
}
