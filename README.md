<div align="center">

<h1>Phone Agents</h1>

<p><strong>Zero-dependency native Android launcher for running Antigravity, Codex, and Claude Code side by side in Termux.</strong></p>

<p>
  <a href="https://github.com/rohitsinghcoder/phone-agents/actions/workflows/test.yml"><img src="https://img.shields.io/github/actions/workflow/status/rohitsinghcoder/phone-agents/test.yml?branch=main&style=flat-square&label=tests" alt="Tests status"></a>
  <a href="CHANGELOG.md"><img src="https://img.shields.io/github/v/tag/rohitsinghcoder/phone-agents?style=flat-square&label=version&color=385FF2" alt="Latest version tag"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-5CE0A8?style=flat-square" alt="MIT License"></a>
  <a href="#setup-and-build"><img src="https://img.shields.io/badge/Android-10%2B%20(API%2029--36)-94B5FF?style=flat-square" alt="Android 10+ (API 29-36)"></a>
  <a href="#architecture"><img src="https://img.shields.io/badge/APK-zero%20dependencies-252832?style=flat-square" alt="Zero-dependency Android APK"></a>
</p>

<p>
  <a href="#highlights">Highlights</a> ·
  <a href="#agent-workflows">Agent Workflows</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#terminals-and-adb-switching">Terminals</a> ·
  <a href="#setup-and-build">Setup &amp; Build</a> ·
  <a href="#project-structure-and-testing">Testing</a>
</p>

</div>

<br>

<table>
  <tr>
    <td width="34%" align="center" valign="top">
      <a href="docs/screens/agents.webp">
        <img src="docs/screens/agents.webp" width="235" alt="Phone Agents dark OLED dashboard showing Antigravity, Codex, and Claude Code cards, Home screen shortcuts, Shut down Termux, and wake lock status">
      </a>
      <br>
      <sub><b>Agents dashboard</b> — live status pills, direct Termux jump, and one-tap Termux shutdown</sub>
    </td>
    <td width="66%" align="center" valign="top">
      <a href="docs/screens/shortcuts.webp">
        <img src="docs/screens/shortcuts.webp" width="470" alt="Home screen shortcuts bottom sheet for pinning My favorite terminal, Antigravity, Codex, and Claude Code with adaptive launcher icons">
      </a>
      <br>
      <sub><b>Home screen shortcuts</b> — adaptive icons that start or reuse each Termux session and open its companion app</sub>
    </td>
  </tr>
</table>

## Overview

**Phone Agents** gives you a single native Android control plane for running **Antigravity**, **Codex**, and **Claude Code** locally on one phone in independent Termux `tmux` sessions. Start an agent from a home-screen shortcut or Quick Settings tile to work remotely from its provider mobile app, jump straight into its live Termux terminal, or shut down Termux completely with one tap to save battery.

The Android app is written in pure Android SDK Java (`minSdk 29`, `targetSdk 36`) with **no AndroidX, Material, or Gradle dependencies**, compiles straight on-device in Termux via `build.sh`, and requests **no internet permission**. Commands execute locally in Termux home on your phone; each provider handles its own AI and remote-control traffic. This is an independent project.

## Highlights

- **Three independent agents, one dashboard**: Manage **Antigravity** (`agy --remote-control`), **Codex** (`codex app-server --stdio`), and **Claude Code** (`claude remote-control`) with live running/error/action-needed states, activity and approval metadata (`Working`, `Waiting for input`, `Waiting for approval`), one-tap Antigravity hostname copy, and instant **Restart**.
- **One-tap entry from anywhere**: Pin launcher-native adaptive shortcuts (`Icon.createWithAdaptiveBitmap`) for each agent plus **My terminal**, and add the **Phone Agents** (`AgentsTile`) and **My Terminal** (`TerminalTile`) Quick Settings tiles for shade access with live running/alert counts and starred-tab subtitles.
- **Live Terminals browser & smart favorites**: Inspect live Termux tabs and detached `tmux` sessions across standard socket directories without reading terminal contents — with foreground process & CWD detection, duplicate folder disambiguation, duplicate-tmux warnings (`Same tmux as Tab N`) with per-client detach, automatic filter chips at 6+ items, and persistent JSON favorites that follow reattached sessions.
- **Clean battery teardown (`v1.4.2`)**: Shared Termux wake-lock management acquires on the first running agent, releases on the last (with stale marker recovery), and **Shut down Termux** stops all managed agents, kills all user-owned `tmux` servers, releases the wake lock, and sends Termux's official `com.termux.service_stop` exit intent.
- **Pure SDK OLED interface**: Edge-to-edge `#0A0B0E` obsidian UI with custom pre-built 24dp vector icons (`Symbol.java`), swipe-to-dismiss bottom sheets, horizontal swipe navigation, Android 13+ predictive back, responsive landscape/large-font layouts, and full TalkBack semantics.
- **Hardened local security**: No `INTERNET` permission, cloud backup & device transfer disabled (`data_extraction_rules.xml`), Codex Unix socket restricted to `0o600` with `SO_PEERCRED` UID verification and redacted errors, and `FLAG_SECURE` manual pairing sheets with sensitive clipboard copy (`EXTRA_IS_SENSITIVE`) that wipe on background.

## Agent Workflows

1. Open **Phone Agents**, grant `com.termux.permission.RUN_COMMAND`, and open **Home screen shortcuts** to pin each agent plus **My favorite terminal**.
2. Add the **Phone Agents** and **My Terminal** Quick Settings tiles from Android's notification shade.
3. Tap a shortcut or card button to start, reuse, or **Restart** an agent, then pick your phone host in the provider's mobile app.
4. Open **Phone Agents** to monitor live activity/approval states, stop a single session, **Stop all agents**, or **Shut down Termux** completely. Stopping interrupts active work.

| Agent | Session runtime | First connection & daily actions |
| --- | --- | --- |
| **Antigravity** | `agy --remote-control` in `tmux` | Tap the green hostname pill on the card to copy it (cached per worker PID), then pick that host in Antigravity. Tapping **Termux** reattaches the session and auto-syncs idle empty prompts to the latest active conversation. Menu includes **Open Antigravity Agent View** (`agy agentview --needs-you`) and **Restart session**. |
| **Codex** | `host.py` wrapping `codex app-server --stdio` | Tap **Pair** to open a temporary pairing link directly in ChatGPT, or use the card menu for **Pair directly with ChatGPT** / **Show manual code** (protected by `FLAG_SECURE`, sensitive clipboard flag, and background wipe). **Codex host** is the background stdio service; **Termux** opens a picker to resume a saved **Codex CLI** chat or launch a new one. |
| **Claude Code** | `claude remote-control` in `tmux` | Pre-flight `claude auth status` uses credential-fingerprint caching. Tap **Sign in** to complete `claude auth login` in Termux, then return to Phone Agents. Use the menu to **Resume a saved Claude chat** (`claude --resume`). |

## Architecture

```mermaid
flowchart TD
    subgraph Android["Android App — Pure SDK Java (dev.rohit.phoneagents)"]
        UI["Main UI (Agents, Terminals, Sheets)"]
        Quick["Quick Entry (Adaptive Shortcuts, AgentsTile, TerminalTile)"]
        Bridge["TermuxBridge + Reply (RUN_COMMAND & PendingIntent)"]
        UI --> Bridge
        Quick --> UI
    end

    subgraph Termux["Termux Runtime (~/PhoneAgents)"]
        Agents["agents.py (Lifecycle, Wake Lock, Two-Lock State)"]
        Tmux["tmux -L phone-agents (agy, codex, claude)"]
        Host["host.py (Codex stdio JSON-RPC Adapter)"]
        Sock["run/pair.sock (0o600, SO_PEERCRED)"]
        Terms["terminals.py (/proc Tabs, tmux Sockets, Loopback ADB)"]

        Agents --> Tmux
        Agents <--> Sock
        Sock <--> Host
        Tmux --> Host
        Agents --> Terms
    end

    Bridge -- "RUN_COMMAND (no INTERNET perm)" --> Agents
    Agents -- "JSON stdout reply" --> Bridge
    Terms -. "Optional loopback ADB (Ctrl+Alt+1..9 / step)" .-> TermuxApp["Termux App"]
```

### Security & Runtime Model

- **Fixed-script Termux bridge**: The APK invokes Termux's [`RUN_COMMAND` interface](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent) targeting a fixed script (`~/PhoneAgents/agents.py`) and requests no internet permission. Granting `com.termux.permission.RUN_COMMAND` allows the installed APK to execute commands as Termux, so **only install builds you trust**.
- **Dedicated `tmux` server & color fidelity**: All managed sessions run on `tmux -L phone-agents` with `COLORTERM=truecolor` and stripped `NO_COLOR` / `CODEX_CI` / Codex sandbox variables so interactive TUIs keep full color.
- **Two-lock concurrency**: `run/lifecycle.lock` serializes start/stop/restart/shutdown transitions while short-lived `run/lock` protects atomic temp-file state writes (`0o700` runtime directory, `umask 0o077`), keeping status refreshes responsive without deadlocks.
- **Private Codex stdio socket**: `host.py` runs `codex app-server --stdio` behind `run/pair.sock` (`0o600`), verifies peer UID via `SO_PEERCRED`, uses a selector wake pipe for reconnect checks, and redacts pairing codes and URLs from error payloads. Treat pairing codes, URLs, and terminal captures as secrets.

## Terminals and ADB Switching

Switch between **Agents** and **Terminals** via the top segmented bar or horizontal swipe; system back returns from **Terminals** to **Agents** (including Android 13+ predictive back). Both screens share one combined `overview` refresh.

- **Discovery & actions**: Lists live Termux tabs and detached `tmux` sessions across `$TMUX_TMPDIR/tmux-<uid>` and `$TMPDIR/tmux-<uid>`. Filter chips (**All**, **Agents**, **tmux**, **Shells**) appear automatically when 6+ items exist. Long-press any row to jump/attach, star/unstar, detach `tmux` clients (including single-tab **Detach duplicate tab**), or launch a shell/CLI in that tab's working directory.
- **Favorites**: Star any live tab or detached `tmux` session. Persistent JSON favorites (`run/favorite`) follow reattached `tmux` sessions across tab restarts, and **My Terminal** (Quick Settings tile or home shortcut) jumps straight to it (falling back to the first live **Codex CLI** tab unless explicitly cleared).
- **New in Termux…**: Open a fresh `bash -l` shell, Antigravity CLI or Agent View, Codex CLI or resume picker, or Claude CLI or resume picker in `~` or any recent project folder inside Termux home.

<details>
<summary><strong>Local loopback ADB tab switching details</strong></summary>

Tab numbers are inferred from live Termux child sessions in start order using `/proc` metadata (never reading terminal scrollback), with foreground process & CWD detection and duplicate folder disambiguation (`parent/dir`).

- **Tabs 1–9**: Checks an existing local loopback ADB connection (`127.0.0.1:5555`, `localhost:5555`, `[::1]:5555`, or a single other loopback port), verifies Termux window focus via `dumpsys window displays`, rechecks tab order, and sends `Ctrl+Alt+<1-9>`.
- **Tabs 10–18**: Steps via `Ctrl+Alt+9` followed by `Ctrl+Alt+Down` unless `shortcut.next-session` or `disable-hardware-keyboard-shortcuts = true` is set in `~/.termux/termux.properties`.
- **Safe fallback**: Phone Agents never enables ADB debugging. Without a local ADB connection (or above tab 18), it brings Termux to the front and shows a `termux-toast` with the tab number so you can pick it from **TABS** (`{key: DRAWER, display: "TABS"}` in `~/.termux/termux.properties`).

</details>

<details>
<summary><strong>Settings & background reliability diagnostics</strong></summary>

Open **Settings** (top-right sliders icon) to configure and inspect:

- **Vibrate on tab switch**: Light haptic tick on page change (off by default).
- **Refresh on return**: Automatically refreshes after 30 seconds or after interactive/pairing actions (on by default).
- **Background reliability**: Checks whether Termux battery optimization is unrestricted (`PowerManager.isIgnoringBatteryOptimizations`) and displays active Termux process count against Android's 32 phantom-process limit (warning at 24+), with quick links to **Battery optimization settings** and **Shut down Termux**.
- **Mute Termux agent alerts**: Appears automatically when [`termux-agent-alerts`](https://github.com/rohitsinghcoder/termux-agent-alerts) (`~/.cache/agy-notify` or `~/.local/bin/agy-notify`) is installed, toggling global mute (`all-muted`).
- **Termux vibration settings**: Deep-links to Android's notification channel controls for the `Termux App` channel (`termux_notification_channel`).

</details>

## Setup and Build

### Prerequisites

1. **Termux** with Python 3.10+, `tmux`, `git`, JDK 17+ (e.g. `openjdk-21`), `aapt2`, `zip`, a local Android SDK (platform `36` + build-tools `36.0.0`), and a local Android keystore (default: `~/.android/debug.keystore`).
2. **Provider CLIs** (`agy`, `codex`, `claude`) installed and signed in separately in Termux as needed, plus their Android companion apps.
3. **Allow external apps in Termux**: Add `allow-external-apps = true` to `~/.termux/termux.properties` and reload settings:

```sh
echo 'allow-external-apps = true' >> ~/.termux/termux.properties
termux-reload-settings
```

### Build and Install on Termux

> [!IMPORTANT]
> `TermuxBridge.java` invokes `~/PhoneAgents/agents.py` by default, so clone the repository to `~/PhoneAgents`.

```sh
pkg install python tmux git openjdk-21 aapt2 zip
git clone https://github.com/rohitsinghcoder/phone-agents.git ~/PhoneAgents
cd ~/PhoneAgents
python3 -B -m unittest discover -v
./build.sh
termux-open PhoneAgents.apk
```

If local ADB is connected, you can install or update directly with:

```sh
adb install -r PhoneAgents.apk
```

### Build Pipeline & Environment Overrides

`build.sh` compiles resources (`aapt2`) and Java (`javac --release 11 -Xlint:all -Werror`) in parallel, dexes with `D8 --release --min-api 29`, packages and signs atomically with v2+v3 schemes (`apksigner`), verifies the signature, and checks that all uncompressed APK entries (`resources.arsc`, `classes.dex`) are 4-byte aligned. Keep the same signing key for in-place updates; no signing material is tracked in git.

| Variable | Default | Purpose |
| --- | --- | --- |
| `ANDROID_HOME` / `ANDROID_SDK_ROOT` | `$HOME/android-sdk` | Path to local Android SDK |
| `ANDROID_API` | `36` | Android platform `android.jar` API level |
| `BUILD_TOOLS` | `36.0.0` | SDK build-tools version (`d8.jar`, `apksigner.jar`) |
| `KEYSTORE` | `$HOME/.android/debug.keystore` | APK signing keystore path |
| `KEYSTORE_PASS` | `android` | Keystore password passed via `env:KS_PASS` |

## Project Structure and Testing

```text
phone-agents/
├── Main.java               # Core OLED Operate UI, tab/swipe navigation, overview state
├── Quick.java              # Non-exported entry point for shortcuts & Quick Settings tiles
├── Reply.java              # BroadcastReceiver for Termux RUN_COMMAND PendingIntent results
├── AgentsTile.java         # Quick Settings tile: live running & alert summary
├── TerminalTile.java       # Quick Settings tile: one-tap jump to starred terminal
├── TermuxBridge.java       # RUN_COMMAND dispatcher, reply buffering, companion app launches
├── AgentSpec.java          # Agent metadata & pure state classification helpers
├── Sheets.java             # Swipe-to-dismiss bottom sheets, FLAG_SECURE pairing, diagnostics
├── Shortcuts.java          # Adaptive home-screen & dynamic shortcut registration
├── UiKit.java              # Pure SDK UI builders with TalkBack accessibility semantics
├── Theme.java              # OLED design tokens, edge-to-edge & motion helpers
├── Symbol.java             # Pre-built 24dp vector line icons (zero draw-time allocations)
├── AndroidManifest.xml     # Minimal manifest (RUN_COMMAND only, no INTERNET, no backups)
├── res/                    # Adaptive launcher icon, QS tile vectors, themes, backup rules
├── agents.py               # Termux session manager, wake lock, Antigravity sync, clean shutdown
├── host.py                 # Codex stdio JSON-RPC adapter over 0o600 SO_PEERCRED Unix socket
├── terminals.py            # /proc tab discovery, tmux inspection, favorites, loopback ADB jump
├── build.sh                # Parallel zero-Gradle APK build, v2+v3 signing & 4-byte align check
├── test_agents.py          # Isolated tmux integration & concurrency tests
├── test_host.py            # Codex stdio adapter, socket auth, redaction & reconnect tests
├── test_terminals.py       # Synthetic /proc tab ordering, tmux parsing & ADB jump tests
├── test_resilience.py      # Two-lock lifecycle, Antigravity DB sync, auth cache & shutdown tests
└── .github/workflows/
    └── test.yml            # CI: bash -n build.sh, 59 Python tests, strict javac compile
```

Run the full isolated test suite (59 tests) and script syntax check:

```sh
bash -n build.sh
python3 -B -m unittest discover -v
```

All tests run against temporary directories, fake provider stubs, and an isolated `tmux` socket — never touching live accounts or active sessions.

## Troubleshooting

- **Trust or sign-in prompt**: Tap **Termux** (or **Review** when Antigravity flags a prompt) on the agent card to complete it directly in Termux. Detach from `tmux` with `Ctrl+B` then `D`.
- **Stalled or disconnected session**: Tap **Restart** on the card or **Restart session** in the `...` agent menu.
- **After a phone reboot**: Tap any agent shortcut or tile to start sessions fresh (Phone Agents does not auto-start on boot).
- **Termux stays in background on interactive launch**: Open Termux once, verify `allow-external-apps = true` in `~/.termux/termux.properties`, and check Android battery optimization is set to **Unrestricted** in **Settings → Background reliability**.

## Related Projects

- [**termux-agent-sessions**](https://github.com/rohitsinghcoder/termux-agent-sessions) — Pure-CLI Python session manager and Codex stdio adapter for running Antigravity, Codex, and Claude Code in Termux without the Android launcher APK.
- [**termux-agent-alerts**](https://github.com/rohitsinghcoder/termux-agent-alerts) — Android notifications with reply previews and per-chat muting when Termux agents finish or ask for input. Phone Agents integrates directly with `~/.cache/agy-notify` for live activity/question state and an in-app mute toggle.

## License

MIT — see [LICENSE](LICENSE) and [CHANGELOG.md](CHANGELOG.md) for release history (`v1.0.0` → `v1.4.2`).
