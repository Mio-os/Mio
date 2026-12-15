use crate::chunker::{
    build_fts_query, chunk_text, cosine_similarity_le_bytes, encode_embedding, tokenize_for_fts,
    DEFAULT_CHUNK_CHARS, DEFAULT_CHUNK_OVERLAP,
};
use mio_model::{
    KnowledgeBase, KnowledgeDocSourceDto, KnowledgeDocument, KnowledgeDocumentStatus,
    KnowledgeSearchHit, KnowledgeSearchResult,
};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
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

    fn init(conn: Connection) -> Result<Self, KnowledgeError> {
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
        Ok(Self {
            conn: Arc::new(Mutex::new(conn)),
        })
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
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let created = if kb.created_at > 0 {
            kb.created_at
        } else {
            now_epoch_ms()
        };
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
                kb.name,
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
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        conn.execute(
            "DELETE FROM knowledge_chunk_fts5 WHERE kb_id = ?1",
            params![id],
        )?;
        conn.execute("DELETE FROM knowledge_base WHERE id = ?1", params![id])?;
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
        if self.get_base(kb_id)?.is_none() {
            return Err(KnowledgeError::Invalid(format!(
                "KnowledgeBase '{kb_id}' not found"
            )));
        }
        let text = String::from_utf8_lossy(bytes).to_string();
        let char_count = text.chars().count() as i32;
        let chunks = chunk_text(&text, DEFAULT_CHUNK_CHARS, DEFAULT_CHUNK_OVERLAP);
        let embeddings = embedder.map(|(model_id, f)| (model_id.to_string(), f(&chunks)));

        let doc_id = Uuid::new_v4().to_string();
        let now = now_epoch_ms();
        let chunk_count = chunks.len() as i32;

        let mut conn = self.conn.lock().expect("knowledge db lock poisoned");
        let tx = conn.transaction()?;

        tx.execute(
            "INSERT INTO knowledge_document
             (id, kb_id, name, mime, char_count, chunk_count, status, fail_reason, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, '', ?8)",
            params![
                doc_id,
                kb_id,
                file_name,
                mime,
                char_count,
                chunk_count,
                KnowledgeDocumentStatus::Ready.as_db_str(),
                now,
            ],
        )?;

        // 按 512KB 分段存原文，严格对齐 Room CursorWindow 约束
        for (idx, part_bytes) in bytes.chunks(SOURCE_PART_BYTES).enumerate() {
            tx.execute(
                "INSERT INTO knowledge_document_source (doc_id, part, content) VALUES (?1, ?2, ?3)",
                params![doc_id, idx as i32, part_bytes],
            )?;
        }

        for (i, chunk) in chunks.iter().enumerate() {
            let chunk_id = Uuid::new_v4().to_string();
            let (emb_blob, model_id, dim): (Option<Vec<u8>>, Option<String>, Option<i32>) =
                match &embeddings {
                    Some((mid, vecs)) => match vecs.get(i) {
                        Some(v) if !v.is_empty() => {
                            (Some(encode_embedding(v)), Some(mid.clone()), Some(v.len() as i32))
                        }
                        _ => (None, None, None),
                    },
                    None => (None, None, None),
                };

            tx.execute(
                "INSERT INTO knowledge_chunk (id, doc_id, kb_id, text, embedding, model, dim, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                params![chunk_id, doc_id, kb_id, chunk, emb_blob, model_id, dim, now],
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
            status: KnowledgeDocumentStatus::Ready,
            fail_reason: String::new(),
            created_at: now,
        })
    }

    pub fn read_document_source(
        &self,
        doc_id: &str,
    ) -> Result<Option<KnowledgeDocSourceDto>, KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let name: Option<String> = conn
            .query_row(
                "SELECT name FROM knowledge_document WHERE id = ?1",
                params![doc_id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(name) = name else {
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
        Ok(Some(KnowledgeDocSourceDto {
            name,
            text: String::from_utf8_lossy(&raw).to_string(),
        }))
    }

    pub fn rename_document(&self, doc_id: &str, new_name: &str) -> Result<(), KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        conn.execute(
            "UPDATE knowledge_document SET name = ?1 WHERE id = ?2",
            params![new_name.trim(), doc_id],
        )?;
        Ok(())
    }

    pub fn delete_document(&self, doc_id: &str) -> Result<(), KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        conn.execute(
            "DELETE FROM knowledge_chunk_fts5 WHERE chunk_id IN (SELECT id FROM knowledge_chunk WHERE doc_id = ?1)",
            params![doc_id],
        )?;
        conn.execute("DELETE FROM knowledge_document WHERE id = ?1", params![doc_id])?;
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
            if vec.is_empty() {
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

    /// 重建单个文档或整库的 FTS5 索引（供旧 Room `knowledge.db` 首次在 Rust 打开或 `/rebuild` 时使用）。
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

    pub fn retry_document(&self, doc_id: &str) -> Result<(), KnowledgeError> {
        let conn = self.conn.lock().expect("knowledge db lock poisoned");
        let kb_id: Option<String> = conn
            .query_row(
                "SELECT kb_id FROM knowledge_document WHERE id = ?1",
                params![doc_id],
                |r| r.get(0),
            )
            .optional()?;
        drop(conn);
        if let Some(kb) = kb_id {
            let _ = self.rebuild_base(&kb)?;
            let conn = self.conn.lock().expect("knowledge db lock poisoned");
            conn.execute(
                "UPDATE knowledge_document SET status = 'READY', fail_reason = '' WHERE id = ?1",
                params![doc_id],
            )?;
        }
        Ok(())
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
        let top_k = override_top_k.unwrap_or_else(|| kb.top_k.max(1) as usize).max(1);

        // 若该库曾被 JVM Room 增删过文档导致 FTS5 块数漂移，首次查询自动惰性重建 FTS5 索引
        let need_fts_backfill = {
            let conn = self.conn.lock().expect("knowledge db lock poisoned");
            let chunk_total: i64 = conn.query_row(
                "SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id = ?1",
                params![kb_id],
                |r| r.get(0),
            )?;
            let fts_total: i64 = conn.query_row(
                "SELECT COUNT(*) FROM knowledge_chunk_fts5 WHERE kb_id = ?1",
                params![kb_id],
                |r| r.get(0),
            )?;
            chunk_total != fts_total
        };
        if need_fts_backfill {
            let _ = self.rebuild_base(kb_id);
        }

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

        if let Some(q_vec) = query_embedding {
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

fn row_to_kb(row: &rusqlite::Row<'_>) -> rusqlite::Result<KnowledgeBase> {
    Ok(KnowledgeBase {
        id: row.get(0)?,
        name: row.get(1)?,
        embedding_model_id: row.get(2)?,
        rerank_model_id: row.get(3)?,
        top_k: row.get(4)?,
        threshold: row.get::<_, f64>(5)? as f32,
        dimensions: row.get(6)?,
        created_at: row.get(7)?,
    })
}

fn row_to_doc(row: &rusqlite::Row<'_>) -> rusqlite::Result<KnowledgeDocument> {
    let status_str: String = row.get(5)?;
    Ok(KnowledgeDocument {
        id: row.get(0)?,
        kb_id: row.get(1)?,
        name: row.get(2)?,
        char_count: row.get(3)?,
        chunk_count: row.get(4)?,
        status: KnowledgeDocumentStatus::parse_db(&status_str),
        fail_reason: row.get(6)?,
        created_at: row.get(7)?,
    })
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

pub const KNOWLEDGE_ROOM_SCHEMA_VERSION: i32 = 1;
pub const KNOWLEDGE_ROOM_IDENTITY_HASH: &str = "cbde3d3c0299247413bdf2948b8ac32a";

const SCHEMA_SQL: &str = r#"
CREATE TABLE IF NOT EXISTS `knowledge_base` (
    `id` TEXT NOT NULL,
    `name` TEXT NOT NULL,
    `embedding_model_id` TEXT NOT NULL,
    `rerank_model_id` TEXT NOT NULL,
    `top_k` INTEGER NOT NULL,
    `threshold` REAL NOT NULL,
    `dimensions` INTEGER,
    `created_at` INTEGER NOT NULL,
    PRIMARY KEY(`id`)
);

CREATE TABLE IF NOT EXISTS `knowledge_document` (
    `id` TEXT NOT NULL,
    `kb_id` TEXT NOT NULL,
    `name` TEXT NOT NULL,
    `mime` TEXT NOT NULL,
    `char_count` INTEGER NOT NULL,
    `chunk_count` INTEGER NOT NULL,
    `status` TEXT NOT NULL,
    `fail_reason` TEXT NOT NULL,
    `created_at` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`kb_id`) REFERENCES `knowledge_base`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS `index_knowledge_document_kb_id` ON `knowledge_document` (`kb_id`);

CREATE TABLE IF NOT EXISTS `knowledge_document_source` (
    `doc_id` TEXT NOT NULL,
    `part` INTEGER NOT NULL,
    `content` BLOB NOT NULL,
    PRIMARY KEY(`doc_id`, `part`),
    FOREIGN KEY(`doc_id`) REFERENCES `knowledge_document`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS `knowledge_chunk` (
    `id` TEXT NOT NULL,
    `doc_id` TEXT NOT NULL,
    `kb_id` TEXT NOT NULL,
    `text` TEXT NOT NULL,
    `embedding` BLOB,
    `model` TEXT,
    `dim` INTEGER,
    `created_at` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`doc_id`) REFERENCES `knowledge_document`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS `index_knowledge_chunk_doc_id` ON `knowledge_chunk` (`doc_id`);
CREATE INDEX IF NOT EXISTS `index_knowledge_chunk_kb_id` ON `knowledge_chunk` (`kb_id`);

CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);

-- 独立使用 `knowledge_chunk_fts5`，彻底避免与 JVM Room `KnowledgeFtsIndex` 的 FTS4 表 `knowledge_chunk_fts` 同名冲突
CREATE VIRTUAL TABLE IF NOT EXISTS knowledge_chunk_fts5 USING fts5(
    chunk_id UNINDEXED,
    kb_id UNINDEXED,
    tokenized_text
);
"#;
