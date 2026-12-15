# RT-Shell AI Workbench

An Android **Jetpack Compose** AI & Shell developer workbench combining multi-provider LLM routing, encrypted key storage, a local OpenAI-compatible HTTP proxy, a floating console overlay, a Shell script manager, and a standard UI observation/automation engine.

一款基于 **Android Jetpack Compose** 的移动端 AI 与 Shell 开发调试工作台，集成多模型路由、Keystore 密钥加密、本地 OpenAI 兼容代理、悬浮控制台、脚本管理器与标准 UI 观察/自动化引擎。

## Features / 核心功能

- **Multi-Provider AI Router / 多模型统一路由** (`UnifiedAiRouter`, `OpenAiAdapter`, `AnthropicAdapter`, `LocalModelEngine`): Supports OpenAI, Anthropic, DeepSeek, custom relays, Ollama, and `llama-server`, with multi-key failover and connection/model-list testing.
- **Encrypted Key Storage / 密钥安全存储** (`KeyCipher`, `ConfigRepository`): Uses Android Keystore AES-GCM encryption for API keys and masks secrets in logs and exports.
- **Local OpenAI-Compatible Proxy / 本地 OpenAI 代理** (`LocalProxyServer`): Runs on `127.0.0.1:18080` so local Shell scripts and CLI tools can call `POST /v1/chat/completions` without exposing raw API keys.
- **Shell Terminal & Script Manager / 终端与脚本管理** (`ShellExecutor`, `ScriptManager`, `AiScriptAgent`): Supports `sh` and `su` modes, `# @title` / `# @desc` / `# @param` metadata parsing, in-app script editing, and an AI script agent.
- **Floating Console Overlay / 悬浮控制台** (`FloatingConsoleService`): Quick-access floating capsule for pausing/resuming tasks, running scripts, and sending terminal logs to AI.
- **Standard UI Observation & Control / 标准 UI 观察与操控** (`ScreenControlEngine`): Uses standard Android `screencap`, `uiautomator dump`, and `input` commands with `AUTO_RUN`, `STEP_CONFIRM`, and `OBSERVE_ONLY` modes.
- **Workspace File Manager / 工作区文件管理** (`WorkspaceFileManager`): Browse, edit, create, delete, and `chmod` files inside the app workspace.

## Built-in Scripts / 内置通用脚本 (`app/src/main/assets/scripts/`)

- `01_env_check.sh` — Check Root/SELinux/architecture/disk space & local AI proxy health.
- `02_ai_ask.sh` — Query the active AI model via `127.0.0.1:18080`.
- `03_game_logcat_audit.sh` — Collect Error/ANR/Fatal logcat lines for a target package and summarize with AI.
- `04_perf_monitor.sh` — Sample CPU, RSS memory, thermal zone, and `dumpsys meminfo`.
- `05_apk_security_audit.sh` — Defensive audit of `debuggable`, `allowBackup`, exported components, and signing info.
- `06_custom_tool_slot.sh` — Clean template for custom diagnostic/automation scripts.

## Build & Test / 构建与测试

Requirements: JDK 17+, Android SDK (`compileSdk 35`, `minSdk 26`).

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug
```

On Windows PowerShell (with `ANDROID_HOME` set, e.g. `C:\android-sdk`):

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

## License

[MIT](LICENSE)
