> **状态**：CANONICAL · **最后核对**：2026-12-21 · **覆盖范围**：三库 26 表 239 列、Room v1→v2 幂等迁移、`enc:v1:` 加密、128 KiB 外部 Blob、ZIP v3 备份恢复回滚与多节点 `nodeId` 隔离

# 三库存储架构、加密迁移、ZIP v3 备份与多节点隔离

核心源码：[schema.rs](../../core-rs/crates/mio-db/src/schema.rs) · [cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs) · [blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs) · [backup.rs](../../core-rs/crates/mio-session/src/backup.rs) · [backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs) · [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)

---

## 一、三库布局与黄金列契约（26 张表 / 239 列，严禁静默清库）

Mio 的持久化状态严格拆分到 3 个独立 WAL 模式 SQLite 数据库（受 `contractGate` 逐表逐列比对 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)）：

| 数据库 | 默认路径 | 表数 | 职责范围 |
|---|---|---:|---|
| **`mio.db`** | `<data_dir>/databases/mio.db` *(兼容旧 `<data_dir>/mio.db`)* | **19** | `provider`、`model`、`assistant`、`session`、`message`、`message_part`、`agent_config`、`session_permission`、`presets`、`preset_entries`、`regex_groups`、`regex_scripts`、`mcp_server`、`automation_tasks`、`automation_round_cursors`、`run_terminal`、`server_setting`、`media_profile`、`video_task` |
| **`knowledge.db`** | `<data_dir>/databases/knowledge.db` | **4** *(+ FTS5)* | `knowledge_base`、`knowledge_document`、`knowledge_document_source`、`knowledge_chunk` + 虚拟表 `knowledge_chunk_fts5` |
| **`memory.db`** | `<data_dir>/databases/memory.db` | **3** | `memory_file`、`memory_progress`、`memory_changes` |

### 数据库迁移铁律（Room v1 → v2 幂等升级）
- `mio.db` 启用 `PRAGMA journal_mode = WAL; foreign_keys = ON; busy_timeout = 5000;`；
- 禁止任何破坏性 `DROP TABLE` 或静默重建；schema 变更必须写正式幂等 `Migration` 并由单测 `schema_golden_and_pbt.rs`（实库 `PRAGMA table_info` 对照黄金列）验证；
- `MioDb` 所有 SQLite 操作通过 `run_blocking` 下沉 `tokio::task::spawn_blocking`，不阻塞 Tokio 异步工作线程。

---

## 二、静态加密 (`enc:v1:`) 与 128 KiB 外部 Blob 外置

1. **`ApiKeyCipher` 静态加密（[cipher.rs](../../core-rs/crates/mio-db/src/cipher.rs)）**：
   - 密文格式：`enc:v1:<base64(iv12 || ciphertext || tag16)>`（AES-256-GCM）；
   - 密钥链优先级：Windows DPAPI `master.key.dpapi` / Android Keystore 桥 / Unix `0600` 密钥文件（兼容读取历史 JVM `keys/provider-api.key` 与 `api_key.key`，明文历史值兼容透传）；
   - **安全防毁守卫**：若主密钥文件已存在但损坏或不可解密，直接 Fail-Closed 报错拒写，绝不静默生成新密钥导致历史全部密文报废；
   - 覆盖范围：`provider.api_key`、`media_profile.sealedKey`、`tool_settings`（Vercel Key / Hanime Cookie / MCP OAuth Tokens）、`r2_settings.json`（R2 AK/SK）与 `comfy_jobs_meta.json`。
2. **`MessagePartBlobStore`（[blob_store.rs](../../core-rs/crates/mio-db/src/blob_store.rs)）**：
   - 单条 `message_part` 文本超过 **`131,072` 字符（128 KiB）** 时，自动按内容哈希写入 `<data_dir>/part_blobs/<sha256>.utf8`，数据库仅存哨兵字符串 `mio-blob://v1/<sha256>`，避免大文本拖慢 SQLite B-Tree 扫描；
   - `prune_unreferenced_blobs()` 仅清理无任何 `message_part` 引用且距修改时间 **≥ 60 秒**的孤儿文件（防误删在飞流式写入）。

---

## 三、ZIP v3 一致性备份与冷启原子恢复回滚

源码：[backup.rs](../../core-rs/crates/mio-session/src/backup.rs) · [backup_restore.rs](../../core-rs/crates/mio-session/src/backup_restore.rs)

1. **导出流程（全局 `backup_lock` 互斥）**：
   - 对三库执行 **`VACUUM INTO`** 在线快照 + **`PRAGMA integrity_check`**，提取 `user_version` 与 `room_master_table.identity_hash`；
   - 覆盖 24 个 `BACKUP_DIRS` 与 5 个 `BACKUP_TOP_FILES`（按 `SectionHasher` `rel\0 + be64(len) + bytes` 算各节 SHA-256）；
   - 条目 0 必为 `manifest.json`（`formatVersion = 3`），全过程流式 64 KiB 打包，支持 `/backup/cancel` 协作取消。
2. **两阶段安全导入与回滚**：
   - **在线暂存（绝不碰打开中的 SQLite）**：流式限 `1 GiB`，防 Zip-Bomb（≤50k 项、单文件 ≤256 MiB、拒软链与大小写碰撞），校验全库 `integrity_check` 与全节 SHA-256，把恢复中的媒体任务置暂停后写 `.pending_restore/ready.json` 返回 `NeedsRestart`；
   - **冷启开库前原子切换**：`mio-server/src/main.rs` 与 `mio-ffi/src/lib.rs` 在打开数据库前调 `apply_pending_restore_before_open`，先把原文件及 `-wal`/`-shm` 备份进 `.mio-restore-rollback-*`，任一 IO 失败即逆序全量回滚。
3. **已知 2 处备份缺口**：
   - `backup.rs:48` `BACKUP_DIRS` 误写 `"todo"` 而非真实目录 `"todos"`（导致会话任务清单漏备份）；
   - `pause_restored_media_jobs_in_stage` 漏暂停 `creation/comfy_jobs.json`。

---

## 四、多节点 `nodeId` 绝对隔离红线

除纯内容哈希缓存（L0）外，**一切客户端状态、缓存、SWR 快照、滚动位、本地存储键、SSE 流与运行态必须按 `nodeId` 严格隔离**：
- 切节点 / 断连 / 删节点 / 401 时，Desktop `registerNodeScopeReset()` 与 Android `BackendRouter.switchGeneration` 同步清空节点域 Store，配合 `epochGuard` / `useClientScope` 拦截在飞旧节点响应，杜绝跨节点数据串台。
