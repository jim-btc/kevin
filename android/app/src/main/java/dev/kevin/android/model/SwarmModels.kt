package dev.kevin.android.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class SwarmSource {
    ANTIGRAVITY,
    SWARM_CLI,
}

@Serializable
data class SwarmMemberFailure(
    val kind: String = "error",
    val detail: String = "",
)

@Serializable
data class SwarmChannel(
    val name: String = "",
    val topic: String = "",
    val createdBy: String = "",
    val isArchived: Boolean = false,
)

@Serializable
data class SwarmMember(
    val name: String = "",
    val conversationId: String = "",
    val role: String = "worker",
    val model: String? = null,
    val harness: String? = null,
    val track: String? = null,
    val workspaceMode: String? = null,
    val wakeMode: String? = null,
    val status: String = "waiting", // "working" | "waiting" | "error" | "killed"
    val isKilled: Boolean = false,
    val isStuck: Boolean = false,
    val verified: Boolean = false,
    val steps: Int = 0,
    val posts: Int = 0,
    val unread: Int = 0,
    val lastReadSeq: Int = 0,
    val lastPostSeq: Int = 0,
    val activity: String? = null,
    val failure: SwarmMemberFailure? = null,
    val channels: List<String> = emptyList(),
    val updatedAt: String? = null,
)

@Serializable
data class SwarmBoardPost(
    val seq: Int = 0,
    val rev: Int = 0,
    val streamId: String = "",
    // kevind Antigravity board fields
    val agent: String = "",
    val text: String = "",
    val time: String? = null,
    val kind: String? = null,
    val channel: String = "main",
    val isControl: Boolean = false,
    // swarm CLI / fallback fields
    val author: String = "",
    val from: String = "",
    val to: String = "",
    val body: String = "",
    val message: String = "",
    val topic: String? = null,
    @SerialName("reply_to")
    val replyTo: String? = null,
    val ts: String? = null,
) {
    val stableKey: String
        get() = if (streamId.isNotBlank()) streamId else "$seq-$rev"

    val displayAuthor: String
        get() = agent.ifBlank { author.ifBlank { from.ifBlank { "member" } } }

    val displayBody: String
        get() = text.ifBlank { body.ifBlank { message } }

    val displayTime: String?
        get() = time?.takeIf { it.isNotBlank() } ?: ts?.takeIf { it.isNotBlank() }

    val displayChannel: String
        get() = topic?.takeIf { it.isNotBlank() }
            ?: channel.takeIf { it.isNotBlank() }
            ?: "main"
}

@Serializable
data class SwarmRoomSnapshot(
    val brain: String = "",
    val swarmDir: String = "",
    val title: String? = null,
    val rev: Int = 0,
    val head: Int = 0,
    val reset: Boolean = false,
    val members: List<SwarmMember> = emptyList(),
    val channels: List<SwarmChannel> = emptyList(),
    val posts: List<SwarmBoardPost> = emptyList(),
    val metaHash: String? = null,
    val metaUnchanged: Boolean = false,
    // Optional metadata for Redis-backed `swarm` CLI rooms
    val sourceKind: String = "antigravity",
    val redisUrl: String? = null,
    val keyPrefix: String? = null,
    val roomId: String? = null,
    val summaryPresent: Int = 0,
    val summaryWorking: Int = 0,
    val summaryBlocked: Int = 0,
    val summaryMessages: Int = 0,
    val summaryStalled: Boolean = false,
    val lastActivityMs: Long = 0L,
) {
    val source: SwarmSource
        get() = if (sourceKind == "swarm_cli") SwarmSource.SWARM_CLI else SwarmSource.ANTIGRAVITY

    val isCliRoom: Boolean
        get() = sourceKind == "swarm_cli"

    val displayTitle: String
        get() = title?.takeIf { it.isNotBlank() }
            ?: roomId?.takeIf { it.isNotBlank() }
            ?: brain.trimEnd('/').substringAfterLast('/').take(12).ifBlank { "Swarm" }

    val visiblePosts: List<SwarmBoardPost>
        get() = posts.filterNot { it.isControl && it.displayBody.isBlank() }

    val memberCount: Int
        get() = if (members.isNotEmpty()) members.size else summaryPresent

    val workingCount: Int
        get() = if (members.isNotEmpty()) {
            members.count { it.status == "working" && !it.isKilled }
        } else {
            summaryWorking
        }

    val stuckOrErrorCount: Int
        get() = if (members.isNotEmpty()) {
            members.count { it.isStuck || it.status == "error" }
        } else {
            summaryBlocked + if (summaryStalled) 1 else 0
        }

    val postCount: Int
        get() = maxOf(visiblePosts.size, summaryMessages)
}
