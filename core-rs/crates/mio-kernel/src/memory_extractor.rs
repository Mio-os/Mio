//! 对话后自动记忆抽取调度器（`MemoryAutoExtractor`）：
//! 聊天回复落盘后在后台异步检查 `memoryAutoExtract` 配置与 `memory_progress` 游标，
//! 静默调用模型提炼用户长期事实并写回两层记忆库，绝不阻塞主聊天流。

use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{ChatStreamRequest, LlmClient, LlmRetryConfig, PromptMessage};
use mio_model::{
    flow_modules, invalidate_scopes, ChatMessagePart, ChatRole, MemoryCategory, MemoryScope,
    MemoryWriteResult, ModelInfo, Provider, ServerEvent,
};
use mio_session::FlowTelemetryHub;
use serde::Deserialize;
use std::collections::BTreeMap;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

#[derive(Clone)]
pub struct MemoryAutoExtractor {
    db: MioDb,
    llm: LlmClient,
    retry: LlmRetryConfig,
    memory: MemoryStore,
    events_tx: broadcast::Sender<ServerEvent>,
    flow: FlowTelemetryHub,
}

#[derive(Debug, Deserialize)]
struct ExtractionEnvelope {
    #[serde(default)]
    ops: Vec<MemoryExtractionOp>,
}

#[derive(Debug, Deserialize)]
struct MemoryExtractionOp {
    action: String,
    #[serde(default)]
    category: String,
    name: String,
    #[serde(default)]
    content: String,
    #[serde(default)]
    line: String,
    #[serde(default)]
    old_str: String,
    #[serde(default)]
    new_str: String,
    #[serde(default)]
    summary: String,
}

impl MemoryAutoExtractor {
    pub fn new(
        db: MioDb,
        llm: LlmClient,
        retry: LlmRetryConfig,
        memory: MemoryStore,
        events_tx: broadcast::Sender<ServerEvent>,
        flow: FlowTelemetryHub,
    ) -> Self {
        Self {
            db,
            llm,
            retry,
            memory,
            events_tx,
            flow,
        }
    }

    /// 异步触发单次记忆整理（立即 `tokio::spawn` 返回，绝不拖慢聊天完成态）。
    pub fn spawn_after_turn(
        &self,
        session_id: String,
        message_id: String,
        workspace_id: Option<String>,
        fallback_provider: Provider,
        fallback_model: ModelInfo,
    ) {
        let this = self.clone();
        tokio::spawn(async move {
            let flow_guard = this.flow.begin(
                flow_modules::MEMORY,
                flow_modules::STORAGE,
                "后台提炼长期记忆",
                Some(&session_id),
                None,
                Some("memory.extract"),
            );
            match this
                .run_once(
                    &session_id,
                    &message_id,
                    workspace_id.as_deref(),
                    fallback_provider,
                    fallback_model,
                )
                .await
            {
                Ok(()) => flow_guard.finish_ok(Some("记忆提炼完成"), None, None),
                Err(e) => {
                    flow_guard.finish_err(Some("记忆提炼跳过/失败"), &e);
                    tracing::warn!(session_id = %session_id, error = %e, "后台自动记忆整理跳过/失败");
                }
            }
        });
    }

    async fn run_once(
        &self,
        session_id: &str,
        message_id: &str,
        workspace_id: Option<&str>,
        fallback_provider: Provider,
        fallback_model: ModelInfo,
    ) -> Result<(), String> {
        // 1. 检查会话或全局配置是否开启 memoryAutoExtract
        let db = self.db.clone();
        let sid = session_id.to_string();
        let (enabled, extract_model_id, extract_preset_prompt, recent_transcript) = db
            .run_blocking(move |d| {
                let session = d.get_session(&sid)?;
                let global = d.get_global_config().ok();
                let enabled = read_bool_cfg(
                    session.as_ref().and_then(|s| s.config.as_ref()),
                    global.as_ref(),
                    "memoryAutoExtract",
                );
                let model_id = read_str_cfg(
                    session.as_ref().and_then(|s| s.config.as_ref()),
                    global.as_ref(),
                    "memoryExtractModelId",
                );
                let preset_prompt = read_str_cfg(
                    session.as_ref().and_then(|s| s.config.as_ref()),
                    global.as_ref(),
                    "memoryExtractPresetId",
                )
                // 内置 builtin_memory 预设面向带记忆工具的主循环，含工具调用指令；无工具纯 JSON 提炼器绝不拼接它以免指令冲突
                .filter(|pid| pid != mio_model::MEMORY_PRESET_ID)
                .and_then(|pid| d.get_preset(&pid).ok().flatten())
                .map(|preset| {
                    preset
                        .entries
                        .into_iter()
                        .filter(|p| p.enabled && !p.marker && !p.content.trim().is_empty())
                        .map(|p| p.content.trim().to_string())
                        .collect::<Vec<_>>()
                        .join("\n\n")
                })
                .filter(|s| !s.is_empty());
                if !enabled {
                    return Ok((false, model_id, preset_prompt, String::new()));
                }
                let timeline = d.get_timeline(&sid)?;
                let mut lines = Vec::new();
                for msg in timeline.messages.iter().rev().take(6).rev() {
                    let role = match msg.role {
                        ChatRole::User => "User",
                        ChatRole::Assistant => "Assistant",
                    };
                    let text: String = msg
                        .parts
                        .iter()
                        .filter_map(|p| match p {
                            ChatMessagePart::Text { content } => Some(content.as_str()),
                            _ => None,
                        })
                        .collect::<Vec<_>>()
                        .join("\n");
                    if !text.trim().is_empty() {
                        lines.push(format!("{role}: {}", text.trim()));
                    }
                }
                Ok((true, model_id, preset_prompt, lines.join("\n")))
            })
            .await
            .map_err(|e| e.to_string())?;

        if !enabled || recent_transcript.trim().is_empty() {
            return Ok(());
        }

        let scope = match workspace_id.filter(|s| !s.trim().is_empty()) {
            Some(wid) => MemoryScope::workspace(wid),
            None => MemoryScope::global(),
        };

        // 2. 游标幂等检查（防重复整理同一条消息）
        let scope_c = scope.clone();
        let msg_id_c = message_id.to_string();
        let already = self
            .memory
            .run_blocking(move |m| m.is_message_consolidated(&scope_c, &msg_id_c))
            .await
            .map_err(|e| e.to_string())?;
        if already {
            return Ok(());
        }

        // 3. 解析提取模型（未单配时沿用当前对话模型）
        let (provider, model) = if let Some(mid) = extract_model_id {
            let db2 = self.db.clone();
            db2.run_blocking(move |d| {
                let models = d.list_models(None)?;
                let Some(m) = models.into_iter().find(|m| m.id == mid || m.wire_id == mid) else {
                    return Ok(None);
                };
                let providers = d.list_providers()?;
                Ok(providers
                    .into_iter()
                    .find(|p| p.id == m.provider_id && p.enabled)
                    .map(|p| (p, m)))
            })
            .await
            .ok()
            .flatten()
            .unwrap_or((fallback_provider, fallback_model))
        } else {
            (fallback_provider, fallback_model)
        };

        // 4. 读取现有记忆摘要与已遗忘列表，发一次轻量纯 JSON 提取请求
        let scope_list = scope.clone();
        let (existing_summary, forgotten_lines) = self
            .memory
            .run_blocking(move |m| {
                let files = m.get_files(&scope_list)?;
                let lines: Vec<String> = files
                    .into_iter()
                    .map(|f| {
                        format!(
                            "- [{}] {}: {}",
                            f.category.as_db_str(),
                            f.name,
                            f.body.chars().take(120).collect::<String>()
                        )
                    })
                    .collect();
                let forgotten = m.list_forgotten_summaries(&scope_list, 30).unwrap_or_default();
                Ok((lines.join("\n"), forgotten))
            })
            .await
            .unwrap_or_default();

        let system_prompt = build_extractor_system_prompt(extract_preset_prompt.as_deref());
        let forgotten_block = if forgotten_lines.is_empty() {
            String::new()
        } else {
            format!(
                "\n\n用户已明确遗忘的内容（严禁重新写入或恢复）：\n- {}",
                forgotten_lines.join("\n- ")
            )
        };
        let user_prompt = format!(
            "现有记忆目录：\n{}{forgotten_block}\n\n最近对话：\n{}",
            if existing_summary.is_empty() {
                "（暂无）"
            } else {
                &existing_summary
            },
            recent_transcript
        );

        let req = ChatStreamRequest {
            messages: vec![
                PromptMessage::text("system", system_prompt),
                PromptMessage::text("user", user_prompt),
            ],
            model_id: model.wire_id.clone(),
            provider,
            max_tokens: Some(1024),
            tools: Vec::new(),
            temperature: Some(0.1),
            top_p: None,
            extra_body: None,
            extra_headers: BTreeMap::new(),
            video_input_format: None,
            native_web_search: None,
            disable_tool_calls: false,
        };

        let raw = self
            .llm
            .collect_text(&req, CancellationToken::new(), &self.retry)
            .await
            .map_err(|e| e.to_string())?;

        // 解析失败时严禁推进 memory_progress 游标，避免因单次模型格式失误永久漏提记忆
        let Some(env) = parse_extraction_json(&raw) else {
            return Err("后台记忆提炼返回非 JSON 格式，已跳过本次落盘且保留游标待后续重试".to_string());
        };
        let run_id = Uuid::new_v4().to_string();
        let mut changed = false;

        for op in env.ops {
            let name = op.name.trim().to_string();
            if name.is_empty() {
                continue;
            }
            let cat = if op.category.eq_ignore_ascii_case("PROFILE") {
                MemoryCategory::Profile
            } else {
                MemoryCategory::Comprehensive
            };
            let sc = scope.clone();
            let rid = run_id.clone();
            let sid_c = session_id.to_string();
            let mid_c = message_id.to_string();
            let act = op.action.to_ascii_lowercase();
            let applied = self
                .memory
                .run_blocking(move |m| {
                    let ok = match act.as_str() {
                        "write" if !op.content.trim().is_empty() => matches!(
                            m.write_file(&sc, cat, &name, &op.content, None),
                            Ok(MemoryWriteResult::Success { .. })
                        ),
                        "append" if !op.line.trim().is_empty() => matches!(
                            m.append_to_file(&sc, cat, &name, &op.line, None),
                            Ok(MemoryWriteResult::Success { .. })
                        ),
                        "replace" if !op.old_str.is_empty() => matches!(
                            m.replace_in_file(&sc, cat, &name, &op.old_str, &op.new_str, None),
                            Ok(MemoryWriteResult::Success { .. })
                        ),
                        "delete" => matches!(
                            m.delete_file(&sc, cat, &name, None),
                            Ok(MemoryWriteResult::Success { .. })
                        ),
                        _ => false,
                    };
                    if ok {
                        let _ = m.record_change(
                            &rid,
                            &sc,
                            cat,
                            &name,
                            &act,
                            &op.summary,
                            &sid_c,
                            &mid_c,
                        );
                    }
                    Ok(ok)
                })
                .await
                .unwrap_or(false);
            if applied {
                changed = true;
            }
        }

        // 5. 落盘进度游标并通知端上刷新记忆缓存
        let scope_done = scope.clone();
        let msg_done = message_id.to_string();
        let _ = self
            .memory
            .run_blocking(move |m| m.mark_message_consolidated(&scope_done, &msg_done))
            .await;

        if changed {
            let _ = self.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::MEMORY.to_string(),
                id: Some(scope.id),
                reply_id: None,
                message: None,
                versions: None,
            });
        }
        Ok(())
    }
}

fn read_bool_cfg(
    session: Option<&serde_json::Value>,
    global: Option<&serde_json::Value>,
    key: &str,
) -> bool {
    session
        .and_then(|c| c.get(key))
        .and_then(serde_json::Value::as_bool)
        .or_else(|| {
            global
                .and_then(|c| c.get(key))
                .and_then(serde_json::Value::as_bool)
        })
        .unwrap_or(false)
}

fn read_str_cfg(
    session: Option<&serde_json::Value>,
    global: Option<&serde_json::Value>,
    key: &str,
) -> Option<String> {
    session
        .and_then(|c| c.get(key))
        .and_then(serde_json::Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .or_else(|| {
            global
                .and_then(|c| c.get(key))
                .and_then(serde_json::Value::as_str)
                .filter(|s| !s.trim().is_empty())
        })
        .map(ToOwned::to_owned)
}

fn build_extractor_system_prompt(custom_guidance: Option<&str>) -> String {
    let base = "你是 Mio 后台长期记忆整理器。仅从最近对话中提取值得长期保留的用户偏好、项目约定或关键事实，严禁记录闲聊。只输出严格 JSON：{\"ops\":[{\"action\":\"write|append|replace|delete\",\"category\":\"PROFILE|COMPREHENSIVE\",\"name\":\"文件名\",\"content\":\"...\",\"line\":\"...\",\"old_str\":\"...\",\"new_str\":\"...\",\"summary\":\"简述\"}]}。若无值得记住的新信息，输出 {\"ops\":[]}。";
    match custom_guidance.map(str::trim).filter(|s| !s.is_empty()) {
        Some(extra) => format!("{base}\n\n补充筛选偏好（输出格式必须始终严格遵守上方 JSON 结构，禁止调用任何工具）：\n{extra}"),
        None => base.to_string(),
    }
}

fn parse_extraction_json(raw: &str) -> Option<ExtractionEnvelope> {
    let trimmed = raw.trim();
    if let Ok(env) = serde_json::from_str::<ExtractionEnvelope>(trimmed) {
        return Some(env);
    }
    let start = trimmed.find('{')?;
    let end = trimmed.rfind('}')?;
    if end <= start {
        return None;
    }
    serde_json::from_str::<ExtractionEnvelope>(&trimmed[start..=end]).ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_extraction_json_rejects_malformed_text_and_accepts_valid_envelope() {
        assert!(parse_extraction_json("Sorry, I cannot extract memory right now.").is_none());
        assert!(parse_extraction_json("{bad json").is_none());
        let ok = parse_extraction_json("```json\n{\"ops\":[{\"action\":\"write\",\"name\":\"prefs\",\"content\":\"dark\"}]}\n```")
            .expect("valid json envelope inside fence must parse");
        assert_eq!(ok.ops.len(), 1);
        assert_eq!(ok.ops[0].name, "prefs");
    }

    #[test]
    fn extractor_prompt_never_contradicts_json_only_contract() {
        let plain = build_extractor_system_prompt(None);
        assert!(plain.contains("只输出严格 JSON"));
        let custom = build_extractor_system_prompt(Some("优先记录架构约定"));
        assert!(custom.contains("禁止调用任何工具"));
        assert!(custom.contains("优先记录架构约定"));
    }
}
