# 存储基线、一致备份与多节点隔离架构

> **状态**：CANONICAL · **最后核对**：2026-12-18 · **覆盖范围**：Rust / JVM / Android / Desktop

本篇定义 SQLite 互通基线、凭据加密与 ZIP v3 备份格式、Android 单进程 FFI 桥以及客户端多节点 L0–L3 四层缓存隔离（决策见 [ADR-0005](../adr/0005-multi-node-four-tier-isolation.md)，边界规则见 [architecture-rules.md](../guides/architecture-rules.md)）。

---

## 1. SQLite 清洁基线（双核真实互通边界）

全仓零破坏性清库回退（0 处 `fallbackToDestructiveMigration`）；标准 Pragma 为 `foreign_keys = ON`、`journal_mode = WAL`、`synchronous = NORMAL`、`busy_timeout = 5000`：

| 数据库文件 | 职责 | 字节互通状态与 Room v1 身份哈希 | 源码落点 |
|---|---|---|---|
| **`mio.db`** | 核心业务库（服务商、模型、角色卡、会话、消息、预设、正则、自动化、配置、权限、视频任务等 19 表） | ✅ **双核 100% 字节互通**（`27d37e7596f1bcbfebbba75182f9e1e6`，受 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 机械锁死） | [mio-db/src/schema.rs](../../core-rs/crates/mio-db/src/schema.rs) · [MioDatabase.kt](../../core/database/src/commonMain/kotlin/com/mine/mio/core/database/db/MioDatabase.kt) |
| **`knowledge.db`** | 知识库元数据、文档分块与源码片（4 表 + 各自独立 FTS 虚表共存） | ✅ **双核 100% 字节互通**（`cbde3d3c0299247413bdf2948b8ac32a`） | [knowledge_db.rs](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs) · [KnowledgeDatabase.kt](../../core/knowledge/src/commonMain/kotlin/com/mine/mio/core/knowledge/db/KnowledgeDatabase.kt) |
| **`memory.db`** | 全局 + 工作区两层长期记忆、变更审计与游标（3 表） | ✅ **双核 100% 字节互通**（`aedad88187980872d9b3e9e7e093e89e`；Rust [memory_db.rs](../../core-rs/crates/mio-knowledge/src/memory_db.rs) 已启用 `foreign_keys = ON` 且与 JVM 统一 `EXTRACT_CURSOR` 游标语义） | [memory_db.rs](../../core-rs/crates/mio-knowledge/src/memory_db.rs) · [MemoryDatabase.kt](../../core/memory/src/commonMain/kotlin/com/mine/mio/core/memory/db/MemoryDatabase.kt) |
| **`usage.db`** | 永久用量账本与日序列统计（2 表） | ⚠️ **仅 JVM 打开/维护**（`63ed0876fc113861fd6fc1f9cf3d651f`）；Rust [stats.rs](../../core-rs/crates/mio-db/src/stats.rs) 直接全表扫描 `mio.db` `message`（删会话会连带丢统计） | [UsageDatabase.kt](../../core/database/src/commonMain/kotlin/com/mine/mio/core/database/db/UsageDatabase.kt) · [mio-db/src/stats.rs](../../core-rs/crates/mio-db/src/stats.rs) |
| **`runtime.db`** | 自动化运行账本 `automation_runs`（1 表） | ⚠️ **仅 JVM 打开/维护**（`50d7525db83bec9e8167432d15034470`）；Rust 自动化运行错误仅留内存 | [RuntimeLogDatabase.kt](../../core/database/src/commonMain/kotlin/com/mine/mio/core/database/db/RuntimeLogDatabase.kt) |

- **敏感字段加密**：API Key 双核共享 `enc:v1:` AES-256-GCM 密文格式，且**双核均严格失败关闭**（Rust [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) 与 JVM [ApiKeyCipher.kt](../../core/repository/src/main/java/com/mine/mio/core/repository/security/ApiKeyCipher.kt) / [KeystoreApiKeyCipher.kt](../../platform/android/repository-android/src/main/java/com/mine/mio/core/repository/security/KeystoreApiKeyCipher.kt) 加密失败一律抛错拒绝回退明文）；Rust `server_setting` 中 `vercel_gateway_api_key` 与 `hanime_cookie` 已统一走 `enc:v1:` 透明加密读写。
- **Android 单进程 FFI 与内存收缩**：[android_jni.rs](../../core-rs/crates/mio-ffi/src/android_jni.rs) 以单调句柄表（`ACTIVE_SERVERS`）避免 ARM64 指针标签异常，支持分目录 `databases_dir` 打开 3 库并通过 `nativeTrimMemory` 触发 `PRAGMA shrink_memory`、驱逐空闲 QuickJS 与裁剪内存终态 Run；[MioApp.kt](../../app/src/main/java/com/mine/mio/MioApp.kt) 已按 Android `ComponentCallbacks2` 分级正确区分轻度（`RUNNING_LOW`/`UI_HIDDEN`/`BACKGROUND`）与激进（`RUNNING_CRITICAL`/`MODERATE`/`COMPLETE`）内存收缩。

---

## 2. 一致性备份与恢复（双向流式 ZIP v3）

- 已彻底移除旧版 `.mcb` 密码加密包，双核均采用 `manifest.json`（`formatVersion = 3`）+ SQLite 一致性快照 + **`PRAGMA integrity_check`** 完整表/索引校验，并完全打通**双向跨核互导**：
  - **JVM**（[DataBackupRepositoryImpl.kt](../../core/backup/src/main/java/com/mine/mio/core/backup/DataBackupRepositoryImpl.kt) · [RestoreStateMachine.kt](../../core/backup/src/main/java/com/mine/mio/core/backup/RestoreStateMachine.kt) · [ZipGuard.kt](../../core/backup/src/main/java/com/mine/mio/core/backup/ZipGuard.kt) · [DbSnapshot.kt](../../core/backup/src/main/java/com/mine/mio/core/backup/DbSnapshot.kt)）：独占 `MaintenanceGate` → `wal_checkpoint(TRUNCATE)` 快照 4 库 + `PRAGMA integrity_check` → 流式打包分区 → 恢复时经 `ZipGuard`（兼容 `databases/` / `config` / `files/skills` 与省略空段）+ 4 相位回滚日志状态机 + 恢复后自动暂停视频/生图任务。
  - **Rust**（[backup.rs](../../core-rs/crates/mio-session/src/backup.rs) · [backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs) · [ops.rs](../../core-rs/crates/mio-server/src/routes/ops.rs)）：`VACUUM INTO` 快照 3 库 + `PRAGMA integrity_check`（临时快照落在源库同级可写目录并配 RAII `Drop` 清理）→ 64 KiB 流式 ZIP 导出与导入（支持最高 **`1 GiB`** 备份包，使用统一 `SectionHasher` 与空段 `SHA256("")` 语义、正确归类 `files/videos/works/`）；校验通过后自动暂停已恢复的 `video_task`/ComfyUI/创作任务，并通过**回滚日志（`apply_staged_files_with_rollback`）**保障落位失败原子还原。*注：主密钥文件不随包导出，换机恢复后 `enc:v1:` 密文需重填。*

---

## 3. 客户端多节点四层隔离模型（L0–L3）与路由对齐

| 层级 | 范围 | 生命周期与隔离规则 | 权威源码落点 |
|---|---|---|---|
| **L0（跨节点共享）** | 纯内容哈希 + 版本戳派生物（语法高亮、图片比例缓存） | 唯一允许跨 `nodeId` 共享的层；严禁含任何实体 ID | [WeightedLruCache.kt](../../core/model/src/main/java/com/mine/mio/core/model/cache/WeightedLruCache.kt) |
| **L1（节点内存态）** | `BackendRouter`、`NodeCacheScope`、`RemoteFlowRegistry`（LRU `64`）、单一 SSE 连接（`2048`/订阅者合并队列） | 切节点立即销毁旧作用域、断开旧 SSE，不清旧磁盘 | [BackendRouter.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouter.kt) · [RemoteFlowRegistry.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteFlowRegistry.kt) · [ServerEventStream.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/ServerEventStream.kt) |
| **L2（节点磁盘缓存）** | 按 `nodeId` 隔离的 SWR 快照（元数据 `30d` TTL，会话消息 LRU `12` / `6 MiB`，即 `DEFAULT_MAX_SWR_SESSIONS = 12`、`DEFAULT_MAX_SESSION_BYTES = 6 MiB`） | 全部经 `NodeStorageLayout(nodeId)` 申请路径（[RemoteMioClientFactory.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteMioClientFactory.kt) 全部 7 类二进制媒体缓存已收口进 `nodes/<id>/blobs/`）；删节点级联清根 | [NodeStorageLayout.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/remote/NodeStorageLayout.kt) · [RemoteNodeSnapshotStore.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteNodeSnapshotStore.kt) |
| **L3（权威真相）** | 节点服务端 SQLite + 媒体/工作区文件 + 客户端本机按节点分桶的 UI 偏好与加密节点凭据 | 派生物永不回写真相 | [DesktopServerNodeStore.kt](../../core/assembly/src/main/java/com/mine/mio/core/assembly/DesktopServerNodeStore.kt) |

- **双核 HTTP 路由覆盖实态**（唯一机器清单见 [full_surface_registry.json](../specs/full_surface_registry.json)）：Rust `mio-server` 共登记 **279** 条规范路径路由，其中 **263** 条为双核互通（`shared-dual-core`），**16** 条为 Rust 核独有（`rust-core-endpoint`：Web 锁屏鉴权 `/auth/*`×4、`/automations/tick`、调试工具桥 `/debug/tools*`×2、`/flow/stream`、MCP `/mcp-runtime/{get-skill,read-directory}`×2、Shadow-Git 快照 `/sessions/{id}/checkpoints*`×2、`/sessions/{id}/stream`、统一技能目录 `/skills/catalog`、工作区钩子 `/workspaces/{id}/hooks*`×2；客户端直连 JVM 服务端请求这些端点时会返回 `404`）。
