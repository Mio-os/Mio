# Mio

> 本地优先的全平台个人 AI Agent —— 单一 Rust 核心驱动 Android、桌面端与 Web。

官方网站与下载：<https://mio.minestars.cn>（[使用指南](https://mio.minestars.cn/guide) · [更新日志](https://mio.minestars.cn/changelog) · [隐私声明](https://mio.minestars.cn/privacy)）

---

## 核心特性

- **单一 Rust 核心，三种部署形态**：同一套异步 Rust 引擎（`core-rs/`）既可作为独立无头服务运行（`mio-server-rs`，支持 `--web-dir` 同端口托管 Web UI），也可作为桌面端 Tauri 2 Sidecar，或编译为 16KB 页对齐的 `libmio_ffi.so` 内嵌进 Android 主进程。
- **三端业务共集与跨节点连接**：Android（Jetpack Compose）、Windows / macOS / Linux 桌面端（Tauri 2 + React 19）与独立 Web 壳共享同一套业务功能，按当前所连节点 `/api/v1/info` 返回的 `nodeCapabilities` 自动适配可用模块；窗口、桌宠、流体云等宿主特性由本机 `shellCapabilities` 独立控制。
- **工具系统与开放扩展**：内置文件/终端、子代理、代码编排（`code_exec`）、浏览器自动化、设备操控、联网检索、知识库、长期记忆与多模态创作工具；支持 Agent Plugins 1.0.0（QuickJS / Daemon）、工作区生命周期钩子（`.mio/hooks.json`）、标准 `SKILL.md` 技能包与 MCP（含 OAuth 2.1 与 MCP Apps）。
- **本地存储与系统级沙箱**：会话、知识库与记忆保存在本地 SQLite（`mio.db` / `knowledge.db` / `memory.db`），API 密钥采用 `enc:v1:` AES-256-GCM 加密，多节点数据按 `nodeId` 物理隔离并支持 ZIP v3 备份；工具命令按平台运行在 Windows AppContainer、Linux `bwrap`/Landlock、macOS Seatbelt 或 Android PRoot 容器中，配合 `PLAN` / `GUARDED` / `FULL` 权限审批。
- **多协议模型接入与可观测性**：原生适配 OpenAI Chat / Responses、Claude、Gemini / Interactions 流式协议与三层上下文压缩漏斗；内置 `FlowHub` 实时执行拓扑、网络抓包环与 `mio-eval` 离线评测工具。

---

## 仓库目录

| 目录 | 说明 |
|---|---|
| `core-rs/crates/*` | Rust 公共核心（HTTP/SSE 接口、Agent 循环、LLM 协议、工具调度、插件/MCP 与三库存储） |
| `core-rs/platforms/*` | Rust 平台适配层（`android` / `desktop` / `windows`：OS 沙箱、CDP 浏览器、Win32 UIA、密钥链、JNI） |
| `core/*` | Android 客户端模型、领域接口与远程传输层（`model` / `domain` / `server-api` / `remote` / `workenv`） |
| `platform/*` | Android 原生能力实现（PRoot 容器、无障碍、内置 WebView 浏览器、音频与 `libmio_ffi.so` 桥接） |
| `app/`、`client/`、`feature/` | Android Jetpack Compose 客户端（模块清单见 [settings.gradle.kts](settings.gradle.kts)） |
| `desktop/` | Tauri 2 + React 19 + TypeScript 桌面与 Web 客户端 |
| `website/` | 官网与 Cloudflare Workers / R2 / D1 安装包分发站（详见 [website/README.md](website/README.md)） |
| `examples/plugins/` | Agent Plugins 1.0.0 示例插件（含并行评审、QQ 机器人、Telegram 机器人） |
| `.agents/skills/` | 仓库专属 AI 开发技能库（UI、协议契约、工具开发、Bug 闭环、构建发布） |
| `docs/`、`tools/` | 现态架构与接口文档、机器契约（`docs/specs/contracts.json`）及静态门禁脚本 |

---

## 快速上手

### 1. 环境依赖

- **基础工具**：Git、Python 3.11+（静态门禁需 `pip install ast-grep-py`）
- **Rust**：Rust stable 工具链（编译 Android `.so` 另需 Android NDK 与 `aarch64-linux-android` target）
- **Android**：JDK 17+、Android SDK（本机路径写入未入库的 `local.properties`）
- **桌面端与官网**：Node.js 20+、`pnpm`（桌面原生壳需 Tauri 2 依赖）

### 2. 安装本地 Git 钩子（首次克隆执行一次）

```powershell
python tools/install_git_hooks.py
```

安装后，`git commit` 会自动拦截敏感文件、检查暂存文件行数上限，并运行文档、跨端契约及代码卫生门禁。

### 3. 本地运行与构建

```powershell
# 启动独立 Rust 后端（默认 127.0.0.1:8765，可加 --web-dir <dist> 托管 Web UI）
cd core-rs
cargo run -p mio-server -- --host 127.0.0.1 --port 8765

# 桌面端开发与检查
cd desktop
pnpm install
pnpm dev
pnpm check

# Android 编译与远程层测试
./gradlew :app:compileDebugKotlin :core:remote:test

# 官网本地预览与测试
cd website
pnpm install
pnpm dev
pnpm.cmd test
```

---

## 常用验证命令

| 范围 | 测试与构建 | 静态与架构门禁 |
|---|---|---|
| **文档、契约与代码卫生** | `python tools/check_docs_and_contracts.py` | `python tools/test_gates.py` |
| **Rust 核心** | `cd core-rs; cargo test --workspace` | `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings` |
| **Android** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate` |
| **桌面端 / Web** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check` |
| **官网与分发站** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1 -DryRun` |

---

## 文档导航

- **AI 开发工作流与任务路由**：[AGENTS.md](AGENTS.md)
- **全局架构概览**：[ARCHITECTURE.md](ARCHITECTURE.md)
- **全局视觉与交互设计规范**：[DESIGN.md](DESIGN.md)
- **文档总目录**：[docs/README.md](docs/README.md)
  - 工具系统：[docs/tools/README.md](docs/tools/README.md)
  - HTTP/SSE 接口：[docs/api/README.md](docs/api/README.md)
  - 插件、钩子、技能与 MCP：[docs/plugins/README.md](docs/plugins/README.md)
  - Rust 核心子系统：[docs/core/README.md](docs/core/README.md)
  - Android / Desktop / Web 客户端：[docs/clients/README.md](docs/clients/README.md)
  - 机器契约与限值：[docs/specs/api-and-protocol.md](docs/specs/api-and-protocol.md) · [docs/specs/contracts.json](docs/specs/contracts.json)
  - 工程开发指南：[标准开发手册](docs/guides/engineering-standards.md) · [UI 规范](docs/guides/ui-rules.md) · [踩坑手册](docs/guides/pitfalls.md) · [构建与运维](docs/guides/ops-and-build.md)
  - 架构决策录与更新日志：[docs/adr/README.md](docs/adr/README.md) · [CHANGELOG.md](CHANGELOG.md)

---

## 安全与许可说明

- `keystore/`、`website/.env.local`、`.env*`、`local.properties` 及各类签名密钥严禁提交入库。
- 本仓库为 **Mio 私有闭源项目**（All Rights Reserved），未经授权禁止对外分发源码。
