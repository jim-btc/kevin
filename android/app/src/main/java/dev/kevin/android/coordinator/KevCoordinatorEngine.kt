package dev.kevin.android.coordinator

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.model.SwarmRoomSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class KevSpokenGateIntent {
    NONE,
    CONFIRM,
    CANCEL,
}

data class KevParsedResponse(
    val replyText: String,
    val stagedAction: KevStagedAction? = null,
    val clearStaged: Boolean = false,
)

/**
 * Core engine for the "Kev" Voice & Chat Coordinator.
 *
 * Builds grounded fleet snapshots, enforces anti-hallucination and two-step safety-gate
 * prompting, parses `<kev_action>` proposals safely against known surface IDs, provides a
 * zero-API-key local status responder, and speaks to OpenAI-compatible, Anthropic, and
 * Gemini endpoints over OkHttp.
 */
object KevCoordinatorEngine {
    private const val ANTHROPIC_VERSION = "2023-06-01"
    private const val ANTHROPIC_MAX_TOKENS = 512
    private const val MAX_HISTORY_MESSAGES = 16
    private const val MAX_SUMMARY_CHARS = 240
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val ACTION_TAG_REGEX = Regex(
        pattern = """(?is)<kev_action>\s*(.*?)\s*</kev_action>""",
    )
    private val EMPTY_CODE_FENCE_REGEX = Regex(
        pattern = """(?m)^```[a-zA-Z0-9_-]*\s*\n\s*```$""",
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun buildWorldSnapshot(
        hostName: String?,
        connected: Boolean,
        usingFastEdge: Boolean,
        agents: List<AgentItem>,
        promptsBySurface: Map<String, PromptSnapshot>,
        swarms: List<SwarmRoomSnapshot>,
    ): KevWorldSnapshot {
        val agentRows = agents.map { agent ->
            val prompt = promptsBySurface[agent.surfaceId]?.takeIf {
                !it.isIdleTerminal || agent.status == AgentStatus.BLOCKED
            }
            val choices = prompt?.choices.orEmpty().mapNotNull { choice ->
                val label = choice.label.trim()
                val key = choice.key.trim()
                when {
                    key.isNotEmpty() && label.isNotEmpty() -> "$key: $label"
                    label.isNotEmpty() -> label
                    key.isNotEmpty() -> key
                    else -> null
                }
            }
            KevAgentSummaryRow(
                surfaceId = agent.surfaceId,
                displayName = agent.displayName,
                status = agent.status.name,
                repoName = agent.repoName?.trim()?.takeIf { it.isNotEmpty() },
                agentSource = agent.agentSource?.trim()?.takeIf { it.isNotEmpty() },
                summary = agent.summary?.text?.trim()?.takeIf { it.isNotEmpty() },
                blockedPromptTitle = prompt?.title?.trim()?.takeIf { it.isNotEmpty() },
                blockedChoices = choices,
            )
        }

        val swarmRows = swarms.map { swarm ->
            KevSwarmSummaryRow(
                title = swarm.displayTitle,
                workingCount = swarm.workingCount,
                blockedCount = swarm.stuckOrErrorCount,
                totalMembers = swarm.memberCount,
            )
        }

        return KevWorldSnapshot(
            hostName = hostName?.trim()?.takeIf { it.isNotEmpty() },
            connected = connected,
            usingFastEdge = usingFastEdge,
            agents = agentRows,
            swarms = swarmRows,
        )
    }

    private val SPOKEN_CONFIRM_PHRASES = setOf(
        "confirm",
        "confirm ok",
        "confirm okay",
        "yes confirm",
        "confirmed",
        "go ahead",
        "approve",
        "send it",
        "yes send it",
        "execute",
        "do it",
    )
    private val SPOKEN_CANCEL_PHRASES = setOf(
        "cancel",
        "cancel it",
        "cancel that",
        "abort",
        "never mind",
        "nevermind",
        "don't send",
        "dont send",
        "no cancel",
        "discard",
        "clear staged",
    )

    /**
     * Classifies short spoken utterances when a staged action is awaiting confirmation
     * (ported from upstream `STRML/kevin` commit `ae206ec`).
     */
    fun classifySpokenGateCommand(rawText: String): KevSpokenGateIntent {
        val normalized = rawText.lowercase()
            .replace(Regex("[^a-z0-9'\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return KevSpokenGateIntent.NONE
        if (normalized in SPOKEN_CANCEL_PHRASES) return KevSpokenGateIntent.CANCEL
        if (normalized in SPOKEN_CONFIRM_PHRASES) return KevSpokenGateIntent.CONFIRM
        return KevSpokenGateIntent.NONE
    }

    fun buildSystemPrompt(
        snapshot: KevWorldSnapshot,
        driveMode: Boolean,
        scopedSurfaceId: String? = null,
        scopedAgentName: String? = null,
    ): String {
        val sb = StringBuilder()
        sb.appendLine("You are Kev, the developer's mobile Mac-fleet supervisor.")
        sb.appendLine()
        sb.appendLine("STRICT ANTI-HALLUCINATION RULES:")
        sb.appendLine("- Ground every answer strictly in the LIVE FLEET SNAPSHOT below.")
        sb.appendLine("- NEVER invent, guess, or extrapolate session titles, agent statuses, summaries, repos, or prompt options when fields are empty, missing, or redacted.")
        sb.appendLine("- If an agent has no summary, state that no summary is available rather than fabricating one.")
        sb.appendLine("- Reference ONLY exact surfaceId values that appear in the snapshot.")
        sb.appendLine()

        if (!scopedSurfaceId.isNullOrBlank()) {
            val targetLabel = scopedAgentName?.takeIf { it.isNotBlank() } ?: scopedSurfaceId
            sb.appendLine("ACTIVE AGENT SCOPE:")
            sb.appendLine("- The user opened you directly from agent \"$targetLabel\" (surfaceId: $scopedSurfaceId).")
            sb.appendLine("- Default all questions and staged actions to this agent unless the user explicitly names another agent.")
            sb.appendLine()
        }

        if (driveMode) {
            sb.appendLine("DRIVE MODE (HANDS-FREE VOICE):")
            sb.appendLine("- Keep replies crisp and natural for text-to-speech: 1 to 2 short sentences of outcome.")
            sb.appendLine("- NEVER output markdown tables, unified diffs, fenced code blocks, bullet lists, or raw surfaceIds in prose (use agent display names in prose; put surfaceId only inside <kev_action>).")
            sb.appendLine()
        } else {
            sb.appendLine("STYLE:")
            sb.appendLine("- Be concise, factual, and scannable for a mobile screen.")
            sb.appendLine("- Avoid verbose tables, raw diffs, or huge code dumps unless the user explicitly asks for them.")
            sb.appendLine()
        }

        sb.appendLine("STRICT TWO-STEP SAFETY GATE:")
        sb.appendLine("- You NEVER execute actions yourself and NEVER claim or assume an action was executed.")
        sb.appendLine("- Proposing an action ONLY stages it on the user's screen for explicit confirmation.")
        sb.appendLine("- To propose sending a message, stopping an agent, or answering a blocked prompt, append at most ONE JSON block at the end of your reply using an exact surfaceId from the snapshot:")
        sb.appendLine("""<kev_action>{"kind":"SEND_MESSAGE|STOP_AGENT|SUBMIT_PROMPT_CHOICE","surfaceId":"...","payload":"...","choiceKey":"...","reason":"..."}</kev_action>""")
        sb.appendLine("- To clear a previously staged action, emit:")
        sb.appendLine("""<kev_action>{"kind":"CLEAR_STAGED"}</kev_action>""")
        sb.appendLine()

        sb.appendLine("LIVE FLEET SNAPSHOT:")
        val hostLabel = snapshot.hostName ?: "(none)"
        val linkState = when {
            !snapshot.connected -> "disconnected"
            snapshot.usingFastEdge -> "connected via Fast Edge"
            else -> "connected via SSH"
        }
        sb.appendLine("Host: $hostLabel ($linkState)")

        if (snapshot.agents.isEmpty()) {
            sb.appendLine("Agents: (none)")
        } else {
            sb.appendLine("Agents (${snapshot.agents.size}):")
            for (agent in snapshot.agents) {
                val meta = buildList {
                    agent.agentSource?.let { add("source=$it") }
                    agent.repoName?.let { add("repo=$it") }
                }.joinToString(", ")
                val metaSuffix = if (meta.isNotEmpty()) " [$meta]" else ""
                sb.append("- surfaceId=${agent.surfaceId} | name=${agent.displayName} | status=${agent.status}$metaSuffix")
                val summary = agent.summary?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SUMMARY_CHARS)
                if (summary != null) {
                    sb.append(" | summary=$summary")
                } else {
                    sb.append(" | summary=(empty)")
                }
                if (!agent.blockedPromptTitle.isNullOrBlank()) {
                    sb.append(" | blockedPrompt=${agent.blockedPromptTitle}")
                }
                if (agent.blockedChoices.isNotEmpty()) {
                    sb.append(" | choices=${agent.blockedChoices.joinToString("; ")}")
                }
                sb.appendLine()
            }
        }

        if (snapshot.swarms.isEmpty()) {
            sb.appendLine("Swarms: (none)")
        } else {
            sb.appendLine("Swarms (${snapshot.swarms.size}):")
            for (swarm in snapshot.swarms) {
                sb.appendLine(
                    "- ${swarm.title}: ${swarm.workingCount} working, ${swarm.blockedCount} blocked, ${swarm.totalMembers} total",
                )
            }
        }

        return sb.toString().trimEnd()
    }

    fun parseModelResponse(rawText: String, snapshot: KevWorldSnapshot): KevParsedResponse {
        val matches = ACTION_TAG_REGEX.findAll(rawText).toList()
        val stripped = ACTION_TAG_REGEX.replace(rawText, "")
            .replace(EMPTY_CODE_FENCE_REGEX, "")
            .trim()

        if (matches.isEmpty()) {
            return KevParsedResponse(
                replyText = stripped,
                stagedAction = null,
                clearStaged = false,
            )
        }

        var clearStaged = false
        var stagedAction: KevStagedAction? = null

        for (match in matches) {
            val rawJson = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (rawJson.isEmpty()) continue
            val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: continue
            val kindRaw = obj["kind"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase().orEmpty()
            if (kindRaw == "CLEAR_STAGED") {
                clearStaged = true
                stagedAction = null
                continue
            }

            val actionKind = when (kindRaw) {
                "SEND_MESSAGE" -> KevStagedActionKind.SEND_MESSAGE
                "STOP_AGENT" -> KevStagedActionKind.STOP_AGENT
                "SUBMIT_PROMPT_CHOICE" -> KevStagedActionKind.SUBMIT_PROMPT_CHOICE
                else -> null
            } ?: continue

            val surfaceId = obj["surfaceId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (surfaceId.isEmpty()) continue

            // Safety gate: reject any hallucinated or unknown surfaceId not present in the snapshot.
            val targetAgent = snapshot.agents.firstOrNull { it.surfaceId == surfaceId } ?: continue

            val payloadRaw = obj["payload"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val choiceKeyRaw = obj["choiceKey"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val reasonRaw = obj["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

            val validated = when (actionKind) {
                KevStagedActionKind.SEND_MESSAGE -> {
                    if (payloadRaw.isEmpty()) null
                    else KevStagedAction(
                        id = UUID.randomUUID().toString(),
                        kind = actionKind,
                        surfaceId = targetAgent.surfaceId,
                        targetAgentName = targetAgent.displayName,
                        payload = payloadRaw,
                        choiceKey = null,
                        reason = reasonRaw,
                    )
                }

                KevStagedActionKind.STOP_AGENT -> {
                    KevStagedAction(
                        id = UUID.randomUUID().toString(),
                        kind = actionKind,
                        surfaceId = targetAgent.surfaceId,
                        targetAgentName = targetAgent.displayName,
                        payload = payloadRaw.ifEmpty { reasonRaw.ifEmpty { "Stop ${targetAgent.displayName}" } },
                        choiceKey = null,
                        reason = reasonRaw,
                    )
                }

                KevStagedActionKind.SUBMIT_PROMPT_CHOICE -> {
                    val resolvedKey = choiceKeyRaw ?: payloadRaw.takeIf { it.isNotEmpty() }
                    if (resolvedKey == null) {
                        null
                    } else {
                        val matchedChoice = targetAgent.blockedChoices.firstOrNull {
                            it.startsWith("$resolvedKey:") || it.equals(resolvedKey, ignoreCase = true)
                        }
                        val resolvedPayload = payloadRaw.ifEmpty { matchedChoice ?: resolvedKey }
                        KevStagedAction(
                            id = UUID.randomUUID().toString(),
                            kind = actionKind,
                            surfaceId = targetAgent.surfaceId,
                            targetAgentName = targetAgent.displayName,
                            payload = resolvedPayload,
                            choiceKey = resolvedKey,
                            reason = reasonRaw,
                        )
                    }
                }
            }

            if (validated != null) {
                stagedAction = validated
                clearStaged = false
            }
        }

        return KevParsedResponse(
            replyText = stripped,
            stagedAction = stagedAction,
            clearStaged = clearStaged,
        )
    }

    fun answerLocallyWithoutApiKey(userPrompt: String, snapshot: KevWorldSnapshot): KevParsedResponse {
        val query = userPrompt.trim().lowercase()
        val hostLabel = snapshot.hostName ?: "your Mac"
        val transportLabel = if (snapshot.usingFastEdge) "Fast Edge" else "SSH"

        val blockedAgents = snapshot.agents.filter { isBlockedStatus(it.status) }
        val errorAgents = snapshot.agents.filter { isErrorStatus(it.status) }
        val workingAgents = snapshot.agents.filter { isWorkingStatus(it.status) }
        val doneAgents = snapshot.agents.filter { isDoneStatus(it.status) }

        if (!snapshot.connected && snapshot.agents.isEmpty() && snapshot.swarms.isEmpty()) {
            return KevParsedResponse(
                replyText = "Not connected to $hostLabel yet. Connect to a Mac host to inspect live agents and swarms.",
            )
        }

        val offlinePrefix = if (!snapshot.connected) "Disconnected from $hostLabel (showing last snapshot). " else ""

        val asksSwarms = query.contains("swarm") || query.contains("hive") || query.contains("room") || query.contains("board")
        val asksBlocked = query.contains("block") || query.contains("stuck") || query.contains("wait") ||
            query.contains("approval") || query.contains("prompt") || query.contains("error") || query.contains("fail")
        val asksRunning = query.contains("running") || query.contains("working") || query.contains("active")
        val asksSummaryOrStatus = query.isEmpty() || query.contains("status") || query.contains("summary") ||
            query.contains("summarize") || query.contains("progress") || query.contains("overview") ||
            query.contains("fleet") || query.contains("what's up") || query.contains("whats up")

        val reply = when {
            asksSwarms -> formatSwarmsSummary(offlinePrefix, hostLabel, snapshot.swarms)

            asksBlocked -> formatBlockedAndErrorSummary(offlinePrefix, hostLabel, snapshot.agents, blockedAgents, errorAgents)

            asksRunning -> formatRunningSummary(offlinePrefix, hostLabel, snapshot.agents, workingAgents)

            asksSummaryOrStatus -> formatOverallStatus(
                offlinePrefix = offlinePrefix,
                hostLabel = hostLabel,
                transportLabel = transportLabel,
                snapshot = snapshot,
                workingAgents = workingAgents,
                blockedAgents = blockedAgents,
                errorAgents = errorAgents,
                doneAgents = doneAgents,
            )

            else -> {
                val overview = formatOverallStatus(
                    offlinePrefix = offlinePrefix,
                    hostLabel = hostLabel,
                    transportLabel = transportLabel,
                    snapshot = snapshot,
                    workingAgents = workingAgents,
                    blockedAgents = blockedAgents,
                    errorAgents = errorAgents,
                    doneAgents = doneAgents,
                )
                "$overview Add an API key or local endpoint in Kev settings to enable freeform reasoning and staged actions."
            }
        }

        return KevParsedResponse(
            replyText = reply,
            stagedAction = null,
            clearStaged = false,
        )
    }

    suspend fun completeTurn(
        config: KevEndpointConfig,
        snapshot: KevWorldSnapshot,
        history: List<KevChatMessage>,
        userText: String,
        driveMode: Boolean,
        scopedSurfaceId: String? = null,
        scopedAgentName: String? = null,
        httpClient: OkHttpClient = defaultHttpClient,
    ): KevParsedResponse {
        if (!config.isConfigured) {
            return answerLocallyWithoutApiKey(userText, snapshot)
        }

        val systemPrompt = buildSystemPrompt(
            snapshot = snapshot,
            driveMode = driveMode,
            scopedSurfaceId = scopedSurfaceId,
            scopedAgentName = scopedAgentName,
        )
        val trimmedHistory = history
            .filter { !it.isError && it.role != KevRole.SYSTEM && it.text.isNotBlank() }
            .takeLast(MAX_HISTORY_MESSAGES)

        val rawResponseBody = withContext(Dispatchers.IO) {
            val request = buildHttpRequest(
                config = config,
                systemPrompt = systemPrompt,
                history = trimmedHistory,
                userText = userText,
            )
            httpClient.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val detail = extractErrorMessage(bodyText)
                        ?: response.message.ifBlank { "Request failed" }
                    throw IOException("${config.provider.name} HTTP ${response.code}: $detail")
                }
                bodyText
            }
        }

        val modelText = when (config.provider) {
            KevProviderKind.OPENAI_COMPATIBLE -> parseOpenAiResponse(rawResponseBody)
            KevProviderKind.ANTHROPIC -> parseAnthropicResponse(rawResponseBody)
            KevProviderKind.GEMINI -> parseGeminiResponse(rawResponseBody)
        }

        return parseModelResponse(modelText, snapshot)
    }

    fun buildOpenAiUrl(baseUrl: String): String =
        "${baseUrl.trimEnd('/')}/chat/completions"

    fun buildAnthropicUrl(baseUrl: String): String =
        "${baseUrl.trimEnd('/')}/v1/messages"

    fun buildGeminiUrl(baseUrl: String, model: String, apiKey: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        val encodedModel = URLEncoder.encode(model.trim(), StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        val encodedKey = URLEncoder.encode(apiKey.trim(), StandardCharsets.UTF_8.name())
        return "$cleanBase/v1beta/models/$encodedModel:generateContent?key=$encodedKey"
    }

    fun buildOpenAiRequestBody(
        model: String,
        systemPrompt: String,
        history: List<KevChatMessage>,
        userText: String,
    ): String {
        val messages = buildJsonArray {
            add(
                buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                },
            )
            for (msg in history) {
                if (msg.isError || msg.role == KevRole.SYSTEM || msg.text.isBlank()) continue
                add(
                    buildJsonObject {
                        put("role", if (msg.role == KevRole.USER) "user" else "assistant")
                        put("content", msg.text)
                    },
                )
            }
            add(
                buildJsonObject {
                    put("role", "user")
                    put("content", userText)
                },
            )
        }
        return buildJsonObject {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.2)
        }.toString()
    }

    fun parseOpenAiResponse(responseBody: String): String {
        val root = parseJsonObjectOrThrow(responseBody, "OpenAI")
        extractErrorMessage(root)?.let { throw IOException("OpenAI error: $it") }
        val choices = root["choices"] as? JsonArray
            ?: throw IOException("OpenAI response missing choices")
        val firstChoice = choices.firstOrNull()?.jsonObject
            ?: throw IOException("OpenAI response returned empty choices")
        val message = firstChoice["message"]?.jsonObject
            ?: throw IOException("OpenAI choice missing message")
        val contentElement = message["content"]
            ?: throw IOException("OpenAI message missing content")

        val text = when (contentElement) {
            is JsonPrimitive -> contentElement.contentOrNull.orEmpty()
            is JsonArray -> contentElement.mapNotNull { part ->
                (part as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
            }.joinToString("")
            else -> ""
        }.trim()

        if (text.isEmpty()) {
            throw IOException("OpenAI response contained empty text")
        }
        return text
    }

    fun buildAnthropicRequestBody(
        model: String,
        systemPrompt: String,
        history: List<KevChatMessage>,
        userText: String,
        maxTokens: Int = ANTHROPIC_MAX_TOKENS,
    ): String {
        val normalizedTurns = normalizeAlternatingTurns(
            history = history,
            userText = userText,
            userRole = "user",
            modelRole = "assistant",
        )
        val messages = buildJsonArray {
            for ((role, text) in normalizedTurns) {
                add(
                    buildJsonObject {
                        put("role", role)
                        put("content", text)
                    },
                )
            }
        }
        return buildJsonObject {
            put("model", model)
            put("max_tokens", maxTokens)
            put("system", systemPrompt)
            put("messages", messages)
        }.toString()
    }

    fun parseAnthropicResponse(responseBody: String): String {
        val root = parseJsonObjectOrThrow(responseBody, "Anthropic")
        extractErrorMessage(root)?.let { throw IOException("Anthropic error: $it") }
        val content = root["content"] as? JsonArray
            ?: throw IOException("Anthropic response missing content")
        val text = content.mapNotNull { block ->
            val obj = block as? JsonObject ?: return@mapNotNull null
            val type = obj["type"]?.jsonPrimitive?.contentOrNull
            if (type == null || type == "text") {
                obj["text"]?.jsonPrimitive?.contentOrNull
            } else {
                null
            }
        }.joinToString("\n").trim()

        if (text.isEmpty()) {
            throw IOException("Anthropic response contained no text blocks")
        }
        return text
    }

    fun buildGeminiRequestBody(
        systemPrompt: String,
        history: List<KevChatMessage>,
        userText: String,
    ): String {
        val normalizedTurns = normalizeAlternatingTurns(
            history = history,
            userText = userText,
            userRole = "user",
            modelRole = "model",
        )
        val contents = buildJsonArray {
            for ((role, text) in normalizedTurns) {
                add(
                    buildJsonObject {
                        put("role", role)
                        put(
                            "parts",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("text", text)
                                    },
                                )
                            },
                        )
                    },
                )
            }
        }
        return buildJsonObject {
            put(
                "systemInstruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("text", systemPrompt)
                                },
                            )
                        },
                    )
                },
            )
            put("contents", contents)
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", 0.2)
                },
            )
        }.toString()
    }

    fun parseGeminiResponse(responseBody: String): String {
        val root = parseJsonObjectOrThrow(responseBody, "Gemini")
        extractErrorMessage(root)?.let { throw IOException("Gemini error: $it") }
        val candidates = root["candidates"] as? JsonArray
        if (candidates.isNullOrEmpty()) {
            val blockReason = (root["promptFeedback"] as? JsonObject)
                ?.get("blockReason")?.jsonPrimitive?.contentOrNull
            if (!blockReason.isNullOrBlank()) {
                throw IOException("Gemini blocked response: $blockReason")
            }
            throw IOException("Gemini response missing candidates")
        }
        val firstCandidate = candidates.first().jsonObject
        val parts = firstCandidate["content"]?.jsonObject?.get("parts") as? JsonArray
            ?: throw IOException("Gemini candidate missing content parts")
        val text = parts.mapNotNull { part ->
            (part as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
        }.joinToString("").trim()

        if (text.isEmpty()) {
            throw IOException("Gemini response contained empty text")
        }
        return text
    }

    private fun buildHttpRequest(
        config: KevEndpointConfig,
        systemPrompt: String,
        history: List<KevChatMessage>,
        userText: String,
    ): Request {
        val trimmedKey = config.apiKey.trim()
        return when (config.provider) {
            KevProviderKind.OPENAI_COMPATIBLE -> {
                val payload = buildOpenAiRequestBody(config.model, systemPrompt, history, userText)
                val builder = Request.Builder()
                    .url(buildOpenAiUrl(config.baseUrl))
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json")
                if (trimmedKey.isNotEmpty()) {
                    builder.header("Authorization", "Bearer $trimmedKey")
                }
                builder.build()
            }

            KevProviderKind.ANTHROPIC -> {
                val payload = buildAnthropicRequestBody(config.model, systemPrompt, history, userText)
                val builder = Request.Builder()
                    .url(buildAnthropicUrl(config.baseUrl))
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json")
                    .header("anthropic-version", ANTHROPIC_VERSION)
                if (trimmedKey.isNotEmpty()) {
                    builder.header("x-api-key", trimmedKey)
                }
                builder.build()
            }

            KevProviderKind.GEMINI -> {
                val payload = buildGeminiRequestBody(systemPrompt, history, userText)
                Request.Builder()
                    .url(buildGeminiUrl(config.baseUrl, config.model, trimmedKey))
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json")
                    .build()
            }
        }
    }

    private fun normalizeAlternatingTurns(
        history: List<KevChatMessage>,
        userText: String,
        userRole: String,
        modelRole: String,
    ): List<Pair<String, String>> {
        val turns = mutableListOf<Pair<String, String>>()
        for (msg in history) {
            if (msg.isError || msg.role == KevRole.SYSTEM || msg.text.isBlank()) continue
            val role = if (msg.role == KevRole.USER) userRole else modelRole
            if (turns.isEmpty() && role != userRole) {
                continue
            }
            if (turns.isNotEmpty() && turns.last().first == role) {
                val merged = "${turns.last().second}\n\n${msg.text}"
                turns[turns.lastIndex] = role to merged
            } else {
                turns.add(role to msg.text)
            }
        }
        if (turns.isNotEmpty() && turns.last().first == userRole) {
            val merged = "${turns.last().second}\n\n$userText"
            turns[turns.lastIndex] = userRole to merged
        } else {
            turns.add(userRole to userText)
        }
        return turns
    }

    private fun parseJsonObjectOrThrow(raw: String, providerLabel: String): JsonObject {
        return runCatching { json.parseToJsonElement(raw).jsonObject }
            .getOrElse { err ->
                throw IOException("Invalid $providerLabel JSON response: ${err.message}", err)
            }
    }

    private fun extractErrorMessage(rawBody: String): String? {
        val obj = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return null
        return extractErrorMessage(obj)
    }

    private fun extractErrorMessage(root: JsonObject): String? {
        val err = root["error"] ?: return null
        return when (err) {
            is JsonObject -> err["message"]?.jsonPrimitive?.contentOrNull
                ?: err["type"]?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> err.contentOrNull
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun formatSwarmsSummary(
        offlinePrefix: String,
        hostLabel: String,
        swarms: List<KevSwarmSummaryRow>,
    ): String {
        if (swarms.isEmpty()) {
            return "${offlinePrefix}No active swarms on $hostLabel."
        }
        val details = swarms.joinToString("; ") { swarm ->
            "${swarm.title}: ${swarm.workingCount} working, ${swarm.blockedCount} blocked (${swarm.totalMembers} members)"
        }
        return "${offlinePrefix}${swarms.size} swarm(s) on $hostLabel — $details."
    }

    private fun formatBlockedAndErrorSummary(
        offlinePrefix: String,
        hostLabel: String,
        allAgents: List<KevAgentSummaryRow>,
        blockedAgents: List<KevAgentSummaryRow>,
        errorAgents: List<KevAgentSummaryRow>,
    ): String {
        if (blockedAgents.isEmpty() && errorAgents.isEmpty()) {
            return "${offlinePrefix}Nothing is blocked across ${allAgents.size} session(s) on $hostLabel."
        }
        val parts = mutableListOf<String>()
        if (blockedAgents.isNotEmpty()) {
            val blockedList = blockedAgents.joinToString("; ") { agent ->
                val promptTitle = agent.blockedPromptTitle?.let { ": \"$it\"" }.orEmpty()
                val choices = if (agent.blockedChoices.isNotEmpty()) {
                    " [${agent.blockedChoices.joinToString(", ")}]"
                } else {
                    ""
                }
                "${agent.displayName}$promptTitle$choices"
            }
            parts.add("${blockedAgents.size} blocked: $blockedList")
        }
        if (errorAgents.isNotEmpty()) {
            val errList = errorAgents.joinToString("; ") { agent ->
                val sum = agent.summary?.let { ": $it" }.orEmpty()
                "${agent.displayName}$sum"
            }
            parts.add("${errorAgents.size} in error: $errList")
        }
        return "$offlinePrefix${parts.joinToString(". ")}."
    }

    private fun formatRunningSummary(
        offlinePrefix: String,
        hostLabel: String,
        allAgents: List<KevAgentSummaryRow>,
        workingAgents: List<KevAgentSummaryRow>,
    ): String {
        if (workingAgents.isEmpty()) {
            return "${offlinePrefix}No agents are actively working on $hostLabel (${allAgents.size} total session(s))."
        }
        val list = workingAgents.joinToString("; ") { agent ->
            val repo = agent.repoName?.let { " ($it)" }.orEmpty()
            val summary = agent.summary?.let { " — $it" }.orEmpty()
            "${agent.displayName}$repo$summary"
        }
        return "${offlinePrefix}${workingAgents.size} running on $hostLabel: $list."
    }

    private fun formatOverallStatus(
        offlinePrefix: String,
        hostLabel: String,
        transportLabel: String,
        snapshot: KevWorldSnapshot,
        workingAgents: List<KevAgentSummaryRow>,
        blockedAgents: List<KevAgentSummaryRow>,
        errorAgents: List<KevAgentSummaryRow>,
        doneAgents: List<KevAgentSummaryRow>,
    ): String {
        val total = snapshot.agents.size
        val base = buildString {
            append(offlinePrefix)
            append("$hostLabel ($transportLabel): $total session(s) — ")
            append("${workingAgents.size} working, ${blockedAgents.size} blocked")
            if (errorAgents.isNotEmpty()) append(", ${errorAgents.size} error")
            if (doneAgents.isNotEmpty()) append(", ${doneAgents.size} done")
            append(".")
        }

        val extras = mutableListOf<String>()
        if (blockedAgents.isNotEmpty()) {
            extras.add(
                "Needs you: ${blockedAgents.joinToString(", ") { a ->
                    val title = a.blockedPromptTitle?.let { " ($it)" }.orEmpty()
                    "${a.displayName}$title"
                }}",
            )
        }
        if (workingAgents.isNotEmpty()) {
            extras.add(
                "Working: ${workingAgents.joinToString(", ") { a ->
                    val summary = a.summary?.let { " — $it" }.orEmpty()
                    "${a.displayName}$summary"
                }}",
            )
        }
        if (snapshot.swarms.isNotEmpty()) {
            val swarmSummary = snapshot.swarms.joinToString(", ") {
                "${it.title} (${it.workingCount}/${it.totalMembers} working, ${it.blockedCount} blocked)"
            }
            extras.add("Swarms: $swarmSummary")
        }

        return if (extras.isEmpty()) base else "$base ${extras.joinToString(". ")}."
    }

    private fun isBlockedStatus(status: String): Boolean {
        val s = status.trim().lowercase()
        return s == "blocked" || s == "needs you"
    }

    private fun isErrorStatus(status: String): Boolean {
        val s = status.trim().lowercase()
        return s == "error" || s == "failed"
    }

    private fun isWorkingStatus(status: String): Boolean {
        val s = status.trim().lowercase()
        return s == "working" || s == "running"
    }

    private fun isDoneStatus(status: String): Boolean {
        val s = status.trim().lowercase()
        return s == "done" || s == "completed"
    }
}
