//! 对话后自动记忆抽取调度器（`MemoryAutoExtractor`）：
//! 仅对主会话（`SessionType::Main`）的用户回合（`user`）触发；
//! 按会话串行合并并发触发，基于 `EXTRACT_CURSOR` 增量窗口、遗忘消息剔除与 `if_version` 乐观锁 CAS 写回两层记忆库。

use mio_db::MioDb;
use mio_knowledge::MemoryStore;
use mio_llm::{ChatStreamRequest, LlmClient, LlmRetryConfig, PromptMessage};
use mio_model::{
    flow_modules, invalidate_scopes, message_source, ChatMessage, ChatMessagePart, ChatRole,
    MemoryCategory, MemoryScope, MemoryWriteResult, ModelInfo, Provider, ServerEvent, SessionType,
};
use mio_session::FlowTelemetryHub;
use serde::Deserialize;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::{Arc, Mutex};
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 增量窗口内有效用户文字少于该阈值则跳过 LLM 提炼，仅推进游标（对齐 JVM `MemoryExtractionTurnHook` 4 字阈值，兼容简洁中文偏好陈述）。
const MIN_USER_CHARS_FOR_EXTRACT: usize = 4;
/// 传给后台提炼器的现有记忆全文预算上限（24 KiB）。
const MAX_EXISTING_MEMORY_PROMPT_BYTES: usize = 24 * 1024;
/// 首次提炼（无历史游标）最多回看最近消息条数。
const INITIAL_WINDOW_MESSAGES: usize = 10;

#[derive(Clone)]
struct PendingExtract {
    message_id: String,
    user_source: String,
    workspace_id: Option<String>,
    fallback_provider: Provider,
    fallback_model: ModelInfo,
}

#[derive(Default)]
struct ExtractorState {
    active_sessions: HashSet<String>,
    pending: HashMap<String, PendingExtract>,
}

#[derive(Clone)]
pub struct MemoryAutoExtractor {
    db: MioDb,
    llm: LlmClient,
    retry: LlmRetryConfig,
    memory: MemoryStore,
    events_tx: broadcast::Sender<ServerEvent>,
    flow: FlowTelemetryHub,
    state: Arc<Mutex<ExtractorState>>,
}

/// RAII 作用域守卫：保证任意提前返回或 panic 必释放会话提炼锁；正常排空队列时经 `.disarm()` 原子交权。
struct SessionExtractGuard {
    state: Arc<Mutex<ExtractorState>>,
    session_id: String,
    armed: bool,
}

impl SessionExtractGuard {
    fn disarm(&mut self) {
        self.armed = false;
    }
}

impl Drop for SessionExtractGuard {
    fn drop(&mut self) {
        if !self.armed {
            return;
        }
        if let Ok(mut g) = self.state.lock() {
            g.active_sessions.remove(&self.session_id);
            g.pending.remove(&self.session_id);
        }
    }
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
    #[serde(default)]
    if_version: Option<String>,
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
            state: Arc::new(Mutex::new(ExtractorState::default())),
        }
    }

    /// 异步触发单次记忆整理（立即 `tokio::spawn` 返回，绝不拖慢聊天完成态；同会话并发自动合并）。
    pub fn spawn_after_turn(
        &self,
        session_id: String,
        message_id: String,
        user_source: String,
        workspace_id: Option<String>,
        fallback_provider: Provider,
        fallback_model: ModelInfo,
    ) {
        if !is_user_turn_source(&user_source) {
            return;
        }
        let job = PendingExtract {
            message_id,
            user_source,
            workspace_id,
            fallback_provider,
            fallback_model,
        };
        {
            let mut st = self
                .state
                .lock()
                .expect("memory extractor state lock poisoned");
            if st.active_sessions.contains(&session_id) {
                st.pending.insert(session_id, job);
                return;
            }
            st.active_sessions.insert(session_id.clone());
        }

        let this = self.clone();
        tokio::spawn(async move {
            let mut guard = SessionExtractGuard {
                state: this.state.clone(),
                session_id: session_id.clone(),
                armed: true,
            };
            let mut current = job;
            loop {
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
                        &current.message_id,
                        &current.user_source,
                        current.workspace_id.as_deref(),
                        current.fallback_provider,
                        current.fallback_model,
                    )
                    .await
                {
                    Ok(()) => flow_guard.finish_ok(Some("记忆提炼完成"), None, None),
                    Err(e) => {
                        flow_guard.finish_err(Some("记忆提炼跳过/失败"), &e);
                        tracing::warn!(session_id = %session_id, error = %e, "后台自动记忆整理跳过/失败");
                    }
                }
                // 单锁原子检查 pending 并在队列为空时同步释放 active_sessions，彻底消除丢失唤醒竞态。
                let next_job = {
                    let mut st = this
                        .state
                        .lock()
                        .expect("memory extractor state lock poisoned");
                    match st.pending.remove(&session_id) {
                        Some(j) => Some(j),
                        None => {
                            st.active_sessions.remove(&session_id);
                            guard.disarm();
                            None
                        }
                    }
                };
                match next_job {
                    Some(j) => current = j,
                    None => break,
                }
            }
        });
    }

    async fn run_once(
        &self,
        session_id: &str,
        message_id: &str,
        user_source: &str,
        workspace_id: Option<&str>,
        fallback_provider: Provider,
        fallback_model: ModelInfo,
    ) -> Result<(), String> {
        if !is_user_turn_source(user_source) {
            return Ok(());
        }

        let sid_cur = session_id.to_string();
        let (cursor_id, forgotten_msgs) = self
            .memory
            .run_blocking(move |m| {
                let cursor = m.get_extraction_cursor(&sid_cur)?;
                let forgotten = m.list_forgotten_source_messages(&sid_cur)?;
                Ok((cursor, forgotten))
            })
            .await
            .map_err(|e| e.to_string())?;

        if cursor_id.as_deref() == Some(message_id) {
            return Ok(());
        }

        // 1. 检查是否主会话、是否开启 memoryAutoExtract、本轮是否已显式写记忆、以及增量对话窗口
        let db = self.db.clone();
        let sid = session_id.to_string();
        let target_mid = message_id.to_string();
        let snap = db
            .run_blocking(move |d| {
                let Some(session) = d.get_session(&sid)? else {
                    return Ok(None);
                };
                if session.session_type != SessionType::Main {
                    return Ok(None);
                }
                let global = d.get_global_config().ok();
                let enabled = read_bool_cfg(
                    session.config.as_ref(),
                    global.as_ref(),
                    "memoryAutoExtract",
                );
                if !enabled {
                    return Ok(None);
                }
                let model_id = read_str_cfg(
                    session.config.as_ref(),
                    global.as_ref(),
                    "memoryExtractModelId",
                );
                let preset_prompt = read_str_cfg(
                    session.config.as_ref(),
                    global.as_ref(),
                    "memoryExtractPresetId",
                )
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

                let timeline = d.get_timeline(&sid)?;
                let already_wrote_memory = timeline
                    .messages
                    .iter()
                    .find(|m| m.id == target_mid)
                    .is_some_and(message_called_memory_mutation_tool);

                let window = slice_incremental_window(&timeline.messages, cursor_id.as_deref());
                let (transcript, user_chars) = render_incremental_transcript(window, &forgotten_msgs);
                Ok(Some((
                    model_id,
                    preset_prompt,
                    already_wrote_memory,
                    transcript,
                    user_chars,
                )))
            })
            .await
            .map_err(|e| e.to_string())?;

        let Some((extract_model_id, extract_preset_prompt, already_wrote_memory, transcript, user_chars)) = snap else {
            return Ok(());
        };

        // 本轮助手已主动调用 memory_write/edit/delete，或新窗口用户有效字数不足 20 字 → 直接推进游标跳过
        if already_wrote_memory || transcript.trim().is_empty() || user_chars < MIN_USER_CHARS_FOR_EXTRACT {
            self.advance_cursor(session_id, message_id).await;
            return Ok(());
        }

        let scope = match workspace_id.filter(|s| !s.trim().is_empty()) {
            Some(wid) => MemoryScope::workspace(wid),
            None => MemoryScope::global(),
        };

        // 2. 解析提取模型（未单配时沿用当前对话模型）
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

        // 3. 读取现有记忆全文与乐观锁 version 快照 + 已遗忘摘要列表
        let scope_list = scope.clone();
        let (existing_full, snapshot_versions, forgotten_lines) = self
            .memory
            .run_blocking(move |m| {
                let files = m.get_files(&scope_list)?;
                let mut versions: HashMap<(MemoryCategory, String), String> = HashMap::new();
                let mut rendered = String::new();
                let mut used_bytes = 0usize;
                for f in files {
                    versions.insert((f.category, f.name.clone()), f.version.clone());
                    let body = if f.content.trim().is_empty() {
                        f.body.trim()
                    } else {
                        f.content.trim()
                    };
                    let entry = format!(
                        "<memory_file category=\"{}\" name=\"{}\" version=\"{}\">\n{}\n</memory_file>\n",
                        f.category.as_db_str(),
                        f.name,
                        f.version,
                        body
                    );
                    if used_bytes + entry.len() <= MAX_EXISTING_MEMORY_PROMPT_BYTES {
                        used_bytes += entry.len();
                        rendered.push_str(&entry);
                    } else {
                        let summary_line = format!(
                            "- [{}] {} (version={}): {}\n",
                            f.category.as_db_str(),
                            f.name,
                            f.version,
                            f.body.chars().take(120).collect::<String>()
                        );
                        rendered.push_str(&summary_line);
                    }
                }
                let forgotten = m.list_forgotten_summaries(&scope_list, 30)?;
                Ok((rendered, versions, forgotten))
            })
            .await
            .map_err(|e| format!("读取现有记忆快照失败：{e}"))?;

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
            "现有记忆文件：\n{}{forgotten_block}\n\n新增对话窗口：\n{}",
            if existing_full.trim().is_empty() {
                "（暂无）"
            } else {
                existing_full.trim()
            },
            transcript
        );

        let resolved_profile = Some(mio_model::DialectProfile::resolve(
            &provider,
            &model.capability_config,
        ));
        let req = ChatStreamRequest {
            messages: vec![
                PromptMessage::text("system", system_prompt),
                PromptMessage::text("user", user_prompt),
            ],
            model_id: model.wire_id.clone(),
            provider,
            max_tokens: Some(1536),
            tools: Vec::new(),
            temperature: Some(0.1),
            top_p: None,
            extra_body: None,
            extra_headers: BTreeMap::new(),
            video_input_format: None,
            native_web_search: None,
            disable_tool_calls: false,
            stream: true,
            resolved_profile,
            server_state_resume: None,
        };

        let cancel = CancellationToken::new();
        let raw = match tokio::time::timeout(
            std::time::Duration::from_secs(120),
            self.llm.collect_text(&req, cancel.clone(), &self.retry),
        )
        .await
        {
            Ok(res) => res.map_err(|e| e.to_string())?,
            Err(_) => {
                cancel.cancel();
                return Err("后台记忆提炼模型响应超时（>120s），已中止并释放会话锁".to_string());
            }
        };

        // 解析失败时严禁推进 EXTRACT_CURSOR 游标，避免因单次模型格式失误永久漏提记忆
        let Some(env) = parse_extraction_json(&raw) else {
            return Err("后台记忆提炼返回非 JSON 格式，已跳过本次落盘且保留游标待后续重试".to_string());
        };
        let run_id = Uuid::new_v4().to_string();
        let mut changed = false;
        let mut live_versions = snapshot_versions;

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
            // 乐观锁 CAS：优先使用模型显式回传的 if_version，否则使用读取快照时的版本（新建传 "new"）防静默覆盖并发修改
            let expected_version: Option<String> = op
                .if_version
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
                .or_else(|| live_versions.get(&(cat, name.clone())).cloned())
                .or_else(|| Some("new".to_string()));

            let sc = scope.clone();
            let rid = run_id.clone();
            let sid_c = session_id.to_string();
            let mid_c = message_id.to_string();
            let act = op.action.to_ascii_lowercase();
            let name_k = name.clone();
            let outcome = self
                .memory
                .run_blocking(move |m| {
                    let res = match act.as_str() {
                        "write" if !op.content.trim().is_empty() => m.write_file(
                            &sc,
                            cat,
                            &name_k,
                            &op.content,
                            expected_version.as_deref(),
                        )?,
                        "append" if !op.line.trim().is_empty() => m.append_to_file(
                            &sc,
                            cat,
                            &name_k,
                            &op.line,
                            expected_version.as_deref(),
                        )?,
                        "replace" if !op.old_str.is_empty() => m.replace_in_file(
                            &sc,
                            cat,
                            &name_k,
                            &op.old_str,
                            &op.new_str,
                            expected_version.as_deref(),
                        )?,
                        "delete" => {
                            let del_ver = expected_version.as_deref().filter(|v| *v != "new");
                            m.delete_file(&sc, cat, &name_k, del_ver)?
                        }
                        _ => MemoryWriteResult::Rejected {
                            reason: "unsupported or empty op".to_string(),
                        },
                    };
                    if let MemoryWriteResult::Success { ref file } = res {
                        m.record_change(
                            &rid,
                            &sc,
                            cat,
                            &name_k,
                            &act,
                            &op.summary,
                            &sid_c,
                            &mid_c,
                        )?;
                        return Ok(Some(file.as_ref().map(|f| f.version.clone())));
                    }
                    if matches!(res, MemoryWriteResult::Conflict { .. }) {
                        tracing::info!(
                            file = %name_k,
                            action = %act,
                            "后台记忆提炼命中乐观锁冲突，已放弃覆写以保护并发修改"
                        );
                    }
                    Ok(None)
                })
                .await
                .map_err(|e| format!("写入长期记忆失败（保留游标待重试）：{e}"))?;
            if let Some(next_ver) = outcome {
                changed = true;
                match next_ver {
                    Some(v) => {
                        live_versions.insert((cat, name), v);
                    }
                    None => {
                        live_versions.remove(&(cat, name));
                    }
                }
            }
        }

        // 4. 仅在成功解析 JSON 后推进会话级 EXTRACT_CURSOR（兼容 JVM MemoryRunDao）
        self.advance_cursor(session_id, message_id).await;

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

    async fn advance_cursor(&self, session_id: &str, message_id: &str) {
        let sid = session_id.to_string();
        let mid = message_id.to_string();
        if let Err(err) = self
            .memory
            .run_blocking(move |m| m.set_extraction_cursor(&sid, &mid))
            .await
        {
            tracing::warn!(
                session_id = %session_id,
                message_id = %message_id,
                error = %err,
                "推进记忆抽取游标 EXTRACT_CURSOR 失败"
            );
        }
    }
}

fn is_user_turn_source(user_source: &str) -> bool {
    let trimmed = user_source.trim();
    trimmed.is_empty() || trimmed.eq_ignore_ascii_case(message_source::USER)
}

fn message_called_memory_mutation_tool(msg: &ChatMessage) -> bool {
    msg.parts.iter().any(|p| match p {
        ChatMessagePart::Tool { name, .. } => {
            matches!(name.as_str(), "memory_write" | "memory_edit" | "memory_delete")
        }
        _ => false,
    })
}

fn slice_incremental_window<'a>(
    messages: &'a [ChatMessage],
    cursor_id: Option<&str>,
) -> &'a [ChatMessage] {
    if let Some(cid) = cursor_id {
        if let Some(pos) = messages.iter().position(|m| m.id == cid) {
            return &messages[pos + 1..];
        }
    }
    let start = messages.len().saturating_sub(INITIAL_WINDOW_MESSAGES);
    &messages[start..]
}

fn render_incremental_transcript(
    window: &[ChatMessage],
    forgotten_msgs: &HashSet<String>,
) -> (String, usize) {
    let mut lines = Vec::new();
    let mut user_chars = 0usize;
    for msg in window {
        if forgotten_msgs.contains(&msg.id) {
            continue;
        }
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
        let trimmed = text.trim();
        if !trimmed.is_empty() {
            if msg.role == ChatRole::User {
                user_chars += trimmed.chars().filter(|c| !c.is_whitespace()).count();
            }
            lines.push(format!("{role}: {trimmed}"));
        }
    }
    (lines.join("\n"), user_chars)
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
    let base = "你是 Mio 后台长期记忆整理器。仅从新增对话窗口中提取值得长期保留的用户偏好、项目约定或关键事实，严禁记录闲聊。只输出严格 JSON：{\"ops\":[{\"action\":\"write|append|replace|delete\",\"category\":\"PROFILE|COMPREHENSIVE\",\"name\":\"文件名\",\"if_version\":\"已有文件的version或新建传new\",\"content\":\"...\",\"line\":\"...\",\"old_str\":\"...\",\"new_str\":\"...\",\"summary\":\"简述\"}]}。若无值得记住的新信息，输出 {\"ops\":[]}。";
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
        let ok = parse_extraction_json(
            "```json\n{\"ops\":[{\"action\":\"write\",\"name\":\"prefs\",\"if_version\":\"new\",\"content\":\"dark\"}]}\n```",
        )
        .expect("valid json envelope inside fence must parse");
        assert_eq!(ok.ops.len(), 1);
        assert_eq!(ok.ops[0].name, "prefs");
        assert_eq!(ok.ops[0].if_version.as_deref(), Some("new"));
    }

    #[test]
    fn extractor_prompt_never_contradicts_json_only_contract() {
        let plain = build_extractor_system_prompt(None);
        assert!(plain.contains("只输出严格 JSON"));
        let custom = build_extractor_system_prompt(Some("优先记录架构约定"));
        assert!(custom.contains("禁止调用任何工具"));
    }

    #[test]
    fn extractor_gates_non_user_sources_and_skips_forgotten_messages() {
        assert!(is_user_turn_source(""));
        assert!(is_user_turn_source("user"));
        assert!(!is_user_turn_source("external"));
        assert!(!is_user_turn_source("schedule"));

        let mk = |id: &str, role: ChatRole, text: &str| ChatMessage {
            id: id.into(),
            role,
            parts: vec![ChatMessagePart::Text {
                content: text.into(),
            }],
            created_at: 0,
            finished_at: None,
            model_id: None,
            slot_id: None,
            slot_order: 0,
            version_index: 0,
            is_selected: true,
            source: String::new(),
            stats: None,
            usage: None,
            last_usage: None,
            receipt_placement: None,
        };
        let msgs = vec![
            mk("m1", ChatRole::User, "历史旧消息会被游标跳过"),
            mk("m2", ChatRole::User, "这条被用户显式遗忘的秘密不要提取"),
            mk("m3", ChatRole::User, "我长期偏好使用 Rust 和 SQLite WAL 模式做开发"),
        ];
        let win = slice_incremental_window(&msgs, Some("m1"));
        assert_eq!(win.len(), 2);
        let mut forgotten = HashSet::new();
        forgotten.insert("m2".to_string());
        let (transcript, chars) = render_incremental_transcript(win, &forgotten);
        assert!(!transcript.contains("遗忘的秘密"));
        assert!(transcript.contains("Rust"));
        assert!(chars >= MIN_USER_CHARS_FOR_EXTRACT);
    }

    #[test]
    fn merged_extractor_state_guard_clears_on_drop_and_respects_disarm() {
        let state = Arc::new(Mutex::new(ExtractorState::default()));
        {
            state.lock().unwrap().active_sessions.insert("s1".into());
            let _guard = SessionExtractGuard {
                state: state.clone(),
                session_id: "s1".into(),
                armed: true,
            };
        }
        assert!(
            !state.lock().unwrap().active_sessions.contains("s1"),
            "armed guard must clear active_sessions on drop/panic"
        );

        {
            state.lock().unwrap().active_sessions.insert("s2".into());
            let mut guard = SessionExtractGuard {
                state: state.clone(),
                session_id: "s2".into(),
                armed: true,
            };
            guard.disarm();
        }
        assert!(
            state.lock().unwrap().active_sessions.contains("s2"),
            "disarmed guard must not double-remove active_sessions"
        );
    }

    #[tokio::test]
    async fn run_once_propagates_memory_db_errors_and_never_advances_cursor() {
        let dir = std::env::temp_dir().join(format!("mio-memext-err-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let mem_path = dir.join("memory.db");
        let memory = MemoryStore::open(&mem_path).unwrap();
        let (tx, _) = broadcast::channel(16);
        let flow = FlowTelemetryHub::default();
        let extractor = MemoryAutoExtractor::new(
            db.clone(),
            LlmClient::default(),
            LlmRetryConfig::default(),
            memory.clone(),
            tx,
            flow,
        );

        db.put_global_config(&serde_json::json!({ "memoryAutoExtract": true }))
            .unwrap();
        db.upsert_session(&mio_model::ChatSession {
            id: "s-mem".into(),
            title: "t".into(),
            assistant_id: String::new(),
            model_id: None,
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();
        db.append_user(
            "s-mem",
            "m-long",
            &[ChatMessagePart::Text {
                content: "我长期偏好使用 Rust 和 SQLite WAL 模式做开发".into(),
            }],
            "user",
        )
        .unwrap();

        // 1. 先写入一条记录确保 WAL/主库落盘，验证网络失败不推进游标，再破坏磁盘页触发真实 SQLite 读取错误直接报错短路。
        memory
            .write_file(
                &MemoryScope::global(),
                MemoryCategory::Profile,
                "seed",
                "seed content",
                None,
            )
            .unwrap();
        let dummy_provider = Provider {
            id: "p1".into(),
            name: "P".into(),
            provider_type: mio_model::ProviderType::OpenAI,
            base_url: "ftp://invalid-no-retry.example".into(),
            api_key: "sk".into(),
            path: String::new(),
            enabled: true,
            kind: mio_model::ProviderKind::Model,
            thinking_passback: false,
            protocol_config: String::new(),
        };
        let dummy_model = ModelInfo {
            id: "m1".into(),
            wire_id: "m1".into(),
            name: "M".into(),
            provider_id: "p1".into(),
            provider_name: "P".into(),
            model_type: mio_model::ModelType::Chat,
            input_modalities: Default::default(),
            output_modalities: Default::default(),
            context_tokens: 8192,
            temperature: None,
            top_p: None,
            thinking: None,
            capability_config: String::new(),
            max_output_tokens: None,
        };

        let net_err = extractor
            .run_once(
                "s-mem",
                "m-long",
                "user",
                None,
                dummy_provider.clone(),
                dummy_model.clone(),
            )
            .await
            .expect_err("network error must fail run_once");
        assert!(!net_err.is_empty());
        assert_eq!(
            memory.get_extraction_cursor("s-mem").unwrap(),
            None,
            "EXTRACT_CURSOR must NOT advance when extraction fails"
        );

        {
            use std::io::{Seek, SeekFrom, Write};
            for suffix in ["", "-wal", "-shm"] {
                let p = std::path::PathBuf::from(format!("{}{suffix}", mem_path.display()));
                if let Ok(mut f) = std::fs::OpenOptions::new().write(true).open(&p) {
                    let len = f.metadata().map(|m| m.len() as usize).unwrap_or(4096).min(65536);
                    let _ = f.seek(SeekFrom::Start(0));
                    let _ = f.write_all(&vec![0xFFu8; len.max(4096)]);
                    let _ = f.sync_all();
                }
            }
            memory.shrink_memory();
        }
        let db_err = extractor
            .run_once("s-mem", "m-long", "user", None, dummy_provider, dummy_model)
            .await
            .expect_err("DB read error must propagate instead of unwrap_or_default");
        assert!(
            !db_err.contains("invalid-no-retry") && !db_err.contains("ftp://"),
            "DB error must short-circuit before calling LLM HTTP, got: {db_err}"
        );
        drop(extractor);
        drop(memory);
        drop(db);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
