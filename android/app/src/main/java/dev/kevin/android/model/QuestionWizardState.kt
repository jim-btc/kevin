package dev.kevin.android.model

/**
 * Pure state machine and answer formatter for the multi-question wizard stepper
 * shown in Chat when an agent asks 2+ interactive questions in one turn
 * (inspired by upstream `STRML/kevin` `QuestionForm` in commit `2f0bdea`).
 */
data class QuestionWizardState(
    val currentStep: Int = 0,
    val selections: Map<Int, Set<Int>> = emptyMap(),
    val showReview: Boolean = false,
) {
    fun selectedOptionsFor(questionIndex: Int): Set<Int> = selections[questionIndex].orEmpty()

    fun answeredQuestionCount(questionCount: Int): Int =
        (0 until questionCount).count { selections[it]?.isNotEmpty() == true }

    fun allAnswered(questionCount: Int): Boolean =
        questionCount > 0 && answeredQuestionCount(questionCount) == questionCount

    companion object {
        fun isWizardMode(questions: List<InteractiveQuestion>): Boolean = questions.size > 1

        fun selectOption(
            state: QuestionWizardState,
            questions: List<InteractiveQuestion>,
            questionIndex: Int,
            optionIndex: Int,
        ): QuestionWizardState {
            val question = questions.getOrNull(questionIndex) ?: return state
            val existing = state.selections[questionIndex].orEmpty()
            return if (question.multiSelect) {
                val toggled = if (optionIndex in existing) existing - optionIndex else existing + optionIndex
                val nextSelections = if (toggled.isEmpty()) {
                    state.selections - questionIndex
                } else {
                    state.selections + (questionIndex to toggled)
                }
                state.copy(selections = nextSelections)
            } else {
                val nextSelections = state.selections + (questionIndex to setOf(optionIndex))
                val nextStep = if (questionIndex + 1 < questions.size) questionIndex + 1 else questionIndex
                val enterReview = questionIndex + 1 >= questions.size
                state.copy(
                    currentStep = nextStep,
                    selections = nextSelections,
                    showReview = enterReview,
                )
            }
        }

        fun goNext(state: QuestionWizardState, questionCount: Int): QuestionWizardState {
            if (questionCount <= 0) return state
            return if (state.currentStep + 1 < questionCount) {
                state.copy(currentStep = state.currentStep + 1, showReview = false)
            } else {
                state.copy(showReview = true)
            }
        }

        fun goBack(state: QuestionWizardState): QuestionWizardState {
            return if (state.showReview) {
                state.copy(showReview = false)
            } else {
                state.copy(currentStep = (state.currentStep - 1).coerceAtLeast(0))
            }
        }

        fun jumpToStep(state: QuestionWizardState, stepIndex: Int, questionCount: Int): QuestionWizardState {
            if (questionCount <= 0) return state
            return state.copy(
                currentStep = stepIndex.coerceIn(0, questionCount - 1),
                showReview = false,
            )
        }

        /**
         * Formats all chosen wizard answers into a concise, unambiguous numbered reply
         * sent cleanly to the agent.
         */
        fun formatCombinedAnswers(
            questions: List<InteractiveQuestion>,
            selections: Map<Int, Set<Int>>,
        ): String {
            val lines = buildList {
                questions.forEachIndexed { qIdx, question ->
                    val chosenIndices = selections[qIdx].orEmpty()
                    val chosenLabels = question.options
                        .filter { it.index in chosenIndices }
                        .map { it.label.trim() }
                        .filter { it.isNotEmpty() }
                    if (chosenLabels.isNotEmpty()) {
                        val title = question.header?.trim()?.takeIf { it.isNotEmpty() }
                            ?: question.prompt.trim().take(72)
                        add("${qIdx + 1}. $title: ${chosenLabels.joinToString(", ")}")
                    }
                }
            }
            return lines.joinToString("\n")
        }
    }
}
