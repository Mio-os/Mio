# Mio 架构概览

> 单页全局架构地图。各模块详细实现见 [docs/README.md](docs/README.md)，工程模块清单以 [settings.gradle.kts](settings.gradle.kts) 与 [core-rs/Cargo.toml](core-rs/Cargo.toml) 为准。

## 1. 整体拓扑

Mio 采用 **单一无头 Rust 核心 + 平台私有插头 + 三端业务共集客户端** 架构：

```mermaid
flowchart LR
    subgraph Shells["客户端外壳（按 nodeCapabilities 动态适配业务）"]
        Android["Android (:app + feature/* + client/* + core:remote)"]
        Desktop["Desktop / Web (desktop/ Tauri 2 + React)"]
    end

    subgraph Protocol["统一线协议（docs/specs/contracts.json）"]
        API["/api/v1/* HTTP + SSE 增量流 + Bearer/Cookie 鉴权"]
    end

    subgraph Kernel["无头核心（公共层零 OS 分支）"]
        Rust["Rust 核心 (core-rs/crates/*)"]
    end

    subgraph Plugs["宿主机平台插头（启动期注入）"]
        PAndroid["Android: libmio_ffi.so JNI 桥 / PRoot / 无障碍 / WebView"]
        PDesktop["Desktop: CDP 浏览器 / AppContainer·Landlock·Seatbelt / Win32 UIA"]
    end

    subgraph Storage["本地存储基线"]
        DBShared["SQLite: mio.db · knowledge.db · memory.db + auth.db"]
    end

    Android --> API
    Desktop --> API
    API --> Rust
    Rust --> Plugs
    Rust --> DBShared
```

### 三条核心架构约束

1. **三端业务共集与双能力表**：任意客户端均可连接本机或远端节点（Android / Windows / macOS / Linux），业务功能显隐只看该节点 `/api/v1/info` 上报的 `nodeCapabilities`；窗口控制、托盘、桌宠悬浮窗、Android 流体云等宿主特性只看客户端本机 `shellCapabilities`，二者严格分离（见 [ADR-0002](docs/adr/0002-union-ui-and-dual-capability-tables.md)）。
2. **Rust 单核收口**：`mio-server-rs` 同时承担独立无头服务、Tauri 桌面 Sidecar 与 Android 主进程 `libmio_ffi.so` 内嵌服务三种角色，统一对外提供 `/api/v1/*` 接口、`enc:v1:` AES-256-GCM 密钥存储与 SQLite 表结构契约（见 [storage-and-multi-node.md](docs/core/storage-and-multi-node.md) 与 [ADR-0007](docs/adr/0007-rust-single-core-retirement-of-jvm.md)）。
3. **三层配置（Copy-on-Create）与工作区解耦**：组织层级为 `全局 → 工作区 (Workspace) → 会话 (Session)`。新建会话时从当前全局或工作区默认值拷贝一份独立的 `SESSION` 配置副本落入 `agent_config`，后续修改全局/工作区默认值不会反向改动历史会话。工作区（用户项目目录）与工作环境（独立容器工具链）彼此解耦（见 [workspace-and-workenv.md](docs/core/workspace-and-workenv.md)）。

## 2. 模块依赖方向（由门禁自动检查）

- **Android / Kotlin 层**（`./gradlew architectureBoundaryGate`）：
  - `core:model` 无内部依赖；`core:domain` 仅依赖 `core:model` 并定义客户端统一门面 `MioApi`；`core:remote` 通过 HTTP/SSE 连接本机 `libmio_ffi.so` 或远端节点。
  - `core/*` 不依赖 `client/*`、`platform/*`、`feature/*` 或 Android UI 类型。
  - `feature/*` 只依赖 `core:domain`、`core:model` 与 `client/*`；`feature` 之间互不依赖，也不依赖 `:app`。
- **Rust 核心层**（`cd core-rs; cargo test --workspace`）：
  - `crates/*` 不包含特定操作系统业务分支，通过 `mio-tools::PlatformAdapters` Trait 接收 `platforms/{android,desktop,windows}` 注入。
- **Desktop / Web 层**（`cd desktop; pnpm check`）：
  - `src/designsystem/` 不依赖业务与外壳层；`src/shared/` 不反向依赖 `shell/` 或 `features/`；`src/features/<A>` 不跨模块引用 `features/<B>`；所有后端调用统一经过 `MioBackendClient`。

## 3. 模块文档入口

- [docs/README.md](docs/README.md) — 文档总目录与查找指南
- [docs/tools/README.md](docs/tools/README.md) — 工具注册模型、执行生命周期与各组内置/外部工具说明
- [docs/api/README.md](docs/api/README.md) — `/api/v1/*` HTTP/SSE 接口分组与后端跨模块调用链
- [docs/plugins/README.md](docs/plugins/README.md) — Agent Plugins 1.0.0、生命周期钩子、技能系统与 MCP 运行时
- [docs/core/README.md](docs/core/README.md) — Rust 核心内部子系统（Agent 循环、LLM 协议、上下文压缩、沙箱、鉴权、存储等）
- [docs/clients/README.md](docs/clients/README.md) — Android / Desktop / Web 客户端架构、聊天渲染与主题系统
- [docs/specs/api-and-protocol.md](docs/specs/api-and-protocol.md) — 跨端机器契约 `contracts.json`、提供商词典与运行限值
- [docs/guides/engineering-standards.md](docs/guides/engineering-standards.md) — 开发标准、UI 规范、架构边界、踩坑记录与构建运维
- [docs/adr/README.md](docs/adr/README.md) — 历史架构决策记录（ADR-0001..0008）
