# Mio

> **触吾之所触，及吾之所及** —— 本地优先的全设备个人 AI Agent 运行时与客户端系统。

官方网站与下载：<https://mio.minestars.cn>（[使用指南](https://mio.minestars.cn/guide) · [更新日志](https://mio.minestars.cn/changelog) · [隐私声明](https://mio.minestars.cn/privacy)）

---

## 核心特性

- **单一 Rust 无头运行时，多形态部署**：同一套异步 Rust 核心（`core-rs/`）支持以独立无头服务（`mio-server-rs`，可通过 `--web-dir` 托管 Web 客户端）、Tauri 2 桌面端 Sidecar 及 Android 主进程 JNI 动态库（16KB 页对齐 `libmio_ffi.so`）三种形态运行。
- **全宿主能力触达与授权解耦**：运行时与平台适配层完整对接用户在设备上的真实可操作面（本地文件系统、原生终端、受控浏览器、桌面与移动端 UI 自动化、Linux 容器环境及跨设备节点协同）；访问授权通过独立的权限级别（`PLAN` / `GUARDED` / `FULL`）、工作区信任校验与节点鉴权管理，不在功能层人为限制能力边界。
- **模块化契约与三端业务共集**：Android（Jetpack Compose）、桌面端（Windows / macOS / Linux，Tauri 2 + React 19）与独立 Web 客户端通过统一的 `/api/v1/*` HTTP/SSE 契约对接任意节点，按目标节点 `/api/v1/info` 上报的 `nodeCapabilities` 动态呈现业务功能；窗口、托盘、桌宠与流体云等宿主特性独立由 `shellCapabilities` 控制。
- **工具体系与开放扩展协议**：内置工作区文件与终端、子代理编排、代码执行沙盒（`code_exec`）、浏览器与设备控制、联网检索、知识库检索、长期记忆与多模态生成工具；支持 Agent Plugins 1.0.0（QuickJS / Daemon）、工作区生命周期钩子（`.mio/hooks.json`）、`SKILL.md` 技能规范与 MCP（含 OAuth 2.1 与 MCP Apps）。
- **本地存储、系统沙箱与可观测性**：核心数据保存在本地 SQLite（`mio.db` / `knowledge.db` / `memory.db`），凭据采用 `enc:v1:` AES-256-GCM 加密，多节点状态按 `nodeId` 物理隔离并支持 ZIP v3 备份；按操作系统接入 AppContainer、`bwrap`/Landlock、Seatbelt 或 PRoot 隔离环境；内置 OpenAI / Claude / Gemini 多协议流式适配、三层动态上下文压缩、`FlowHub` 实时执行遥测与 `mio-eval` 离线评测工具。

---

## 仓库目录结构

| 目录 | 说明 |
|---|---|
| `core-rs/crates/*` | Rust 平台无关核心（HTTP/SSE 接口、Agent 循环、LLM 协议、工具调度、插件/MCP 与 SQLite 存储） |
| `core-rs/platforms/*` | Rust 平台能力适配层（`android` / `desktop` / `windows`：OS 沙箱、CDP 浏览器、Win32 UIA、密钥链、JNI） |
| `core/*` | Android 客户端数据模型、领域接口与远程通信层（`model` / `domain` / `server-api` / `remote` / `workenv`） |
| `platform/*` | Android 宿主能力适配模块（PRoot 容器、无障碍服务、WebView 浏览器桥、音频与 `libmio_ffi.so` 绑定） |
| `app/`、`client/`、`feature/` | Android Jetpack Compose 客户端（模块清单见 [settings.gradle.kts](settings.gradle.kts)） |
| `desktop/` | Tauri 2 + React 19 + TypeScript 桌面与 Web 客户端 |
| `website/` | 产品官网与 Cloudflare Workers / R2 / D1 安装包分发服务（详见 [website/README.md](website/README.md)） |
| `examples/plugins/` | Agent Plugins 1.0.0 官方示例插件（并行评审、QQ 机器人、Telegram 机器人） |
| `.agents/skills/` | 仓库工程技能库（功能研发流程、客户端 UI、跨端契约、工具开发、缺陷闭环、构建发布） |
| `docs/`、`tools/` | 权威架构与接口文档、机器契约（`docs/specs/contracts.json`）及自动化门禁脚本 |

---

## 快速开始

### 1. 环境依赖

- **通用依赖**：Git、Python 3.11+（静态门禁需安装 `pip install ast-grep-py`）
- **Rust**：Rust stable 工具链（编译 Android 动态库另需 Android NDK 与 `aarch64-linux-android` target）
- **Android**：JDK 17+、Android SDK（本机路径写入未入库的 `local.properties`）
- **Desktop 与官网**：Node.js 20+、`pnpm`（桌面原生壳需配置 Tauri 2 构建依赖）

### 2. 配置本地 Git 钩子（首次克隆执行）

```powershell
python tools/install_git_hooks.py
```

启用后，本地 `git commit` 将自动校验敏感路径、暂存文件行数上限、文档索引与断链、跨端协议契约及代码卫生规则。

### 3. 本地开发与构建

```powershell
# 启动独立 Rust 核心服务（默认 127.0.0.1:8765，可选 --web-dir <dist> 同端口托管 Web 客户端）
cd core-rs
cargo run -p mio-server -- --host 127.0.0.1 --port 8765

# 桌面端本地开发与门禁检查
cd desktop
pnpm install
pnpm dev
pnpm check

# Android 编译与远程通信层测试
./gradlew :app:compileDebugKotlin :core:remote:test

# 官网本地预览与测试
cd website
pnpm install
pnpm dev
pnpm.cmd test
```

---

## 验证命令

| 范围 | 构建与测试 | 静态检查与架构门禁 |
|---|---|---|
| **文档、契约与门禁脚本** | `python tools/check_docs_and_contracts.py` | `python tools/test_gates.py` · `python tools/test_doc_gate.py` |
| **Rust 核心** | `cd core-rs; cargo test --workspace` | `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings` |
| **Android** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate` |
| **Desktop / Web** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check` |
| **官网与分发站** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1 -DryRun` |

---

## 文档索引

- **研发工作流与任务路由**：[AGENTS.md](AGENTS.md)
- **系统架构总览**：[ARCHITECTURE.md](ARCHITECTURE.md)
- **全局视觉与交互设计规范**：[DESIGN.md](DESIGN.md)
- **权威现态文档目录**：[docs/README.md](docs/README.md)
  - 工具系统：[docs/tools/README.md](docs/tools/README.md)
  - HTTP/SSE 接口：[docs/api/README.md](docs/api/README.md)
  - 插件、钩子、技能与 MCP：[docs/plugins/README.md](docs/plugins/README.md)
  - Rust 核心子系统：[docs/core/README.md](docs/core/README.md)
  - Android / Desktop / Web 客户端：[docs/clients/README.md](docs/clients/README.md)
  - 机器契约与运行限值：[docs/specs/api-and-protocol.md](docs/specs/api-and-protocol.md) · [docs/specs/contracts.json](docs/specs/contracts.json)
  - 工程规范与运维指南：[开发与测试标准](docs/guides/engineering-standards.md) · [UI 开发规范](docs/guides/ui-rules.md) · [常见踩坑速查](docs/guides/pitfalls.md) · [构建与运维](docs/guides/ops-and-build.md)
  - 架构决策录与更新日志：[docs/adr/README.md](docs/adr/README.md) · [CHANGELOG.md](CHANGELOG.md)

---

## 安全与版权声明

- `keystore/`、`website/.env.local`、`.env*`、`local.properties` 及签名私钥禁止提交入库。
- 本仓库为 **Mio 私有闭源项目**（All Rights Reserved），未经授权禁止对外分发源码。
