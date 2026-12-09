package dev.kevin.android.ssh

data class GitChangedFile(
    val statusCode: String, // "M", "A", "D", "??", "R"
    val path: String,
    val additions: Int = 0,
    val deletions: Int = 0,
)

data class GitRepoDiffState(
    val cwd: String = "",
    val branch: String = "",
    val files: List<GitChangedFile> = emptyList(),
    val totalAdditions: Int = 0,
    val totalDeletions: Int = 0,
    val selectedFilePath: String? = null,
    val selectedDiffLines: List<String> = emptyList(),
    val selectedFileContent: String? = null,
    val viewingFullFile: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingDetail: Boolean = false,
    val error: String? = null,
)

data class RepoDiffstat(
    val cwd: String,
    val additions: Int,
    val deletions: Int,
    val changedFiles: Int,
) {
    val hasChanges: Boolean
        get() = additions > 0 || deletions > 0 || changedFiles > 0
}

/**
 * Fetches git status, numstat, unified diffs, and file contents from the Mac over SSH.
 */
object GitDiffClient {
    private const val MAX_BATCH_CWDS = 24
    private const val CWD_MARKER_PREFIX = "===CWD:"
    private const val MARKER_SUFFIX = "==="
    private const val FILES_PREFIX = "FILES:"

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    suspend fun loadBatchDiffstats(
        ssh: SshSessionManager,
        cwds: Collection<String>,
    ): Map<String, RepoDiffstat> {
        val uniqueCwds = cwds.asSequence()
            .filter { it.isNotBlank() }
            .distinct()
            .take(MAX_BATCH_CWDS)
            .toList()
        if (uniqueCwds.isEmpty()) return emptyMap()

        val quotedDirs = uniqueCwds.joinToString(" ") { shellQuote(it) }
        val cmd = """
            for d in $quotedDirs; do
              git -C "${'$'}d" rev-parse --show-toplevel >/dev/null 2>&1 || continue
              printf '===CWD:%s===\n' "${'$'}d"
              FILES=${'$'}(git -C "${'$'}d" status --porcelain=v1 2>/dev/null | wc -l | tr -d ' ')
              printf 'FILES:%s\n' "${'$'}FILES"
              if git -C "${'$'}d" rev-parse --verify HEAD >/dev/null 2>&1; then
                git -C "${'$'}d" diff --numstat HEAD 2>/dev/null
              else
                git -C "${'$'}d" diff --numstat --cached 2>/dev/null
                git -C "${'$'}d" diff --numstat 2>/dev/null
              fi
            done
        """.trimIndent()

        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return emptyMap()
        return parseBatchDiffstats(res.stdout)
    }

    fun parseBatchDiffstats(output: String): Map<String, RepoDiffstat> {
        if (output.isBlank()) return emptyMap()
        val results = linkedMapOf<String, RepoDiffstat>()
        var currentCwd: String? = null
        var additions = 0
        var deletions = 0
        var changedFiles = 0

        fun flushCurrent() {
            val cwd = currentCwd ?: return
            val stat = RepoDiffstat(
                cwd = cwd,
                additions = additions,
                deletions = deletions,
                changedFiles = changedFiles,
            )
            if (stat.hasChanges) {
                results[cwd] = stat
            }
        }

        for (rawLine in output.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            if (line.startsWith(CWD_MARKER_PREFIX) && line.endsWith(MARKER_SUFFIX)) {
                flushCurrent()
                currentCwd = line.removePrefix(CWD_MARKER_PREFIX).removeSuffix(MARKER_SUFFIX)
                additions = 0
                deletions = 0
                changedFiles = 0
                continue
            }
            if (currentCwd == null) continue
            if (line.startsWith(FILES_PREFIX)) {
                changedFiles = line.removePrefix(FILES_PREFIX).trim().toIntOrNull() ?: 0
                continue
            }
            val parts = line.split('\t')
            if (parts.size >= 3) {
                additions += parts[0].trim().toIntOrNull() ?: 0
                deletions += parts[1].trim().toIntOrNull() ?: 0
            }
        }
        flushCurrent()
        return results
    }

    suspend fun loadRepoStatus(ssh: SshSessionManager, cwd: String): GitRepoDiffState {
        if (cwd.isBlank()) {
            return GitRepoDiffState(cwd = cwd, error = "No working directory reported for this pane.")
        }
        val qCwd = shellQuote(cwd)
        val cmd = """
            ROOT=${'$'}(git -C $qCwd rev-parse --show-toplevel 2>/dev/null)
            if [ -z "${'$'}ROOT" ]; then
              echo "===NOT_GIT==="
              exit 0
            fi
            echo "===ROOT==="
            printf '%s\n' "${'$'}ROOT"
            echo "===BRANCH==="
            git -C "${'$'}ROOT" rev-parse --abbrev-ref HEAD 2>/dev/null || echo "HEAD"
            echo "===STATUS==="
            git -C "${'$'}ROOT" status --porcelain=v1 2>/dev/null
            echo "===NUMSTAT==="
            if git -C "${'$'}ROOT" rev-parse --verify HEAD >/dev/null 2>&1; then
              git -C "${'$'}ROOT" diff --numstat HEAD 2>/dev/null
            else
              git -C "${'$'}ROOT" diff --numstat --cached 2>/dev/null
              git -C "${'$'}ROOT" diff --numstat 2>/dev/null
            fi
        """.trimIndent()

        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrElse { err ->
            return GitRepoDiffState(cwd = cwd, error = err.message ?: "Failed to inspect git repository")
        }
        return parseStatusOutput(cwd, res.stdout)
    }

    fun parseStatusOutput(cwd: String, output: String): GitRepoDiffState {
        if (output.contains("===NOT_GIT===")) {
            return GitRepoDiffState(cwd = cwd, error = "Not a git repository ($cwd)")
        }
        val repoRoot = extractBetween(output, "===ROOT===", "===BRANCH===").trim().ifBlank { cwd }
        val branch = extractBetween(output, "===BRANCH===", "===STATUS===").trim()
        val statusText = extractBetween(output, "===STATUS===", "===NUMSTAT===")
        val numstatText = extractBetween(output, "===NUMSTAT===", null)

        val statsByPath = mutableMapOf<String, Pair<Int, Int>>()
        for (line in numstatText.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size >= 3) {
                val add = parts[0].toIntOrNull() ?: 0
                val del = parts[1].toIntOrNull() ?: 0
                val path = parts.drop(2).joinToString("\t").trim()
                val prev = statsByPath[path]
                statsByPath[path] = if (prev != null) (prev.first + add) to (prev.second + del) else add to del
            }
        }

        val files = mutableListOf<GitChangedFile>()
        var totalAdd = 0
        var totalDel = 0

        for (raw in statusText.lineSequence()) {
            if (raw.length < 4) continue
            val code = raw.substring(0, 2).trim().ifEmpty { "M" }
            val pathPart = raw.substring(3).trim()
            val cleanPath = pathPart.substringAfter(" -> ", pathPart).removeSurrounding("\"")
            val (add, del) = statsByPath[cleanPath] ?: (0 to 0)
            totalAdd += add
            totalDel += del
            files.add(
                GitChangedFile(
                    statusCode = code,
                    path = cleanPath,
                    additions = add,
                    deletions = del,
                )
            )
        }

        return GitRepoDiffState(
            cwd = repoRoot,
            branch = branch,
            files = files,
            totalAdditions = totalAdd,
            totalDeletions = totalDel,
        )
    }

    suspend fun loadFileDiff(ssh: SshSessionManager, cwd: String, file: GitChangedFile): List<String> {
        val qCwd = shellQuote(cwd)
        val qPath = shellQuote(file.path)
        val cmd = if (file.statusCode == "??") {
            "git -C $qCwd diff --no-index /dev/null $qPath 2>/dev/null | head -n 600"
        } else {
            """
                if git -C $qCwd rev-parse --verify HEAD >/dev/null 2>&1; then
                  git -C $qCwd diff HEAD -- $qPath 2>/dev/null | head -n 600
                else
                  git -C $qCwd diff --cached -- $qPath 2>/dev/null | head -n 600
                  git -C $qCwd diff -- $qPath 2>/dev/null | head -n 600
                fi
            """.trimIndent()
        }
        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return emptyList()
        return res.stdout.lines().dropLastWhile { it.isEmpty() }
    }

    suspend fun loadFileContent(ssh: SshSessionManager, cwd: String, relativePath: String): String {
        val qCwd = shellQuote(cwd)
        val qPath = shellQuote(relativePath)
        val cmd = "cd $qCwd && head -c 131072 -- $qPath 2>/dev/null"
        val res = runCatching { ssh.execOneShot(cmd, timeoutMs = 8_000) }.getOrNull() ?: return ""
        return res.stdout
    }

    private fun extractBetween(text: String, startMarker: String, endMarker: String?): String {
        val s = text.indexOf(startMarker)
        if (s < 0) return ""
        val after = s + startMarker.length
        val e = if (endMarker != null) text.indexOf(endMarker, after) else -1
        return if (e >= 0) text.substring(after, e) else text.substring(after)
    }
}
