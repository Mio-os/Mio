# Mio Architecture Overview

> 系统全局架构概览。各子系统实现规范见 [docs/README.md](docs/README.md)，工程模块清单以 [settings.gradle.kts](settings.gradle.kts) 与 [core-rs/Cargo.toml](core-rs/Cargo.toml) 为准。

## 1. 系统拓扑

Mio 采用 **平台无关无头运行时 + 启动期平台能力注入 + 多端业务共集客户端** 的模块化架构：

```mermaid
flowchart LR
    subgraph Clients["客户端展现层（按 nodeCapabilities 动态呈现业务）"]
        Android["Android (:app + feature/* + client/* + core:remote)"]
        Desktop["Desktop / Web (desktop/ Tauri 2 + React)"]
    end

    subgraph Contract["跨端通信契约（docs/specs/contracts.json）"]
        API["/api/v1/* HTTP + SSE 增量事件流 + Bearer/Cookie 鉴权"]
    end

    subgraph Runtime["无头核心运行时（零操作系统分支）"]
        Rust["Rust 核心 (core-rs/crates/*)"]
    end

    subgraph Adapters["平台能力适配层（经 PlatformAdapters Trait 注入）"]
        PAndroid["Android: libmio_ffi.so JNI 桥 / PRoot / 无障碍 / WebView"]
        PDesktop["Desktop: CDP 浏览器 / AppContainer·Landlock·Seatbelt / Win32 UIA"]
    end

    subgraph Storage["本地持久化层"]
        DBShared["SQLite: mio.db · knowledge.db · memory.db + auth.db"]
    end

    Android --> API
    Desktop --> API
    API --> Rust
    Rust --> Adapters
    Rust --> DBShared
```

## 2. 核心架构原则

1. **接口契约解耦与局部私有封装（Modular Interfaces & Scoped Encapsulation）**
   - 系统在四个正交边界上通过显式契约解耦：展现层与运行时之间通过 `/api/v1/*` 线协议通信；公共核心与宿主系统之间通过 `PlatformAdapters` Trait 通信；内核调度与具体能力之间通过统一 `Tool` / `Plugin` 接口通信；客户端业务页面与视觉风格之间通过设计系统标准原语及语义令牌（`StyleKit` / `SurfacePack` / `ColorTheme`）通信。
   - 调用方仅依赖抽象契约，禁止跨边界硬编码具体实现或风格条件分支。同时，仅服务于单一模块或单一组件的内部状态、辅助逻辑与局部几何尺寸保持模块内私有，不向全局契约泄漏，避免无实际多方消费的过度抽象。

2. **宿主能力对齐与双能力表分离（Full Host Reach & Dual Capability Tables）**
   - 平台适配层与工具集致力于覆盖用户在宿主设备与跨节点环境中的真实可操作范围，而将执行许可交由独立的权限模型（`PLAN` / `GUARDED` / `FULL`、工作区信任、节点鉴权）控制，不在业务层人为缩减功能上限。
   - 任一客户端均可连接本机或远端节点（Android / Windows / macOS / Linux），业务功能显隐严格由目标节点 `/api/v1/info` 返回的 `nodeCapabilities` 驱动；窗口控制、系统托盘、桌宠悬浮窗、Android 流体云等客户端宿主特性由本机 `shellCapabilities` 驱动，两类能力表严格分离（见 [ADR-0002](docs/adr/0002-union-ui-and-dual-capability-tables.md)）。

3. **单一 Rust 核心与统一持久化契约**
   - `mio-server-rs` 同时承担独立无头服务、Tauri 桌面 Sidecar 与 Android 主进程 `libmio_ffi.so` 内嵌服务三种部署形态，统一维护 `/api/v1/*` 协议、`enc:v1:` AES-256-GCM 凭据加密与核心 SQLite 库（`mio.db` / `knowledge.db` / `memory.db`）Schema 契约（见 [storage-and-multi-node.md](docs/core/storage-and-multi-node.md) 与 [ADR-0007](docs/adr/0007-rust-single-core-retirement-of-jvm.md)）。

4. **三层配置物化（Copy-on-Create）与工作区解耦**
   - 组织维度划分为 `全局 (GLOBAL) → 工作区 (WORKSPACE) → 会话 (SESSION)`。创建会话时将当前全局或工作区默认配置物化为独立的 `SESSION` 副本写入 `agent_config`，后续修改上层默认配置不会污染既有历史会话。工作区（项目目录）与工作环境（容器工具链）在模型与生命周期上相互独立（见 [workspace-and-workenv.md](docs/core/workspace-and-workenv.md)）。

## 3. 模块依赖方向（静态门禁保护）

- **Android / Kotlin 层**（`./gradlew architectureBoundaryGate`）：
  - `core:model` 零内部依赖；`core:domain` 仅依赖 `core:model` 并暴露客户端领域接口 `MioApi`；`core:remote` 经 HTTP/SSE 对接本机 `libmio_ffi.so` 或远端节点。
  - `core/*` 禁止依赖 `client/*`、`platform/*`、`feature/*` 或 Android UI 类型。
  - `feature/*` 仅依赖 `core:domain`、`core:model` 与 `client/*`；`feature` 模块间禁止互依赖，且禁止依赖 `:app`。
- **Rust 核心层**（`cd core-rs; cargo test --workspace`）：
  - `crates/*` 不包含特定操作系统业务分支，统一经 `mio-tools::PlatformAdapters` 接收 `platforms/{android,desktop,windows}` 实现注入。
- **Desktop / Web 层**（`cd desktop; pnpm check`）：
  - `src/designsystem/` 不依赖业务、状态与宿主层；`src/shared/` 不反向依赖 `shell/` 或 `features/`；`src/features/<A>` 禁止跨模块引用 `features/<B>`；后端请求统一经 `MioBackendClient` 发出。

## 4. 权威文档导航

- [docs/README.md](docs/README.md) — 权威文档总目录
- [docs/tools/README.md](docs/tools/README.md) — 工具注册模型、执行生命周期与各组内置/外部工具规范
- [docs/api/README.md](docs/api/README.md) — `/api/v1/*` HTTP/SSE 接口分组与后端跨模块调用链
- [docs/plugins/README.md](docs/plugins/README.md) — Agent Plugins 1.0.0、生命周期钩子、技能系统与 MCP 运行时
- [docs/core/README.md](docs/core/README.md) — Rust 核心子系统（Agent 循环、LLM 协议、上下文压缩、沙箱、鉴权、存储与遥测）
- [docs/clients/README.md](docs/clients/README.md) — Android / Desktop / Web 客户端架构、聊天渲染与主题系统
- [docs/specs/api-and-protocol.md](docs/specs/api-and-protocol.md) — 跨端机器契约 `contracts.json`、提供商词典与运行限值
- [docs/guides/engineering-standards.md](docs/guides/engineering-standards.md) — 研发流程标准、UI 规范、架构边界、踩坑速查与构建运维
- [docs/adr/README.md](docs/adr/README.md) — 架构决策记录（ADR-0001..0008）
