# Kevin for Android (Pixel)

Native Kotlin + Jetpack Compose Android control room for coding agents running on your Mac over SSH (`cmux`, `kevind`, Antigravity `agy`, Claude Code, Codex, `omp`, plus direct SSH PTY shell fallback).

Zero relay servers. Zero third-party accounts. Connects straight to your Mac over SSH (Tailscale or LAN).

## Features (v0.4.5)

- **Emerald OLED × Warm Obsidian Chat Theme:** Scoped exclusively to Chat with deep `#0D0D0F` OLED canvas, asymmetric `#18191D` user prompt bubbles, warm amber inline-code pills, violet tool-group badges & `Context compacted` markers, hairline `#141416` inline edit diff cards with `2.dp` emerald/rose line accents and `✓ Done` pills, `#161619` fenced code cards, emerald approval cards, and a bordered composer pill with emerald Send CTA.
- **OMP `›` Prompt Support & Spinner-Free Live Status:** One-tap `PromptParser` support for Oh My Pi `› Yes` / `No` confirm, select, and `Allow tool:` pointer menus, paired with expanded title spinner stripping across OMP/Pi (`π ⠇`), OpenCode (`OC | ⠋`), Claude (`◐◑◒◓`, `✢..✽`, `·`), Codex (`◴..◷`), and Gemini/Agy (`◇`, `✦`/`✧`).
- **Terminal Scroll Polish, 8× Image Zoom & Warm Diffstats:** Blocks downward `cmux.scroll` calls while resting at the live bottom, batches multi-line upward drags cleanly, raises full-screen image zoom to 8× with pan clamping and 1×/3× double-tap, and refreshes diffstats silently every 25s while viewing an agent.
- **~20ms `cmux` Prompt Wakes & Chat Identity Caching:** Continuation-based `waitForGrid` wakes replace spin-wait polling for near-instant prompt parsing and action submission, parallel pre-enrichment fetches up to 6 newly blocked prompts at once, and `(surfaceId, foregroundPid, foregroundStart)` transcript caching skips redundant SSH discovery until the foreground process restarts.
- **Smart Blocked-Prompt Dismiss & Auto-Resurface:** Dismissing a blocked prompt hides that prompt fingerprint from the Action Queue, `Next (N)` pill, and alerts while keeping the agent's status accurate — automatically resurfacing if a new prompt fingerprint arrives or when the agent leaves `Needs You`.
- **Zero-Churn Inventory & Chat `↓ Latest` Pill:** Ignores sub-second timestamp jitter on working agents to eliminate 1-second Compose recomposition churn, and adds a floating coral `↓ Latest` pill whenever you scroll up in Chat.
- **Live Pixel Notification Badge Count:** Syncs the active Action Queue count directly to Android's launcher icon badge via `KevinMonitorService`.

- **Agent Search & Filter Bar:** Multi-token search across titles, custom names, repos, folders, harnesses, and summaries, plus filter pills (`All`, `Needs You`, `Working`, `Unread`) with live counts.
- **Inline Git Diffstat Badges:** Batch-fetched `+42 -12` (and untracked/binary file-count) badges rendered inline on agent rows, auto-refreshed on connect, pull-to-refresh, and returning from Diffs.
- **Action Queue Triage Stepper (`Triage (N)`):** Full-screen modal triage stepper on the Queue tab to step through blocked prompts and unread updates with prompt choices, copyable details, and quick replies.
- **Saved Prompt Snippets:** Persistent encrypted snippet library (`Saved Snippets`) in the Chat composer bar for one-tap prompt insertion, creation, editing, and deletion.
- **Terminal Touch Scroll:** Two-way `cmux.scroll` vertical drag & overscroll bridge on live cmux panes, scrollback auto-scroll lock, and a floating `↓ Bottom` jump pill across both `cmux` Terminal and Direct SSH Shell.
- **Mac Hosts Manager & TOFU SSH Security:** Encrypted local storage (`EncryptedSharedPreferences`) for multiple Mac SSH profiles (Ed25519/RSA private key or password with macOS PAM `keyboard-interactive` support), Trust-On-First-Use (TOFU) SHA-256 host-key verification with key-change alerts, and automatic exponential-backoff reconnect on resume or network switches.
- **Direct `cmux` + `kevind` Bridges:** Runs Kevin's exact `cmux_host_loop.py` over SSH and bridges `kevind`'s `transcript-index.sock` to an RFC 6455 WebSocket over `127.0.0.1` for real-time transcripts and cross-device unread sync.
- **Agents Control Room (Pin, Rename, Launch, Stop, Close):** Live workspace/pane list with collapsible Pinned section, custom pane titles, one-tap Stop interrupt, `+` New Agent/Terminal sheet (`agy`, `claude`, `codex`, or shell), close-pane confirmation, and inline `Needs You` triage cards.
- **Power Chat Composer & Rich Timeline:** Voice dictation (`RecognizerIntent`), image uploads over SSH, `/` slash command & remote Mac skill autocomplete, tappable `AskUserQuestion` cards, inline edit diffs, deeper scrollback with automatic top-edge prefetch, and pinch-to-zoom inline chat images with Save & Share.
- **Action Queue (`Queue` tab + `Next (N)` pill):** Prioritizes oldest blocked prompts first, then unread errors, then unread finished turns. Live screen fingerprint verification ensures approval keys are never sent blind.
- **Subscription Quota Headroom:** Reads Antigravity, Codex, and Claude rate-limit windows directly from your Mac and displays headroom pills + an expandable progress breakdown with 5h/7d reset countdowns in the Agents header.
- **Interactive Swarms (Labeled Hive + Inspector + Board Composer):** Discovers Antigravity native swarms and Redis `swarm` CLI rooms, renders a labeled **Hexagon Hive** canvas, worker **Cards**, a tappable worker inspector sheet with live CLI logs, and a **Board** message composer with `@agent` targeting, plus a live Swarm status bar inside Chat.
- **Syntax-Highlighted Code, Git Diffs & File Viewer:** Multi-language syntax highlighting across Chat code blocks, unified Git diffs (`Chat | Term | Diffs`), and a full Host file viewer.
- **Live Terminal + Direct SSH Shell:** Colored `cmux.render-grid.v1` rendering with dynamic resize, font zoom, quick-key bar (`Esc`, `Tab`, `⇧Tab`, `^C`, `^D`, arrows, `PgUp`/`PgDn`), plus an auto-reconnecting direct SSH PTY shell tab.
- **Background Android Alerts:** Opt-in foreground monitor service (`KevinMonitorService`) keeps SSH alive in the background and sends native Android notifications whenever an agent hits **Needs You** or **Error** (tapping jumps straight into that agent).

## Building & Installing on Your Pixel

### Prerequisites on Mac
- OpenJDK 17 (`/opt/homebrew/opt/openjdk@17`)
- Android SDK 35 & Build Tools 35.0.0 (`~/Library/Android/sdk`)
- `adb` (`brew install --cask android-platform-tools`)

### Build the Debug APK & Run Unit Tests
```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
  ./gradlew testDebugUnitTest assembleDebug
```

The APK is output to:
```
app/build/outputs/apk/debug/kevin-v<version>-debug.apk
```

### Install onto Pixel
1. On your Pixel, enable **Settings → About phone → tap Build number 7 times** → **Settings → System → Developer options → USB debugging** (or **Wireless debugging**).
2. Connect your Pixel via USB (or `adb pair` / `adb connect` for Wireless debugging) and run:
   ```sh
   adb install -r app/build/outputs/apk/debug/kevin-v<version>-debug.apk
   ```
   *(Or copy the APK to your Pixel over Tailscale/LAN or LocalSend and tap to install.)*

### Mac Setup
1. Enable **System Settings → General → Sharing → Remote Login (SSH)** on your Mac.
2. Connect your Mac and Pixel to the same LAN or [Tailscale](https://tailscale.com) tailnet.
3. Open **Kevin** on your Pixel → **Hosts** tab → tap **+** → enter your Mac's Tailscale IP or hostname, macOS username, and SSH private key or password → **Connect**.

## Staying Synced with Upstream (`STRML/kevin`)

- **Local check & `cmux` sync script:**
  ```sh
  python3 android/scripts/sync-upstream.py --check
  git merge upstream/main
  python3 android/scripts/sync-upstream.py --extract-cmux
  ```
