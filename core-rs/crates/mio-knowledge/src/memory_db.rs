use crate::knowledge_db::KnowledgeError;
use mio_model::{
    MemoryCategory, MemoryFile, MemoryScope, MemoryScopeType, MemoryWriteResult,
    MEMORY_FILE_MAX_BYTES,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

/// 独立两层记忆存储引擎（`memory.db`：`GLOBAL` + `WORKSPACE`）：
/// 100% 兼容 Room `MemoryDatabase` v1 三表结构，支持 SHA-256 乐观锁、YAML Frontmatter 与四宏注入池。
#[derive(Clone)]
pub struct MemoryStore {
    conn: Arc<Mutex<Connection>>,
}

impl MemoryStore {
    pub fn open(path: impl AsRef<Path>) -> Result<Self, KnowledgeError> {
        let p = path.as_ref();
        if let Some(parent) = p.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let conn = Connection::open(p)?;
        Self::init(conn)
    }

    pub fn open_in_memory() -> Result<Self, KnowledgeError> {
        let conn = Connection::open_in_memory()?;
        Self::init(conn)
    }

    fn init(conn: Connection) -> Result<Self, KnowledgeError> {
        conn.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA busy_timeout = 5000;",
        )?;
        conn.execute_batch(MEMORY_SCHEMA_SQL)?;
        // 与 JVM Room MemoryDatabase v1（schemas/.../MemoryDatabase/1.json）保持 100% 校验兼容
        conn.execute(
            "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?1)",
            params![MEMORY_ROOM_IDENTITY_HASH],
        )?;
        let current_ver: i32 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if current_ver < MEMORY_ROOM_SCHEMA_VERSION {
            conn.pragma_update(None, "user_version", MEMORY_ROOM_SCHEMA_VERSION)?;
        }
        Ok(Self {
            conn: Arc::new(Mutex::new(conn)),
        })
    }

    pub async fn run_blocking<T, F>(&self, f: F) -> Result<T, KnowledgeError>
    where
        T: Send + 'static,
        F: FnOnce(&MemoryStore) -> Result<T, KnowledgeError> + Send + 'static,
    {
        let this = self.clone();
        tokio::task::spawn_blocking(move || f(&this))
            .await
            .map_err(|e| KnowledgeError::Join(e.to_string()))?
    }

    pub fn get_files(&self, scope: &MemoryScope) -> Result<Vec<MemoryFile>, KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let mut stmt = conn.prepare(
            "SELECT category, name, content, updated_at, pinned, sort_order
             FROM memory_file
             WHERE scope_type = ?1 AND scope_id = ?2
             ORDER BY sort_order ASC, name ASC",
        )?;
        let rows = stmt
            .query_map(params![norm.scope_type.as_db_str(), norm.id], row_to_memory_file)?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    pub fn get_file(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
    ) -> Result<Option<MemoryFile>, KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.query_row(
            "SELECT category, name, content, updated_at, pinned, sort_order
             FROM memory_file
             WHERE scope_type = ?1 AND scope_id = ?2 AND category = ?3 AND name = ?4",
            params![norm.scope_type.as_db_str(), norm.id, category.as_db_str(), name.trim()],
            row_to_memory_file,
        )
        .optional()
        .map_err(Into::into)
    }

    pub fn list_non_global_scopes(&self) -> Result<Vec<MemoryScope>, KnowledgeError> {
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let mut stmt = conn.prepare(
            "SELECT DISTINCT scope_type, scope_id FROM memory_file
             WHERE scope_type != 'GLOBAL' ORDER BY scope_type ASC, scope_id ASC",
        )?;
        let rows = stmt
            .query_map([], |r| {
                let st: String = r.get(0)?;
                let sid: String = r.get(1)?;
                Ok(MemoryScope {
                    scope_type: MemoryScopeType::parse_db(&st),
                    id: sid,
                })
            })?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    pub fn write_file(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        content: &str,
        if_version: Option<&str>,
    ) -> Result<MemoryWriteResult, KnowledgeError> {
        let trimmed_name = name.trim();
        if trimmed_name.is_empty() {
            return Ok(MemoryWriteResult::Rejected {
                reason: "记忆文件名不能为空。".to_string(),
            });
        }
        if content.len() > MEMORY_FILE_MAX_BYTES {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!(
                    "单文件超过 {}KB 上限（当前 {} 字节），请先合并重复或淘汰过时条目。",
                    MEMORY_FILE_MAX_BYTES / 1024,
                    content.len()
                ),
            });
        }

        let norm = scope.normalized();
        let current = self.get_file(&norm, category, trimmed_name)?;
        if let Some(expected) = if_version.map(str::trim).filter(|s| !s.is_empty()) {
            if expected.eq_ignore_ascii_case("new") {
                if current.is_some() {
                    return Ok(MemoryWriteResult::Conflict { current });
                }
            } else {
                let actual = current.as_ref().map(|f| f.version.as_str());
                if actual != Some(expected) {
                    return Ok(MemoryWriteResult::Conflict { current });
                }
            }
        }

        let now = now_epoch_ms();
        let pinned = current.as_ref().map(|f| f.pinned).unwrap_or(false);
        let sort_order = match current.as_ref() {
            Some(c) => c.sort_order,
            None => self.next_sort_order(&norm, category)?,
        };

        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.execute(
            "INSERT OR REPLACE INTO memory_file
             (scope_type, scope_id, category, name, content, updated_at, pinned, sort_order)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
            params![
                norm.scope_type.as_db_str(),
                norm.id,
                category.as_db_str(),
                trimmed_name,
                content,
                now,
                i32::from(pinned),
                sort_order,
            ],
        )?;
        drop(conn);

        let saved = build_memory_file(category, trimmed_name, content, now, pinned, sort_order);
        Ok(MemoryWriteResult::Success { file: Some(saved) })
    }

    pub fn replace_in_file(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        old_str: &str,
        new_str: &str,
        if_version: Option<&str>,
    ) -> Result<MemoryWriteResult, KnowledgeError> {
        if old_str.is_empty() {
            return Ok(MemoryWriteResult::Rejected {
                reason: "old_str 不能为空。".to_string(),
            });
        }
        let Some(current) = self.get_file(scope, category, name)? else {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!("记忆文件「{name}」不存在。"),
            });
        };
        if let Some(expected) = if_version.filter(|s| !s.trim().is_empty()) {
            if current.version != expected {
                return Ok(MemoryWriteResult::Conflict {
                    current: Some(current),
                });
            }
        }
        let count = current.content.matches(old_str).count();
        if count == 0 {
            return Ok(MemoryWriteResult::Rejected {
                reason: "未找到待替换文本片段。".to_string(),
            });
        }
        if count > 1 {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!("匹配到 {count} 处相同片段，请提供更多上下文以唯一匹配。"),
            });
        }
        let next = current.content.replacen(old_str, new_str, 1);
        self.write_file(scope, category, name, &next, Some(&current.version))
    }

    pub fn append_to_file(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        line: &str,
        if_version: Option<&str>,
    ) -> Result<MemoryWriteResult, KnowledgeError> {
        let current = self.get_file(scope, category, name)?;
        if let Some(expected) = if_version.filter(|s| !s.trim().is_empty()) {
            let actual = current.as_ref().map(|f| f.version.as_str());
            if actual != Some(expected) {
                return Ok(MemoryWriteResult::Conflict { current });
            }
        }
        let next = match &current {
            Some(c) if !c.content.is_empty() => {
                if c.content.ends_with('\n') {
                    format!("{}{}", c.content, line)
                } else {
                    format!("{}\n{}", c.content, line)
                }
            }
            _ => line.to_string(),
        };
        self.write_file(
            scope,
            category,
            name,
            &next,
            current.as_ref().map(|f| f.version.as_str()),
        )
    }

    #[allow(clippy::too_many_arguments)]
    pub fn update_file_fields(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        new_name: &str,
        description: &str,
        aliases: &[String],
        body: &str,
    ) -> Result<MemoryWriteResult, KnowledgeError> {
        let target_name = if new_name.trim().is_empty() {
            name.trim()
        } else {
            new_name.trim()
        };
        let composed = compose_memory_content(description, aliases, body);
        let res = self.write_file(scope, category, target_name, &composed, None)?;
        if matches!(res, MemoryWriteResult::Success { .. }) && target_name != name.trim() {
            let _ = self.delete_file(scope, category, name, None);
        }
        Ok(res)
    }

    pub fn delete_file(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        if_version: Option<&str>,
    ) -> Result<MemoryWriteResult, KnowledgeError> {
        let norm = scope.normalized();
        let current = self.get_file(&norm, category, name)?;
        if let Some(expected) = if_version.filter(|s| !s.trim().is_empty()) {
            let actual = current.as_ref().map(|f| f.version.as_str());
            if actual != Some(expected) {
                return Ok(MemoryWriteResult::Conflict { current });
            }
        }
        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.execute(
            "DELETE FROM memory_file
             WHERE scope_type = ?1 AND scope_id = ?2 AND category = ?3 AND name = ?4",
            params![norm.scope_type.as_db_str(), norm.id, category.as_db_str(), name.trim()],
        )?;
        Ok(MemoryWriteResult::Success { file: None })
    }

    pub fn delete_scope_files(&self, scope: &MemoryScope) -> Result<(), KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.execute(
            "DELETE FROM memory_file WHERE scope_type = ?1 AND scope_id = ?2",
            params![norm.scope_type.as_db_str(), norm.id],
        )?;
        Ok(())
    }

    pub fn set_pinned(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        pinned: bool,
    ) -> Result<(), KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.execute(
            "UPDATE memory_file SET pinned = ?1
             WHERE scope_type = ?2 AND scope_id = ?3 AND category = ?4 AND name = ?5",
            params![
                i32::from(pinned),
                norm.scope_type.as_db_str(),
                norm.id,
                category.as_db_str(),
                name.trim()
            ],
        )?;
        Ok(())
    }

    pub fn reorder(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        ordered_names: &[String],
    ) -> Result<(), KnowledgeError> {
        let norm = scope.normalized();
        let mut conn = self.conn.lock().expect("memory db lock poisoned");
        let tx = conn.transaction()?;
        for (idx, name) in ordered_names.iter().enumerate() {
            tx.execute(
                "UPDATE memory_file SET sort_order = ?1
                 WHERE scope_type = ?2 AND scope_id = ?3 AND category = ?4 AND name = ?5",
                params![
                    idx as i32,
                    norm.scope_type.as_db_str(),
                    norm.id,
                    category.as_db_str(),
                    name.trim()
                ],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    pub fn is_message_consolidated(
        &self,
        scope: &MemoryScope,
        message_id: &str,
    ) -> Result<bool, KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let found: Option<i64> = conn
            .query_row(
                "SELECT consolidated_at FROM memory_progress
                 WHERE scope_type = ?1 AND scope_id = ?2 AND message_id = ?3",
                params![norm.scope_type.as_db_str(), norm.id, message_id],
                |r| r.get(0),
            )
            .optional()?;
        Ok(found.is_some())
    }

    pub fn mark_message_consolidated(
        &self,
        scope: &MemoryScope,
        message_id: &str,
    ) -> Result<(), KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.execute(
            "INSERT OR REPLACE INTO memory_progress
             (scope_type, scope_id, message_id, consolidated_at)
             VALUES (?1, ?2, ?3, ?4)",
            params![norm.scope_type.as_db_str(), norm.id, message_id, now_epoch_ms()],
        )?;
        Ok(())
    }

    #[allow(clippy::too_many_arguments)]
    pub fn record_change(
        &self,
        run_id: &str,
        scope: &MemoryScope,
        category: MemoryCategory,
        file_name: &str,
        operation: &str,
        summary: &str,
        source_session: &str,
        source_message: &str,
    ) -> Result<(), KnowledgeError> {
        self.record_change_with_meta(
            run_id,
            scope,
            category,
            file_name,
            operation,
            summary,
            source_session,
            source_message,
            "",
            false,
        )
    }

    #[allow(clippy::too_many_arguments)]
    pub fn record_change_with_meta(
        &self,
        run_id: &str,
        scope: &MemoryScope,
        category: MemoryCategory,
        file_name: &str,
        operation: &str,
        summary: &str,
        source_session: &str,
        source_message: &str,
        source_file: &str,
        forgotten: bool,
    ) -> Result<(), KnowledgeError> {
        let norm = scope.normalized();
        let now = now_epoch_ms();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.execute(
            "INSERT INTO memory_changes
             (run_id, at, scope_type, scope_id, category, file_name, operation, summary, fact_key, source_session, source_message, source_file, lineage, source_at, forgotten)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, '', ?9, ?10, ?11, '', ?2, ?12)",
            params![
                run_id,
                now,
                norm.scope_type.as_db_str(),
                norm.id,
                category.as_db_str(),
                file_name,
                operation,
                summary,
                source_session,
                source_message,
                source_file,
                i32::from(forgotten),
            ],
        )?;
        Ok(())
    }

    /// 拼装 4 个标准记忆宏（`memory_global`、`profile_global`、`memory_workspace`、`profile_workspace` 及驼峰别名）。
    pub fn build_prompt_macros(&self, workspace_id: Option<&str>) -> HashMap<String, String> {
        let mut map = HashMap::new();
        let global_files = self.get_files(&MemoryScope::global()).unwrap_or_default();
        let g_mem = render_pinned_pool(&global_files, MemoryCategory::Comprehensive);
        let g_prof = render_pinned_pool(&global_files, MemoryCategory::Profile);

        let (w_mem, w_prof) = match workspace_id.filter(|s| !s.trim().is_empty()) {
            Some(wid) => {
                let ws_files = self.get_files(&MemoryScope::workspace(wid)).unwrap_or_default();
                (
                    render_pinned_pool(&ws_files, MemoryCategory::Comprehensive),
                    render_pinned_pool(&ws_files, MemoryCategory::Profile),
                )
            }
            None => (String::new(), String::new()),
        };

        map.insert("memory_global".into(), g_mem.clone());
        map.insert("memoryGlobal".into(), g_mem);
        map.insert("profile_global".into(), g_prof.clone());
        map.insert("profileGlobal".into(), g_prof);
        map.insert("memory_workspace".into(), w_mem.clone());
        map.insert("memoryWorkspace".into(), w_mem);
        map.insert("profile_workspace".into(), w_prof.clone());
        map.insert("profileWorkspace".into(), w_prof);
        map
    }

    fn next_sort_order(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
    ) -> Result<i32, KnowledgeError> {
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let max_val: Option<i32> = conn.query_row(
            "SELECT MAX(sort_order) FROM memory_file
             WHERE scope_type = ?1 AND scope_id = ?2 AND category = ?3",
            params![scope.scope_type.as_db_str(), scope.id, category.as_db_str()],
            |r| r.get(0),
        )?;
        Ok(max_val.map_or(0, |m| m + 1))
    }
}

fn render_pinned_pool(files: &[MemoryFile], category: MemoryCategory) -> String {
    let mut blocks = Vec::new();
    for f in files {
        if f.category == category && f.pinned && !f.content.trim().is_empty() {
            let text = if f.body.trim().is_empty() {
                f.content.trim()
            } else {
                f.body.trim()
            };
            blocks.push(format!("### {}\n{}", f.name, text));
        }
    }
    blocks.join("\n\n")
}

fn row_to_memory_file(row: &rusqlite::Row<'_>) -> rusqlite::Result<MemoryFile> {
    let cat_str: String = row.get(0)?;
    let name: String = row.get(1)?;
    let content: String = row.get(2)?;
    let updated_at: i64 = row.get(3)?;
    let pinned: i32 = row.get(4)?;
    let sort_order: i32 = row.get(5)?;
    Ok(build_memory_file(
        MemoryCategory::parse_db(&cat_str),
        &name,
        &content,
        updated_at,
        pinned != 0,
        sort_order,
    ))
}

fn build_memory_file(
    category: MemoryCategory,
    name: &str,
    content: &str,
    updated_at: i64,
    pinned: bool,
    sort_order: i32,
) -> MemoryFile {
    let (description, aliases, body) = parse_memory_frontmatter(content);
    MemoryFile {
        category,
        name: name.to_string(),
        content: content.to_string(),
        description,
        aliases,
        body,
        updated_at,
        pinned,
        sort_order,
        version: MemoryFile::version_of(content),
    }
}

pub fn parse_memory_frontmatter(raw: &str) -> (String, Vec<String>, String) {
    let trimmed = raw.trim_start();
    if let Some(rest) = trimmed.strip_prefix("---") {
        if let Some(end) = rest.find("\n---") {
            let header = &rest[..end];
            let body = rest[end + 4..].trim_start_matches(['\r', '\n']).to_string();
            let mut description = String::new();
            let mut aliases = Vec::new();
            for line in header.lines() {
                if let Some((k, v)) = line.split_once(':') {
                    let key = k.trim().to_ascii_lowercase();
                    let val = v.trim().trim_matches('"').trim_matches('\'');
                    if key == "description" {
                        description = val.to_string();
                    } else if key == "aliases" {
                        let inner = val.trim_start_matches('[').trim_end_matches(']');
                        aliases = inner
                            .split(',')
                            .map(|s| s.trim().trim_matches('"').trim_matches('\'').to_string())
                            .filter(|s| !s.is_empty())
                            .collect();
                    }
                }
            }
            return (description, aliases, body);
        }
    }
    (String::new(), Vec::new(), raw.to_string())
}

pub fn compose_memory_content(description: &str, aliases: &[String], body: &str) -> String {
    let desc = description.trim();
    let clean_aliases: Vec<&str> = aliases
        .iter()
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .collect();
    if desc.is_empty() && clean_aliases.is_empty() {
        return body.to_string();
    }
    let mut header = vec!["---".to_string()];
    if !desc.is_empty() {
        header.push(format!("description: {desc}"));
    }
    if !clean_aliases.is_empty() {
        header.push(format!("aliases: [{}]", clean_aliases.join(", ")));
    }
    header.push("---".to_string());
    format!("{}\n\n{}", header.join("\n"), body)
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

pub const MEMORY_ROOM_SCHEMA_VERSION: i32 = 1;
pub const MEMORY_ROOM_IDENTITY_HASH: &str = "aedad88187980872d9b3e9e7e093e89e";

const MEMORY_SCHEMA_SQL: &str = r#"
CREATE TABLE IF NOT EXISTS `memory_file` (
    `scope_type` TEXT NOT NULL,
    `scope_id` TEXT NOT NULL,
    `category` TEXT NOT NULL,
    `name` TEXT NOT NULL,
    `content` TEXT NOT NULL,
    `updated_at` INTEGER NOT NULL,
    `pinned` INTEGER NOT NULL DEFAULT 0,
    `sort_order` INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY(`scope_type`, `scope_id`, `category`, `name`)
);

CREATE TABLE IF NOT EXISTS `memory_progress` (
    `scope_type` TEXT NOT NULL,
    `scope_id` TEXT NOT NULL,
    `message_id` TEXT NOT NULL,
    `consolidated_at` INTEGER NOT NULL,
    PRIMARY KEY(`scope_type`, `scope_id`, `message_id`)
);

CREATE TABLE IF NOT EXISTS `memory_changes` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    `run_id` TEXT NOT NULL,
    `at` INTEGER NOT NULL,
    `scope_type` TEXT NOT NULL,
    `scope_id` TEXT NOT NULL,
    `category` TEXT NOT NULL,
    `file_name` TEXT NOT NULL,
    `operation` TEXT NOT NULL,
    `summary` TEXT NOT NULL,
    `fact_key` TEXT NOT NULL,
    `source_session` TEXT NOT NULL,
    `source_message` TEXT NOT NULL,
    `source_file` TEXT NOT NULL,
    `lineage` TEXT NOT NULL,
    `source_at` INTEGER NOT NULL,
    `forgotten` INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS `index_memory_changes_scope_type_scope_id_at` ON `memory_changes` (`scope_type`, `scope_id`, `at`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_run_id` ON `memory_changes` (`run_id`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_lineage` ON `memory_changes` (`lineage`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_source_session_source_message` ON `memory_changes` (`source_session`, `source_message`);
CREATE INDEX IF NOT EXISTS `index_memory_changes_scope_type_scope_id_category_file_name_fact_key` ON `memory_changes` (`scope_type`, `scope_id`, `category`, `file_name`, `fact_key`);

CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
"#;
