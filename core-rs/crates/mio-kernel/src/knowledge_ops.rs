//! 知识库异步协调器：串联文档正文解析、单趟上下文切块、远端 `/embeddings` 批量向量化、混合 RRF 检索与 `/rerank` 精排。
//! 导入/重试时若知识库配置了嵌入模型而远端向量化失败，如实将文档标为 `FAILED` 并落盘 `fail_reason`，绝不静默标为 `READY`。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_knowledge::{
    chunk_document, extract_document_text as parse_document_text, KnowledgeSearcher,
    KnowledgeStore,
};
use mio_llm::{EmbeddingInputType, LlmClient};
use mio_model::{
    flow_modules, flow_ports, KnowledgeDocument, KnowledgeDocumentStatus, KnowledgeSearchResult,
    ModelInfo, Provider,
};
use mio_session::{FlowMeta, FlowTelemetryHub};
use std::fmt;

/// 类型化文档导入错误，供 HTTP 路由精确映射 `404` / `400` / `500`（取代脆弱子串匹配）。
#[derive(Debug, Clone)]
pub enum KnowledgeImportError {
    NotFound(String),
    InvalidInput(String),
    Internal(String),
}

impl fmt::Display for KnowledgeImportError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::NotFound(m) | Self::InvalidInput(m) | Self::Internal(m) => f.write_str(m),
        }
    }
}

impl std::error::Error for KnowledgeImportError {}

impl From<KnowledgeImportError> for String {
    fn from(err: KnowledgeImportError) -> Self {
        err.to_string()
    }
}

#[derive(Clone)]
pub struct KnowledgePipeline {
    db: MioDb,
    llm: LlmClient,
    store: KnowledgeStore,
    flow: FlowTelemetryHub,
}

impl KnowledgePipeline {
    pub fn new(db: MioDb, llm: LlmClient, store: KnowledgeStore, flow: FlowTelemetryHub) -> Self {
        Self {
            db,
            llm,
            store,
            flow,
        }
    }

    async fn resolve_model(&self, model_id_or_wire: &str) -> Option<(Provider, ModelInfo)> {
        let wanted = model_id_or_wire.trim().to_string();
        if wanted.is_empty() {
            return None;
        }
        let db = self.db.clone();
        db.run_blocking(move |d| {
            let models = d.list_models(None)?;
            let Some(model) = models
                .into_iter()
                .find(|m| m.id == wanted || m.wire_id == wanted)
            else {
                return Ok(None);
            };
            let providers = d.list_providers()?;
            let provider = providers
                .into_iter()
                .find(|p| p.id == model.provider_id && p.enabled);
            Ok(provider.map(|p| (p, model)))
        })
        .await
        .ok()
        .flatten()
    }

    /// 导入文档：提取文本 → 单趟上下文切块 → 保留原始上传字节落库；
    /// 若知识库配置了嵌入模型但模型缺失/远端失败/维度条数不匹配，如实落盘 `FAILED` + `fail_reason`。
    pub async fn import_document(
        &self,
        kb_id: &str,
        file_name: &str,
        mime: &str,
        bytes: Vec<u8>,
    ) -> Result<KnowledgeDocument, KnowledgeImportError> {
        let kb_key = kb_id.to_string();
        let kb = self
            .store
            .run_blocking(move |k| k.get_base(&kb_key))
            .await
            .map_err(|e| KnowledgeImportError::Internal(e.to_string()))?
            .ok_or_else(|| {
                KnowledgeImportError::NotFound(format!("KnowledgeBase '{kb_id}' not found"))
            })?;

        let text = parse_document_text(file_name, mime, &bytes)
            .map_err(KnowledgeImportError::InvalidInput)?;
        let char_count = text.chars().count() as i32;
        let chunks = chunk_document(file_name, &text);

        let mut vectors: Option<Vec<Vec<f32>>> = None;
        let mut model_tag: Option<String> = None;
        let mut status = KnowledgeDocumentStatus::Ready;
        let mut fail_reason = String::new();

        if !kb.embedding_model_id.trim().is_empty() && !chunks.is_empty() {
            match self.resolve_model(&kb.embedding_model_id).await {
                Some((provider, model)) => {
                    match self
                        .llm
                        .embed_texts_with_type(
                            &provider,
                            &model.wire_id,
                            &chunks,
                            kb.dimensions,
                            Some(EmbeddingInputType::Passage),
                        )
                        .await
                    {
                        Ok(vecs) if vecs.len() == chunks.len() => {
                            vectors = Some(vecs);
                            model_tag = Some(kb.embedding_model_id.clone());
                        }
                        Ok(vecs) => {
                            let msg = format!(
                                "远端嵌入返回条数不匹配（期望 {}，实际 {}）",
                                chunks.len(),
                                vecs.len()
                            );
                            tracing::warn!(expected = chunks.len(), got = vecs.len(), "{msg}");
                            status = KnowledgeDocumentStatus::Failed;
                            fail_reason = msg;
                        }
                        Err(e) => {
                            let msg = format!("远端向量嵌入失败：{e}");
                            tracing::warn!(error = %e, "远端向量嵌入失败，文档已标记 FAILED");
                            status = KnowledgeDocumentStatus::Failed;
                            fail_reason = msg;
                        }
                    }
                }
                None => {
                    let msg = format!(
                        "未找到已启用的嵌入模型「{}」，请检查提供商与模型配置",
                        kb.embedding_model_id
                    );
                    tracing::warn!("{msg}");
                    status = KnowledgeDocumentStatus::Failed;
                    fail_reason = msg;
                }
            }
        }

        let kb_owned = kb_id.to_string();
        let name_owned = file_name.to_string();
        let mime_owned = mime.to_string();
        let byte_len = bytes.len() as i64;
        let chunk_len = chunks.len() as i64;
        let flow_guard = self.flow.begin(
            flow_modules::KNOWLEDGE,
            flow_modules::STORAGE,
            format!("导入知识文档 · {file_name}"),
            None,
            None,
            Some("ingest"),
        );
        let status_for_flow = status;
        let fail_for_flow = fail_reason.clone();
        let res = self
            .store
            .run_blocking(move |k| {
                k.import_document_prepared(
                    &kb_owned,
                    &name_owned,
                    &mime_owned,
                    &bytes,
                    char_count,
                    &chunks,
                    model_tag.as_deref(),
                    vectors.as_deref(),
                    status,
                    &fail_reason,
                )
            })
            .await
            .map_err(|e| KnowledgeImportError::Internal(e.to_string()));
        match &res {
            Ok(_) if status_for_flow == KnowledgeDocumentStatus::Ready => {
                flow_guard.finish_ok(Some("文档索引已落库"), Some(byte_len), Some(chunk_len));
            }
            Ok(_) => {
                flow_guard.finish_err(Some("文档已入库但向量化失败"), &fail_for_flow);
            }
            Err(e) => flow_guard.finish_err(Some("文档索引失败"), &e.to_string()),
        }
        res
    }

    /// 重建整库索引：刷新 FTS5 并对所有切块异步补算/刷新向量。
    pub async fn rebuild_base(&self, kb_id: &str) -> Result<usize, String> {
        let kb_key = kb_id.to_string();
        let rebuilt = self
            .store
            .run_blocking(move |k| k.rebuild_base(&kb_key))
            .await
            .map_err(|e| e.to_string())?;

        let kb_key2 = kb_id.to_string();
        let kb_opt = self
            .store
            .run_blocking(move |k| k.get_base(&kb_key2))
            .await
            .map_err(|e| e.to_string())?;
        let Some(kb) = kb_opt else {
            return Ok(rebuilt);
        };
        if kb.embedding_model_id.trim().is_empty() {
            return Ok(rebuilt);
        }
        let kb_key3 = kb_id.to_string();
        let chunks = self
            .store
            .run_blocking(move |k| k.list_chunks_for_kb(&kb_key3))
            .await
            .map_err(|e| e.to_string())?;
        if let Err(e) = self
            .embed_and_update_chunks(&kb.embedding_model_id, kb.dimensions, chunks)
            .await
        {
            tracing::warn!(kb_id = %kb_id, error = %e, "整库向量重建部分失败");
        }
        Ok(rebuilt)
    }

    /// 重试单个文档索引与向量化：先置 `INDEXING`，嵌入成功才置 `READY`，失败如实回写 `FAILED` + `fail_reason`。
    pub async fn retry_document(&self, doc_id: &str) -> Result<(), String> {
        let doc_key = doc_id.to_string();
        let info = self
            .store
            .run_blocking(move |k| k.list_chunks_for_doc(&doc_key))
            .await
            .map_err(|e| e.to_string())?;
        let Some((kb_id, chunks)) = info else {
            return Ok(());
        };
        let doc_idx = doc_id.to_string();
        let _ = self
            .store
            .run_blocking(move |k| {
                k.set_document_status(&doc_idx, KnowledgeDocumentStatus::Indexing, "")
            })
            .await;

        let kb_for_fts = kb_id.clone();
        self.store
            .run_blocking(move |k| k.rebuild_base(&kb_for_fts))
            .await
            .map_err(|e| e.to_string())?;

        let kb_key = kb_id.clone();
        let kb_opt = self
            .store
            .run_blocking(move |k| k.get_base(&kb_key))
            .await
            .map_err(|e| e.to_string())?;

        let embed_outcome = match kb_opt {
            Some(kb) if !kb.embedding_model_id.trim().is_empty() && !chunks.is_empty() => {
                self.embed_and_update_chunks(&kb.embedding_model_id, kb.dimensions, chunks)
                    .await
            }
            _ => Ok(()),
        };

        let doc_done = doc_id.to_string();
        match embed_outcome {
            Ok(()) => {
                self.store
                    .run_blocking(move |k| {
                        k.set_document_status(&doc_done, KnowledgeDocumentStatus::Ready, "")
                    })
                    .await
                    .map_err(|e| e.to_string())?;
                Ok(())
            }
            Err(reason) => {
                let r_clone = reason.clone();
                let _ = self
                    .store
                    .run_blocking(move |k| {
                        k.set_document_status(&doc_done, KnowledgeDocumentStatus::Failed, &r_clone)
                    })
                    .await;
                Err(reason)
            }
        }
    }

    /// 完整混合检索：远端 query 嵌入 → 本地 FTS5 + 余弦 RRF 召回 → 可选 `/rerank` 精排（任何远端异常静默降级）。
    pub async fn search_base(
        &self,
        kb_id: &str,
        query: &str,
    ) -> Result<KnowledgeSearchResult, String> {
        let kb_key = kb_id.to_string();
        let Some(kb) = self
            .store
            .run_blocking(move |k| k.get_base(&kb_key))
            .await
            .map_err(|e| e.to_string())?
        else {
            return Ok(KnowledgeSearchResult::default());
        };

        let mut query_vec: Option<Vec<f32>> = None;
        if !kb.embedding_model_id.trim().is_empty() && !query.trim().is_empty() {
            if let Some((provider, model)) = self.resolve_model(&kb.embedding_model_id).await {
                match self
                    .llm
                    .embed_texts_with_type(
                        &provider,
                        &model.wire_id,
                        &[query.to_string()],
                        kb.dimensions,
                        Some(EmbeddingInputType::Query),
                    )
                    .await
                {
                    Ok(mut vecs) if !vecs.is_empty() => {
                        query_vec = Some(vecs.remove(0));
                    }
                    Err(e) => {
                        tracing::warn!(error = %e, "查询向量嵌入失败，降级本地 FTS5 检索");
                    }
                    _ => {}
                }
            }
        }

        let has_rerank = !kb.rerank_model_id.trim().is_empty();
        let top_k = kb.top_k.max(1) as usize;
        let recall_limit = if has_rerank {
            (top_k * 3).max(12)
        } else {
            top_k
        };

        let kb_owned = kb_id.to_string();
        let q_owned = query.to_string();
        let search_flow = self.flow.begin_meta(
            flow_modules::KNOWLEDGE,
            flow_modules::PROMPT,
            "知识库混合检索",
            FlowMeta {
                from_port: Some(flow_ports::KNOWLEDGE_SEARCH),
                to_port: Some(flow_ports::BUS_KNOWLEDGE),
                sub_target: Some("context.knowledge"),
                ..FlowMeta::default()
            },
        );
        let mut result = match self
            .store
            .run_blocking(move |k| {
                k.search_with_limit(
                    &kb_owned,
                    &q_owned,
                    query_vec.as_deref(),
                    Some(recall_limit),
                )
            })
            .await
            .map_err(|e| e.to_string())
        {
            Ok(r) => {
                search_flow.finish_ok(
                    Some("知识库检索完成"),
                    None,
                    Some(r.hits.len() as i64),
                );
                r
            }
            Err(e) => {
                search_flow.finish_err(Some("知识库检索失败"), &e);
                return Err(e);
            }
        };

        if has_rerank && result.hits.len() > 1 {
            if let Some((provider, model)) = self.resolve_model(&kb.rerank_model_id).await {
                let docs: Vec<String> = result.hits.iter().map(|h| h.text.clone()).collect();
                match self
                    .llm
                    .rerank_documents(&provider, &model.wire_id, query, &docs, top_k)
                    .await
                {
                    Ok(ranked) if !ranked.is_empty() => {
                        let old_hits = result.hits;
                        let mut reordered = Vec::with_capacity(ranked.len());
                        for item in ranked {
                            if let Some(hit) = old_hits.get(item.index) {
                                let mut updated = hit.clone();
                                updated.score = item.relevance_score;
                                reordered.push(updated);
                            }
                        }
                        if !reordered.is_empty() {
                            reordered.truncate(top_k);
                            result.best_score = Some(reordered[0].score);
                            result.hits = reordered;
                        } else {
                            let mut fallback = old_hits;
                            fallback.truncate(top_k);
                            result.hits = fallback;
                        }
                    }
                    Err(e) => {
                        tracing::warn!(error = %e, "远端 Rerank 精排失败，保留 RRF 融合顺序");
                        result.hits.truncate(top_k);
                    }
                    _ => {
                        result.hits.truncate(top_k);
                    }
                }
            } else {
                result.hits.truncate(top_k);
            }
        } else {
            result.hits.truncate(top_k);
        }

        Ok(result)
    }

    async fn embed_and_update_chunks(
        &self,
        embedding_model_id: &str,
        dimensions: Option<i32>,
        chunks: Vec<(String, String)>,
    ) -> Result<(), String> {
        if chunks.is_empty() {
            return Ok(());
        }
        let Some((provider, model)) = self.resolve_model(embedding_model_id).await else {
            return Err(format!(
                "未找到已启用的嵌入模型「{embedding_model_id}」"
            ));
        };
        let texts: Vec<String> = chunks.iter().map(|(_, t)| t.clone()).collect();
        let vecs = self
            .llm
            .embed_texts_with_type(
                &provider,
                &model.wire_id,
                &texts,
                dimensions,
                Some(EmbeddingInputType::Passage),
            )
            .await
            .map_err(|e| format!("批量补算切块向量失败：{e}"))?;
        if vecs.len() != chunks.len() {
            return Err(format!(
                "远端嵌入返回条数不匹配（期望 {}，实际 {}）",
                chunks.len(),
                vecs.len()
            ));
        }
        let updates: Vec<(String, Vec<f32>)> = chunks
            .into_iter()
            .zip(vecs)
            .map(|((id, _), v)| (id, v))
            .collect();
        let mid = embedding_model_id.to_string();
        self.store
            .run_blocking(move |k| k.update_chunk_embeddings(&mid, &updates))
            .await
            .map_err(|e| format!("回写切块向量失败：{e}"))?;
        Ok(())
    }
}

#[async_trait]
impl KnowledgeSearcher for KnowledgePipeline {
    async fn search(&self, kb_id: &str, query: &str) -> Result<KnowledgeSearchResult, String> {
        self.search_base(kb_id, query).await
    }
}

pub fn extract_document_text(file_name: &str, mime: &str, bytes: &[u8]) -> Result<String, String> {
    parse_document_text(file_name, mime, bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn extracts_docx_xml_and_rejects_pdf_binary() {
        let mut cursor = std::io::Cursor::new(Vec::new());
        {
            let mut zw = zip::ZipWriter::new(&mut cursor);
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("word/document.xml", opts).unwrap();
            zw.write_all(
                br#"<?xml version="1.0"?><w:document><w:body><w:p><w:r><w:t>Hello &amp; Mio</w:t></w:r></w:p><w:p><w:r><w:t>Second line</w:t></w:r></w:p></w:body></w:document>"#,
            )
            .unwrap();
            zw.finish().unwrap();
        }
        let docx = cursor.into_inner();
        let text = extract_document_text("spec.docx", "application/octet-stream", &docx).unwrap();
        assert!(text.contains("Hello & Mio"));
        assert!(text.contains("Second line"));

        let pdf_err =
            extract_document_text("report.pdf", "application/pdf", b"%PDF-1.7\n...").unwrap_err();
        assert!(pdf_err.contains("暂不支持"));
    }
}
