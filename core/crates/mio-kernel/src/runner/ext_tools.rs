//! 外部扩展工具（插件工具 + MCP 工具）目录拼装与审批执行桥。

use super::ports::DbChatPorts;
use super::tool_exec::run_with_outer_timeout;
use crate::plugin_bridge::{
    effective_plugin_tool_access, find_plugin_tool, invoke_plugin_with_tracking,
    plugin_tool_catalog,
};
use mio_agent::{AgentLoopError, HookEvent};
use mio_llm::{ToolCall, ToolDefinition};
use mio_model::{classify_tool_port, flow_modules, flow_ports, ToolAccess};
use mio_session::FlowMeta;
use mio_tools::{
    resolve_tool_visibility, tool_invalidate_scopes, ToolAccessPolicy, ToolExposureTier,
    ToolResult, ToolSourceKind, ToolVisibilityCandidate, ToolVisibilityPlan,
};
use serde_json::{Map, Value};
use std::collections::HashMap;
use std::path::Path;
use tokio_util::sync::CancellationToken;

impl DbChatPorts {
    /// 单一真相源计算当前步对模型暴露的 `tools[]` 定义列表与自动延迟计划（覆盖内置 + 插件 + MCP）。
    pub(super) async fn resolve_active_tools_and_plan(
        &self,
    ) -> (Vec<ToolDefinition>, ToolVisibilityPlan) {
        let overrides = self.tool_descriptions.all();
        let revealed = self.tool_reveal.revealed(&self.spec.session_id);
        let policy = ToolAccessPolicy::for_session(self.local_tools.clone(), revealed);

        let local_metas = self.tools.catalog_metas();
        let plugins = self.plugins.clone();
        let (plugin_dtos, plugin_mcp_servers) = tokio::task::spawn_blocking(move || {
            let tools = plugin_tool_catalog(&plugins);
            let servers = plugins.enabled_plugin_mcp_servers();
            (tools, servers)
        })
        .await
        .unwrap_or_default();
        let db_servers = self.db.run_blocking(|d| d.list_mcp_servers()).await;
        let enabled_mcp_servers = enabled_mcp_server_allowlist(db_servers, plugin_mcp_servers);
        let mcp_dtos = filter_enabled_mcp_dtos(
            self.mcp_runtime.snapshot().cached_tools,
            &enabled_mcp_servers,
        );

        let mut candidates: Vec<ToolVisibilityCandidate<'_>> =
            Vec::with_capacity(local_metas.len() + plugin_dtos.len() + mcp_dtos.len());
        for (name, meta) in &local_metas {
            candidates.push(ToolVisibilityCandidate {
                name: name.as_str(),
                group_id: meta.group_id.as_str(),
                source: ToolSourceKind::from_catalog_source(&meta.source),
                tier: meta.exposure_tier,
            });
        }
        for dto in &plugin_dtos {
            candidates.push(ToolVisibilityCandidate {
                name: dto.name.as_str(),
                group_id: dto.group.as_str(),
                source: ToolSourceKind::Plugin,
                tier: ToolExposureTier::Deferred,
            });
        }
        for dto in &mcp_dtos {
            candidates.push(ToolVisibilityCandidate {
                name: dto.name.as_str(),
                group_id: dto.group.as_str(),
                source: ToolSourceKind::Mcp,
                tier: ToolExposureTier::Deferred,
            });
        }

        let plan = resolve_tool_visibility(&candidates, &policy);
        let mut ext_defs: HashMap<String, ToolDefinition> =
            HashMap::with_capacity(plugin_dtos.len() + mcp_dtos.len());
        for dto in plugin_dtos.into_iter().chain(mcp_dtos) {
            ext_defs.entry(dto.name.clone()).or_insert_with(|| {
                let description = overrides
                    .get(&dto.name)
                    .filter(|s| !s.trim().is_empty())
                    .cloned()
                    .unwrap_or(dto.description);
                ToolDefinition {
                    name: dto.name,
                    description,
                    input_schema: Value::Object(dto.input_schema),
                }
            });
        }

        let defs = plan
            .exposed_names
            .iter()
            .filter_map(|name| {
                self.tools
                    .definition_with_override(name, &overrides)
                    .or_else(|| ext_defs.remove(name))
            })
            .collect();
        (defs, plan)
    }

    pub(super) async fn active_tool_definitions(&self) -> Vec<ToolDefinition> {
        self.resolve_active_tools_and_plan().await.0
    }

    /// 统一提取尚未发出的成品（工具生图/生视频/内联图片）并与可选文本正文合并发射 `HookEvent::OutputReady`。
    pub(super) async fn emit_unseen_output_ready(&self, step_text: String) {
        if self.parent_session_id.is_some() {
            return;
        }
        let artifacts = self
            .applier
            .lock()
            .map(|a| {
                let parts = a.parts();
                let start = self
                    .scanned_parts_watermark
                    .load(std::sync::atomic::Ordering::Acquire)
                    .min(parts.len());
                let res = super::target::extract_unseen_output_artifacts(
                    &parts[start..],
                    &self.emitted_artifact_refs,
                );
                let next_watermark = super::target::next_artifact_scan_watermark(parts, start);
                self.scanned_parts_watermark
                    .store(next_watermark, std::sync::atomic::Ordering::Release);
                res
            })
            .unwrap_or_else(|_| serde_json::json!([]));
        let has_artifacts = artifacts.as_array().is_some_and(|a| !a.is_empty());
        if !step_text.trim().is_empty() || has_artifacts {
            self.hooks
                .emit(mio_agent::HookEvent::OutputReady {
                    session_id: self.spec.session_id.clone(),
                    run_id: self.spec.run_id.clone(),
                    origin_run_id: Some(self.spec.run_id.clone()),
                    output_id: uuid::Uuid::new_v4().to_string(),
                    text: step_text,
                    artifacts,
                })
                .await;
        }
    }

    fn emit_tool_status_patch(&self, call_id: &str, tool_name: &str, status: mio_model::ToolCallStatus) {
        if let Some(p) = self
            .applier
            .lock()
            .expect("applier lock poisoned")
            .set_tool_status(call_id, tool_name, status)
        {
            self.emit_patches(vec![p]);
        }
    }

    /// 当本地内置 `ToolRegistry` 未命中时，按顺序解析并执行「插件工具」或「MCP 工具」。
    pub(super) async fn invoke_external_tool(
        &self,
        call_id: &str,
        tool_name: &str,
        args: &Map<String, Value>,
        cancel: CancellationToken,
    ) -> Result<(ToolResult, Option<mio_model::ToolCallStatus>), AgentLoopError> {
        if cancel.is_cancelled() {
            return Err(AgentLoopError::Cancelled);
        }
        let plugins = self.plugins.clone();
        let name_owned = tool_name.to_string();
        if let Ok(Some((plugin, spec))) =
            tokio::task::spawn_blocking(move || find_plugin_tool(&plugins, &name_owned)).await
        {
            return self
                .invoke_plugin_tool(call_id, &plugin, &spec, args, cancel)
                .await;
        }
        self.invoke_mcp_tool_if_present(call_id, tool_name, args, cancel)
            .await
    }

    async fn invoke_plugin_tool(
        &self,
        call_id: &str,
        plugin: &mio_model::InstalledPluginDto,
        spec: &mio_model::PluginToolSpec,
        args: &Map<String, Value>,
        cancel: CancellationToken,
    ) -> Result<(ToolResult, Option<mio_model::ToolCallStatus>), AgentLoopError> {
        let Some(ref manifest) = plugin.manifest else {
            return Ok((ToolResult::err(format!("插件工具 '{}' 缺少清单信息", spec.name)), None));
        };
        let access = effective_plugin_tool_access(spec.access.as_deref());
        let plugin_port = classify_tool_port(&format!("plugin__{}__{}", manifest.id, spec.name));
        let display = format!(
            "插件({}) {}",
            manifest.name,
            mio_tools::format_compact_approval_display(&spec.name, args)
        );
        let mut guard_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::GUARD,
            format!("权限校验 · {}", spec.name),
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(&plugin_port),
                to_port: Some(flow_ports::GUARD_APPROVAL),
                sub_target: Some("approval"),
                ..FlowMeta::default()
            },
        );
        let approval = match self.check_headless_approval_block(&spec.name, access, None) {
            Err(denied) => Err(denied),
            Ok(()) => {
                if self
                    .interactions
                    .would_wait_for_approval(&self.spec.session_id, access, None)
                {
                    guard_flow.mark_waiting(&format!("等待权限裁决 · {}", spec.name), None);
                    self.emit_tool_status_patch(
                        call_id,
                        &spec.name,
                        mio_model::ToolCallStatus::AwaitingApproval,
                    );
                    self.persist_in_flight_step().await;
                }
                self.interactions
                    .check_and_approve(
                        &self.spec.session_id,
                        &spec.name,
                        access,
                        display,
                        None,
                        cancel.clone(),
                    )
                    .await
            }
        };
        if cancel.is_cancelled() {
            return Err(AgentLoopError::Cancelled);
        }
        if let Err(denied) = approval {
            guard_flow.finish_deny(Some(&format!("拒绝 · {}", spec.name)), &denied);
            return Ok((ToolResult::err(denied), Some(mio_model::ToolCallStatus::Denied)));
        }
        self.emit_tool_status_patch(call_id, &spec.name, mio_model::ToolCallStatus::Running);
        guard_flow.finish_ok(Some(&format!("放行 · {}", spec.name)), None, None);

        let handler = if spec.handler.trim().is_empty() {
            spec.name.as_str()
        } else {
            spec.handler.as_str()
        };
        let plugins = self.plugins.clone();
        let mid_owned = manifest.id.clone();
        let config = tokio::task::spawn_blocking(move || {
            serde_json::to_value(plugins.config_values(&mid_owned))
                .unwrap_or(Value::Object(Map::new()))
        })
        .await
        .unwrap_or(Value::Object(Map::new()));
        let exec_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::RUNTIME,
            format!("执行插件 · {}", spec.name),
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::TOOLS_EXEC),
                to_port: Some(&plugin_port),
                sub_target: Some(&format!("plugin.{}", manifest.id)),
                ..FlowMeta::default()
            },
        );
        let cancel_exec = cancel.clone();
        let fut = async {
            match invoke_plugin_with_tracking(
                &self.plugins,
                &self.plugin_runtime.quickjs,
                &manifest.id,
                &manifest.permissions,
                Path::new(&plugin.dir_path),
                &manifest.entry,
                handler,
                args,
                &config,
                spec.timeout_ms.map(|ms| ms as u64),
                cancel_exec,
            )
            .await
            {
                Ok(out) => ToolResult::ok(out),
                Err(err) => ToolResult::err(format!("插件工具执行失败：{err}")),
            }
        };
        let res = run_with_outer_timeout(&spec.name, fut, &cancel).await?;
        if res.is_error {
            exec_flow.finish_err(Some(&format!("{} 异常", spec.name)), &res.text);
        } else {
            exec_flow.finish_ok(
                Some(&format!("{} 完成", spec.name)),
                Some(res.text.len() as i64),
                None,
            );
        }
        Ok((res, None))
    }

    async fn invoke_mcp_tool_if_present(
        &self,
        call_id: &str,
        tool_name: &str,
        args: &Map<String, Value>,
        cancel: CancellationToken,
    ) -> Result<(ToolResult, Option<mio_model::ToolCallStatus>), AgentLoopError> {
        let candidates: Vec<_> = self
            .mcp_runtime
            .snapshot()
            .cached_tools
            .into_iter()
            .filter(|t| t.name == tool_name)
            .collect();
        let (dto, server) =
            match resolve_enabled_mcp_tool_candidate(&self.db, &self.plugins, candidates).await {
                Ok(Some(pair)) => pair,
                Ok(None) => return Ok((ToolResult::err(format!("未找到工具：{tool_name}")), None)),
                Err(err) => {
                    if cancel.is_cancelled() {
                        return Err(AgentLoopError::Cancelled);
                    }
                    return Ok((ToolResult::err(err), None));
                }
            };
        if cancel.is_cancelled() {
            return Err(AgentLoopError::Cancelled);
        }
        let server_id = server.id.clone();
        let mcp_port = classify_tool_port(&format!("mcp__{server_id}__{tool_name}"));
        let mcp_sub = format!("mcp.{server_id}");
        let display = format!(
            "MCP({server_id}) {}",
            mio_tools::format_compact_approval_display(tool_name, args)
        );
        let mut guard_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::GUARD,
            format!("权限校验 · {tool_name}"),
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(&mcp_port),
                to_port: Some(flow_ports::GUARD_APPROVAL),
                sub_target: Some("approval"),
                ..FlowMeta::default()
            },
        );
        let access = if dto.access == ToolAccess::Read {
            ToolAccess::Unknown
        } else {
            dto.access
        };
        let approval = match self.check_headless_approval_block(tool_name, access, None) {
            Err(denied) => Err(denied),
            Ok(()) => {
                if self
                    .interactions
                    .would_wait_for_approval(&self.spec.session_id, access, None)
                {
                    guard_flow.mark_waiting(&format!("等待权限裁决 · {tool_name}"), None);
                    self.emit_tool_status_patch(
                        call_id,
                        tool_name,
                        mio_model::ToolCallStatus::AwaitingApproval,
                    );
                    self.persist_in_flight_step().await;
                }
                self.interactions
                    .check_and_approve(
                        &self.spec.session_id,
                        tool_name,
                        access,
                        display,
                        None,
                        cancel.clone(),
                    )
                    .await
            }
        };
        if cancel.is_cancelled() {
            return Err(AgentLoopError::Cancelled);
        }
        if let Err(denied) = approval {
            guard_flow.finish_deny(Some(&format!("拒绝 · {tool_name}")), &denied);
            return Ok((ToolResult::err(denied), Some(mio_model::ToolCallStatus::Denied)));
        }
        self.emit_tool_status_patch(call_id, tool_name, mio_model::ToolCallStatus::Running);
        guard_flow.finish_ok(Some(&format!("放行 · {tool_name}")), None, None);
        let exec_flow = self.trace.flow.begin_meta(
            flow_modules::TOOLS,
            flow_modules::RUNTIME,
            format!("执行 MCP · {tool_name}"),
            FlowMeta {
                session_id: Some(&self.spec.session_id),
                parent_session_id: self.parent_session_id.as_deref(),
                run_id: Some(&self.spec.run_id),
                from_port: Some(flow_ports::TOOLS_EXEC),
                to_port: Some(&mcp_port),
                sub_target: Some(&mcp_sub),
                ..FlowMeta::default()
            },
        );
        let cancel_exec = cancel.clone();
        let fut = async {
            match self
                .mcp_runtime
                .call_tool_with_ui(&server, tool_name, args, dto.mcp_ui.as_ref(), Some(cancel_exec))
                .await
            {
                Ok(res) => res,
                Err(err) => ToolResult::err(format!("MCP 工具调用失败：{err}")),
            }
        };
        let res = run_with_outer_timeout(tool_name, fut, &cancel).await?;
        if res.is_error {
            exec_flow.finish_err(Some(&format!("{tool_name} 异常")), &res.text);
        } else {
            exec_flow.finish_ok(
                Some(&format!("{tool_name} 完成")),
                Some(res.text.len() as i64),
                None,
            );
        }
        Ok((res, None))
    }

    /// 首次遇到工作区写/改/补丁/Shell 工具前，按配置开关拍摄 Shadow-Git 代码快照：
    /// 默认关闭（`autoCheckpoints = false`），仅在会话/全局配置显式开启时自动拍，平时零开销。
    pub(super) async fn maybe_capture_turn_checkpoint(&self, step: u32, tool_name: &str) {
        let auto_enabled = self
            .effective_config
            .get("autoCheckpoints")
            .and_then(Value::as_bool)
            .unwrap_or(false);
        if !auto_enabled || !mio_tools::is_workspace_mutating_tool(tool_name) {
            return;
        }
        let Some(mgr) = self.plugin_runtime.shadow_checkpoints.clone() else {
            return;
        };
        if self
            .turn_checkpoint_taken
            .swap(true, std::sync::atomic::Ordering::SeqCst)
        {
            return;
        }
        capture_shadow_checkpoint_best_effort(
            mgr,
            self.spec.session_id.clone(),
            self.workspace_id.clone(),
            self.workspace_root.clone(),
            Some(self.spec.run_id.clone()),
            step,
            tool_name.to_string(),
            Some(self.trace.clone()),
        )
        .await;
    }

    pub(super) async fn emit_tool_after_hooks(&self, call: &ToolCall, tool_result: &ToolResult) {
        self.hooks
            .emit(HookEvent::ToolAfter {
                session_id: self.spec.session_id.clone(),
                run_id: self.spec.run_id.clone(),
                call_id: call.id.clone(),
                tool_name: call.name.clone(),
                is_error: tool_result.is_error,
                output_preview: tool_result.text.chars().take(240).collect(),
            })
            .await;
        if tool_result.is_error {
            self.hooks
                .emit(HookEvent::ToolError {
                    session_id: self.spec.session_id.clone(),
                    run_id: self.spec.run_id.clone(),
                    call_id: call.id.clone(),
                    tool_name: call.name.clone(),
                    error: tool_result.text.clone(),
                })
                .await;
        }
    }

    pub(super) fn record_doom_loop(&self, step: u32, nudged_only: bool, reason: &str) {
        self.trace.record_event_async(
            self.spec.session_id.clone(),
            "turn/doom_loop",
            serde_json::json!({
                "runId": self.spec.run_id,
                "step": step,
                "action": if nudged_only { "nudge" } else { "break" },
                "reason": reason,
            }),
        );
        self.push_live_phase(
            if nudged_only { "RETRYING" } else { "DOOM_LOOP_TRIPPED" },
            Some(reason),
        );
    }

    /// 内置写工具执行成功后统一按声明式 `ToolDescriptor::invalidate_scopes` 广播 `ServerEvent::Invalidate`。
    pub(super) fn emit_tool_mutation_invalidate(
        &self,
        tool_name: &str,
        saved_screenshot: bool,
        is_error: bool,
    ) {
        emit_tool_mutation_invalidate_for(&self.events_tx, tool_name, saved_screenshot, is_error);
    }
}

pub(crate) fn is_saved_screenshot_call(tool_name: &str, args: &Map<String, Value>) -> bool {
    tool_name == "browser_screenshot"
        && args
            .get("save_path")
            .and_then(Value::as_str)
            .is_some_and(|s| !s.trim().is_empty())
}

pub(crate) fn emit_tool_mutation_invalidate_for(
    events_tx: &tokio::sync::broadcast::Sender<mio_model::ServerEvent>,
    tool_name: &str,
    saved_screenshot: bool,
    is_error: bool,
) {
    if is_error {
        return;
    }
    let declared = tool_invalidate_scopes(tool_name);
    for scope in declared {
        let _ = events_tx.send(mio_model::ServerEvent::Invalidate {
            scope: (*scope).to_string(),
            id: None,
            reply_id: None,
            message: None,
            versions: None,
        });
    }
    if saved_screenshot {
        for scope in [
            mio_model::invalidate_scopes::WORKENV,
            mio_model::invalidate_scopes::WORKSPACE,
        ] {
            if !declared.contains(&scope) {
                let _ = events_tx.send(mio_model::ServerEvent::Invalidate {
                    scope: scope.to_string(),
                    id: None,
                    reply_id: None,
                    message: None,
                    versions: None,
                });
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) async fn capture_shadow_checkpoint_best_effort(
    mgr: mio_tools::ShadowGitCheckpointManager,
    session_id: String,
    workspace_id: Option<String>,
    workspace_root: std::path::PathBuf,
    run_id: Option<String>,
    step: u32,
    tool_name: String,
    trace: Option<mio_session::SessionTraceStore>,
) {
    let req = mio_tools::CaptureCheckpointRequest {
        session_id: session_id.clone(),
        workspace_id: workspace_id
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| "default".to_string()),
        workspace_root,
        run_id: run_id.clone(),
        step,
        trigger_tool: tool_name.clone(),
        label: format!("step {step} · before {tool_name}"),
    };
    match tokio::task::spawn_blocking(move || mgr.capture(&req)).await {
        Ok(Ok(cp)) => {
            if let Some(trace) = trace {
                trace.record_event_async(
                    session_id,
                    "workspace/checkpoint",
                    serde_json::json!({
                        "runId": run_id,
                        "step": step,
                        "checkpointId": cp.id,
                        "triggerTool": tool_name,
                        "commitHash": cp.commit_hash,
                        "fileCount": cp.file_count,
                    }),
                );
            }
        }
        Ok(Err(err)) => {
            tracing::debug!(error = %err, "Shadow-Git 自动快照跳过");
        }
        Err(err) => {
            tracing::debug!(error = %err, "Shadow-Git 快照线程异常");
        }
    }
}

pub(crate) fn normalize_mcp_server_id(group: &str) -> &str {
    group.strip_prefix("mcp:").unwrap_or(group)
}

/// 单一真相源解析并校验已启用 MCP 服务（严格 fail-closed：DB 异常/不存在/已禁用一律拒执行，绝不回落陈旧运行时缓存）。
pub(crate) async fn resolve_enabled_mcp_server(
    db: &mio_db::MioDb,
    plugins: &mio_plugin::PluginStore,
    group_or_id: &str,
) -> Result<mio_model::McpServer, String> {
    let server_id = normalize_mcp_server_id(group_or_id).to_string();
    let sid_lookup = server_id.clone();
    let db_server = db
        .run_blocking(move |d| d.get_mcp_server(&sid_lookup))
        .await
        .map_err(|err| {
            tracing::warn!(
                "执行 MCP 工具前读取服务 '{server_id}' 失败（安全闭口拒执行）: {err}"
            );
            format!("MCP 服务 '{server_id}' 状态读取失败，已拒绝执行。")
        })?;
    let server_opt = db_server.or_else(|| {
        plugins
            .enabled_plugin_mcp_servers()
            .into_iter()
            .find(|s| s.id == server_id)
    });
    let Some(server) = server_opt else {
        return Err(format!("MCP 服务 '{server_id}' 不存在。"));
    };
    if !server.enabled {
        return Err(format!("MCP 服务 '{}' 已在全局禁用。", server.name));
    }
    Ok(server)
}

/// 从所有同名已缓存 MCP 工具候选中挑选首个所属服务处于启用状态的目标，
/// 避免已禁用服务的残留缓存遮蔽后续同名已启用服务。
pub(crate) async fn resolve_enabled_mcp_tool_candidate(
    db: &mio_db::MioDb,
    plugins: &mio_plugin::PluginStore,
    candidates: Vec<mio_model::ToolDefinitionDto>,
) -> Result<Option<(mio_model::ToolDefinitionDto, mio_model::McpServer)>, String> {
    if candidates.is_empty() {
        return Ok(None);
    }
    let mut last_err: Option<String> = None;
    for dto in candidates {
        match resolve_enabled_mcp_server(db, plugins, &dto.group).await {
            Ok(server) => return Ok(Some((dto, server))),
            Err(err) => last_err = Some(err),
        }
    }
    Err(last_err.unwrap_or_else(|| "MCP 服务不存在或已禁用。".to_string()))
}

pub(crate) fn enabled_mcp_server_allowlist(
    db_servers: Result<Vec<mio_model::McpServer>, mio_db::DbError>,
    plugin_servers: Vec<mio_model::McpServer>,
) -> std::collections::HashSet<String> {
    let mut allowed = match db_servers {
        Ok(servers) => servers
            .into_iter()
            .filter(|s| s.enabled)
            .map(|s| s.id)
            .collect(),
        Err(err) => {
            tracing::warn!("读取 MCP 服务表失败，按安全闭口屏蔽 DB MCP 工具暴露: {err}");
            std::collections::HashSet::new()
        }
    };
    for ps in plugin_servers {
        if ps.enabled {
            allowed.insert(ps.id);
        }
    }
    allowed
}

pub(crate) fn filter_enabled_mcp_dtos(
    cached: Vec<mio_model::ToolDefinitionDto>,
    allowed: &std::collections::HashSet<String>,
) -> Vec<mio_model::ToolDefinitionDto> {
    cached
        .into_iter()
        .filter(|dto| allowed.contains(normalize_mcp_server_id(&dto.group)))
        .collect()
}

#[cfg(test)]
mod mcp_kill_switch_tests {
    use super::*;
    use mio_model::{McpServer, McpTransport, ToolAccess, ToolDefinitionDto};

    fn fake_server(id: &str, enabled: bool) -> McpServer {
        McpServer {
            id: id.to_string(),
            name: id.to_string(),
            transport: McpTransport::Http,
            url: String::new(),
            command: String::new(),
            args: Vec::new(),
            headers_json: String::new(),
            enabled,
        }
    }

    fn fake_dto(name: &str, group: &str) -> ToolDefinitionDto {
        ToolDefinitionDto {
            name: name.to_string(),
            group: group.to_string(),
            description: String::new(),
            input_schema: serde_json::Map::new(),
            source: "MCP".to_string(),
            approval: "ALLOW".to_string(),
            access: ToolAccess::Read,
            execution_mode: "AUTO".to_string(),
            timeout_ms: None,
            mcp_ui: None,
            requires_interaction_host: false,
            hidden_from_model_catalog: false,
        }
    }

    #[test]
    fn allowlist_blocks_disabled_and_deleted_mcp_servers_and_fails_closed_on_db_error() {
        let allowed = enabled_mcp_server_allowlist(
            Ok(vec![fake_server("srv-on", true), fake_server("srv-off", false)]),
            vec![fake_server("plug-on", true), fake_server("plug-off", false)],
        );
        let cached = vec![
            fake_dto("t1", "mcp:srv-on"),
            fake_dto("t2", "srv-off"),
            fake_dto("t3", "mcp:deleted-srv"),
            fake_dto("t4", "plug-on"),
            fake_dto("t5", "mcp:plug-off"),
        ];
        let visible: Vec<String> = filter_enabled_mcp_dtos(cached.clone(), &allowed)
            .into_iter()
            .map(|d| d.name)
            .collect();
        assert_eq!(visible, vec!["t1", "t4"]);

        // DB 读取报错必须 fail-closed（仅保留已启用插件 MCP，绝不放行 DB MCP）
        let fail_closed = enabled_mcp_server_allowlist(
            Err(mio_db::DbError::Rejected("simulated db failure".to_string())),
            vec![],
        );
        assert!(filter_enabled_mcp_dtos(cached, &fail_closed).is_empty());
    }

    #[tokio::test]
    async fn headless_schedule_guarded_fails_fast_on_plugin_and_mcp_tools() {
        use std::sync::{Arc, Mutex};
        use std::time::Duration;

        let dir = std::env::temp_dir().join(format!("mio-ext-headless-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = crate::AgentKernel::with_data_dir(db.clone(), dir.clone());
        let sid = "sess-sched-ext";
        kernel
            .interactions()
            .set_permission_direct(sid, mio_model::SessionPermission::Guarded);

        let srv = fake_server("srv-live", true);
        db.upsert_mcp_server(&srv).unwrap();
        kernel
            .mcp_runtime()
            .insert_cached_for_test(srv, vec![fake_dto("mcp_write_op", "mcp:srv-live")]);

        let ports = DbChatPorts {
            db: db.clone(),
            llm: kernel.llm().clone(),
            retry_config: mio_llm::LlmRetryConfig::default(),
            events_tx: kernel.events_sender().clone(),
            live_state: Arc::new(Mutex::new(crate::ActiveReplyState::default())),
            spec: crate::TurnSpec {
                session_id: sid.into(),
                run_id: "run-sched-ext".into(),
                reply_id: "rep-sched-ext".into(),
                user_message_id: None,
                user_parts: None,
                user_source: mio_model::message_source::SCHEDULE.into(),
                target_slot_id: None,
                truncate_after_message_id: None,
                max_steps: None,
                turn_config_override: None,
                automation_task_id: None,
            },
            parent_session_id: None,
            model: mio_model::ModelInfo {
                id: "m-test".into(),
                wire_id: "m-test".into(),
                name: "Test".into(),
                provider_id: "p-test".into(),
                provider_name: "Test".into(),
                model_type: mio_model::ModelType::Chat,
                input_modalities: std::collections::BTreeSet::new(),
                output_modalities: std::collections::BTreeSet::new(),
                context_tokens: 8192,
                temperature: None,
                top_p: None,
                thinking: None,
                capability_config: String::new(),
                max_output_tokens: None,
            },
            provider: mio_model::Provider {
                id: "p-test".into(),
                name: "Test".into(),
                provider_type: mio_model::ProviderType::OpenAI,
                base_url: "http://127.0.0.1:9".into(),
                api_key: String::new(),
                path: String::new(),
                enabled: true,
                kind: mio_model::ProviderKind::Model,
                thinking_passback: false,
                protocol_config: String::new(),
            },
            card: mio_prompt::PipelineCard::default(),
            preset: None,
            processes: kernel.processes.clone(),
            tools: kernel.tools().clone(),
            tool_reveal: kernel.tool_reveal().clone(),
            context_views: kernel.context_views().clone(),
            tool_spills: kernel.tool_spills().clone(),
            goals: kernel.goals().clone(),
            tool_descriptions: kernel.tool_descriptions().clone(),
            interactions: kernel.interactions().clone(),
            skills: kernel.skills().clone(),
            knowledge_pipeline: kernel.knowledge_pipeline().clone(),
            memory: kernel.memory().clone(),
            trace: kernel.trace().clone(),
            hooks: kernel.hooks().clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            plugins: kernel.plugins().clone(),
            plugin_runtime: kernel.plugin_runtime().clone(),
            turn_checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            user_profile: kernel.user_profile().clone(),
            media_resolver: kernel.media_resolver(),
            local_tools: Vec::new(),
            knowledge_base_id: None,
            effective_config: serde_json::json!({}),
            workspace_id: None,
            workenv_id: None,
            workspaces: kernel.workspaces().clone(),
            workspace_root: dir.clone(),
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            applier: Arc::new(Mutex::new(mio_agent::RoundStreamApplier::new(Vec::new()))),
            committed_message_id: Arc::new(Mutex::new(None)),
            turn_cancel: CancellationToken::new(),
            discard_on_cancel: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            hook_prompt_additions: Vec::new(),
            current_reply_id: Arc::new(Mutex::new("rep-sched-ext".into())),
            assembled_chain: Arc::new(Mutex::new(Vec::new())),
            emitted_artifact_refs: Arc::new(Mutex::new(std::collections::HashSet::new())),
            scanned_parts_watermark: Arc::new(std::sync::atomic::AtomicUsize::new(0)),
        };

        // 反例 1：无在线客户端的定时任务在 GUARDED 模式下调用 MCP 工具必须快速失败（<500ms），绝不死等
        let (mcp_res, mcp_st) = tokio::time::timeout(
            Duration::from_millis(500),
            ports.invoke_mcp_tool_if_present("call-mcp-1", "mcp_write_op", &Map::new(), CancellationToken::new()),
        )
        .await
        .expect("headless schedule MCP tool must not hang")
        .expect("returns ToolResult");
        assert!(mcp_res.is_error, "got: {}", mcp_res.text);
        assert!(mcp_res.text.contains("后台无人值守"), "got: {}", mcp_res.text);
        assert_eq!(mcp_st, Some(mio_model::ToolCallStatus::Denied));

        // 反例 2：无在线客户端的定时任务在 GUARDED 模式下调用非只读插件工具必须快速失败（<500ms）
        let fake_plugin = mio_model::InstalledPluginDto {
            manifest_json: "{}".into(),
            script: String::new(),
            enabled: true,
            dir_path: dir.to_string_lossy().to_string(),
            skill_names: Vec::new(),
            ui_enabled: false,
            manifest: Some(mio_model::PluginManifest {
                id: "plg-demo".into(),
                name: "Demo".into(),
                version: "1.0.0".into(),
                entry: "index.js".into(),
                ..mio_model::PluginManifest::default()
            }),
            risk: None,
        };
        let fake_spec = mio_model::PluginToolSpec {
            name: "demo_mutate".into(),
            description: "mutating plugin tool".into(),
            input_schema: serde_json::json!({ "type": "object", "properties": {} }),
            handler: "handle".into(),
            access: Some("CHANGE".into()),
            execution_mode: None,
            timeout_ms: None,
            extra: serde_json::Map::new(),
        };
        let (plug_res, plug_st) = tokio::time::timeout(
            Duration::from_millis(500),
            ports.invoke_plugin_tool("call-plug-1", &fake_plugin, &fake_spec, &Map::new(), CancellationToken::new()),
        )
        .await
        .expect("headless schedule plugin tool must not hang")
        .expect("returns ToolResult");
        assert!(plug_res.is_error, "got: {}", plug_res.text);
        assert!(plug_res.text.contains("后台无人值守"), "got: {}", plug_res.text);
        assert_eq!(plug_st, Some(mio_model::ToolCallStatus::Denied));

        // 正例：有客户端在线订阅时，headless 阻塞门不触发
        let _rx = kernel.subscribe_events();
        assert!(ports
            .check_headless_approval_block("demo_mutate", ToolAccess::Change, None)
            .is_ok());

        // 同步验证共享 resolve_enabled_mcp_server 对 mcp: 前缀、启用/禁用/不存在的解析
        assert_eq!(
            resolve_enabled_mcp_server(&db, kernel.plugins(), "mcp:srv-live")
                .await
                .unwrap()
                .id,
            "srv-live"
        );
        db.upsert_mcp_server(&fake_server("srv-live", false)).unwrap();
        assert!(resolve_enabled_mcp_server(&db, kernel.plugins(), "mcp:srv-live")
            .await
            .is_err());

        // 同名 MCP 工具候选去遮蔽：aaa-off 禁用不得遮蔽 zzz-on 启用
        db.upsert_mcp_server(&fake_server("aaa-off", false)).unwrap();
        db.upsert_mcp_server(&fake_server("zzz-on", true)).unwrap();
        let resolved = resolve_enabled_mcp_tool_candidate(
            &db,
            kernel.plugins(),
            vec![
                fake_dto("shared_op", "mcp:aaa-off"),
                fake_dto("shared_op", "mcp:zzz-on"),
            ],
        )
        .await
        .unwrap()
        .expect("enabled zzz-on must win over disabled aaa-off shadow");
        assert_eq!(resolved.1.id, "zzz-on");

        db.upsert_mcp_server(&fake_server("zzz-on", false)).unwrap();
        let all_off = resolve_enabled_mcp_tool_candidate(
            &db,
            kernel.plugins(),
            vec![
                fake_dto("shared_op", "mcp:aaa-off"),
                fake_dto("shared_op", "mcp:zzz-on"),
            ],
        )
        .await;
        assert!(all_off.is_err(), "when all candidates are disabled must return Err");

        // C1.4: 验证 ToolError 仅在 is_error 时发射，以及 browser_screenshot 仅在含非空 save_path 时广播工作区失效
        let seen_events = Arc::new(Mutex::new(Vec::<HookEvent>::new()));
        struct CaptureHook(Arc<Mutex<Vec<HookEvent>>>);
        #[async_trait::async_trait]
        impl mio_agent::AgentHook for CaptureHook {
            fn id(&self) -> &str {
                "capture-tool-after"
            }
            async fn on_event(&self, event: &HookEvent) -> mio_agent::HookVerdict {
                self.0.lock().unwrap().push(event.clone());
                mio_agent::HookVerdict::Allow
            }
        }
        ports.hooks.register(Arc::new(CaptureHook(seen_events.clone())));
        let call = ToolCall {
            id: "tc-err".into(),
            name: "workenv_read_file".into(),
            arguments: Map::new(),
            thought_signature: None,
        };
        ports
            .emit_tool_after_hooks(&call, &ToolResult::err("boom"))
            .await;
        let evs = seen_events.lock().unwrap().clone();
        assert!(evs.iter().any(|e| matches!(e, HookEvent::ToolAfter { is_error: true, .. })));
        assert!(evs.iter().any(|e| matches!(e, HookEvent::ToolError { error, .. } if error == "boom")));
        let mut rx_inv = kernel.subscribe_events();
        let save_args = serde_json::json!({ "save_path": "shot.png" });
        let is_saved = is_saved_screenshot_call("browser_screenshot", save_args.as_object().unwrap());
        assert!(is_saved);
        assert!(!is_saved_screenshot_call("browser_screenshot", &Map::new()));
        emit_tool_mutation_invalidate_for(kernel.events_sender(), "browser_screenshot", false, false);
        assert!(rx_inv.try_recv().is_err(), "ephemeral screenshot must not invalidate workspace");
        emit_tool_mutation_invalidate_for(kernel.events_sender(), "browser_screenshot", is_saved, false);
        let mut scopes = Vec::new();
        while let Ok(ev) = rx_inv.try_recv() {
            if let mio_model::ServerEvent::Invalidate { scope, .. } = ev {
                scopes.push(scope);
            }
        }
        assert!(scopes.contains(&mio_model::invalidate_scopes::WORKENV.to_string()));
        assert!(scopes.contains(&mio_model::invalidate_scopes::WORKSPACE.to_string()));

        let _ = std::fs::remove_dir_all(&dir);
    }
}
