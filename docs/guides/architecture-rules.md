# 架构边界与存储规则

> **状态**：CANONICAL · **最后核对**：2026-12-15 · **覆盖范围**：Rust / JVM / Android / Desktop

本指南规定跨领地依赖红线、数据安全基线与多节点隔离约束；全局拓扑见 [ARCHITECTURE.md](../../ARCHITECTURE.md)。

---

## 1. 分层依赖红线（机械门禁保护）

校验命令：`./gradlew architectureBoundaryGate`（JVM/Android）、`cd desktop; pnpm check`（Desktop）。

- **无头公共核（`core/*`、`core-rs/crates/*`）**：
  - `core:model` 零内部依赖；`core:database` 不依赖 `core:model`；`core:domain` 只依赖 `core:model` 并暴露统一总门面 `MioApi`。
  - `core/*` 与 `:server` 严禁依赖 `client/*`、`platform/*`、`feature/*` 或任何 Android / UI 类型。
  - `core:assembly` 位于全部纯 JVM `core/*` 上方，仅供 `:app` 与 `:server` 装配复用。
  - `core-rs/crates/*` 严禁 OS 业务分支，全部平台能力通过 `mio-tools::PlatformAdapters` 注入。
- **Android 端（`client/*`、`feature/*`、`app/`）**：
  - `feature/*` 只依赖 `core:domain`、`core:model` 与许可的 `client/*`；**严禁 `feature` 间互依赖、严禁依赖 `:app`**。
  - 包名统一前缀 `com.mine.mio`（仅 `client:renderengine` 内 vendored 上游源码保留 `org.intellij.markdown`）。
- **桌面端（`desktop/src/`）**：
  - `designsystem/` 零反向依赖；`shared/` 禁依赖 `shell/` 或 `features/`；`features/<A>` 禁跨模块引用 `features/<B>`。
  - 全部后端请求与 SSE 统一经 `MioBackendClient`，禁止业务层裸写 `fetch`。

---

## 2. 数据库与存储五档判据

### 2.1 Beta 五库迁移铁律
- 全 5 个 SQLite 库（`mio.db` / `usage.db` / `knowledge.db` / `memory.db` / `runtime.db`，均启 `foreign_keys=ON`、`WAL`、`synchronous=NORMAL`、`busy_timeout=5000`）已锁定正式 Beta 基线并**移除破坏性清库回退**。
- 任何 schema 变更必须递增版本号、编写正式 `Migration` 并通过迁移单测；Rust `mio-db` 与 JVM Room 保持表结构与 `room_master_table` 字节级互通。

### 2.2 存储五档判据树（新增落盘物前必过）
```text
这份数据丢了，用户能无感自愈吗？
├─ 不能（丢了即丢用户数据）⇒【真相】
│   ├─ 结构化 / 需事务 / 需关系查询   → 主库 SQLite（core:database / mio-db）
│   └─ 纯客户端本机 UI 偏好           → client:datastore / 桌面本地配置
└─ 能（可由真相重算或重建）⇒【派生】
    ├─ 首帧同步防闪                   → 同步镜像（client:datastore Mirror）
    ├─ 重建成本高、按设备级           → 独立桶（如 knowledge.db 向量索引）
    └─ 重建成本低、纯加速             → cacheDir（有界封顶、坏文件当空、随时可清）
```
- **铁律**：主库不存派生物；派生物永不回写真相；缓存键含全部失效指纹且未命中必有完整现算路径。

---

## 3. 权限入口与插件三档围栏

- **权限唯一入口**：Harness 会话档位（`PLAN` / `GUARDED` / `FULL`）在执行入口统一裁决工具放行、审批与拒绝；下游不重复兜底，读到脏数据直接报错。
- **插件三档安全围栏**：安装期按权限分级确认——`STANDARD`（常规放行）、`PRIVACY`（隐私范围提示）、`HIGH_RISK`（强制二次确认 `confirmHighRisk`，点名高敏数据与写入范围，严禁静默绕过）。

---

## 4. 多节点隔离六条红线

详版见 [storage-and-multi-node.md](../architecture/storage-and-multi-node.md) 与 [ADR-0005](../adr/0005-multi-node-four-tier-isolation.md)：

1. **物理单根**：节点落盘路径一律经 `NodeStorageLayout(nodeId)` 申请，删节点级联清根。
2. **句柄切换**：非内容寻址内存缓存接入 `NodeCacheScope`，切节点销毁旧句柄、不清旧节点磁盘。
3. **远端流零裸建**：`core:remote` 带参观测方法必须经 `RemoteFlowRegistry` 按 key 复用。
4. **转场快照上提宿主**：跨页热缓存禁止挂在可被导航销毁的组件局部状态中。
5. **负面缓存必有界**：加载失败集合必须带 TTL 并随节点切换清空。
6. **L0 共享白名单**：跨节点全局共享仅限纯内容哈希 + 版本戳；凡含实体 ID 一律按 `nodeId` 隔离。
