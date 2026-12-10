package dev.kevin.android

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.kevin.android.data.HostStore
import dev.kevin.android.data.PromptSnippet
import dev.kevin.android.model.ActionQueueItem
import dev.kevin.android.model.ActionQueueKind
import dev.kevin.android.model.AgentFilterMode
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.ui.ActionQueueTriageSheet
import dev.kevin.android.ui.AgentSearchAndFilterBar
import dev.kevin.android.ui.ChatScreen
import dev.kevin.android.ui.DiffstatBadge
import dev.kevin.android.ui.FilterChipOption
import dev.kevin.android.ui.PromptSnippetItem
import dev.kevin.android.ui.SnippetsSheetDialog
import dev.kevin.android.ui.theme.KevinTheme
import dev.kevin.android.viewmodel.ChatSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V040UiInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun agentSearchAndFilterBarUpdatesQueryAndSelection() {
        var latestQuery = ""
        var latestMode = AgentFilterMode.ALL.name

        val options = listOf(
            FilterChipOption(AgentFilterMode.ALL.name, AgentFilterMode.ALL.label, 4),
            FilterChipOption(AgentFilterMode.NEEDS_YOU.name, AgentFilterMode.NEEDS_YOU.label, 1),
            FilterChipOption(AgentFilterMode.WORKING.name, AgentFilterMode.WORKING.label, 2),
            FilterChipOption(AgentFilterMode.UNREAD.name, AgentFilterMode.UNREAD.label, 1),
        )

        composeRule.setContent {
            KevinTheme {
                var query by remember { mutableStateOf("") }
                var selectedKey by remember { mutableStateOf(AgentFilterMode.ALL.name) }

                AgentSearchAndFilterBar(
                    query = query,
                    onQueryChange = {
                        query = it
                        latestQuery = it
                    },
                    options = options,
                    selectedKey = selectedKey,
                    onSelectKey = {
                        selectedKey = it
                        latestMode = it
                    },
                )
            }
        }

        composeRule.onNodeWithText("Search agents, repos, folders...").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextInput("kevin")
        composeRule.waitForIdle()
        assertEquals("kevin", latestQuery)

        composeRule.onNodeWithText("Working (2)").performClick()
        assertEquals(AgentFilterMode.WORKING.name, latestMode)

        composeRule.onNodeWithContentDescription("Clear search").performClick()
        assertEquals("", latestQuery)
    }

    @Test
    fun diffstatBadgeDisplaysAdditionsDeletionsAndFiles() {
        composeRule.setContent {
            KevinTheme {
                Column {
                    DiffstatBadge(additions = 42, deletions = 12, changedFiles = 3)
                    DiffstatBadge(additions = 0, deletions = 0, changedFiles = 2)
                    DiffstatBadge(additions = 0, deletions = 0, changedFiles = 0)
                }
            }
        }

        composeRule.onNodeWithText("+42").assertIsDisplayed()
        composeRule.onNodeWithText("-12").assertIsDisplayed()
        composeRule.onNodeWithText("2f").assertIsDisplayed()
        composeRule.onNodeWithText("0f").assertDoesNotExist()
    }

    @Test
    fun actionQueueTriageSheetStepsThroughItemsAndSubmitsChoice() {
        var submittedSurfaceId: String? = null
        var submittedChoice: PromptChoice? = null
        var sentReply: Pair<String, String>? = null

        val approveChoice = PromptChoice(
            id = "c1",
            label = "Approve",
            key = "1",
            style = ChoiceStyle.APPROVE,
            badge = "Enter",
        )
        val declineChoice = PromptChoice(
            id = "c2",
            label = "Decline",
            key = "2",
            style = ChoiceStyle.DECLINE,
        )

        val item1 = ActionQueueItem(
            agent = sampleAgent(
                surfaceId = "surf-1",
                title = "Build Runner",
                status = AgentStatus.BLOCKED,
                summary = AgentSummary(kind = "ask", text = "Run gradle check?", atMs = 1_000L),
            ),
            kind = ActionQueueKind.BLOCKED,
            waitingSinceMs = 1_000L,
            sortTimestampMs = 1_000L,
            prompt = PromptSnapshot(
                title = "Run shell command?",
                detailText = "./gradlew testDebugUnitTest",
                isMonospacedDetail = true,
                choices = listOf(approveChoice, declineChoice),
                fingerprint = "fp-1",
            ),
        )
        val item2 = ActionQueueItem(
            agent = sampleAgent(
                surfaceId = "surf-2",
                title = "Docs Agent",
                status = AgentStatus.DONE,
                summary = AgentSummary(kind = "said", text = "Finished refactoring", atMs = 2_000L),
            ),
            kind = ActionQueueKind.DONE,
            waitingSinceMs = 2_000L,
            sortTimestampMs = 2_000L,
        )

        composeRule.setContent {
            KevinTheme {
                ActionQueueTriageSheet(
                    queue = listOf(item1, item2),
                    onEnrichPrompt = {},
                    onSubmitChoice = { sid, choice ->
                        submittedSurfaceId = sid
                        submittedChoice = choice
                    },
                    onSendReply = { sid, msg ->
                        sentReply = sid to msg
                    },
                    onOpenAgent = { _, _ -> },
                    onDismissItem = {},
                    onClose = {},
                )
            }
        }

        composeRule.onNodeWithText("Triage 1 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Run shell command?").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Next item").performClick()
        composeRule.onNodeWithText("Triage 2 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Finished refactoring").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Previous item").performClick()
        composeRule.onNodeWithText("Triage 1 of 2").assertIsDisplayed()

        composeRule.onNodeWithText("1. Approve").performClick()
        assertEquals("surf-1", submittedSurfaceId)
        assertEquals(approveChoice, submittedChoice)

        composeRule.onNode(hasSetTextAction()).performTextInput("looks good")
        composeRule.onNodeWithContentDescription("Send quick reply").performClick()
        assertEquals("surf-1" to "looks good", sentReply)
    }

    @Test
    fun snippetsSheetInsertsCreatesAndDeletesSnippets() {
        var insertedBody: String? = null
        var dismissed = false
        val deletedIds = mutableListOf<String>()

        composeRule.setContent {
            KevinTheme {
                val snippets = remember {
                    mutableStateListOf(
                        PromptSnippetItem("s-1", "Run tests", "Run all unit tests", "Testing"),
                        PromptSnippetItem("s-2", "Review diff", "Inspect git diff for bugs", "Review"),
                    )
                }
                SnippetsSheetDialog(
                    snippets = snippets,
                    onInsert = { insertedBody = it },
                    onSaveSnippet = { id, title, body, category ->
                        snippets.add(
                            PromptSnippetItem(
                                id = id ?: "s-new",
                                title = title,
                                body = body,
                                category = category,
                            ),
                        )
                    },
                    onDeleteSnippet = { id ->
                        deletedIds.add(id)
                        snippets.removeAll { it.id == id }
                    },
                    onDismiss = { dismissed = true },
                )
            }
        }

        // Create a new snippet
        composeRule.onNodeWithText("New").performClick()
        composeRule.onNodeWithText("Title").performTextInput("Deploy check")
        composeRule.onNodeWithText("Prompt text").performTextInput("Verify staging health")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Deploy check").assertIsDisplayed()

        // Delete the first snippet ("Run tests")
        composeRule.onAllNodesWithContentDescription("Delete snippet")[0].performClick()
        assertEquals(listOf("s-1"), deletedIds)
        composeRule.onNodeWithText("Run tests").assertDoesNotExist()

        // Tap the newly created snippet to insert & dismiss
        composeRule.onNodeWithText("Deploy check").performClick()
        assertEquals("Verify staging health", insertedBody)
        assertTrue(dismissed)
    }

    @Test
    fun hostStoreSnippetsRoundTripOnAndroidKeystore() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = HostStore(ctx)
        val original = store.loadSnippets()

        try {
            val created = PromptSnippet(
                id = "test-v040-snippet",
                title = "Smoke Check",
                body = "Run smoke tests and summarize.",
                category = "Testing",
            )
            store.upsertSnippet(created)
            val afterInsert = store.loadSnippets()
            assertTrue(afterInsert.any { it.id == created.id && it.body == created.body })

            val updated = created.copy(body = "Run full smoke suite.")
            store.upsertSnippet(updated)
            val afterUpdate = store.loadSnippets().first { it.id == created.id }
            assertEquals("Run full smoke suite.", afterUpdate.body)

            store.deleteSnippet(created.id)
            val afterDelete = store.loadSnippets()
            assertFalse(afterDelete.any { it.id == created.id })
        } finally {
            store.saveSnippets(original)
        }
    }

    @Test
    fun chatScreenAutoScrollsToBottomWithoutTriggeringLoadOlder() {
        var loadOlderCount = 0
        val rows = (1..30).flatMap { idx ->
            listOf(
                ProjectedTranscriptRow(seq = idx * 2 - 1, role = "user", text = "User turn $idx"),
                ProjectedTranscriptRow(
                    seq = idx * 2,
                    role = "assistant",
                    text = if (idx == 30) {
                        (1..12).joinToString("\n") { "Final detailed line $it" } + "\nLATEST_BOTTOM_MARKER"
                    } else {
                        "Assistant reply for turn $idx with several lines of output."
                    },
                ),
            )
        }

        composeRule.setContent {
            KevinTheme {
                ChatScreen(
                    agent = sampleAgent("surf-scroll", "Scroll Test", AgentStatus.IDLE),
                    chatState = ChatSessionState(
                        surfaceId = "surf-scroll",
                        transcriptPath = "/tmp/test.jsonl",
                        rows = rows,
                        isLoading = false,
                        hasMoreOlder = true,
                    ),
                    blockedQueueItem = null,
                    queueCount = 0,
                    onBack = {},
                    onSwitchSurface = {},
                    onJumpNext = {},
                    onRefresh = {},
                    onLoadOlder = { loadOlderCount++ },
                    onSendMessage = {},
                    onSubmitChoice = {},
                    onRefreshPrompt = {},
                    onDismissPrompt = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("LATEST_BOTTOM_MARKER", substring = true).assertIsDisplayed()
        assertEquals(0, loadOlderCount)
    }

    private fun sampleAgent(
        surfaceId: String,
        title: String,
        status: AgentStatus,
        summary: AgentSummary? = null,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "workstation.local",
        workspaceId = "ws-$surfaceId",
        workspaceTitle = "Workspace",
        surfaceId = surfaceId,
        title = title,
        cwd = "/Users/dev/repos/app-one",
        repoName = "app-one",
        agentSource = "claude",
        status = status,
        summary = summary,
        isUnread = true,
        waitingSinceMs = 1_000L,
        lastActivityMs = 1_000L,
    )
}
