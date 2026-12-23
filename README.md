# Mio

> 本地优先的全平台 AI Agent Harness —— **Rust 唯一无头真核 + 平台私有插头 + 三端全能力共集外壳**。

官方网站与安装包分发：<https://mio.minestars.cn>（[使用指南](https://mio.minestars.cn/guide) · [更新日志](https://mio.minestars.cn/changelog) · [隐私声明](https://mio.minestars.cn/privacy)）

---

## 核心特性

- **单一 Rust 无头真核，三种部署形态**：同一份全异步 Rust 核心（`core-rs/`，12 个公共 Crate + 3 个平台适配插头）可运行为独立无头服务（`mio-server-rs`，支持 `--web-dir` 同端口托管 Web UI）、桌面端 Tauri 2 Sidecar，以及 Android 主进程 JNI 直嵌动态库（16KB ELF 对齐 `libmio_ffi.so`）。
- **三端 UI 全能力共集与跨节点互联**：Android（Jetpack Compose）、Windows / macOS / Linux 桌面端（Tauri 2 + React 19 + TypeScript）与独立 Web 壳均按所连节点 `/api/v1/info` 上报的 `nodeCapabilities`（19 项）动态适配显隐；窗口/桌宠/流体云等外壳能力独立由 `shellCapabilities` 控制，互不混用。
- **完整工具与扩展生态**：
  - 25 组内置工具（96 件静态工具 + `web_search_api` 按配置服务动态注册）与 10 态生命周期卡片；
  - QuickJS 代码编排（`code_exec`）、Agent Plugins 1.0.0（QuickJS / Daemon）、28 种生命周期钩子（`.mio/hooks.json`）、统一 `SKILL.md` 与 MCP 运行时（4 种传输 + OAuth 2.1）。
- **本地优先存储、OS 沙箱与安全纵深**：
  - 三库本地 SQLite 黄金契约（`mio.db` / `knowledge.db` / `memory.db`，共 26 表 / 239 列）、`enc:v1:` AES-256-GCM 凭据加密、多节点按 `nodeId` 严格隔离与 ZIP v3 备份；
  - Windows AppContainer、Linux `bwrap` / Landlock、macOS Seatbelt、Android PRoot 容器与 `PLAN` / `GUARDED` / `FULL` 两步提权审批。
- **多协议多模态与实时可观测性**：支持 5 套 LLM 流式协议、162K 动态三层上下文漏斗、FTS5 + 精确流式余弦混合知识库检索、双层长期记忆、ComfyUI / 视频异步创作、6 ASR / 11 TTS 语音，以及 `FlowHub`（12 模块 × 7 阶段 × 34 端口）实时拓扑与 `mio-eval` 离线评测。

---

## 仓库结构

| 目录 | 职责说明 |
|---|---|
| `core-rs/crates/*` | Rust 唯一正式无头真核（12 公共 Crate，零 OS 业务分支，提供 `/api/v1/*` HTTP/SSE 与三库存储） |
| `core-rs/platforms/*` | 宿主机私有 Rust 插头（`android` / `desktop` / `windows`：OS 沙箱、CDP 浏览器、Win32 UIA、密钥链、JNI 桥） |
| `core/*` | Android 客户端薄契约与远程传输层（`model` / `domain` / `server-api` / `remote` 及硬件插头契约） |
| `platform/*` | Android 端宿主机能力插头（PRoot 容器、无障碍、内置浏览器、音频与 `libmio_ffi.so` JNI 桥） |
| `app/`、`client/`、`feature/` | Android Jetpack Compose 外壳（共 53 个 Gradle 模块，模块清单见 [settings.gradle.kts](settings.gradle.kts)） |
| `desktop/` | Windows / macOS / Linux 桌面与 Web 外壳（Tauri 2 + React 19 + TypeScript + Zustand，10 IPC / 12 Store / 23 门禁） |
| `website/` | 官方产品门户与 Cloudflare Workers / R2 / D1 安装包分发平台（`mio.minestars.cn`，详见 [website/README.md](website/README.md)） |
| `examples/plugins/` | 官方 Agent Plugins 1.0.0 样例插件（含 QuickJS E2E 回归验证） |
| `docs/` | 全仓唯一权威现态文档、机器契约与 ADR（受 `docGate` + `contractGate` 机械保护） |
| `tools/`、`.github/` | 文档/契约/卫生机械门禁、本地 Git `pre-commit` 卡口、代码生成脚本与 GitHub 协作/CI 配置 |

---

## 快速开始

### 1. 环境准备

- **通用工具**：Git、Python 3.11+（门禁依赖 `pip install ast-grep-py`）
- **Rust 真核**：Rust stable 工具链（`cargo` / `clippy`）；编 Android `.so` 需 Android NDK 与 `aarch64-linux-android` target
- **Android 端**：JDK 17+、Android SDK（本机路径写在未入库的 `local.properties`）
- **桌面端与官网**：Node.js 20+、`pnpm`（桌面原生壳需 Tauri 2 构建环境）

### 2. 启用本地物理门禁（首次克隆推荐）

```powershell
python tools/install_git_hooks.py
```

启用后，每次本地 `git commit` 将自动执行敏感文件拦截、行数硬门校验、`docGate` + `contractGate` + `hygieneGate`，并在改动对应目录时触发门禁自测与桌面 23 项架构门禁。

### 3. 各端本地运行与构建

```powershell
# 启动独立 Rust 无头服务（默认监听 127.0.0.1:8765，可加 --web-dir <dist> 同端口托管 Web UI）
cd core-rs
cargo run -p mio-server -- --host 127.0.0.1 --port 8765

# 桌面端前端开发 / 构建 / 全套校验
cd desktop
pnpm install
pnpm dev
pnpm check
pnpm build

# Android 编译与远程层单测
./gradlew :app:compileDebugKotlin :core:remote:test

# 官网与分发站本地预览与校验
cd website
pnpm install
pnpm dev
pnpm test
pnpm build
```

---

## 质量门禁与验证命令

本仓库坚持「机械门禁兜底、真相单源锁死」，改动对应域后需通过以下校验（云端 Pull Request 与 `main` 推送由 [.github/workflows/gates.yml](.github/workflows/gates.yml) 自动复验轻量门禁；正式发版由 [.github/workflows/release.yml](.github/workflows/release.yml) 双触发并行打包正式签名 Android APK + Windows 便携 ZIP 并同步至 `mio.minestars.cn`）：

| 校验范围 | 构建与测试 | 机械门禁 |
|---|---|---|
| **文档、契约与代码卫生** | `python tools/check_docs_and_contracts.py` · `python tools/test_gates.py` | `./gradlew docGate contractGate hygieneGate`（`pre-commit` & CI 自动运行） |
| **Rust 无头真核** | `cd core-rs; cargo test --workspace` | `cargo clippy --workspace --all-targets -- -D warnings` |
| **Android 外壳** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate` |
| **桌面端 / Web 外壳** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check`（23 项架构门禁 + 真 Sidecar 契约互测） |
| **官网与分发站** | `cd website; pnpm test; pnpm build` | `.\website\scripts\publish-release.ps1 -DryRun` |

---

## 权威文档导航

所有现态实现均以 `docs/` 为唯一真相源（`docs/plans/` 仅作临时草案区，禁止作为现态依据）：

- **全局架构总图**：[ARCHITECTURE.md](ARCHITECTURE.md)
- **权威文档总目录（46 篇）**：[docs/README.md](docs/README.md)
- **工具体系（25 组 / 96 静态 + 动态搜索）**：[docs/tools/README.md](docs/tools/README.md)
- **HTTP / SSE 接口与调用链（295 路径 / 344 端点）**：[docs/api/README.md](docs/api/README.md)
- **插件 SDK、钩子、技能与 MCP**：[docs/plugins/README.md](docs/plugins/README.md)
- **Rust 无头真核内部引擎**：[docs/core/README.md](docs/core/README.md)
- **Android / Desktop / Web 客户端架构**：[docs/clients/README.md](docs/clients/README.md)
- **协议与机器契约**：[docs/specs/api-and-protocol.md](docs/specs/api-and-protocol.md) · [docs/specs/contracts.json](docs/specs/contracts.json) · [docs/specs/agent-limits.md](docs/specs/agent-limits.md)
- **工程标准、防坑手册、构建运维与文档治理**：[标准开发手册](docs/guides/engineering-standards.md) · [踩坑防呆手册](docs/guides/pitfalls.md) · [构建与运维手册](docs/guides/ops-and-build.md) · [文档治理规约](docs/guides/docs-governance.md)
- **架构决策录与变更日志**：[docs/adr/README.md](docs/adr/README.md) · [CHANGELOG.md](CHANGELOG.md)
- **AI 协作与子领地规约**：[AGENTS.md](AGENTS.md) · [core-rs/AGENTS.md](core-rs/AGENTS.md) · [desktop/AGENTS.md](desktop/AGENTS.md)

---

## 安全与私有仓库声明

- **敏感文件红线**：`keystore/`、`website/.env.local`、`.env*`、`local.properties` 及签名私钥**严禁提交入库**（由 `.gitignore`、`pre-commit` 与 GitHub CI 三道拦截）。
- **许可说明**：本仓库为 **Mio 私有闭源项目**，保留所有权利（All Rights Reserved），未经授权禁止对外分发源码。
