package dev.kevin.android.ssh

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.PromptSnapshot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.util.Base64

/**
 * Infers clean, project-scoped Antigravity CLI permission rules (`command(...)`,
 * `write_file(...)`, `read_file(...)`, `mcp(...)`) from a command-approval prompt
 * and generates an atomic SSH script to update `~/.gemini/config/projects/<slug>.json`
 * so `agy` picks them up automatically via `agy-project-flag`
 * (inspired by upstream `STRML/kevin` `AgyProjectPermissionGrant`).
 */
object AgyProjectPermissionRule {

    data class Suggestion(
        val rules: List<String>,
        val label: String,
        val isExactFallback: Boolean = false,
    ) {
        val displayRuleText: String
            get() = rules.joinToString("\n")
    }

    data class Inference(
        val primary: Suggestion,
        val alternatives: List<Suggestion> = emptyList(),
    ) {
        val allSuggestions: List<Suggestion>
            get() = listOf(primary) + alternatives
    }

    private val KNOWN_RULE_FORMAT = Regex("""^(command|write_file|read_file|mcp)\(.+\)$""")
    private val ENV_ASSIGNMENT = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*$""")
    private val DESTRUCTIVE_TOOLS = setOf(
        "rm", "rmdir", "sudo", "su", "dd", "mkfs", "chmod", "chown",
        "kill", "killall", "pkill", "shutdown", "reboot", "mv",
    )
    private val TWO_TOKEN_SUBCOMMAND_TOOLS = setOf(
        "git", "make", "cargo", "go", "swift", "docker", "kubectl",
        "adb", "gh", "brew", "xcodebuild", "pytest", "gradle", "gradlew",
        "cmux", "tmux", "swarm",
    )
    private val NODE_PACKAGE_MANAGERS = setOf("npm", "pnpm", "yarn", "bun")
    private val INLINE_SCRIPT_FLAGS = setOf("-c", "-e", "--eval")

    /**
     * Returns true when this prompt is an Antigravity (`agy`) command-approval prompt eligible
     * for inline "Persist to project..." and "Amend" actions.
     */
    fun isEligibleCommandApproval(agent: AgentItem?, prompt: PromptSnapshot?): Boolean {
        if (agent == null || prompt == null || prompt.choices.isEmpty() || prompt.isIdleTerminal) {
            return false
        }
        val src = agent.agentSource?.lowercase().orEmpty()
        val title = agent.title.lowercase()
        val isAgy = src.contains("antigravity") || src.contains("agy") || title.contains("agy")
        if (!isAgy) return false
        val promptTitleLower = prompt.title.lowercase()
        val detailLower = prompt.detailText.lowercase()
        return promptTitleLower.contains("command approval") ||
            detailLower.contains("run this command?") ||
            detailLower.contains("requesting permission for:") ||
            prompt.choices.any { it.label.lowercase().contains("always allow") }
    }

    /**
     * Extracts the raw command text from a command-approval [PromptSnapshot], stripping
     * boilerplate prompt headers and notice lines while preserving truncation marks (`…`/`⋯`)
     * so truncated commands are rejected safely.
     */
    fun extractCommandFromPrompt(prompt: PromptSnapshot): String? {
        val lines = prompt.detailText
            .lines()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.equals("Run command", ignoreCase = true) &&
                    !line.equals("Command", ignoreCase = true) &&
                    !line.equals("Requesting permission for:", ignoreCase = true) &&
                    !line.equals("Run this command?", ignoreCase = true) &&
                    !line.equals("This command will run outside the sandbox.", ignoreCase = true)
            }
        if (lines.isEmpty()) return null
        return lines.joinToString("\n").trim().takeIf { it.isNotEmpty() }
    }

    /**
     * Parses user-edited rule text into normalized, deduplicated `agy` grant rules.
     * Drops any line containing horizontal (`…`) or midline (`⋯`) truncation marks.
     */
    fun normalizeEditedRules(rawText: String, defaultWrapper: String = "command"): List<String> {
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<String>()
        for (rawLine in rawText.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || PromptParser.containsTruncationMark(line)) continue
            val normalized = if (KNOWN_RULE_FORMAT.matches(line)) {
                line
            } else {
                "$defaultWrapper($line)"
            }
            if (seen.add(normalized)) {
                result.add(normalized)
            }
        }
        return result
    }

    /**
     * Infers a safe default project rule (plus narrower/broader alternatives) for a shell command.
     * Returns null when the command is empty or truncated (`…` / `⋯`) before a safe prefix can be read.
     */
    fun inferCommandRules(rawCommand: String): Inference? {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return null
        val isTruncated = PromptParser.containsTruncationMark(trimmed)

        // Use the first command segment before `&&`, `||`, `;`, or `|` for prefix inference
        val firstSegment = trimmed
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !PromptParser.isAgyHiddenLinesNotice(it) }
            .joinToString(" ")
            .split(Regex("""\s*(?:&&|\|\||;|\|)\s*"""))
            .firstOrNull()
            ?.trim()
            .orEmpty()
        if (firstSegment.isEmpty()) return null

        val rawTokens = tokenizeSimpleShell(firstSegment)
        val tokens = rawTokens.dropWhile { ENV_ASSIGNMENT.matches(it) }
        if (tokens.isEmpty()) return null
        val first = tokens.first()
        if (first.isEmpty() || PromptParser.containsTruncationMark(first)) return null

        val base = first.substringAfterLast('/').lowercase()
        val hasInlineScriptFlag = tokens.drop(1).any { it in INLINE_SCRIPT_FLAGS }
        val exactClean = tokens.joinToString(" ")
        val exactAllowed = !isTruncated && !PromptParser.containsTruncationMark(exactClean) && !trimmed.contains('\n')

        // Never infer broad prefixes for destructive commands or inline `-c` / `-e` scripts
        if (base in DESTRUCTIVE_TOOLS || hasInlineScriptFlag) {
            if (!exactAllowed) return null
            return Inference(
                primary = Suggestion(
                    rules = listOf("command($exactClean)"),
                    label = exactClean.take(44),
                    isExactFallback = true,
                ),
            )
        }

        val alts = mutableListOf<Suggestion>()
        fun addExactAlt(primaryRule: String) {
            if (exactAllowed && "command($exactClean)" != primaryRule) {
                alts.add(
                    Suggestion(
                        rules = listOf("command($exactClean)"),
                        label = "Exact: ${exactClean.take(36)}",
                        isExactFallback = true,
                    ),
                )
            }
        }

        // `python3 -m <module> [subcmd]`
        if (base.startsWith("python") && tokens.size >= 3 && tokens[1] == "-m") {
            val module = tokens[2]
            if (!PromptParser.containsTruncationMark(module)) {
                val prefix = "$first -m $module"
                val primary = Suggestion(listOf("command($prefix)"), prefix)
                addExactAlt(primary.rules.first())
                return Inference(primary = primary, alternatives = alts)
            }
        }

        // `npm|pnpm|yarn|bun run <script>` or `<pm> <subcmd>`
        if (base in NODE_PACKAGE_MANAGERS && tokens.size >= 2) {
            val sub = tokens[1]
            if (!sub.startsWith("-") && !PromptParser.containsTruncationMark(sub)) {
                val prefix = if (sub == "run" && tokens.size >= 3 && !PromptParser.containsTruncationMark(tokens[2])) {
                    "$first run ${tokens[2]}"
                } else {
                    "$first $sub"
                }
                val primary = Suggestion(listOf("command($prefix)"), prefix)
                addExactAlt(primary.rules.first())
                return Inference(primary = primary, alternatives = alts)
            }
        }

        // `git [-C dir] <subcmd>`
        if (base == "git" && tokens.size >= 2) {
            var idx = 1
            while (idx < tokens.size) {
                val tok = tokens[idx]
                if ((tok == "-C" || tok == "--git-dir" || tok == "--work-tree" || tok == "-c") && idx + 1 < tokens.size) {
                    idx += 2
                } else if (tok.startsWith("-")) {
                    idx += 1
                } else {
                    break
                }
            }
            val sub = tokens.getOrNull(idx)
            if (sub != null && !PromptParser.containsTruncationMark(sub)) {
                val prefix = "$first $sub"
                val primary = Suggestion(listOf("command($prefix)"), prefix)
                addExactAlt(primary.rules.first())
                return Inference(primary = primary, alternatives = alts)
            }
        }

        // Two-token subcommand tools (`make test`, `./gradlew :app:testDebugUnitTest`, `cargo test`, etc.)
        if (base in TWO_TOKEN_SUBCOMMAND_TOOLS && tokens.size >= 2) {
            val sub = tokens.drop(1).firstOrNull { !it.startsWith("-") }
            if (sub != null && !PromptParser.containsTruncationMark(sub)) {
                val prefix = "$first $sub"
                val primary = Suggestion(listOf("command($prefix)"), prefix)
                addExactAlt(primary.rules.first())
                alts.add(Suggestion(listOf("command($first)"), "All $base commands"))
                return Inference(primary = primary, alternatives = alts)
            }
        }

        // Generic single command
        val primary = Suggestion(listOf("command($first)"), first)
        addExactAlt(primary.rules.first())
        return Inference(primary = primary, alternatives = alts)
    }

    /**
     * Builds a shell-safe Python3 script that atomically merges [rules] into the matching
     * `~/.gemini/config/projects/<slug>.json` project config for [cwd] (creating one if needed).
     * Prints `OK|<projectName>|<addedCount>` on success.
     */
    fun buildSaveProjectRulesScript(cwd: String, rules: List<String>): String? {
        val cleanCwd = cwd.trim()
        val cleanRules = rules.map { it.trim() }
            .filter { it.isNotEmpty() && !PromptParser.containsTruncationMark(it) }
            .distinct()
        if (cleanCwd.isEmpty() || cleanRules.isEmpty()) return null

        val payloadJson = Json.encodeToString(
            buildJsonObject {
                put("cwd", cleanCwd)
                putJsonArray("rules") { cleanRules.forEach { add(it) } }
            },
        )
        val payloadB64 = Base64.getEncoder().encodeToString(payloadJson.toByteArray(Charsets.UTF_8))

        val py = """
            import base64, json, os, re, subprocess, sys
            payload = json.loads(base64.b64decode('$payloadB64').decode('utf-8'))
            cwd = os.path.normpath(payload['cwd'])
            rules = payload['rules']
            real_home = os.environ.get('AGY_REAL_HOME') or os.environ.get('HOME') or ''
            real_home = re.sub(r'/\.agy-[^/]+$', '', real_home)
            if not real_home:
                sys.exit(2)
            proj_dir = os.path.join(real_home, '.gemini', 'config', 'projects')
            os.makedirs(proj_dir, exist_ok=True)
            repo_root = None
            try:
                out = subprocess.check_output(['git', '-C', cwd, 'rev-parse', '--show-toplevel'], stderr=subprocess.DEVNULL, text=True).strip()
                if out:
                    repo_root = os.path.normpath(out)
            except Exception:
                pass
            canonical_root = repo_root or cwd
            uuid_re = re.compile(r'^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$')
            def folder_paths(data):
                res = (data.get('projectResources') or {}).get('resources') or []
                out = []
                for item in res:
                    uri = ((item.get('gitFolder') or {}).get('folderUri')) or item.get('folderUri')
                    if isinstance(uri, str) and uri.startswith('file://'):
                        p = os.path.normpath(uri[7:].replace('%20', ' '))
                        out.append(p)
                return out
            def path_matches(cand, folder):
                return cand == folder or cand.startswith(folder.rstrip('/') + '/')
            target_path = None
            best_len = -1
            existing_names = set()
            for name in sorted(os.listdir(proj_dir)):
                if not name.endswith('.json'):
                    continue
                existing_names.add(name)
                slug = name[:-5]
                if slug == 'default-cli-project' or uuid_re.match(slug):
                    continue
                full = os.path.join(proj_dir, name)
                try:
                    with open(full, 'r', encoding='utf-8') as f:
                        d = json.load(f)
                except Exception:
                    continue
                for fp in folder_paths(d):
                    if path_matches(cwd, fp) or path_matches(canonical_root, fp):
                        if len(fp) > best_len:
                            best_len = len(fp)
                            target_path = full
            if target_path is None:
                base = re.sub(r'[^a-z0-9_]+', '-', os.path.basename(canonical_root).lower()).strip('-') or 'project'
                if base == 'default-cli-project' or uuid_re.match(base):
                    base = 'project'
                slug = base
                idx = 2
                while f'{slug}.json' in existing_names:
                    slug = f'{base}-{idx}'
                    idx += 1
                target_path = os.path.join(proj_dir, f'{slug}.json')
                folder_uri = 'file://' + canonical_root.replace(' ', '%20')
                resource = {'gitFolder': {'folderUri': folder_uri}} if repo_root else {'folderUri': folder_uri}
                data = {
                    'id': slug,
                    'name': os.path.basename(canonical_root) or slug,
                    'projectResources': {'resources': [resource]},
                    'permissionGrants': {'permissionGrants': {'allow': [], 'deny': []}},
                }
            else:
                with open(target_path, 'r', encoding='utf-8') as f:
                    data = json.load(f)
            outer = data.setdefault('permissionGrants', {})
            inner = outer.setdefault('permissionGrants', {})
            allow = inner.setdefault('allow', [])
            inner.setdefault('deny', [])
            existing_set = set(allow)
            added = 0
            for r in rules:
                if r not in existing_set:
                    allow.append(r)
                    existing_set.add(r)
                    added += 1
            tmp = f'{target_path}.tmp.{os.getpid()}'
            with open(tmp, 'w', encoding='utf-8') as f:
                json.dump(data, f, indent=2, ensure_ascii=False)
                f.write('\n')
            os.replace(tmp, target_path)
            proj_name = data.get('name') or data.get('id') or os.path.basename(target_path)[:-5]
            print(f'OK|{proj_name}|{added}')
        """.trimIndent()

        val quotedPy = "'" + py.replace("'", "'\\''") + "'"
        return "python3 -c $quotedPy"
    }

    fun parseSaveResult(stdout: String): Pair<String, Int>? {
        val line = stdout.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("OK|") } ?: return null
        val parts = line.split("|")
        if (parts.size < 3) return null
        val name = parts[1].trim().ifEmpty { "project" }
        val count = parts[2].trim().toIntOrNull() ?: 0
        return name to count
    }

    private fun tokenizeSimpleShell(segment: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var escaped = false
        for (ch in segment) {
            if (escaped) {
                cur.append(ch)
                escaped = false
                continue
            }
            if (ch == '\\' && quote != '\'') {
                escaped = true
                continue
            }
            if (quote != null) {
                if (ch == quote) {
                    quote = null
                } else {
                    cur.append(ch)
                }
                continue
            }
            when {
                ch == '\'' || ch == '"' -> quote = ch
                ch.isWhitespace() -> {
                    if (cur.isNotEmpty()) {
                        result.add(cur.toString())
                        cur.clear()
                    }
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) result.add(cur.toString())
        return result
    }
}
