# Mio

> **触吾之所触，及吾之所及** —— 本地优先、全设备协同的个人 AI Agent 运行时与客户端系统。

[官方网站与下载](https://mio.minestars.cn) · [使用指南](https://mio.minestars.cn/guide) · [更新日志](https://mio.minestars.cn/changelog) · [隐私声明](https://mio.minestars.cn/privacy)

---

## 核心特性

- **单一 Rust 核心，全端形态统一**：同一套异步 Rust 无头运行时同时驱动独立服务端（可同端口托管 Web UI）、桌面端（Tauri 2 + React 19）与 Android 客户端（Jetpack Compose），通过统一的 `/api/v1/*` 协议对接任意本地或远程节点。
- **全设备真实能力与独立授权**：完整接入本地文件系统、原生终端、受控浏览器、桌面与移动端 UI 自动化、Linux 容器环境及跨设备节点协同；通过独立权限级别与工作区信任机制管理边界，而非阉割能力。
- **本地优先与系统级沙箱**：对话、知识库与记忆全部保存在本地 SQLite，敏感凭据加密落盘，多节点状态物理隔离并支持完整备份；命令执行按平台接入 AppContainer、Bubblewrap/Landlock、Seatbelt 或 PRoot 隔离环境。
- **开放工具与扩展生态**：内置文件、终端、代码执行、子代理编排、联网检索、知识库与长期记忆等能力；原生支持 Agent Plugins（QuickJS / Daemon）、工作区生命周期钩子、`SKILL.md` 技能规范与 MCP（含 OAuth 2.1 与 MCP Apps）。
- **多模型协议适配**：原生流式支持 OpenAI、Claude、Gemini 等主流协议与自定义提供商，配合动态上下文压缩处理长会话与复杂任务。

---

## 安装与使用

### 下载客户端

前往 [mio.minestars.cn](https://mio.minestars.cn) 获取最新预编译版本（当前提供 **Windows 便携版** 与 **Android APK**，桌面端源码亦支持 macOS / Linux 构建）。

### 自托管无头服务端

```bash
cd core
cargo run --release -p mio-server -- --host 127.0.0.1 --port 8765
```

如需同端口直接托管 Web 客户端，可附加 `--web-dir <desktop/dist>` 参数。

---

## 从源码构建

### 环境要求

- **Rust 核心**：Rust stable 工具链
- **桌面端 / Web**：Node.js 20+、`pnpm`（原生桌面打包需配置 Tauri 2 构建依赖）
- **Android 客户端**：JDK 17+、Android SDK（重编内置 Rust 动态库另需 Android NDK）

### 本地开发

```bash
# 启动本地 Rust 后端（默认 127.0.0.1:8765）
cd core
cargo run -p mio-server -- --host 127.0.0.1 --port 8765

# 启动桌面 / Web 前端开发服务
cd desktop
pnpm install
pnpm dev

# 编译 Android 客户端
cd android
./gradlew :app:compileDebugKotlin
```

---

## 项目结构

| 目录 | 说明 |
|---|---|
| `core/` | Rust 无头核心运行时（`crates/*`）与各平台适配层（`platforms/*`） |
| `desktop/` | Tauri 2 + React 19 + TypeScript 桌面端与独立 Web 客户端 |
| `android/` | 独立 Android Jetpack Compose Gradle 工程（`app/` · `api/` · `client/` · `feature/` · `platform/`，模块清单见 [android/settings.gradle.kts](android/settings.gradle.kts)） |
| `examples/plugins/` | Agent Plugins 官方示例（并行评审、QQ / Telegram 机器人等） |

---

## 开源协议与版权

本项目遵循 [GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE) 开源，完整版权与上游署名信息见 [NOTICE](NOTICE)。

- **社区自由使用与开发**：欢迎个人与社区自由使用、修改、二次开发和提交 PR，请保留上游项目（`Mio-os/Mio`）的版权与署名声明。
- **修改与网络服务回馈**：若你分发修改后的版本，或基于修改后的版本向他人提供网络/云端服务，须同样依据 AGPL-3.0 开放对应源代码。
- **插件与外部集成**：通过 `/api/v1/*`、MCP 协议或独立进程接口与 Mio 通信的第三方独立插件与外部工具，可自由选择其自身许可证。
- **商业授权**：如需非 AGPL-3.0 条款的商业授权，请联系项目维护者。
