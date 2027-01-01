# Third-Party Notices

Model Studio itself is licensed under the [MIT License](LICENSE).

Prebuilt Android release APKs may bundle the following open-source Linux/Android runtime components so local terminals and PRoot work offline out of the box. **No proprietary AI CLI binaries (`libagy.so`, Codex, Claude Code, or OpenCode) are bundled in public release APKs** — users install them on demand directly from each provider's official release channel with SHA-512 verification.

## Terminal renderer

The terminal includes unmodified browser distributions of @xterm/xterm 5.5.0 and @xterm/addon-fit 0.10.0 from [xterm.js](https://github.com/xtermjs/xterm.js). MIT license texts are packaged in android/app/src/main/assets/pty/LICENSE-xterm and LICENSE-fit. No external CDN is required.

## Android editor

Sora Editor, language-java, and language-textmate 0.23.7 by Rosemoe and contributors are used as unmodified Gradle dependencies under [LGPL 2.1](https://www.gnu.org/licenses/old-licenses/lgpl-2.1.txt). [Upstream source](https://github.com/Rosemoe/sora-editor) · [Editor source archive](https://repo.maven.apache.org/maven2/io/github/rosemoe/editor/0.23.7/editor-0.23.7-sources.jar) · [Java language source archive](https://repo.maven.apache.org/maven2/io/github/rosemoe/language-java/0.23.7/language-java-0.23.7-sources.jar) · [TextMate language source archive](https://repo.maven.apache.org/maven2/io/github/rosemoe/language-textmate/0.23.7/language-textmate-0.23.7-sources.jar). Bundled TextMate grammar definitions and editor themes in `android/app/src/main/assets/textmate/` are authored for Model Studio under the MIT License. To relink a modified build, replace the corresponding dependencies in android/app/build.gradle.kts with local modules, then run ./gradlew :app:assembleDebug from android.

## Bundled Open-Source Runtime Components (Release APKs)

| Component | Purpose | License | Upstream Source |
| --- | --- | --- | --- |
| **Termux Bootstrap (aarch64)** | App-private Bionic shell and core CLI tools | GPLv3 / Apache-2.0 / MIT (per package) | https://github.com/termux/termux-packages |
| **Ubuntu Base 24.04.5 LTS (ARM64)** | Minimal Ubuntu userland for PRoot CLI execution | Ubuntu / GPL / LGPL / MIT (per package) | https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ |
| **PRoot (`libproot.so`, `libproot_loader.so`)** | User-space `chroot`/`mount --bind` emulation | GPLv2+ | https://github.com/termux/proot |
| **talloc (`libtalloc.so`)** | Hierarchical memory pool library required by PRoot | LGPLv3+ | https://talloc.samba.org/ |
| **libandroid-shmem (`libandroid-shmem.so`)** | SysV shared memory emulation on Android | Apache-2.0 | https://github.com/termux/libandroid-shmem |

## Android Libraries (Gradle Dependencies)

- **AndroidX / Jetpack Compose / Material 3 / Browser / Biometric** — Apache-2.0 (https://source.android.com/)
- **Kotlin / kotlinx.coroutines / kotlinx.serialization** — Apache-2.0 (https://github.com/JetBrains/kotlin)
- **OkHttp** — Apache-2.0 (https://github.com/square/okhttp)
- **Shizuku API** — Apache-2.0 (https://github.com/RikkaApps/Shizuku-API)

## On-Demand Provider CLIs (Downloaded by User at Runtime)

When initiated by the user inside **Agents → Connections**, the app downloads each CLI directly from its official upstream distribution and verifies its SHA-512 checksum:

- **Google Antigravity CLI** — Official Google `android_arm64.json` manifest (`antigravity.google` / `storage.googleapis.com/antigravity-public/`)
- **OpenAI Codex CLI** — Official npm registry (`@openai/codex`)
- **Anthropic Claude Code CLI** — Official npm registry (`@anthropic-ai/claude-code-linux-arm64`)
- **OpenCode CLI** — Official npm registry (`opencode-linux-arm64`)

## And-Code runtime capability model

Adapted from yuga-hashimoto/and-code at 86e960a17a5870dc01606141df710ee47aa67210, RuntimeCapabilities.kt.

MIT License

Copyright (c) 2026 AndCode contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## KaTeX
The local math renderer uses KaTeX 0.19.5 from https://registry.npmjs.org/katex/-/katex-0.19.5.tgz.
The JS, WOFF2 fonts, CSS (WOFF2 only) and upstream MIT license are in android/app/src/main/assets/math.

## Optional local assistant downloads

The local assistant downloads the [llama.cpp b13810 ARM64 runtime](https://github.com/ggml-org/llama.cpp/releases/tag/b13810) and [Qwen2.5 0.5B Instruct Q4_K_M weights](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF) only when requested. Both are separate from the APK. The upstream projects provide the [llama.cpp MIT license](https://github.com/ggml-org/llama.cpp/blob/b13810/LICENSE) and the [Qwen license](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/blob/main/LICENSE). Refer to their distributions for additional notices.
