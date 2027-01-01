# Runtime inputs for full ARM64 builds

The public source package builds a debug APK without a provider account. Local terminals and CLI providers require additional binaries. Obtain them from a trusted, authorized distribution. The list below describes the inputs used for this build. The app does not bundle account credentials.

| Relative to android/app/src/main | Purpose |
| --- | --- |
| assets/ubuntu-arm64.tgz | Ubuntu ARM64 root filesystem for CLI tools |
| assets/termux-bootstrap-aarch64.zip | Termux bootstrap |
| jniLibs/arm64-v8a/libproot.so, libproot_loader.so, libtalloc.so, libandroid-shmem.so | PRoot and dependencies, all in the same ABI directory |
| jniLibs/arm64-v8a/libdevice_ctl.so, libtermux_sh.so, libxdg_open.so | Local helpers built from android/native_helpers |

**Google Antigravity CLI (`agy`) is NOT bundled in public release APKs.** Just like Codex, Claude Code, and OpenCode, users install or update Antigravity CLI on demand inside **Agents → Connections** directly from Google's official `android_arm64.json` manifest with SHA-512 verification. For private local offline builds only, you may optionally place `libagy.so` under `jniLibs/arm64-v8a/` and pass `-PincludeBundledAgy=true`.

Build the three helpers with an Android NDK toolchain on PATH using `bash android/native_helpers/build_native_helpers.sh`. Verify an exact runtime set with `sha256sum -c docs/runtime-sha256.txt` from the repository root. Compiler changes can change helper hashes. Verify provenance and review any differences before distributing a build.

The installer pins CLI archives in Packages.kt and checks SHA-512 and the reported executable version. OpenCode uses the [Linux ARM64 package](https://registry.npmjs.org/opencode-linux-arm64/1.19.6) and [OpenCode CLI](https://opencode.ai/docs/cli/). Authentication and model availability depend on each provider. Review redistribution terms before adding any runtime to a public release.

Debug uses a separate application ID. Keep release signing inputs in environment variables or the excluded android/signing.properties. AGY_KEYSTORE_FILE should be an absolute path. Also supply AGY_KEYSTORE_PASS, AGY_KEY_ALIAS and AGY_KEY_PASS. The default filename under android/app is antigravity-signing.jks. Without these inputs the release build is unsigned.

## Ubuntu execution and CLI lifetime

Gradle compiles `studio_guest.c` and `studio_pty.c` for the target ABI. The release profile also rebuilds `termux_sh`, `xdg_open` and `device_ctl`. The application still targets API 28.

The Ubuntu wrapper reads the runtime preference on each start. The native launcher requests a private mount namespace, preserves restrictive mount flags and drops to the app UID before probing and executing Ubuntu programs. The launcher reserves exit code 125 for preflight failures. A committed guest command cannot be replayed by the PRoot fallback. Installation and removal check the mount table and a lease held by the launcher.

The private `:cli` foreground service accepts commands over a Unix socket after both endpoints check their peer UID. It owns the child process group and a loopback network proxy. Each stream has a sequence-checked AES-GCM JSONL journal under the app's no-backup directory. Reopening the matching workspace, chat and turn replays the log into a fresh response placeholder. Android force-stop, loss of the service process and reboot interrupt work. Device or browser actions that need the UI still require the app to be available.
