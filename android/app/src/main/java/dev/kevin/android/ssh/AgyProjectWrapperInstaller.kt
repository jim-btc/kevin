package dev.kevin.android.ssh

import dev.kevin.android.model.AgentItem
import dev.kevin.android.model.ChoiceStyle
import dev.kevin.android.model.PromptChoice

/**
 * First-time POSIX host installer for `~/.local/bin/agy-project-flag` and its fenced
 * zsh/bash/fish wrapper blocks (ported from upstream `STRML/kevin` commit `4d71116`).
 *
 * Ensures `agy` automatically launches with `--project=<slug>` inside project folders
 * without overwriting any user-defined custom `agy` function or alias.
 */
object AgyProjectWrapperInstaller {

    enum class ShellKind(val displayName: String) {
        ZSH("zsh"),
        BASH("bash"),
        FISH("fish"),
    }

    enum class ActionKind {
        INSTALL,
        UPDATE_MANAGED,
        ALREADY_CONFIGURED,
        SKIPPED_CUSTOM,
    }

    data class ConfigAction(
        val shell: ShellKind,
        val kind: ActionKind,
        val displayPath: String,
    )

    data class WrapperStatus(
        val scriptExists: Boolean,
        val shellConfigured: Boolean,
        val actions: List<ConfigAction>,
    ) {
        val isInstalled: Boolean
            get() = scriptExists && shellConfigured

        val plannedDisplayPaths: List<String>
            get() = buildList {
                if (!scriptExists) add(SCRIPT_DISPLAY_PATH)
                for (action in actions) {
                    if (action.kind == ActionKind.INSTALL || action.kind == ActionKind.UPDATE_MANAGED) {
                        add(action.displayPath)
                    }
                }
            }

        val skippedCustomDisplayPaths: List<String>
            get() = actions
                .filter { it.kind == ActionKind.SKIPPED_CUSTOM }
                .map { it.displayPath }

        val canInstallAnything: Boolean
            get() = plannedDisplayPaths.isNotEmpty()
    }

    const val SCRIPT_DISPLAY_PATH = "~/.local/bin/agy-project-flag"
    const val BLOCK_START_MARKER = "# >>> kevin agy-project-wrapper >>>"
    const val BLOCK_END_MARKER = "# <<< kevin agy-project-wrapper <<<"

    val ZSH_BLOCK: String = """
        # >>> kevin agy-project-wrapper >>>
        unalias agy 2>/dev/null || true
        function agy {
          local -a launch proj_args
          if [[ "${'$'}{HC_WRAP:-}" == "1" ]]; then
            launch=(hc-agent agy)
          else
            launch=(command agy)
          fi
          if [[ -x "${'$'}HOME/.local/bin/agy-project-flag" ]]; then
            proj_args=("${'$'}{(@f)${'$'}(${'"'}${'$'}HOME/.local/bin/agy-project-flag${'"'} "${'$'}@")}")
            if (( ${'$'}{#proj_args} == 1 )) && [[ -z "${'$'}{proj_args[1]}" ]]; then
              proj_args=()
            fi
          fi
          "${'$'}{launch[@]}" "${'$'}{proj_args[@]}" "${'$'}@"
        }
        # <<< kevin agy-project-wrapper <<<
    """.trimIndent()

    val BASH_BLOCK: String = """
        # >>> kevin agy-project-wrapper >>>
        unalias agy 2>/dev/null || true
        agy() {
          local -a launch proj_args
          local line
          if [ "${'$'}{HC_WRAP:-}" = "1" ]; then
            launch=(hc-agent agy)
          else
            launch=(command agy)
          fi
          proj_args=()
          if [ -x "${'$'}HOME/.local/bin/agy-project-flag" ]; then
            while IFS= read -r line; do
              [ -n "${'$'}line" ] && proj_args+=("${'$'}line")
            done < <("${'$'}HOME/.local/bin/agy-project-flag" "${'$'}@")
          fi
          "${'$'}{launch[@]}" ${'$'}{proj_args[@]+"${'$'}{proj_args[@]}"} "${'$'}@"
        }
        # <<< kevin agy-project-wrapper <<<
    """.trimIndent()

    val FISH_BLOCK: String = """
        # >>> kevin agy-project-wrapper >>>
        function agy --description 'Antigravity CLI with automatic --project=<slug>'
            set -l proj_args
            if test -x "${'$'}HOME/.local/bin/agy-project-flag"
                set proj_args ("${'$'}HOME/.local/bin/agy-project-flag" ${'$'}argv)
            end
            if test "${'$'}HC_WRAP" = 1
                env hc-agent agy ${'$'}proj_args ${'$'}argv
            else
                command agy ${'$'}proj_args ${'$'}argv
            end
        end
        # <<< kevin agy-project-wrapper <<<
    """.trimIndent()

    val SCRIPT_CONTENTS: String = """
        #!/bin/bash
        # Print "--project=<id>" when the cwd sits inside a folder of a named agy project
        # (~/.gemini/config/projects/<id>.json, UUID-named ones skipped). Single-token
        # `=` form ensures cmux's AgentLaunchSanitizer preserves the value on resume.
        # If inside a git repository without a project config yet, auto-creates one so new sessions
        # never start trapped in default-cli-project.
        set -u

        REAL_HOME="${'$'}{AGY_REAL_HOME:-${'$'}HOME}"
        case "${'$'}REAL_HOME" in
          */.agy-*) REAL_HOME="${'$'}{REAL_HOME%/.agy-*}" ;;
        esac
        dir="${'$'}REAL_HOME/.gemini/config/projects"

        skip_next=0
        first_positional=''
        for arg in "${'$'}@"; do
          if [ "${'$'}skip_next" -eq 1 ]; then
            skip_next=0
            continue
          fi
          case "${'$'}arg" in
            --project|--project=*|--new-project|-r|--conversation|--conversation=*|--resume|--resume=*|-c|--continue|--remote-agent|-h|--help|-v|--version)
              exit 0 ;;
            --add-dir|--agent|--effort|--input-format|--json-schema|--log-file|--mode|--model|--output-format|--print|--print-timeout|--prompt|--prompt-interactive|--sandbox|--settings|-i|-p)
              skip_next=1 ;;
            --)
              break ;;
            -*)
              ;;
            *)
              if [ -z "${'$'}first_positional" ]; then
                first_positional="${'$'}arg"
              fi ;;
          esac
        done

        case "${'$'}first_positional" in
          acp|agent|agents|changelog|conversations|help|install|login|logout|mcp|mic-serve|models|plugin|plugins|remote-control|update|usage)
            exit 0 ;;
        esac

        cwd=${'$'}(pwd -P)

        match_existing_project() {
          local target=${'$'}1
          local best_id=''
          local best_len=0
          local f id uri path
          for f in "${'$'}dir"/*.json; do
            [ -e "${'$'}f" ] || continue
            id=${'$'}(basename "${'$'}f" .json)
            case "${'$'}id" in
              default-cli-project|????????-????-????-????-????????????) continue ;;
            esac
            while IFS= read -r uri; do
              [ -n "${'$'}uri" ] || continue
              path=${'$'}{uri//%20/ }
              case "${'$'}target/" in
                "${'$'}path"/*)
                  if [ ${'$'}{#path} -gt "${'$'}best_len" ]; then
                    best_id=${'$'}id
                    best_len=${'$'}{#path}
                  fi ;;
              esac
            done < <(sed -n 's/.*"folderUri": *"file:\/\/\([^"]*\)".*/\1/p' "${'$'}f")
          done
          if [ -n "${'$'}best_id" ]; then
            printf '%s' "${'$'}best_id"
            return 0
          fi
          return 1
        }

        if proj=${'$'}(match_existing_project "${'$'}cwd"); then
          printf -- '--project=%s\n' "${'$'}proj"
          exit 0
        fi

        git_top=${'$'}(git -C "${'$'}cwd" rev-parse --show-toplevel 2>/dev/null || true)
        [ -n "${'$'}git_top" ] || exit 0
        git_top=${'$'}(cd "${'$'}git_top" 2>/dev/null && pwd -P || printf '%s' "${'$'}git_top")

        repo_root="${'$'}git_top"
        git_common=${'$'}(git -C "${'$'}cwd" rev-parse --git-common-dir 2>/dev/null || true)
        if [ -n "${'$'}git_common" ]; then
          case "${'$'}git_common" in
            /*) ;;
            *) git_common="${'$'}cwd/${'$'}git_common" ;;
          esac
          if [ -d "${'$'}git_common" ]; then
            common_abs=${'$'}(cd "${'$'}git_common" 2>/dev/null && pwd -P || true)
            if [ "${'$'}{common_abs##*/}" = ".git" ]; then
              repo_root="${'$'}{common_abs%/.git}"
            fi
          fi
        fi

        if [ "${'$'}repo_root" != "${'$'}cwd" ]; then
          if proj=${'$'}(match_existing_project "${'$'}repo_root"); then
            printf -- '--project=%s\n' "${'$'}proj"
            exit 0
          fi
        fi

        case "${'$'}repo_root" in
          /|"${'$'}REAL_HOME"|/tmp|/tmp/*|/private/tmp|/private/tmp/*|/var|/var/*|/private/var|/private/var/*|*"*"*|*\\*)
            exit 0 ;;
        esac

        sanitize_slug() {
          printf '%s' "${'$'}1" \
            | tr '[:upper:]' '[:lower:]' \
            | sed -E 's/[^a-z0-9._-]+/-/g; s/^-+//; s/-+${'$'}//'
        }

        base_name=${'$'}(basename "${'$'}repo_root")
        slug=${'$'}(sanitize_slug "${'$'}base_name")
        [ -n "${'$'}slug" ] || exit 0
        case "${'$'}slug" in
          default-cli-project|????????-????-????-????-????????????) exit 0 ;;
        esac

        if [ -e "${'$'}dir/${'$'}slug.json" ]; then
          parent_name=${'$'}(basename "${'$'}(dirname "${'$'}repo_root")")
          parent_slug=${'$'}(sanitize_slug "${'$'}parent_name")
          if [ -n "${'$'}parent_slug" ] && [ ! -e "${'$'}dir/${'$'}parent_slug-${'$'}slug.json" ]; then
            slug="${'$'}parent_slug-${'$'}slug"
          else
            exit 0
          fi
        fi

        mkdir -p "${'$'}dir" 2>/dev/null || exit 0
        default_branch=${'$'}(git -C "${'$'}repo_root" symbolic-ref --short refs/remotes/origin/HEAD 2>/dev/null | sed 's#^origin/##' || true)
        case "${'$'}default_branch" in
          ""|*"*"*|*\\*|*[[:space:]]*) default_branch="main" ;;
        esac

        uri_path=${'$'}(printf '%s' "${'$'}repo_root" | sed 's/ /%20/g')
        tmp_file=${'$'}(mktemp "${'$'}dir/.${'$'}{slug}.XXXXXX" 2>/dev/null) || exit 0
        chmod 600 "${'$'}tmp_file" 2>/dev/null || true
        cat >"${'$'}tmp_file" <<EOF
        {
          "id": "${'$'}slug",
          "name": "${'$'}slug",
          "projectResources": {
            "resources": [
              {
                "gitFolder": {
                  "folderUri": "file://${'$'}uri_path",
                  "defaultBranch": "${'$'}default_branch"
                }
              }
            ]
          },
          "permissionGrants": {
            "permissionGrants": {
              "allow": [],
              "deny": [],
              "ask": []
            }
          }
        }
        EOF
        if mv -n "${'$'}tmp_file" "${'$'}dir/${'$'}slug.json" 2>/dev/null && [ -e "${'$'}dir/${'$'}slug.json" ]; then
          rm -f "${'$'}tmp_file" 2>/dev/null || true
          printf -- '--project=%s\n' "${'$'}slug"
        else
          rm -f "${'$'}tmp_file" 2>/dev/null || true
        fi
        exit 0
    """.trimIndent() + "\n"

    /**
     * Returns true when [choice] represents a project-scoped persistent permission approval
     * on an Antigravity (`agy`) agent (e.g. "Always allow for <project>" / "Persist to <project>").
     */
    fun isAgyPersistentProjectChoice(agent: AgentItem?, choice: PromptChoice): Boolean {
        if (agent == null) return false
        val src = agent.agentSource?.lowercase().orEmpty()
        val title = agent.title.lowercase()
        val isAgy = src.contains("agy") || src.contains("antigravity") || title.contains("agy")
        if (!isAgy) return false
        val label = choice.label.lowercase()
        if (label.contains("settings.json")) return false
        return choice.style == ChoiceStyle.APPROVE_PERSISTENT ||
            label.contains("always allow") ||
            label.contains("persist to ")
    }

    /**
     * Read-only POSIX SSH script inspecting whether `~/.local/bin/agy-project-flag` and
     * zsh/bash/fish wrapper configs are installed, custom, or ready to configure.
     */
    fun buildInspectWrapperScript(): String = """
        script_exists=0
        [ -f "${'$'}HOME/.local/bin/agy-project-flag" ] && [ -x "${'$'}HOME/.local/bin/agy-project-flag" ] && script_exists=1
        printf 'SCRIPT=%s\n' "${'$'}script_exists"
        shim=0
        if [ -f "${'$'}HOME/.local/bin/agy-in-project" ] || grep -q 'agy-project-flag' "${'$'}HOME/.local/shims/agy" 2>/dev/null; then
          shim=1
        fi
        printf 'SHIM=%s\n' "${'$'}shim"
        classify_rc() {
          shell_id="${'$'}1"
          rc_path="${'$'}2"
          disp="${'$'}3"
          [ -f "${'$'}rc_path" ] || return 0
          if grep -q 'agy-project-flag' "${'$'}rc_path" 2>/dev/null; then
            if grep -qF '$BLOCK_START_MARKER' "${'$'}rc_path" 2>/dev/null; then
              printf 'ACTION=%s|ALREADY_CONFIGURED|%s\n' "${'$'}shell_id" "${'$'}disp"
            else
              printf 'ACTION=%s|ALREADY_CONFIGURED|%s\n' "${'$'}shell_id" "${'$'}disp"
            fi
          elif grep -Eq '(^|[[:space:]])(alias[[:space:]]+agy=|function[[:space:]]+agy([[:space:]{\(]|${'$'})|agy[[:space:]]*\(\))' "${'$'}rc_path" 2>/dev/null; then
            printf 'ACTION=%s|SKIPPED_CUSTOM|%s\n' "${'$'}shell_id" "${'$'}disp"
          else
            printf 'ACTION=%s|INSTALL|%s\n' "${'$'}shell_id" "${'$'}disp"
          fi
        }
        found_any=0
        if [ -f "${'$'}HOME/.zshrc" ]; then
          found_any=1
          classify_rc zsh "${'$'}HOME/.zshrc" '~/.zshrc'
        fi
        if [ -f "${'$'}HOME/.bashrc" ]; then
          found_any=1
          classify_rc bash "${'$'}HOME/.bashrc" '~/.bashrc'
        fi
        if [ -f "${'$'}HOME/.config/fish/functions/agy.fish" ]; then
          found_any=1
          classify_rc fish "${'$'}HOME/.config/fish/functions/agy.fish" '~/.config/fish/functions/agy.fish'
        elif [ -f "${'$'}HOME/.config/fish/config.fish" ]; then
          found_any=1
          if grep -q 'agy-project-flag' "${'$'}HOME/.config/fish/config.fish" 2>/dev/null; then
            printf 'ACTION=fish|ALREADY_CONFIGURED|~/.config/fish/config.fish\n'
          elif grep -Eq '(^|[[:space:]])(function[[:space:]]+agy([[:space:]]|${'$'})|alias[[:space:]]+agy([[:space:]=]|${'$'}))' "${'$'}HOME/.config/fish/config.fish" 2>/dev/null; then
            printf 'ACTION=fish|SKIPPED_CUSTOM|~/.config/fish/config.fish\n'
          else
            printf 'ACTION=fish|INSTALL|~/.config/fish/functions/agy.fish\n'
          fi
        elif [ -d "${'$'}HOME/.config/fish/functions" ]; then
          found_any=1
          printf 'ACTION=fish|INSTALL|~/.config/fish/functions/agy.fish\n'
        fi
        if [ "${'$'}found_any" -eq 0 ] && [ "${'$'}shim" -eq 0 ]; then
          case "${'$'}(uname -s 2>/dev/null)" in
            Darwin) printf 'ACTION=zsh|INSTALL|~/.zshrc\n' ;;
            *) printf 'ACTION=bash|INSTALL|~/.bashrc\n' ;;
          esac
        fi
    """.trimIndent()

    fun parseInspectOutput(stdout: String): WrapperStatus {
        var scriptExists = false
        var shimConfigured = false
        val actions = mutableListOf<ConfigAction>()

        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("SCRIPT=") -> {
                    scriptExists = line.removePrefix("SCRIPT=").trim() == "1"
                }
                line.startsWith("SHIM=") -> {
                    shimConfigured = line.removePrefix("SHIM=").trim() == "1"
                }
                line.startsWith("ACTION=") -> {
                    val parts = line.removePrefix("ACTION=").split("|")
                    if (parts.size == 3) {
                        val shell = when (parts[0].lowercase()) {
                            "zsh" -> ShellKind.ZSH
                            "bash" -> ShellKind.BASH
                            "fish" -> ShellKind.FISH
                            else -> continue
                        }
                        val kind = runCatching { ActionKind.valueOf(parts[1].uppercase()) }.getOrNull() ?: continue
                        actions.add(ConfigAction(shell = shell, kind = kind, displayPath = parts[2]))
                    }
                }
            }
        }

        val shellConfigured = shimConfigured || actions.any { it.kind == ActionKind.ALREADY_CONFIGURED }
        return WrapperStatus(
            scriptExists = scriptExists,
            shellConfigured = shellConfigured,
            actions = actions,
        )
    }

    /**
     * Atomically installs `~/.local/bin/agy-project-flag` (`0755` via `mktemp` + `mv -f`) and
     * appends fenced wrapper blocks for every non-custom shell config planned in [status].
     */
    fun buildInstallWrapperScript(status: WrapperStatus): String = buildString {
        appendLine("set -e")
        if (!status.scriptExists) {
            val b64 = java.util.Base64.getEncoder().encodeToString(SCRIPT_CONTENTS.toByteArray(Charsets.UTF_8))
            appendLine("mkdir -p \"\$HOME/.local/bin\"")
            appendLine("tmp_script=\$(mktemp \"\$HOME/.local/bin/.agy-project-flag.XXXXXX\")")
            appendLine("printf '%s' '$b64' | base64 --decode 2>/dev/null > \"\$tmp_script\" || printf '%s' '$b64' | base64 -D > \"\$tmp_script\"")
            appendLine("chmod 0755 \"\$tmp_script\"")
            appendLine("mv -f \"\$tmp_script\" \"\$HOME/.local/bin/agy-project-flag\"")
        }

        for (action in status.actions) {
            if (action.kind != ActionKind.INSTALL && action.kind != ActionKind.UPDATE_MANAGED) continue
            val block = when (action.shell) {
                ShellKind.ZSH -> ZSH_BLOCK
                ShellKind.BASH -> BASH_BLOCK
                ShellKind.FISH -> FISH_BLOCK
            }
            val blockB64 = java.util.Base64.getEncoder().encodeToString(("\n" + block + "\n").toByteArray(Charsets.UTF_8))
            val targetPath = when (action.displayPath) {
                "~/.zshrc" -> "\$HOME/.zshrc"
                "~/.bashrc" -> "\$HOME/.bashrc"
                "~/.config/fish/functions/agy.fish" -> "\$HOME/.config/fish/functions/agy.fish"
                else -> continue
            }
            if (action.shell == ShellKind.FISH) {
                appendLine("mkdir -p \"\$HOME/.config/fish/functions\"")
            }
            appendLine("if [ ! -f \"$targetPath\" ] || ! grep -q 'agy-project-flag' \"$targetPath\" 2>/dev/null; then")
            appendLine("  { printf '%s' '$blockB64' | base64 --decode 2>/dev/null || printf '%s' '$blockB64' | base64 -D; } >> \"$targetPath\"")
            appendLine("fi")
        }
        appendLine("printf 'OK\\n'")
    }
}
