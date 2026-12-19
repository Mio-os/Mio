# 存储基线、一致备份与多节点隔离架构

> **状态**：CANONICAL · **最后核对**：2026-12-20 · **覆盖范围**：Rust 真核 / Android & Desktop 外壳

本篇定义 Rust 唯一真核的 **SQLite 三库基线、凭据加密、流式 ZIP v3 一致备份、Android 单进程 FFI 内存收缩，以及客户端多节点 L0–L3 四层缓存隔离**（决策见 [ADR-0005](../adr/0005-multi-node-four-tier-isolation.md)，边界规则见 [architecture-rules.md](../guides/architecture-rules.md)）。

---

## 1. SQLite 三库清洁基线（受黄金契约机械锁死）

全仓零静默清库回退；三库统一 Pragma：`foreign_keys = ON`、`journal_mode = WAL`、`synchronous = NORMAL`、`busy_timeout = 5000`，26 表 238 列由 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 与 `contractGate` 机械锁死：

| 数据库文件 | 职责 | 权威源码落点 |
|---|---|---|
| **`mio.db`** | 核心业务库（服务商、模型、角色卡、会话、消息、部件、预设、正则、自动化、三层配置、权限、视频任务、服务设置等 19 表） | [mio-db/src/schema.rs](../../core-rs/crates/mio-db/src/schema.rs) · [entities.rs](../../core-rs/crates/mio-db/src/entities.rs) · [sessions_db.rs](../../core-rs/crates/mio-db/src/sessions_db.rs) · [messages.rs](../../core-rs/crates/mio-db/src/messages.rs) · [workspace_config_db.rs](../../core-rs/crates/mio-db/src/workspace_config_db.rs) |
| **`knowledge.db`** | 知识库元数据、文档分块与源码片（4 表 + 独立 `knowledge_chunk_fts5` 虚表） | [knowledge_schema.rs](../../core-rs/crates/mio-knowledge/src/knowledge_schema.rs) · [knowledge_db.rs](../../core-rs/crates/mio-knowledge/src/knowledge_db.rs) |
| **`memory.db`** | 全局 + 工作区两层长期记忆、变更审计与 `EXTRACT_CURSOR` 游标（3 表） | [memory_db.rs](../../core-rs/crates/mio-knowledge/src/memory_db.rs) |

- **用量与存储统计**：[mio-db/src/stats.rs](../../core-rs/crates/mio-db/src/stats.rs) 直接统计 `mio.db` 有效消息 Token 账本与磁盘目录占用（跳过 `native_state` 部件）。
- **敏感字段加密**：API Key、Vercel Key、Hanime Cookie、R2 凭据与 MCP OAuth 令牌统一经 [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) 以 `enc:v1:` AES-256-GCM 加密落盘，**严格失败关闭**（加密异常一律返回 `Err`，绝不回退明文或 `panic!()`）；支持多路径平滑读取历史主密钥（`keys/provider-api.key` → `api_key.key` → Windows DPAPI `master.key.dpapi` / Android Keystore）。
- **Android 单进程 FFI 与内存收缩**：[android_jni.rs](../../core-rs/crates/mio-ffi/src/android_jni.rs) 以单调句柄表（`ACTIVE_SERVERS`）避免 ARM64 指针标签异常，支持 `databases_dir` 分目录打开三库并通过 `nativeTrimMemory` 触发 `PRAGMA shrink_memory`、驱逐空闲 QuickJS 与裁剪内存终态 Run；[MioApp.kt](../../app/src/main/java/com/mine/mio/MioApp.kt) 按 `ComponentCallbacks2` 分级正确区分轻度（`RUNNING_LOW`/`UI_HIDDEN`/`BACKGROUND`）与激进（`RUNNING_CRITICAL`/`MODERATE`/`COMPLETE`）收缩。

---

## 2. 一致性备份与恢复（64 KiB 流式 ZIP v3）

采用纯标准未加密 ZIP v3（`manifest.json`，`formatVersion = 3`），彻底淘汰旧 `.mcb` 格式：
- **导出（[backup.rs](../../core-rs/crates/mio-session/src/backup.rs)）**：在受控数据同级目录经 `VACUUM INTO` 对三库拍摄一致性快照（配 RAII `Drop` 清理临时库）+ `PRAGMA integrity_check` 完整表/索引校验 → 64 KiB 流式写入 ZIP 并以 `SectionHasher` 计算各分区 SHA-256（空段统一 `SHA256("")`，视频创作正确归类 `files/videos/works/`）。
- **恢复（[backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs) · [ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs)）**：支持最高 **`1 GiB`** 流式上传（超限返 `413` 并清理临时文件；并发导入返 `409`）；路径规范化拒收 `..` / `.` 绕过与符号链接，强制执行恢复目标白名单（**严禁覆盖 `server.json` / `trusted_workspace_hooks.json`**）+ `PRAGMA integrity_check` + **回滚日志（`apply_staged_files_with_rollback`）**原子落位，恢复后自动暂停历史视频/ComfyUI 创作任务。*注：主密钥文件不随包导出，换机恢复后 `enc:v1:` 密文需重填。*

---

## 3. 客户端多节点四层隔离模型（L0–L3）

| 层级 | 范围 | 生命周期与隔离规则 | 权威源码落点 |
|---|---|---|---|
| **L0（跨节点共享）** | 纯内容哈希 + 版本戳派生物（语法高亮、图片比例缓存） | 唯一允许跨 `nodeId` 共享的层；严禁含任何实体 ID | [WeightedLruCache.kt](../../core/model/src/main/java/com/mine/mio/core/model/cache/WeightedLruCache.kt) |
| **L1（节点内存态）** | `BackendRouter`、`NodeCacheScope`、`RemoteFlowRegistry`（LRU `64`）、单一 SSE 连接、Desktop `nodeStore` / `chatStore` | 切节点立即销毁旧作用域、断开旧 SSE、推进缓存代次（如 `avatarCacheEpoch`），不清旧磁盘 | [BackendRouter.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouter.kt) · [RemoteFlowRegistry.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteFlowRegistry.kt) · [ServerEventStream.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/ServerEventStream.kt) · [nodeStore.ts](../../desktop/src/store/nodeStore.ts) |
| **L2（节点磁盘缓存）** | 按 `nodeId` 隔离的 SWR 快照（元数据 `30d` TTL，会话消息 LRU `12` / `6 MiB`）与 7 类二进制媒体缓存 | 全部经 `NodeStorageLayout(nodeId)` 落于 `nodes/<id>/blobs/`；删节点级联清根 | [NodeStorageLayout.kt](../../core/domain/src/main/java/com/mine/mio/core/domain/remote/NodeStorageLayout.kt) · [RemoteNodeSnapshotStore.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteNodeSnapshotStore.kt) · [RemoteMioClientFactory.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteMioClientFactory.kt) |
| **L3（权威真相）** | 节点服务端 SQLite 三库 + 媒体/工作区文件 + 客户端本机按节点分桶的 UI 偏好与加密节点凭据 | 派生物永不回写真相；UI 偏好隔离于 `:client:datastore` 与 Desktop `localStorage`/`IndexedDB` | [mio-db/src/lib.rs](../../core-rs/crates/mio-db/src/lib.rs) · [wallpaperStorage.ts](../../desktop/src/store/wallpaperStorage.ts) |

---

## 4. 功能文件簇映射表（Feature File-Cluster Map）

| 功能文件簇 | 核心文件落点 | 职责与关键不变量 |
|---|---|---|
| **Rust 核心数据库簇** | [mio-db/src/lib.rs](../../core-rs/crates/mio-db/src/lib.rs) · [schema.rs](../../core-rs/crates/mio-db/src/schema.rs) · [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) · [blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs) · [entities.rs](../../core-rs/crates/mio-db/src/entities.rs) · [presets.rs](../../core-rs/crates/mio-db/src/presets.rs) · [extras.rs](../../core-rs/crates/mio-db/src/extras.rs) · [voice_profiles_db.rs](../../core-rs/crates/mio-db/src/voice_profiles_db.rs) | 通过 `run_blocking` 将 SQLite 阻塞读写脱离 Tokio 线程；`blob_store` 外置超 128 KiB 消息部件；所有敏感凭据走 `cipher` 失败关闭加解密。 |
| **一致备份与清理簇** | [backup.rs](../../core-rs/crates/mio-session/src/backup.rs) · [backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs) · [routes/ops_backup.rs](../../core-rs/crates/mio-server/src/routes/ops_backup.rs) · [routes/sync.rs](../../core-rs/crates/mio-server/src/routes/sync.rs) | 提供流式备份/导入、孤儿存储扫描清理（`/storage/cleaner/*`）与附件保留/清扫（`/attachments/*`）。 |
| **多节点远程路由与缓存簇** | [BackendRouter.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/BackendRouter.kt) · [RemoteSessionHub.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteSessionHub.kt) · [RemoteNodeSnapshotStore.kt](../../core/remote/src/main/java/com/mine/mio/core/remote/RemoteNodeSnapshotStore.kt) · [httpTransport.ts](../../desktop/src/api/httpTransport.ts) · [assistantAvatar.ts](../../desktop/src/shared/media/assistantAvatar.ts) | 统一隔离多节点连接、SSE 订阅、SWR 缓存与异步资源代次，切节点零串台与零句柄/ObjectURL 泄漏。 |
