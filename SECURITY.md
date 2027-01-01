# Security Policy

## Scope & Execution Model

Model Studio is an on-device Android ARM64 coding workspace that can run local AI coding CLIs (**OpenAI Codex**, **Anthropic Claude Code**, **Google Antigravity**, and **OpenCode**) inside embedded Termux/PRoot environments as well as cloud API providers.

Because AI coding agents can read files, execute commands, control an in-app WebView (`browser-ctl`), and—when explicitly granted by Android—invoke device automation (`device-ctl`), **only open trusted projects**.

### Access Profiles & Boundaries

- **First-launch access presets (`Limited`, `Balanced`, `Broad`):** You choose the default level of autonomy on first launch and can change per-provider working modes at any time under **Settings → Working modes**.
- **PRoot is not a security sandbox:** Isolated temporary Git worktrees / snapshot folders used during Multi-Agent Team runs prevent accidental overwrites of unselected project files, but do **not** provide OS-level security isolation.
- **Device privileges (`Root`, `Shizuku`, `PC ADB`):**
  - `device-ctl` only executes privileged commands when Android currently grants active Root (`su`) or Shizuku ADB permission to the app. Revoking the grant in Magisk/KernelSU/Shizuku immediately stops privileged execution.
  - Optional PC ADB setup grants only `WRITE_SECURE_SETTINGS` and `DUMP` to `com.modelstudio.mobile`.
- **Secrets & Credentials:**
  - API keys are encrypted locally using Android Keystore (`AES/GCM/NoPadding`).
  - Release signing keys (`*.jks`, `signing.properties`), OAuth tokens, and personal data are excluded from version control and from the clean public export (`scripts/prepare-github.py` + `scripts/check-public-tree.py`).
- **Paid API Budgets & Remote Control:**
  - Paid API usage in Multi-Agent Team mode requires explicit per-room opt-in, configured token rates, and a USD budget cap.
  - The app no longer hosts a Web/LAN dashboard. Antigravity’s official remote control is optional.

## Reporting a Vulnerability

If you discover a security vulnerability, please **do not** open a public GitHub issue with exploit details. Instead:

1. Use **GitHub Private Vulnerability Reporting** (under the repository's **Security → Advisories** tab), or
2. Contact the maintainer privately with steps to reproduce, affected version, and impact.

Please allow reasonable time for triage and remediation before public disclosure.
