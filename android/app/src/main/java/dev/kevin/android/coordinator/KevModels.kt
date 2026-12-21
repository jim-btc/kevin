package dev.kevin.android.coordinator

import kotlinx.serialization.Serializable

@Serializable
enum class KevProviderKind {
    OPENAI_COMPATIBLE,
    ANTHROPIC,
    GEMINI,
}

/**
 * Persisted configuration for the "Kev" Voice & Chat Coordinator.
 * Supports OpenAI-compatible endpoints (OpenAI, OpenRouter, Ollama, LM Studio),
 * Anthropic Messages API, and Google Gemini generateContent API.
 */
@Serializable
data class KevEndpointConfig(
    val provider: KevProviderKind = KevProviderKind.OPENAI_COMPATIBLE,
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val apiKey: String = "",
    val speakRepliesInDriveMode: Boolean = true,
    val speakRepliesInChat: Boolean = false,
    val speechRate: Float = 1.0f,
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && (
            apiKey.isNotBlank() ||
                baseUrl.contains("127.0.0.1") ||
                baseUrl.contains("localhost") ||
                baseUrl.contains("100.")
            )
}

enum class KevRole {
    USER,
    KEV,
    SYSTEM,
}

enum class KevStagedActionKind {
    SEND_MESSAGE,
    STOP_AGENT,
    SUBMIT_PROMPT_CHOICE,
}

/**
 * Two-step safety gate: Kev can ONLY stage an action.
 * Nothing is sent to any Mac agent until the user explicitly confirms.
 */
data class KevStagedAction(
    val id: String,
    val kind: KevStagedActionKind,
    val surfaceId: String,
    val targetAgentName: String,
    val payload: String,
    val choiceKey: String? = null,
    val reason: String = "",
)

data class KevChatMessage(
    val id: String,
    val role: KevRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val stagedAction: KevStagedAction? = null,
    val isError: Boolean = false,
)

data class KevAgentSummaryRow(
    val surfaceId: String,
    val displayName: String,
    val status: String,
    val repoName: String? = null,
    val agentSource: String? = null,
    val summary: String? = null,
    val blockedPromptTitle: String? = null,
    val blockedChoices: List<String> = emptyList(),
)

data class KevSwarmSummaryRow(
    val title: String,
    val workingCount: Int,
    val blockedCount: Int,
    val totalMembers: Int,
)

data class KevWorldSnapshot(
    val hostName: String?,
    val connected: Boolean,
    val usingFastEdge: Boolean,
    val agents: List<KevAgentSummaryRow> = emptyList(),
    val swarms: List<KevSwarmSummaryRow> = emptyList(),
    val capturedAtMs: Long = System.currentTimeMillis(),
)

data class KevUiState(
    val messages: List<KevChatMessage> = emptyList(),
    val stagedAction: KevStagedAction? = null,
    val isThinking: Boolean = false,
    val isDriveMode: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val statusBanner: String? = null,
    val scopedSurfaceId: String? = null,
    val scopedAgentName: String? = null,
)
