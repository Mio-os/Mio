//! `AgentKernel` 节点运维、外联探测、插件沙箱与自动化调度实现。

use crate::node_helpers;
use crate::runner::now_epoch_ms;
use crate::AgentKernel;
use mio_model::{
    invalidate_scopes, message_source, ChatMessagePart, ChatSession, NewChatDto, ServerEvent,
    SessionType,
};
use std::path::Path;
use uuid::Uuid;

impl AgentKernel {
    pub async fn refresh_mcp_catalog(&self, server_ids: &[String]) -> Vec<mio_model::ToolDefinitionDto> {
        let mut servers = self
            .db
            .run_blocking(|db| db.list_mcp_servers())
            .await
            .unwrap_or_default();
        let plugins = self.plugins.clone();
        if let Ok(plugin_servers) =
            tokio::task::spawn_blocking(move || plugins.enabled_plugin_mcp_servers()).await
        {
            servers.extend(plugin_servers);
        }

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
        let media = self.media.clone();
        let attachments = self.attachments.clone();
        self.db
            .run_blocking(move |db| {
                let media_sum = media.storage_summary();
                let (doc_count, doc_bytes) = attachments.storage_totals();
                db.compute_storage_stats(media_sum.count, media_sum.local_bytes, doc_count, doc_bytes)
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
        let tasks = self.automations.list_all();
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

    /// 统一聚合后台任务快照（Shell 进程 + 后台视频任务 + ComfyUI 绘图任务，1:1 对齐 JVM `BackgroundJobRegistry`）。
    pub fn snapshot_all_background_jobs(&self) -> Vec<mio_model::BackgroundJobSnapshotDto> {
        let mut jobs = self.processes.snapshot_jobs();
        for vt in self.creation_profiles.list_video_tasks() {
            let state_str = crate::job_goal_tools::video_phase_state(&vt.phase);
            let finished_at = (state_str != "running").then_some(vt.updated);
            let title = if vt.prompt.trim().is_empty() {
                format!("视频生成 · {}", vt.profile_name)
            } else {
                vt.prompt.chars().take(48).collect()
            };
            jobs.push(mio_model::BackgroundJobSnapshotDto {
                id: vt.id,
                env_id: "media".to_string(),
                command: format!("video:{}", vt.profile_name),
                state: state_str.to_string(),
                started_at: vt.updated,
                finished_at,
                exit: None,
                error: (state_str == "failed").then(|| vt.detail.clone()),
                kind: "MEDIA".to_string(),
                title,
                session_id: (!vt.owner.trim().is_empty()).then_some(vt.owner),
                summary: if vt.detail.is_empty() {
                    vt.phase
                } else {
                    vt.detail
                },
                artifacts: Vec::new(),
                cancel_action: "STOP_TRACKING".to_string(),
            });
        }
        for cj in self.creation_profiles.list_comfy_jobs() {
            let state_str = crate::job_goal_tools::comfy_job_state(&cj.state);
            jobs.push(mio_model::BackgroundJobSnapshotDto {
                id: cj.id,
                env_id: "media".to_string(),
                command: "comfyui".to_string(),
                state: state_str.to_string(),
                started_at: 0,
                finished_at: None,
                exit: None,
                error: (state_str == "failed").then(|| cj.detail.clone()),
                kind: "MEDIA".to_string(),
                title: "ComfyUI 图像任务".to_string(),
                session_id: (!cj.owner.trim().is_empty()).then_some(cj.owner),
                summary: if cj.detail.is_empty() {
                    cj.state
                } else {
                    cj.detail
                },
                artifacts: cj
                    .image
                    .into_iter()
                    .map(|uri| mio_model::JobArtifactDto {
                        kind: "image".to_string(),
                        uri,
                        label: "生成图片".to_string(),
                    })
                    .collect(),
                cancel_action: "UNSUPPORTED".to_string(),
            });
        }
        jobs.sort_by_key(|j| std::cmp::Reverse(j.started_at));
        jobs
    }

    pub fn read_any_background_job_output(&self, id: &str) -> String {
        let shell = self.processes.read_job_output(id);
        if !shell.is_empty() {
            return shell;
        }
        if let Some(vt) = self.creation_profiles.get_video_task(id) {
            return format!("[{}] {}", vt.phase, vt.detail);
        }
        if let Some(cj) = self
            .creation_profiles
            .list_comfy_jobs()
            .into_iter()
            .find(|j| j.id == id)
        {
            return format!("[{}] {}", cj.state, cj.detail);
        }
        String::new()
    }

    pub fn cancel_any_background_job(&self, id: &str) -> bool {
        if self.processes.cancel_job(id) {
            return true;
        }
        self.creation_profiles.stop_video_task(id)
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
        let plugin_id_owned = plugin_id.to_string();
        let plugins = self.plugins.clone();
        let perms = tokio::task::spawn_blocking(move || {
            plugins
                .list()
                .into_iter()
                .find_map(|p| {
                    p.manifest
                        .filter(|m| m.id == plugin_id_owned)
                        .map(|m| m.permissions)
                })
                .unwrap_or_default()
        })
        .await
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
            tokio_util::sync::CancellationToken::new(),
        )
        .await
    }

    /// 触发指定自动化任务：完整落实 `cancel_on_job_id`、`execution`（CHILD / SESSION_WAKE / INJECT）、
    /// `model_id`/`preset_id`/`tool_groups`/`binding_overrides` 配置合并与 `action`。
    pub async fn trigger_automation(
        &self,
        task_id: &str,
        override_session_id: Option<String>,
    ) -> Result<String, String> {
        self.trigger_automation_with_guard(task_id, override_session_id, None)
            .await
    }

    pub(crate) async fn trigger_automation_with_guard(
        &self,
        task_id: &str,
        override_session_id: Option<String>,
        preclaimed_guard: Option<crate::automation::AutomationRunGuard>,
    ) -> Result<String, String> {
        let mut task = self
            .automations
            .get_internal(task_id)
            .ok_or_else(|| format!("自动化任务 '{task_id}' 不存在。"))?;
        let mut active_guard = match preclaimed_guard {
            Some(g) => g,
            None => self.automations.try_claim_slot(
                task_id,
                &format!("pending:{task_id}:{}", Uuid::new_v4()),
                &task.title,
            )?,
        };

        if let Some(watch_job) = task
            .cancel_on_job_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
        {
            let still_running = self
                .snapshot_all_background_jobs()
                .iter()
                .any(|j| j.id == watch_job && j.state.eq_ignore_ascii_case("running"));
            if !still_running {
                task.enabled = false;
                let _ = self.automations.upsert_internal(task);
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

        let mut task_override_map = serde_json::Map::new();
        if let Some(fields) = task
            .binding_overrides
            .get("fields")
            .and_then(serde_json::Value::as_object)
        {
            for (k, v) in fields {
                if !v.is_null() {
                    task_override_map.insert(k.clone(), v.clone());
                }
            }
        }
        if !task.model_id.trim().is_empty() {
            task_override_map.insert(
                "chatModelId".to_string(),
                serde_json::json!(task.model_id.trim()),
            );
        }
        if !task.preset_id.trim().is_empty() {
            task_override_map.insert(
                "presetId".to_string(),
                serde_json::json!(task.preset_id.trim()),
            );
        }
        if !task.tool_groups.is_empty() {
            task_override_map.insert(
                "localTools".to_string(),
                serde_json::json!(task.tool_groups),
            );
        }
        let turn_override = (!task_override_map.is_empty())
            .then_some(serde_json::Value::Object(task_override_map));

        let base_sid = anchor_sid.clone();
        let ov_for_merge = turn_override.clone();
        let merged_cfg = self
            .db
            .run_blocking(move |d| {
                let mut eff = crate::effective_config::EffectiveSessionConfig::load_sync(
                    d,
                    base_sid.as_deref().unwrap_or(""),
                )?;
                if let Some(ref ov) = ov_for_merge {
                    eff.apply_overlay(ov);
                }
                Ok(eff.into_value())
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

        if task.execution == mio_model::ExecutionKind::Inject
            && self
                .enqueue_steer(&session_id, parts.clone(), message_source::SCHEDULE)
                .await
        {
            // Inject 仅将提示词插话进既有运行回合（非独立 Schedule Run），此时仅按自身 task_id 释放占位，绝不干扰同会话其他任务
            drop(active_guard);
            self.automations
                .record_outcome(task_id, Some(&session_id), None);
            return Ok(session_id);
        }

        active_guard.rebind_session(&session_id);

        match self
            .send_chat_with_config_override(
                Some(session_id.clone()),
                &NewChatDto::default(),
                parts,
                message_source::SCHEDULE,
                turn_override,
                Some(task_id.to_string()),
            )
            .await
        {
            Ok((sid, _)) => {
                active_guard.disarm();
                self.automations.record_outcome(task_id, Some(&sid), None);
                Ok(sid)
            }
            Err(e) => {
                drop(active_guard);
                self.automations
                    .record_outcome(task_id, Some(&session_id), Some(e.clone()));
                Err(e)
            }
        }
    }

    /// 启动后台 Cron / 定时自动化、轮次触发（ROUNDS）与后台作业异步完成回执总线。
    pub fn spawn_automation_scheduler(&self) {
        self.spawn_background_receipt_dispatcher();
        let kernel = self.clone();
        tokio::spawn(async move {
            let mut ticker = tokio::time::interval(std::time::Duration::from_secs(5));
            loop {
                ticker.tick().await;
                let due = kernel.automations.claim_due_with_guards(now_epoch_ms());
                for (task, guard) in due {
                    let _ = kernel.events_tx.send(ServerEvent::Invalidate {
                        scope: invalidate_scopes::AUTOMATIONS.to_string(),
                        id: Some(task.id.clone()),
                        reply_id: None,
                        message: None,
                        versions: None,
                    });
                    let k = kernel.clone();
                    tokio::spawn(async move {
                        if let Err(err) = k
                            .trigger_automation_with_guard(&task.id, None, Some(guard))
                            .await
                        {
                            tracing::warn!(
                                task_id = %task.id,
                                error = %err,
                                "定时自动化任务派发失败"
                            );
                        }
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
                        if let Err(err) = k.trigger_automation(&task_id, Some(session_id.clone())).await {
                            tracing::warn!(
                                task_id = %task_id,
                                session_id = %session_id,
                                error = %err,
                                "轮次触发自动化任务派发失败"
                            );
                        }
                    });
                }
            });
        }
        // 子代理卡顿看护后台巡检（每 30 秒检查一次；人工审批/问答期间暂停计时）
        let kernel_stall = self.clone();
        tokio::spawn(async move {
            let mut ticker = tokio::time::interval(std::time::Duration::from_secs(30));
            loop {
                ticker.tick().await;
                let notices = kernel_stall
                    .subagent_stalls
                    .poll_stalled(now_epoch_ms(), |child_sid| {
                        let (approvals, questions) =
                            kernel_stall.interactions.snapshot_interactions(child_sid);
                        !approvals.is_empty() || !questions.is_empty()
                    });
                for notice in notices {
                    let msg = format!(
                        "[子代理卡顿提醒] 子代理「{}」（agent_id={}，child_session_id={}）已连续 {} 分钟无新进展，可调用 agent_list / agent_send / agent_interrupt 检查或干预。",
                        notice.title, notice.agent_id, notice.child_session_id, notice.elapsed_minutes
                    );
                    kernel_stall
                        .deliver_subagent_receipt(
                            &notice.parent_session_id,
                            format!("stall:{}:{}", notice.agent_id, notice.stage),
                            msg,
                        )
                        .await;
                }
            }
        });
    }
}
