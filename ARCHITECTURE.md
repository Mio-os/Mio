# Mio Architecture Overview

> 单页全局架构地图。权威细节分域沉淀于 [docs/architecture/](docs/architecture/)、[docs/specs/](docs/specs/) 与 [docs/adr/](docs/adr/)。模块唯一清单见 [settings.gradle.kts](settings.gradle.kts) 与 [core-rs/Cargo.toml](core-rs/Cargo.toml)。

## 1. 核心架构模式

Mio 是全平台 Agent Harness，采用 **双核同协议无头核 + 平台私有插头 + 三端全能力共集外壳**：

```mermaid
flowchart LR
    subgraph Shells["多端全能力共集外壳（按 nodeCapabilities 自适应）"]
        Android["Android Shell (:app + feature/* + client/*)"]
        Desktop["Desktop / Web Shell (desktop/ Tauri 2 + React)"]
    end

    subgraph Protocol["单一协议契约（docs/specs/contracts.json）"]
        API["/api/v1/* HTTP + 单连接 SSE Delta + Bearer/Cookie"]
    end

    subgraph Kernels["无头真核（公共逻辑零平台分支）"]
        Rust["Rust 正式核 (core-rs/crates/*)"]
        JVM["JVM 先锋核 (core/*)"]
    end

    subgraph Plugs["平台私有插头（启动注入）"]
        PAndroid["Android: JNI/PRoot/无障碍/WebView"]
        PDesktop["Desktop: CDP 浏览器/AppContainer/Landlock/Seatbelt/Win32 UIA"]
    end

    subgraph Storage["统一 SQLite 基线 + 本地文件"]
        DBShared["双核互通 3 库: mio.db · knowledge.db · memory.db"]
        DBJvm["JVM 独持 2 库: usage.db · runtime.db"]
    end

    Android --> API
    Desktop --> API
    API --> Rust
    API --> JVM
    Rust --> Plugs
    JVM --> Plugs
    Rust --> DBShared
    JVM --> DBShared
    JVM --> DBJvm
```

### 关键不变量

1. **UI 共集原则**：任一客户端外壳均可连接任一平台节点（Android / Windows / macOS / Linux 云端），按该节点 `/api/v1/info` 上报的 `nodeCapabilities` 动态展示业务能力；外壳本机能力归 `shellCapabilities`，二者绝不混用。详见 [ADR-0002](docs/adr/0002-union-ui-and-dual-capability-tables.md)。
2. **双核同协议与字节级存储互通**：Rust `mio-server-rs`（独立服务 / Tauri Sidecar / Android 主进程 `mio-ffi` 直嵌并支持同进程热开关局域网）与 JVM `core:server`（独立 `:server` / Android 主进程回退 `EmbeddedMioClient`）严格共用 `/api/v1/*` 协议、`enc:v1:` AES-256-GCM 密文格式与 `mio.db` / `knowledge.db` / `memory.db` 3 库 Room v1 字节级互通结构（JVM 另独立持有 `usage.db` 与 `runtime.db`，Rust 端用量直接统计 `mio.db`、自动化错误留内存，详见 [storage-and-multi-node.md](docs/architecture/storage-and-multi-node.md) 与 [ADR-0001](docs/adr/0001-dual-kernel-shared-protocol.md)）。
3. **逻辑三层 × 三层 Copy-on-Create 配置**：组织维度为 `全局 → 工作区 (Workspace) → 会话 (Session)`，配置维度为 `全局默认 GLOBAL → 工作区默认 WORKSPACE → 建会话拷贝物化 27 键 SESSION 副本`（复用 `agent_config (scope, owner_id)` 零 schema 变更，此后改全局或工作区默认绝不反向污染历史会话；Class B 运行时依赖实时回查）。工作区（项目目录）与工作环境（独立容器工具链）严格解耦。详见 [docs/architecture/workspace-and-workenv.md](docs/architecture/workspace-and-workenv.md) 与 [docs/specs/api-and-protocol.md](docs/specs/api-and-protocol.md)。

## 2. 依赖方向红线（机械门禁保护）

- **JVM / Android**（`./gradlew architectureBoundaryGate`）：
  - `core:model` 零内部依赖；`core:database` 不依赖 `core:model`；`core:domain` 仅依赖 `core:model` 并暴露统一门面 `MioApi`。
  - `core/*` 与 `:server` 严禁依赖 `client/*`、`platform/*`、`feature/*` 或任何 Android/UI 类型。
  - `feature/*` 仅依赖 `core:domain`、`core:model`、`client/*`，严禁 `feature` 间互依赖、严禁依赖 `:app`。
  - `core:assembly` 位于全部 `core/*` 之上，仅由 `:app` 与 `:server` 装配消费。
- **Rust**（`cd core-rs; cargo test --workspace`）：
  - `crates/*` 零 OS 业务分支，通过 `mio-tools::PlatformAdapters` 接收 `platforms/{android,desktop,windows}` 注入。
- **Desktop**（`cd desktop; pnpm check`）：
  - `src/designsystem/` 零反向依赖；`src/shared/` 不反向依赖 `shell/`/`features/`；`src/features/<A>` 禁止跨模块引用 `features/<B>`；业务层禁止裸写 `fetch`，统一经 `MioBackendClient`。

## 3. 权威文档导航

- [docs/README.md](docs/README.md) — 权威总目录与全域达成现状表
- [docs/architecture/](docs/architecture/) — 系统总览、工作区/工作环境与沙箱、存储与多节点隔离、插件与技能体系
- [docs/specs/](docs/specs/) — Client-Server 协议规范与机器校验契约 `contracts.json`
- [docs/adr/](docs/adr/) — 重大架构决策记录
- [docs/guides/](docs/guides/) — 架构边界、UI 规范、构建运维与文档治理
