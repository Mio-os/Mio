//! `AgentKernel` 会话调度、Actor 生命周期、权限控制与排队管理实现。

use crate::actor::{RegenerateTruncate, SessionActor, SessionCommand, SubmitReply};
use crate::runner::now_epoch_ms;
use crate::AgentKernel;
use mio_model::{
    invalidate_scopes, message_source, ChatMessagePart, ChatRole, ChatSession, GreetingPreviewDto,
    NewChatDto, ServerEvent, SessionPermission, SessionPermissionState, SessionType,
};
use tokio::sync::{mpsc, oneshot};
use uuid::Uuid;

const AUTO_TITLE_MAX_CHARS: usize = 24;

/// 判断会话标题是否仍为系统默认占位（空串 /「新对话」/「新聊天」）。
pub fn is_default_session_title(title: &str) -> bool {
    matches!(title.trim(), "" | "新对话" | "新聊天")
}

fn truncate_auto_title(raw: &str) -> Option<String> {
    let collapsed = raw.split_whitespace().collect::<Vec<_>>().join(" ");
    if collapsed.is_empty() {
        return None;
    }
    if collapsed.chars().count() <= AUTO_TITLE_MAX_CHARS {
        return Some(collapsed);
    }
    let prefix: String = collapsed.chars().take(AUTO_TITLE_MAX_CHARS).collect();
    Some(format!("{}…", prefix.trim_end()))
}

/// 根据用户消息分片派生简短可读的会话标题：
/// - 优先压缩首条文本中的换行与多余空白，超过 24 字截断并加省略号；
/// - 无文本时若含文档附件，取首个非空文档名；
/// - 仅含图片时回落「图片消息」。
pub fn derive_session_title_from_parts(parts: &[ChatMessagePart]) -> Option<String> {
    let text_joined = parts
        .iter()
        .filter_map(|p| match p {
            ChatMessagePart::Text { content } => {
                let t = content.trim();
                (!t.is_empty()).then_some(t)
            }
            _ => None,
        })
        .collect::<Vec<_>>()
        .join(" ");
    if let Some(title) = truncate_auto_title(&text_joined) {
        return Some(title);
    }
    for part in parts {
        if let ChatMessagePart::Document { file_name, .. } = part {
            if let Some(title) = truncate_auto_title(file_name) {
                return Some(title);
            }
        }
    }
    if parts
        .iter()
        .any(|p| matches!(p, ChatMessagePart::Image { .. }))
    {
        return Some("图片消息".to_string());
    }
    None
}

impl AgentKernel {
    pub async fn choose_model(
        &self,
        session_id: Option<&str>,
        _assistant_id: &str,
        model_id: &str,
    ) -> Result<(), String> {
        let mid = model_id.trim().to_string();
        if mid.is_empty() {
            return Ok(());
        }
        if let Some(sid) = session_id.map(str::trim).filter(|s| !s.is_empty()) {
            let sid_owned = sid.to_string();
            let mid_clone = mid.clone();
            let found = self
                .db
                .run_blocking(move |db| {
                    if db.get_session(&sid_owned)?.is_none() {
                        return Ok(false);
                    }
                    let mut cfg = db
                        .get_session_config(&sid_owned)?
                        .unwrap_or_else(|| serde_json::json!({}));
                    if let Some(obj) = cfg.as_object_mut() {
                        obj.insert("chatModelId".to_string(), serde_json::json!(mid_clone));
                    }
                    db.put_session_config(&sid_owned, &cfg)?;
                    Ok(true)
                })
                .await
                .map_err(|e| e.to_string())?;
            if !found {
                return Err(format!("SESSION_NOT_FOUND:{sid}"));
            }
        } else {
            let mid_global = mid.clone();
            self.db
                .run_blocking(move |db| {
                    let mut cfg = db.get_global_config()?;
                    if let Some(obj) = cfg.as_object_mut() {
                        obj.insert("chatModelId".to_string(), serde_json::json!(mid_global));
                    }
                    db.put_global_config(&cfg)
                })
                .await
                .map_err(|e| e.to_string())?;
        }
        self.db
            .run_blocking(move |db| {
                db.update_selection(&mio_model::SetSelectionDto {
                    model_id: Some(mid),
                    assistant_id: None,
                    session_id: None,
                })
            })
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn is_session_running(&self, session_id: &str) -> bool {
        if self
            .runs
            .lock()
            .ok()
            .is_some_and(|r| r.values().any(|v| v.session_id == session_id && v.state == "RUNNING"))
        {
            return true;
        }
        if let Some(actor) = self.existing_session_actor(session_id).await {
            let (tx, rx) = oneshot::channel();
            if actor.send(SessionCommand::Snapshot { reply: tx }).await.is_ok() {
                return rx.await.map(|s| s.running).unwrap_or(false);
            }
        }
        false
    }

    pub async fn stop_and_send_pending(
        &self,
        session_id: &str,
        expected_run_id: &str,
        pending_id: &str,
    ) -> bool {
        let expected = expected_run_id.trim();
        if expected.is_empty() {
            return false;
        }
        let current_matches = self
            .runs
            .lock()
            .expect("runs lock poisoned")
            .values()
            .any(|r| {
                r.session_id == session_id && r.state == "RUNNING" && r.run_id == expected
            });
        if !current_matches {
            return false;
        }
        let Some((parts, source)) = self.take_pending_item(session_id, pending_id).await else {
            return false;
        };
        let _ = self.stop_session(session_id).await;
        for _ in 0..100 {
            let still_running = self
                .runs
                .lock()
                .ok()
                .is_some_and(|r| r.get(expected).is_some_and(|v| v.state == "RUNNING"));
            if !still_running {
                break;
            }
            tokio::time::sleep(std::time::Duration::from_millis(10)).await;
        }
        let _ = self
            .send_chat(
                Some(session_id.to_string()),
                &NewChatDto::default(),
                parts,
                &source,
            )
            .await;
        true
    }

    pub async fn submit_card(&self, session_id: &str, text: &str) -> Result<(), String> {
        let trimmed = text.trim();
        if trimmed.is_empty() {
            return Ok(());
        }
        let parts = vec![ChatMessagePart::Text {
            content: trimmed.to_string(),
        }];
        let _ = self
            .send_chat(
                Some(session_id.to_string()),
                &NewChatDto::default(),
                parts,
                message_source::EXTERNAL,
            )
            .await?;
        Ok(())
    }

    pub async fn compress_session(
        &self,
        session_id: &str,
    ) -> Result<mio_model::CompressResponseDto, String> {
        if self.is_session_running(session_id).await {
            return Ok(mio_model::CompressResponseDto {
                outcome: "SKIPPED".to_string(),
                folded_count: 0,
                reason: Some("SessionBusy".to_string()),
                chain: Vec::new(),
                pruned_calls: 0,
                freed_tokens: 0,
            });
        }
        let profile = self.user_profile.get();
        let deps = crate::compressor::CompressDeps {
            db: &self.db,
            llm: &self.llm,
            retry: &self.retry_config,
            events_tx: &self.events_tx,
            flow: &self.trace.flow,
            context_views: &self.context_views,
            hooks: &self.hooks,
            cancel: tokio_util::sync::CancellationToken::new(),
            user_name: &profile.name,
        };
        match crate::compressor::compress_session(
            &deps,
            session_id,
            None,
            mio_prompt::CompressTrigger::Manual,
        )
        .await
        {
            Ok(res) => Ok(res),
            Err(reason) => Ok(mio_model::CompressResponseDto {
                outcome: "FAILED".to_string(),
                folded_count: 0,
                reason: Some(reason),
                chain: Vec::new(),
                pruned_calls: 0,
                freed_tokens: 0,
            }),
        }
    }

    pub async fn permission_env(&self, session_id: &str) -> mio_model::PermissionEnvironmentDto {
        let sid = session_id.to_string();
        let eff_cfg = self
            .db
            .run_blocking(move |db| {
                let mut merged = db.get_global_config().unwrap_or_else(|_| serde_json::json!({}));
                if let (Some(dst), Ok(Some(ov))) = (merged.as_object_mut(), db.get_session_config(&sid)) {
                    if let Some(src) = ov.as_object() {
                        for (k, v) in src {
                            if !v.is_null() {
                                dst.insert(k.clone(), v.clone());
                            }
                        }
                    }
                }
                Ok::<_, mio_db::DbError>(merged)
            })
            .await
            .unwrap_or_else(|_| serde_json::json!({}));

        let cfg_str = |k: &str| {
            eff_cfg
                .get(k)
                .and_then(|v| v.as_str())
                .map(str::trim)
                .unwrap_or("")
                .to_string()
        };
        // 严格对齐 ADR-0003：workspaceCwd > workspaceId > workenv.host_path > default_dir；废除旧 ext.global/ext.native_shell
        let explicit_cwd = cfg_str("workspaceCwd");
        let ws_id = cfg_str("workspaceId");
        let (binding_id, ws_path) = if !explicit_cwd.is_empty() {
            (ws_id.clone(), explicit_cwd)
        } else if let Some(w) = (!ws_id.is_empty()).then(|| self.workspaces.get(&ws_id)).flatten() {
            (w.id, w.path)
        } else if let Some(env) = {
            let we = cfg_str("workenvId");
            (!we.is_empty()).then(|| self.workenvs.get(&we)).flatten()
        }
        .filter(|e| !e.host_path.trim().is_empty())
        {
            (env.id, env.host_path)
        } else {
            (ws_id, self.workspaces.default_dir().to_string_lossy().to_string())
        };
        let storage = if !ws_path.is_empty() && std::path::Path::new(&ws_path).is_dir() {
            "SHARED"
        } else {
            "SHARED_UNAVAILABLE"
        }
        .to_string();
        mio_model::PermissionEnvironmentDto {
            workspace_id: binding_id.clone(),
            storage,
            external_path: ws_path.clone(),
            native_shell: true,
            binding_id,
            workspace_path: ws_path,
        }
    }

    /// 获取会话权限状态（若内存尚未加载则静默从 SQLite 恢复持久化档位，不触发写事件）。
    pub async fn permission_state(&self, session_id: &str) -> SessionPermissionState {
        let current = self.interactions.permission_state(session_id);
        if current.challenge_id.is_some() || current.mode != SessionPermission::Guarded {
            return current;
        }
        let sid = session_id.to_string();
        if let Ok(persisted) = self
            .db
            .run_blocking(move |d| d.get_session_permission(&sid))
            .await
        {
            if persisted != current.mode {
                self.interactions.set_permission_silent(session_id, persisted);
                return self.interactions.permission_state(session_id);
            }
        }
        current
    }

    pub async fn request_permission_change(
        &self,
        session_id: &str,
        target: SessionPermission,
    ) -> SessionPermissionState {
        let _ = self.permission_state(session_id).await;
        let state = self
            .interactions
            .request_permission_change(session_id, target);
        if state.challenge_id.is_none() {
            let sid = session_id.to_string();
            let mode = state.mode;
            let _ = self
                .db
                .run_blocking(move |d| {
                    if d.get_session(&sid)?.is_some() {
                        d.set_session_permission(&sid, mode, None)?;
                    }
                    Ok(())
                })
                .await;
        }
        state
    }

    pub async fn confirm_permission_change(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> SessionPermissionState {
        let _ = self.permission_state(session_id).await;
        let (state, confirmed) = self
            .interactions
            .confirm_permission_change_checked(session_id, challenge_id);
        if confirmed {
            let sid = session_id.to_string();
            let mode = state.mode;
            let grant = (mode == SessionPermission::Full).then(|| challenge_id.to_string());
            let _ = self
                .db
                .run_blocking(move |d| {
                    if d.get_session(&sid)?.is_some() {
                        d.set_session_permission(&sid, mode, grant.as_deref())?;
                    }
                    Ok(())
                })
                .await;
        }
        state
    }

    pub fn cancel_permission_change(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> SessionPermissionState {
        self.interactions
            .cancel_permission_change(session_id, challenge_id)
    }

    pub fn resolve_approval(
        &self,
        session_id: &str,
        request_id: &str,
        allow: bool,
        remember_pattern: Option<String>,
    ) -> bool {
        self.interactions
            .resolve_approval(session_id, request_id, allow, remember_pattern)
    }

    pub fn answer_question(&self, session_id: &str, question_id: &str, answer: String) -> bool {
        self.interactions
            .answer_question(session_id, question_id, answer)
    }

    pub(crate) async fn existing_session_actor(&self, session_id: &str) -> Option<mpsc::Sender<SessionCommand>> {
        let map = self.sessions.lock().await;
        map.get(session_id).filter(|tx| !tx.is_closed()).cloned()
    }

    /// 仅在会话未处于删除中时获取或创建 Actor（持 `sessions` 锁复核 `deleting_sessions`，杜绝与删会话竞态复活幽灵 Actor）。
    pub(crate) async fn ensure_live_session_actor(
        &self,
        session_id: &str,
    ) -> Option<mpsc::Sender<SessionCommand>> {
        if self.is_session_deleting(session_id) {
            return None;
        }
        let _ = self.permission_state(session_id).await;
        let mut map = self.sessions.lock().await;
        if self.is_session_deleting(session_id) {
            return None;
        }
        if let Some(tx) = map.get(session_id) {
            if !tx.is_closed() {
                return Some(tx.clone());
            }
        }
        let tx = self.spawn_session_actor_inner(session_id);
        map.insert(session_id.to_string(), tx.clone());
        Some(tx)
    }

    /// 为指定会话获取或懒创建独立 Actor 通道。
    pub async fn ensure_session_actor(&self, session_id: &str) -> mpsc::Sender<SessionCommand> {
        let _ = self.permission_state(session_id).await;
        let mut map = self.sessions.lock().await;
        if let Some(tx) = map.get(session_id) {
            if !tx.is_closed() {
                return tx.clone();
            }
        }
        let tx = self.spawn_session_actor_inner(session_id);
        map.insert(session_id.to_string(), tx.clone());
        tx
    }

    fn spawn_session_actor_inner(&self, session_id: &str) -> mpsc::Sender<SessionCommand> {
        SessionActor::spawn(
            session_id.to_string(),
            self.db.clone(),
            self.llm.clone(),
            self.retry_config.clone(),
            self.events_tx.clone(),
            self.runs.clone(),
            std::sync::Arc::downgrade(&self.sessions),
            self.tools.clone(),
            self.tool_reveal.clone(),
            self.context_views.clone(),
            self.tool_spills.clone(),
            self.goals.clone(),
            self.tool_descriptions.clone(),
            self.interactions.clone(),
            self.workspaces.clone(),
            self.workenvs.clone(),
            self.skills.clone(),
            self.knowledge_pipeline.clone(),
            self.memory.clone(),
            self.memory_extractor.clone(),
            self.trace.clone(),
            self.hooks.clone(),
            self.mcp_runtime.clone(),
            self.plugins.clone(),
            self.plugin_runtime.clone(),
            self.automations.clone(),
            self.round_auto_tx.clone(),
            self.user_profile.clone(),
            self.media_resolver(),
        )
    }

    /// 懒创建新会话并持久化（未指定助手时按全局 `defaultAssistantId` → `a1` 回落，配置继承全局默认基线）。
    pub async fn create_session(&self, req: &NewChatDto) -> Result<ChatSession, String> {
        let now = now_epoch_ms();
        let req_assistant = req.assistant_id.trim().to_string();
        let req_model = req.model_id.trim().to_string();
        let req_workspace = req.workspace.clone();
        let db = self.db.clone();

        db.run_blocking(move |d| {
            let mut merged_cfg = d.get_global_config().unwrap_or_else(|_| serde_json::json!({}));
            if let (Some(base), Some(ov)) = (
                merged_cfg.as_object_mut(),
                req_workspace.as_ref().and_then(|v| v.as_object()),
            ) {
                for (k, v) in ov {
                    let is_empty_override = v.is_null()
                        || v.as_str().is_some_and(|s| s.trim().is_empty())
                        || v.as_array().is_some_and(Vec::is_empty);
                    if !is_empty_override {
                        base.insert(k.clone(), v.clone());
                    }
                }
            }
            if !req_model.is_empty() {
                if let Some(base) = merged_cfg.as_object_mut() {
                    base.insert("chatModelId".to_string(), serde_json::json!(req_model));
                }
            }
            let effective_model = merged_cfg
                .get("chatModelId")
                .and_then(|v| v.as_str())
                .filter(|s| !s.trim().is_empty())
                .map(ToOwned::to_owned);

            let candidate_assistant = if !req_assistant.is_empty() {
                req_assistant
            } else {
                let from_global = merged_cfg
                    .get("defaultAssistantId")
                    .and_then(|v| v.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(ToOwned::to_owned);
                from_global.unwrap_or_else(|| mio_model::DEFAULT_ASSISTANT_ID.to_string())
            };
            let effective_assistant = if !candidate_assistant.is_empty()
                && d.get_assistant(&candidate_assistant).ok().flatten().is_some()
            {
                candidate_assistant
            } else {
                String::new()
            };

            let session = ChatSession {
                id: Uuid::new_v4().to_string(),
                title: "新对话".to_string(),
                assistant_id: effective_assistant,
                model_id: effective_model,
                created_at: now,
                updated_at: now,
                pinned: false,
                parent_session_id: None,
                origin_message_id: None,
                config: Some(merged_cfg),
                session_type: SessionType::Main,
                depth: 0,
                dispatched_by_automation: false,
            };
            d.upsert_session(&session)?;
            Ok(session)
        })
        .await
        .map_err(|e| e.to_string())
    }

    /// 统一发送入口：若 `session_id` 为空则按 `new_chat` 懒建会话；空闲即刻起流，忙碌自动入排队。
    pub async fn send_chat(
        &self,
        session_id: Option<String>,
        new_chat: &NewChatDto,
        parts: Vec<ChatMessagePart>,
        source: &str,
    ) -> Result<(String, SubmitReply), String> {
        self.send_chat_with_request_id(session_id, new_chat, parts, source, None)
            .await
    }

    /// 带客户端确定性 `request_id` 的发送入口（对齐 JVM `SendChat` 协议：`user_{requestId}` / `replyId = requestId`）。
    pub async fn send_chat_with_request_id(
        &self,
        session_id: Option<String>,
        new_chat: &NewChatDto,
        parts: Vec<ChatMessagePart>,
        source: &str,
        request_id: Option<String>,
    ) -> Result<(String, SubmitReply), String> {
        self.send_chat_with_greeting(session_id, new_chat, parts, source, request_id, None)
            .await
    }

    /// 完整发送入口：对齐 JVM `UserTurnPreparation`，对空会话按 `greeting` 预览（或助手默认开场白）首发落库。
    pub async fn send_chat_with_greeting(
        &self,
        session_id: Option<String>,
        new_chat: &NewChatDto,
        parts: Vec<ChatMessagePart>,
        source: &str,
        request_id: Option<String>,
        greeting: Option<GreetingPreviewDto>,
    ) -> Result<(String, SubmitReply), String> {
        if parts.is_empty() {
            return Err("消息内容不能为空".to_string());
        }
        let sid = match session_id.filter(|s| !s.trim().is_empty()) {
            Some(existing) => {
                let check_id = existing.clone();
                let exists = self
                    .db
                    .run_blocking(move |d| d.get_session(&check_id))
                    .await
                    .map_err(|e| e.to_string())?
                    .is_some();
                if !exists {
                    return Err(format!("SESSION_NOT_FOUND:{existing}"));
                }
                existing
            }
            None => self.create_session(new_chat).await?.id,
        };
        if source == message_source::USER || source.is_empty() {
            let sid_seed = sid.clone();
            let user_profile = self.user_profile.get();
            let now = now_epoch_ms();
            let candidate_title = derive_session_title_from_parts(&parts);
            let title_updated = self
                .db
                .run_blocking(move |d| {
                    let mut renamed = false;
                    if let Some(ref derived) = candidate_title {
                        if let Some(sess) = d.get_session(&sid_seed)? {
                            if is_default_session_title(&sess.title) {
                                d.rename_session(&sid_seed, derived)?;
                                renamed = true;
                            }
                        }
                    }
                    if d.has_any_message(&sid_seed)? {
                        return Ok(renamed);
                    }
                    let (texts, selected_idx) = if let Some(g) =
                        greeting.filter(|g| !g.texts.is_empty())
                    {
                        let idx = g.selected_index.max(0) as usize;
                        (g.texts, idx)
                    } else if let Some(sess) = d.get_session(&sid_seed)? {
                        if sess.assistant_id.trim().is_empty() {
                            (Vec::new(), 0)
                        } else if let Some(a) = d.get_assistant(&sess.assistant_id)? {
                            let main = a.first_message.trim();
                            if main.is_empty() {
                                (Vec::new(), 0)
                            } else {
                                let ctx = mio_prompt::MacroContext {
                                    char_name: a.name.clone(),
                                    user_name: if user_profile.name.trim().is_empty() {
                                        "User".to_string()
                                    } else {
                                        user_profile.name.clone()
                                    },
                                    persona: user_profile.persona.clone(),
                                    description: a.description.clone(),
                                    personality: a.personality.clone(),
                                    scenario: a.scenario.clone(),
                                    chat_id: sid_seed.clone(),
                                    ..Default::default()
                                };
                                let mut raw_list = Vec::with_capacity(1 + a.alternate_greetings.len());
                                raw_list.push(a.first_message);
                                raw_list.extend(a.alternate_greetings);
                                let resolved: Vec<String> = raw_list
                                    .into_iter()
                                    .map(|raw| {
                                        let mut eng = mio_prompt::MacroEngine::new(ctx.clone());
                                        eng.apply(&raw)
                                    })
                                    .collect();
                                (resolved, 0)
                            }
                        } else {
                            (Vec::new(), 0)
                        }
                    } else {
                        (Vec::new(), 0)
                    };
                    if !texts.is_empty() {
                        let _ = d.seed_greeting(&sid_seed, &texts, selected_idx, now)?;
                    }
                    Ok(renamed)
                })
                .await
                .unwrap_or(false);
            if title_updated {
                let _ = self.events_tx.send(ServerEvent::Invalidate {
                    scope: invalidate_scopes::SESSIONS.to_string(),
                    id: Some(sid.clone()),
                    reply_id: None,
                    message: None,
                    versions: None,
                });
            }
        }
        let actor = self.ensure_session_actor(&sid).await;
        let (reply_tx, reply_rx) = oneshot::channel();
        actor
            .send(SessionCommand::Send {
                parts,
                source: if source.is_empty() {
                    message_source::USER.to_string()
                } else {
                    source.to_string()
                },
                request_id, max_steps: None, reply: reply_tx,
            })
            .await
            .map_err(|_| "会话 Actor 不可用".to_string())?;
        let res = reply_rx.await.map_err(|_| "会话 Actor 未响应".to_string())??;
        Ok((sid, res))
    }

    /// 单轨重新生成：
    /// - 目标为用户消息：截断该用户消息之后的全部旧回复与下文，再重答（绝不多出第 3 条）；
    /// - 目标为助手消息：若尚无用户消息（纯开场白）则拒收（开场白仅允许首条用户消息前左右切换），否则删掉该助手消息及全部下文后重答。
    pub async fn regenerate(
        &self,
        session_id: &str,
        message_id: &str,
        reply_id: &str,
    ) -> Result<Option<String>, String> {
        let db = self.db.clone();
        let mid = message_id.trim().to_string();
        let expected_sid = session_id.to_string();
        let (sess_exists, has_user, msg_with_sid) = db
            .run_blocking(move |d| {
                let exists = d.get_session(&expected_sid)?.is_some();
                let has_user = if exists {
                    d.has_user_message(&expected_sid)?
                } else {
                    false
                };
                if mid.is_empty() {
                    return Ok((exists, has_user, None));
                }
                let owner = d.get_message_session_id(&mid)?;
                let msg = d.get_message(&mid)?;
                Ok((exists, has_user, msg.map(|m| (m, owner))))
            })
            .await
            .map_err(|e| e.to_string())?;

        if !sess_exists {
            return Ok(None);
        }

        let (truncate, truncate_after) = if message_id.trim().is_empty() {
            (RegenerateTruncate::None, None)
        } else {
            match msg_with_sid {
                Some((m, owner)) if owner.as_deref() == Some(session_id) => {
                    if m.role == ChatRole::Assistant {
                        if !has_user {
                            return Ok(None);
                        }
                        (RegenerateTruncate::From(m.id), None)
                    } else {
                        (RegenerateTruncate::After(m.id.clone()), Some(m.id))
                    }
                }
                _ => return Ok(None),
            }
        };

        let actor = self.ensure_session_actor(session_id).await;
        let (reply_tx, reply_rx) = oneshot::channel();
        actor
            .send(SessionCommand::Regenerate {
                truncate,
                truncate_after_message_id: truncate_after,
                reply_id: reply_id.to_string(),
                reply: reply_tx,
            })
            .await
            .map_err(|_| "会话 Actor 不可用".to_string())?;
        reply_rx.await.map_err(|_| "会话 Actor 未响应".to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_db::MioDb;

    #[test]
    fn default_session_title_detection_positive_and_negative() {
        assert!(is_default_session_title(""));
        assert!(is_default_session_title("   "));
        assert!(is_default_session_title("新对话"));
        assert!(is_default_session_title("  新对话 "));
        assert!(is_default_session_title("新聊天"));

        assert!(!is_default_session_title("Rust 所有权规则总结"));
        assert!(!is_default_session_title("新对话 (分支)"));
    }

    #[test]
    fn derive_session_title_handles_text_truncation_attachments_and_blank() {
        let short = vec![ChatMessagePart::Text {
            content: "  第一行\n\n  总结 Rust 所有权  ".to_string(),
        }];
        assert_eq!(
            derive_session_title_from_parts(&short).as_deref(),
            Some("第一行 总结 Rust 所有权")
        );

        let long = vec![ChatMessagePart::Text {
            content: "一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十".to_string(),
        }];
        let derived_long = derive_session_title_from_parts(&long).unwrap();
        assert_eq!(derived_long.chars().count(), 25); // 24 字 + 省略号
        assert!(derived_long.ends_with('…'));

        let doc_only = vec![ChatMessagePart::Document {
            url: "file:///a.pdf".to_string(),
            file_name: "架构设计评审报告.pdf".to_string(),
        }];
        assert_eq!(
            derive_session_title_from_parts(&doc_only).as_deref(),
            Some("架构设计评审报告.pdf")
        );

        let img_only = vec![ChatMessagePart::Image {
            url: "file:///pic.png".to_string(),
        }];
        assert_eq!(
            derive_session_title_from_parts(&img_only).as_deref(),
            Some("图片消息")
        );

        let blank = vec![ChatMessagePart::Text {
            content: "   \n\t  ".to_string(),
        }];
        assert_eq!(derive_session_title_from_parts(&blank), None);
    }

    #[tokio::test]
    async fn send_chat_auto_titles_default_session_and_preserves_custom_title() {
        let kernel = AgentKernel::new(MioDb::open_in_memory().unwrap());
        let mut rx = kernel.subscribe_events();

        // 正例：新建默认标题会话发送首条消息 -> 自动派生并持久化可读标题且广播 SESSIONS 失效
        let (sid, _) = kernel
            .send_chat(
                None,
                &NewChatDto::default(),
                vec![ChatMessagePart::Text {
                    content: "帮我总结 Rust 所有权规则".to_string(),
                }],
                message_source::USER,
            )
            .await
            .expect("send_chat should succeed");

        let sid_check = sid.clone();
        let sess = kernel
            .db
            .run_blocking(move |d| d.get_session(&sid_check))
            .await
            .unwrap()
            .unwrap();
        assert_eq!(sess.title, "帮我总结 Rust 所有权规则");

        let mut saw_sessions_invalidate = false;
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, id, .. } = ev {
                if scope == invalidate_scopes::SESSIONS && id.as_deref() == Some(sid.as_str()) {
                    saw_sessions_invalidate = true;
                    break;
                }
            }
        }
        assert!(saw_sessions_invalidate, "expected SESSIONS invalidate event");

        // 反例：用户手动重命名后，再次发送消息绝不覆盖自定义标题
        let sid_rename = sid.clone();
        kernel
            .db
            .run_blocking(move |d| d.rename_session(&sid_rename, "我的自定义标题"))
            .await
            .unwrap();

        let _ = kernel
            .send_chat(
                Some(sid.clone()),
                &NewChatDto::default(),
                vec![ChatMessagePart::Text {
                    content: "这是后续第二条消息不应覆盖标题".to_string(),
                }],
                message_source::USER,
            )
            .await
            .expect("second send_chat should succeed");

        let sid_after = sid.clone();
        let sess_after = kernel
            .db
            .run_blocking(move |d| d.get_session(&sid_after))
            .await
            .unwrap()
            .unwrap();
        assert_eq!(sess_after.title, "我的自定义标题");
    }
}
