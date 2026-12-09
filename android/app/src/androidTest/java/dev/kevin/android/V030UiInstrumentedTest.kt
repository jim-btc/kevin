package dev.kevin.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.kevin.android.data.HostStore
import dev.kevin.android.model.InlineEditDiff
import dev.kevin.android.model.InteractiveQuestion
import dev.kevin.android.model.InteractiveQuestionOption
import dev.kevin.android.model.SwarmBoardPost
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.ui.AgentLaunchPreset
import dev.kevin.android.ui.AskUserQuestionCard
import dev.kevin.android.ui.ChatSwarmLiveBar
import dev.kevin.android.ui.CloseAgentConfirmDialog
import dev.kevin.android.ui.InlineEditDiffCard
import dev.kevin.android.ui.NewAgentSheetDialog
import dev.kevin.android.ui.PendingAttachmentChip
import dev.kevin.android.ui.RenameAgentDialog
import dev.kevin.android.ui.SlashCommandDisplayItem
import dev.kevin.android.ui.SlashCommandSuggestionPopup
import dev.kevin.android.ui.SwarmMessageComposer
import dev.kevin.android.ui.SwarmWorkerInspectorSheet
import dev.kevin.android.ui.TofuHostKeyDialog
import dev.kevin.android.ui.theme.KevinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V030UiInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun newAgentSheetDialogSelectsPresetCwdAndLaunches() {
        var createdPreset: AgentLaunchPreset? = null
        var createdCwd: String? = null
        var createdWorkspaceId: String? = "sentinel"

        composeRule.setContent {
            KevinTheme {
                NewAgentSheetDialog(
                    recentCwds = listOf("/Users/dev/project-alpha", "/Users/dev/project-beta"),
                    existingWorkspaces = listOf("ws-1" to "Main"),
                    isSubmitting = false,
                    errorMessage = null,
                    onDismiss = {},
                    onCreate = { preset, cwd, _, wsId ->
                        createdPreset = preset
                        createdCwd = cwd
                        createdWorkspaceId = wsId
                    },
                )
            }
        }

        composeRule.onNodeWithText("Antigravity").performClick()
        composeRule.onNodeWithText("project-beta", substring = true).performClick()
        composeRule.onNodeWithText("Launch").performClick()

        assertEquals(AgentLaunchPreset.ANTIGRAVITY, createdPreset)
        assertEquals("/Users/dev/project-beta", createdCwd)
        assertNull(createdWorkspaceId)
    }

    @Test
    fun renameAndCloseAgentDialogsInvokeCallbacks() {
        var savedTitle: String? = null
        var resetCalled = false

        composeRule.setContent {
            KevinTheme {
                RenameAgentDialog(
                    currentTitle = "Old Tab",
                    onDismiss = {},
                    onSave = { savedTitle = it },
                    onResetDefault = { resetCalled = true },
                )
            }
        }

        composeRule.onNodeWithText("Reset").performClick()
        assertTrue(resetCalled)

        composeRule.onNodeWithText("Save").performClick()
        assertEquals("Old Tab", savedTitle)
    }

    @Test
    fun closeAgentConfirmDialogShowsWorkingWarningAndConfirms() {
        var confirmedForce: Boolean? = null

        composeRule.setContent {
            KevinTheme {
                CloseAgentConfirmDialog(
                    agentTitle = "Build Agent",
                    isWorking = true,
                    onDismiss = {},
                    onConfirm = { force -> confirmedForce = force },
                )
            }
        }

        composeRule.onNodeWithText("Build Agent", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Force close", substring = true).performClick()
        composeRule.onNodeWithText("Close", ignoreCase = true).performClick()

        assertEquals(true, confirmedForce)
    }

    @Test
    fun tofuHostKeyDialogFirstConnectAccepts() {
        var trustedDecision: Boolean? = null

        composeRule.setContent {
            KevinTheme {
                TofuHostKeyDialog(
                    host = "10.0.2.2",
                    port = 22,
                    keyType = "ssh-ed25519",
                    fingerprint = "SHA256:abc123fingerprint",
                    previousFingerprint = null,
                    onDecision = { trustedDecision = it },
                )
            }
        }

        composeRule.onNodeWithText("Verify SSH Host Key").assertIsDisplayed()
        composeRule.onNodeWithText("SHA256:abc123fingerprint").assertIsDisplayed()
        composeRule.onNodeWithText("Trust & Connect").performClick()

        assertEquals(true, trustedDecision)
    }

    @Test
    fun tofuHostKeyDialogKeyChangedWarnsAndRejects() {
        var trustedDecision: Boolean? = null

        composeRule.setContent {
            KevinTheme {
                TofuHostKeyDialog(
                    host = "10.0.2.2",
                    port = 22,
                    keyType = "ssh-ed25519",
                    fingerprint = "SHA256:newKey999",
                    previousFingerprint = "SHA256:oldKey111",
                    onDecision = { trustedDecision = it },
                )
            }
        }

        composeRule.onNodeWithText("Host Key Changed", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("SHA256:oldKey111").assertIsDisplayed()
        composeRule.onNodeWithText("SHA256:newKey999").assertIsDisplayed()
        composeRule.onNodeWithText("Reject (Recommended)").performClick()

        assertEquals(false, trustedDecision)
    }

    @Test
    fun askUserQuestionCardTapsOption() {
        var selectedOptionLabel: String? = null
        val q = InteractiveQuestion(
            prompt = "Choose deployment target",
            header = "Deploy",
            options = listOf(
                InteractiveQuestionOption(1, "Staging", "Preview environment"),
                InteractiveQuestionOption(2, "Production", "Live release"),
            ),
        )

        composeRule.setContent {
            KevinTheme {
                AskUserQuestionCard(
                    questions = listOf(q),
                    isLatest = true,
                    answeredLabels = setOf("Staging"),
                    onSelectOption = { _, opt -> selectedOptionLabel = opt.label },
                )
            }
        }

        composeRule.onNodeWithText("Choose deployment target").assertIsDisplayed()
        composeRule.onNodeWithText("Sent").assertIsDisplayed()
        composeRule.onNodeWithText("Production", substring = true).performClick()

        assertEquals("Production", selectedOptionLabel)
    }

    @Test
    fun slashCommandPopupFiltersAndSelectsCommand() {
        var picked: String? = null
        val commands = listOf(
            SlashCommandDisplayItem("/compact", "Compact context", "built-in"),
            SlashCommandDisplayItem("/clear", "Clear screen", "built-in"),
            SlashCommandDisplayItem("/commit", "Create git commit", "skill"),
        )

        composeRule.setContent {
            KevinTheme {
                SlashCommandSuggestionPopup(
                    query = "/com",
                    commands = commands,
                    onSelect = { picked = it },
                )
            }
        }

        composeRule.onNodeWithText("/compact").assertIsDisplayed()
        composeRule.onNodeWithText("/commit").assertIsDisplayed()
        composeRule.onNodeWithText("/compact").performClick()

        assertEquals("/compact", picked)
    }

    @Test
    fun inlineEditDiffAndLiveBarAndAttachmentChipRender() {
        var swarmOpened = false
        var attachmentRemoved = false

        composeRule.setContent {
            KevinTheme {
                androidx.compose.foundation.layout.Column {
                    ChatSwarmLiveBar(
                        swarmTitle = "Release Swarm",
                        activeCount = 2,
                        blockedCount = 1,
                        totalCount = 3,
                        onOpenSwarm = { swarmOpened = true },
                    )
                    InlineEditDiffCard(
                        diff = InlineEditDiff(
                            filePath = "src/Main.kt",
                            oldText = "val version = 1",
                            newText = "val version = 2",
                        ),
                    )
                    PendingAttachmentChip(
                        fileName = "screenshot.png",
                        isUploading = false,
                        error = null,
                        onRemove = { attachmentRemoved = true },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Release Swarm").performClick()
        assertTrue(swarmOpened)

        composeRule.onNodeWithText("Main.kt", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("val version = 1", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("val version = 2", substring = true).assertIsDisplayed()

        composeRule.onNodeWithText("screenshot.png", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Remove attachment").performClick()
        assertTrue(attachmentRemoved)
    }

    @Test
    fun swarmMessageComposerAndWorkerInspectorInteractCleanly() {
        var sentText: String? = null
        var sentTarget: String? = "unset"
        val members = listOf(
            SwarmMember(name = "coordinator", role = "coordinator", status = "working"),
            SwarmMember(name = "backend", role = "worker", status = "waiting", model = "hydrogen"),
        )

        composeRule.setContent {
            KevinTheme {
                SwarmMessageComposer(
                    members = members,
                    isSending = false,
                    errorMessage = null,
                    onSend = { txt, target ->
                        sentText = txt
                        sentTarget = target
                    },
                )
            }
        }

        composeRule.onNodeWithText("@backend").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("run tests")
        composeRule.onNodeWithContentDescription("Send").performClick()

        assertEquals("run tests", sentText)
        assertEquals("backend", sentTarget)
    }

    @Test
    fun swarmWorkerInspectorSheetShowsLogsAndRefreshes() {
        var refreshed = false
        val member = SwarmMember(name = "backend", role = "worker", status = "working", model = "hydrogen")

        composeRule.setContent {
            KevinTheme {
                SwarmWorkerInspectorSheet(
                    member = member,
                    isCliRoom = true,
                    workerLogs = "BUILD SUCCESSFUL in 2s",
                    isLoadingLogs = false,
                    recentPosts = listOf(
                        SwarmBoardPost(seq = 1, agent = "backend", text = "done", time = "06:00"),
                    ),
                    onRefreshLogs = { refreshed = true },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("BUILD SUCCESSFUL in 2s", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Refresh logs").performClick()
        assertTrue(refreshed)
    }

    @Test
    fun hostStoreEncryptedPersistenceRoundTripsV030Fields() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = HostStore(ctx)
        val keyId = HostStore.hostKeyId("test.local", 22)

        store.saveHostKeyFingerprint(keyId, "SHA256:testKeyRoundTrip")
        assertEquals("SHA256:testKeyRoundTrip", store.getHostKeyFingerprint(keyId))

        store.setPinnedSurfaceIds(setOf("surf-1", "surf-2"))
        assertEquals(setOf("surf-1", "surf-2"), store.loadPinnedSurfaceIds())

        store.setCustomTitles(mapOf("surf-1" to "Renamed Agent"))
        assertEquals("Renamed Agent", store.loadCustomTitles()["surf-1"])

        // Clean up test prefs
        store.clearHostKeyFingerprint(keyId)
        assertFalse(store.loadAllHostKeyFingerprints().containsKey(keyId))
        store.setPinnedSurfaceIds(emptySet())
        store.setCustomTitles(emptyMap())
    }
}
