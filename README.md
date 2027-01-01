<p align="center">
  <img src="assets/model-studio-logo.png" alt="Model Studio Logo" width="128" />
</p>

<h1 align="center">Model Studio · Android ARM64</h1>

<p align="center">
  <strong>On-device multi-provider AI coding IDE for Android</strong><br/>
  OpenAI Codex · Anthropic Claude · Google Antigravity · OpenCode · Multi-Agent Team
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue.svg" alt="License: MIT" /></a>
  <img src="https://img.shields.io/badge/Platform-Android%20ARM64%20(minSdk%2026)-3DDC84?logo=android&logoColor=white" alt="Android ARM64" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20Material%203-4285F4" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Version-7.0.0--dev.14-informational" alt="Version 7.0.0-dev.14" />
</p>

<p align="center">
  <strong>English</strong> · <a href="docs/README.tr.md">Türkçe</a> · <a href="docs/README.zh.md">简体中文</a> · <a href="CHANGELOG.md">Changelog</a>
</p>

<p align="center">
  <img src="docs/screenshots/hero-showcase.png" alt="Model Studio Android ARM64 Showcase — AI Chat, Split-Screen Browser, Agent Office, and Unified Effort Picker" width="100%" />
</p>

---

**Model Studio** (`com.modelstudio.mobile`) is a standalone **Jetpack Compose + Material 3** mobile AI coding IDE that runs directly on **ARM64 Android** devices — with no external desktop bridge or separate Termux installation required. It unifies **OpenAI Codex**, **Anthropic Claude**, **Google Antigravity**, **OpenCode**, and **Multi-Agent Team** workflows inside a single native mobile workspace.

## Continuing long tasks

The composer shows a context estimate even before the first message. The app caps its working window at 512,000 tokens and uses a smaller capacity when reported. Before a new turn approaches the limit, or when you send `/compact`, the selected model prepares a continuation brief. Summarization can consume multiple model calls and count toward provider usage.

Choose the Ubuntu runtime in **Settings → Environment**. Automatic mode tries Chroot after root authorization. Setup failures fall back to PRoot. CLI chat turns run in a separate foreground service. After a UI process restart, reopen the same conversation to follow its encrypted event log. Force-stop or a device restart can end the process.

## Screenshots

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screenshots/chat-split-browser.png" alt="AI Chat with Split-Screen Browser Preview" /><br/>
      <sub><strong>AI Chat &amp; Split-Screen Browser (<code>browser-ctl</code>)</strong><br/>Live tool calls, clickable file cards, and real-time local preview side by side.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/provider-effort-picker.png" alt="Unified Provider and Reasoning Effort Picker" /><br/>
      <sub><strong>Unified Provider &amp; Reasoning Effort Picker</strong><br/>Switch between Codex, Claude, Antigravity, OpenCode, and Team with per-model effort tiers.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screenshots/agent-office.png" alt="Live Agent Office with Swarm Workers" /><br/>
      <sub><strong>Live Agent Office</strong><br/>Real-time visual room tracking Manager Agent and multi-agent sub-workers.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/provider-connections.png" alt="Provider Dashboards and On-Demand CLI Installer" /><br/>
      <sub><strong>Provider Dashboards &amp; On-Demand CLI Installer</strong><br/>Install, sign in, inspect quotas, and open interactive terminals per provider.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screenshots/code-editor.png" alt="Built-in Project Workspace and Code Editor" /><br/>
      <sub><strong>Workspace, Files, Git Diff &amp; Code Editor</strong><br/>Multi-project tabs, line-numbered editor, and one-tap <em>Edit with Agent</em>.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/device-control-hub.png" alt="Android Device Control and Permissions Hub" /><br/>
      <sub><strong>Permissions, PC ADB &amp; Device Control (<code>device-ctl</code>)</strong><br/>Root, Shizuku, and PC ADB hub with live screen capture, UI tree, and system commands.</sub>
    </td>
  </tr>
</table>

## Key Features

- **Unified Multi-Provider IDE:** Switch seamlessly between **Codex**, **Claude**, **Antigravity**, **OpenCode**, and **Team** from the top bar or via `/codex`, `/claude`, `/agy`, `/opencode`, and `/team` — with no mandatory login gate at startup.
- **Unified Model & Reasoning Effort Picker:** Expandable `ProviderGroupedModelCard` UI across all four providers (Antigravity, Codex, Claude, and OpenCode) with per-model reasoning effort tiers (`None`, `Minimal`, `Low`, `Medium`, `High`, `XHigh`, `Max`), image-support indicators, live 5-hour/weekly quota cards, and one-tap **Set as Default Agent**.
- **Multi-Agent Team & Live Agent Office:** Coordinate a Lead Agent with internal Sub-Agents (`LEADER → SUBAGENT → SYNTHESIS`) over shared project context, task dependencies, inter-agent notes, isolated workspaces, line-level diff merge with undo, and strict USD API budget caps. Switching to Team mode from an active normal chat opens a fresh Team room so normal conversation context stays intact.
- **Message Timestamps & Side Questions (`/btw`, Beta):** Displays local send times (`HH:mm`) on user and assistant messages, and includes an isolated `/btw` *(Beta)* side-question overlay so you can ask quick follow-ups without disrupting the main chat.
- **In-App Split-Screen Browser (`browser-ctl`):** Built-in WebView preview pane alongside chat. Local CLI sessions (including Team agents) can load URLs, run JS, inspect DOM text, click/type elements, capture viewport screenshots, and read console logs via `browser-ctl`.
- **Android Device Control (`device-ctl`):** Backed by active Android **Root (`su`)** or **Shizuku ADB** permissions (auto-detected after initial grant), allowing both single-agent and Multi-Agent Team CLI sessions (`Antigravity`, `Codex`, `Claude`, `OpenCode`) to run `device-ctl status`, `screenshot`, `ui-tree`, `tap`, `swipe`, `text`, `key`, `exec`, and `install`.
- **Sora Code Editor, TextMate, LSP & Full Git:** Sora Editor `0.23.7` with 12 offline TextMate grammars, 4 themes (`studio-dark`, `studio-light`, `tokyo-night`, `dracula`), up to 12 editor tabs with persisted zoom, encrypted crash recovery, cross-file LSP jump-to-definition + diagnostic severities, full Git GUI (`stage`/`unstage`/`discard`/`commit`/`push`/`pull`/`fetch`/`stash`/branches/log + pre-agent checkpoints), and 16 KB aligned native PTY.
- **Encrypted Storage, Biometric Gate & Privacy:** `conversations.db` is encrypted at rest with Android Keystore AES-256-GCM; privileged `device-ctl` actions support optional biometric/device-credential confirmation with an audit log; the in-app browser blocks password-value and cookie/storage extraction; release builds ship with R8 minification and resource shrinking enabled.
- **Cron Automations (`/schedule`, Beta) & Session Handoff:** In-app 5-field Cron and one-shot automation scheduler (`/schedule`, *Beta* — supporting both manual and agent-created chat-bound schedules), SHA-256 integrity-verified Phone ↔ PC/VPS session handoff (`/handoff`), and validated plugin/hook manifests.
- **Interactive Native PTY & xterm.js Terminal:** Multi-tab persistent terminal backed by 16 KB aligned `libstudio_pty.so`, native IME/hardware-key input, and an offline `xterm.js` compatibility view, plus in-app Wireless ADB pairing and read-only Android Storage Access Framework project browsing.
- **On-Demand CLI Installer (Zero Proprietary Binaries in APK):** Install or update **Antigravity**, **Codex**, **Claude Code**, and **OpenCode** directly from each provider's official release channel with SHA-512 verification — no proprietary AI binaries are bundled in the APK. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for bundled open-source runtime licenses.
- **Multilingual UI:** Native **English**, **Turkish**, **Simplified Chinese**, **German** and **Spanish** interface selectable on first launch or in Settings.

## First Launch & Security Model

At first launch, choose between **Limited**, **Balanced**, and **Broad** access profiles (Broad is preselected). Your choice is applied after confirmation and preserved across upgrades. You can change access profiles or per-provider working modes at any time in **Settings → Working modes**.

> **Only open trusted projects.** In Broad access, Antigravity can auto-approve edits/tools and access the internet and non-workspace paths; Codex runs with full PRoot access; Claude bypasses permission prompts; OpenCode runs with `build --auto`; and new Team rooms enable automatic task delegation. In a project, Team saves non-conflicting edits automatically when the agents have write permission, regardless of the delegation setting. Review conflicts in chat and undo the most recent batch from chat or the Team Board. Paid API budgets and remote access are disabled by default and enabled separately. See [SECURITY.md](SECURITY.md) for details.

**Optional PC ADB Setup:** Requires a trusted computer with Android Platform Tools and USB debugging enabled. Verify the connected device with `adb devices`, then run the two displayed `pm grant` commands to grant `WRITE_SECURE_SETTINGS` and `DUMP`. Full screen/input automation via `device-ctl` requires **Root** or **Shizuku**.

## Working Modes

Each provider's working mode is configured independently in **Settings → Working modes**, the quick provider sheet, or via `/mode`:

| Provider | Modes | Behavior |
| --- | --- | --- |
| **Antigravity** | `auto`, `default`, `accept-edits`, `plan` | Selects the session mode supported by ACP. If `auto` is unavailable, the current mode is kept. |
| **Codex** | `read-only`, `workspace-write`, `danger-full-access` | Sets PRoot sandbox scope. No automatic privilege escalation is performed. |
| **Claude** | `default`, `acceptEdits`, `plan`, `bypassPermissions` | Sets Claude CLI tool permission mode. Bypassing permissions is an explicit opt-in choice. |
| **OpenCode** | `auto` (`build --auto`), `build`, `plan` | Controls OpenCode agent mode and autonomous tool execution. |
| **Team** | `off`, `controlled`, `ask`, `auto` | Controls sub-agent task delegation (`OFF`, allow-listed, approval-gated, or automatic). |

## OpenCode & Multi-Agent Teamwork

- Open **Agents → Connections → OpenCode** or the top provider quick sheet to switch between **OpenCode CLI** and **OpenCode API**, choose any model, and expand its effort levels (`Auto`, `None`, `Minimal`, `Low`, `Medium`, `High`, `XHigh`, `Max`).
- Use `/opencode` to switch to OpenCode in the current chat, `/opencode-cli` for the interactive terminal, and `/changelog` to inspect installed build history on your device.
- In **Team** mode, use `/teamwork` to explicitly delegate tasks across agents — including per-task model and effort overrides, e.g.:
  ```text
  /teamwork Audit the selected files. OpenCode model=opencode/deepseek-v4.1-flash-free effort=high
  ```
- After an interrupted Team run, send a new message in the same chat or resume unfinished sub-tasks from the **Team Board**.

## Attachments & Context Budgets

- Up to **8 files** and **4 images** per message (images are resized to a maximum 1536 px long edge).
- **Team mode** shares up to **64 KB** of combined text/document previews per turn (small files stay complete; large files share a marked prefix and are excluded from auto-edit proposals). **API chat** allows up to **128 KB**.
- ZIP archives share file listings and text samples; DOCX, XLSX, PPTX, ODT, ODS, and ODP share partial text previews; PDF pages and photos share the 4-image budget (max 18 MB in Team memory).

## Compatibility

- **ARM64 (`arm64-v8a`, Android 8.0 / API 26+):** Full native CLI, PRoot Ubuntu, Termux, Antigravity ACP, and Multi-Agent support.
- **x86_64:** Cloud API modes (OpenAI Responses API, Anthropic Messages API, OpenCode Chat Completions API) work without ARM64 native binaries.

## Building from Source

Requires **JDK 17**, **Android SDK 36**, **Build Tools 36.0.0**, and the included Gradle Wrapper. Set `ANDROID_HOME` and run from the repository root:

```sh
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

On Windows PowerShell:

```powershell
Set-Location android
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest :app:assembleDebug
```

### Runtime Inputs & Signing

This public repository intentionally omits third-party runtime binaries, signing keys, and personal data:

- See [docs/RUNTIMES.md](docs/RUNTIMES.md) and [docs/runtime-sha256.txt](docs/runtime-sha256.txt) for preparing local CLI/terminal binaries (`ubuntu-arm64.tgz`, `termux-bootstrap-aarch64.zip`, PRoot, native helpers, and `libagy.so`). Without the Ubuntu archive, its extraction test is skipped automatically.
- Debug builds use a separate `.debug` application ID so they install alongside release builds.
- For signed release builds, supply `AGY_KEYSTORE_FILE`, `AGY_KEYSTORE_PASS`, `AGY_KEY_ALIAS`, and `AGY_KEY_PASS` via environment variables or an ignored local `android/signing.properties` file. Never commit keystores, credentials, APKs, or device logs.

### Clean Source Export

To generate a verified, history-free source archive (`Model-Studio-source.zip`):

```sh
python3 scripts/prepare-github.py
```

### Android build options

The app targets Android API 28. The compiler and Build Tools versions above are build dependencies.

| Option | Purpose |
|---|---|
| Default | ARM64 build with locally supplied offline runtime archives |
| `-Plightweight=true` | Omit the Ubuntu and Termux archives. Verify downloads against their pinned digests before activation. |
| `-Preproducible=true` | Compile the five local native helpers with the pinned NDK. PRoot and its dependencies remain separate inputs. |
| `-PreviewBuild=true` | Use the separate `.review` identity for debug tests. |
| `-PemulatorCi=true -PreviewBuild=true` | Build an x86-64 test app with the native PTY helper. Release packaging is disabled. |
| `-Pbenchmark=true` | Enable `:benchmark` with the separate `.profile` startup target. |

After opening HTML or SVG in the editor, choose **Preview** to run the current draft in an offline, sandboxed WebView. You can also preview a fenced HTML or SVG block in a chat. The editor can serve relative styles, scripts, images and fonts below the file’s directory. A chat preview has no workspace file access.

The native terminal accepts IME composition and hardware keys. An xterm.js compatibility view is available. Math is rendered locally with KaTeX. The optional local assistant downloads its own runtime and weights after confirmation. Small models can produce incorrect answers.

## License

Released under the [MIT License](LICENSE).

---

by Sencer Yalçıner
