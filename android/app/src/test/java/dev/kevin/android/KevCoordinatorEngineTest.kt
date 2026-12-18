package dev.kevin.android

import dev.kevin.android.coordinator.KevChatMessage
import dev.kevin.android.coordinator.KevCoordinatorEngine
import dev.kevin.android.coordinator.KevEndpointConfig
import dev.kevin.android.coordinator.KevProviderKind
import dev.kevin.android.coordinator.KevRole
import dev.kevin.android.coordinator.KevStagedActionKind
import dev.kevin.android.coordinator.KevWorldSnapshot
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.AgentSummary
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.PromptChoice
import dev.kevin.android.model.PromptSnapshot
import dev.kevin.android.model.SwarmMember
import dev.kevin.android.model.SwarmRoomSnapshot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class KevCoordinatorEngineTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun sampleAgent(
        surfaceId: String,
        title: String,
        status: AgentStatus,
        repoName: String? = "kevin",
        agentSource: String? = "claude",
        summaryText: String? = null,
    ): AgentItem = AgentItem(
        hostId = "host-1",
        hostName = "mac-studio",
        workspaceId = "ws-1",
        workspaceTitle = "main",
        surfaceId = surfaceId,
        title = title,
        cwd = "/Users/dev/kevin",
        repoName = repoName,
        agentSource = agentSource,
        status = status,
        summary = summaryText?.let { AgentSummary(kind = "said", text = it, atMs = 1_000L) },
        isUnread = false,
        waitingSinceMs = 1_000L,
        lastActivityMs = 2_000L,
    )

    private fun sampleSnapshot(): KevWorldSnapshot {
        val blockedAgent = sampleAgent(
            surfaceId = "surf-blocked-1",
            title = "refactor-auth",
            status = AgentStatus.BLOCKED,
            summaryText = "Waiting to run gradle test",
        )
        val workingAgent = sampleAgent(
            surfaceId = "surf-work-2",
            title = "api-worker",
            status = AgentStatus.WORKING,
            repoName = "heeler",
            agentSource = "codex",
            summaryText = null, // deliberately empty to verify no hallucination
        )
        val prompts = mapOf(
            "surf-blocked-1" to PromptSnapshot(
                title = "Run shell command: ./gradlew test?",
                detailText = "./gradlew test",
                isMonospacedDetail = true,
                choices = listOf(
                    PromptChoice(id = "c1", label = "Yes", key = "1", style = ChoiceStyle.APPROVE),
                    PromptChoice(id = "c2", label = "No", key = "2", style = ChoiceStyle.DECLINE),
                ),
                fingerprint = "fp-1",
            ),
            "surf-work-2" to PromptSnapshot(
                title = "Idle prompt",
                detailText = "",
                isMonospacedDetail = false,
                choices = listOf(PromptChoice(id = "i1", label = "Ignore", key = "1", style = ChoiceStyle.OPTION)),
                fingerprint = "fp-idle",
                isIdleTerminal = true,
            ),
        )
        val swarms = listOf(
            SwarmRoomSnapshot(
                title = "v060-release",
                members = listOf(
                    SwarmMember(name = "coordinator", status = "waiting"),
                    SwarmMember(name = "kev-engine", status = "working"),
                    SwarmMember(name = "kev-ui", status = "working", isStuck = true),
                ),
            ),
        )
        return KevCoordinatorEngine.buildWorldSnapshot(
            hostName = "mac-studio",
            connected = true,
            usingFastEdge = true,
            agents = listOf(blockedAgent, workingAgent),
            promptsBySurface = prompts,
            swarms = swarms,
        )
    }

    @Test
    fun buildWorldSnapshotMapsAgentsPromptsAndSwarmsAccurately() {
        val snapshot = sampleSnapshot()

        assertEquals("mac-studio", snapshot.hostName)
        assertTrue(snapshot.connected)
        assertTrue(snapshot.usingFastEdge)
        assertEquals(2, snapshot.agents.size)

        val blocked = snapshot.agents[0]
        assertEquals("surf-blocked-1", blocked.surfaceId)
        assertEquals("refactor-auth", blocked.displayName)
        assertEquals("BLOCKED", blocked.status)
        assertEquals("Waiting to run gradle test", blocked.summary)
        assertEquals("Run shell command: ./gradlew test?", blocked.blockedPromptTitle)
        assertEquals(listOf("1: Yes", "2: No"), blocked.blockedChoices)

        val working = snapshot.agents[1]
        assertEquals("surf-work-2", working.surfaceId)
        assertEquals("api-worker", working.displayName)
        assertEquals("WORKING", working.status)
        assertNull(working.summary)
        // Idle terminal prompts on non-blocked agents must not appear as blocked prompts
        assertNull(working.blockedPromptTitle)
        assertTrue(working.blockedChoices.isEmpty())

        assertEquals(1, snapshot.swarms.size)
        val swarm = snapshot.swarms[0]
        assertEquals("v060-release", swarm.title)
        assertEquals(2, swarm.workingCount)
        assertEquals(1, swarm.blockedCount)
        assertEquals(3, swarm.totalMembers)
    }

    @Test
    fun buildSystemPromptEnforcesAntiHallucinationSafetyGateAndDriveMode() {
        val snapshot = sampleSnapshot()
        val drivePrompt = KevCoordinatorEngine.buildSystemPrompt(snapshot, driveMode = true)
        val chatPrompt = KevCoordinatorEngine.buildSystemPrompt(snapshot, driveMode = false)

        // Anti-hallucination & exact surfaceId grounding
        assertTrue(drivePrompt.contains("NEVER invent", ignoreCase = true))
        assertTrue(drivePrompt.contains("exact surfaceId", ignoreCase = true))
        assertTrue(drivePrompt.contains("surf-blocked-1"))
        assertTrue(drivePrompt.contains("surf-work-2"))
        assertTrue(drivePrompt.contains("summary=(empty)"))

        // Safety gate instructions
        assertTrue(drivePrompt.contains("<kev_action>"))
        assertTrue(drivePrompt.contains("CLEAR_STAGED"))
        assertTrue(drivePrompt.contains("NEVER execute actions yourself", ignoreCase = true))

        // Drive mode vs standard chat mode
        assertTrue(drivePrompt.contains("1 to 3 short sentences"))
        assertTrue(drivePrompt.contains("NO markdown code blocks"))
        assertFalse(chatPrompt.contains("1 to 3 short sentences"))
    }

    @Test
    fun parseModelResponseHandlesSendMessageStopAndPromptChoiceWithSafetyGate() {
        val snapshot = sampleSnapshot()

        // 1. Valid SEND_MESSAGE
        val sendRaw = """
            I'll stage a message to api-worker to run unit tests.
            <kev_action>{"kind":"SEND_MESSAGE","surfaceId":"surf-work-2","payload":"Run unit tests now","reason":"Verify build"}</kev_action>
        """.trimIndent()
        val sendParsed = KevCoordinatorEngine.parseModelResponse(sendRaw, snapshot)
        assertEquals("I'll stage a message to api-worker to run unit tests.", sendParsed.replyText)
        assertFalse(sendParsed.clearStaged)
        assertNotNull(sendParsed.stagedAction)
        assertEquals(KevStagedActionKind.SEND_MESSAGE, sendParsed.stagedAction?.kind)
        assertEquals("surf-work-2", sendParsed.stagedAction?.surfaceId)
        assertEquals("api-worker", sendParsed.stagedAction?.targetAgentName)
        assertEquals("Run unit tests now", sendParsed.stagedAction?.payload)
        assertEquals("Verify build", sendParsed.stagedAction?.reason)

        // 2. Valid SUBMIT_PROMPT_CHOICE (payload falls back to matched choice if omitted)
        val choiceRaw = """
            Staging approval choice 1 for refactor-auth.
            <kev_action>{"kind":"SUBMIT_PROMPT_CHOICE","surfaceId":"surf-blocked-1","choiceKey":"1","reason":"User approved tests"}</kev_action>
        """.trimIndent()
        val choiceParsed = KevCoordinatorEngine.parseModelResponse(choiceRaw, snapshot)
        assertEquals(KevStagedActionKind.SUBMIT_PROMPT_CHOICE, choiceParsed.stagedAction?.kind)
        assertEquals("1", choiceParsed.stagedAction?.choiceKey)
        assertEquals("1: Yes", choiceParsed.stagedAction?.payload)
        assertEquals("refactor-auth", choiceParsed.stagedAction?.targetAgentName)

        // 3. Valid STOP_AGENT
        val stopRaw = """
            Staging stop for api-worker.
            <kev_action>{"kind":"STOP_AGENT","surfaceId":"surf-work-2","reason":"No longer needed"}</kev_action>
        """.trimIndent()
        val stopParsed = KevCoordinatorEngine.parseModelResponse(stopRaw, snapshot)
        assertEquals(KevStagedActionKind.STOP_AGENT, stopParsed.stagedAction?.kind)
        assertEquals("surf-work-2", stopParsed.stagedAction?.surfaceId)
        assertEquals("No longer needed", stopParsed.stagedAction?.payload)

        // 4. Hallucinated / unknown surfaceId MUST be rejected by safety gate
        val hallucinatedRaw = """
            Sending to ghost agent.
            <kev_action>{"kind":"SEND_MESSAGE","surfaceId":"surf-does-not-exist","payload":"rm -rf /"}</kev_action>
        """.trimIndent()
        val hallucinatedParsed = KevCoordinatorEngine.parseModelResponse(hallucinatedRaw, snapshot)
        assertEquals("Sending to ghost agent.", hallucinatedParsed.replyText)
        assertNull(hallucinatedParsed.stagedAction)
        assertFalse(hallucinatedParsed.clearStaged)

        // 5. Empty payload SEND_MESSAGE rejected
        val emptyPayloadRaw = """
            Empty message.
            <kev_action>{"kind":"SEND_MESSAGE","surfaceId":"surf-work-2","payload":"   "}</kev_action>
        """.trimIndent()
        assertNull(KevCoordinatorEngine.parseModelResponse(emptyPayloadRaw, snapshot).stagedAction)

        // 6. Malformed JSON tolerated cleanly
        val malformedRaw = "Oops\n<kev_action>{not valid json}</kev_action>"
        val malformedParsed = KevCoordinatorEngine.parseModelResponse(malformedRaw, snapshot)
        assertEquals("Oops", malformedParsed.replyText)
        assertNull(malformedParsed.stagedAction)

        // 7. CLEAR_STAGED
        val clearRaw = "Cleared.\n<kev_action>{\"kind\":\"CLEAR_STAGED\"}</kev_action>"
        val clearParsed = KevCoordinatorEngine.parseModelResponse(clearRaw, snapshot)
        assertEquals("Cleared.", clearParsed.replyText)
        assertNull(clearParsed.stagedAction)
        assertTrue(clearParsed.clearStaged)
    }

    @Test
    fun answerLocallyWithoutApiKeyReturnsAccurateGroundedSummaries() {
        val snapshot = sampleSnapshot()

        val running = KevCoordinatorEngine.answerLocallyWithoutApiKey("What's running?", snapshot)
        assertNull(running.stagedAction)
        assertTrue(running.replyText.contains("api-worker"))
        assertTrue(running.replyText.contains("1 running"))

        val blocked = KevCoordinatorEngine.answerLocallyWithoutApiKey("Anything blocked?", snapshot)
        assertTrue(blocked.replyText.contains("refactor-auth"))
        assertTrue(blocked.replyText.contains("Run shell command: ./gradlew test?"))
        assertTrue(blocked.replyText.contains("1: Yes"))

        val swarms = KevCoordinatorEngine.answerLocallyWithoutApiKey("Check swarms", snapshot)
        assertTrue(swarms.replyText.contains("v060-release"))
        assertTrue(swarms.replyText.contains("2 working"))
        assertTrue(swarms.replyText.contains("1 blocked"))

        val status = KevCoordinatorEngine.answerLocallyWithoutApiKey("Status", snapshot)
        assertTrue(status.replyText.contains("mac-studio"))
        assertTrue(status.replyText.contains("Fast Edge"))
        assertTrue(status.replyText.contains("1 working, 1 blocked"))

        val disconnected = KevCoordinatorEngine.answerLocallyWithoutApiKey(
            "Status",
            KevWorldSnapshot(hostName = "mini", connected = false, usingFastEdge = false),
        )
        assertTrue(disconnected.replyText.contains("Not connected to mini"))
    }

    @Test
    fun openAiRequestBuilderAndResponseParserWork() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            KevCoordinatorEngine.buildOpenAiUrl("https://api.openai.com/v1/"),
        )

        val history = listOf(
            KevChatMessage(id = "1", role = KevRole.USER, text = "Hi"),
            KevChatMessage(id = "2", role = KevRole.KEV, text = "Hello"),
            KevChatMessage(id = "3", role = KevRole.KEV, text = "Network err", isError = true),
        )
        val body = KevCoordinatorEngine.buildOpenAiRequestBody(
            model = "gpt-4o-mini",
            systemPrompt = "SYS",
            history = history,
            userText = "Status?",
        )
        val parsedReq = json.parseToJsonElement(body).jsonObject
        assertEquals("gpt-4o-mini", parsedReq["model"]?.jsonPrimitive?.content)
        val messages = parsedReq["messages"]!!.jsonArray
        assertEquals(4, messages.size) // system + Hi + Hello + Status? (error skipped)
        assertEquals("system", messages[0].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("user", messages[3].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("Status?", messages[3].jsonObject["content"]?.jsonPrimitive?.content)

        val okResponse = """
            {"choices":[{"message":{"role":"assistant","content":"All clear."}}]}
        """.trimIndent()
        assertEquals("All clear.", KevCoordinatorEngine.parseOpenAiResponse(okResponse))

        val partsResponse = """
            {"choices":[{"message":{"role":"assistant","content":[{"type":"text","text":"Part A "},{"type":"text","text":"Part B"}]}}]}
        """.trimIndent()
        assertEquals("Part A Part B", KevCoordinatorEngine.parseOpenAiResponse(partsResponse))
    }

    @Test
    fun anthropicRequestBuilderAndResponseParserWork() {
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            KevCoordinatorEngine.buildAnthropicUrl("https://api.anthropic.com/"),
        )

        val history = listOf(
            // Leading assistant message should be dropped for Anthropic alternation validity
            KevChatMessage(id = "0", role = KevRole.KEV, text = "Welcome"),
            KevChatMessage(id = "1", role = KevRole.USER, text = "Check fleet"),
            KevChatMessage(id = "2", role = KevRole.KEV, text = "One blocked"),
        )
        val body = KevCoordinatorEngine.buildAnthropicRequestBody(
            model = "claude-3-5-sonnet-latest",
            systemPrompt = "SYS_ANTHROPIC",
            history = history,
            userText = "Approve it",
        )
        val parsedReq = json.parseToJsonElement(body).jsonObject
        assertEquals("claude-3-5-sonnet-latest", parsedReq["model"]?.jsonPrimitive?.content)
        assertEquals(512, parsedReq["max_tokens"]?.jsonPrimitive?.int)
        assertEquals("SYS_ANTHROPIC", parsedReq["system"]?.jsonPrimitive?.content)
        val messages = parsedReq["messages"]!!.jsonArray
        assertEquals(3, messages.size)
        assertEquals("user", messages[0].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("assistant", messages[1].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("user", messages[2].jsonObject["role"]?.jsonPrimitive?.content)

        val okResponse = """
            {"id":"msg_1","content":[{"type":"text","text":"Line 1"},{"type":"tool_use","id":"t1"},{"type":"text","text":"Line 2"}]}
        """.trimIndent()
        assertEquals("Line 1\nLine 2", KevCoordinatorEngine.parseAnthropicResponse(okResponse))
    }

    @Test
    fun geminiRequestBuilderAndResponseParserWork() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=k123",
            KevCoordinatorEngine.buildGeminiUrl(
                baseUrl = "https://generativelanguage.googleapis.com/",
                model = "gemini-2.5-flash",
                apiKey = "k123",
            ),
        )

        val history = listOf(
            KevChatMessage(id = "1", role = KevRole.USER, text = "Any blockers?"),
            KevChatMessage(id = "2", role = KevRole.KEV, text = "One on refactor-auth."),
        )
        val body = KevCoordinatorEngine.buildGeminiRequestBody(
            systemPrompt = "SYS_GEMINI",
            history = history,
            userText = "Tell me more",
        )
        val parsedReq = json.parseToJsonElement(body).jsonObject
        assertEquals(
            "SYS_GEMINI",
            parsedReq["systemInstruction"]?.jsonObject
                ?.get("parts")?.jsonArray?.get(0)?.jsonObject
                ?.get("text")?.jsonPrimitive?.content,
        )
        val contents = parsedReq["contents"]!!.jsonArray
        assertEquals(3, contents.size)
        assertEquals("user", contents[0].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("model", contents[1].jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("user", contents[2].jsonObject["role"]?.jsonPrimitive?.content)

        val okResponse = """
            {"candidates":[{"content":{"role":"model","parts":[{"text":"refactor-auth "},{"text":"needs test approval."}]}}]}
        """.trimIndent()
        assertEquals("refactor-auth needs test approval.", KevCoordinatorEngine.parseGeminiResponse(okResponse))
    }

    @Test(expected = IOException::class)
    fun parseGeminiResponseThrowsOnSafetyBlock() {
        KevCoordinatorEngine.parseGeminiResponse("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
    }

    @Test
    fun completeTurnUsesLocalFallbackWhenUnconfiguredAndParsesMockedHttpProviders() = runTest {
        val snapshot = sampleSnapshot()

        // Unconfigured (no API key, remote URL) -> local fallback, no network call
        val localResult = KevCoordinatorEngine.completeTurn(
            config = KevEndpointConfig(
                provider = KevProviderKind.OPENAI_COMPATIBLE,
                baseUrl = "https://api.openai.com/v1",
                model = "gpt-4o-mini",
                apiKey = "",
            ),
            snapshot = snapshot,
            history = emptyList(),
            userText = "Anything blocked?",
            driveMode = false,
            httpClient = OkHttpClient.Builder()
                .addInterceptor(Interceptor { throw AssertionError("Should not call network when unconfigured") })
                .build(),
        )
        assertTrue(localResult.replyText.contains("refactor-auth"))
        assertNull(localResult.stagedAction)

        // Configured Anthropic endpoint with mocked OkHttp interceptor
        var capturedPath: String? = null
        var capturedApiKey: String? = null
        var capturedVersion: String? = null
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedPath = req.url.encodedPath
                capturedApiKey = req.header("x-api-key")
                capturedVersion = req.header("anthropic-version")
                val jsonBody = """
                    {
                      "content": [
                        {
                          "type": "text",
                          "text": "Staged approval for refactor-auth.\n<kev_action>{\"kind\":\"SUBMIT_PROMPT_CHOICE\",\"surfaceId\":\"surf-blocked-1\",\"choiceKey\":\"1\",\"reason\":\"Approve gradle test\"}</kev_action>"
                        }
                      ]
                    }
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(jsonBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val remoteResult = KevCoordinatorEngine.completeTurn(
            config = KevEndpointConfig(
                provider = KevProviderKind.ANTHROPIC,
                baseUrl = "https://api.anthropic.com",
                model = "claude-3-5-sonnet-latest",
                apiKey = "sk-ant-test",
            ),
            snapshot = snapshot,
            history = emptyList(),
            userText = "Approve the test prompt",
            driveMode = true,
            httpClient = mockClient,
        )

        assertEquals("/v1/messages", capturedPath)
        assertEquals("sk-ant-test", capturedApiKey)
        assertEquals("2023-06-01", capturedVersion)
        assertEquals("Staged approval for refactor-auth.", remoteResult.replyText)
        assertEquals(KevStagedActionKind.SUBMIT_PROMPT_CHOICE, remoteResult.stagedAction?.kind)
        assertEquals("surf-blocked-1", remoteResult.stagedAction?.surfaceId)
        assertEquals("refactor-auth", remoteResult.stagedAction?.targetAgentName)
        assertEquals("1", remoteResult.stagedAction?.choiceKey)
    }
}
