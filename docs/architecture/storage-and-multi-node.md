# 存储基线与多节点隔离架构

> **状态**：CANONICAL · **最后核对**：2026-12-15 · **覆盖范围**：Rust / JVM / Android / Desktop

本篇定义 5 库 SQLite 字节级互通基线、加密存储格式与客户端多节点四层缓存隔离（决策见 [ADR-0005](../adr/0005-multi-node-four-tier-isolation.md)，规则见 [architecture-rules.md](../guides/architecture-rules.md)）。

---

## 1. 统一 5 库 SQLite 清洁基线

双核共用完全一致的 5 个 SQLite 数据库，全部启用 `foreign_keys = ON`、`journal_mode = WAL`、`synchronous = NORMAL`、`busy_timeout = 5000`，均移除破坏性清库回退：

| 数据库文件 | 职责 | 双核互通基线 |
|---|---|---|
| `mio.db` | 核心业务库（服务商、模型、角色卡、会话、消息树、预设、正则、自动化、配置、选态） | Room v1 精确 19 表 + `room_master_table` 哈希 `27d37e7596f1bcbfebbba75182f9e1e6` |
| `usage.db` | 模型调用用量明细与日序列统计 | 独立库，不拖慢主聊天事务 |
| `knowledge.db` | 知识库元数据、文档切块、FTS 全文索引与向量索引块 | 独立库，FK 级联清理 |
| `memory.db` | 全局 + 工作区两层长期记忆与乐观锁版本 | 独立库，双层隔离 |
| `runtime.db` | 运行时账本、交付记录与状态快照 | 独立库 |

- **敏感字段加密**：API Key 等凭据双核统一使用 `enc:v1:` AES-256-GCM 密文格式落盘（桌面/服务端可接 OS 密钥链，Android 经宿主加密桥接）。
- **一致性备份**：标准 ZIP v3 备份在导库前执行 WAL 合并快照（JVM `wal_checkpoint(TRUNCATE)` / Rust `VACUUM INTO`）与 `PRAGMA quick_check`，支持跨引擎无损互导；已废除旧版 `.mcb` 密码加密包。
- **源码入口**：[mio-db/src/lib.rs](../../core-rs/crates/mio-db/src/lib.rs) · [mio-db/src/schema.rs](../../core-rs/crates/mio-db/src/schema.rs)

---

## 2. 客户端多节点四层隔离模型

| 层级 | 范围 | 生命周期与隔离规则 |
|---|---|---|
| **L0（跨节点共享）** | 纯内容哈希 + 版本戳派生物（语法高亮、图片解码缩略图） | 唯一允许跨 `nodeId` 共享的层；严禁包含任何实体 ID。 |
| **L1（节点内存态）** | 远端观测流、SWR 列表缓存、运行相位与审批队列 | 挂于 `NodeCacheScope`，切节点立即销毁并断开旧 SSE。 |
| **L2（节点磁盘缓存）** | 按 `nodeId` 隔离的 SWR 持久化快照与本地派生缓存 | 统一经 `NodeStorageLayout(nodeId)` 申请路径；删节点级联清根。 |
| **L3（权威真相）** | 当前节点服务端 5 库 + 媒体/工作区文件 + 客户端本机 UI 偏好 | 主库不存派生物，派生物永不回写真相。 |

- **远端流防死锁契约**：`core:remote`（[RemoteFlowRegistry.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteFlowRegistry.kt)）与 Desktop 状态层禁止静默吞错导致上游 `combine` 永久锁死骨架；写操作成功后同步刷新关联缓存并接收服务端 SSE `invalidate` 兜底对齐。
