# Mio Architecture Overview

> 高层系统拓扑与模块边界。具体实现以源码为唯一真源；模块清单见 [android/settings.gradle.kts](android/settings.gradle.kts) 与 [core/Cargo.toml](core/Cargo.toml)。

## 1. 系统拓扑

```mermaid
flowchart LR
    subgraph Clients["客户端（按 nodeCapabilities 动态呈现业务）"]
        Android["Android (android/: :app + feature/* + client/* + api/*)"]
        Desktop["Desktop / Web (desktop/ Tauri 2 + React)"]
    end

    subgraph Contract["跨端契约（docs/specs/contracts.json）"]
        API["/api/v1/* HTTP + SSE + Bearer/Cookie 鉴权"]
    end

    subgraph Runtime["无头核心运行时（零 OS 分支）"]
        Rust["Rust 核心 (core/crates/*)"]
    end

    subgraph Adapters["平台能力适配层（经 PlatformAdapters 注入）"]
        PAndroid["Android: libmio_ffi.so JNI 9 域桥 ← android/platform/{rustcore,browser,mobile,workenv,tools}"]
        PDesktop["Desktop: CDP / AppContainer·Landlock·Seatbelt / Win32 UIA"]
    end

    subgraph Storage["本地存储"]
        DBShared["SQLite: mio.db · knowledge.db · memory.db + auth.db"]
    end

    Android --> API
    Desktop --> API
    API --> Rust
    Rust --> Adapters
    Rust --> DBShared
```

## 2. 核心架构原则

1. **单一无头 Rust 运行时**：`core/crates/*` 同时以独立无头服务、Tauri 桌面 Sidecar 与 Android 主进程 `libmio_ffi.so` 三种形态运行，统一承载 `/api/v1/*` 协议、`enc:v1:` 凭据加密与 SQLite 存储（见 [ADR-0007](docs/adr/0007-rust-single-core-retirement-of-jvm.md)）。
2. **双能力表分离**：客户端实现完整业务功能集，业务显隐仅看目标节点 `/api/v1/info` 的 `nodeCapabilities`；窗口、托盘、桌宠、流体云等宿主特性仅看本机 `shellCapabilities`（见 [ADR-0002](docs/adr/0002-union-ui-and-dual-capability-tables.md)）。
3. **三层配置物化（Copy-on-Create）**：创建会话时将 `GLOBAL` / `WORKSPACE` 默认配置物化为独立 `SESSION` 副本写入 `agent_config`，互不污染；工作区（项目目录）与工作环境（容器工具链）解耦。
4. **多节点四级隔离**：除纯内容哈希缓存（L0）外，客户端一切状态、本地缓存与订阅流按 `nodeId` 隔离（见 [ADR-0005](docs/adr/0005-multi-node-four-tier-isolation.md)）。

## 3. 模块依赖边界（由静态门禁校验）

- **Rust 核心**：`core/crates/*` 不包含 OS 特判；宿主机能力在 `core/platforms/{android,desktop,windows}/` 实现并经 `PlatformAdapters` 注入。
- **Android / Kotlin**（`cd android; .\gradlew.bat architectureBoundaryGate styleSocketGate`）：四层单向依赖且禁止 `:core:*` 复辟（见 [ADR-0009](docs/adr/0009-android-workspace-isolation-and-legacy-core-purge.md)），并实施色彩引擎与风格包三层无环插件拆分（见 [ADR-0011](docs/adr/0011-color-engine-stylepack-three-tier-decoupling.md)）——`:api:*`（`model`/`contract`/`protocol`/`remote`）纯 JVM 无头零 `android.*`/UI，`:api:model` 零内部依赖；`:client:*` 仅依 `:api:{model,contract}` 与同层，其中 `:client:designsystem`（L2A 契约核心，零静默兜底）禁依 `:client:color`（L1 色彩引擎）与 `:client:stylepacks`（L2B 风格包插件），L1 与 L2B 互不可见且仅由唯一装配根 `:app` 组装；`:platform:*`（`rustcore`/`browser`/`mobile`/`workenv`/`tools`）仅服从 3 层无环 DAG 供 Rust 9 域 JNI 回调且禁依 `:client:*`；`:feature:*` 互不依赖、禁依 `:api:{remote,protocol}`、`:app`、生产配置禁依 `:client:{color,stylepacks}` 与白名单外 `:platform:*`（仅白名单 `:feature:browser → :platform:browser`）。
- **Desktop / Web**（`cd desktop; pnpm.cmd check`）：`src/designsystem/` 不依赖业务、状态与宿主层，内部按 `color/`（L1）· `core/`（L2A，零静态色板兜底）· `packs/`（L2B）三层无环拆分并由 `src/bootstrapStyleSystem.ts` 唯一装配（Gate #28 强校验，见 [ADR-0011](docs/adr/0011-color-engine-stylepack-three-tier-decoupling.md)）；`src/shared/` 不反向依赖 `shell/` 或 `features/`；`src/features/<A>` 不跨模块引用 `features/<B>`；后端请求统一走 `MioBackendClient`。

## 4. 关键入口

- 构建、打包、签名、`adb` 装机与 `MIO_*` 环境变量：[docs/guides/ops-and-build.md](docs/guides/ops-and-build.md)
- 机器强校验契约：[contracts.json](docs/specs/contracts.json) · [provider_catalog.json](docs/specs/provider_catalog.json) · [sqlite_columns_golden.json](docs/specs/sqlite_columns_golden.json)
- 历史架构决策记录：[docs/adr/README.md](docs/adr/README.md)
