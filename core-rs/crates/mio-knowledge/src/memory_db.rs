use crate::knowledge_db::KnowledgeError;
pub use crate::memory_format::{
    compose_memory_content, parse_memory_frontmatter, MEMORY_ROOM_IDENTITY_HASH,
    MEMORY_ROOM_SCHEMA_VERSION,
};
use crate::memory_format::{
    build_memory_file, get_file_locked, next_sort_order_locked, now_epoch_ms,
    render_memory_pool_budgeted, row_to_memory_file, MAX_PINNED_MEMORY_INJECTION_BYTES,
    MAX_UNPINNED_MEMORY_INDEX_BYTES, MEMORY_SCHEMA_SQL,
};
use mio_model::{
    MemoryCategory, MemoryFile, MemoryScope, MemoryScopeType, MemoryWriteResult,
    MEMORY_FILE_MAX_BYTES,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::{HashMap, HashSet};
use std::path::Path;
use std::sync::{Arc, Mutex};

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
             PRAGMA foreign_keys = ON;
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

    /// 主动释放 SQLite 页缓存（供 Android `onTrimMemory` 与低内存压力下调用）。
    pub fn shrink_memory(&self) {
        if let Ok(conn) = self.conn.lock() {
            let _ = conn.execute_batch("PRAGMA shrink_memory;");
        }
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
        get_file_locked(&conn, &norm, category, name.trim())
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
        let trimmed_name = match crate::validate::validate_memory_file_name(name) {
            Ok(n) => n,
            Err(reason) => return Ok(MemoryWriteResult::Rejected { reason }),
        };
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
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let current = get_file_locked(&conn, &norm, category, trimmed_name)?;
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
            None => next_sort_order_locked(&conn, &norm, category)?,
        };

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
        let norm = scope.normalized();
        let trimmed_name = name.trim();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let Some(current) = get_file_locked(&conn, &norm, category, trimmed_name)? else {
            return Ok(MemoryWriteResult::Conflict { current: None });
        };
        if let Some(expected) = if_version.map(str::trim).filter(|s| !s.is_empty()) {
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
        if next.len() > MEMORY_FILE_MAX_BYTES {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!("单文件超过 {}KB 上限。", MEMORY_FILE_MAX_BYTES / 1024),
            });
        }
        let now = now_epoch_ms();
        conn.execute(
            "UPDATE memory_file SET content = ?1, updated_at = ?2
             WHERE scope_type = ?3 AND scope_id = ?4 AND category = ?5 AND name = ?6",
            params![
                next,
                now,
                norm.scope_type.as_db_str(),
                norm.id,
                category.as_db_str(),
                trimmed_name,
            ],
        )?;
        let saved = build_memory_file(
            category,
            trimmed_name,
            &next,
            now,
            current.pinned,
            current.sort_order,
        );
        Ok(MemoryWriteResult::Success { file: Some(saved) })
    }

    pub fn append_to_file(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        line: &str,
        if_version: Option<&str>,
    ) -> Result<MemoryWriteResult, KnowledgeError> {
        let norm = scope.normalized();
        let trimmed_name = match crate::validate::validate_memory_file_name(name) {
            Ok(n) => n,
            Err(reason) => return Ok(MemoryWriteResult::Rejected { reason }),
        };
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let current = get_file_locked(&conn, &norm, category, trimmed_name)?;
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
        if next.len() > MEMORY_FILE_MAX_BYTES {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!("单文件超过 {}KB 上限。", MEMORY_FILE_MAX_BYTES / 1024),
            });
        }
        let now = now_epoch_ms();
        let pinned = current.as_ref().map(|f| f.pinned).unwrap_or(false);
        let sort_order = match current.as_ref() {
            Some(c) => c.sort_order,
            None => next_sort_order_locked(&conn, &norm, category)?,
        };
        conn.execute(
            "INSERT OR REPLACE INTO memory_file
             (scope_type, scope_id, category, name, content, updated_at, pinned, sort_order)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
            params![
                norm.scope_type.as_db_str(),
                norm.id,
                category.as_db_str(),
                trimmed_name,
                next,
                now,
                i32::from(pinned),
                sort_order,
            ],
        )?;
        let saved = build_memory_file(category, trimmed_name, &next, now, pinned, sort_order);
        Ok(MemoryWriteResult::Success { file: Some(saved) })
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
        let src_name = name.trim();
        let target_raw = if new_name.trim().is_empty() {
            src_name
        } else {
            new_name.trim()
        };
        if src_name.is_empty() {
            return Ok(MemoryWriteResult::Rejected {
                reason: "记忆文件名不能为空。".to_string(),
            });
        }
        let target_name = match crate::validate::validate_memory_file_name(target_raw) {
            Ok(n) => n,
            Err(reason) => return Ok(MemoryWriteResult::Rejected { reason }),
        };
        let composed = compose_memory_content(description, aliases, body);
        if composed.len() > MEMORY_FILE_MAX_BYTES {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!("单文件超过 {}KB 上限。", MEMORY_FILE_MAX_BYTES / 1024),
            });
        }
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let Some(existing) = get_file_locked(&conn, &norm, category, src_name)? else {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!("记忆文件「{src_name}」不存在。"),
            });
        };
        if target_name != src_name
            && get_file_locked(&conn, &norm, category, target_name)?.is_some()
        {
            return Ok(MemoryWriteResult::Rejected {
                reason: format!("目标记忆文件「{target_name}」已存在，拒绝覆盖。"),
            });
        }
        let now = now_epoch_ms();
        let tx = conn.unchecked_transaction()?;
        if target_name != src_name {
            tx.execute(
                "UPDATE memory_file SET name = ?1, content = ?2, updated_at = ?3
                 WHERE scope_type = ?4 AND scope_id = ?5 AND category = ?6 AND name = ?7",
                params![
                    target_name,
                    composed,
                    now,
                    norm.scope_type.as_db_str(),
                    norm.id,
                    category.as_db_str(),
                    src_name,
                ],
            )?;
        } else {
            tx.execute(
                "UPDATE memory_file SET content = ?1, updated_at = ?2
                 WHERE scope_type = ?3 AND scope_id = ?4 AND category = ?5 AND name = ?6",
                params![
                    composed,
                    now,
                    norm.scope_type.as_db_str(),
                    norm.id,
                    category.as_db_str(),
                    src_name,
                ],
            )?;
        }
        tx.commit()?;
        let saved = build_memory_file(
            category,
            target_name,
            &composed,
            now,
            existing.pinned,
            existing.sort_order,
        );
        Ok(MemoryWriteResult::Success { file: Some(saved) })
    }

    pub fn delete_file(
        &self,
        scope: &MemoryScope,
        category: MemoryCategory,
        name: &str,
        if_version: Option<&str>,
    ) -> Result<MemoryWriteResult, KnowledgeError> {
        let norm = scope.normalized();
        let trimmed_name = name.trim();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let current = get_file_locked(&conn, &norm, category, trimmed_name)?;
        if let Some(expected) = if_version.map(str::trim).filter(|s| !s.is_empty()) {
            let actual = current.as_ref().map(|f| f.version.as_str());
            if actual != Some(expected) {
                return Ok(MemoryWriteResult::Conflict { current });
            }
        }
        if current.is_none() {
            return Ok(MemoryWriteResult::Conflict { current: None });
        }
        conn.execute(
            "DELETE FROM memory_file
             WHERE scope_type = ?1 AND scope_id = ?2 AND category = ?3 AND name = ?4",
            params![norm.scope_type.as_db_str(), norm.id, category.as_db_str(), trimmed_name],
        )?;
        Ok(MemoryWriteResult::Success { file: None })
    }

    pub fn delete_scope_files(&self, scope: &MemoryScope) -> Result<(), KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let tx = conn.unchecked_transaction()?;
        tx.execute(
            "DELETE FROM memory_file WHERE scope_type = ?1 AND scope_id = ?2",
            params![norm.scope_type.as_db_str(), norm.id],
        )?;
        tx.execute(
            "DELETE FROM memory_changes WHERE scope_type = ?1 AND scope_id = ?2",
            params![norm.scope_type.as_db_str(), norm.id],
        )?;
        tx.execute(
            "DELETE FROM memory_progress WHERE scope_type = ?1 AND scope_id = ?2",
            params![norm.scope_type.as_db_str(), norm.id],
        )?;
        tx.commit()?;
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

    /// 读取会话级增量提取游标（与 JVM `MemoryRunDao.getExtractionCursor` 共享 `EXTRACT_CURSOR` 约定）。
    pub fn get_extraction_cursor(&self, session_id: &str) -> Result<Option<String>, KnowledgeError> {
        let conn = self.conn.lock().expect("memory db lock poisoned");
        conn.query_row(
            "SELECT message_id FROM memory_progress
             WHERE scope_type = 'EXTRACT_CURSOR' AND scope_id = ?1
             ORDER BY consolidated_at DESC LIMIT 1",
            params![session_id],
            |r| r.get(0),
        )
        .optional()
        .map_err(Into::into)
    }

    /// 原子推进会话级增量提取游标（先清该会话旧游标再写入新游标，保持单行幂等）。
    pub fn set_extraction_cursor(
        &self,
        session_id: &str,
        message_id: &str,
    ) -> Result<(), KnowledgeError> {
        let mut conn = self.conn.lock().expect("memory db lock poisoned");
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM memory_progress WHERE scope_type = 'EXTRACT_CURSOR' AND scope_id = ?1",
            params![session_id],
        )?;
        tx.execute(
            "INSERT OR REPLACE INTO memory_progress
             (scope_type, scope_id, message_id, consolidated_at)
             VALUES ('EXTRACT_CURSOR', ?1, ?2, ?3)",
            params![session_id, message_id, now_epoch_ms()],
        )?;
        tx.commit()?;
        Ok(())
    }

    /// 列出该会话中被用户显式遗忘（`forgotten = 1`）的来源消息 ID，增量提炼窗口须跳过它们。
    pub fn list_forgotten_source_messages(
        &self,
        session_id: &str,
    ) -> Result<HashSet<String>, KnowledgeError> {
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let mut stmt = conn.prepare(
            "SELECT DISTINCT source_message FROM memory_changes
             WHERE source_session = ?1 AND forgotten = 1 AND source_message != ''",
        )?;
        let rows = stmt
            .query_map(params![session_id], |r| r.get::<_, String>(0))?
            .collect::<Result<HashSet<_>, _>>()?;
        Ok(rows)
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

    /// 列出用户已显式遗忘（`forgotten = 1`）的近期摘要，供后台记忆提炼器回避重生已忘事实。
    pub fn list_forgotten_summaries(
        &self,
        scope: &MemoryScope,
        limit: usize,
    ) -> Result<Vec<String>, KnowledgeError> {
        let norm = scope.normalized();
        let conn = self.conn.lock().expect("memory db lock poisoned");
        let mut stmt = conn.prepare(
            "SELECT file_name, summary FROM memory_changes
             WHERE scope_type = ?1 AND scope_id = ?2 AND forgotten = 1
             ORDER BY at DESC LIMIT ?3",
        )?;
        let rows = stmt
            .query_map(
                params![norm.scope_type.as_db_str(), norm.id, limit.clamp(1, 100) as i64],
                |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)),
            )?
            .collect::<Result<Vec<_>, _>>()?
            .into_iter()
            .filter_map(|(fname, summary)| {
                let s = summary.trim();
                if s.is_empty() {
                    (!fname.trim().is_empty()).then(|| format!("文件 {}", fname.trim()))
                } else {
                    Some(format!("[{}] {s}", fname.trim()))
                }
            })
            .collect();
        Ok(rows)
    }

    /// 拼装 4 个标准记忆宏（共享 48 KiB 常驻注入总预算，工作区优先，超限附 `memory_read` 索引）。
    pub fn build_prompt_macros(&self, workspace_id: Option<&str>) -> HashMap<String, String> {
        self.build_prompt_macros_with_options(workspace_id, true)
    }

    /// 拼装 4 个标准记忆宏（常驻 48 KiB 与未常驻轻量索引 8 KiB 独立预算，可按工具可用性控制是否输出 `memory_read` 与 `version=` 提示）。
    pub fn build_prompt_macros_with_options(
        &self,
        workspace_id: Option<&str>,
        allow_memory_read_hint: bool,
    ) -> HashMap<String, String> {
        let mut map = HashMap::new();
        let mut remaining_pinned = MAX_PINNED_MEMORY_INJECTION_BYTES;
        let mut remaining_index = MAX_UNPINNED_MEMORY_INDEX_BYTES;
        let (w_mem, w_prof) = match workspace_id.filter(|s| !s.trim().is_empty()) {
            Some(wid) => {
                let ws_files = match self.get_files(&MemoryScope::workspace(wid)) {
                    Ok(files) => files,
                    Err(err) => {
                        tracing::warn!(
                            workspace_id = %wid,
                            error = %err,
                            "读取工作区常驻记忆失败，宏注入已降级为空"
                        );
                        Vec::new()
                    }
                };
                (
                    render_memory_pool_budgeted(
                        &ws_files,
                        MemoryCategory::Comprehensive,
                        "workspace",
                        &mut remaining_pinned,
                        &mut remaining_index,
                        allow_memory_read_hint,
                    ),
                    render_memory_pool_budgeted(
                        &ws_files,
                        MemoryCategory::Profile,
                        "workspace",
                        &mut remaining_pinned,
                        &mut remaining_index,
                        allow_memory_read_hint,
                    ),
                )
            }
            None => (String::new(), String::new()),
        };
        let global_files = match self.get_files(&MemoryScope::global()) {
            Ok(files) => files,
            Err(err) => {
                tracing::warn!(error = %err, "读取全局常驻记忆失败，宏注入已降级为空");
                Vec::new()
            }
        };
        let g_mem = render_memory_pool_budgeted(
            &global_files,
            MemoryCategory::Comprehensive,
            "global",
            &mut remaining_pinned,
            &mut remaining_index,
            allow_memory_read_hint,
        );
        let g_prof = render_memory_pool_budgeted(
            &global_files,
            MemoryCategory::Profile,
            "global",
            &mut remaining_pinned,
            &mut remaining_index,
            allow_memory_read_hint,
        );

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

}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn delete_scope_files_propagates_db_errors_and_rolls_back_atomically() {
        let store = MemoryStore::open_in_memory().unwrap();
        let ws = MemoryScope::workspace("ws-err");
        store
            .write_file(&ws, MemoryCategory::Comprehensive, "notes", "keep me", None)
            .unwrap();
        store
            .record_change_with_meta(
                "r1",
                &ws,
                MemoryCategory::Comprehensive,
                "notes",
                "write",
                "init",
                "s1",
                "",
                "",
                false,
            )
            .unwrap();

        // 模拟 memory_changes 表损坏/缺失，验证 delete_scope_files 绝不吞错且回滚 memory_file 删除
        {
            let conn = store.conn.lock().unwrap();
            conn.execute_batch("DROP TABLE memory_changes;").unwrap();
        }
        let err = store
            .delete_scope_files(&ws)
            .expect_err("delete_scope_files must propagate memory_changes deletion failure");
        assert!(err.to_string().contains("memory_changes"), "got: {err}");

        // 事务回滚后原 memory_file 仍完好保留
        let surviving = store.get_files(&ws).unwrap();
        assert_eq!(surviving.len(), 1);
        assert_eq!(surviving[0].name, "notes");
    }

    #[test]
    fn unpinned_memories_surface_in_budgeted_index_respecting_tool_hint_and_utf8() {
        use crate::memory_format::{
            MAX_PINNED_MEMORY_INJECTION_BYTES, MAX_UNPINNED_MEMORY_INDEX_BYTES,
        };

        let store = MemoryStore::open_in_memory().unwrap();
        let ws = MemoryScope::workspace("ws-idx");
        let g = MemoryScope::global();

        // 1. 常驻文件占用接近 48 KiB（留出标题开销），验证未常驻索引绝不挤占 1 字节常驻预算
        let pinned_payload = "P".repeat(MAX_PINNED_MEMORY_INJECTION_BYTES - 16);
        store
            .write_file(&ws, MemoryCategory::Comprehensive, "pin", &pinned_payload, None)
            .unwrap();
        store
            .set_pinned(&ws, MemoryCategory::Comprehensive, "pin", true)
            .unwrap();

        // 2. 写入工作区与全局未常驻记忆（含 frontmatter description 与无 description 超长中文正文回退）
        let ws_unpinned = "---\ndescription: 工作区构建与发布约定\n---\n\n细节正文。";
        store
            .write_file(&ws, MemoryCategory::Comprehensive, "build", ws_unpinned, None)
            .unwrap();
        let long_cn = format!("\n\n{}", "第一行中文摘要非常长用于验证多字节字符安全截断".repeat(4));
        store
            .write_file(&g, MemoryCategory::Profile, "prefs", &long_cn, None)
            .unwrap();

        // 3. allow_memory_read_hint = true：同时通过默认入口与显式入口校验
        let macros_default = store.build_prompt_macros(Some("ws-idx"));
        let macros_hint = store.build_prompt_macros_with_options(Some("ws-idx"), true);
        assert_eq!(macros_default, macros_hint);
        assert!(
            macros_hint["memory_workspace"].contains(&pinned_payload),
            "48 KiB pinned content must remain completely untouched when unpinned files exist"
        );
        assert!(macros_hint["memory_workspace"].contains("<memory_index scope=\"workspace\" category=\"comprehensive\">"));
        assert!(macros_hint["memory_workspace"].contains("memory_read(scope=\"workspace\", category=\"comprehensive\""));
        assert!(macros_hint["memory_workspace"].contains("build：工作区构建与发布约定 (version="));
        assert!(macros_hint["profile_global"].contains("<memory_index scope=\"global\" category=\"profile\">"));
        assert!(macros_hint["profile_global"].contains("version="));
        assert!(macros_hint["profile_global"].contains("memory_read("));

        // 4. allow_memory_read_hint = false：仍展示摘要，但严禁出现 memory_read 或 version=
        let macros_no_hint = store.build_prompt_macros_with_options(Some("ws-idx"), false);
        assert!(macros_no_hint["memory_workspace"].contains(&pinned_payload));
        assert!(macros_no_hint["memory_workspace"].contains("build：工作区构建与发布约定"));
        assert!(!macros_no_hint["memory_workspace"].contains("memory_read"));
        assert!(!macros_no_hint["memory_workspace"].contains("version="));
        assert!(macros_no_hint["profile_global"].contains("prefs："));
        assert!(!macros_no_hint["profile_global"].contains("memory_read"));
        assert!(!macros_no_hint["profile_global"].contains("version="));

        // 校验首行中文摘要（92 字）已按 UTF-8 字符边界安全截断为恰好 80 个字符
        let prefs_line = macros_no_hint["profile_global"]
            .lines()
            .find(|l| l.starts_with("- prefs："))
            .expect("prefs summary line must exist");
        let summary_text = prefs_line.strip_prefix("- prefs：").unwrap();
        assert_eq!(
            summary_text.chars().count(),
            80,
            "fallback summary must be truncated to exactly 80 chars, got {}",
            summary_text.chars().count()
        );

        // 5. > 8 KiB 的多字节中文未常驻条目跨池截断不 panic、总量严格 <= 8 KiB 且附溢出提示
        let store_big = MemoryStore::open_in_memory().unwrap();
        let cn_desc = "多字节中文摘要内容用于压测八千字节索引预算边界".repeat(3);
        let cn_content = compose_memory_content(&cn_desc, &[], "正文");
        for i in 0..45 {
            store_big
                .write_file(
                    &ws,
                    MemoryCategory::Comprehensive,
                    &format!("ws_{i:02}"),
                    &cn_content,
                    None,
                )
                .unwrap();
            store_big
                .write_file(
                    &g,
                    MemoryCategory::Comprehensive,
                    &format!("g_{i:02}"),
                    &cn_content,
                    None,
                )
                .unwrap();
        }
        let big_hint = store_big.build_prompt_macros_with_options(Some("ws-idx"), true);
        let extract_index_bytes = |s: &str| -> usize {
            match (s.find("<memory_index "), s.find("</memory_index>")) {
                (Some(start), Some(end)) => (end + "</memory_index>".len()) - start,
                _ => 0,
            }
        };
        let total_hint_bytes = extract_index_bytes(&big_hint["memory_workspace"])
            + extract_index_bytes(&big_hint["profile_workspace"])
            + extract_index_bytes(&big_hint["memory_global"])
            + extract_index_bytes(&big_hint["profile_global"]);
        assert!(total_hint_bytes > 0 && total_hint_bytes <= MAX_UNPINNED_MEMORY_INDEX_BYTES);
        let combined_hint = format!(
            "{}\n{}",
            big_hint["memory_workspace"], big_hint["memory_global"]
        );
        assert!(
            combined_hint.contains("未列出") && combined_hint.contains("memory_read"),
            "overflow with hint must tell model about omitted entries and memory_read"
        );

        let big_no_hint = store_big.build_prompt_macros_with_options(Some("ws-idx"), false);
        let total_no_hint_bytes = extract_index_bytes(&big_no_hint["memory_workspace"])
            + extract_index_bytes(&big_no_hint["profile_workspace"])
            + extract_index_bytes(&big_no_hint["memory_global"])
            + extract_index_bytes(&big_no_hint["profile_global"]);
        assert!(total_no_hint_bytes > 0 && total_no_hint_bytes <= MAX_UNPINNED_MEMORY_INDEX_BYTES);
        let combined_no_hint = format!(
            "{}\n{}",
            big_no_hint["memory_workspace"], big_no_hint["memory_global"]
        );
        assert!(combined_no_hint.contains("未展开"));
        assert!(!combined_no_hint.contains("memory_read"));
        assert!(!combined_no_hint.contains("version="));
    }
}
