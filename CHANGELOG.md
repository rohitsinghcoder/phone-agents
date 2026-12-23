# Changelog

## v1.4.2 · 2026-12-23

- **Shut down Termux**: Added one-tap **Shut down Termux** (with live-count confirmation sheet) on the Agents screen and in Settings. Cleanly stops all managed agents, kills all owned tmux servers, releases the Termux wake lock, and sends Termux's official `com.termux.service_stop` exit action after replying so no background sessions keep draining battery (`versionCode 9`).

## v1.4.1 · 2026-12-23

Hardware-verified launch, layout, and home-screen shortcut icon fixes (`versionCode 8`).

- **Launch & Edge-to-Edge**: Initialize `DecorView` before calling `window.getInsetsController()` in `Theme.applyEdgeToEdge()` and invoke after `setContentView()`, fixing an API 37 startup NPE.
- **Segmented Tab Bar**: Fixed `tabPill` height measurement inside `WRAP_CONTENT` `FrameLayout` so the tab bar stays compact and never pushes content off-screen.
- **Adaptive Shortcut Icons**: Switched pinned/dynamic shortcuts to `Icon.createWithAdaptiveBitmap` (matching launcher icon shapes cleanly), removed the duplicate manual Phone Agents corner badge (Android stamps its own), updated `"My terminal"` to a clean dark adaptive `>_` icon, and auto-refreshed existing pinned shortcuts.
- **Activity Metadata Polish**: Formatted live activity states cleanly (`Working`, `Waiting for input`, skipping idle noise) and surfaced workspace/elapsed detail alongside activity.
- **Terminals Clarity & Single-Tab Detach**: Surfaced live `tmux · <server>`, process uptime (`time.monotonic()` fallback on Android 17), `Antigravity · Agent View` / `Resume` submodes, duplicate-tmux warnings (`Same tmux as Tab N`) with per-client `Detach duplicate tab`, folded `ADB ready` into the single header line, removed redundant `"Detached ·"` truncation, and prevented `"Inspect host terminal"` from opening duplicate Antigravity tabs.

## v1.4.0 · 2026-12-23

Major UI, Android platform, terminal switching, and session reliability upgrade (`versionCode 7`).

- **Operate UI & Navigation**: Edge-to-edge OLED obsidian redesign with live activity/approval metadata, one-tap Antigravity hostname copy, sensitive clipboard copy for Codex pairing codes (with `FLAG_SECURE` wipe on background), horizontal swipe between Agents and Terminals, predictive back, and responsive landscape/font-scale layouts.
- **Quick Settings Tiles & Smart Favorites**: Added `Phone Agents` and `My Terminal` Android Quick Settings tiles, plus persistent JSON favorites that follow reattached tmux sessions and support detached tmux targets.
- **Session Controls & Recovery**: Added one-tap `Restart`, interactive `resumecli` support for Codex, Claude Code, and Antigravity Agent View, `New in Termux…` folder launcher, tmux client detach, two-lock lifecycle isolation, credential-fingerprint caching for Claude auth, and Codex reconnect recovery via selector wake pipe.
- **Terminals & ADB Switching**: Added `localhost:5555` and `[::1]:5555` loopback ADB matching, tab switching for tabs 10–18 via `KEYCODE_9` + `KEYCODE_DPAD_DOWN` stepping, foreground process/CWD detection with duplicate folder disambiguation, and single-call chained tmux inspection.
- **Settings & Diagnostics**: Added Termux battery optimization status, Phantom Process count visibility, and optional Termux agent alerts mute toggle.
- **Build & QA**: Parallelized `aapt2` + `javac -Xlint:all -Werror` + `D8 --release` atomic APK signing with automated 4-byte alignment verification, expanded isolated test suites (`test_host.py`, `test_terminals.py`, `test_resilience.py`, `test_agents.py`), and added GitHub Actions CI.

## v1.3.0 · 2026-12-22

- Kept Agents/Terminals tab switching local with shared overview refresh (`versionCode 6`).
- Added Settings sheet with tab-switch haptic toggle, auto-refresh on return, and Termux notification channel shortcut.
- Made session actions responsive while background refresh is in flight.

## v1.2.1 · 2026-12-22

- Stripped `NO_COLOR` / `CODEX_CI` and enabled `COLORTERM=truecolor` for managed tmux sessions (`versionCode 5`).
- Cached Antigravity hostname across terminal scrollback and auto-synced the active Antigravity conversation on idle prompt.

## v1.2.0 · 2026-12-22

- Opened local agent terminals directly from agent cards (`versionCode 4`).
- Hardened session switching, Codex pairing error handling, and wake-lock cleanup.

## v1.1.0 · 2026-12-22

- Added live Termux tabs and tmux sessions discovery with favorite terminal jumping (`versionCode 3`).

## v1.0.0 · 2026-12-22

- Initial release launching Antigravity, Codex, and Claude Code in independent Termux tmux sessions with direct ChatGPT pairing (`versionCode 2`).
