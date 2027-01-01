<p align="center">
  <img src="../assets/model-studio-logo.png" alt="Model Studio Logo" width="128" />
</p>

# Android 版 Model Studio

**7.0.0-dev.14** · [English](../README.md) · [Türkçe](README.tr.md) · **简体中文** · [更新日志](../CHANGELOG.md)

<p align="center">
  <img src="screenshots/hero-showcase.png" alt="Model Studio Android ARM64 展示图" width="100%" />
</p>

Model Studio 是一款直接运行在 **ARM64 Android** 设备上的多智能体移动编程 IDE，基于 **Jetpack Compose + Material 3**，无需外接桌面桥接服务或单独安装 Termux。它将 **OpenAI Codex**、**Anthropic Claude**、**Google Antigravity**、**OpenCode** 与 **协同团队（Multi-Agent Team）** 统一在同一个原生工作区内。可在欢迎页或设置中切换简体中文、英文和土耳其文。

## 继续长时间任务

输入框旁的上下文计数器在第一条消息前即可见。应用上限为 512,000 个词元。若服务商报告的容量更小，则使用较低值。接近上限时，应用会在下一轮开始前调用模型生成摘要，也可以使用 `/compact` 手动触发。长对话可能需要多次调用并消耗额度。

在**设置 → 环境**中选择 Ubuntu 运行环境。获得 root 授权后，自动模式优先尝试 Chroot，准备失败则回退到 PRoot。CLI 任务在独立前台服务中运行。界面进程重启后，打开同一对话即可重新连接加密事件日志。强行停止应用或重启设备可能导致任务结束。

## 界面预览

<table>
  <tr>
    <td width="50%" align="center">
      <img src="screenshots/chat-split-browser.png" alt="AI 对话与分屏浏览器预览" /><br/>
      <sub><strong>AI 对话与分屏浏览器（<code>browser-ctl</code>）</strong><br/>实时工具调用、文件快捷卡片与内置本地 Web 预览同屏联动。</sub>
    </td>
    <td width="50%" align="center">
      <img src="screenshots/provider-effort-picker.png" alt="统一的模型与推理强度选择器" /><br/>
      <sub><strong>统一的模型与推理强度选择器</strong><br/>一键切换 Codex、Claude、Antigravity、OpenCode 与团队模式并展开推理强度档位。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="screenshots/agent-office.png" alt="实时智能体办公室" /><br/>
      <sub><strong>实时智能体办公室（Agent Office）</strong><br/>可视化追踪主智能体与多智能体协同子任务的实时状态。</sub>
    </td>
    <td width="50%" align="center">
      <img src="screenshots/provider-connections.png" alt="提供商连接面板与按需 CLI 安装器" /><br/>
      <sub><strong>提供商面板与按需 CLI 安装器</strong><br/>从官方渠道校验安装各引擎 CLI、管理登录、配额与交互式终端。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="screenshots/code-editor.png" alt="项目文件与内置代码编辑器" /><br/>
      <sub><strong>工作区、文件管理与代码编辑器</strong><br/>多项目标签页、带行号的代码视图以及一键调用智能体编辑。</sub>
    </td>
    <td width="50%" align="center">
      <img src="screenshots/device-control-hub.png" alt="权限与设备控制中心" /><br/>
      <sub><strong>权限、PC ADB 与设备控制（<code>device-ctl</code>）</strong><br/>统一管理 Root / Shizuku / PC ADB 授权、截屏、UI 树与系统命令。</sub>
    </td>
  </tr>
</table>

## 核心特性

- **统一多智能体工作区：** 通过顶部切换栏或 `/codex`、`/claude`、`/agy`、`/opencode`、`/team` 快速切换，启动无需强制登录。
- **统一的模型与推理强度选择器：** Antigravity、Codex、Claude 和 OpenCode 共用可扩展模型卡片（`Auto` / `None` / `Minimal` / `Low` / `Medium` / `High` / `XHigh` / `Max`）、图像支持标记、5 小时/每周配额视图与一键设为默认智能体。
- **协同团队与实时智能体办公室：** 主智能体与内部子智能体协作执行任务、管理依赖与共享笔记、提供行级差异合并与撤销，并支持付费 API 预算上限；从普通对话切换到团队模式时会自动开启新的团队会话，保留原普通对话不受影响。
- **消息时间戳与侧边提问（`/btw`，Beta）：** 在用户和助手消息下显示本地发送时间（`HH:mm`），并提供独立的 `/btw` *（Beta）* 侧边提问浮窗，在不打断主对话的前提下快速追问。
- **内置分屏浏览器（`browser-ctl`）与设备控制（`device-ctl`）：** 本地 CLI 与团队会话在权限允许时可直接通过 `browser-ctl` 操控内置 WebView，或在 Root / Shizuku 授权下通过 `device-ctl` 截屏、读取 UI 树及执行设备自动化操作。
- **Sora 编辑器、TextMate、LSP 与完整 Git：** 内置 12 种离线 TextMate 语法、4 套主题（含 Tokyo Night 与 Dracula）、最多 12 个多标签页与缩放记忆、跨文件 LSP 跳转、完整 Git 操作（暂存/撤销/提交/推送/拉取/分支/储藏/日志与代理前检查点）。
- **加密存储、生物识别与隐私保护：** `conversations.db` 采用 Android Keystore AES-256-GCM 静态加密，`device-ctl` 支持生物识别/设备凭据确认与安全审计日志，内置浏览器拦截密码字段与敏感 Cookie 读取。
- **定时自动化（`/schedule`，Beta）与跨端会话交接：** 支持 5 字段 Cron 与一次性定时任务（`/schedule`，*Beta* — 支持手动及由智能体绑定当前会话创建自动化）、手机 ↔ PC/VPS 间带 SHA-256 校验的会话交接（`/handoff`）及插件清单校验。
- **内置 Linux 环境：** 应用私有的 Termux Bionic 与 Ubuntu 24.04.5 ARM64（PRoot）、SHA-512 校验的 CLI 安装器、16 KB 对齐原生 PTY/辅助库、MCP 管理、语音输入与官方 Antigravity Remote Control。

## 首次使用与安全提示

首次启动时，请选择受限访问、均衡或广泛访问，确认后生效。使用 `/opencode` 切换聊天，使用 `/opencode-cli` 打开终端，使用 `/changelog` 查看已安装版本历史。

**请仅打开可信项目。** 广泛访问模式下，Codex 在 PRoot 内有完全访问权限，Claude 跳过权限确认，Antigravity 自动接受编辑和工具请求并可访问网络与项目外的文件，OpenCode 使用 `build --auto`，新团队会话默认开启自动任务分配。无论任务分配模式如何，有写入权限的团队代理会自动保存项目中无冲突的修改。可在聊天中查看冲突，并在聊天或任务面板中撤销上次保存。Android 权限、付费 API 预算和远程访问单独管理。原有设置会保留，可在“设置 → 工作模式”中调整。详情请参阅 [SECURITY.md](../SECURITY.md)。

电脑 ADB 授权为可选项。请在可信电脑上安装 Android Platform Tools，核对设备身份后再执行界面上的两条命令（授予 `WRITE_SECURE_SETTINGS` 和 `DUMP`）。完整屏幕控制还需要 **Root** 或 **Shizuku**。

## 构建

安装 JDK 17、Android SDK 36 和 Build Tools 36.0.0，配置 `ANDROID_HOME` 后在项目根目录执行以下命令：

```sh
cd android
sh gradlew :app:testDebugUnitTest :app:assembleDebug
```

源码包不含第三方运行环境、签名密钥或本地数据。使用本地命令行前请参阅[运行环境清单](RUNTIMES.md)与 [runtime-sha256.txt](runtime-sha256.txt)。没有 Ubuntu 压缩包时将跳过对应的解压测试。发布版本需要自行配置签名，切勿将密钥或密码提交到仓库。

---

by Sencer Yalçıner
