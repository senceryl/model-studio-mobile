# Changelog

All notable changes to **Model Studio (Android ARM64)** are documented in this file.

## [7.0.0-dev.14] - 2027-01-01

Major architectural and feature release since `v6.7.2` (`versionCode 64`).

### Highlights & New Features

#### Architecture, Engine & Persistence
- **Modular `:engine` Core & Namespace Migration:** Migrated the Android package namespace to `com.modelstudio.mobile` (`com.modelstudio.mobile.debug` for debug builds) and extracted an Android-independent Kotlin/JVM `:engine` module covering turn orchestration, prompt queuing, task dependency graphs, context budgeting, Cron parsing, plugin manifest validation, session handoff codecs, and terminal grid/buffer emulation.
- **Encrypted SQLite Conversation Store (`conversations.db`):** Conversations, chunked messages, usage records, turn attempts, and queued prompts are stored in SQLite encrypted at rest with Android Keystore AES-256-GCM, with atomic checkpointing and crash recovery.
- **Isolated `:cli` Foreground Service & Encrypted Event Journal:** Local CLI turns run in a dedicated `:cli` foreground service over a UID-verified Unix socket with sequence-checked AES-GCM JSONL logs, allowing UI process restarts to reconnect to in-progress turns.
- **Selectable Ubuntu Runtime (Chroot / PRoot):** Added **Settings → Environment** runtime selection where Automatic mode tries private-mount-namespace Chroot after root authorization and falls back to PRoot on preflight failure.
- **Release Optimization & 16 KiB Alignment:** Enabled R8 minification and resource shrinking, added Baseline/Startup Profiles (`:benchmark`), and verified 16 KiB ELF page alignment across all bundled ARM64 native libraries.

#### Chat, Context & Beta Workflows
- **Context Window Tracking, Usage Breakdown Panel & `/compact`:** Live context budget counter in the composer (512,000-token window) separating active window occupancy (`windowTokens` from the last inference step, including Claude/OpenCode cache tokens) from cumulative turn spend, clickable **Context Usage** breakdown dialog (`ContextPanel`), prompt-bloat reductions (`SessionHints` short reminders on confirmed sessions, compact delegation reminders, error/tail-preserving log compaction, and duplicate attachment/report deduplication), and automatic/manual `/compact` continuation summarization.
- **Message Timestamps:** User messages and assistant replies now display their local send time (`HH:mm`), persisted in conversation history.
- **Side Questions — `/btw` *(Beta)*:** Isolated side-question overlay for quick contextual follow-ups without interrupting or polluting the active conversation thread, including `/copy btw`.
- **Scheduled Automations — `/schedule` *(Beta)*:** 5-field Cron and one-shot automation scheduler supporting both user-defined schedules and agent-created chat-bound schedules via `schedule-ctl`, with workspace/session matching (`X-Agy-Cwd`), automatic session rebinding across `/compact` and provider switches, and background SQLite persistence when viewing another chat.
- **Isolated Multi-Agent Team Chats:** Switching to **Team** mode from a non-empty normal chat opens a fresh Team room and preserves the original normal chat in the sidebar instead of attempting cross-mode context transfer.
- **Rich Chat Tools:** Offline KaTeX `0.19.5` math rendering, read-aloud TTS, microphone dictation (`/voice`), conversation branching (`/fork` with ACP `session/fork` support), `/rewind`, `/export` (Markdown), `/copy`, home-screen Quick Input Widget, and an optional on-demand local offline assistant (`llama.cpp` + Qwen2.5 0.5B GGUF, downloaded only after confirmation).

#### Code Editor, LSP, Git, Preview & Terminal
- **Sora Code Editor `0.23.7` + TextMate + Multi-Tab Workspace:** Line-numbered code editor with 12 offline TextMate grammars (Kotlin, TypeScript/JS, Python, C/C++, Go, Rust, JSON, YAML, CSS, Shell, Markdown, HTML/XML), 4 themes (`studio-dark`, `studio-light`, `tokyo-night`, `dracula`), up to 12 tabs with persisted zoom, undo/redo, find & replace, draft diff, and encrypted crash recovery.
- **Language Server Protocol (LSP):** Integrated completions, hover info, diagnostics, and go-to-definition for TypeScript/JS (`typescript-language-server`), Python (`pyright-langserver`), C/C++ (`clangd`), Go (`gopls`), Rust (`rust-analyzer`), Kotlin, and Java.
- **Full Git GUI & Side-by-Side Diff:** Stage/unstage/discard, commit, push, pull, fetch, stash, branch management, commit history, side-by-side diff view, and pre-agent Git checkpoints (`/checkpoint`).
- **Offline HTML/SVG Preview:** Sandboxed WebView preview directly from the editor (with relative asset loading) or fenced chat code blocks.
- **Interactive Native PTY & xterm.js Terminal:** Multi-tab persistent terminal backed by 16 KiB aligned `libstudio_pty.so`, native IME/hardware-key input, bundled offline `xterm.js 5.5.0` + `addon-fit` compatibility view, and touch shortcut controls.

#### Providers, Team, Device & Connectivity
- **Unified Provider & Settings Hub:** Reorganized Settings into dedicated sections, expanded OpenCode model grouping, added ACP session listing/loading/forking, and fixed horizontal layout wrapping on the expanded Antigravity card in **Agents → Connections**.
- **Team Reliability:** Added device memory/thermal budget checks, draft-conflict protection when applying or undoing Team edits, and dependency-ordered sub-agent task graphs.
- **Wireless ADB & Android Integrations:** Added in-app Wireless ADB pairing and auto-reconnect, a read-only Android Storage Access Framework project document provider (excluding sensitive config/key files), optional accessibility navigation actions, and a local loopback Desktop Share view.
- **Session Handoff (`/handoff`) & Extensions:** Added SHA-256 verified Phone ↔ PC/VPS session handoff bundles, MCP server management, and validated plugin/hook/skill manifests.

#### Security, Privacy, Accessibility & Languages
- **Privacy & Security Controls:** Optional biometric/device-credential confirmation with audit logs for privileged `device-ctl` and navigation actions, password-value and cookie/storage extraction blocking in the in-app WebView, automatic secret redaction, and removal of the legacy LAN/Web remote dashboard in favor of optional official Antigravity Remote Control.
- **5-Language Interface:** Added **German (`de`)** and **Spanish (`es`)** alongside **English**, **Turkish**, and **Simplified Chinese** (2,200 verified keys per locale).
- **Accessibility & Responsive UI:** Improved TalkBack semantics across pinned/selected sessions and tab bars, plus adaptive tablet/split-pane layouts.

### Known Beta Limitations
- **`/btw` *(Beta)*:** Experimental side-question overlay; layout polish on narrow panes is ongoing.
- **`/schedule` *(Beta)*:** Experimental in-app and agent-created automation scheduler; background delivery depends on Android battery optimization exemptions and active runtime state.

---

## [6.7.2] - 2026-12-20

- **On-Demand Antigravity CLI Installer (~71.5 MB lean APK):** Removed bundled proprietary `libagy.so` from the APK; install/update Antigravity CLI directly from Google's official `android_arm64.json` manifest with SHA-512 verification in **Agents → Connections**.
- **Multi-Agent Team Device & Browser Control:** Added PRoot `device-ctl` wrapper, fixed Ubuntu PRoot `/dev/tcp` response handling for `device-ctl` and `browser-ctl`, enabled automatic Root re-detection after initial grant, and enabled live tools across Team Leader & Sub-Agents.
- **Unified OpenCode Model & Effort Picker:** Added expandable `ProviderGroupedModelCard` UI with formatted effort tiers and **Set as Default Agent** support.
- **Third-Party Notices & Linux CI:** Added `THIRD_PARTY_NOTICES.md` and fixed `LocalFileLinks` `/tmp` resolution on Linux hosts.

## [6.7.1] - 2026-12-20

- Initial public open-source release of Model Studio for Android ARM64.
