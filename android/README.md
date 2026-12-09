# Kevin for Android (Pixel)

Native Kotlin + Jetpack Compose Android control room for coding agents running on your Mac over SSH (`cmux`, `kevind`, Antigravity `agy`, Claude Code, Codex, `omp`, plus direct SSH PTY shell fallback).

Zero relay servers. Zero third-party accounts. Connects straight to your Mac over SSH (Tailscale or LAN).

## Features (v0.2.8)

- **Mac Hosts Manager:** Encrypted local storage (`EncryptedSharedPreferences`) for multiple Mac SSH profiles (Ed25519/RSA private key or password with macOS PAM `keyboard-interactive` support).
- **Direct `cmux` + `kevind` Bridges:** Runs Kevin's exact `cmux_host_loop.py` over SSH and bridges `kevind`'s `transcript-index.sock` to an RFC 6455 WebSocket over `127.0.0.1` for real-time transcripts and cross-device unread sync.
- **Agents & Inline `Needs You` Triage:** Live workspace/pane list with status indicators, harness tags, recency, and inline triage cards for blocked prompts.
- **Action Queue (`Queue` tab + `Next (N)` pill):** Prioritizes oldest blocked prompts first, then unread errors, then unread finished turns. Live screen fingerprint verification ensures approval keys are never sent blind.
- **Subscription Quota Headroom:** Reads Antigravity, Codex, and Claude rate-limit windows directly from your Mac and displays headroom pills + an expandable progress breakdown in the Agents header.
- **Swarms Tab (Hive + Cards + Board):** Discovers Antigravity native swarms and streams live updates via `kevind` (`swarm.subscribe`) into an interactive **Hexagon Hive** canvas, worker **Cards**, and chronological **Board** feed.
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
