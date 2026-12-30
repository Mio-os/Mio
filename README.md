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

如需同端口直接托管 Web 客户端，可附加 `--web-dir <desktop/dist>` 参数；更多启动参数与 `MIO_*` 环境变量见 [构建与运维手册](docs/guides/ops-and-build.md)。

---

## 从源码构建

### 环境要求

- **Rust 核心**：Rust stable 工具链
- **桌面端 / Web**：Node.js 20+、`pnpm`（原生桌面打包需配置 Tauri 2 构建依赖）
- **Android 客户端**：JDK 17+、Android SDK（重编内置 Rust 动态库另需 Android NDK）
- **贡献校验（可选）**：Python 3.11+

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

参与开发前建议在仓库根目录运行 `python tools/install_git_hooks.py` 安装本地提交检查。完整的测试、静态门禁、打包签名与发版流程见 [docs/guides/ops-and-build.md](docs/guides/ops-and-build.md)。

---

## 项目结构

| 目录 | 说明 |
|---|---|
| `core/` | Rust 无头核心运行时（`crates/*`）与各平台适配层（`platforms/*`） |
| `desktop/` | Tauri 2 + React 19 + TypeScript 桌面端与独立 Web 客户端 |
| `android/` | 独立 Android Jetpack Compose Gradle 工程（`app/` · `api/` · `client/` · `feature/` · `platform/`，模块清单见 [android/settings.gradle.kts](android/settings.gradle.kts)） |
| `examples/plugins/` | Agent Plugins 官方示例（并行评审、QQ / Telegram 机器人等） |
| `website/` | 产品官网与安装包分发服务（详见 [website/README.md](website/README.md)） |
| `docs/` · `tools/` | 架构文档、ADR 决策记录、跨端机器契约与自动化校验脚本 |

---

## 相关文档

- **开发总纲与评审宪章**：[AGENTS.md](AGENTS.md) · [REVIEW.md](REVIEW.md)
- **系统架构与四端源码地图**：[ARCHITECTURE.md](ARCHITECTURE.md) · [core/README.md](core/README.md) · [android/README.md](android/README.md) · [desktop/README.md](desktop/README.md) · [website/README.md](website/README.md)
- **七册专题工程手册**：[构建与运维](docs/guides/ops-and-build.md) · [协议鉴权与排障](docs/guides/protocol-and-auth.md) · [沙箱与零信任安全](docs/guides/sandbox-and-security.md) · [插件钩子与技能](docs/guides/plugins-hooks-and-skills.md) · [色彩引擎与风格包](docs/guides/design-system-and-stylepacks.md) · [Agent 循环与记忆](docs/guides/agent-harness-and-memory.md) · [测试基准与评测](docs/guides/testing-benchmarks-and-evals.md)
- **架构决策记录（ADR）**：[docs/adr/README.md](docs/adr/README.md)

---

## 开源状态与版权

本项目当前处于私有闭源开发阶段，计划在成熟后正式开源。在正式发布开源许可证前，保留所有权利（All Rights Reserved），未经授权禁止对外分发源码。
