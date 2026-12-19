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

        let file_name_owned = file_name.to_string();
        let mime_owned = mime.to_string();
        let (bytes, char_count, chunks) = tokio::task::spawn_blocking(move || {
            let text = parse_document_text(&file_name_owned, &mime_owned, &bytes)
                .map_err(KnowledgeImportError::InvalidInput)?;
            let char_count = text.chars().count() as i32;
            let chunks = chunk_document(&file_name_owned, &text);
            Ok::<_, KnowledgeImportError>((bytes, char_count, chunks))
        })
        .await
        .map_err(|e| KnowledgeImportError::Internal(format!("文档解析任务异常：{e}")))??;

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
                            if let Err(dim_err) =
                                validate_embedding_dimensions(&vecs, kb.dimensions)
                            {
                                tracing::warn!(error = %dim_err, "远端向量维度不匹配，文档已标记 FAILED");
                                status = KnowledgeDocumentStatus::Failed;
                                fail_reason = dim_err;
                            } else {
                                vectors = Some(vecs);
                                model_tag = Some(kb.embedding_model_id.clone());
                            }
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
        self.embed_and_update_chunks(&kb.embedding_model_id, kb.dimensions, chunks)
            .await
            .map_err(|e| {
                tracing::warn!(kb_id = %kb_id, error = %e, "整库向量重建失败");
                e
            })?;
        Ok(rebuilt)
    }

    /// 重试单个文档索引与向量化：先置 `INDEXING`，嵌入成功才置 `READY`；
    /// 任何中途报错、取消或 panic 均经 RAII 守卫回写 `FAILED` + `fail_reason`，绝不永久滞留 `INDEXING`。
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
        self.store
            .run_blocking(move |k| {
                k.set_document_status(&doc_idx, KnowledgeDocumentStatus::Indexing, "")
            })
            .await
            .map_err(|e| format!("标记文档 INDEXING 失败：{e}"))?;

        let mut indexing_guard = IndexingStatusGuard::new(self.store.clone(), doc_id.to_string());

        let doc_for_fts = doc_id.to_string();
        if let Err(err) = self
            .store
            .run_blocking(move |k| k.rebuild_document_fts(&doc_for_fts))
            .await
            .map_err(|e| e.to_string())
        {
            return self
                .fail_retry_document(doc_id, &mut indexing_guard, err)
                .await;
        }

        let kb_key = kb_id.clone();
        let kb_opt = match self
            .store
            .run_blocking(move |k| k.get_base(&kb_key))
            .await
            .map_err(|e| e.to_string())
        {
            Ok(v) => v,
            Err(err) => {
                return self
                    .fail_retry_document(doc_id, &mut indexing_guard, err)
                    .await;
            }
        };

        let embed_outcome = match kb_opt {
            Some(kb) if !kb.embedding_model_id.trim().is_empty() && !chunks.is_empty() => {
                self.embed_and_update_chunks(&kb.embedding_model_id, kb.dimensions, chunks)
                    .await
            }
            _ => Ok(()),
        };

        let doc_done = doc_id.to_string();
        match embed_outcome {
            Ok(()) => match self
                .store
                .run_blocking(move |k| {
                    k.set_document_status(&doc_done, KnowledgeDocumentStatus::Ready, "")
                })
                .await
                .map_err(|e| e.to_string())
            {
                Ok(()) => {
                    indexing_guard.disarm();
                    Ok(())
                }
                Err(err) => {
                    self.fail_retry_document(doc_id, &mut indexing_guard, err)
                        .await
                }
            },
            Err(reason) => {
                self.fail_retry_document(doc_id, &mut indexing_guard, reason)
                    .await
            }
        }
    }

    async fn fail_retry_document(
        &self,
        doc_id: &str,
        guard: &mut IndexingStatusGuard,
        reason: String,
    ) -> Result<(), String> {
        let doc_done = doc_id.to_string();
        let r_clone = reason.clone();
        if let Err(err) = self
            .store
            .run_blocking(move |k| {
                k.set_document_status(&doc_done, KnowledgeDocumentStatus::Failed, &r_clone)
            })
            .await
        {
            tracing::warn!(doc_id = %doc_id, error = %err, "回写重试文档 FAILED 状态失败");
        }
        guard.disarm();
        Err(reason)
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
                        if let Err(dim_err) = validate_embedding_dimensions(&vecs, kb.dimensions) {
                            tracing::warn!(error = %dim_err, "查询向量维度不匹配，降级本地 FTS5 检索");
                        } else {
                            query_vec = Some(vecs.remove(0));
                        }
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
        validate_embedding_dimensions(&vecs, dimensions)?;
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

/// RAII 索引状态守卫：`retry_document` 若在置 `INDEXING` 后因 Future 取消或 panic 提前退场，自动回写 `FAILED`。
struct IndexingStatusGuard {
    store: KnowledgeStore,
    doc_id: String,
    armed: bool,
}

impl IndexingStatusGuard {
    fn new(store: KnowledgeStore, doc_id: String) -> Self {
        Self {
            store,
            doc_id,
            armed: true,
        }
    }

    fn disarm(&mut self) {
        self.armed = false;
    }
}

impl Drop for IndexingStatusGuard {
    fn drop(&mut self) {
        if !self.armed {
            return;
        }
        self.armed = false;
        let reason = if std::thread::panicking() {
            "重试文档索引异常崩溃（panic）"
        } else {
            "重试文档索引被取消或中断"
        };
        let store = self.store.clone();
        let doc_id = std::mem::take(&mut self.doc_id);
        let mark_failed = move || {
            if let Err(err) = store.set_document_status_if_current(
                &doc_id,
                KnowledgeDocumentStatus::Indexing,
                KnowledgeDocumentStatus::Failed,
                reason,
            ) {
                tracing::warn!(doc_id = %doc_id, error = %err, "RAII 回写文档 FAILED 状态失败");
            }
        };
        if let Ok(handle) = tokio::runtime::Handle::try_current() {
            drop(handle.spawn_blocking(mark_failed));
        } else {
            mark_failed();
        }
    }
}

/// 校验远端返回的所有嵌入向量非空，且在知识库显式声明 `kb.dimensions` 时维度严格一致。
fn validate_embedding_dimensions(
    vecs: &[Vec<f32>],
    expected_dimensions: Option<i32>,
) -> Result<(), String> {
    let expected = expected_dimensions.filter(|&d| d > 0).map(|d| d as usize);
    for (idx, v) in vecs.iter().enumerate() {
        if v.is_empty() {
            return Err(format!("远端嵌入第 {} 条向量为空", idx + 1));
        }
        if let Some(exp) = expected {
            if v.len() != exp {
                return Err(format!(
                    "远端嵌入向量维度不匹配（第 {} 条：期望 {exp}，实际 {}）",
                    idx + 1,
                    v.len()
                ));
            }
        }
    }
    Ok(())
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

    #[test]
    fn validate_embedding_dimensions_accepts_matching_and_rejects_mismatch_or_empty() {
        assert!(validate_embedding_dimensions(&[vec![0.1, 0.2, 0.3]], Some(3)).is_ok());
        assert!(validate_embedding_dimensions(&[vec![0.1, 0.2]], None).is_ok());
        let mismatch = validate_embedding_dimensions(&[vec![0.1, 0.2]], Some(4))
            .expect_err("dimension mismatch must fail");
        assert!(mismatch.contains("维度不匹配"), "got: {mismatch}");
        let empty = validate_embedding_dimensions(&[vec![]], None)
            .expect_err("empty embedding vector must fail");
        assert!(empty.contains("为空"), "got: {empty}");
    }

    #[tokio::test]
    async fn rebuild_base_propagates_embedding_error_and_retry_guard_marks_failed_on_drop_or_mismatch() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let dir = std::env::temp_dir().join(format!("mio-kbops-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let store = KnowledgeStore::open(dir.join("knowledge.db")).unwrap();
        let flow = FlowTelemetryHub::default();

        // Mock /embeddings 返回错误维度（2 维而非知识库声明的 4 维）
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let srv = tokio::spawn(async move {
            while let Ok((mut sock, _)) = listener.accept().await {
                let mut buf = [0u8; 4096];
                let _ = sock.read(&mut buf).await;
                let body = r#"{"data":[{"index":0,"embedding":[0.1,0.2]}]}"#;
                let resp = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = sock.write_all(resp.as_bytes()).await;
            }
        });

        db.upsert_provider(&Provider {
            id: "p-emb".into(),
            name: "EmbMock".into(),
            provider_type: mio_model::ProviderType::OpenAI,
            base_url: format!("http://{addr}/v1"),
            api_key: "sk-emb".into(),
            path: String::new(),
            enabled: true,
            kind: mio_model::ProviderKind::Model,
            thinking_passback: false,
            protocol_config: String::new(),
        })
        .unwrap();
        db.upsert_model(&ModelInfo {
            id: "m-emb".into(),
            wire_id: "text-embedding-3-small".into(),
            name: "Emb".into(),
            provider_id: "p-emb".into(),
            provider_name: "EmbMock".into(),
            model_type: mio_model::ModelType::Embedding,
            input_modalities: Default::default(),
            output_modalities: Default::default(),
            context_tokens: 8192,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: None,
        })
        .unwrap();

        let kb = mio_model::KnowledgeBase {
            id: "kb-dim".into(),
            name: "Dim KB".into(),
            embedding_model_id: "m-emb".into(),
            rerank_model_id: String::new(),
            dimensions: Some(4),
            top_k: 5,
            threshold: 0.5,
            created_at: 1,
        };
        store.upsert_base(&kb).unwrap();
        let pipeline = KnowledgePipeline::new(db, LlmClient::default(), store.clone(), flow);

        // 1. import_document 维度不匹配必须落盘 FAILED（而非 READY）
        let doc = pipeline
            .import_document("kb-dim", "a.txt", "text/plain", b"hello knowledge world".to_vec())
            .await
            .unwrap();
        assert_eq!(doc.status, KnowledgeDocumentStatus::Failed);
        assert!(doc.fail_reason.contains("维度不匹配"));

        // 2. rebuild_base 嵌入失败必须返回 Err（严禁假返回 Ok）
        let rebuild_err = pipeline
            .rebuild_base("kb-dim")
            .await
            .expect_err("rebuild_base must return Err when embedding fails");
        assert!(rebuild_err.contains("维度不匹配"), "got: {rebuild_err}");

        // 3. IndexingStatusGuard 模拟 retry_document 被取消/Drop 时必须通过 spawn_blocking 从 INDEXING 恢复为 FAILED
        store
            .set_document_status(&doc.id, KnowledgeDocumentStatus::Indexing, "")
            .unwrap();
        {
            let _guard = IndexingStatusGuard::new(store.clone(), doc.id.clone());
        }
        let deadline = tokio::time::Instant::now() + std::time::Duration::from_secs(3);
        let after = loop {
            let docs = store
                .run_blocking(|k| k.list_documents("kb-dim"))
                .await
                .unwrap();
            let current = docs.into_iter().find(|d| d.id == doc.id).unwrap();
            if current.status == KnowledgeDocumentStatus::Failed
                || tokio::time::Instant::now() >= deadline
            {
                break current;
            }
            tokio::time::sleep(std::time::Duration::from_millis(10)).await;
        };
        assert_eq!(
            after.status,
            KnowledgeDocumentStatus::Failed,
            "dropped IndexingStatusGuard must recover document from INDEXING to FAILED"
        );
        assert!(
            after.fail_reason.contains("取消或中断"),
            "got fail_reason: {}",
            after.fail_reason
        );

        srv.abort();
        drop(pipeline);
        drop(store);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn indexing_status_guard_sync_fallback_marks_failed_and_disarm_preserves_ready() {
        let store = KnowledgeStore::open_in_memory().unwrap();
        let kb = mio_model::KnowledgeBase {
            id: "kb-sync-guard".into(),
            name: "Sync Guard KB".into(),
            embedding_model_id: String::new(),
            rerank_model_id: String::new(),
            dimensions: None,
            top_k: 5,
            threshold: 0.5,
            created_at: 1,
        };
        store.upsert_base(&kb).unwrap();
        let doc = store
            .import_document_with_embeddings(
                "kb-sync-guard",
                "note.txt",
                "text/plain",
                b"hello sync fallback",
                None,
            )
            .unwrap();

        // 正例：无 Tokio 运行时上下文时，未 disarm 的守卫 Drop 同步回写 FAILED
        store
            .set_document_status(&doc.id, KnowledgeDocumentStatus::Indexing, "")
            .unwrap();
        {
            let _guard = IndexingStatusGuard::new(store.clone(), doc.id.clone());
        }
        let docs = store.list_documents("kb-sync-guard").unwrap();
        let after_drop = docs.iter().find(|d| d.id == doc.id).unwrap();
        assert_eq!(after_drop.status, KnowledgeDocumentStatus::Failed);
        assert!(after_drop.fail_reason.contains("取消或中断"));

        // 反例：成功路径 disarm 后，Drop 绝不覆盖 READY 状态
        store
            .set_document_status(&doc.id, KnowledgeDocumentStatus::Ready, "")
            .unwrap();
        {
            let mut guard = IndexingStatusGuard::new(store.clone(), doc.id.clone());
            guard.disarm();
        }
        let docs2 = store.list_documents("kb-sync-guard").unwrap();
        let after_disarm = docs2.iter().find(|d| d.id == doc.id).unwrap();
        assert_eq!(after_disarm.status, KnowledgeDocumentStatus::Ready);

        // 反例 2：即使守卫仍处于 armed 状态被 Drop（如过期并发任务延迟退场），若文档已转为 READY 则绝不覆写
        assert!(!store
            .set_document_status_if_current(
                &doc.id,
                KnowledgeDocumentStatus::Indexing,
                KnowledgeDocumentStatus::Failed,
                "should-not-apply",
            )
            .unwrap());
        {
            let _stale_armed_guard = IndexingStatusGuard::new(store.clone(), doc.id.clone());
        }
        let docs3 = store.list_documents("kb-sync-guard").unwrap();
        let after_stale = docs3.iter().find(|d| d.id == doc.id).unwrap();
        assert_eq!(after_stale.status, KnowledgeDocumentStatus::Ready);
        assert!(after_stale.fail_reason.is_empty());
    }
}
