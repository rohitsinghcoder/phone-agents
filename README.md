# Phone Agents

A small Android launcher for running Antigravity, Codex and Claude Code side by side in Termux. Use each provider's mobile app to interact with the agent. Commands run in the phone's Termux home when you choose that host. The providers still handle AI and remote-control traffic. This is an independent project.

## Daily use

1. Open **Phone Agents**, grant Termux command access and select **Home screen shortcuts**. Add each agent you use.
2. Tap a shortcut to start or reuse the agent. Choose the local host in the provider's app. Check the host and path before asking the agent to make changes.
3. Open **Phone Agents** to check sessions, stop one or stop all. Stopping interrupts active work.

| Agent | First connection |
| --- | --- |
| Antigravity | Choose the hostname shown on the card. It can change each time the CLI starts. |
| Codex | Use **Pair with ChatGPT** and follow the app prompts. Choose the Termux folder on the local host. The menu also offers a manual code. |
| Claude Code | Sign in with an eligible Claude account in Termux. Return to the app and refresh. |

### Refresh and vibration

**Agents** and **Terminals** share one check when Phone Agents opens. Switching between them is local, including while a command is running. Tap **Refresh** to update both lists. The time in the header shows when the app last checked the agents.

Open **Settings** using the sliders in the top right.

- **Vibrate on tab switch** adds a light tap when switching pages. It starts off and respects Android touch feedback settings.
- **Refresh on return** is on by default. When returning to the app, it checks again if the last check was at least 30 seconds ago or you just opened an interactive session or started pairing. Turn it off for manual refresh after the initial check.
- **Termux vibration settings** opens Android's notification controls for the Termux App channel. If running commands causes a buzz, disable vibration there. This affects other updates to that Termux notification too.

### Switching terminals on the phone branch

Open **Terminals** for live Termux tabs and tmux sessions from the standard socket directories. A star marks your favorite live tab. Tap an empty star to choose a favorite. Add **My favorite terminal** from Home screen shortcuts to follow that tab. If it closes, the first live Codex CLI tab is the default. Tap the filled star to clear the favorite and disable that fallback until you star another tab. This opens a terminal, so a chat that has exited still needs to be resumed in its CLI.

Tap **Termux** on any agent card to jump to its interactive terminal. Antigravity reattaches its managed tmux session and, when idle at an empty prompt, automatically switches to the latest active Antigravity conversation (matching the chat running in the mobile app). For Codex, the launcher prefers a starred Codex CLI tab, then another live Codex CLI. If none is open, choose a saved chat or start a new CLI. This does not automatically mirror the conversation currently open in ChatGPT. Use **Terminals → Resume a saved Codex chat** to browse local history. The stop controls apply to managed agents only.

**Codex host** is a background service. **Codex CLI** is the interactive chat. Attached tmux sessions appear once under their live tabs. Tap a detached session to attach it in a new tab.

The switcher estimates tab numbers from live Termux child processes in start order. It can miss closed tabs whose terminal still displays an exit message, or custom tmux sockets. For tabs 1–9, it checks the existing local ADB connection at 127.0.0.1:5555 (or a single other connected 127.0.0.1 port) and the foreground app before sending Termux's Ctrl+Alt+number shortcut. It does not enable debugging. Without that connection, open Termux and tap **TABS** to choose a session. The optional Termux extra key is `{key: DRAWER, display: "TABS"}` in the extra-keys array of `~/.termux/termux.properties`.

Run `python -m unittest -v` for the isolated session and tab-switching tests.

### How it works

The APK uses the [Termux RUN_COMMAND interface](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent) with a fixed script and actions. It requests no internet permission. Granting this Termux permission gives the installed app the ability to run commands as Termux, so only install a build you trust.

One dedicated tmux server hosts three sessions. Starting the first requests the shared Termux wake lock. Stopping the last releases it, including a lock acquired manually. Android can still suspend or kill processes. Avoid simultaneous edits to the same files. Agent startup, pairing, and shutdown do not require ADB. The optional tab switcher uses an existing local ADB connection.

Codex uses its experimental stdio app server. A user-private Unix socket accepts pairing and status requests. The launcher hands a temporary link directly to the ChatGPT Android package. The paired state means the server reported at least one registered client. It does not identify which client is currently open. Treat pairing codes, URLs and command output as secrets.

## Build on Termux

Use a standard Termux installation with Python 3.10+, tmux and the provider CLIs you need. Sign in to each CLI and verify that it works independently. Clone the repo into `~/PhoneAgents`. Enable `allow-external-apps = true` in `~/.termux/termux.properties` and reload settings with `termux-reload-settings`. Review this permission before enabling it.

The lightweight build uses a local Android SDK in `~/android-sdk` with platform 36 and build tools 36.0.0, JDK 17+, an Android-compatible aapt2, zip and a local Android debug signing key. The key stays on the build device.

```sh
cd ~/PhoneAgents
python -m unittest -v
./build.sh
termux-open PhoneAgents.apk
```

For a first build without a debug key, generate one locally using the Android debug keystore convention before building. Keep the same signing key for updates. No signing material is tracked here.

## Troubleshooting

- Use the agent menu to view its terminal and resolve a trust or sign-in prompt. Detach with Ctrl+B then D.
- After a reboot, tap the agent shortcut again. There is no automatic startup at boot.
- The test suite uses temporary provider commands and a dedicated tmux socket. It does not use live accounts.
- Updates to the CLI protocols or Android app links can require launcher changes.
