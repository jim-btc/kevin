package dev.kevin.android.ssh

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt

data class QuotaWindow(
    val label: String,
    val remainingPercent: Int,
    val usedPercent: Int,
    val resetsAt: String? = null,
)

data class ProviderQuota(
    val provider: String, // "Antigravity", "Claude", "Codex"
    val windows: List<QuotaWindow>,
    val statusNote: String? = null,
) {
    /** Lowest remaining percent across all windows for quick header headroom pill. */
    val minRemainingPercent: Int?
        get() = windows.minOfOrNull { it.remainingPercent }
}

/**
 * Queries Antigravity, Claude Code, and Codex subscription headroom from the Mac over SSH.
 *
 * On macOS, SSH exec channels do not inherit the unlocked GUI login keychain, so both `agy`
 * and `claude` fail to read OAuth tokens when invoked directly from SSH. When `security
 * show-keychain-info` fails on Darwin, this script bootstraps a short-lived `Aqua` one-shot
 * LaunchAgent in `gui/$(id -u)` (matching upstream Kevin's `agy-limits-desktop.js`) to run
 * `agy -p "/usage"` and `claude` `get_usage` in parallel inside the user's desktop session,
 * then boots it out and cleans up all temporary files.
 */
object QuotaFetcher {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun fetchAll(ssh: SshSessionManager): List<ProviderQuota> {
        if (!ssh.isConnected) return emptyList()

        val script = """
            export PATH="${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:${'$'}PATH"
            UID_NUM=${'$'}(id -u)
            RUN_ID="${'$'}${'$'}_${'$'}(date +%s)"
            SCRIPT_FILE="/tmp/kevin-quota-${'$'}{RUN_ID}.sh"
            OUT_FILE="/tmp/kevin-quota-${'$'}{RUN_ID}.out"
            PLIST_FILE="/tmp/kevin-quota-${'$'}{RUN_ID}.plist"
            LABEL="dev.kevin.android.quota.${'$'}{RUN_ID}"

            cat > "${'$'}SCRIPT_FILE" << 'KEVIN_QUOTA_EOF'
            #!/bin/sh
            export PATH="${'$'}HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:${'$'}PATH"
            NODE_BIN=""
            for c in "${'$'}(command -v node 2>/dev/null)" /opt/homebrew/bin/node /usr/local/bin/node; do
              if [ -n "${'$'}c" ] && [ -x "${'$'}c" ]; then NODE_BIN="${'$'}c"; break; fi
            done
            if [ -z "${'$'}NODE_BIN" ]; then
              NODE_BIN=${'$'}(ls -d "${'$'}HOME/.nvm/versions/node"/*/bin/node 2>/dev/null | tail -n 1)
            fi
            AGY_BIN=""
            for c in "${'$'}HOME/.local/bin/agy" /opt/homebrew/bin/agy /usr/local/bin/agy "${'$'}(command -v agy 2>/dev/null)"; do
              if [ -n "${'$'}c" ] && [ -x "${'$'}c" ]; then AGY_BIN="${'$'}c"; break; fi
            done
            CLAUDE_BIN=""
            for c in "${'$'}HOME/.local/bin/claude" /opt/homebrew/bin/claude /usr/local/bin/claude "${'$'}(command -v claude 2>/dev/null)"; do
              if [ -n "${'$'}c" ] && [ -x "${'$'}c" ]; then CLAUDE_BIN="${'$'}c"; break; fi
            done

            OUT="${'$'}1"
            AGY_TMP="${'$'}{OUT}.agy"
            CLAUDE_TMP="${'$'}{OUT}.claude"

            (
              if [ -n "${'$'}AGY_BIN" ]; then
                "${'$'}AGY_BIN" -p "/usage" --output-format json 2>/dev/null | tail -n 1 > "${'$'}AGY_TMP"
              fi
            ) &
            P_AGY=${'$'}!

            (
              if [ -n "${'$'}CLAUDE_BIN" ] && [ -n "${'$'}NODE_BIN" ]; then
                "${'$'}NODE_BIN" -e '
                  const { spawn } = require("child_process");
                  const c = spawn(process.argv[1], [
                    "-p", "--input-format", "stream-json", "--output-format", "stream-json",
                    "--verbose", "--no-session-persistence", "--strict-mcp-config",
                    "--settings", "{\"disableAllHooks\":true}"
                  ], { stdio: ["pipe", "pipe", "ignore"] });
                  let buf = "";
                  c.stdout.on("data", d => {
                    buf += d.toString();
                    const parts = buf.split("\n");
                    buf = parts.pop() || "";
                    for (const line of parts) {
                      if (!line.trim()) continue;
                      try {
                        const m = JSON.parse(line);
                        if (m.type === "control_response" && m.response?.request_id === "init") {
                          c.stdin.write(JSON.stringify({ type: "control_request", request_id: "usage", request: { subtype: "get_usage", skip_behaviors: true } }) + "\n");
                        } else if (m.type === "control_response" && m.response?.request_id === "usage") {
                          process.stdout.write(JSON.stringify(m.response) + "\n");
                          c.kill();
                          process.exit(0);
                        }
                      } catch {}
                    }
                  });
                  c.stdin.write(JSON.stringify({ type: "control_request", request_id: "init", request: { subtype: "initialize" } }) + "\n");
                  setTimeout(() => { c.kill(); process.exit(1); }, 9000);
                ' "${'$'}CLAUDE_BIN" 2>/dev/null > "${'$'}CLAUDE_TMP"
              fi
            ) &
            P_CLAUDE=${'$'}!

            wait "${'$'}P_AGY" 2>/dev/null || true
            wait "${'$'}P_CLAUDE" 2>/dev/null || true

            {
              echo "===AGY==="
              [ -f "${'$'}AGY_TMP" ] && cat "${'$'}AGY_TMP"
              echo ""
              echo "===CLAUDE==="
              [ -f "${'$'}CLAUDE_TMP" ] && cat "${'$'}CLAUDE_TMP"
              echo ""
            } > "${'$'}{OUT}.tmp" && mv "${'$'}{OUT}.tmp" "${'$'}OUT"
            rm -f "${'$'}AGY_TMP" "${'$'}CLAUDE_TMP"
            KEVIN_QUOTA_EOF
            chmod 700 "${'$'}SCRIPT_FILE"

            if [ "${'$'}(uname -s)" = "Darwin" ] && ! security show-keychain-info >/dev/null 2>&1; then
              cat > "${'$'}PLIST_FILE" << KEVIN_PLIST_EOF
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0">
            <dict>
              <key>Label</key><string>${'$'}{LABEL}</string>
              <key>LimitLoadToSessionType</key><string>Aqua</string>
              <key>ProcessType</key><string>Interactive</string>
              <key>ProgramArguments</key>
              <array><string>/bin/sh</string><string>${'$'}{SCRIPT_FILE}</string><string>${'$'}{OUT_FILE}</string></array>
              <key>RunAtLoad</key><true/>
              <key>StandardOutPath</key><string>/dev/null</string>
              <key>StandardErrorPath</key><string>/dev/null</string>
            </dict>
            </plist>
            KEVIN_PLIST_EOF
              chmod 600 "${'$'}PLIST_FILE"
              /bin/launchctl bootout "gui/${'$'}{UID_NUM}/${'$'}{LABEL}" 2>/dev/null || true
              if /bin/launchctl bootstrap "gui/${'$'}{UID_NUM}" "${'$'}PLIST_FILE" 2>/dev/null; then
                i=0
                while [ ! -f "${'$'}OUT_FILE" ] && [ "${'$'}i" -lt 110 ]; do
                  sleep 0.1
                  i=${'$'}((i + 1))
                done
              fi
              /bin/launchctl bootout "gui/${'$'}{UID_NUM}/${'$'}{LABEL}" 2>/dev/null || true
              rm -f "${'$'}PLIST_FILE"
            else
              /bin/sh "${'$'}SCRIPT_FILE" "${'$'}OUT_FILE"
            fi

            if [ -f "${'$'}OUT_FILE" ]; then
              cat "${'$'}OUT_FILE"
            else
              echo "===AGY==="
              echo "===CLAUDE==="
            fi
            rm -f "${'$'}SCRIPT_FILE" "${'$'}OUT_FILE" "${'$'}{OUT_FILE}.tmp"

            echo "===CODEX==="
            LATEST_CODEX=${'$'}(find "${'$'}HOME/.codex/sessions" -maxdepth 4 -name "rollout-*.jsonl" 2>/dev/null | sort -r | head -n 1)
            if [ -n "${'$'}LATEST_CODEX" ]; then
              grep '"rate_limits"' "${'$'}LATEST_CODEX" 2>/dev/null | tail -n 1
            fi
            echo ""
        """.trimIndent()

        val result = runCatching { ssh.execOneShot(script, timeoutMs = 18_000) }.getOrNull() ?: return emptyList()
        return parseCombinedOutput(result.stdout)
    }

    fun parseCombinedOutput(output: String): List<ProviderQuota> {
        val agySection = extractSection(output, "===AGY===")
        val claudeSection = extractSection(output, "===CLAUDE===")
        val codexSection = extractSection(output, "===CODEX===")

        val providers = mutableListOf<ProviderQuota>()
        parseAgyUsage(agySection)?.let { providers.add(it) }
        parseClaudeUsage(claudeSection)?.let { providers.add(it) }
        parseCodexRateLimits(codexSection)?.let { providers.add(it) }
        return providers
    }

    private val SECTION_MARKERS = listOf("===AGY===", "===CLAUDE===", "===CODEX===")

    private fun extractSection(text: String, marker: String): String {
        val startIdx = text.indexOf(marker)
        if (startIdx < 0) return ""
        val afterStart = startIdx + marker.length
        var endIdx = text.length
        for (other in SECTION_MARKERS) {
            if (other == marker) continue
            val idx = text.indexOf(other, afterStart)
            if (idx in afterStart until endIdx) {
                endIdx = idx
            }
        }
        return text.substring(afterStart, endIdx).trim()
    }

    fun parseAgyUsage(rawJson: String): ProviderQuota? {
        if (rawJson.isBlank() || !rawJson.startsWith("{")) return null
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        if (root["status"]?.jsonPrimitive?.contentOrNull != "SUCCESS") return null
        val groups = root["command"]?.jsonObject?.get("data")?.jsonObject?.get("groups")?.jsonArray ?: return null

        val windows = mutableListOf<QuotaWindow>()
        for (gElem in groups) {
            val group = gElem.jsonObject
            val rawGroupName = group["name"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val groupName = when {
                rawGroupName.equals("Gemini Models", ignoreCase = true) -> "Gemini"
                rawGroupName.equals("Claude and GPT models", ignoreCase = true) -> "Claude & GPT"
                else -> rawGroupName.replace(Regex("\\s+models$", RegexOption.IGNORE_CASE), "").trim()
            }
            val buckets = group["buckets"]?.jsonArray ?: continue
            val groupWindows = mutableListOf<Pair<Int, QuotaWindow>>()
            for (bElem in buckets) {
                val b = bElem.jsonObject
                val remFrac = b["remaining_fraction"]?.jsonPrimitive?.doubleOrNull ?: continue
                val remPct = (remFrac * 100.0).roundToInt().coerceIn(0, 100)
                val winCode = b["window"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val label = listOf(groupName, formatWindowCode(winCode)).filter { it.isNotBlank() }.joinToString(" · ")
                val reset = b["reset_time"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull
                groupWindows.add(
                    windowDurationRank(winCode) to QuotaWindow(
                        label = label.ifBlank { "Quota" },
                        remainingPercent = remPct,
                        usedPercent = 100 - remPct,
                        resetsAt = reset,
                    )
                )
            }
            groupWindows.sortBy { it.first }
            windows.addAll(groupWindows.map { it.second })
        }
        return if (windows.isEmpty()) null else ProviderQuota("Antigravity", windows)
    }

    fun parseClaudeUsage(rawJson: String): ProviderQuota? {
        if (rawJson.isBlank() || !rawJson.startsWith("{")) return null
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null

        // 1. Live `claude` control_response (`get_usage`) format
        val responseObj = (root["response"] as? JsonObject) ?: root
        if (responseObj["rate_limits_available"]?.jsonPrimitive?.booleanOrNull == true) {
            val rl = responseObj["rate_limits"] as? JsonObject ?: return null
            val windows = mutableListOf<QuotaWindow>()

            fun addClaudeWindow(key: String, label: String) {
                val w = rl[key] as? JsonObject ?: return
                val used = w["utilization"]?.jsonPrimitive?.doubleOrNull ?: return
                val usedInt = used.roundToInt().coerceIn(0, 100)
                val reset = w["resets_at"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull
                windows.add(QuotaWindow(label, 100 - usedInt, usedInt, reset))
            }

            addClaudeWindow("five_hour", "5-hour")
            addClaudeWindow("seven_day", "7-day")
            addClaudeWindow("seven_day_opus", "7-day Opus")
            addClaudeWindow("seven_day_sonnet", "7-day Sonnet")

            rl["model_scoped"]?.takeUnless { it is JsonNull }?.let { ms ->
                runCatching { ms.jsonArray }.getOrNull()?.forEach { elem ->
                    val w = elem as? JsonObject ?: return@forEach
                    val name = w["display_name"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@forEach
                    val used = w["utilization"]?.jsonPrimitive?.doubleOrNull ?: return@forEach
                    val usedInt = used.roundToInt().coerceIn(0, 100)
                    val reset = w["resets_at"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull
                    windows.add(QuotaWindow(name, 100 - usedInt, usedInt, reset))
                }
            }

            if (windows.isNotEmpty()) {
                val plan = responseObj["subscription_type"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull
                return ProviderQuota("Claude", windows, statusNote = plan)
            }
        }

        // 2. Fallback: cached kevin-usage buckets.json format
        return parseClaudeBuckets(rawJson)
    }

    fun parseCodexRateLimits(rawFragment: String): ProviderQuota? {
        if (rawFragment.isBlank()) return null
        val trimmed = rawFragment.trim()
        val wrapped = if (trimmed.startsWith("{")) trimmed else "{$trimmed}"
        val root = runCatching { json.parseToJsonElement(wrapped).jsonObject }.getOrNull() ?: return null
        val rl = (root["rate_limits"] as? JsonObject)
            ?: ((root["payload"] as? JsonObject)?.get("rate_limits") as? JsonObject)
            ?: ((root["msg"] as? JsonObject)?.get("rate_limits") as? JsonObject)
            ?: root

        val windows = mutableListOf<QuotaWindow>()
        fun addSlot(key: String, label: String) {
            val slot = rl[key] as? JsonObject ?: return
            val used = slot["used_percent"]?.jsonPrimitive?.doubleOrNull ?: return
            val usedInt = used.roundToInt().coerceIn(0, 100)
            val reset = slot["resets_at"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull
            windows.add(QuotaWindow(label, 100 - usedInt, usedInt, reset))
        }
        addSlot("primary", "5-hour")
        addSlot("secondary", "7-day")
        return if (windows.isEmpty()) null else ProviderQuota("Codex", windows)
    }

    fun parseClaudeBuckets(rawJson: String): ProviderQuota? {
        if (rawJson.isBlank() || !rawJson.startsWith("{")) return null
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val claudeLimits = root["claudeLimits"] as? JsonObject ?: return null
        val windowsArr = claudeLimits["windows"]?.jsonArray ?: return null
        val windows = mutableListOf<QuotaWindow>()
        for (wElem in windowsArr) {
            val w = wElem.jsonObject
            val used = w["usedPercent"]?.jsonPrimitive?.doubleOrNull ?: continue
            val usedInt = used.roundToInt().coerceIn(0, 100)
            val label = w["label"]?.jsonPrimitive?.contentOrNull
                ?: w["id"]?.jsonPrimitive?.contentOrNull
                ?: "Window"
            val reset = w["resetsAt"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull
            windows.add(QuotaWindow(label, 100 - usedInt, usedInt, reset))
        }
        return if (windows.isEmpty()) null else ProviderQuota("Claude", windows)
    }

    private fun windowDurationRank(code: String): Int = when (code.lowercase()) {
        "5h" -> 1
        "daily", "1d" -> 2
        "weekly", "7d" -> 3
        else -> 10
    }

    private fun formatWindowCode(code: String): String = when (code.lowercase()) {
        "5h" -> "5-hour"
        "daily", "1d" -> "Daily"
        "weekly", "7d" -> "Weekly"
        else -> code
    }

    /**
     * Formats an ISO-8601 timestamp or Unix epoch seconds/millis reset timestamp into a concise
     * countdown such as `"resets in 2h 15m"` or `"resets in 3d 4h"`.
     */
    fun formatResetCountdown(resetsAt: String?, nowMs: Long = System.currentTimeMillis()): String? {
        val raw = resetsAt?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val targetMs = raw.toLongOrNull()?.let { epoch ->
            if (epoch < 10_000_000_000L) epoch * 1000L else epoch
        } ?: runCatching {
            java.time.Instant.parse(raw).toEpochMilli()
        }.getOrNull() ?: runCatching {
            java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli()
        }.getOrNull() ?: return null

        val diffSec = (targetMs - nowMs) / 1000L
        if (diffSec <= 0L) return "resets soon"
        val totalMin = (diffSec + 59L) / 60L
        val days = totalMin / (60L * 24L)
        val hours = (totalMin % (60L * 24L)) / 60L
        val mins = totalMin % 60L
        return when {
            days > 0L -> if (hours > 0L) "resets in ${days}d ${hours}h" else "resets in ${days}d"
            hours > 0L -> if (mins > 0L) "resets in ${hours}h ${mins}m" else "resets in ${hours}h"
            else -> "resets in ${mins}m"
        }
    }
}
