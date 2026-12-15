//! `AgentKernel` 会话调度、Actor 生命周期、权限控制与排队管理实现。

use crate::actor::{SessionActor, SessionCommand, SubmitReply};
use crate::runner::now_epoch_ms;
use crate::AgentKernel;
use mio_model::{
    message_source, ChatMessagePart, ChatRole, ChatSession, NewChatDto, PendingMessageDto,
    SessionPermission, SessionPermissionState, SessionSnapshotDto, SessionType,
};
use tokio::sync::{mpsc, oneshot};
use uuid::Uuid;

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

    /// 停止并回收会话 Actor 后删除会话，避免在飞流式任务继续写回已删除会话。
    pub async fn delete_session_clean(&self, session_id: &str) -> Result<(), String> {
        self.delete_sessions_clean(&[session_id.to_string()]).await
    }

    pub async fn delete_sessions_clean(&self, ids: &[String]) -> Result<(), String> {
        for id in ids {
            self.teardown_session_runtime(id).await;
        }
        let owned = ids.to_vec();
        let res = self
            .db
            .run_blocking(move |db| db.delete_sessions(&owned))
            .await
            .map_err(|e| e.to_string());
        if res.is_ok() {
            for id in ids {
                self.hooks
                    .emit(mio_agent::HookEvent::SessionDeleted {
                        session_id: id.clone(),
                    })
                    .await;
            }
        }
        res
    }

    async fn teardown_session_runtime(&self, session_id: &str) {
        let _ = self.stop_session(session_id).await;
        if let Some(actor) = self.sessions.lock().await.remove(session_id) {
            let _ = actor.send(SessionCommand::Shutdown).await;
        }
        self.interactions.clear_session(session_id);
        self.tool_reveal.clear_session(session_id);
        self.context_views.clear_session(session_id);
        self.goals.clear_session(session_id);
        crate::actor::remove_runs_for_session(&self.runs, session_id);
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
        let cfg = self
            .db
            .run_blocking(move |db| db.get_session_config(&sid))
            .await
            .ok()
            .flatten()
            .unwrap_or_else(|| serde_json::json!({}));
        let we_id = cfg
            .get("workenvId")
            .and_then(|v| v.as_str())
            .map(str::trim)
            .unwrap_or("")
            .to_string();
        if !we_id.is_empty() {
            if let Some(env) = self.workenvs.get(&we_id) {
                let ext = self.workenvs.extension(&env.id).unwrap_or_default();
                let resolved_path = if env.host_path.trim().is_empty() {
                    self.workenvs
                        .root_dir(&env.id)
                        .map(|p| p.to_string_lossy().to_string())
                        .unwrap_or_default()
                } else {
                    env.host_path.clone()
                };
                // 严格对齐 Kotlin `SessionStorageAccess` 枚举（NONE / SHARED / SHARED_UNAVAILABLE）
                let storage = if ext.global {
                    if !resolved_path.is_empty() && std::path::Path::new(&resolved_path).is_dir() {
                        "SHARED"
                    } else {
                        "SHARED_UNAVAILABLE"
                    }
                } else {
                    "NONE"
                }
                .to_string();
                return mio_model::PermissionEnvironmentDto {
                    workspace_id: env.id.clone(),
                    storage,
                    external_path: resolved_path.clone(),
                    native_shell: ext.native_shell,
                    binding_id: env.id,
                    workspace_path: resolved_path,
                };
            }
        }
        let ws_id = cfg
            .get("workspaceId")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let ws = if ws_id.is_empty() {
            None
        } else {
            self.workspaces.get(&ws_id)
        };
        let (storage, ws_path) = match ws {
            Some(w) => ("SHARED".to_string(), w.path),
            None => (
                "SHARED".to_string(),
                self.workspaces.default_dir().to_string_lossy().to_string(),
            ),
        };
        mio_model::PermissionEnvironmentDto {
            workspace_id: ws_id.clone(),
            storage,
            external_path: ws_path.clone(),
            native_shell: true,
            binding_id: ws_id,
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

    async fn existing_session_actor(&self, session_id: &str) -> Option<mpsc::Sender<SessionCommand>> {
        let map = self.sessions.lock().await;
        map.get(session_id).filter(|tx| !tx.is_closed()).cloned()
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
        let tx = SessionActor::spawn(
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
        );
        map.insert(session_id.to_string(), tx.clone());
        tx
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

    /// 重新生成指定消息（支持传助手消息 ID 同槽新建版本，或传用户消息 ID 重答）。
    pub async fn regenerate(
        &self,
        session_id: &str,
        message_id: &str,
        reply_id: &str,
    ) -> Result<Option<String>, String> {
        let db = self.db.clone();
        let mid = message_id.trim().to_string();
        let expected_sid = session_id.to_string();
        let (sess_exists, msg_with_sid) = db
            .run_blocking(move |d| {
                let exists = d.get_session(&expected_sid)?.is_some();
                if mid.is_empty() {
                    return Ok((exists, None));
                }
                let owner = d.get_message_session_id(&mid)?;
                let msg = d.get_message(&mid)?;
                Ok((exists, msg.map(|m| (m, owner))))
            })
            .await
            .map_err(|e| e.to_string())?;

        if !sess_exists {
            return Ok(None);
        }

        let (target_slot_id, truncate_after) = if message_id.trim().is_empty() {
            (None, None)
        } else {
            match msg_with_sid {
                Some((m, owner)) if owner.as_deref() == Some(session_id) => {
                    if m.role == ChatRole::Assistant {
                        (m.slot_id.or(Some(m.id)), None)
                    } else {
                        (None, Some(m.id))
                    }
                }
                _ => return Ok(None),
            }
        };

        let actor = self.ensure_session_actor(session_id).await;
        let (reply_tx, reply_rx) = oneshot::channel();
        actor
            .send(SessionCommand::Regenerate {
                target_slot_id,
                truncate_after_message_id: truncate_after,
                reply_id: reply_id.to_string(),
                reply: reply_tx,
            })
            .await
            .map_err(|_| "会话 Actor 不可用".to_string())?;
        reply_rx.await.map_err(|_| "会话 Actor 未响应".to_string())
    }

    pub async fn stop_session(&self, session_id: &str) -> Option<String> {
        for child_sid in self.subagents.cancel_children(session_id) {
            if let Some(actor) = self.existing_session_actor(&child_sid).await {
                let (tx, _rx) = oneshot::channel();
                let _ = actor.send(SessionCommand::Stop { reply: tx }).await;
            }
        }
        let actor = self.existing_session_actor(session_id).await?;
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Stop { reply: tx }).await;
        rx.await.ok().flatten()
    }

    pub async fn cancel_session(&self, session_id: &str) -> bool {
        for child_sid in self.subagents.cancel_children(session_id) {
            if let Some(actor) = self.existing_session_actor(&child_sid).await {
                let (tx, _rx) = oneshot::channel();
                let _ = actor.send(SessionCommand::Cancel { reply: tx }).await;
            }
        }
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::Cancel { reply: tx }).await;
        rx.await.unwrap_or(false)
    }

    pub async fn cancel_run(&self, run_id: &str) -> bool {
        let session_id = self.runs.lock().ok().and_then(|r| {
            r.get(run_id)
                .filter(|v| v.state == "RUNNING")
                .map(|v| v.session_id.clone())
        });
        let Some(sid) = session_id else {
            return false;
        };
        self.cancel_session(&sid).await
    }

    pub async fn enqueue_steer(
        &self,
        session_id: &str,
        parts: Vec<ChatMessagePart>,
        source: &str,
    ) -> bool {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::EnqueueSteer {
                parts,
                source: source.to_string(),
                reply: tx,
            })
            .await;
        rx.await.unwrap_or(false)
    }

    pub async fn pending(&self, session_id: &str) -> Vec<PendingMessageDto> {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return Vec::new();
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor.send(SessionCommand::PendingList { reply: tx }).await;
        rx.await.unwrap_or_default()
    }

    pub async fn promote_pending(&self, session_id: &str, pending_id: &str) -> bool {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::PromotePending {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.unwrap_or(false)
    }

    pub async fn remove_pending(&self, session_id: &str, pending_id: &str) -> bool {
        let Some(actor) = self.existing_session_actor(session_id).await else {
            return false;
        };
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::RemovePending {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.unwrap_or(false)
    }

    pub async fn take_pending(&self, session_id: &str, pending_id: &str) -> Option<Vec<ChatMessagePart>> {
        let actor = self.existing_session_actor(session_id).await?;
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::TakePending {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.ok().flatten()
    }

    async fn take_pending_item(
        &self,
        session_id: &str,
        pending_id: &str,
    ) -> Option<(Vec<ChatMessagePart>, String)> {
        let actor = self.existing_session_actor(session_id).await?;
        let (tx, rx) = oneshot::channel();
        let _ = actor
            .send(SessionCommand::TakePendingItem {
                pending_id: pending_id.to_string(),
                reply: tx,
            })
            .await;
        rx.await.ok().flatten()
    }

    pub async fn snapshot(&self, session_id: &str) -> SessionSnapshotDto {
        if let Some(actor) = self.existing_session_actor(session_id).await {
            let (tx, rx) = oneshot::channel();
            let _ = actor.send(SessionCommand::Snapshot { reply: tx }).await;
            if let Ok(snap) = rx.await {
                return snap;
            }
        }
        let permission = self.permission_state(session_id).await;
        let (approvals, questions) = self.interactions.snapshot_interactions(session_id);
        let todos = self.interactions.todos(session_id);
        SessionSnapshotDto {
            session_id: session_id.to_string(),
            running: false,
            live: None,
            goal: self.goals.get(session_id).map(|g| g.to_json()),
            approvals,
            questions,
            permission,
            pending: Vec::new(),
            todos,
            live_reply_id: None,
            live_reply_parts: None,
            live_reply_rev: 0,
        }
    }
}
