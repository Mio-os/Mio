# 架构分层边界与存储判据

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：跨端模块依赖方向、SQLite 与本地缓存存储分档、权限入口与多节点隔离

全局系统拓扑见 [ARCHITECTURE.md](../../ARCHITECTURE.md)。

---

## 1. 模块依赖边界（由门禁自动检查）

校验命令：`./gradlew architectureBoundaryGate`（Android/Kotlin）、`cd desktop; pnpm check`（Desktop）。

- **Rust 无头核心（`core-rs/crates/*`）**：
  - 承载全平台唯一后端服务，内部不包含特定操作系统业务分支；宿主机能力统一由 `core-rs/platforms/{android,desktop,windows}/` 实现并在启动期通过 `mio-tools::PlatformAdapters` 注入。
- **Android 基础与传输层（`core/*`）**：
  - `core:model` 无内部模块依赖；`core:domain` 仅依赖 `core:model` 并暴露客户端门面 `MioApi`；`core:remote` 负责 HTTP/SSE 通信与多节点会话同步。
  - `core/*` 不依赖 `client/*`、`platform/*`、`feature/*` 或 Android UI 类型。
- **Android 界面层（`client/*` · `feature/*` · `app/`）**：
  - `feature/*` 仅依赖 `core:domain`、`core:model` 与允许的 `client/*` 模块；`feature` 模块之间互不依赖，也不依赖 `:app`。
  - 自研代码包名统一以 `com.mine.mio` 开头（仅 `client:renderengine` 内 vendored 上游代码保留 `org.intellij.markdown`）。
- **Desktop / Web 层（`desktop/src/`）**：
  - `designsystem/` 不依赖业务、状态或 Tauri API；`shared/` 不反向依赖 `shell/` 或 `features/`；`features/<A>` 不跨模块引用 `features/<B>`。
  - 后端 HTTP 与 SSE 统一走 `MioBackendClient`，业务代码不裸调 `fetch`。

---

## 2. 数据库迁移与存储五档判据

### 2.1 SQLite 迁移底线
- 三个核心业务库（`mio.db`、`knowledge.db`、`memory.db`，均开启 `foreign_keys=ON`、`WAL`、`synchronous=NORMAL`、`busy_timeout=5000`）禁止静默删库回退。
- 任何表或列变更必须递增版本号、编写幂等 `Migration` 并补齐升级单测，同步更新 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)（流程见 [mio-contract](../../.agents/skills/mio-contract/SKILL.md)）。

### 2.2 新增落盘数据的归属判断
```text
这份数据丢失后，系统能否从现有数据无损重建？
├─ 不能（丢了即丢失用户数据）⇒ 真相源
│   ├─ 跨端业务数据 / 需事务与关联查询 → Rust 核心 SQLite（mio-db / mio-knowledge）
│   └─ 纯本机客户端界面偏好             → Android client:datastore / Desktop safeStorage
└─ 能（可随时重算或重新拉取）⇒ 派生缓存
    ├─ 客户端冷启首帧防闪镜像           → 本地同步镜像（SWR Mirror，按 nodeId 隔离）
    ├─ 重建开销较大的索引               → 独立存储桶
    └─ 低成本临时加速                   → cacheDir（必须设容量上限，文件损坏直接视同未命中）
```
- 主数据库不存临时派生缓存；派生缓存不反向回写真相源；缓存键必须包含完整失效指纹。

---

## 3. 权限裁决与插件风险分级

- **单点权限入口**：会话权限档位（`PLAN` 只读 / `GUARDED` 写操作审批 / `FULL` 放行常规写操作，危险/特权动作仍二次确认）在工具调度入口统一裁决，下游工具实现不各自拼凑重复的权限开关。
- **插件三档安装确认**：插件按申请的权限分为 `STANDARD`（常规能力）、`PRIVACY`（提示读取范围）与 `HIGH_RISK`（强制二次确认 `confirmHighRisk` 并列出高敏读写能力，不可静默跳过）。

---

## 4. 多节点隔离规则

详细实现见 [storage-and-multi-node.md](../core/storage-and-multi-node.md) 与 [ADR-0005](../adr/0005-multi-node-four-tier-isolation.md)：

1. **目录单根隔离**：各节点本地落盘路径统一由 `NodeStorageLayout(nodeId)` 分配，删除节点时整根清理。
2. **内存作用域切换**：带节点状态的内存缓存挂入 `NodeCacheScope` / Desktop 节点代次守卫，切换节点时立即销毁旧内存句柄并丢弃在途旧响应，不误删磁盘上其他节点的离线缓存。
3. **远端流按参数复用**：Android `core:remote` 带参订阅流统一走 `RemoteFlowRegistry` 复用，避免重复建流。
4. **负面缓存设过期时间**：加载失败记录必须带 TTL，并在切换节点时清空。
5. **跨节点共享仅限纯内容哈希**：只有与业务实体 ID 无关的纯内容哈希缓存（L0，如代码块语法高亮结果、字体度量）允许跨节点复用；凡含会话、消息、助手或文件 ID 的数据一律按 `nodeId` 隔离。
