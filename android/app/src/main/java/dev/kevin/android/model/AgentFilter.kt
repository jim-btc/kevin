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

        return agents.filter { agent ->
            matchesMode(agent, mode) && (tokens.isEmpty() || matchesQuery(agent, tokens, customTitles))
        }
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
