use crate::chunker::{build_fts_query, cosine_similarity_le_bytes};
use crate::knowledge_db::{KnowledgeError, KnowledgeStore};
use mio_model::{KnowledgeSearchHit, KnowledgeSearchResult};
use rusqlite::params;
use std::collections::HashMap;

const RRF_K: f32 = 60.0;

impl KnowledgeStore {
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
            let rows = stmt.query_map(params![kb_id], |r| {
                Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
            })?;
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

        if let Some(q_vec) =
            query_embedding.filter(|v| !v.is_empty() && v.iter().all(|x| x.is_finite()))
        {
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
        let mut fetch_chunk =
            conn.prepare("SELECT doc_id, text FROM knowledge_chunk WHERE id = ?1")?;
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

        // 4. 加权 RRF 融合排序（按 RRF 排序，按校准相似度展示，消除双路命中得分反低于单路余弦的尺度倒挂）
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
