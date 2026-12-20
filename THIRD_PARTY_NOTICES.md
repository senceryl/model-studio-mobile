# Third-Party Notices

Model Studio itself is licensed under the [MIT License](LICENSE).

Prebuilt Android release APKs may bundle the following open-source Linux/Android runtime components so local terminals and PRoot work offline out of the box. **No proprietary AI CLI binaries (`libagy.so`, Codex, Claude Code, or OpenCode) are bundled in public release APKs** — users install them on demand directly from each provider's official release channel with SHA-512 verification.

## Bundled Open-Source Runtime Components (Release APKs)

| Component | Purpose | License | Upstream Source |
| --- | --- | --- | --- |
| **Termux Bootstrap (aarch64)** | App-private Bionic shell and core CLI tools | GPLv3 / Apache-2.0 / MIT (per package) | https://github.com/termux/termux-packages |
| **Ubuntu Base 24.04.5 LTS (ARM64)** | Minimal Ubuntu userland for PRoot CLI execution | Ubuntu / GPL / LGPL / MIT (per package) | https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ |
| **PRoot (`libproot.so`, `libproot_loader.so`)** | User-space `chroot`/`mount --bind` emulation | GPLv2+ | https://github.com/termux/proot |
| **talloc (`libtalloc.so`)** | Hierarchical memory pool library required by PRoot | LGPLv3+ | https://talloc.samba.org/ |
| **libandroid-shmem (`libandroid-shmem.so`)** | SysV shared memory emulation on Android | Apache-2.0 | https://github.com/termux/libandroid-shmem |

## Android Libraries (Gradle Dependencies)

- **AndroidX / Jetpack Compose / Material 3 / Browser** — Apache-2.0 (https://source.android.com/)
- **Kotlin / kotlinx.coroutines / kotlinx.serialization** — Apache-2.0 (https://github.com/JetBrains/kotlin)
- **OkHttp** — Apache-2.0 (https://github.com/square/okhttp)
- **Shizuku API** — Apache-2.0 (https://github.com/RikkaApps/Shizuku-API)

## On-Demand Provider CLIs (Downloaded by User at Runtime)

When initiated by the user inside **Agents → Connections**, the app downloads each CLI directly from its official upstream distribution and verifies its SHA-512 checksum:

- **Google Antigravity CLI** — Official Google `android_arm64.json` manifest (`antigravity.google` / `storage.googleapis.com/antigravity-public/`)
- **OpenAI Codex CLI** — Official npm registry (`@openai/codex`)
- **Anthropic Claude Code CLI** — Official npm registry (`@anthropic-ai/claude-code-linux-arm64`)
- **OpenCode CLI** — Official npm registry (`opencode-linux-arm64`)
