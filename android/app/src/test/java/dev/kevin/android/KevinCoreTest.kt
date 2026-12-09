package dev.kevin.android

import dev.kevin.android.model.ActionQueueEngine
import dev.kevin.android.model.ActionQueueKind
import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.AgentStatus
import dev.kevin.android.model.ChatRowFilter
import dev.kevin.android.model.ChatTimelineItem
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.CmuxGrid
import dev.kevin.android.model.CmuxSpan
import dev.kevin.android.model.ProjectedTranscriptRow
import dev.kevin.android.model.SwarmRoomSnapshot
import dev.kevin.android.model.SwarmSource
import dev.kevin.android.model.ToolSummaryWire
import dev.kevin.android.ssh.GitDiffClient
import dev.kevin.android.ssh.PromptParser
import dev.kevin.android.ssh.QuotaFetcher
import dev.kevin.android.ssh.SwarmCliClient
import dev.kevin.android.terminal.TerminalBuffer
import dev.kevin.android.ui.SyntaxHighlighter
import dev.kevin.android.ui.groupAgentsForDisplay
import dev.kevin.android.ui.parseInlineMarkdown
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KevinCoreTest {

    @Test
    fun actionQueueSortsBlockedOldestFirstThenUnreadErrorsAndDoneNewestFirst() {
        val agents = listOf(
            makeAgent("done-old", AgentStatus.DONE, unread = true, at = 1_000L),
            makeAgent("done-new", AgentStatus.IDLE, unread = true, at = 5_000L),
            makeAgent("done-read", AgentStatus.DONE, unread = false, at = 9_000L),
            makeAgent("err-unread", AgentStatus.ERROR, unread = true, at = 3_000L),
            makeAgent("err-read", AgentStatus.ERROR, unread = false, at = 8_000L),
            makeAgent("blocked-newer", AgentStatus.BLOCKED, unread = false, at = 4_000L),
            makeAgent("blocked-oldest", AgentStatus.BLOCKED, unread = true, at = 2_000L),
            makeAgent("working", AgentStatus.WORKING, unread = true, at = 9_500L),
        )

        val queue = ActionQueueEngine.buildQueue(agents)

        assertEquals(
            listOf("blocked-oldest", "blocked-newer", "err-unread", "done-new", "done-old"),
            queue.map { it.agent.surfaceId },
        )
        assertEquals(ActionQueueKind.BLOCKED, queue[0].kind)
        assertEquals(ActionQueueKind.ERROR, queue[2].kind)
        assertEquals(ActionQueueKind.DONE, queue[3].kind)
    }

    @Test
    fun promptParserExtractsClaudeBashApprovalChoicesAndFingerprint() {
        val lines = listOf(
            "Bash command",
            "  $ git status && npm test",
            "Do you want to proceed?",
            "❯ 1. Yes",
            "  2. Yes, and don't ask again for git commands in this session",
            "  3. No",
        )
        val snap = PromptParser.parseLines(lines)
        assertEquals("Command Approval", snap.title)
        assertTrue(snap.isMonospacedDetail)
        assertEquals(3, snap.choices.size)
        assertEquals(ChoiceStyle.APPROVE, snap.choices[0].style)
        assertEquals("1", snap.choices[0].key)
        assertEquals(ChoiceStyle.APPROVE_PERSISTENT, snap.choices[1].style)
        assertEquals("Persists", snap.choices[1].badge)
        assertEquals(ChoiceStyle.DECLINE, snap.choices[2].style)

        val changed = PromptParser.parseLines(lines + "extra line")
        assertNotEquals(snap.fingerprint, changed.fingerprint)
    }

    @Test
    fun cmuxGridDeltaMergeUpdatesOnlyDirtyRows() {
        val base = CmuxGrid(
            rows = 3,
            columns = 40,
            rowSpans = listOf(
                CmuxSpan(row = 0, column = 0, text = "row0", cellWidth = 4),
                CmuxSpan(row = 1, column = 0, text = "row1-old", cellWidth = 8),
                CmuxSpan(row = 2, column = 0, text = "row2", cellWidth = 4),
            ),
        )
        val delta = CmuxGrid(
            rows = 3,
            columns = 40,
            rowSpansDelta = true,
            dirtyRows = listOf(1),
            rowSpans = listOf(
                CmuxSpan(row = 1, column = 0, text = "row1-new", cellWidth = 8),
            ),
        )
        val merged = delta.mergeWith(base)
        assertEquals(listOf("row0", "row1-new", "row2"), merged.extractScreenLines())
    }

    @Test
    fun terminalBufferHandlesAnsiColorsCursorAndAltScreen() {
        val term = TerminalBuffer(initialCols = 40, initialRows = 6)
        term.feed("\u001B[32mhello\u001B[0m\r\nworld")
        val snap1 = term.snapshot()
        assertEquals("hello", snap1.screen[0].plainText())
        assertEquals("world", snap1.screen[1].plainText())

        // Enter alt screen, write, exit alt screen -> main content restored
        term.feed("\u001B[?1049hALT SCREEN\u001B[?1049l")
        val snap2 = term.snapshot()
        assertEquals("hello", snap2.screen[0].plainText())
        assertEquals("world", snap2.screen[1].plainText())
    }

    @Test
    fun quotaFetcherParsesAgyAndCodexWindows() {
        val sample = """
            ===AGY===
            {"status":"SUCCESS","command":{"name":"usage","data":{"groups":[{"name":"Gemini Models","buckets":[{"window":"5h","remaining_fraction":0.82,"reset_time":"2026-12-08T08:00:00Z"}]}]}}}
            ===CODEX===
            "rate_limits":{"primary":{"used_percent":14.0,"resets_at":"2026-12-08T09:00:00Z"},"secondary":{"used_percent":35.0}}
            ===CLAUDE===
        """.trimIndent()

        val quotas = QuotaFetcher.parseCombinedOutput(sample)
        assertEquals(2, quotas.size)
        assertEquals("Antigravity", quotas[0].provider)
        assertEquals(82, quotas[0].minRemainingPercent)
        assertEquals("Codex", quotas[1].provider)
        assertEquals(65, quotas[1].minRemainingPercent)
    }

    @Test
    fun gitDiffClientParsesStatusAndNumstat() {
        val output = """
            ===BRANCH===
            android
            ===STATUS===
             M android/app/build.gradle.kts
            ?? android/README.md
            ===NUMSTAT===
            12	3	android/app/build.gradle.kts
        """.trimIndent()

        val state = GitDiffClient.parseStatusOutput("/Users/dev/git/kevin", output)
        assertEquals("android", state.branch)
        assertEquals(2, state.files.size)
        assertEquals(12, state.totalAdditions)
        assertEquals(3, state.totalDeletions)
        assertEquals("M", state.files[0].statusCode)
        assertEquals("??", state.files[1].statusCode)
    }

    @Test
    fun syntaxHighlighterProducesStyledSpansForKotlinAndJson() {
        val kt = SyntaxHighlighter.highlight("val count = 42 // comment", "kotlin")
        assertTrue(kt.spanStyles.size >= 3)
        val json = SyntaxHighlighter.highlight("""{"ok": true, "n": 1}""", "json")
        assertTrue(json.spanStyles.size >= 3)
    }

    @Test
    fun kevindSwarmSnapshotDecodesChannelsObjectsFailureAndBoardPosts() {
        val payload = """
            {
              "brain": "/Users/test/.gemini/antigravity-cli/brain/abc-123",
              "swarmDir": "/Users/test/.gemini/antigravity-cli/brain/abc-123/.system_generated/swarm",
              "title": "Native Agy Swarm",
              "rev": 5,
              "head": 2,
              "reset": false,
              "members": [
                {
                  "name": "coordinator",
                  "conversationId": "abc-123",
                  "role": "coordinator",
                  "model": "gemini-4",
                  "status": "working",
                  "isKilled": false,
                  "isStuck": false,
                  "steps": 12,
                  "posts": 2,
                  "unread": 0,
                  "activity": "Reviewing worker PRs",
                  "failure": null,
                  "channels": ["main", "backend"]
                },
                {
                  "name": "worker-1",
                  "conversationId": "def-456",
                  "role": "worker",
                  "status": "error",
                  "isKilled": false,
                  "isStuck": false,
                  "steps": 4,
                  "posts": 1,
                  "unread": 1,
                  "failure": {"kind": "quota", "detail": "Rate limit reached"}
                }
              ],
              "channels": [
                {"name": "backend", "topic": "API work", "createdBy": "coordinator", "isArchived": false}
              ],
              "posts": [
                {"seq": 1, "rev": 1, "agent": "coordinator", "text": "Kickoff brief", "time": "19:01", "channel": "main", "isControl": false},
                {"seq": 2, "rev": 2, "agent": "coordinator", "text": "", "time": "19:02", "channel": "backend", "isControl": true}
              ]
            }
        """.trimIndent()

        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        val snap = json.decodeFromString<SwarmRoomSnapshot>(payload)
        assertEquals(SwarmSource.ANTIGRAVITY, snap.source)
        assertEquals("Native Agy Swarm", snap.displayTitle)
        assertEquals(2, snap.memberCount)
        assertEquals(1, snap.workingCount)
        assertEquals(1, snap.stuckOrErrorCount)
        assertEquals("Rate limit reached", snap.members[1].failure?.detail)
        assertEquals(1, snap.channels.size)
        assertEquals("backend", snap.channels[0].name)
        assertEquals(1, snap.visiblePosts.size)
        assertEquals("coordinator", snap.visiblePosts[0].displayAuthor)
        assertEquals("Kickoff brief", snap.visiblePosts[0].displayBody)
    }

    @Test
    fun swarmCliClientParsesMultiPortRoomsRosterAndTail() {
        val discoveryOutput = """
            ===REDIS:redis://127.0.0.1:6381/0 PREFIX:alpha===
            [{"room":"feature-sprint","title":"Feature Sprint","messages":4,"last_activity_ms":1796757848743,"present":2,"working":1,"blocked":0,"stalled":false}]
            ===REDIS:redis://127.0.0.1:6390/0 PREFIX:beta===
            [{"room":"nightly","title":"","messages":12,"last_activity_ms":1796668613472,"present":0,"working":0,"blocked":0,"stalled":false}]
        """.trimIndent()

        val rooms = SwarmCliClient.parseDiscoveredRooms(discoveryOutput)
        assertEquals(2, rooms.size)
        assertEquals("Feature Sprint", rooms[0].displayTitle)
        assertEquals(SwarmSource.SWARM_CLI, rooms[0].source)
        assertEquals("redis://127.0.0.1:6381/0", rooms[0].redisUrl)
        assertEquals("alpha", rooms[0].keyPrefix)
        assertEquals(2, rooms[0].memberCount)
        assertEquals(1, rooms[0].workingCount)

        val detailOutput = """
            ===ROSTER===
            [{"agent":"coordinator","present":true,"state":"waiting","role":"coordinator","model":"claude-opus"},
             {"agent":"builder-1","present":true,"state":"working","doing":"Running tests","role":"worker","harness":"agy","track":"ui"}]
            ===TAIL===
            {"id":"1796757848743-0","from":"coordinator","to":"@builder-1","body":"Ship the fix","topic":"ui"}
            {"id":"1796757849000-0","from":"builder-1","to":"coordinator","body":"Tests green","topic":"ui"}
        """.trimIndent()

        val detailed = SwarmCliClient.parseRoomDetail(rooms[0], detailOutput)
        assertEquals(2, detailed.members.size)
        assertEquals("working", detailed.members[1].status)
        assertEquals("Running tests", detailed.members[1].activity)
        assertEquals("agy", detailed.members[1].harness)
        assertEquals(2, detailed.visiblePosts.size)
        assertEquals("@builder-1", detailed.visiblePosts[0].to)
        assertEquals("Tests green", detailed.visiblePosts[1].displayBody)
    }

    @Test
    fun terminalBufferPreservesSplitUtf8SequencesAcrossChunks() {
        val term = TerminalBuffer(initialCols = 40, initialRows = 4)
        val raw = "❯ ok 🚀".toByteArray(Charsets.UTF_8)
        // Feed 1 byte at a time to force every multi-byte sequence across chunk boundaries
        for (b in raw) {
            term.feed(byteArrayOf(b), 1)
        }
        assertEquals("❯ ok 🚀", term.snapshot().screen[0].plainText())
    }

    @Test
    fun quotaFetcherParsesFullNestedCodexRolloutLine() {
        val fullJsonLine = """
            {"timestamp":"2026-12-08T08:00:00Z","type":"event_msg","payload":{"type":"token_count","rate_limits":{"primary":{"used_percent":22.4,"resets_at":"2026-12-08T10:00:00Z"},"secondary":{"used_percent":40.0}}}}
        """.trimIndent()
        val parsed = QuotaFetcher.parseCodexRateLimits(fullJsonLine)
        assertEquals("Codex", parsed?.provider)
        assertEquals(60, parsed?.minRemainingPercent)
        assertEquals(2, parsed?.windows?.size)
    }

    @Test
    fun gitDiffClientUsesResolvedRepoRootWhenCwdIsSubdirectory() {
        val output = """
            ===ROOT===
            /Users/test/repo
            ===BRANCH===
            main
            ===STATUS===
             M sub/file.kt
            ===NUMSTAT===
            4	1	sub/file.kt
        """.trimIndent()
        val state = GitDiffClient.parseStatusOutput("/Users/test/repo/sub", output)
        assertEquals("/Users/test/repo", state.cwd)
        assertEquals("main", state.branch)
        assertEquals(1, state.files.size)
        assertEquals("sub/file.kt", state.files[0].path)
    }

    @Test
    fun agentStatusResolveHonorsHelperWorkingWhenRawAgentStateIsNull() {
        val status = AgentStatus.resolve(
            agentState = null,
            helperStatus = "working",
            summaryKind = null,
            hasAgentSource = true,
        )
        assertEquals(AgentStatus.WORKING, status)
    }

    @Test
    fun promptParserKeepsBottomMostMenuWhenNumberedProseAppearsAbove() {
        val lines = listOf(
            "Steps completed:",
            "1. Updated config",
            "2. Ran linter",
            "",
            "Bash command",
            "  $ ./gradlew test",
            "Do you want to proceed?",
            "❯ 1. Yes",
            "  2. No",
        )
        val snap = PromptParser.parseLines(lines)
        assertEquals(2, snap.choices.size)
        assertEquals("Yes", snap.choices[0].label)
        assertEquals("No", snap.choices[1].label)
    }

    @Test
    fun promptParserDetectsIdleClaudePromptAsNonActionable() {
        val lines = listOf(
            "✓ Update installed · /restart to apply",
            "────────────────────────────────────────",
            "─────────────────── Session Title ──────",
            ">",
            "────────────────────────────────────────",
            "  Opus 5.5 | training | Ctx ──────── 6% | Eff medium",
            "  ⏸ auto mode on (shift+tab to cycle) · acct: personal",
        )
        val snap = PromptParser.parseLines(lines)
        assertTrue(snap.isIdleTerminal)
        assertTrue(snap.choices.isEmpty())
    }

    @Test
    fun chatRowFilterHidesClaudeMetadataAndEmptyRowsAndFormatsAskUserQuestion() {
        val rows = listOf(
            ProjectedTranscriptRow(seq = 76, type = "ai-title", role = "system", text = "Session title"),
            ProjectedTranscriptRow(seq = 77, type = "agent-name", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 78, type = "mode", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 79, type = "permission-mode", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 80, type = "session-owner", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 81, type = "atis-latch", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 82, type = "tools-used", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 83, type = "data-flow-records", role = "system", text = ""),
            ProjectedTranscriptRow(seq = 84, type = "assistant", role = "assistant", text = ""),
            ProjectedTranscriptRow(
                seq = 85,
                type = "assistant",
                role = "assistant",
                text = "",
                tools = listOf(
                    ToolSummaryWire(
                        name = "AskUserQuestion",
                        summary = """{"questions":[{"question":"Which option do you prefer?","options":[{"label":"A"}]}""",
                    ),
                ),
            ),
            ProjectedTranscriptRow(seq = 86, type = "user", role = "user", text = "Go with A"),
            ProjectedTranscriptRow(seq = 87, type = "ERROR_MESSAGE", role = "system", text = "Rate limited"),
        )

        val visible = ChatRowFilter.filterDisplayable(rows)
        assertEquals(listOf(85, 86, 87), visible.map { it.seq })
        assertEquals("Which option do you prefer?", ChatRowFilter.formatToolSummary(visible[0].tools[0]))
        assertTrue(ChatRowFilter.isErrorRow(visible[2]))
    }

    @Test
    fun chatTimelineStripsXmlScaffoldingAndCollapsesConsecutiveToolActivity() {
        val rows = listOf(
            ProjectedTranscriptRow(seq = 47, type = "assistant", role = "assistant", text = "I'm the **Trainer**."),
            ProjectedTranscriptRow(seq = 54, type = "system", role = "system", text = "<command-name>/rename</command-name>"),
            ProjectedTranscriptRow(seq = 55, type = "system", role = "system", text = "<local-command-stdout>Session renamed</local-command-stdout>"),
            ProjectedTranscriptRow(seq = 56, type = "user", role = "user", text = "<system-reminder>The user named this session.</system-reminder>"),
            ProjectedTranscriptRow(seq = 59, type = "user", role = "user", text = "hi"),
            ProjectedTranscriptRow(
                seq = 70,
                type = "assistant",
                role = "assistant",
                text = "",
                tools = listOf(
                    ToolSummaryWire("read_file", "/path/a.kt"),
                    ToolSummaryWire("run_command", "ls -la"),
                ),
            ),
            ProjectedTranscriptRow(
                seq = 71,
                type = "GENERIC",
                role = "tool",
                text = "Command exited with code 0.\nline1\nline2",
                tools = listOf(ToolSummaryWire("result", "Command exited with code 0.")),
            ),
            ProjectedTranscriptRow(
                seq = 72,
                type = "assistant",
                role = "assistant",
                text = "",
                tools = listOf(
                    ToolSummaryWire("AskUserQuestion", """{"questions":[{"question":"Ready to proceed?"}]}"""),
                ),
            ),
        )

        val timeline = ChatRowFilter.buildTimeline(rows)
        assertEquals(4, timeline.size)
        assertTrue(timeline[0] is ChatTimelineItem.AssistantMessage)
        assertEquals("hi", (timeline[1] as ChatTimelineItem.UserMessage).text)
        val group = timeline[2] as ChatTimelineItem.ToolGroup
        assertEquals(2, group.callEntries.size)
        assertEquals(1, group.resultCount)
        assertEquals("Used 2 tools · read_file, run_command", group.collapsedLabel)
        val questionMsg = timeline[3] as ChatTimelineItem.AssistantMessage
        assertEquals(listOf("Ready to proceed?"), questionMsg.questions)
    }

    @Test
    fun parseInlineMarkdownStripsDelimitersAndAppliesStyles() {
        val styled = parseInlineMarkdown("Use **bold** and `code` with *italics*")
        assertEquals("Use bold and code with italics", styled.text)
        assertEquals(3, styled.spanStyles.size)
    }

    @Test
    fun agentDisplayNamePrefersWorkspaceTitleOverGenericAgyTitleAndGroupsByCmuxOrder() {
        val agyTab = makeAgent("s1", AgentStatus.WORKING, unread = false, at = 1_000L).copy(
            workspaceTitle = "Backend API",
            title = "✳ agy",
            agentSource = "antigravity",
            groupId = "g2",
            groupName = "Project Beta",
            groupOrder = 1,
        )
        val claudeTab = makeAgent("s2", AgentStatus.IDLE, unread = false, at = 2_000L).copy(
            workspaceTitle = "Main",
            title = "Refactor Auth",
            agentSource = "claude_code",
            groupId = "g1",
            groupName = "Project Alpha",
            groupOrder = 0,
        )
        val ungrouped = makeAgent("s3", AgentStatus.IDLE, unread = false, at = 3_000L).copy(
            workspaceTitle = "Scratch",
            title = "zsh",
            groupId = null,
            groupName = null,
            groupOrder = Int.MAX_VALUE,
        )

        assertEquals("Backend API", agyTab.displayName)
        assertEquals("Refactor Auth", claudeTab.displayName)
        assertEquals("Scratch", ungrouped.displayName)

        val groups = groupAgentsForDisplay(listOf(agyTab, ungrouped, claudeTab))
        assertEquals(listOf("Project Alpha", "Project Beta", "Other"), groups.map { it.title })
    }

    @Test
    fun quotaFetcherParsesAllThreeProvidersAgyClaudeAndCodex() {
        val combined = """
            ===AGY===
            {"status":"SUCCESS","command":{"name":"usage","data":{"groups":[{"name":"Gemini Models","buckets":[{"id":"gemini-weekly","window":"weekly","remaining_fraction":0.67,"reset_time":"2026-12-14T13:42:14Z"},{"id":"gemini-5h","window":"5h","remaining_fraction":0.37,"reset_time":"2026-12-08T23:18:05Z"}]}]}}}
            ===CLAUDE===
            {"subtype":"success","request_id":"usage","response":{"subscription_type":"max","rate_limits_available":true,"rate_limits":{"five_hour":{"utilization":2,"resets_at":"2026-12-08T23:40:00Z"},"seven_day":{"utilization":13,"resets_at":"2026-12-10T23:00:00Z"},"model_scoped":[{"display_name":"Opus","utilization":5,"resets_at":"2026-12-10T23:00:00Z"}]}}}
            ===CODEX===
            {"type":"event_msg","payload":{"rate_limits":{"primary":{"used_percent":14.0,"resets_at":"2026-12-08T09:00:00Z"},"secondary":{"used_percent":35.0}}}}
        """.trimIndent()

        val providers = QuotaFetcher.parseCombinedOutput(combined)
        assertEquals(listOf("Antigravity", "Claude", "Codex"), providers.map { it.provider })
        assertEquals(37, providers[0].minRemainingPercent)
        assertEquals("Gemini · 5-hour", providers[0].windows[0].label)
        assertEquals(87, providers[1].minRemainingPercent)
        assertEquals(3, providers[1].windows.size)
        assertEquals(65, providers[2].minRemainingPercent)
    }

    @Test
    fun terminalBufferResizeShrinkPreservesBottomPromptAndPushesOverflowToScrollback() {
        val term = TerminalBuffer(initialCols = 40, initialRows = 10)
        for (i in 1..9) {
            term.feed("line-$i\r\n")
        }
        term.feed("dev@mac ~ % ")
        // Simulate keyboard rising: shrink height from 10 rows to 4 rows
        term.resize(40, 4)
        val snap = term.snapshot()
        assertEquals(4, snap.rows)
        assertEquals("dev@mac ~ %", snap.screen.last().plainText())
        assertTrue(snap.scrollback.any { it.plainText() == "line-1" })
    }

    @Test
    fun cmuxGridMergeSupportsScrollbackSpansDelta() {
        val prev = CmuxGrid(
            scrollbackRows = 3,
            scrollbackSpans = listOf(
                CmuxSpan(row = 0, column = 0, text = "oldest"),
                CmuxSpan(row = 1, column = 0, text = "row-1"),
                CmuxSpan(row = 2, column = 0, text = "row-2"),
            ),
        )
        // Window stays 3 rows tall and 1 new scrollback line was pushed -> row 0 drops, rows 1..2 shift to 0..1
        val delta = CmuxGrid(
            scrollbackRows = 3,
            scrollbackSpansDelta = true,
            scrollbackPushed = 1,
            scrollbackSpans = listOf(CmuxSpan(row = 2, column = 0, text = "newest")),
        )
        val merged = delta.mergeWith(prev)
        assertEquals(3, merged.scrollbackRows)
        assertEquals(listOf(0 to "row-1", 1 to "row-2", 2 to "newest"), merged.scrollbackSpans.map { it.row to it.text })
    }

    @Test
    fun quotaResetCountdownFormatsIsoAndEpoch() {
        val nowMs = 1_800_000_000_000L
        val twoHoursTenMinLaterSec = (nowMs / 1000L) + (2 * 3600L) + (10 * 60L)
        assertEquals("resets in 2h 10m", QuotaFetcher.formatResetCountdown(twoHoursTenMinLaterSec.toString(), nowMs))

        val isoLater = java.time.Instant.ofEpochMilli(nowMs + 36L * 3600L * 1000L).toString()
        assertEquals("resets in 1d 12h", QuotaFetcher.formatResetCountdown(isoLater, nowMs))
        assertEquals("resets soon", QuotaFetcher.formatResetCountdown((nowMs / 1000L - 5).toString(), nowMs))
    }

    private fun makeAgent(id: String, status: AgentStatus, unread: Boolean, at: Long) = AgentItem(
        hostId = "host-1",
        hostName = "mac",
        workspaceId = "ws-1",
        workspaceTitle = "Workspace",
        surfaceId = id,
        title = id,
        cwd = "/Users/dev/git/kevin",
        repoName = "kevin",
        agentSource = "claude",
        status = status,
        summary = null,
        isUnread = unread,
        waitingSinceMs = at,
        lastActivityMs = at,
    )
}
