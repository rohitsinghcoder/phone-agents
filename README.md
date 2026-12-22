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

### How it works

The APK uses the [Termux RUN_COMMAND interface](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent) with a fixed script and actions. It requests no internet permission. Granting this Termux permission gives the installed app the ability to run commands as Termux, so only install a build you trust.

One dedicated tmux server hosts three sessions. Starting the first requests the shared Termux wake lock. Stopping the last releases it, including a lock acquired manually. Android can still suspend or kill processes. Avoid simultaneous edits to the same files. No ADB connection is needed for daily operation.

Codex uses its experimental stdio app server. A user-private Unix socket accepts pairing and status requests. The launcher hands a temporary link directly to the ChatGPT Android package. The paired state means the server reported at least one registered client. It does not identify which client is currently open. Treat pairing codes, URLs and command output as secrets.

## Build on Termux

Use a standard Termux installation with Python 3.10+, tmux and the provider CLIs you need. Sign in to each CLI and verify that it works independently. Clone the repo into `~/PhoneAgents`. Enable `allow-external-apps = true` in `~/.termux/termux.properties` and reload settings with `termux-reload-settings`. Review this permission before enabling it.

The lightweight build uses a local Android SDK in `~/android-sdk` with platform 36 and build tools 36.0.0, JDK 17+, an Android-compatible aapt2, zip and a local Android debug signing key. The key stays on the build device.

```sh
cd ~/PhoneAgents
python test_agents.py -v
./build.sh
termux-open PhoneAgents.apk
```

For a first build without a debug key, generate one locally using the Android debug keystore convention before building. Keep the same signing key for updates. No signing material is tracked here.

## Troubleshooting

- Use the agent menu to view its terminal and resolve a trust or sign-in prompt. Detach with Ctrl+B then D.
- After a reboot, tap the agent shortcut again. There is no automatic startup at boot.
- The test suite uses temporary provider commands and a dedicated tmux socket. It does not use live accounts.
- Updates to the CLI protocols or Android app links can require launcher changes.
