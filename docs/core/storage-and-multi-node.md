> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：三库 26 表 239 列结构、幂等迁移、`enc:v1:` 静态加密、128 KiB 外部 Blob、ZIP v3 备份恢复与多节点 `nodeId` 隔离

# 三库存储、静态加密、ZIP v3 备份与多节点隔离

核心源码：[schema.rs](../../core-rs/crates/mio-db/src/schema.rs) · [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) · [blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs) · [backup.rs](../../core-rs/crates/mio-session/src/backup.rs) · [backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs) · [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)

---

## 1. 三库布局与列结构契约（26 张表 / 239 列）

Mio 的业务持久化状态拆分在 3 个独立的 WAL 模式 SQLite 数据库中，由 `contractGate` 逐表逐列比对 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)：

| 数据库 | 默认路径 | 表数 | 包含表 |
|---|---|---:|---|
| `mio.db` | `<data_dir>/databases/mio.db`（兼容旧路径 `<data_dir>/mio.db`） | 19 | `provider`、`model`、`assistant`、`session`、`message`、`message_part`、`agent_config`、`session_permission`、`presets`、`preset_entries`、`regex_groups`、`regex_scripts`、`mcp_server`、`automation_tasks`、`automation_round_cursors`、`run_terminal`、`server_setting`、`media_profile`、`video_task` |
| `knowledge.db` | `<data_dir>/databases/knowledge.db` | 4（+ FTS5） | `knowledge_base`、`knowledge_document`、`knowledge_document_source`、`knowledge_chunk` + 虚拟表 `knowledge_chunk_fts5` |
| `memory.db` | `<data_dir>/databases/memory.db` | 3 | `memory_file`、`memory_progress`、`memory_changes` |

### 数据库迁移规则（Room v1 → v2 幂等升级）
- `mio.db` 连接固定启用 `PRAGMA journal_mode = WAL; foreign_keys = ON; busy_timeout = 5000;`。
- 禁止使用破坏性 `DROP TABLE` 或静默重建数据库；所有表结构变更必须编写幂等 `Migration`，并通过 `schema_golden_and_pbt.rs`（读取实库 `PRAGMA table_info` 对照 `sqlite_columns_golden.json`）单测校验。
- `MioDb` 的全部 SQLite 读写通过 `run_blocking` 投递至 `tokio::task::spawn_blocking`，不阻塞 Tokio 异步工作线程。

---

## 2. 静态加密（`enc:v1:`）与 128 KiB 外部 Blob 存储

### 2.1 `ApiKeyCipher` 静态加密（[cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs)）
- **密文格式**：`enc:v1:<base64(iv12 || ciphertext || tag16)>`（AES-256-GCM）。
- **宿主机密钥链**：按平台依次使用 Windows DPAPI（`master.key.dpapi`）、Android Keystore 桥接或 Unix `0600` 密钥文件；兼容读取历史 JVM `keys/provider-api.key`、`api_key.key` 以及未加密的历史明文值。
- **主密钥损坏保护**：若磁盘上的主密钥文件已存在但损坏或解密失败，`ApiKeyCipher` 直接按 Fail-Closed 报错并拒绝写入，不自动覆盖生成新密钥，以免历史密文无法恢复。
- **加密字段范围**：`provider.api_key`、`media_profile.sealedKey`、`tool_settings`（Vercel Key、Hanime Cookie、MCP OAuth Tokens）、`r2_settings.json`（R2 AK/SK）以及 `comfy_jobs_meta.json`。

### 2.2 `MessagePartBlobStore` 大文本外置（[blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs)）
- 单条 `message_part` 文本超过 131,072 字符（128 KiB）时，按内容哈希写入 `<data_dir>/part_blobs/<sha256>.utf8`，库内列仅保存哨兵引用 `mio-blob://v1/<sha256>`，避免大文本拖慢 SQLite B-Tree 扫描。
- `prune_unreferenced_blobs()` 仅清理无任何 `message_part` 引用且最后修改时间距今 ≥ 60 秒的孤儿文件，避免误删仍在流式写入中的新文件。

---

## 3. ZIP v3 在线备份与冷启动原子恢复

源码：[backup.rs](../../core-rs/crates/mio-session/src/backup.rs) · [backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs)

### 3.1 在线一致性导出（全局 `backup_lock` 互斥）
- 对三个 SQLite 库依次执行 `VACUUM INTO` 在线快照与 `PRAGMA integrity_check`，读取 `user_version` 与 `room_master_table.identity_hash`。
- 打包范围覆盖 24 个 `BACKUP_DIRS` 子目录与 5 个 `BACKUP_TOP_FILES` 顶层文件，使用 `SectionHasher`（`rel\0 + be64(len) + bytes`）计算各节 SHA-256。
- ZIP 条目 0 固定为 `manifest.json`（`formatVersion = 3`），全程按 64 KiB 缓冲流式写出，并支持通过 `/backup/cancel` 协作取消。

### 3.2 两阶段导入与失败回滚
1. **在线暂存校验**：上传流限制 1 GiB，内置 Zip-Bomb 防护（总条目 ≤ 50,000、单文件 ≤ 256 MiB、拒绝符号链接与大小写路径冲突）。在暂存目录完成全库 `integrity_check` 与全节 SHA-256 校验，将恢复包内的媒体任务置为暂停态后写入 `.pending_restore/ready.json`，向客户端返回 `NeedsRestart`（期间不改动已打开的运行期数据库）。
2. **冷启动开库前原子切换**：`mio-server/src/main.rs` 与 `mio-ffi/src/lib.rs` 在打开数据库前调用 `apply_pending_restore_before_open`，先将原文件及对应 `-wal` / `-shm` 移入 `.mio-restore-rollback-*` 备份目录，再逐项替换；任一步骤出现 I/O 错误即按逆序全量回滚。

### 3.3 已核实的备份缺口
- `backup.rs:48` 的 `BACKUP_DIRS` 当前登记为 `"todo"`，而实际目录名为 `"todos"`，导致会话任务清单文件未纳入备份。
- `pause_restored_media_jobs_in_stage` 尚未暂停 `creation/comfy_jobs.json` 中的 ComfyUI 作业。

---

## 4. 多节点 `nodeId` 状态隔离

除 L0 纯内容哈希缓存外，客户端全部状态、缓存、SWR 快照、列表滚动位置、本地存储键、SSE 连接与运行态 Store 均按 `nodeId` 隔离存储。

当发生切换节点、断开连接、删除节点或收到 HTTP `401` 时，桌面端 `registerNodeScopeReset()` 与 Android 端 `BackendRouter.switchGeneration` 同步清空当前节点域下的 Store，并由 `epochGuard` / `useClientScope` 丢弃旧节点尚未返回的在途响应，防止跨节点数据串写。
