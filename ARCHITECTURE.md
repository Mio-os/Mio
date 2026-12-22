# Mio Architecture Overview

> 单页全局架构地图。权威细节按模块分域沉淀于 [docs/tools/](docs/tools/README.md)、[docs/api/](docs/api/README.md)、[docs/plugins/](docs/plugins/README.md)、[docs/core/](docs/core/README.md)、[docs/clients/](docs/clients/README.md)、[docs/specs/](docs/specs/api-and-protocol.md) 与 [docs/adr/](docs/adr/README.md)。模块唯一清单见 [settings.gradle.kts](settings.gradle.kts) 与 [core-rs/Cargo.toml](core-rs/Cargo.toml)。

## 1. 核心架构模式

Mio 是全平台 Agent Harness，采用 **Rust 单核无头真核 + 平台私有插头 + 三端全能力共集外壳**（原 JVM 先锋后端核及 `:server` 已物理退役）：

```mermaid
flowchart LR
    subgraph Shells["多端全能力共集外壳（按 nodeCapabilities 自适应）"]
        Android["Android Shell (:app + feature/* + client/* + core:remote)"]
        Desktop["Desktop / Web Shell (desktop/ Tauri 2 + React)"]
    end

    subgraph Protocol["单一协议契约（docs/specs/contracts.json）"]
        API["/api/v1/* HTTP + 单连接 SSE Delta + Bearer/Cookie"]
    end

    subgraph Kernel["唯一无头真核（公共逻辑零平台分支）"]
        Rust["Rust 正式真核 (core-rs/crates/*)"]
    end

    subgraph Plugs["平台私有插头（启动注入）"]
        PAndroid["Android: libmio_ffi.so 9 域 JNI 桥/PRoot/无障碍/WebView"]
        PDesktop["Desktop: CDP 浏览器/AppContainer/Landlock/Seatbelt/Win32 UIA"]
    end

    subgraph Storage["统一 SQLite 基线 + 本地文件"]
        DBShared["核心 3 库: mio.db · knowledge.db · memory.db"]
    end

    Android --> API
    Desktop --> API
    API --> Rust
    Rust --> Plugs
    Rust --> DBShared
```

### 关键不变量

1. **UI 共集原则**：任一客户端外壳均可连接任一平台节点（Android / Windows / macOS / Linux 云端），按该节点 `/api/v1/info` 上报的 `nodeCapabilities` 动态展示业务能力；外壳本机能力归 `shellCapabilities`，二者绝不混用。详见 [ADR-0002](docs/adr/0002-union-ui-and-dual-capability-tables.md)。
2. **Rust 单核与协议统一**：Rust `mio-server-rs`（独立服务 / Tauri Sidecar / Android 主进程 `libmio_ffi.so` 直嵌并支持同进程热开关局域网）作为全平台唯一后端真核，严格遵守 `/api/v1/*` 协议、`enc:v1:` AES-256-GCM 密文格式与 `mio.db` / `knowledge.db` / `memory.db` 3 库（26 表 / 239 列）SQLite 黄金契约（详见 [storage-and-multi-node.md](docs/core/storage-and-multi-node.md) 与 [ADR-0007](docs/adr/0007-rust-single-core-retirement-of-jvm.md)）。
3. **逻辑三层 × 三层 Copy-on-Create 配置**：组织维度为 `全局 → 工作区 (Workspace) → 会话 (Session)`，配置维度为 `全局默认 GLOBAL → 工作区默认 WORKSPACE → 建会话拷贝物化 27 键 SESSION 副本`（复用 `agent_config (scope, owner_id)` 零 schema 变更，此后改全局或工作区默认绝不反向污染历史会话；Class B 运行时依赖实时回查）。工作区（项目目录）与工作环境（独立容器工具链）严格解耦。详见 [docs/core/workspace-and-workenv.md](docs/core/workspace-and-workenv.md) 与 [docs/api/README.md](docs/api/README.md)。

## 2. 依赖方向红线（机械门禁保护）

- **Android / Kotlin 客户端层**（`./gradlew architectureBoundaryGate`）：
  - `core:model` 零内部依赖；`core:domain` 仅依赖 `core:model` 并暴露统一门面 `MioApi`；`core:remote` 经 HTTP/SSE 对接本机 Rust `libmio_ffi.so` 或远端节点。
  - `core/*` 严禁依赖 `client/*`、`platform/*`、`feature/*` 或任何 Android/UI 类型。
  - `feature/*` 仅依赖 `core:domain`、`core:model`、`client/*`，严禁 `feature` 间互依赖、严禁依赖 `:app`。
- **Rust 真核**（`cd core-rs; cargo test --workspace`）：
  - `crates/*` 零 OS 业务分支，通过 `mio-tools::PlatformAdapters` 接收 `platforms/{android,desktop,windows}` 注入。
- **Desktop**（`cd desktop; pnpm check`）：
  - `src/designsystem/` 零反向依赖；`src/shared/` 不反向依赖 `shell/`/`features/`；`src/features/<A>` 禁止跨模块引用 `features/<B>`；业务层禁止裸写 `fetch`，统一经 `MioBackendClient`。

## 3. 权威文档导航

- [docs/README.md](docs/README.md) — 权威总目录与全域模块导航
- [docs/tools/](docs/tools/README.md) — 工具总览、前台/后台占用语义与全部 25 组（96 件静态 + 动态联网搜索）内置工具 + 外部工具 UI
- [docs/api/](docs/api/README.md) — 全部 295 路径 / 344 个 HTTP+SSE 端点跨模块多逻辑调用链
- [docs/plugins/](docs/plugins/README.md) — Agent Plugins 1.0.0 SDK、28 钩子事件、统一技能与 MCP 运行时
- [docs/core/](docs/core/README.md) — Rust 唯一无头真核 11 大内部引擎深度规约（含三层认证与 TOTP）
- [docs/clients/](docs/clients/README.md) — Android / Desktop / Web 客户端架构与双端功能对齐矩阵
- [docs/specs/](docs/specs/api-and-protocol.md) — 机器校验契约 `contracts.json`、提供商词典与 Agent 限制契约
- [docs/adr/](docs/adr/README.md) — 重大架构决策记录（ADR-0001..0008）
- [docs/guides/](docs/guides/engineering-standards.md) — 标准开发、踩坑防呆、架构边界、UI 规范、构建运维与文档治理
