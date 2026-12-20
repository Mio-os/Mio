use crate::chunker::{
    build_fts_query, chunk_document, cosine_similarity_le_bytes, encode_embedding, tokenize_for_fts,
};
use crate::docx::decode_stored_source_bytes;
pub use crate::knowledge_schema::{KNOWLEDGE_ROOM_IDENTITY_HASH, KNOWLEDGE_ROOM_SCHEMA_VERSION};
use crate::knowledge_schema::{
    now_epoch_ms, reconcile_fts5_locked, row_to_doc, row_to_kb, SCHEMA_SQL,
};
use mio_model::{
    KnowledgeBase, KnowledgeDocSourceDto, KnowledgeDocument, KnowledgeDocumentStatus,
    KnowledgeSearchHit, KnowledgeSearchResult,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use thiserror::Error;
use uuid::Uuid;

const SOURCE_PART_BYTES: usize = 512 * 1024;
const RRF_K: f32 = 60.0;

pub type ChunkEmbedder<'a> = (&'a str, &'a dyn Fn(&[String]) -> Vec<Vec<f32>>);
pub type DocChunks = (String, Vec<(String, String)>);

#[derive(Debug, Error)]
pub enum KnowledgeError {
    #[error("SQLite error: {0}")]
    Sqlite(#[from] rusqlite::Error),
    #[error("IO error: {0}")]
    Io(#[from] std::io::Error),
    #[error("Database task join error: {0}")]
    Join(String),
    #[error("{0}")]
    Invalid(String),
}

/// 独立知识库引擎（`knowledge.db`）：100% 兼容 Room `KnowledgeDatabase` v1 四表结构 + FTS5 BM25 与余弦向量 RRF 混合检索。
#[derive(Clone)]
pub struct KnowledgeStore {
    conn: Arc<Mutex<Connection>>,
    fts_reconciled: Arc<AtomicBool>,
}

impl KnowledgeStore {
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

    fn init(mut conn: Connection) -> Result<Self, KnowledgeError> {
        conn.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA foreign_keys = ON;
             PRAGMA busy_timeout = 5000;",
        )?;
        conn.execute_batch(SCHEMA_SQL)?;
        // 与 JVM Room KnowledgeDatabase v1（schemas/.../KnowledgeDatabase/1.json）保持 100% 校验兼容，
        // 避免 Rust 先建库后切换回 JVM Room 触发 identityHash / user_version 报错。
        conn.execute(
            "INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, ?1)",
            params![KNOWLEDGE_ROOM_IDENTITY_HASH],
        )?;
        let current_ver: i32 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if current_ver < KNOWLEDGE_ROOM_SCHEMA_VERSION {
            conn.pragma_update(None, "user_version", KNOWLEDGE_ROOM_SCHEMA_VERSION)?;
        }
        // 打开数据库时一次性对账 FTS5（补齐 JVM Room 写入但未入 FTS5 的分块并清孤儿），
        // 后续增删均随写事务增量维护，彻底消除每次检索的 COUNT(*) + LEFT JOIN 全表扫描。
        reconcile_fts5_locked(&mut conn)?;
        Ok(Self {
            conn: Arc::new(Mutex::new(conn)),
            fts_reconciled: Arc::new(AtomicBool::new(true)),
        })
    }

    fn ensure_fts_reconciled(&self) -> Result<(), KnowledgeError> {
        if self.fts_reconciled.load(Ordering::Acquire) {
            return Ok(());
        }
        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        if !self.fts_reconciled.load(Ordering::Acquire) {
            reconcile_fts5_locked(&mut conn)?;
            self.fts_reconciled.store(true, Ordering::Release);
        }
        Ok(())
    }

    pub async fn run_blocking<T, F>(&self, f: F) -> Result<T, KnowledgeError>
    where
        T: Send + 'static,
        F: FnOnce(&KnowledgeStore) -> Result<T, KnowledgeError> + Send + 'static,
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

    // ── Knowledge Bases ───────────────────────────────────────────────────────

    pub fn list_bases(&self) -> Result<Vec<KnowledgeBase>, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let mut stmt = conn.prepare(
            "SELECT id, name, embedding_model_id, rerank_model_id, top_k, threshold, dimensions, created_at
             FROM knowledge_base ORDER BY created_at DESC, name ASC",
        )?;
        let rows = stmt
            .query_map([], row_to_kb)?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    pub fn get_base(&self, id: &str) -> Result<Option<KnowledgeBase>, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        conn.query_row(
            "SELECT id, name, embedding_model_id, rerank_model_id, top_k, threshold, dimensions, created_at
             FROM knowledge_base WHERE id = ?1",
            params![id],
            row_to_kb,
        )
        .optional()
        .map_err(Into::into)
    }

    pub fn upsert_base(&self, kb: &KnowledgeBase) -> Result<(), KnowledgeError> {
        crate::validate::validate_knowledge_base(kb).map_err(KnowledgeError::Invalid)?;
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let created = if kb.created_at > 0 {
            kb.created_at
        } else {
            now_epoch_ms()
        };
        let clean_name = kb.name.trim();
        conn.execute(
            "INSERT INTO knowledge_base
             (id, name, embedding_model_id, rerank_model_id, top_k, threshold, dimensions, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
             ON CONFLICT(id) DO UPDATE SET
                 name = excluded.name,
                 embedding_model_id = excluded.embedding_model_id,
                 rerank_model_id = excluded.rerank_model_id,
                 top_k = excluded.top_k,
                 threshold = excluded.threshold,
                 dimensions = excluded.dimensions",
            params![
                kb.id,
                clean_name,
                kb.embedding_model_id,
                kb.rerank_model_id,
                kb.top_k,
                kb.threshold as f64,
                kb.dimensions,
                created,
            ],
        )?;
        Ok(())
    }

    pub fn delete_base(&self, id: &str) -> Result<(), KnowledgeError> {
        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM knowledge_chunk_fts5 WHERE kb_id = ?1",
            params![id],
        )?;
        tx.execute("DELETE FROM knowledge_base WHERE id = ?1", params![id])?;
        tx.commit()?;
        Ok(())
    }

    // ── Documents & Indexing ──────────────────────────────────────────────────

    pub fn list_documents(&self, kb_id: &str) -> Result<Vec<KnowledgeDocument>, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let mut stmt = conn.prepare(
            "SELECT id, kb_id, name, char_count, chunk_count, status, fail_reason, created_at
             FROM knowledge_document WHERE kb_id = ?1 ORDER BY created_at DESC, name ASC",
        )?;
        let rows = stmt
            .query_map(params![kb_id], row_to_doc)?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    /// 导入文档字节并完成分段原文落库、智能切块与 FTS5 索引（可选附带外部向量）。
    pub fn import_document(
        &self,
        kb_id: &str,
        file_name: &str,
        mime: &str,
        bytes: &[u8],
    ) -> Result<KnowledgeDocument, KnowledgeError> {
        self.import_document_with_embeddings(kb_id, file_name, mime, bytes, None)
    }

    pub fn import_document_with_embeddings(
        &self,
        kb_id: &str,
        file_name: &str,
        mime: &str,
        bytes: &[u8],
        embedder: Option<ChunkEmbedder<'_>>,
    ) -> Result<KnowledgeDocument, KnowledgeError> {
        let text = decode_stored_source_bytes(file_name, mime, bytes);
        let char_count = text.chars().count() as i32;
        let chunks = chunk_document(file_name, &text);
        let (model_id, vectors) = match embedder {
            Some((mid, f)) => (Some(mid), Some(f(&chunks))),
            None => (None, None),
        };
        self.import_document_prepared(
            kb_id,
            file_name,
            mime,
            bytes,
            char_count,
            &chunks,
            model_id,
            vectors.as_deref(),
            KnowledgeDocumentStatus::Ready,
            "",
        )
    }

    /// 预切块单趟落库：保留原始上传字节于 `knowledge_document_source`（跨核兼容 DOCX/纯文本），
    /// 并精确落盘文档状态（`READY` / `FAILED` / `INDEXING`）与失败原因。
    #[allow(clippy::too_many_arguments)]
    pub fn import_document_prepared(
        &self,
        kb_id: &str,
        file_name: &str,
        mime: &str,
        raw_bytes: &[u8],
        char_count: i32,
        chunks: &[String],
        model_id: Option<&str>,
        vectors: Option<&[Vec<f32>]>,
        status: KnowledgeDocumentStatus,
        fail_reason: &str,
    ) -> Result<KnowledgeDocument, KnowledgeError> {
        if self.get_base(kb_id)?.is_none() {
            return Err(KnowledgeError::Invalid(format!(
                "KnowledgeBase '{kb_id}' not found"
            )));
        }

        let doc_id = Uuid::new_v4().to_string();
        let now = now_epoch_ms();
        let chunk_count = chunks.len() as i32;
        let clean_model = model_id.map(str::trim).filter(|s| !s.is_empty());

        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        let tx = conn.transaction()?;

        tx.execute(
            "INSERT INTO knowledge_document
             (id, kb_id, name, mime, char_count, chunk_count, status, fail_reason, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![
                doc_id,
                kb_id,
                file_name,
                mime,
                char_count,
                chunk_count,
                status.as_db_str(),
                fail_reason,
                now,
            ],
        )?;

        // 按 512KB 分段存原始字节（兼容 JVM 写入的原始 DOCX / 纯文本）
        for (idx, part_bytes) in raw_bytes.chunks(SOURCE_PART_BYTES).enumerate() {
            tx.execute(
                "INSERT INTO knowledge_document_source (doc_id, part, content) VALUES (?1, ?2, ?3)",
                params![doc_id, idx as i32, part_bytes],
            )?;
        }

        for (i, chunk) in chunks.iter().enumerate() {
            let chunk_id = Uuid::new_v4().to_string();
            let (emb_blob, mid_col, dim): (Option<Vec<u8>>, Option<&str>, Option<i32>) =
                match (clean_model, vectors.and_then(|vs| vs.get(i))) {
                    (Some(mid), Some(v)) if !v.is_empty() && v.iter().all(|x| x.is_finite()) => {
                        (Some(encode_embedding(v)), Some(mid), Some(v.len() as i32))
                    }
                    _ => (None, None, None),
                };

            tx.execute(
                "INSERT INTO knowledge_chunk (id, doc_id, kb_id, text, embedding, model, dim, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                params![chunk_id, doc_id, kb_id, chunk, emb_blob, mid_col, dim, now],
            )?;
            let tokenized = tokenize_for_fts(chunk);
            tx.execute(
                "INSERT INTO knowledge_chunk_fts5 (chunk_id, kb_id, tokenized_text) VALUES (?1, ?2, ?3)",
                params![chunk_id, kb_id, tokenized],
            )?;
        }

        tx.commit()?;

        Ok(KnowledgeDocument {
            id: doc_id,
            kb_id: kb_id.to_string(),
            name: file_name.to_string(),
            char_count,
            chunk_count,
            status,
            fail_reason: fail_reason.to_string(),
            created_at: now,
        })
    }

    pub fn set_document_status(
        &self,
        doc_id: &str,
        status: KnowledgeDocumentStatus,
        fail_reason: &str,
    ) -> Result<(), KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        conn.execute(
            "UPDATE knowledge_document SET status = ?1, fail_reason = ?2 WHERE id = ?3",
            params![status.as_db_str(), fail_reason, doc_id],
        )?;
        Ok(())
    }

    /// 仅当文档当前仍处于 `expected_status` 时条件更新为 `new_status`，防止过期 Drop/取消回写覆盖已就绪或新一轮重试的文档。
    pub fn set_document_status_if_current(
        &self,
        doc_id: &str,
        expected_status: KnowledgeDocumentStatus,
        new_status: KnowledgeDocumentStatus,
        fail_reason: &str,
    ) -> Result<bool, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let changed = conn.execute(
            "UPDATE knowledge_document SET status = ?1, fail_reason = ?2 WHERE id = ?3 AND status = ?4",
            params![
                new_status.as_db_str(),
                fail_reason,
                doc_id,
                expected_status.as_db_str()
            ],
        )?;
        Ok(changed > 0)
    }

    pub fn read_document_source(
        &self,
        doc_id: &str,
    ) -> Result<Option<KnowledgeDocSourceDto>, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let meta: Option<(String, String)> = conn
            .query_row(
                "SELECT name, mime FROM knowledge_document WHERE id = ?1",
                params![doc_id],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;
        let Some((name, mime)) = meta else {
            return Ok(None);
        };
        let mut stmt = conn.prepare(
            "SELECT content FROM knowledge_document_source WHERE doc_id = ?1 ORDER BY part ASC",
        )?;
        let mut raw = Vec::new();
        let rows = stmt.query_map(params![doc_id], |r| r.get::<_, Vec<u8>>(0))?;
        for part in rows {
            raw.extend_from_slice(&part?);
        }
        let text = decode_stored_source_bytes(&name, &mime, &raw);
        Ok(Some(KnowledgeDocSourceDto { name, text }))
    }

    pub fn rename_document(&self, doc_id: &str, new_name: &str) -> Result<(), KnowledgeError> {
        let clean = new_name.trim();
        if clean.is_empty() {
            return Err(KnowledgeError::Invalid("文档名称不能为空".into()));
        }
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        conn.execute(
            "UPDATE knowledge_document SET name = ?1 WHERE id = ?2",
            params![clean, doc_id],
        )?;
        Ok(())
    }

    pub fn delete_document(&self, doc_id: &str) -> Result<(), KnowledgeError> {
        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM knowledge_chunk_fts5 WHERE chunk_id IN (SELECT id FROM knowledge_chunk WHERE doc_id = ?1)",
            params![doc_id],
        )?;
        tx.execute("DELETE FROM knowledge_document WHERE id = ?1", params![doc_id])?;
        tx.commit()?;
        Ok(())
    }

    pub fn import_document_with_precomputed_vectors(
        &self,
        kb_id: &str,
        file_name: &str,
        mime: &str,
        bytes: &[u8],
        model_id: Option<&str>,
        vectors: Option<&[Vec<f32>]>,
    ) -> Result<KnowledgeDocument, KnowledgeError> {
        let embedder_closure = |chunks: &[String]| -> Vec<Vec<f32>> {
            match vectors {
                Some(v) => v.iter().take(chunks.len()).cloned().collect(),
                None => Vec::new(),
            }
        };
        let emb_opt: Option<ChunkEmbedder<'_>> = match (model_id, vectors) {
            (Some(mid), Some(_)) if !mid.trim().is_empty() => Some((mid, &embedder_closure)),
            _ => None,
        };
        self.import_document_with_embeddings(kb_id, file_name, mime, bytes, emb_opt)
    }

    pub fn list_chunks_for_kb(&self, kb_id: &str) -> Result<Vec<(String, String)>, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let mut stmt = conn.prepare("SELECT id, text FROM knowledge_chunk WHERE kb_id = ?1")?;
        let rows = stmt
            .query_map(params![kb_id], |r| Ok((r.get(0)?, r.get(1)?)))?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    pub fn list_chunks_for_doc(&self, doc_id: &str) -> Result<Option<DocChunks>, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let kb_id: Option<String> = conn
            .query_row(
                "SELECT kb_id FROM knowledge_document WHERE id = ?1",
                params![doc_id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(kb_id) = kb_id else {
            return Ok(None);
        };
        let mut stmt = conn.prepare("SELECT id, text FROM knowledge_chunk WHERE doc_id = ?1")?;
        let rows = stmt
            .query_map(params![doc_id], |r| Ok((r.get(0)?, r.get(1)?)))?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(Some((kb_id, rows)))
    }

    pub fn update_chunk_embeddings(
        &self,
        model_id: &str,
        updates: &[(String, Vec<f32>)],
    ) -> Result<usize, KnowledgeError> {
        if updates.is_empty() {
            return Ok(0);
        }
        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        let tx = conn.transaction()?;
        let mut updated = 0usize;
        for (chunk_id, vec) in updates {
            if vec.is_empty() || !vec.iter().all(|x| x.is_finite()) {
                continue;
            }
            let blob = encode_embedding(vec);
            let dim = vec.len() as i32;
            tx.execute(
                "UPDATE knowledge_chunk SET embedding = ?1, model = ?2, dim = ?3 WHERE id = ?4",
                params![blob, model_id, dim, chunk_id],
            )?;
            updated += 1;
        }
        tx.commit()?;
        Ok(updated)
    }

    /// 仅重建单个文档的 FTS5 索引（供单文档重试使用，避免整库全量删插锁表）。
    pub fn rebuild_document_fts(&self, doc_id: &str) -> Result<usize, KnowledgeError> {
        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM knowledge_chunk_fts5
             WHERE chunk_id IN (SELECT id FROM knowledge_chunk WHERE doc_id = ?1)",
            params![doc_id],
        )?;
        let rows: Vec<(String, String, String)> = {
            let mut stmt =
                tx.prepare("SELECT id, kb_id, text FROM knowledge_chunk WHERE doc_id = ?1")?;
            let collected = stmt
                .query_map(params![doc_id], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
                .collect::<Result<Vec<_>, _>>()?;
            collected
        };
        let count = rows.len();
        for (cid, kb_id, text) in rows {
            let tokenized = tokenize_for_fts(&text);
            tx.execute(
                "INSERT INTO knowledge_chunk_fts5 (chunk_id, kb_id, tokenized_text) VALUES (?1, ?2, ?3)",
                params![cid, kb_id, tokenized],
            )?;
        }
        tx.commit()?;
        Ok(count)
    }

    /// 重建整库的 FTS5 索引（供旧 Room `knowledge.db` 首次在 Rust 打开或 `/rebuild` 时使用）。
    pub fn rebuild_base(&self, kb_id: &str) -> Result<usize, KnowledgeError> {
        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM knowledge_chunk_fts5 WHERE kb_id = ?1",
            params![kb_id],
        )?;
        let rows: Vec<(String, String)> = {
            let mut stmt = tx.prepare("SELECT id, text FROM knowledge_chunk WHERE kb_id = ?1")?;
            let collected = stmt
                .query_map(params![kb_id], |r| Ok((r.get(0)?, r.get(1)?)))?
                .collect::<Result<Vec<_>, _>>()?;
            collected
        };
        let count = rows.len();
        for (cid, text) in rows {
            let tokenized = tokenize_for_fts(&text);
            tx.execute(
                "INSERT INTO knowledge_chunk_fts5 (chunk_id, kb_id, tokenized_text) VALUES (?1, ?2, ?3)",
                params![cid, kb_id, tokenized],
            )?;
        }
        tx.commit()?;
        Ok(count)
    }

    /// 统计与当前知识库 `embedding_model_id` / `dimensions` 不一致或尚未向量化的陈旧块数。
    pub fn stale_count(&self, kb_id: &str) -> Result<i32, KnowledgeError> {
        let Some(kb) = self.get_base(kb_id)? else {
            return Ok(0);
        };
        if kb.embedding_model_id.trim().is_empty() {
            return Ok(0);
        }
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let count: i32 = match kb.dimensions {
            Some(dim) => conn.query_row(
                "SELECT COUNT(*) FROM knowledge_chunk
                 WHERE kb_id = ?1 AND (embedding IS NULL OR model IS NULL OR model != ?2 OR dim IS NULL OR dim != ?3)",
                params![kb_id, kb.embedding_model_id, dim],
                |r| r.get(0),
            )?,
            None => conn.query_row(
                "SELECT COUNT(*) FROM knowledge_chunk
                 WHERE kb_id = ?1 AND (embedding IS NULL OR model IS NULL OR model != ?2)",
                params![kb_id, kb.embedding_model_id],
                |r| r.get(0),
            )?,
        };
        Ok(count)
    }

    // ── Hybrid Search (FTS5 BM25 + Cosine Vector RRF) ─────────────────────────

    /// 混合检索：同时支持纯 FTS5 BM25 检索与（传入 `query_embedding` 时的）FTS5 + 余弦向量 RRF 融合。
    pub fn search(
        &self,
        kb_id: &str,
        query: &str,
        query_embedding: Option<&[f32]>,
    ) -> Result<KnowledgeSearchResult, KnowledgeError> {
        self.search_with_limit(kb_id, query, query_embedding, None)
    }

    pub fn search_with_limit(
        &self,
        kb_id: &str,
        query: &str,
        query_embedding: Option<&[f32]>,
        override_top_k: Option<usize>,
    ) -> Result<KnowledgeSearchResult, KnowledgeError> {
        let Some(kb) = self.get_base(kb_id)? else {
            return Ok(KnowledgeSearchResult::default());
        };
        let top_k = override_top_k
            .unwrap_or_else(|| kb.top_k.max(1) as usize)
            .clamp(1, 200);

        self.ensure_fts_reconciled()?;

        let conn = self.conn.lock().expect("knowledge db lock poisoned");

        // 1. 加载文档名映射
        let mut doc_names: HashMap<String, String> = HashMap::new();
        {
            let mut stmt = conn.prepare("SELECT id, name FROM knowledge_document WHERE kb_id = ?1")?;
            let rows = stmt.query_map(params![kb_id], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
            for r in rows.flatten() {
                doc_names.insert(r.0, r.1);
            }
        }

        // 2. FTS5 BM25 路
        let mut fts_ranks: HashMap<String, (usize, f32)> = HashMap::new();
        let mut chunk_cache: HashMap<String, (String, String)> = HashMap::new();
        if let Some(fts_q) = build_fts_query(query) {
            let mut stmt = conn.prepare(
                "SELECT f.chunk_id, c.doc_id, c.text, bm25(knowledge_chunk_fts5) AS score
                 FROM knowledge_chunk_fts5 f
                 JOIN knowledge_chunk c ON c.id = f.chunk_id
                 WHERE f.kb_id = ?1 AND knowledge_chunk_fts5 MATCH ?2
                 ORDER BY score ASC
                 LIMIT ?3",
            )?;
            let limit = (top_k * 4) as i64;
            let rows = stmt.query_map(params![kb_id, fts_q, limit], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, f64>(3)?,
                ))
            })?;
            for (rank, row) in rows.flatten().enumerate() {
                let (cid, doc_id, text, bm25_raw) = row;
                // SQLite bm25() 越小越相关（常为负值），归一化到 (0, 1]
                let norm = 1.0f32 / (1.0f32 + (-bm25_raw as f32).max(0.0).recip().min(10.0));
                fts_ranks.insert(cid.clone(), (rank + 1, norm));
                chunk_cache.insert(cid, (doc_id, text));
            }
        }

        // 3. 向量余弦路（无 query_embedding 时仅做轻计数，跳过全表 BLOB 扫描；有向量时下推 SQL WHERE 过滤）
        let embedded_count: i32 = conn
            .query_row(
                "SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id = ?1 AND embedding IS NOT NULL",
                params![kb_id],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let mut candidate_count = 0i32;
        let mut best_vec_score: Option<f32> = None;
        // 流式 Top-K 有界容器：仅扫描 `(id, embedding)`，零堆分配直接对 BLOB 切片算余弦，
        // 只保留前 `top_k * 4` 个命中 ID，彻底消除大知识库检索把全表文本/向量拉进内存的峰值尖刺。
        let vec_limit = (top_k * 4).max(1);
        let mut vec_top: Vec<(String, f32)> = Vec::with_capacity(vec_limit);

        if let Some(q_vec) = query_embedding.filter(|v| !v.is_empty() && v.iter().all(|x| x.is_finite())) {
            let expected_model = if kb.embedding_model_id.is_empty() {
                None
            } else {
                Some(kb.embedding_model_id.as_str())
            };
            let mut stmt = conn.prepare(
                "SELECT id, embedding FROM knowledge_chunk
                 WHERE kb_id = ?1 AND embedding IS NOT NULL
                   AND (?2 IS NULL OR model = ?2)
                   AND (?3 IS NULL OR dim = ?3)",
            )?;
            let mut rows = stmt.query(params![kb_id, expected_model, kb.dimensions])?;
            while let Some(row) = rows.next()? {
                let Ok(emb_bytes) = row.get_ref(1)?.as_blob() else {
                    continue;
                };
                let Some(sim) = cosine_similarity_le_bytes(q_vec, emb_bytes) else {
                    continue;
                };
                candidate_count += 1;
                best_vec_score = Some(best_vec_score.map_or(sim, |b| b.max(sim)));
                if sim < kb.threshold {
                    continue;
                }
                if vec_top.len() < vec_limit {
                    if let Ok(cid) = row.get_ref(0)?.as_str() {
                        vec_top.push((cid.to_string(), sim));
                    }
                } else if let Some((min_idx, &(_, min_sim))) = vec_top
                    .iter()
                    .enumerate()
                    .min_by(|a, b| a.1 .1.total_cmp(&b.1 .1))
                {
                    if sim > min_sim {
                        if let Ok(cid) = row.get_ref(0)?.as_str() {
                            vec_top[min_idx] = (cid.to_string(), sim);
                        }
                    }
                }
            }
        }

        vec_top.sort_by(|a, b| b.1.total_cmp(&a.1));
        let mut vec_ranks: HashMap<String, (usize, f32)> = HashMap::new();
        // 仅对真正入围 Top-K 且 FTS 未缓存的少量 chunk 回表取 `doc_id` 与 `text`
        let mut fetch_chunk = conn.prepare("SELECT doc_id, text FROM knowledge_chunk WHERE id = ?1")?;
        for (idx, (cid, sim)) in vec_top.into_iter().enumerate() {
            if !chunk_cache.contains_key(&cid) {
                if let Ok((doc_id, text)) = fetch_chunk.query_row(params![&cid], |r| {
                    Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
                }) {
                    chunk_cache.insert(cid.clone(), (doc_id, text));
                }
            }
            vec_ranks.insert(cid, (idx + 1, sim));
        }

        // 4. 加权 RRF 融合排序（1:1 对齐 JVM HybridFusion.kt：按 RRF 排序，按校准相似度展示，消除双路命中得分反低于单路余弦的尺度倒挂）
        const WEIGHT_VECTOR: f32 = 0.65;
        const WEIGHT_LEXICAL: f32 = 0.35;
        let max_fts = fts_ranks
            .values()
            .map(|(_, norm)| *norm)
            .fold(0.0f32, f32::max)
            .max(1e-4);
        let mut merged: Vec<(String, f32, f32)> = Vec::new();
        for cid in chunk_cache.keys() {
            let fts_entry = fts_ranks.get(cid);
            let vec_entry = vec_ranks.get(cid);
            if fts_entry.is_none() && vec_entry.is_none() {
                continue;
            }
            let rrf = vec_entry.map_or(0.0, |(vr, _)| WEIGHT_VECTOR / (RRF_K + *vr as f32))
                + fts_entry.map_or(0.0, |(fr, _)| WEIGHT_LEXICAL / (RRF_K + *fr as f32));
            let display = vec_entry.map(|(_, sim)| *sim).unwrap_or_else(|| {
                let norm = fts_entry.map_or(0.0, |(_, n)| *n);
                (0.55 + 0.35 * (norm / max_fts)).clamp(0.0, 0.95)
            });
            if vec_entry.is_none() && display < kb.threshold {
                continue;
            }
            merged.push((cid.clone(), rrf, display));
        }
        merged.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| b.2.total_cmp(&a.2)));
        merged.truncate(top_k);

        let hits: Vec<KnowledgeSearchHit> = merged
            .into_iter()
            .filter_map(|(cid, _rrf, score)| {
                let (doc_id, text) = chunk_cache.get(&cid)?;
                let doc_name = doc_names
                    .get(doc_id)
                    .cloned()
                    .unwrap_or_else(|| doc_id.clone());
                Some(KnowledgeSearchHit {
                    chunk_id: cid,
                    doc_name,
                    text: text.clone(),
                    score,
                })
            })
            .collect();

        let best_score = best_vec_score.or_else(|| hits.first().map(|h| h.score));
        let total_candidates = if candidate_count > 0 {
            candidate_count
        } else {
            fts_ranks.len() as i32
        };

        Ok(KnowledgeSearchResult {
            hits,
            embedded_count,
            candidate_count: total_candidates,
            best_score,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fts5_reconciles_once_at_open_and_stays_synced_without_per_query_scan() {
        let dir = std::env::temp_dir().join(format!("mio_kb_fts_once_{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db_path = dir.join("knowledge.db");

        // 模拟外部（JVM Room）写入分块而未写 FTS5
        {
            let conn = Connection::open(&db_path).unwrap();
            conn.execute_batch(SCHEMA_SQL).unwrap();
            conn.execute(
                "INSERT INTO knowledge_base VALUES ('kb1', 'Base', '', '', 5, 0.2, NULL, 1)",
                [],
            )
            .unwrap();
            conn.execute(
                "INSERT INTO knowledge_document VALUES ('d1', 'kb1', 'doc.txt', 'text/plain', 10, 1, 'READY', '', 1)",
                [],
            )
            .unwrap();
            conn.execute(
                "INSERT INTO knowledge_chunk VALUES ('c1', 'd1', 'kb1', 'café über Привет token', NULL, NULL, NULL, 1)",
                [],
            )
            .unwrap();
        }

        // open() 即完成一次性对账，无需等到 search 才扫描补齐
        let store = KnowledgeStore::open(&db_path).unwrap();
        assert!(store.fts_reconciled.load(Ordering::Acquire));
        {
            let conn = Connection::open(&db_path).unwrap();
            let fts_count: i64 = conn
                .query_row("SELECT COUNT(*) FROM knowledge_chunk_fts5", [], |r| r.get(0))
                .unwrap();
            assert_eq!(fts_count, 1, "FTS5 must be reconciled on open() before any search");
        }

        // Unicode 关键词（café / Привет）检索命中
        assert_eq!(store.search("kb1", "CAFÉ", None).unwrap().hits.len(), 1);
        assert_eq!(store.search("kb1", "привет", None).unwrap().hits.len(), 1);

        // 增量写入与删除后 FTS5 保持一致且不触发全表重建
        let doc2 = store
            .import_document("kb1", "n2.txt", "text/plain", b"incremental rocket fuel")
            .unwrap();
        assert_eq!(store.search("kb1", "rocket", None).unwrap().hits.len(), 1);
        store.delete_document(&doc2.id).unwrap();
        assert!(store.search("kb1", "rocket", None).unwrap().hits.is_empty());

        drop(store);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn rebuild_document_fts_only_reindexes_target_document_without_touching_siblings() {
        let store = KnowledgeStore::open_in_memory().unwrap();
        store
            .upsert_base(&KnowledgeBase {
                id: "kb-doc-fts".into(),
                name: "KB".into(),
                embedding_model_id: String::new(),
                rerank_model_id: String::new(),
                top_k: 5,
                threshold: 0.1,
                dimensions: None,
                created_at: 1,
            })
            .unwrap();
        let d1 = store
            .import_document("kb-doc-fts", "a.txt", "text/plain", b"alpha photon")
            .unwrap();
        let _d2 = store
            .import_document("kb-doc-fts", "b.txt", "text/plain", b"beta neutron")
            .unwrap();

        // Wipe only d1's FTS5 row to simulate stale/missing FTS for d1 while leaving d2 intact
        {
            let conn = store.conn.lock().unwrap();
            conn.execute(
                "DELETE FROM knowledge_chunk_fts5 WHERE chunk_id IN (SELECT id FROM knowledge_chunk WHERE doc_id = ?1)",
                params![d1.id],
            )
            .unwrap();
        }
        assert!(store.search("kb-doc-fts", "photon", None).unwrap().hits.is_empty());
        assert_eq!(store.search("kb-doc-fts", "neutron", None).unwrap().hits.len(), 1);

        let rebuilt = store.rebuild_document_fts(&d1.id).unwrap();
        assert_eq!(rebuilt, 1);
        assert_eq!(store.search("kb-doc-fts", "photon", None).unwrap().hits.len(), 1);
        assert_eq!(store.search("kb-doc-fts", "neutron", None).unwrap().hits.len(), 1);
    }

    #[test]
    fn corrupt_nan_embedding_blob_cannot_win_rank_one_and_blank_rename_is_rejected() {
        let store = KnowledgeStore::open_in_memory().unwrap();
        store
            .upsert_base(&KnowledgeBase {
                id: "kb-nan".into(),
                name: "KB".into(),
                embedding_model_id: "emb".into(),
                rerank_model_id: String::new(),
                top_k: 5,
                threshold: 0.5,
                dimensions: Some(3),
                created_at: 1,
            })
            .unwrap();
        let d1 = store
            .import_document("kb-nan", "good.txt", "text/plain", b"good content")
            .unwrap();
        let d2 = store
            .import_document("kb-nan", "corrupt.txt", "text/plain", b"corrupt content")
            .unwrap();

        // 空白重命名必须拒绝，绝不把文档名写空
        assert!(store.rename_document(&d1.id, "   ").is_err());

        // 通过 update_chunk_embeddings 写入合法向量，再直接往 DB 注入损坏的 NaN BLOB
        let (_, good_chunks) = store.list_chunks_for_doc(&d1.id).unwrap().unwrap();
        let (_, bad_chunks) = store.list_chunks_for_doc(&d2.id).unwrap().unwrap();
        assert_eq!(
            store
                .update_chunk_embeddings("emb", &[(bad_chunks[0].0.clone(), vec![f32::NAN, 1.0, 0.0])])
                .unwrap(),
            0,
            "update_chunk_embeddings must skip non-finite vectors"
        );
        store
            .update_chunk_embeddings("emb", &[(good_chunks[0].0.clone(), vec![1.0, 0.0, 0.0])])
            .unwrap();
        {
            let conn = store.conn.lock().unwrap();
            let nan_blob = encode_embedding(&[f32::NAN, 1.0, 0.0]);
            conn.execute(
                "UPDATE knowledge_chunk SET embedding = ?1, model = 'emb', dim = 3 WHERE id = ?2",
                params![nan_blob, bad_chunks[0].0],
            )
            .unwrap();
        }
        let res = store.search("kb-nan", "zzz_no_fts_match", Some(&[1.0, 0.0, 0.0])).unwrap();
        assert_eq!(res.hits.len(), 1);
        assert_eq!(res.hits[0].doc_name, "good.txt");
        assert!(res.hits[0].score.is_finite());
    }
}
