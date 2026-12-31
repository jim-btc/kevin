package dev.kevin.android

import dev.kevin.android.model.InteractiveQuestion
import dev.kevin.android.model.InteractiveQuestionOption
import dev.kevin.android.model.QuestionWizardState
import dev.kevin.android.ssh.CmuxClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V082UpgradesTest {

    private val sampleQuestions = listOf(
        InteractiveQuestion(
            header = "Target",
            prompt = "Which environment?",
            multiSelect = false,
            options = listOf(
                InteractiveQuestionOption(1, "Staging"),
                InteractiveQuestionOption(2, "Production"),
            ),
        ),
        InteractiveQuestion(
            header = "Checks",
            prompt = "Which verifications to run?",
            multiSelect = true,
            options = listOf(
                InteractiveQuestionOption(1, "Unit tests"),
                InteractiveQuestionOption(2, "Lint"),
                InteractiveQuestionOption(3, "Smoke test"),
            ),
        ),
        InteractiveQuestion(
            header = "Notify",
            prompt = "Post summary after deploy?",
            multiSelect = false,
            options = listOf(
                InteractiveQuestionOption(1, "Yes"),
                InteractiveQuestionOption(2, "No"),
            ),
        ),
    )

    @Test
    fun wizardModeActivatesOnlyForMultipleQuestions() {
        assertFalse(QuestionWizardState.isWizardMode(emptyList()))
        assertFalse(QuestionWizardState.isWizardMode(listOf(sampleQuestions.first())))
        assertTrue(QuestionWizardState.isWizardMode(sampleQuestions))
    }

    @Test
    fun wizardSteppingAutoAdvancesSingleSelectAndTogglesMultiSelect() {
        var state = QuestionWizardState()
        assertEquals(0, state.currentStep)
        assertFalse(state.showReview)

        // Single-select question 0 auto-advances to question 1
        state = QuestionWizardState.selectOption(state, sampleQuestions, 0, 1)
        assertEquals(1, state.currentStep)
        assertEquals(setOf(1), state.selectedOptionsFor(0))
        assertFalse(state.showReview)

        // Multi-select question 1 toggles without auto-advancing
        state = QuestionWizardState.selectOption(state, sampleQuestions, 1, 1)
        state = QuestionWizardState.selectOption(state, sampleQuestions, 1, 3)
        assertEquals(1, state.currentStep)
        assertEquals(setOf(1, 3), state.selectedOptionsFor(1))
        // Toggling an existing option removes it
        state = QuestionWizardState.selectOption(state, sampleQuestions, 1, 1)
        assertEquals(setOf(3), state.selectedOptionsFor(1))
        state = QuestionWizardState.selectOption(state, sampleQuestions, 1, 1)

        // Next moves to final question 2
        state = QuestionWizardState.goNext(state, sampleQuestions.size)
        assertEquals(2, state.currentStep)
        assertFalse(state.showReview)

        // Answering final single-select question enters review mode
        state = QuestionWizardState.selectOption(state, sampleQuestions, 2, 1)
        assertTrue(state.showReview)
        assertTrue(state.allAnswered(sampleQuestions.size))

        // Back leaves review mode back to last question
        state = QuestionWizardState.goBack(state)
        assertFalse(state.showReview)
        assertEquals(2, state.currentStep)

        // Jump directly to step 0
        state = QuestionWizardState.jumpToStep(state, 0, sampleQuestions.size)
        assertEquals(0, state.currentStep)
        assertFalse(state.showReview)
    }

    @Test
    fun wizardFormatsCombinedAnswersCleanly() {
        val formatted = QuestionWizardState.formatCombinedAnswers(
            questions = sampleQuestions,
            selections = mapOf(
                0 to setOf(2),
                1 to setOf(1, 3),
                2 to setOf(1),
            ),
        )
        assertEquals(
            "1. Target: Production\n2. Checks: Unit tests, Smoke test\n3. Notify: Yes",
            formatted,
        )
    }

    @Test
    fun macCmuxRenameCommandQuotesSafelyAndConditionallyRenamesWorkspace() {
        val singlePaneCmd = CmuxClient.buildMacCmuxRenameCommand(
            surfaceId = "surface:12",
            workspaceId = "workspace:4",
            title = "-API's `refactor`",
            renameWorkspace = true,
        )
        assertNotNull(singlePaneCmd)
        assertTrue(singlePaneCmd!!.contains("rename-tab --workspace 'workspace:4' --surface 'surface:12' -- '-API'\\''s `refactor`'"))
        assertTrue(singlePaneCmd.contains("rename-workspace --workspace 'workspace:4' -- '-API'\\''s `refactor`'"))

        val multiPaneCmd = CmuxClient.buildMacCmuxRenameCommand(
            surfaceId = "surface:12",
            workspaceId = "workspace:4",
            title = "Worker 2",
            renameWorkspace = false,
        )
        assertNotNull(multiPaneCmd)
        assertTrue(multiPaneCmd!!.contains("rename-tab --workspace 'workspace:4' --surface 'surface:12' -- 'Worker 2'"))
        assertFalse(multiPaneCmd.contains("rename-workspace"))

        assertNull(CmuxClient.buildMacCmuxRenameCommand("", "workspace:4", "Valid", true))
        assertNull(CmuxClient.buildMacCmuxRenameCommand("surface:1", "workspace:4", "   ", true))
    }
}
