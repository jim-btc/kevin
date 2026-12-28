package dev.kevin.android.model

enum class AgentFilterMode(val label: String) {
    ALL("All"),
    NEEDS_YOU("Needs You"),
    WORKING("Working"),
    UNREAD("Unread"),
}

object AgentSearchFilter {
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun filter(
        agents: List<AgentItem>,
        query: String,
        mode: AgentFilterMode,
        customTitles: Map<String, String> = emptyMap(),
    ): List<AgentItem> {
        val tokens = query.trim()
            .takeIf { it.isNotEmpty() }
            ?.split(WHITESPACE_REGEX)
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        // When a search query is active, search across ALL agents regardless of active
        // status/unread filter pills (ported from upstream `STRML/kevin` commit `4f89152`).
        if (tokens.isNotEmpty()) {
            return agents.filter { agent -> matchesQuery(agent, tokens, customTitles) }
        }
        return agents.filter { agent -> matchesMode(agent, mode) }
    }

    fun countByMode(agents: List<AgentItem>): Map<AgentFilterMode, Int> =
        AgentFilterMode.entries.associateWith { mode ->
            agents.count { agent -> matchesMode(agent, mode) }
        }

    private fun matchesMode(agent: AgentItem, mode: AgentFilterMode): Boolean = when (mode) {
        AgentFilterMode.ALL -> true
        AgentFilterMode.NEEDS_YOU -> agent.status == AgentStatus.BLOCKED || agent.status == AgentStatus.ERROR
        AgentFilterMode.WORKING -> agent.status == AgentStatus.WORKING
        AgentFilterMode.UNREAD -> agent.isUnread
    }

    private fun matchesQuery(
        agent: AgentItem,
        tokens: List<String>,
        customTitles: Map<String, String>,
    ): Boolean {
        val fields = listOfNotNull(
            customTitles[agent.surfaceId],
            agent.displayName,
            agent.workspaceTitle,
            agent.groupName,
            agent.repoName,
            agent.cwd,
            agent.agentSource,
            agent.summary?.text,
        ).filter { it.isNotBlank() }

        return tokens.all { token ->
            fields.any { field -> field.contains(token, ignoreCase = true) }
        }
    }
}

/**
 * Holds row order steady while the user is scrolled mid-list in the Agents screen so background
 * activity updates don't jump rows under their finger (ported from upstream 5e2642e / 0d33d3f /
 * 2cecc25 / 7a4fa3e).
 *
 * - At the top of the list (`!isFrozen`), live order passes through and refreshes captured ranks.
 * - While scrolled mid-list (`isFrozen`), existing rows stay in their captured slots, newly joined
 *   rows append cleanly at the end without shuffling existing rows, and disappeared rows drop out.
 * - Search/filter changes or explicit pin/unpin toggles on visible rows immediately refresh order;
 *   unrelated pin prunes for disappeared agents do NOT break the freeze.
 */
data class FrozenAgentOrderState(
    val ranks: Map<String, Int> = emptyMap(),
    val pinnedVisibleIds: Set<String> = emptySet(),
    val filterSignature: String = "",
)

object AgentOrderFreezer {
    fun stabilize(
        agents: List<AgentItem>,
        isFrozen: Boolean,
        pinnedSurfaceIds: Set<String>,
        filterSignature: String,
        previousState: FrozenAgentOrderState,
    ): Pair<List<AgentItem>, FrozenAgentOrderState> {
        val currentIds = agents.mapTo(HashSet(agents.size)) { it.surfaceId }
        val visiblePins = pinnedSurfaceIds.filterTo(HashSet()) { it in currentIds }
        val prevStillVisiblePins = previousState.pinnedVisibleIds.filterTo(HashSet()) { it in currentIds }

        val pinChangedForVisible = previousState.ranks.isNotEmpty() && visiblePins != prevStillVisiblePins
        val filterChanged = previousState.ranks.isNotEmpty() && filterSignature != previousState.filterSignature

        if (!isFrozen || previousState.ranks.isEmpty() || pinChangedForVisible || filterChanged) {
            val freshRanks = LinkedHashMap<String, Int>(agents.size)
            agents.forEachIndexed { idx, agent ->
                freshRanks[agent.surfaceId] = idx
            }
            return agents to FrozenAgentOrderState(
                ranks = freshRanks,
                pinnedVisibleIds = visiblePins,
                filterSignature = filterSignature,
            )
        }

        // Frozen: hold existing rows in their captured slots and append newly arrived rows cleanly.
        val nextRanks = LinkedHashMap(previousState.ranks)
        var nextRank = (nextRanks.values.maxOrNull() ?: -1) + 1
        for (agent in agents) {
            if (agent.surfaceId !in nextRanks) {
                nextRanks[agent.surfaceId] = nextRank++
            }
        }
        val stabilized = agents.sortedWith(
            compareBy<AgentItem> { nextRanks[it.surfaceId] ?: Int.MAX_VALUE }
        )
        return stabilized to FrozenAgentOrderState(
            ranks = nextRanks,
            pinnedVisibleIds = visiblePins,
            filterSignature = filterSignature,
        )
    }
}
