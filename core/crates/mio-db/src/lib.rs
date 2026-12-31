pub mod blob_store;
pub mod cipher;
mod entities;
mod extras;
mod message_parts_write;
mod messages;
mod messages_reconcile;
mod messages_write;
mod presets;
pub mod schema;
mod sessions_db;
mod stats;
mod tools;
mod voice_profiles_db;
mod workspace_config_db;

pub use cipher::{ApiKeyCipher, KeyProtector};
pub use schema::{ROOM_IDENTITY_HASH, ROOM_SCHEMA_VERSION};
pub use workspace_config_db::SessionConfigOpError;
use crate::blob_store::{MessagePartBlobStore, DIR_NAME};
use mio_model::{
    Assistant, AutomationTask, ChatMessage, ChatMessagePart, ChatSession, McpServer, ModelInfo,
    Provider, RegexGroup, RegexScript, SelectionDto, SessionPermission, SessionTimeline,
    SetSelectionDto, TavernPreset, TimelineWindow, TimelineWindowRequest, VideoTaskDto,
    WorkspaceConfigDto,
};
use rusqlite::{Connection, OpenFlags};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use thiserror::Error;

#[derive(Debug, Error)]
pub enum DbError {
    #[error("sqlite error: {0}")]
    Sqlite(#[from] rusqlite::Error),
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
    #[error("database lock poisoned")]
    Poisoned,
    #[error("blocking db task cancelled: {0}")]
    Join(String),
    #[error("{0}")]
    Rejected(String),
}

#[derive(Clone)]
pub struct MioDb {
    path: PathBuf,
    conn: Arc<Mutex<Connection>>,
    blob_store: Option<MessagePartBlobStore>,
    cipher: ApiKeyCipher,
}

impl MioDb {
    /// 打开或初始化 `<db_path>`，并自动挂接溢出分片目录 `<data_root>/part_blobs` 与密钥库。
    pub fn open(db_path: impl AsRef<Path>) -> Result<Self, DbError> {
        Self::open_with_protector(db_path, None)
    }

    /// 带平台级主密钥保护器（Windows DPAPI / Android Keystore）打开数据库。
    pub fn open_with_protector(
        db_path: impl AsRef<Path>,
        protector: Option<Arc<dyn KeyProtector>>,
    ) -> Result<Self, DbError> {
        let path = db_path.as_ref().to_path_buf();
        let data_root = path
            .parent()
            .and_then(|p| {
                if p.file_name().and_then(|n| n.to_str()) == Some("databases") {
                    p.parent()
                } else {
                    Some(p)
                }
            })
            .unwrap_or_else(|| Path::new("."))
            .to_path_buf();
        let blob_root = data_root.join(DIR_NAME);
        let key_dir = data_root.join("no-backup");
        Self::open_with_paths(path, blob_root, key_dir, protector)
    }

    /// 显式指定数据库文件路径、溢出分片目录（`part_blobs`）与密钥目录打开数据库。
    /// Android 端 `mio.db` 位于 `/data/data/<pkg>/databases/mio.db`，而 `part_blobs` 位于
    /// `/data/data/<pkg>/files/part_blobs`，使用本方法可与 JVM Room 共享完全相同的路径。
    pub fn open_with_paths(
        db_path: impl AsRef<Path>,
        blob_root: impl AsRef<Path>,
        key_dir: impl AsRef<Path>,
        protector: Option<Arc<dyn KeyProtector>>,
    ) -> Result<Self, DbError> {
        let path = db_path.as_ref().to_path_buf();
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let conn = Connection::open_with_flags(
            &path,
            OpenFlags::SQLITE_OPEN_READ_WRITE | OpenFlags::SQLITE_OPEN_CREATE,
        )?;
        schema::apply_pragmas(&conn)?;
        schema::ensure_core_schema(&conn)?;

        Ok(Self {
            path,
            conn: Arc::new(Mutex::new(conn)),
            blob_store: Some(MessagePartBlobStore::new(blob_root.as_ref())),
            cipher: ApiKeyCipher::open(key_dir.as_ref().to_path_buf(), protector),
        })
    }

    pub fn open_in_memory() -> Result<Self, DbError> {
        let conn = Connection::open_in_memory()?;
        schema::apply_pragmas(&conn)?;
        schema::ensure_core_schema(&conn)?;
        Ok(Self {
            path: PathBuf::from(":memory:"),
            conn: Arc::new(Mutex::new(conn)),
            blob_store: None,
            cipher: ApiKeyCipher::in_memory(),
        })
    }

    pub fn cipher(&self) -> &ApiKeyCipher {
        &self.cipher
    }

    /// 主动释放 SQLite 页缓存（供 Android `onTrimMemory` 与内存压力回收调用）。
    pub fn shrink_memory(&self) {
        if let Ok(conn) = self.conn.lock() {
            let _ = conn.execute_batch("PRAGMA shrink_memory;");
        }
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    /// 异步安全包装：所有数据库阻塞操作统一下放 `tokio::task::spawn_blocking`，绝不阻塞异步工作线程。
    pub async fn run_blocking<F, T>(&self, f: F) -> Result<T, DbError>
    where
        F: FnOnce(&MioDb) -> Result<T, DbError> + Send + 'static,
        T: Send + 'static,
    {
        let db = self.clone();
        tokio::task::spawn_blocking(move || f(&db))
            .await
            .map_err(|e| DbError::Join(e.to_string()))?
    }

    pub(crate) fn with_conn<T>(
        &self,
        f: impl FnOnce(&Connection) -> Result<T, DbError>,
    ) -> Result<T, DbError> {
        let conn = self.conn.lock().map_err(|_| DbError::Poisoned)?;
        f(&conn)
    }

    // ---- Providers ----
    pub fn list_providers(&self) -> Result<Vec<Provider>, DbError> {
        self.with_conn(|c| entities::list_providers(c, &self.cipher))
    }
    pub fn get_provider(&self, id: &str) -> Result<Option<Provider>, DbError> {
        self.with_conn(|c| entities::get_provider(c, id, &self.cipher))
    }
    pub fn upsert_provider(&self, provider: &Provider) -> Result<(), DbError> {
        self.with_conn(|c| entities::upsert_provider(c, provider, &self.cipher))
    }
    pub fn delete_provider(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| entities::delete_provider(c, id))
    }
    pub fn reorder_providers(&self, ids: &[String]) -> Result<(), DbError> {
        self.with_conn(|c| entities::reorder_providers(c, ids))
    }

    // ---- Models ----
    pub fn list_models(&self, provider_id: Option<&str>) -> Result<Vec<ModelInfo>, DbError> {
        self.with_conn(|c| entities::list_models(c, provider_id))
    }
    pub fn get_model(&self, id: &str) -> Result<Option<ModelInfo>, DbError> {
        self.with_conn(|c| entities::get_model(c, id))
    }
    pub fn upsert_model(&self, model: &ModelInfo) -> Result<ModelInfo, DbError> {
        self.with_conn(|c| entities::upsert_model(c, model))
    }
    pub fn delete_model(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| entities::delete_model(c, id))
    }

    // ---- Assistants ----
    pub fn list_assistants(&self) -> Result<Vec<Assistant>, DbError> {
        self.with_conn(entities::list_assistants)
    }
    pub fn get_assistant(&self, id: &str) -> Result<Option<Assistant>, DbError> {
        self.with_conn(|c| entities::get_assistant(c, id))
    }
    pub fn upsert_assistant(&self, assistant: &Assistant) -> Result<(), DbError> {
        self.with_conn(|c| entities::upsert_assistant(c, assistant))
    }
    pub fn delete_assistant(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| entities::delete_assistant(c, id))
    }
    pub fn copy_assistant(&self, id: &str) -> Result<Option<Assistant>, DbError> {
        self.with_conn(|c| entities::copy_assistant(c, id))
    }
    pub fn session_ids_of_assistant(&self, id: &str) -> Result<Vec<String>, DbError> {
        self.with_conn(|c| entities::session_ids_of_assistant(c, id))
    }

    // ---- Sessions / Config / Selection ----
    pub fn list_sessions(
        &self,
        assistant_id: Option<&str>,
        parent_session_id: Option<&str>,
    ) -> Result<Vec<ChatSession>, DbError> {
        self.with_conn(|c| sessions_db::list_sessions(c, assistant_id, parent_session_id))
    }
    pub fn get_session(&self, id: &str) -> Result<Option<ChatSession>, DbError> {
        self.with_conn(|c| sessions_db::get_session(c, id))
    }
    pub fn upsert_session(&self, session: &ChatSession) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::upsert_session(c, session))
    }
    pub fn collect_descendant_sessions(&self, seed_ids: &[String]) -> Result<Vec<String>, DbError> {
        self.with_conn(|c| sessions_db::collect_descendant_sessions(c, seed_ids))
    }
    pub fn delete_sessions(&self, ids: &[String]) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::delete_sessions(c, ids))
    }
    /// 清理已无任何 `message_part` 引用的孤儿溢出分片（仅清理 60 秒前落盘的 `.utf8` 文件，避免误删并发在写分片）。
    pub fn prune_unreferenced_blobs(&self) -> Result<usize, DbError> {
        let Some(ref store) = self.blob_store else {
            return Ok(0);
        };
        let active_hashes: std::collections::HashSet<String> = self.with_conn(|c| {
            let mut stmt = c.prepare(
                "SELECT content FROM message_part WHERE content LIKE 'mio-blob://v1/%'",
            )?;
            let mut set = std::collections::HashSet::new();
            let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
            for raw in rows.flatten() {
                if let Some(h) = blob_store::extract_blob_hash(&raw) {
                    set.insert(h);
                }
            }
            Ok(set)
        })?;
        let Ok(rd) = std::fs::read_dir(store.root_dir()) else {
            return Ok(0);
        };
        let now = std::time::SystemTime::now();
        let mut removed = 0usize;
        for entry in rd.flatten() {
            let path = entry.path();
            let Some(name) = path.file_name().and_then(|s| s.to_str()) else {
                continue;
            };
            let Some(hash) = name.strip_suffix(".utf8") else {
                continue;
            };
            if hash.len() != 64 || active_hashes.contains(hash) {
                continue;
            }
            let too_recent = path
                .metadata()
                .and_then(|m| m.modified())
                .ok()
                .and_then(|t| now.duration_since(t).ok())
                .is_some_and(|age| age.as_secs() < 60);
            if !too_recent && std::fs::remove_file(&path).is_ok() {
                removed += 1;
            }
        }
        Ok(removed)
    }
    pub fn rename_session(&self, id: &str, title: &str) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::rename_session(c, id, title))
    }
    pub fn set_session_assistant(&self, id: &str, assistant_id: Option<&str>) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::set_session_assistant(c, id, assistant_id))
    }
    pub fn set_sessions_pinned(&self, ids: &[String], pinned: bool) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::set_sessions_pinned(c, ids, pinned))
    }
    pub fn touch_session(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::touch_session(c, id))
    }
    pub fn reset_session_config(&self, session_id: &str) -> Result<bool, DbError> {
        self.with_conn(|c| {
            workspace_config_db::reset_session_config_to_workspace(c, session_id)
                .map(|opt| opt.is_some())
        })
    }
    pub fn get_workspace_config(&self, workspace_id: &str) -> Result<WorkspaceConfigDto, DbError> {
        self.with_conn(|c| workspace_config_db::get_effective_workspace_config(c, workspace_id))
    }
    pub fn put_workspace_config(
        &self,
        workspace_id: &str,
        patch: &serde_json::Value,
    ) -> Result<Result<WorkspaceConfigDto, String>, DbError> {
        self.with_conn(|c| workspace_config_db::put_workspace_config(c, workspace_id, patch))
    }
    pub fn reset_workspace_config(&self, workspace_id: &str) -> Result<WorkspaceConfigDto, DbError> {
        self.with_conn(|c| workspace_config_db::reset_workspace_config(c, workspace_id))
    }
    pub fn delete_workspace_config(&self, workspace_id: &str) -> Result<(), DbError> {
        self.with_conn(|c| workspace_config_db::delete_workspace_config(c, workspace_id))
    }
    pub fn put_session_config_materialized(
        &self,
        session_id: &str,
        patch: &serde_json::Value,
    ) -> Result<Result<serde_json::Value, SessionConfigOpError>, DbError> {
        self.with_conn(|c| workspace_config_db::put_session_config_materialized(c, session_id, patch))
    }
    pub fn branch_session(&self, source_id: &str) -> Result<Option<String>, DbError> {
        self.with_conn(|c| sessions_db::branch_session(c, source_id))
    }
    pub fn compute_usage_stats(&self) -> Result<mio_model::UsageStats, DbError> {
        self.with_conn(stats::compute_usage_stats)
    }
    pub fn compute_storage_stats(
        &self,
        image_count: i32,
        image_bytes: i64,
        document_count: i32,
        document_bytes: i64,
    ) -> Result<mio_model::StorageStats, DbError> {
        self.with_conn(|c| {
            stats::compute_storage_stats(c, image_count, image_bytes, document_count, document_bytes)
        })
    }
    pub fn get_session_config(&self, session_id: &str) -> Result<Option<serde_json::Value>, DbError> {
        self.with_conn(|c| sessions_db::get_agent_config(c, "SESSION", session_id))
    }
    pub fn put_session_config(&self, session_id: &str, value: &serde_json::Value) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::put_agent_config(c, "SESSION", session_id, value))
    }
    pub fn get_global_config(&self) -> Result<serde_json::Value, DbError> {
        self.with_conn(sessions_db::get_global_config)
    }
    pub fn put_global_config(&self, value: &serde_json::Value) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::put_agent_config(c, "GLOBAL", "", value))
    }
    pub fn get_selection(&self) -> Result<SelectionDto, DbError> {
        self.with_conn(sessions_db::get_selection)
    }
    pub fn update_selection(&self, req: &SetSelectionDto) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::update_selection(c, req))
    }

    // ---- Shared server_setting key-value store (1:1 aligned with JVM Room ServerSettingEntity) ----
    pub fn get_server_setting(&self, namespace: &str, key: &str) -> Result<Option<String>, DbError> {
        self.with_conn(|c| sessions_db::get_server_setting(c, namespace, key))
    }
    pub fn list_server_settings(&self, namespace: &str) -> Result<Vec<(String, String)>, DbError> {
        self.with_conn(|c| sessions_db::list_server_settings(c, namespace))
    }
    pub fn upsert_server_setting(
        &self,
        namespace: &str,
        key: &str,
        value: &str,
    ) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::upsert_server_setting(c, namespace, key, value))
    }
    pub fn upsert_server_settings_batch(
        &self,
        namespace: &str,
        entries: &[(&str, &str)],
    ) -> Result<(), DbError> {
        self.with_conn(|c| {
            let tx = c.unchecked_transaction()?;
            for &(k, v) in entries {
                sessions_db::upsert_server_setting(&tx, namespace, k, v)?;
            }
            tx.commit()?;
            Ok(())
        })
    }
    pub fn delete_server_setting(&self, namespace: &str, key: &str) -> Result<(), DbError> {
        self.with_conn(|c| sessions_db::delete_server_setting(c, namespace, key))
    }

    // ---- Messages & Timeline ----
    pub fn seed_greeting(
        &self,
        session_id: &str,
        texts: &[String],
        selected_index: usize,
        created_at: i64,
    ) -> Result<Option<ChatMessage>, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| {
            messages_write::seed_greeting(c, session_id, texts, selected_index, created_at, bs)
        })
    }
    pub fn has_any_message(&self, session_id: &str) -> Result<bool, DbError> {
        self.with_conn(|c| messages::has_any_message(c, session_id))
    }
    pub fn has_user_message(&self, session_id: &str) -> Result<bool, DbError> {
        self.with_conn(|c| messages::has_user_message(c, session_id))
    }
    pub fn get_timeline(&self, session_id: &str) -> Result<SessionTimeline, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| messages::get_timeline(c, session_id, bs))
    }
    pub fn get_window(
        &self,
        session_id: &str,
        req: &TimelineWindowRequest,
    ) -> Result<TimelineWindow, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| messages::get_window(c, session_id, req, bs))
    }
    pub fn append_user(
        &self,
        session_id: &str,
        id: &str,
        parts: &[ChatMessagePart],
        source: &str,
    ) -> Result<ChatMessage, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| messages_write::append_user(c, session_id, id, parts, source, bs))
    }
    pub fn append_assistant(
        &self,
        session_id: &str,
        id: &str,
        parts: &[ChatMessagePart],
        model_id: Option<&str>,
        created_at: i64,
        finished_at: Option<i64>,
    ) -> Result<ChatMessage, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| {
            messages_write::append_assistant(c, session_id, id, parts, model_id, created_at, finished_at, bs)
        })
    }
    pub fn get_message(&self, message_id: &str) -> Result<Option<ChatMessage>, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| messages::get_message(c, message_id, bs))
    }
    pub fn get_message_session_id(&self, message_id: &str) -> Result<Option<String>, DbError> {
        self.with_conn(|c| messages::get_message_session_id(c, message_id))
    }
    pub fn update_tool_part_by_job_id(
        &self,
        session_id: &str,
        job_id: &str,
        next_status: mio_model::ToolCallStatus,
        append_summary: Option<&str>,
    ) -> Result<Option<String>, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| {
            messages_write::update_tool_part_by_job_id(
                c,
                session_id,
                job_id,
                next_status,
                append_summary,
                bs,
            )
        })
    }
    #[allow(clippy::too_many_arguments)]
    pub fn save_assistant_reply(
        &self,
        session_id: &str,
        id: &str,
        parts: &[ChatMessagePart],
        model_id: Option<&str>,
        created_at: i64,
        finished_at: Option<i64>,
        target_slot_id: Option<&str>,
        stats_json: &str,
    ) -> Result<(ChatMessage, Vec<String>), DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| {
            messages_write::save_assistant_reply(
                c,
                session_id,
                id,
                parts,
                model_id,
                created_at,
                finished_at,
                target_slot_id,
                stats_json,
                bs,
            )
        })
    }
    pub fn versions_of(&self, message_id: &str) -> Result<Vec<String>, DbError> {
        self.with_conn(|c| messages::versions_of(c, message_id))
    }
    pub fn list_message_versions(&self, message_id: &str) -> Result<Vec<ChatMessage>, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| messages::list_message_versions(c, message_id, bs))
    }
    pub fn select_version(&self, message_id: &str) -> Result<bool, DbError> {
        self.with_conn(|c| messages_write::select_version(c, message_id))
    }
    pub fn edit_message(
        &self,
        message_id: &str,
        parts: &[ChatMessagePart],
    ) -> Result<Option<ChatMessage>, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| messages_write::edit_message(c, message_id, parts, bs))
    }
    pub fn delete_message(&self, message_id: &str) -> Result<(), DbError> {
        self.with_conn(|c| messages_write::delete_message(c, message_id))
    }
    pub fn reset_after(&self, message_id: &str) -> Result<(), DbError> {
        self.with_conn(|c| messages_write::reset_after(c, message_id))
    }
    pub fn reset_from(&self, message_id: &str) -> Result<(), DbError> {
        self.with_conn(|c| messages_write::reset_from(c, message_id))
    }
    pub fn unfold_summary(&self, summary_id: &str) -> Result<(), DbError> {
        self.with_conn(|c| messages_write::unfold_summary(c, summary_id))
    }
    #[allow(clippy::too_many_arguments)]
    pub fn insert_summary_after(
        &self,
        session_id: &str,
        id: &str,
        part: &ChatMessagePart,
        model_id: Option<&str>,
        created_at: i64,
        after_message_id: &str,
    ) -> Result<ChatMessage, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| {
            messages_write::insert_summary_after(
                c,
                session_id,
                id,
                part,
                model_id,
                created_at,
                after_message_id,
                bs,
            )
        })
    }
    #[allow(clippy::too_many_arguments)]
    pub fn save_assistant_reply_if_session_exists(
        &self,
        session_id: &str,
        id: &str,
        parts: &[ChatMessagePart],
        model_id: Option<&str>,
        created_at: i64,
        finished_at: Option<i64>,
        target_slot_id: Option<&str>,
        stats_json: &str,
    ) -> Result<Option<(ChatMessage, Vec<String>)>, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| {
            if sessions_db::get_session(c, session_id)?.is_none() {
                return Ok(None);
            }
            messages_write::save_assistant_reply(
                c, session_id, id, parts, model_id, created_at, finished_at, target_slot_id, stats_json, bs,
            )
            .map(Some)
        })
    }
    pub fn is_attachment_referenced(&self, path: &str) -> Result<bool, DbError> {
        self.with_conn(|c| messages::is_attachment_referenced(c, path))
    }
    pub fn reconcile_unfinished_assistant_messages(&self, now_ms: i64) -> Result<usize, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| messages_write::reconcile_unfinished_assistant_messages(c, now_ms, bs))
    }
    pub fn reconcile_unfinished_assistant_messages_with_resumable(
        &self,
        now_ms: i64,
        extra_resumable_job_ids: &std::collections::HashSet<String>,
    ) -> Result<usize, DbError> {
        let bs = self.blob_store.as_ref();
        self.with_conn(|c| {
            messages_write::reconcile_unfinished_assistant_messages_with_resumable(
                c,
                now_ms,
                extra_resumable_job_ids,
                bs,
            )
        })
    }

    // ---- Presets & Regex ----
    pub fn list_presets(&self) -> Result<Vec<TavernPreset>, DbError> {
        self.with_conn(presets::list_presets)
    }
    pub fn get_preset(&self, id: &str) -> Result<Option<TavernPreset>, DbError> {
        self.with_conn(|c| presets::get_preset(c, id))
    }
    pub fn upsert_preset(&self, preset: &TavernPreset) -> Result<(), DbError> {
        self.with_conn(|c| presets::upsert_preset(c, preset))
    }
    pub fn upsert_preset_at(&self, preset: &TavernPreset, timestamp_ms: i64) -> Result<(), DbError> {
        self.with_conn(|c| presets::upsert_preset_at(c, preset, timestamp_ms))
    }
    pub fn delete_preset(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| presets::delete_preset(c, id))
    }
    pub fn ensure_preset_exists(&self, preset_id: &str) -> Result<Result<(), String>, DbError> {
        self.with_conn(|c| presets::ensure_preset_exists(c, preset_id))
    }
    pub fn validate_config_preset_ref(
        &self,
        map: &serde_json::Map<String, serde_json::Value>,
    ) -> Result<Result<(), String>, DbError> {
        let Some(val) = map.get("presetId") else {
            return Ok(Ok(()));
        };
        if val.is_null() {
            return Ok(Ok(()));
        }
        let Some(pid) = val.as_str() else {
            return Ok(Err("字段 'presetId' 必须是字符串".to_string()));
        };
        self.ensure_preset_exists(pid)
    }
    pub fn list_regex_groups(&self) -> Result<Vec<RegexGroup>, DbError> {
        self.with_conn(presets::list_regex_groups)
    }
    pub fn list_all_regex_groups(&self) -> Result<Vec<RegexGroup>, DbError> {
        self.with_conn(presets::list_all_regex_groups)
    }
    pub fn get_regex_group(&self, id: &str) -> Result<Option<RegexGroup>, DbError> {
        self.with_conn(|c| presets::get_regex_group(c, id))
    }
    pub fn create_regex_group(
        &self,
        name: &str,
        owner_assistant_id: Option<&str>,
    ) -> Result<String, DbError> {
        self.with_conn(|c| presets::create_regex_group(c, name, owner_assistant_id))
    }
    pub fn rename_regex_group(&self, id: &str, name: &str) -> Result<(), DbError> {
        self.with_conn(|c| presets::rename_regex_group(c, id, name))
    }
    pub fn delete_regex_group(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| presets::delete_regex_group(c, id))
    }
    pub fn list_global_regex_scripts(&self) -> Result<Vec<RegexScript>, DbError> {
        self.with_conn(presets::list_global_regex_scripts)
    }
    pub fn list_scoped_regex_scripts(&self) -> Result<Vec<RegexScript>, DbError> {
        self.with_conn(presets::list_scoped_regex_scripts)
    }
    pub fn list_regex_scripts_by_group(&self, group_id: &str) -> Result<Vec<RegexScript>, DbError> {
        self.with_conn(|c| presets::list_regex_scripts_by_group(c, group_id))
    }
    pub fn list_private_regex_scripts(&self, assistant_id: &str) -> Result<Vec<RegexScript>, DbError> {
        self.with_conn(|c| presets::list_private_regex_scripts(c, assistant_id))
    }
    pub fn get_regex_script(&self, id: &str) -> Result<Option<RegexScript>, DbError> {
        self.with_conn(|c| presets::get_regex_script(c, id))
    }
    pub fn upsert_regex_script(&self, script: &RegexScript) -> Result<(), DbError> {
        self.with_conn(|c| presets::upsert_regex_script(c, script))
    }
    pub fn delete_regex_script(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| presets::delete_regex_script(c, id))
    }

    // ---- MCP Servers & Session Permissions ----
    pub fn list_mcp_servers(&self) -> Result<Vec<McpServer>, DbError> {
        self.with_conn(tools::list_mcp_servers)
    }
    pub fn get_mcp_server(&self, id: &str) -> Result<Option<McpServer>, DbError> {
        self.with_conn(|c| tools::get_mcp_server(c, id))
    }
    pub fn upsert_mcp_server(&self, server: &McpServer) -> Result<(), DbError> {
        self.with_conn(|c| tools::upsert_mcp_server(c, server))
    }
    pub fn delete_mcp_server(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| tools::delete_mcp_server(c, id))
    }
    pub fn get_session_permission(&self, session_id: &str) -> Result<SessionPermission, DbError> {
        self.with_conn(|c| tools::get_session_permission(c, session_id))
    }
    pub fn set_session_permission(
        &self,
        session_id: &str,
        mode: SessionPermission,
        grant_id: Option<&str>,
    ) -> Result<(), DbError> {
        self.with_conn(|c| tools::set_session_permission(c, session_id, mode, grant_id))
    }

    // ---- Automation Tasks / Media Profiles / Video Tasks (Room v1 parity) ----
    pub fn list_automation_tasks(&self) -> Result<Vec<AutomationTask>, DbError> {
        self.with_conn(extras::list_automation_tasks)
    }
    pub fn upsert_automation_task(&self, task: &AutomationTask) -> Result<(), DbError> {
        self.with_conn(|c| extras::upsert_automation_task(c, task))
    }
    pub fn delete_automation_task(&self, id: &str) -> Result<bool, DbError> {
        self.with_conn(|c| extras::delete_automation_task(c, id))
    }
    pub fn list_media_profiles(&self, kind: &str) -> Result<Vec<(String, String)>, DbError> {
        self.with_conn(|c| extras::list_media_profiles(c, kind))
    }
    pub fn upsert_media_profile(
        &self,
        id: &str,
        kind: &str,
        payload_json: &str,
    ) -> Result<(), DbError> {
        self.with_conn(|c| extras::upsert_media_profile(c, id, kind, payload_json))
    }
    pub fn delete_media_profile(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| extras::delete_media_profile(c, id))
    }
    pub fn delete_media_profile_of_kind(&self, id: &str, kind: &str) -> Result<bool, DbError> {
        self.with_conn(|c| extras::delete_media_profile_of_kind(c, id, kind))
    }
    pub fn replace_media_profiles_of_kind(
        &self,
        kind: &str,
        items: &[(String, String)],
    ) -> Result<(), DbError> {
        self.with_conn(|c| extras::replace_media_profiles_of_kind(c, kind, items))
    }
    pub fn list_voice_profiles(&self) -> Result<Vec<serde_json::Value>, DbError> {
        self.with_conn(|c| voice_profiles_db::list_voice_profiles(c, &self.cipher))
    }
    pub fn replace_voice_profiles(&self, profiles: &[serde_json::Value]) -> Result<(), DbError> {
        self.with_conn(|c| voice_profiles_db::replace_voice_profiles(c, &self.cipher, profiles))
    }
    pub fn list_video_tasks(&self) -> Result<Vec<VideoTaskDto>, DbError> {
        self.with_conn(extras::list_video_tasks)
    }
    pub fn upsert_video_task(
        &self,
        task: &VideoTaskDto,
        profile_id: &str,
    ) -> Result<(), DbError> {
        self.with_conn(|c| extras::upsert_video_task(c, task, profile_id))
    }
    pub fn delete_video_task(&self, id: &str) -> Result<(), DbError> {
        self.with_conn(|c| extras::delete_video_task(c, id))
    }
    pub fn get_video_task_meta(&self, id: &str) -> Result<Option<(String, String)>, DbError> {
        self.with_conn(|c| extras::get_video_task_meta(c, id))
    }
    #[allow(clippy::too_many_arguments)]
    pub fn update_video_task_progress(
        &self,
        id: &str,
        remote_id: Option<&str>,
        phase: &str,
        detail: &str,
        updated: i64,
        duration_ms: i64,
        width: i32,
        height: i32,
        attempts: i32,
        next_at: Option<i64>,
    ) -> Result<(), DbError> {
        self.with_conn(|c| {
            extras::update_video_task_progress(
                c,
                id,
                remote_id,
                phase,
                detail,
                updated,
                duration_ms,
                width,
                height,
                attempts,
                next_at,
            )
        })
    }
    pub fn advance_automation_round_cursor(
        &self,
        task_id: &str,
        session_id: &str,
        turn_marker: &str,
        every: i32,
    ) -> Result<bool, DbError> {
        self.with_conn(|c| {
            extras::advance_automation_round_cursor(c, task_id, session_id, turn_marker, every)
        })
    }
    pub fn save_run_terminal(&self, run: &mio_model::RunViewDto) -> Result<(), DbError> {
        self.with_conn(|c| extras::save_run_terminal(c, run))
    }
    pub fn get_run_terminal(&self, run_id: &str) -> Result<Option<mio_model::RunViewDto>, DbError> {
        self.with_conn(|c| extras::get_run_terminal(c, run_id))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::{Modality, ModelType, ProviderKind, ProviderType, SessionType, TimelineWindowMode};
    use std::collections::BTreeSet;

    #[test]
    fn full_crud_and_message_timeline_roundtrip() {
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_provider(&Provider {
            id: "p1".into(),
            name: "OpenAI".into(),
            provider_type: ProviderType::OpenAI,
            base_url: "https://api.openai.com/v1".into(),
            api_key: "sk-test".into(),
            path: String::new(),
            enabled: true,
            kind: ProviderKind::Model,
            thinking_passback: true,
            protocol_config: String::new(),
        })
        .unwrap();

        let mut mods = BTreeSet::new();
        mods.insert(Modality::Text);
        mods.insert(Modality::Image);
        db.upsert_model(&ModelInfo {
            id: "m1".into(),
            wire_id: "gpt-5".into(),
            name: "GPT-5".into(),
            provider_id: "p1".into(),
            provider_name: String::new(),
            model_type: ModelType::Chat,
            input_modalities: mods.clone(),
            output_modalities: BTreeSet::from([Modality::Text]),
            context_tokens: 200_000,
            temperature: Some(0.7),
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: Some(8192),
        })
        .unwrap();

        db.upsert_assistant(&Assistant {
            id: "a1".into(),
            name: "Mio".into(),
            avatar: String::new(),
            description: "Rust Test".into(),
            personality: String::new(),
            scenario: String::new(),
            first_message: "Hello".into(),
            mes_examples: String::new(),
            alternate_greetings: vec!["Hi".into()],
        })
        .unwrap();

        db.upsert_session(&ChatSession {
            id: "s1".into(),
            title: "Rust Chat".into(),
            assistant_id: "a1".into(),
            model_id: None,
            created_at: 100,
            updated_at: 200,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: Some(serde_json::json!({"chatModelId": "m1"})),
            session_type: SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();

        assert!(!db.has_any_message("s1").unwrap());
        db.append_user(
            "s1",
            "u1",
            &[ChatMessagePart::Text {
                content: "你好 Rust".into(),
            }],
            "user",
        )
        .unwrap();
        db.append_assistant(
            "s1",
            "r1",
            &[
                ChatMessagePart::Thinking {
                    content: "思考中".into(),
                    created_at: 1000,
                    finished_at: Some(1200),
                    signature: Some("sig-1".into()),
                },
                ChatMessagePart::Text {
                    content: "你好，我是 Rust 真核！".into(),
                },
            ],
            Some("m1"),
            1000,
            Some(1500),
        )
        .unwrap();

        assert!(db.has_any_message("s1").unwrap());
        let tl = db.get_timeline("s1").unwrap();
        assert_eq!(tl.messages.len(), 2);
        assert_eq!(tl.messages[0].id, "u1");
        assert_eq!(tl.messages[1].parts.len(), 2);

        let win = db
            .get_window(
                "s1",
                &TimelineWindowRequest {
                    anchor_id: Some("r1".into()),
                    mode: TimelineWindowMode::Around,
                    last_id: None,
                    fallback_id: None,
                },
            )
            .unwrap();
        assert_eq!(win.timeline.messages.len(), 2);
        assert!(!win.has_older);
        assert_eq!(win.newer_count, 0);

        db.update_selection(&SetSelectionDto {
            model_id: Some("m1".into()),
            assistant_id: Some("a1".into()),
            session_id: Some("s1".into()),
        })
        .unwrap();
        let sel = db.get_selection().unwrap();
        assert_eq!(sel.session_id, "s1");
    }

    #[test]
    fn schema_matches_room_v2_exact_19_tables_and_identity_hash() {
        let db = MioDb::open_in_memory().unwrap();
        let (tables, version, hash, has_protocol_config) = db
            .with_conn(|c| {
                let mut stmt =
                    c.prepare("SELECT name FROM sqlite_master WHERE type='table'")?;
                let names: std::collections::BTreeSet<String> = stmt
                    .query_map([], |r| r.get(0))?
                    .collect::<Result<_, _>>()?;
                let ver: i32 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
                let hash: String = c.query_row(
                    "SELECT identity_hash FROM room_master_table WHERE id = 42",
                    [],
                    |r| r.get(0),
                )?;
                let mut p_stmt = c.prepare("PRAGMA table_info(`provider`)")?;
                let p_cols: std::collections::BTreeSet<String> = p_stmt
                    .query_map([], |r| r.get(1))?
                    .collect::<Result<_, _>>()?;
                Ok((names, ver, hash, p_cols.contains("protocol_config")))
            })
            .unwrap();
        assert_eq!(version, ROOM_SCHEMA_VERSION);
        assert_eq!(version, 2);
        assert_eq!(hash, ROOM_IDENTITY_HASH);
        assert_eq!(hash, "62485f9f0397afbaf26da30e16bfe513");
        assert!(has_protocol_config, "provider table must include protocol_config column");
        for expected in [
            "assistant",
            "provider",
            "model",
            "session",
            "agent_config",
            "message",
            "message_part",
            "mcp_server",
            "presets",
            "preset_entries",
            "regex_scripts",
            "regex_groups",
            "automation_tasks",
            "automation_round_cursors",
            "run_terminal",
            "video_task",
            "session_permission",
            "media_profile",
            "server_setting",
            "room_master_table",
        ] {
            assert!(tables.contains(expected), "missing table: {expected}");
        }
    }

    fn make_test_session(id: &str) -> ChatSession {
        ChatSession {
            id: id.into(),
            assistant_id: String::new(),
            title: "t".into(),
            model_id: None,
            created_at: 100,
            updated_at: 100,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        }
    }

    #[test]
    fn empty_target_slot_does_not_crash_on_null_min_max_aggregate() {
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_session(&make_test_session("s-slot")).unwrap();
        let (saved, versions) = db
            .save_assistant_reply(
                "s-slot",
                "m-new",
                &[ChatMessagePart::Text { content: "hi".into() }],
                None,
                100,
                Some(200),
                Some("nonexistent-slot-id"),
                "",
            )
            .expect("empty target_slot_id must create version 0 instead of InvalidColumnType(Null)");
        assert_eq!(saved.slot_id.as_deref(), Some("nonexistent-slot-id"));
        assert_eq!(saved.version_index, 0);
        assert_eq!(versions, vec!["m-new".to_string()]);
    }

    #[test]
    fn mcp_app_and_hook_parts_roundtrip_both_kotlin_untagged_and_rust_tagged_json() {
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_session(&make_test_session("s-parts")).unwrap();

        let mcp = ChatMessagePart::McpApp {
            server_id: "srv-1".into(),
            tool_name: "chart".into(),
            resource_uri: "ui://chart/1".into(),
            title: "Chart".into(),
            arguments: "{}".into(),
            result_json: "{\"ok\":true}".into(),
        };
        let hook = ChatMessagePart::Hook {
            hook_id: "h-1".into(),
            stage: "tool.before".into(),
            title: "Guard".into(),
            detail: "ok".into(),
            status: "completed".into(),
            duration_ms: Some(12),
            running: false,
        };
        db.save_assistant_reply(
            "s-parts",
            "m-rust",
            &[mcp.clone(), hook.clone()],
            None,
            100,
            Some(200),
            None,
            "",
        )
        .unwrap();

        // 1. 验证 Rust 落库 JSON 不含多余 "type" 字段（1:1 对齐 JVM MessagePartMapping.kt）
        let raw_contents: Vec<String> = db
            .with_conn(|c| {
                let mut st = c.prepare(
                    "SELECT content FROM message_part WHERE message_id = 'm-rust' ORDER BY part_index ASC",
                )?;
                let rows = st.query_map([], |r| r.get(0))?.collect::<Result<Vec<_>, _>>()?;
                Ok(rows)
            })
            .unwrap();
        assert_eq!(raw_contents.len(), 2);
        assert!(!raw_contents[0].contains("\"type\""), "mcp_app must be untagged: {}", raw_contents[0]);
        assert!(!raw_contents[1].contains("\"type\""), "hook must be untagged: {}", raw_contents[1]);

        // 2. 验证 Rust 读取新格式（无 type）正常还原
        let tl = db.get_timeline("s-parts").unwrap();
        assert_eq!(tl.messages[0].parts, vec![mcp.clone(), hook.clone()]);

        // 3. 验证 Rust 同样兼容读取旧版带 "type" 标签的行
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at)
                 VALUES ('m-legacy', 's-parts', 'Assistant', 'm-legacy', 1, 0, 1, '', 300)",
                [],
            )?;
            c.execute(
                "INSERT INTO message_part (id, message_id, type, part_index, content)
                 VALUES ('p-leg-1', 'm-legacy', 'mcp_app', 0, ?1), ('p-leg-2', 'm-legacy', 'hook', 1, ?2)",
                rusqlite::params![
                    serde_json::to_string(&mcp).unwrap(),
                    serde_json::to_string(&hook).unwrap(),
                ],
            )?;
            Ok(())
        })
        .unwrap();
        let legacy = db.get_message("m-legacy").unwrap().unwrap();
        assert_eq!(legacy.parts, vec![mcp, hook]);
    }

    #[test]
    fn session_list_and_get_backfill_workspace_cwd_and_binding_id_columns() {
        let db = MioDb::open_in_memory().unwrap();
        // 模拟 JVM 仅写 session 表列而未在 agent_config 中重复写入 workspaceCwd/workspaceBindingId
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO session (id, assistant_id, title, created_at, updated_at, pinned, session_type, depth, workspace_cwd, workspace_binding_id)
                 VALUES ('s-ws', NULL, 'WS', 1, 1, 0, 'MAIN', 0, 'D:/Projects/Mio', 'bind-9')",
                [],
            )?;
            Ok(())
        })
        .unwrap();

        let got = db.get_session("s-ws").unwrap().unwrap();
        let cfg = got.config.expect("workspace columns must backfill session.config");
        assert_eq!(cfg.get("workspaceCwd").and_then(|v| v.as_str()), Some("D:/Projects/Mio"));
        assert_eq!(cfg.get("workspaceBindingId").and_then(|v| v.as_str()), Some("bind-9"));

        let listed = db.list_sessions(None, None).unwrap();
        let item = listed.into_iter().find(|s| s.id == "s-ws").unwrap();
        let lcfg = item.config.unwrap();
        assert_eq!(lcfg.get("workspaceCwd").and_then(|v| v.as_str()), Some("D:/Projects/Mio"));
        assert_eq!(lcfg.get("workspaceBindingId").and_then(|v| v.as_str()), Some("bind-9"));
    }

    #[test]
    fn list_regex_scripts_by_group_supports_ungrouped_sentinel_id() {
        let db = MioDb::open_in_memory().unwrap();
        let named_gid = db.create_regex_group("Named", None).unwrap();
        db.upsert_regex_script(&RegexScript {
            id: "rx-named".into(),
            name: "NamedRule".into(),
            owner_assistant_id: None,
            group_id: Some(named_gid.clone()),
            scope: mio_model::RegexScope::Global,
            find_regex: "A".into(),
            replace_string: "B".into(),
            trim_strings: vec![],
            placement: vec![mio_model::RegexPlacement::AiOutput],
            disabled: false,
            min_depth: None,
            max_depth: None,
            sort_order: 0,
        })
        .unwrap();
        db.upsert_regex_script(&RegexScript {
            id: "rx-ungrouped".into(),
            name: "UngroupedRule".into(),
            owner_assistant_id: None,
            group_id: None,
            scope: mio_model::RegexScope::Global,
            find_regex: "X".into(),
            replace_string: "Y".into(),
            trim_strings: vec![],
            placement: vec![mio_model::RegexPlacement::AiOutput],
            disabled: false,
            min_depth: None,
            max_depth: None,
            sort_order: 1,
        })
        .unwrap();

        let ungrouped = db
            .list_regex_scripts_by_group(mio_model::UNGROUPED_REGEX_GROUP_ID)
            .unwrap();
        assert_eq!(ungrouped.len(), 1);
        assert_eq!(ungrouped[0].id, "rx-ungrouped");
        assert!(ungrouped[0].group_id.is_none());

        let named = db.list_regex_scripts_by_group(&named_gid).unwrap();
        assert_eq!(named.len(), 1);
        assert_eq!(named[0].id, "rx-named");
    }

    #[test]
    fn insert_summary_after_rejects_missing_or_cross_session_anchor() {
        let db = MioDb::open_in_memory().unwrap();
        for sid in ["s-sum-a", "s-sum-b"] {
            db.upsert_session(&ChatSession {
                id: sid.into(),
                title: sid.into(),
                assistant_id: String::new(),
                model_id: None,
                created_at: 1,
                updated_at: 1,
                pinned: false,
                parent_session_id: None,
                origin_message_id: None,
                config: None,
                session_type: SessionType::Main,
                depth: 0,
                dispatched_by_automation: false,
            })
            .unwrap();
        }
        db.append_user(
            "s-sum-a",
            "ua-1",
            &[ChatMessagePart::Text { content: "m1".into() }],
            "user",
        )
        .unwrap();
        db.append_user(
            "s-sum-a",
            "ua-2",
            &[ChatMessagePart::Text { content: "m2".into() }],
            "user",
        )
        .unwrap();
        db.append_user(
            "s-sum-b",
            "ub-1",
            &[ChatMessagePart::Text { content: "other".into() }],
            "user",
        )
        .unwrap();

        let summary_part = ChatMessagePart::Summary {
            content: "摘要".into(),
            folded_from_id: "ua-1".into(),
            folded_to_id: "ua-1".into(),
            created_at: 100,
        };

        // 反例 1：锚点消息已删除/不存在时必须返回 Rejected 错误，绝不静默追加到链尾
        let missing_err = db
            .insert_summary_after("s-sum-a", "sum-bad-1", &summary_part, None, 100, "ua-deleted")
            .unwrap_err();
        assert!(matches!(missing_err, DbError::Rejected(_)), "got {missing_err:?}");

        // 反例 2：锚点属于其他会话时同样拒绝写入
        let cross_err = db
            .insert_summary_after("s-sum-a", "sum-bad-2", &summary_part, None, 100, "ub-1")
            .unwrap_err();
        assert!(matches!(cross_err, DbError::Rejected(_)), "got {cross_err:?}");
        assert_eq!(db.get_timeline("s-sum-a").unwrap().messages.len(), 2);

        // 正例：同会话有效锚点精确插队在 ua-1 与 ua-2 之间
        let inserted = db
            .insert_summary_after("s-sum-a", "sum-ok", &summary_part, None, 100, "ua-1")
            .unwrap();
        assert_eq!(inserted.id, "sum-ok");
        let ids: Vec<String> = db
            .get_timeline("s-sum-a")
            .unwrap()
            .messages
            .into_iter()
            .map(|m| m.id)
            .collect();
        assert_eq!(ids, vec!["ua-1", "sum-ok", "ua-2"]);
    }
}
