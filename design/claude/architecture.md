# Mio 架构权威规范

> 本文件只保留**当前生效的架构边界、依赖方向、存储判据与核心红线**。
> 模块实时清单以 [settings.gradle.kts](../../settings.gradle.kts)、[core-rs/Cargo.toml](../../core-rs/Cargo.toml) 与 [FILETREE.md](../filetree/FILETREE.md) 为准；重大选型见 [ADR 决策录](../docs/adr/README.md)。

---

## 1. 产品定位与全平台双核架构

**Mio 是全平台 Agent Harness，产品边界为「触吾之所触，及吾之所及」。**

采用**双核同协议无头真核 + 平台私有插头 + 多端外壳**：

1. **开发节奏**：新能力可在 JVM 核（`core/*`）快速验证，定型后同步对齐 Rust 核（`core-rs/*`）；两核保持 `/api/v1/*` 协议、`enc:v1:` AES-256-GCM 密钥格式与 5 库 SQLite 结构 100% 互通。
2. **公共核零平台分支**：`core/*` 与 `core-rs/crates/*` 严禁写 OS 私有逻辑；宿主机能力（无障碍、浏览器、沙箱、密钥链、虚拟屏等）一律放入 `platform/<os>/*` 或 `core-rs/platforms/<os>/`（Crate 命名 `mio-platform-<os>`），启动时经统一插槽注入。
3. **能力双表分离**：客户端严格区分**节点能力表（`nodeCapabilities`，来自 `/api/v1/info`）**与**本机壳子能力表（`shellCapabilities`，来自客户端自身）**——业务页签与工具显隐只听 `nodeCapabilities`，托盘/桌宠/窗口/通知只听 `shellCapabilities`。
4. **桌面 Sidecar vs 移动 FFI**：桌面端优先走 **Tauri 2 Sidecar** 拉起独立 `mio-server-rs`（`--host 127.0.0.1 --port 0 --token <rand> --ready-json`），前端走单一 `MioBackendClient`；移动端走 **`mio-ffi`（C-ABI/JNI）同进程直嵌**。

| 平台 | 平台插头位置 | UI / 发行壳技术栈 |
|---|---|---|
| **Android** | JVM：`platform/android/*`；Rust：`core-rs/platforms/android/` | `:app` + `feature/*` + `client/*`（Kotlin + Jetpack Compose） |
| **Windows / macOS / Linux** | Rust：`core-rs/platforms/desktop/` + `platforms/<os>/` | `desktop/`（Tauri 2 + TypeScript + React）；无头服务：`mio-server-rs` / `:server` |
| **iOS / HarmonyOS（远期）** | Rust：`core-rs/platforms/{ios,harmony}/`（经 `mio-ffi` 暴露） | 独立原生壳 `apps/{ios,harmony}/` |

---

## 2. 授权模型与插件三档围栏

- **执行主线**：用户任务/触发 → `AgentKernel` 会话串行调度 → `AgentLoop` 回合/步/工具循环 → `SessionRecorder` 旁路审计 + 主库终态提交。
- **权限入口唯一**：同一权限决定归执行入口一处策略；Harness 会话档位（只读 / 自主 / 完全访问）只管工具放行、拒绝与审批，资源范围由各能力模块自身边界决定。详版 → [Harness 会话权限实现](../docs/Harness会话权限实现.md)。
- **插件三档围栏（无数据红线）**：用户可达的数据与能力均可经 `mio.*` 宿主 API 开放，风险治理集中在安装期三档确认：
  1. `STANDARD`：常规能力，无警告放行；
  2. `PRIVACY`：安装弹窗提醒隐私范围；
  3. `HIGH_RISK`：安装后强制二次确认，逐项点名高敏数据与写入控制范围。
- **跨进程 JS 沙箱**：Android 走 Jetpack `JavaScriptEngine`（V8），JVM/桌面/服务端走 `NodeJsSandboxEngine`（Node `--permission`），一切宿主能力经白名单异步桥暴露。详版 → [插件宿主 API 实现](../docs/插件宿主API实现.md)。

---

## 3. 分层边界与依赖方向（强制）

```text
Mio/
├── core/              # JVM 先锋无头核（纯 JVM/KMP，零 Android/UI/DataStore；总门面 MioApi，总装配 core:assembly）
├── core-rs/           # Rust 正式无头核（crates/* 公共核 + platforms/* 平台插头）
├── client/            # Android 跨 feature 表现层与本机偏好（:server 与 core/* 禁依赖）
├── platform/<os>/     # JVM 侧宿主机适配插头（当前 platform/android/*）
├── feature/           # Android 业务页面（自持路由与 DI；禁依赖 :app、禁 feature 间互依赖）
├── app/               # Android 薄壳（DI 装配 + Nav3 路由汇总 + 嵌入式/远端热切）
├── desktop/           # 桌面三端共用壳（Tauri 2 + React + TS）
└── server/            # JVM 无头服务端发行壳（复用 core:assembly）
```

**依赖单向红线**（机械门禁 `./gradlew architectureBoundaryGate` + `desktop/pnpm gates`）：
- `core:model` 零内部依赖；`core:database` 不依赖 `core:model`；`core:domain` 只依赖 `core:model` 并暴露 `MioApi` 与仓储接口。
- `core/*` 与 `:server` 严禁依赖 `client/*`、`platform/*`、`feature/*` 或任何 Android/UI 类型。
- `feature/*` 只依赖 `core:domain`、`core:model`、`client:designsystem`（及明确许可的 `client/*` 公共层）；**严禁 `feature` 间互依赖、严禁依赖 `:app`**。
- `core:assembly` 位于全部纯 JVM `core/*` 上方，统一供 `:app` 与 `:server` 复用，不被任何业务 `core` 或 `feature` 反向依赖。
- `desktop/src/designsystem/` 零反向依赖；`desktop/src/features/<A>` 严禁跨模块 import `features/<B>`。

### 包名约定（JVM / Android）
- 统一前缀 `com.mine.mio`：`:app` = `com.mine.mio`，`:server` = `com.mine.mio.server`，`feature:<name>` = `com.mine.mio.feature.<name>`，其余 `core/*` / `client/*` / `platform:android/*` 沿用 `com.mine.mio.core.<module>`。
- 例外：`client:renderengine` 内 vendored 上游 markdown 源码保留原包名 `org.intellij.markdown`（自研适配层放 `com.mine.mio.core.renderengine`）。

---

## 4. 数据安全与存储五档判据

### 4.1 Beta 数据库迁移铁律
- 全 5 个 Room/SQLite 库（`mio.db` / `usage.db` / `knowledge.db` / `memory.db` / `runtime.db`，均启 `foreign_keys=ON`、`WAL`、`synchronous=NORMAL`、`busy_timeout=5000`）处于正式 Beta 基线，已开启 `exportSchema = true` 并**移除 `fallbackToDestructiveMigration`**。
- **任何 schema 变更必须递增版本号、编写正式 `Migration` 并通过迁移单测**；禁止静默清库。

### 4.2 存储五档判据树（新增落盘物前必过）
```text
这份数据丢了，用户能无感自愈吗？
├─ 不能（丢了即丢用户数据）⇒【真相】
│   ├─ 结构化 / 需事务 / 需关系查询   → 主库 Room/SQLite（core:database / mio-db）
│   └─ 纯客户端本机 UI 偏好           → client:datastore / 桌面本地配置
└─ 能（可由真相重算或重建）⇒【派生】
    ├─ 首帧同步防闪                   → 同步镜像（client:datastore Mirror）
    ├─ 重建成本高、按设备级           → 独立桶（如 knowledge.db 向量索引）
    └─ 重建成本低、纯加速             → cacheDir（有界封顶、坏文件当空、随时可清）
```
- **铁律**：主库不存派生物；派生物永不回写真相；缓存键必须含全部失效指纹，且未命中时必须有完整现算路径。

---

## 5. 运行时与多节点隔离红线

### 5.1 运行时职责归属
- `core:session`：append-only JSONL 审计日志 + 内容寻址 Prompt 快照，**旁路非阻塞、绝不抛异常影响生成**。
- `core:agent`：`AgentLoop` 状态机只管步序与事件（业务实现藏在 `AgentPorts` 后）；实现方不得在 `request` 内自发事件，防重放重复。
- `core:kernel`：`AgentKernel` 同会话串行、跨会话并行；`FileKernelStore` 串行写盘，`RunTerminalRepository` 在主库同事务落终态，冷启动按主库终态对账。

### 5.2 多节点缓存与存储隔离六条红线
详版见 [多节点缓存与存储隔离架构](../docs/多节点缓存与存储隔离架构.md) 与 [ADR-004](../docs/adr/ADR-004-多节点四层缓存与存储隔离.md)：
1. **物理单根**：节点落盘路径一律经 `NodeStorageLayout(nodeId)` 申请，删节点级联清根。
2. **句柄切换**：非内容寻址内存缓存接入 `NodeCacheScope`，切节点销毁旧句柄、不清旧节点磁盘。
3. **远端流零裸建**：`core:remote` 带参观测方法必须经 `RemoteFlowRegistry` 按 key 复用。
4. **转场快照上提宿主**：跨页热缓存禁止挂在可被导航销毁的 `Composable remember` 中。
5. **负面缓存必有界**：加载失败集合必须带 TTL 并随节点切换清空。
6. **L0 共享白名单**：跨节点全局共享仅限纯内容哈希 + 版本戳；凡含实体 ID（`sessionId` / `messageId` 等）一律按 `nodeId` 隔离。
