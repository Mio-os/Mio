use mio_model::{
    Assistant, ChatSession, Modality, ModelInfo, ModelType, Provider, ProviderKind, ProviderType,
    SessionType,
};
use rusqlite::{params, Connection, OpenFlags};
use std::collections::HashMap;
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
}

#[derive(Clone)]
pub struct MioDb {
    path: PathBuf,
    conn: Arc<Mutex<Connection>>,
}

impl MioDb {
    /// 打开或初始化 `<db_path>`（兼容现役 Room `MioDatabase` v3 表结构）。
    pub fn open(db_path: impl AsRef<Path>) -> Result<Self, DbError> {
        let path = db_path.as_ref().to_path_buf();
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let conn = Connection::open_with_flags(
            &path,
            OpenFlags::SQLITE_OPEN_READ_WRITE | OpenFlags::SQLITE_OPEN_CREATE,
        )?;
        Self::apply_pragmas(&conn)?;
        Self::ensure_core_schema(&conn)?;
        Ok(Self {
            path,
            conn: Arc::new(Mutex::new(conn)),
        })
    }

    pub fn open_in_memory() -> Result<Self, DbError> {
        let conn = Connection::open_in_memory()?;
        Self::apply_pragmas(&conn)?;
        Self::ensure_core_schema(&conn)?;
        Ok(Self {
            path: PathBuf::from(":memory:"),
            conn: Arc::new(Mutex::new(conn)),
        })
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    fn apply_pragmas(conn: &Connection) -> Result<(), DbError> {
        conn.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA foreign_keys = ON;
             PRAGMA busy_timeout = 5000;",
        )?;
        Ok(())
    }

    /// 仅当新库缺表时按 Room MioDatabase v3 对齐建表，绝不改动既有表结构或清数据。
    fn ensure_core_schema(conn: &Connection) -> Result<(), DbError> {
        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS assistant (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                avatar TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                personality TEXT NOT NULL DEFAULT '',
                scenario TEXT NOT NULL DEFAULT '',
                first_message TEXT NOT NULL DEFAULT '',
                mes_examples TEXT NOT NULL DEFAULT '',
                alternate_greetings TEXT NOT NULL DEFAULT '[]',
                sort_order INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS provider (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                provider_type TEXT NOT NULL,
                base_url TEXT NOT NULL DEFAULT '',
                api_key TEXT NOT NULL DEFAULT '',
                path TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1,
                sort_order INTEGER NOT NULL DEFAULT 0,
                provider_kind TEXT NOT NULL DEFAULT 'MODEL',
                thinking_passback INTEGER NOT NULL DEFAULT 1
            );
            CREATE TABLE IF NOT EXISTS model (
                id TEXT NOT NULL PRIMARY KEY,
                wire_id TEXT NOT NULL,
                display_name TEXT NOT NULL,
                provider_id TEXT NOT NULL,
                model_type TEXT NOT NULL DEFAULT 'CHAT',
                input_modalities TEXT NOT NULL DEFAULT 'TEXT',
                output_modalities TEXT NOT NULL DEFAULT 'TEXT',
                context_tokens INTEGER NOT NULL DEFAULT 0,
                temperature REAL,
                top_p REAL,
                max_output_tokens INTEGER,
                thinking_config TEXT,
                capability_config TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1
            );
            CREATE TABLE IF NOT EXISTS session (
                id TEXT NOT NULL PRIMARY KEY,
                assistant_id TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0,
                pinned INTEGER NOT NULL DEFAULT 0,
                parent_session_id TEXT,
                origin_message_id TEXT,
                session_type TEXT NOT NULL DEFAULT 'MAIN',
                depth INTEGER NOT NULL DEFAULT 0,
                workspace_cwd TEXT,
                workspace_binding_id TEXT
            );",
        )?;
        Ok(())
    }

    pub fn list_assistants(&self) -> Result<Vec<Assistant>, DbError> {
        let conn = self.conn.lock().map_err(|_| DbError::Poisoned)?;
        let mut stmt = conn.prepare(
            "SELECT id, name, avatar, description, personality, scenario,
                    first_message, mes_examples, alternate_greetings
             FROM assistant
             ORDER BY sort_order ASC, created_at ASC, id ASC",
        )?;
        let rows = stmt.query_map([], |row| {
            let alt_raw: String = row.get(8)?;
            let alternate_greetings: Vec<String> =
                serde_json::from_str(&alt_raw).unwrap_or_default();
            Ok(Assistant {
                id: row.get(0)?,
                name: row.get(1)?,
                avatar: row.get(2)?,
                description: row.get(3)?,
                personality: row.get(4)?,
                scenario: row.get(5)?,
                first_message: row.get(6)?,
                mes_examples: row.get(7)?,
                alternate_greetings,
            })
        })?;
        rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
    }

    pub fn list_sessions(
        &self,
        assistant_id: Option<&str>,
        parent_session_id: Option<&str>,
    ) -> Result<Vec<ChatSession>, DbError> {
        let conn = self.conn.lock().map_err(|_| DbError::Poisoned)?;
        let (sql, param_val): (&str, Option<&str>) = if let Some(pid) = parent_session_id {
            (
                "SELECT id, assistant_id, title, created_at, updated_at, pinned,
                        parent_session_id, origin_message_id, session_type, depth
                 FROM session
                 WHERE parent_session_id = ?1
                 ORDER BY pinned DESC, updated_at DESC, created_at DESC",
                Some(pid),
            )
        } else if let Some(aid) = assistant_id {
            (
                "SELECT id, assistant_id, title, created_at, updated_at, pinned,
                        parent_session_id, origin_message_id, session_type, depth
                 FROM session
                 WHERE assistant_id = ?1 AND session_type = 'MAIN'
                 ORDER BY pinned DESC, updated_at DESC, created_at DESC",
                Some(aid),
            )
        } else {
            (
                "SELECT id, assistant_id, title, created_at, updated_at, pinned,
                        parent_session_id, origin_message_id, session_type, depth
                 FROM session
                 WHERE session_type = 'MAIN'
                 ORDER BY pinned DESC, updated_at DESC, created_at DESC",
                None,
            )
        };

        let mut stmt = conn.prepare(sql)?;
        let map_row = |row: &rusqlite::Row<'_>| -> rusqlite::Result<ChatSession> {
            let st_raw: String = row.get(8)?;
            let session_type = if st_raw.eq_ignore_ascii_case("SUBAGENT") {
                SessionType::Subagent
            } else {
                SessionType::Main
            };
            Ok(ChatSession {
                id: row.get(0)?,
                assistant_id: row.get(1)?,
                title: row.get(2)?,
                model_id: None,
                created_at: row.get(3)?,
                updated_at: row.get(4)?,
                pinned: row.get::<_, i64>(5)? != 0,
                parent_session_id: row.get(6)?,
                origin_message_id: row.get(7)?,
                config: None,
                session_type,
                depth: row.get(9)?,
                dispatched_by_automation: false,
            })
        };

        let rows = if let Some(val) = param_val {
            stmt.query_map(params![val], map_row)?
                .collect::<Result<Vec<_>, _>>()?
        } else {
            stmt.query_map([], map_row)?
                .collect::<Result<Vec<_>, _>>()?
        };
        Ok(rows)
    }

    pub fn list_providers(&self) -> Result<Vec<Provider>, DbError> {
        let conn = self.conn.lock().map_err(|_| DbError::Poisoned)?;
        let mut stmt = conn.prepare(
            "SELECT id, name, provider_type, base_url, api_key, path,
                    enabled, provider_kind, thinking_passback
             FROM provider
             ORDER BY sort_order ASC, id ASC",
        )?;
        let rows = stmt.query_map([], |row| {
            let ptype: String = row.get(2)?;
            let kind: String = row.get(7)?;
            Ok(Provider {
                id: row.get(0)?,
                name: row.get(1)?,
                provider_type: ProviderType::parse_db(&ptype),
                base_url: row.get(3)?,
                api_key: row.get(4)?,
                path: row.get(5)?,
                enabled: row.get::<_, i64>(6)? != 0,
                kind: ProviderKind::parse_db(&kind),
                thinking_passback: row.get::<_, i64>(8)? != 0,
            })
        })?;
        rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
    }

    pub fn list_models(&self, provider_id: Option<&str>) -> Result<Vec<ModelInfo>, DbError> {
        let providers = self.list_providers()?;
        let provider_names: HashMap<String, String> =
            providers.into_iter().map(|p| (p.id, p.name)).collect();

        let conn = self.conn.lock().map_err(|_| DbError::Poisoned)?;
        let (sql, filter): (&str, Option<&str>) = if let Some(pid) = provider_id {
            (
                "SELECT id, wire_id, display_name, provider_id, model_type,
                        input_modalities, output_modalities, context_tokens,
                        temperature, top_p, thinking_config, capability_config, max_output_tokens
                 FROM model
                 WHERE provider_id = ?1
                 ORDER BY display_name ASC, id ASC",
                Some(pid),
            )
        } else {
            (
                "SELECT id, wire_id, display_name, provider_id, model_type,
                        input_modalities, output_modalities, context_tokens,
                        temperature, top_p, thinking_config, capability_config, max_output_tokens
                 FROM model
                 ORDER BY provider_id ASC, display_name ASC, id ASC",
                None,
            )
        };

        let mut stmt = conn.prepare(sql)?;
        let map_row = |row: &rusqlite::Row<'_>| -> rusqlite::Result<ModelInfo> {
            let pid: String = row.get(3)?;
            let mtype: String = row.get(4)?;
            let in_mod: String = row.get(5)?;
            let out_mod: String = row.get(6)?;
            let thinking_raw: Option<String> = row.get(10)?;
            let thinking = thinking_raw
                .as_deref()
                .filter(|s| !s.trim().is_empty())
                .and_then(|s| serde_json::from_str::<serde_json::Value>(s).ok());
            Ok(ModelInfo {
                id: row.get(0)?,
                wire_id: row.get(1)?,
                name: row.get(2)?,
                provider_name: provider_names.get(&pid).cloned().unwrap_or_default(),
                provider_id: pid,
                model_type: ModelType::parse_db(&mtype),
                input_modalities: Modality::parse_list(&in_mod),
                output_modalities: Modality::parse_list(&out_mod),
                context_tokens: row.get(7)?,
                temperature: row.get::<_, Option<f64>>(8)?.map(|v| v as f32),
                top_p: row.get::<_, Option<f64>>(9)?.map(|v| v as f32),
                thinking,
                capability_config: row.get(11)?,
                max_output_tokens: row.get(12)?,
            })
        };

        let rows = if let Some(pid) = filter {
            stmt.query_map(params![pid], map_row)?
                .collect::<Result<Vec<_>, _>>()?
        } else {
            stmt.query_map([], map_row)?
                .collect::<Result<Vec<_>, _>>()?
        };
        Ok(rows)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_room_compatible_rows_from_sqlite() {
        let db = MioDb::open_in_memory().unwrap();
        {
            let conn = db.conn.lock().unwrap();
            conn.execute(
                "INSERT INTO assistant (id, name, avatar, alternate_greetings, sort_order)
                 VALUES ('a1', 'Mio', '', '[\"Hi\"]', 0)",
                [],
            )
            .unwrap();
            conn.execute(
                "INSERT INTO session (id, assistant_id, title, created_at, updated_at, pinned, session_type, depth)
                 VALUES ('s1', 'a1', 'Hello Rust', 100, 200, 1, 'MAIN', 0)",
                [],
            )
            .unwrap();
            conn.execute(
                "INSERT INTO provider (id, name, provider_type, base_url, enabled, provider_kind)
                 VALUES ('p1', 'OpenAI', 'OpenAI', 'https://api.openai.com/v1', 1, 'MODEL')",
                [],
            )
            .unwrap();
            conn.execute(
                "INSERT INTO model (id, wire_id, display_name, provider_id, model_type, input_modalities, output_modalities, context_tokens)
                 VALUES ('m1', 'gpt-5', 'GPT-5', 'p1', 'CHAT', 'TEXT,IMAGE', 'TEXT', 200000)",
                [],
            )
            .unwrap();
        }

        let assistants = db.list_assistants().unwrap();
        assert_eq!(assistants.len(), 1);
        assert_eq!(assistants[0].id, "a1");
        assert_eq!(assistants[0].alternate_greetings, vec!["Hi"]);

        let sessions = db.list_sessions(Some("a1"), None).unwrap();
        assert_eq!(sessions.len(), 1);
        assert_eq!(sessions[0].title, "Hello Rust");
        assert!(sessions[0].pinned);

        let models = db.list_models(Some("p1")).unwrap();
        assert_eq!(models.len(), 1);
        assert_eq!(models[0].provider_name, "OpenAI");
        assert!(models[0].input_modalities.contains(&Modality::Image));
    }
}
