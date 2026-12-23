# Phone Agents

A lightweight, zero-dependency Android launcher for running **Antigravity**, **Codex**, and **Claude Code** side by side in Termux. Use each provider's mobile app to work remotely or jump directly into live Termux terminals. Commands run in Termux home on your phone; providers handle AI and remote-control traffic. This is an independent project.

## Daily use

1. Open **Phone Agents**, grant Termux command access, and open **Home screen shortcuts** to pin each agent (plus **My favorite terminal**).
2. Add the **Phone Agents** and **My Terminal** Quick Settings tiles from Android's notification shade for one-tap access from any app.
3. Tap a shortcut or card button to start, reuse, or **Restart** an agent, then pick your phone host in the provider's mobile app.
4. Open **Phone Agents** to monitor live activity/approval states, copy your Antigravity hostname with one tap, stop one session, stop all, or **Shut down Termux** completely (stops all agents & tmux servers, releases the wake lock, and exits Termux to save battery). Stopping interrupts active work.

| Agent | First connection & daily actions |
| --- | --- |
| Antigravity | Tap the hostname pill on the card to copy it, then pick that host in Antigravity. Use the menu for **Open Antigravity Agent View** or **Restart session**. |
| Codex | Tap **Pair** on the card to hand a temporary link straight to ChatGPT (or choose **Pair directly with ChatGPT** / **Show manual code** from the menu). Manual codes copy as sensitive clipboard items and wipe on background. |
| Claude Code | Tap **Sign in** to complete `claude auth login` in Termux, then return to Phone Agents. Use the menu to **Resume a saved Claude chat**. |

### Navigation, refresh, and settings

- **Agents** and **Terminals** share one overview refresh. Switch pages by tapping the top tabs or swiping horizontally; system back returns from **Terminals** to **Agents** (including predictive back on Android 13+).
- Open **Settings** (top-right sliders) to configure:
  - **Vibrate on tab switch**: light haptic tick on page change (off by default).
  - **Refresh on return**: refreshes automatically after 30 seconds or after interactive/pairing actions (on by default).
  - **Background reliability**: checks whether Termux battery optimization is unrestricted and displays active Termux process count against Android's 32 phantom-process limit, with quick actions for **Battery optimization settings** and **Shut down Termux**.
  - **Mute Termux agent alerts**: toggles global mute when `termux-agent-alerts` (`~/.cache/agy-notify`) is installed.
  - **Termux vibration settings**: opens Android's notification channel controls for the `Termux App` channel.

### Switching and launching terminals

- Open **Terminals** to browse live Termux tabs and detached tmux sessions across standard socket directories. When 6+ items are present, filter chips (**All**, **Agents**, **tmux**, **Shells**) appear automatically.
- Star any live tab or detached tmux session as your favorite. Persistent favorites follow reattached tmux sessions across tab restarts, and **My Terminal** (Quick Settings tile or home shortcut) jumps straight to it (falling back to the first live Codex CLI tab unless cleared).
- Long-press any tab or session row for quick actions (jump/attach, star/unstar, detach tmux clients, or open a new shell/CLI in that tab's working folder). Use **New in Termux…** to open a fresh shell, Antigravity CLI/Agent View, Codex CLI/resume, or Claude CLI/resume in home or a recent project folder.
- Tap **Termux** on any agent card to jump straight to its interactive terminal. Antigravity reattaches its managed tmux session and, when idle at an empty prompt, automatically syncs to the latest active Antigravity conversation.
- **Codex host** is the background stdio service; **Codex CLI** is the interactive chat. Use **Terminals → Resume a saved Codex chat** or the agent menu to browse local history.

#### Local ADB tab switching

Tab numbers are estimated from live Termux child processes in start order (with foreground process & CWD detection and duplicate folder disambiguation).

- For **tabs 1–9**, Phone Agents checks an existing local loopback ADB connection (`127.0.0.1:5555`, `localhost:5555`, `[::1]:5555`, or a single other loopback port) and verifies Termux focus before sending `Ctrl+Alt+<1-9>`.
- For **tabs 10–18**, it steps cleanly via `Ctrl+Alt+9` followed by `Ctrl+Alt+Down` (unless `shortcut.next-session` or `disable-hardware-keyboard-shortcuts = true` is configured in `~/.termux/termux.properties`).
- Phone Agents never enables ADB debugging. Without a local ADB connection, it opens Termux and toasts the tab number so you can pick it from **TABS** (`{key: DRAWER, display: "TABS"}` in `~/.termux/termux.properties`).

### How it works

The APK uses the [Termux RUN_COMMAND interface](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent) with a fixed script (`~/PhoneAgents/agents.py`) and requests no internet permission. Granting `com.termux.permission.RUN_COMMAND` lets the installed app execute commands as Termux, so only install builds you trust.

One dedicated tmux server (`phone-agents`) hosts managed sessions. Starting the first acquires the shared Termux wake lock; stopping the last releases it (including stale lock recovery). Codex runs its experimental stdio app server behind a user-private `0o600` Unix socket (`SO_PEERCRED` verified) with redacted pairing errors. Treat pairing codes, URLs, and terminal captures as secrets.

## Build on Termux

Requires Termux with Python 3.10+, tmux, git, JDK 17+ (e.g. `openjdk-21`), `aapt2`, `zip`, and a local Android SDK (platform 36 + build-tools 36.0.0) plus a local Android debug keystore (`~/.android/debug.keystore`). Enable `allow-external-apps = true` in `~/.termux/termux.properties` and run `termux-reload-settings`.

```sh
pkg install python tmux git openjdk-21 aapt2 zip
git clone https://github.com/rohitsinghcoder/phone-agents.git ~/PhoneAgents
cd ~/PhoneAgents
python3 -m unittest discover -v
./build.sh
termux-open PhoneAgents.apk
```

If local ADB is connected, you can also update directly with `adb install -r PhoneAgents.apk`.

`build.sh` supports environment overrides for custom setups:

- `ANDROID_HOME` / `ANDROID_SDK_ROOT` (default: `$HOME/android-sdk`)
- `ANDROID_API` (default: `36`)
- `BUILD_TOOLS` (default: `36.0.0`)
- `KEYSTORE` (default: `$HOME/.android/debug.keystore`) and `KEYSTORE_PASS` (default: `android`)

`build.sh` compiles resources and Java (`javac --release 11 -Xlint:all -Werror`) in parallel, packages with `D8 --release`, signs atomically with v2+v3 schemes (`apksigner`), and verifies that all uncompressed APK entries (`resources.arsc`, `classes.dex`) are 4-byte aligned. Keep the same signing key for in-place updates; no signing material is tracked in git.

## Troubleshooting

- Tap **Termux** (or **Review** when Antigravity flags a prompt) on any agent card to resolve a trust or sign-in prompt directly in Termux. Detach from tmux with `Ctrl+B` then `D`.
- If a session stalls or disconnects, tap **Restart** on the card or **Restart session** in the agent menu.
- After a reboot, tap the agent shortcut or tile again (no automatic boot startup).
- The test suite uses temporary directories, fake provider stubs, and an isolated tmux socket—never live accounts or active sessions.

MIT licensed. See [LICENSE](LICENSE) and [CHANGELOG.md](CHANGELOG.md).
