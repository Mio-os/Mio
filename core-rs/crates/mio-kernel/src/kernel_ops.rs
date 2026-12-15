//! `AgentKernel` 节点运维、外联探测、插件沙箱、子代理委派与自动化调度实现。

use crate::node_helpers;
use crate::runner::now_epoch_ms;
use crate::subagent::MAX_SUBAGENT_DEPTH;
use crate::AgentKernel;
use mio_agent::HookEvent;
use mio_model::{
    flow_modules, flow_phase, flow_ports, invalidate_scopes, message_source, ChatMessagePart,
    ChatRole, ChatSession, NewChatDto, ServerEvent, SessionPermission, SessionType,
    SubagentDispatchDto, SubagentSnapshot, SubagentStatus,
};
use mio_session::FlowMeta;
use std::path::Path;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

impl AgentKernel {
    pub async fn refresh_mcp_catalog(&self, server_ids: &[String]) -> Vec<mio_model::ToolDefinitionDto> {
        let mut servers = self
            .db
            .run_blocking(|db| db.list_mcp_servers())
            .await
            .unwrap_or_default();
        servers.extend(self.plugins.enabled_plugin_mcp_servers());

        let filter_all = server_ids.is_empty();
        let active_ids: std::collections::HashSet<String> = servers
            .iter()
            .filter(|s| s.enabled)
            .map(|s| s.id.clone())
            .collect();
        let cached_ids: Vec<String> = self
            .mcp_runtime
            .snapshot()
            .connection_states
            .keys()
            .cloned()
            .collect();
        for cid in cached_ids {
            if !active_ids.contains(&cid)
                && (filter_all || server_ids.iter().any(|id| id == &cid))
            {
                self.mcp_runtime.invalidate(&cid);
            }
        }
        for s in servers {
            if !filter_all && !server_ids.iter().any(|id| id == &s.id) {
                continue;
            }
            if s.enabled {
                let _ = self.mcp_runtime.list_tools(&s).await;
            } else {
                self.mcp_runtime.invalidate(&s.id);
            }
        }
        self.tool_catalog()
    }

    pub async fn fetch_remote_models(
        &self,
        provider: &mio_model::Provider,
    ) -> Result<Vec<mio_model::ModelInfo>, String> {
        node_helpers::fetch_remote_models(&self.llm.traced_http(), provider).await
    }

    pub async fn test_provider_connection(
        &self,
        provider: &mio_model::Provider,
        model_id: &str,
        prompt: &str,
        max_tokens: i32,
    ) -> mio_model::ProviderTestResponseDto {
        node_helpers::test_provider_connection(&self.llm, provider, model_id, prompt, max_tokens)
            .await
    }

    pub async fn vercel_gateway_query(
        &self,
        query: Option<&str>,
        url: Option<&str>,
    ) -> mio_model::VercelGatewayResponseDto {
        let key = self.tool_settings.get().vercel_gateway_api_key;
        node_helpers::vercel_gateway_query(&self.llm.traced_http(), &key, query, url).await
    }

    pub async fn compute_usage_stats(&self) -> Result<mio_model::UsageStats, String> {
        self.db
            .run_blocking(|db| db.compute_usage_stats())
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn compute_storage_stats(&self) -> Result<mio_model::StorageStats, String> {
        let media = self.media.storage_summary();
        let (doc_count, doc_bytes) = self.attachments.storage_totals();
        self.db
            .run_blocking(move |db| {
                db.compute_storage_stats(media.count, media.local_bytes, doc_count, doc_bytes)
            })
            .await
            .map_err(|e| e.to_string())
    }

    pub async fn scan_storage_orphans(&self) -> mio_model::OrphanScanReportDto {
        let data_dir = self.data_dir.clone();
        let db = self.db.clone();
        let attachments = self.attachments.clone();
        tokio::task::spawn_blocking(move || {
            node_helpers::scan_storage_orphans(
                &data_dir,
                |p| attachments.is_retained(p) || db.is_attachment_referenced(p).unwrap_or(false),
                |sid| db.get_session(sid).ok().flatten().is_some(),
            )
        })
        .await
        .unwrap_or_default()
    }

    pub async fn clean_storage_orphans(
        &self,
        categories: Vec<String>,
    ) -> mio_model::OrphanCleanResultDto {
        let data_dir = self.data_dir.clone();
        let db = self.db.clone();
        let attachments = self.attachments.clone();
        tokio::task::spawn_blocking(move || {
            node_helpers::clean_storage_orphans(
                &data_dir,
                &categories,
                |p| attachments.is_retained(p) || db.is_attachment_referenced(p).unwrap_or(false),
                |sid| db.get_session(sid).ok().flatten().is_some(),
            )
        })
        .await
        .unwrap_or_default()
    }

    pub async fn sweep_attachment_orphans(&self, keep_younger_than_ms: i64) -> i32 {
        let attachments = self.attachments.clone();
        let db = self.db.clone();
        tokio::task::spawn_blocking(move || {
            attachments.sweep_orphans(keep_younger_than_ms, |p| {
                db.is_attachment_referenced(p).unwrap_or(false)
            })
        })
        .await
        .unwrap_or(0)
    }

    pub fn active_automation_runs(&self) -> Vec<mio_model::ActiveBackgroundRunDto> {
        let runs = self.runs();
        let tasks = self.automations.list();
        runs.into_iter()
            .filter(|r| r.state == "RUNNING" && r.source == mio_model::RunSource::Schedule)
            .map(|r| {
                let title = self
                    .automations
                    .active_title_for(&r.session_id)
                    .or_else(|| {
                        tasks
                            .iter()
                            .find(|t| t.anchor_id == r.session_id)
                            .map(|t| t.title.clone())
                    })
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or_else(|| "自动化任务".to_string());
                mio_model::ActiveBackgroundRunDto {
                    run_id: r.run_id,
                    session_id: r.session_id,
                    title,
                    started_at: r.started_at,
                }
            })
            .collect()
    }

    pub fn tool_catalog(&self) -> Vec<mio_model::ToolDefinitionDto> {
        let overrides = self.tool_descriptions.all();
        let mut catalog = self.tools.catalog(&overrides);
        catalog.extend(crate::plugin_bridge::plugin_tool_catalog(&self.plugins));
        catalog.extend(self.mcp_runtime.snapshot().cached_tools);
        catalog
    }

    pub async fn invoke_plugin_handler(
        &self,
        plugin_dir: &Path,
        entry_rel: &str,
        handler: &str,
        args: &serde_json::Map<String, serde_json::Value>,
        config: &serde_json::Value,
    ) -> Result<String, String> {
        let plugin_id = plugin_dir
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("unknown");
        let perms = self
            .plugins
            .list()
            .into_iter()
            .find_map(|p| {
                p.manifest
                    .filter(|m| m.id == plugin_id)
                    .map(|m| m.permissions)
            })
            .unwrap_or_default();
        crate::plugin_bridge::invoke_plugin_with_tracking(
            &self.plugins,
            &self.plugin_runtime.quickjs,
            plugin_id,
            &perms,
            plugin_dir,
            entry_rel,
            handler,
            args,
            config,
            None,
        )
        .await
    }

    /// 派发隔离子代理会话：支持 `require_result` 同步等待回执与父会话停止级联取消。
    pub async fn dispatch_subagent(
        &self,
        req: SubagentDispatchDto,
    ) -> Result<SubagentSnapshot, String> {
        let parent_id = req.parent_session_id.clone();
        let parent_opt = self
            .db
            .run_blocking(move |d| d.get_session(&parent_id))
            .await
            .map_err(|e| e.to_string())?;
        let parent_depth = parent_opt.as_ref().map(|s| s.depth).unwrap_or(0);
        if parent_depth >= MAX_SUBAGENT_DEPTH {
            return Err(format!("子代理嵌套深度超过上限（{MAX_SUBAGENT_DEPTH}）。"));
        }
        self.subagents.check_dispatch_capacity(&req.parent_session_id)?;

        let model_id = req
            .model_id
            .clone()
            .filter(|s| !s.trim().is_empty())
            .or_else(|| parent_opt.as_ref().and_then(|s| s.model_id.clone()));
        let assistant_id = parent_opt
            .as_ref()
            .map(|s| s.assistant_id.clone())
            .unwrap_or_default();
        let now = now_epoch_ms();
        let child_id = Uuid::new_v4().to_string();
        let agent_id = Uuid::new_v4().to_string();
        let (worktree_lease, config) = crate::agent_tools::prepare_subagent_worktree(
            self,
            req.isolation.as_deref(),
            parent_opt.as_ref().and_then(|s| s.config.as_ref()),
            &agent_id,
        )
        .await?;
        let child_session = ChatSession {
            id: child_id.clone(),
            title: if req.title.trim().is_empty() {
                "子代理任务".to_string()
            } else {
                req.title.trim().to_string()
            },
            assistant_id,
            model_id,
            created_at: now,
            updated_at: now,
            pinned: false,
            parent_session_id: Some(req.parent_session_id.clone()),
            origin_message_id: None,
            config,
            session_type: SessionType::Subagent,
            depth: parent_depth + 1,
            dispatched_by_automation: false,
        };
        let to_save = child_session.clone();
        self.db
            .run_blocking(move |d| d.upsert_session(&to_save))
            .await
            .map_err(|e| e.to_string())?;

        // 严格继承父会话权限并支持 permission_mode 只收不放，避免父 FULL 派子代理落回 GUARDED 导致审批死锁
        let parent_perm = self.permission_state(&req.parent_session_id).await.mode;
        let child_perm = narrow_permission(parent_perm, req.permission_mode.as_deref());
        self.interactions
            .set_permission_direct(&child_id, child_perm);
        let cid_perm = child_id.clone();
        let _ = self
            .db
            .run_blocking(move |d| d.set_session_permission(&cid_perm, child_perm, None))
            .await;

        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::SESSIONS.to_string(),
            id: Some(child_id.clone()),
            reply_id: None,
            message: None,
            versions: None,
        });
        let _ = self.events_tx.send(ServerEvent::Invalidate {
            scope: invalidate_scopes::BACKGROUND_JOBS.to_string(),
            id: Some(req.parent_session_id.clone()),
            reply_id: None,
            message: None,
            versions: None,
        });

        let cancel = CancellationToken::new();
        let snap = self.subagents.register_running(
            agent_id.clone(),
            req.parent_session_id.clone(),
            child_id.clone(),
            child_session.title.clone(),
            req.require_result,
            cancel.clone(),
        );
        let subagent_port = format!("subagent.{agent_id}");
        let subagent_title = child_session.title.clone();
        let subagent_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::SUBAGENT,
            format!("委派子代理 · {subagent_title}"),
            FlowMeta {
                session_id: Some(&req.parent_session_id),
                run_id: Some(&agent_id),
                from_port: Some(flow_ports::TOOLS_EXEC),
                to_port: Some(&subagent_port),
                sub_target: Some(&subagent_port),
                detail: Some(&subagent_title),
                ..FlowMeta::default()
            },
        );

        let mut events_rx = self.events_tx.subscribe();
        let actor = self.ensure_session_actor(&child_id).await;
        let (reply_tx, reply_rx) = tokio::sync::oneshot::channel();
        actor
            .send(crate::actor::SessionCommand::Send {
                parts: vec![ChatMessagePart::Text {
                    content: req.prompt,
                }],
                source: "subagent".to_string(),
                request_id: None,
                max_steps: req.max_steps,
                reply: reply_tx,
            })
            .await
            .map_err(|_| "子代理会话 Actor 不可用".to_string())?;
        let _ = reply_rx.await.map_err(|_| "子代理会话调度通道已关闭".to_string())??;

        self.hooks
            .emit(HookEvent::SubagentStart {
                parent_session_id: req.parent_session_id.clone(),
                child_session_id: child_id.clone(),
                agent_id: agent_id.clone(),
            })
            .await;

        let kernel_bg = self.clone();
        let parent_bg = req.parent_session_id.clone();
        let agent_bg = agent_id.clone();
        let child_bg = child_id.clone();
        let cancel_bg = cancel.clone();
        let port_bg = subagent_port.clone();
        let title_bg = subagent_title.clone();

        let monitor = async move {
            let terminal_kind = tokio::select! {
                biased;
                _ = cancel_bg.cancelled() => {
                    let _ = kernel_bg.stop_session(&child_bg).await;
                    mio_model::terminal_kind::CANCELLED.to_string()
                }
                kind = async {
                    loop {
                        match events_rx.recv().await {
                            Ok(ServerEvent::Terminal { session_id, kind, .. }) if session_id == child_bg => {
                                break kind;
                            }
                            Ok(_) => {}
                            Err(broadcast::error::RecvError::Lagged(_)) => {
                                if !kernel_bg.is_session_running(&child_bg).await {
                                    break mio_model::terminal_kind::COMPLETED.to_string();
                                }
                            }
                            Err(broadcast::error::RecvError::Closed) => break mio_model::terminal_kind::FAILED.to_string(),
                        }
                    }
                } => kind,
            };

            kernel_bg
                .hooks
                .emit(HookEvent::SubagentEnd {
                    parent_session_id: parent_bg.clone(),
                    child_session_id: child_bg.clone(),
                    agent_id: agent_bg.clone(),
                    status: terminal_kind.clone(),
                })
                .await;
            let summary = {
                let cid = child_bg.clone();
                kernel_bg
                    .db
                    .run_blocking(move |d| d.get_timeline(&cid))
                    .await
                    .ok()
                    .and_then(|tl| {
                        tl.messages
                            .into_iter()
                            .rev()
                            .find(|m| m.role == ChatRole::Assistant)
                            .map(|m| {
                                m.parts
                                    .into_iter()
                                    .filter_map(|p| match p {
                                        ChatMessagePart::Text { content } => Some(content),
                                        _ => None,
                                    })
                                    .collect::<Vec<_>>()
                                    .join("\n")
                            })
                    })
            };
            let summary =
                crate::agent_tools::finalize_subagent_worktree(worktree_lease, summary).await;
            let summary_bytes = summary.as_ref().map(|s| s.len() as i64);

            let status = match terminal_kind.to_ascii_uppercase().as_str() {
                "COMPLETED" => {
                    subagent_flow.finish_ok(
                        Some(&format!("子代理完成 · {title_bg}")),
                        summary_bytes,
                        None,
                    );
                    SubagentStatus::Completed
                }
                "CANCELLED" | "INTERRUPTED" => {
                    subagent_flow.finish(
                        flow_phase::CANCELLED,
                        Some(&format!("子代理取消 · {title_bg}")),
                        summary_bytes,
                        None,
                        None,
                    );
                    SubagentStatus::Aborted
                }
                _ => {
                    subagent_flow.finish_err(
                        Some(&format!("子代理失败 · {title_bg}")),
                        &terminal_kind,
                    );
                    SubagentStatus::Failed
                }
            };
            kernel_bg.trace.flow.emit_meta(
                flow_modules::SUBAGENT,
                flow_modules::TOOLS,
                format!("子代理回执 · {title_bg}"),
                match status {
                    SubagentStatus::Completed => flow_phase::OK,
                    SubagentStatus::Aborted => flow_phase::CANCELLED,
                    _ => flow_phase::ERROR,
                },
                FlowMeta {
                    session_id: Some(&parent_bg),
                    run_id: Some(&agent_bg),
                    from_port: Some(&port_bg),
                    to_port: Some(flow_ports::TOOLS_SUBAGENT_RESULT),
                    sub_target: Some(&port_bg),
                    bytes: summary_bytes,
                    duration_ms: Some(0),
                    detail: summary.as_deref(),
                    ..FlowMeta::default()
                },
            );
            kernel_bg.subagents.mark_terminal(&agent_bg, status, summary);
            let _ = kernel_bg.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::SESSIONS.to_string(),
                id: Some(child_bg.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
            let _ = kernel_bg.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::BACKGROUND_JOBS.to_string(),
                id: Some(parent_bg.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
        };

        if req.require_result {
            monitor.await;
            Ok(self.subagents.get(&agent_id).unwrap_or(snap))
        } else {
            tokio::spawn(monitor);
            Ok(snap)
        }
    }

    /// 触发指定自动化任务：完整落实 `cancel_on_job_id`、`execution`（CHILD / SESSION_WAKE / INJECT）、
    /// `model_id`/`preset_id`/`tool_groups`/`binding_overrides` 配置合并与 `action`。
    pub async fn trigger_automation(
        &self,
        task_id: &str,
        override_session_id: Option<String>,
    ) -> Result<String, String> {
        self.automations.check_dispatch_slot(task_id)?;
        let mut task = self.automations.get(task_id).ok_or_else(|| format!("自动化任务 '{task_id}' 不存在。"))?;

        if let Some(watch_job) = task
            .cancel_on_job_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
        {
            let still_running = self
                .processes
                .snapshot_jobs()
                .iter()
                .any(|j| j.id == watch_job && j.state == "RUNNING");
            if !still_running {
                task.enabled = false;
                let _ = self.automations.upsert(task);
                let _ = self.events_tx.send(ServerEvent::Invalidate {
                    scope: invalidate_scopes::AUTOMATIONS.to_string(),
                    id: Some(task_id.to_string()),
                    reply_id: None,
                    message: None,
                    versions: None,
                });
                return Err(format!("关联后台任务 '{watch_job}' 已结束，自动化任务已自动停用。"));
            }
        }

        let prompt_text = if !task.prompt.trim().is_empty() {
            task.prompt.clone()
        } else if task.action == mio_model::AutomationAction::StoryScene {
            format!(
                "请根据近期对话与剧情配方，推进或总结当前剧情场景（{}）。",
                task.title
            )
        } else {
            task.title.clone()
        };
        if prompt_text.trim().is_empty() {
            return Err("自动化任务提示词不能为空。".to_string());
        }

        let anchor_sid = override_session_id
            .filter(|s| !s.trim().is_empty())
            .or_else(|| {
                (task.anchor_type.eq_ignore_ascii_case("SESSION")
                    && !task.anchor_id.trim().is_empty())
                .then_some(task.anchor_id.clone())
            });

        let base_sid = anchor_sid.clone();
        let task_for_cfg = task.clone();
        let merged_cfg = self
            .db
            .run_blocking(move |d| {
                let mut cfg = d.get_global_config().unwrap_or_else(|_| serde_json::json!({}));
                if let Some(ref sid) = base_sid {
                    if let Ok(Some(scfg)) = d.get_session_config(sid) {
                        if let (Some(base), Some(ov)) = (cfg.as_object_mut(), scfg.as_object()) {
                            for (k, v) in ov {
                                base.insert(k.clone(), v.clone());
                            }
                        }
                    }
                }
                if let Some(base) = cfg.as_object_mut() {
                    if let Some(fields) = task_for_cfg
                        .binding_overrides
                        .get("fields")
                        .and_then(|v| v.as_object())
                    {
                        for (k, v) in fields {
                            base.insert(k.clone(), v.clone());
                        }
                    }
                    if !task_for_cfg.model_id.trim().is_empty() {
                        base.insert(
                            "chatModelId".to_string(),
                            serde_json::json!(task_for_cfg.model_id.trim()),
                        );
                    }
                    if !task_for_cfg.preset_id.trim().is_empty() {
                        base.insert(
                            "presetId".to_string(),
                            serde_json::json!(task_for_cfg.preset_id.trim()),
                        );
                    }
                    if !task_for_cfg.tool_groups.is_empty() {
                        base.insert(
                            "localTools".to_string(),
                            serde_json::json!(task_for_cfg.tool_groups),
                        );
                    }
                }
                Ok(cfg)
            })
            .await
            .unwrap_or_else(|_| serde_json::json!({}));

        let effective_model = merged_cfg
            .get("chatModelId")
            .and_then(|v| v.as_str())
            .filter(|s| !s.trim().is_empty())
            .map(ToOwned::to_owned);

        let create_child_session = |parent_id: Option<String>, cfg: serde_json::Value| {
            let now = now_epoch_ms();
            let session_type = if parent_id.is_some() {
                SessionType::Subagent
            } else {
                SessionType::Main
            };
            ChatSession {
                id: Uuid::new_v4().to_string(),
                title: format!("自动任务 · {}", task.title),
                assistant_id: String::new(),
                model_id: effective_model.clone(),
                created_at: now,
                updated_at: now,
                pinned: false,
                parent_session_id: parent_id,
                origin_message_id: None,
                config: Some(cfg),
                session_type,
                depth: 0,
                dispatched_by_automation: true,
            }
        };

        let session_id = match task.execution {
            mio_model::ExecutionKind::Child => {
                let s = create_child_session(anchor_sid.clone(), merged_cfg);
                let to_save = s.clone();
                self.db
                    .run_blocking(move |d| d.upsert_session(&to_save))
                    .await
                    .map_err(|e| e.to_string())?;
                s.id
            }
            mio_model::ExecutionKind::SessionWake | mio_model::ExecutionKind::Inject => {
                match anchor_sid {
                    Some(sid) => {
                        let check_sid = sid.clone();
                        let exists = self
                            .db
                            .run_blocking(move |d| d.get_session(&check_sid))
                            .await
                            .map_err(|e| e.to_string())?
                            .is_some();
                        if !exists {
                            let err = format!("自动化目标会话 '{sid}' 不存在。");
                            self.automations
                                .record_outcome(task_id, Some(&sid), Some(err.clone()));
                            return Err(err);
                        }
                        sid
                    }
                    None => {
                        let s = create_child_session(None, merged_cfg);
                        let to_save = s.clone();
                        self.db
                            .run_blocking(move |d| d.upsert_session(&to_save))
                            .await
                            .map_err(|e| e.to_string())?;
                        s.id
                    }
                }
            }
        };

        self.trace.flow.emit_instant(
            mio_model::flow_modules::SUBAGENT,
            mio_model::flow_modules::INBOX,
            format!("自动化唤醒 · {}", task.title),
            mio_model::flow_phase::OK,
            Some(&session_id),
            None,
            Some("automation"),
            None,
            None,
            Some(0),
            None,
        );

        let parts = vec![ChatMessagePart::Text {
            content: prompt_text,
        }];
        self.automations.register_active_task_run(task_id, &session_id, &task.title);

        if task.execution == mio_model::ExecutionKind::Inject
            && self
                .enqueue_steer(&session_id, parts.clone(), message_source::SCHEDULE)
                .await
        {
            self.automations
                .record_outcome(task_id, Some(&session_id), None);
            return Ok(session_id);
        }

        match self
            .send_chat(
                Some(session_id.clone()),
                &NewChatDto::default(),
                parts,
                message_source::SCHEDULE,
            )
            .await
        {
            Ok((sid, _)) => {
                self.automations.record_outcome(task_id, Some(&sid), None);
                Ok(sid)
            }
            Err(e) => {
                self.automations.clear_active_run(&session_id);
                self.automations
                    .record_outcome(task_id, Some(&session_id), Some(e.clone()));
                Err(e)
            }
        }
    }

    /// 启动后台 Cron / 定时自动化与轮次触发（ROUNDS）调度协程。
    pub fn spawn_automation_scheduler(&self) {
        let kernel = self.clone();
        tokio::spawn(async move {
            let mut ticker = tokio::time::interval(std::time::Duration::from_secs(5));
            loop {
                ticker.tick().await;
                let due = kernel.automations.claim_due(now_epoch_ms());
                for task in due {
                    let _ = kernel.events_tx.send(ServerEvent::Invalidate {
                        scope: invalidate_scopes::AUTOMATIONS.to_string(),
                        id: Some(task.id.clone()),
                        reply_id: None,
                        message: None,
                        versions: None,
                    });
                    let k = kernel.clone();
                    tokio::spawn(async move {
                        let _ = k.trigger_automation(&task.id, None).await;
                    });
                }
            }
        });
        if let Some(mut rx) = self.round_auto_rx.lock().ok().and_then(|mut g| g.take()) {
            let kernel_r = self.clone();
            tokio::spawn(async move {
                while let Some((task_id, session_id)) = rx.recv().await {
                    let k = kernel_r.clone();
                    tokio::spawn(async move {
                        let _ = k.trigger_automation(&task_id, Some(session_id)).await;
                    });
                }
            });
        }
    }
}

fn narrow_permission(
    parent: SessionPermission,
    requested: Option<&str>,
) -> SessionPermission {
    let rank = |p: SessionPermission| -> u8 {
        match p {
            SessionPermission::Plan => 0,
            SessionPermission::Guarded => 1,
            SessionPermission::Full => 2,
        }
    };
    let req_perm = match requested
        .map(str::trim)
        .map(str::to_ascii_lowercase)
        .as_deref()
    {
        Some("plan") => Some(SessionPermission::Plan),
        Some("guarded") => Some(SessionPermission::Guarded),
        Some("full") => Some(SessionPermission::Full),
        _ => None,
    };
    match req_perm {
        Some(r) if rank(r) < rank(parent) => r,
        _ => parent,
    }
}
