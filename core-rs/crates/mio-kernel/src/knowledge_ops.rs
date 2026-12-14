//! 知识库异步协调器：自动串联远端 `/embeddings` 批量向量化、混合 RRF 检索与 `/rerank` 精排（失败静默降级至本地 FTS5）。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_knowledge::{chunk_text, KnowledgeSearcher, KnowledgeStore};
use mio_llm::{EmbeddingInputType, LlmClient};
use mio_model::{
    flow_modules, flow_ports, KnowledgeDocument, KnowledgeSearchResult, ModelInfo, Provider,
};
use mio_session::{FlowMeta, FlowTelemetryHub};

const DEFAULT_CHUNK_CHARS: usize = 600;
const DEFAULT_CHUNK_OVERLAP: usize = 80;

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

    /// 导入文档：若知识库配置了嵌入模型，异步批量计算向量后原子落盘；远端失败自动降级纯 FTS5。
    pub async fn import_document(
        &self,
        kb_id: &str,
        file_name: &str,
        mime: &str,
        bytes: Vec<u8>,
    ) -> Result<KnowledgeDocument, String> {
        let kb_key = kb_id.to_string();
        let kb = self
            .store
            .run_blocking(move |k| k.get_base(&kb_key))
            .await
            .map_err(|e| e.to_string())?
            .ok_or_else(|| format!("KnowledgeBase '{kb_id}' not found"))?;

        let text = extract_document_text(file_name, mime, &bytes)?;
        let chunks = chunk_text(&text, DEFAULT_CHUNK_CHARS, DEFAULT_CHUNK_OVERLAP);

        let mut vectors: Option<Vec<Vec<f32>>> = None;
        let mut model_tag: Option<String> = None;
        if !kb.embedding_model_id.trim().is_empty() && !chunks.is_empty() {
            if let Some((provider, model)) = self.resolve_model(&kb.embedding_model_id).await {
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
                        tracing::warn!(
                            expected = chunks.len(),
                            got = vecs.len(),
                            "远端嵌入返回条数不匹配，降级为纯 FTS5 索引"
                        );
                    }
                    Err(e) => {
                        tracing::warn!(error = %e, "远端向量嵌入失败，自动降级为纯 FTS5 索引");
                    }
                }
            }
        }

        let kb_owned = kb_id.to_string();
        let name_owned = file_name.to_string();
        let mime_owned = mime.to_string();
        let text_bytes = text.into_bytes();
        let byte_len = text_bytes.len() as i64;
        let flow_guard = self.flow.begin(
            flow_modules::KNOWLEDGE,
            flow_modules::STORAGE,
            format!("导入知识文档 · {file_name}"),
            None,
            None,
            Some("ingest"),
        );
        let res = self
            .store
            .run_blocking(move |k| {
                k.import_document_with_precomputed_vectors(
                    &kb_owned,
                    &name_owned,
                    &mime_owned,
                    &text_bytes,
                    model_tag.as_deref(),
                    vectors.as_deref(),
                )
            })
            .await
            .map_err(|e| e.to_string());
        match &res {
            Ok(_) => flow_guard.finish_ok(Some("文档索引已落库"), Some(byte_len), Some(chunks.len() as i64)),
            Err(e) => flow_guard.finish_err(Some("文档索引失败"), e),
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
            .await;
        Ok(rebuilt)
    }

    /// 重试单个文档索引与向量化。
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
        let doc_key2 = doc_id.to_string();
        self.store
            .run_blocking(move |k| k.retry_document(&doc_key2))
            .await
            .map_err(|e| e.to_string())?;

        let kb_key = kb_id.clone();
        if let Ok(Some(kb)) = self
            .store
            .run_blocking(move |k| k.get_base(&kb_key))
            .await
        {
            if !kb.embedding_model_id.trim().is_empty() {
                self.embed_and_update_chunks(&kb.embedding_model_id, kb.dimensions, chunks)
                    .await;
            }
        }
        Ok(())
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
    ) {
        if chunks.is_empty() {
            return;
        }
        let Some((provider, model)) = self.resolve_model(embedding_model_id).await else {
            return;
        };
        let texts: Vec<String> = chunks.iter().map(|(_, t)| t.clone()).collect();
        match self
            .llm
            .embed_texts_with_type(
                &provider,
                &model.wire_id,
                &texts,
                dimensions,
                Some(EmbeddingInputType::Passage),
            )
            .await
        {
            Ok(vecs) if vecs.len() == chunks.len() => {
                let updates: Vec<(String, Vec<f32>)> = chunks
                    .into_iter()
                    .zip(vecs)
                    .map(|((id, _), v)| (id, v))
                    .collect();
                let mid = embedding_model_id.to_string();
                if let Err(e) = self
                    .store
                    .run_blocking(move |k| k.update_chunk_embeddings(&mid, &updates))
                    .await
                {
                    tracing::warn!(error = %e, "回写切块向量失败");
                }
            }
            Err(e) => {
                tracing::warn!(error = %e, "批量补算切块向量失败，保留现有索引");
            }
            _ => {}
        }
    }
}

#[async_trait]
impl KnowledgeSearcher for KnowledgePipeline {
    async fn search(&self, kb_id: &str, query: &str) -> Result<KnowledgeSearchResult, String> {
        self.search_base(kb_id, query).await
    }
}

/// 文档正文提取器：真实解析 `.docx`（解压 `word/document.xml` 提取 `<w:t>` 文本与段落换行）、
/// `.html`（转纯文本）及 UTF-8 文本；拒绝 `.pdf`/`.xlsx`/`.pptx`/未知二进制防止乱码入库标记 READY。
pub fn extract_document_text(file_name: &str, mime: &str, bytes: &[u8]) -> Result<String, String> {
    let lower_name = file_name.trim().to_ascii_lowercase();
    let lower_mime = mime.trim().to_ascii_lowercase();
    let is_docx = lower_name.ends_with(".docx")
        || lower_mime.contains("wordprocessingml.document");
    if is_docx {
        return extract_docx_text(file_name, bytes);
    }

    let unsupported_ext = [".pdf", ".xlsx", ".xls", ".pptx", ".ppt", ".doc", ".zip", ".png", ".jpg", ".jpeg", ".webp", ".mp4"]
        .iter()
        .any(|ext| lower_name.ends_with(ext));
    let is_pdf_magic = bytes.starts_with(b"%PDF-");
    let is_zip_magic = bytes.starts_with(b"PK\x03\x04");
    if unsupported_ext || is_pdf_magic || is_zip_magic {
        return Err(format!(
            "暂不支持直接解析二进制文档「{file_name}」；当前原生支持 .txt / .md / .docx / .html / .json / .csv / 代码文本，请转换后再导入。"
        ));
    }

    let sample = &bytes[..bytes.len().min(8192)];
    if sample.contains(&0u8) {
        return Err(format!(
            "检测到二进制文件「{file_name}」（包含 NUL 字节），无法作为纯文本建立知识库索引。"
        ));
    }
    let raw_text = std::str::from_utf8(bytes)
        .map(ToOwned::to_owned)
        .map_err(|_| {
            format!("文档「{file_name}」不是有效的 UTF-8 文本，请转为 UTF-8 纯文本或 .docx 后再导入。")
        })?;
    let trimmed = if lower_name.ends_with(".html") || lower_name.ends_with(".htm") || lower_mime.contains("text/html") {
        mio_tools::html_to_plain_text(&raw_text)
    } else {
        raw_text
    };
    if trimmed.trim().is_empty() {
        return Err(format!("文档「{file_name}」未提取到有效文本内容。"));
    }
    Ok(trimmed)
}

fn extract_docx_text(file_name: &str, bytes: &[u8]) -> Result<String, String> {
    use std::io::Read;
    let cursor = std::io::Cursor::new(bytes);
    let mut archive = zip::ZipArchive::new(cursor)
        .map_err(|e| format!("DOCX 文件「{file_name}」损坏或非标准压缩包：{e}"))?;
    let mut doc_xml = String::new();
    archive
        .by_name("word/document.xml")
        .map_err(|_| format!("DOCX 文件「{file_name}」缺少 word/document.xml 正文节。"))?
        .read_to_string(&mut doc_xml)
        .map_err(|e| format!("读取 DOCX 正文 XML 失败：{e}"))?;

    let mut out = String::new();
    let mut rest = doc_xml.as_str();
    while let Some(lt) = rest.find('<') {
        let after_lt = &rest[lt + 1..];
        let Some(gt) = after_lt.find('>') else {
            break;
        };
        let tag = &after_lt[..gt];
        rest = &after_lt[gt + 1..];
        let tag_name = tag.split_whitespace().next().unwrap_or("");
        if tag_name == "/w:p" || tag_name == "w:br" || tag_name == "w:br/" {
            if !out.ends_with('\n') && !out.is_empty() {
                out.push('\n');
            }
        } else if tag_name == "w:tab" || tag_name == "w:tab/" {
            out.push('\t');
        } else if tag_name == "w:t" && !tag.ends_with('/') {
            if let Some(close) = rest.find("</w:t>") {
                out.push_str(&decode_xml_entities(&rest[..close]));
                rest = &rest[close + 6..];
            }
        }
    }
    let cleaned = out.trim().to_string();
    if cleaned.is_empty() {
        return Err(format!("DOCX 文件「{file_name}」中未提取到可见正文文字。"));
    }
    Ok(cleaned)
}

fn decode_xml_entities(raw: &str) -> String {
    raw.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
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

        let pdf_err = extract_document_text("report.pdf", "application/pdf", b"%PDF-1.7\n...")
            .unwrap_err();
        assert!(pdf_err.contains("暂不支持"));
    }
}
