//! 受控 **QuickJS Code Mode (`code_exec`)** 内置工具：
//! - 模型可在单回合内用几行标准 async JS 通过 `await mio.callTool(name, args)` 组合多个已授权工具（内置 + 插件 + MCP）；
//! - 严格安全不变量：
//!   1. 禁止递归调用 `code_exec`；
//!   2. 单次脚本最多调用 `MAX_CODE_MODE_TOOL_CALLS`（20）次工具；
//!   3. 每次嵌套 `callTool` 均完整经过 `InteractionHub::check_and_approve` 三档权限审批（Plan 拒绝写入、Guarded 审批、Full 放行）；
//!   4. 每次嵌套 `callTool` 严格继承父回合 `ToolCallContext`（含 `workspace_root`、`sandbox_mode`、`sandbox_allow_network`），绝不绕过 AppContainer/Landlock/PRoot 沙箱；
//!   5. 洁净一次性 64 MiB QuickJS Isolate + 墙钟中断守卫，无直接宿主 IO/网络能力。

use crate::effective_config::EffectiveSessionConfig;
use crate::mcp_runtime::McpRuntimeManager;
use crate::plugin_bridge::{
    effective_plugin_tool_access, find_plugin_tool, invoke_plugin_with_tracking,
    plugin_tool_catalog,
};
use async_trait::async_trait;
use mio_agent::{AgentHookBus, HookEvent, HookVerdict};
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{RunSource, RunViewDto, ServerEvent, ToolAccess};
use mio_plugin::{
    run_code_mode_script, CodeModeToolInvoker, PluginStore, QuickJsPluginRuntime,
    CODE_MODE_DEFAULT_TIMEOUT_MS, CODE_MODE_MAX_TIMEOUT_MS,
};
use mio_tools::{
    InteractionHub, ShadowGitCheckpointManager, Tool, ToolAccessPolicy, ToolCallContext,
    ToolRegistry, ToolResult, ToolRevealRegistry, ToolSourceKind,
};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock, Weak};
use tokio::sync::broadcast;

pub const MAX_CODE_MODE_TOOL_CALLS: usize = 20;
const MAX_OUTPUT_CHARS: usize = 64 * 1024;

#[allow(clippy::too_many_arguments)]
pub fn register_code_mode_tool(
    registry: &mut ToolRegistry,
    db: MioDb,
    interactions: Arc<InteractionHub>,
    events_tx: broadcast::Sender<ServerEvent>,
    runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    plugins: Arc<PluginStore>,
    quickjs: QuickJsPluginRuntime,
    mcp_runtime: McpRuntimeManager,
    tool_reveal: ToolRevealRegistry,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
    hooks: AgentHookBus,
    shadow_checkpoints: Option<ShadowGitCheckpointManager>,
) {
    registry.register(Arc::new(CodeExecTool {
        db,
        interactions,
        events_tx,
        runs,
        plugins,
        quickjs,
        mcp_runtime,
        tool_reveal,
        reg_weak,
        hooks,
        shadow_checkpoints,
    }));
}

struct CodeExecTool {
    db: MioDb,
    interactions: Arc<InteractionHub>,
    events_tx: broadcast::Sender<ServerEvent>,
    runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    plugins: Arc<PluginStore>,
    quickjs: QuickJsPluginRuntime,
    mcp_runtime: McpRuntimeManager,
    tool_reveal: ToolRevealRegistry,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
    hooks: AgentHookBus,
    shadow_checkpoints: Option<ShadowGitCheckpointManager>,
}

#[async_trait]
impl Tool for CodeExecTool {
    fn name(&self) -> &str {
        "code_exec"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "QuickJS Code Mode：在受控内存沙箱（64 MiB / 无直接网络或磁盘 IO）内运行一段简短 async JS，通过 `await mio.callTool(name, args)` 单回合编排多个已授权工具并聚合返回精简结果（每次调用仍完整遵守会话权限与 OS 沙箱）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "code": {
                        "type": "string",
                        "description": "async 函数体 JS 代码，可使用 `await mio.callTool(name, args)`、`mio.listTools()`、`console.log(...)` 并 `return` 最终结果"
                    },
                    "timeout_ms": {
                        "type": "integer",
                        "minimum": 500,
                        "maximum": 60000,
                        "description": "可选超时毫秒数（默认 15000，上限 60000）"
                    }
                },
                "required": ["code"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(code) = args
            .get("code")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少必填参数 code。");
        };
        let timeout_ms = mio_tools::opt_positive_u64(args, "timeout_ms")
            .unwrap_or(CODE_MODE_DEFAULT_TIMEOUT_MS)
            .clamp(500, CODE_MODE_MAX_TIMEOUT_MS);

        let (allowed_tools, auto_checkpoints): (Option<Vec<String>>, bool) =
            if ctx.session_id.trim().is_empty() {
                (None, false)
            } else {
                match EffectiveSessionConfig::load(&self.db, &ctx.session_id).await {
                    Ok(cfg) => (
                        Some(cfg.local_tools()),
                        cfg.get("autoCheckpoints")
                            .and_then(Value::as_bool)
                            .unwrap_or(false),
                    ),
                    Err(_) => (None, false),
                }
            };

        let revealed_tools = if ctx.session_id.trim().is_empty() {
            Vec::new()
        } else {
            self.tool_reveal.revealed(&ctx.session_id)
        };
        let access_policy = ToolAccessPolicy::from_optional_fail_closed(allowed_tools, revealed_tools);

        let child_cancel = ctx.cancel.child_token();
        let mut child_parent_ctx = ctx.clone();
        child_parent_ctx.cancel = child_cancel.clone();

        let invoker = Arc::new(KernelCodeModeInvoker {
            db: self.db.clone(),
            interactions: self.interactions.clone(),
            events_tx: self.events_tx.clone(),
            runs: self.runs.clone(),
            plugins: self.plugins.clone(),
            quickjs: self.quickjs.clone(),
            mcp_runtime: self.mcp_runtime.clone(),
            reg_weak: self.reg_weak.clone(),
            hooks: self.hooks.clone(),
            shadow_checkpoints: self.shadow_checkpoints.clone(),
            auto_checkpoints,
            checkpoint_taken: AtomicBool::new(false),
            parent_ctx: child_parent_ctx,
            access_policy,
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        });

        let run_outcome =
            run_code_mode_script(code, timeout_ms, child_cancel.clone(), invoker).await;
        // 无论超时、取消或正常返回，一律取消子取消令牌以回收仍挂起的嵌套 shell / subagent 子任务
        child_cancel.cancel();
        match run_outcome {
            Ok(out) => {
                let mut text = serde_json::to_string_pretty(&json!({
                    "result": out.value,
                    "logs": out.logs,
                    "toolCalls": out.tool_calls,
                }))
                .unwrap_or_else(|_| "{}".to_string());
                if text.chars().count() > MAX_OUTPUT_CHARS {
                    text = text.chars().take(MAX_OUTPUT_CHARS).collect::<String>();
                    text.push_str("\n... [code_exec 输出已截断至 64 KiB]");
                }
                ToolResult::ok(text)
            }
            Err(err) => ToolResult::err(format!("❌ {err}")),
        }
    }
}

struct KernelCodeModeInvoker {
    db: MioDb,
    interactions: Arc<InteractionHub>,
    events_tx: broadcast::Sender<ServerEvent>,
    runs: Arc<Mutex<HashMap<String, RunViewDto>>>,
    plugins: Arc<PluginStore>,
    quickjs: QuickJsPluginRuntime,
    mcp_runtime: McpRuntimeManager,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
    hooks: AgentHookBus,
    shadow_checkpoints: Option<ShadowGitCheckpointManager>,
    auto_checkpoints: bool,
    checkpoint_taken: AtomicBool,
    parent_ctx: ToolCallContext,
    access_policy: ToolAccessPolicy,
    call_count: AtomicUsize,
    exclusive_lock: tokio::sync::Mutex<()>,
}

#[async_trait]
impl CodeModeToolInvoker for KernelCodeModeInvoker {
    fn list_available_tools(&self) -> Vec<String> {
        let mut names = Vec::new();
        if let Some(reg) = self.reg_weak.get().and_then(Weak::upgrade) {
            for (n, meta) in reg.catalog_metas() {
                if n != "code_exec" {
                    let source = ToolSourceKind::from_catalog_source(&meta.source);
                    if self.access_policy.is_allowed_with_revealed(source, &meta.group_id, &n) {
                        names.push(n);
                    }
                }
            }
        }
        for p in plugin_tool_catalog(&self.plugins) {
            if self
                .access_policy
                .is_allowed_with_revealed(ToolSourceKind::Plugin, &p.group, &p.name)
            {
                names.push(p.name);
            }
        }
        let enabled_mcp = crate::runner::enabled_mcp_server_allowlist(
            self.db.list_mcp_servers(),
            self.plugins.enabled_plugin_mcp_servers(),
        );
        for m in crate::runner::filter_enabled_mcp_dtos(
            self.mcp_runtime.snapshot().cached_tools,
            &enabled_mcp,
        ) {
            if self
                .access_policy
                .is_allowed_with_revealed(ToolSourceKind::Mcp, &m.group, &m.name)
            {
                names.push(m.name);
            }
        }
        names.sort();
        names.dedup();
        names
    }

    async fn call_tool(&self, name: &str, args: Map<String, Value>) -> Result<Value, String> {
        let tool_name = name.trim();
        if tool_name.is_empty() {
            return Err("工具名不能为空。".to_string());
        }
        if tool_name.eq_ignore_ascii_case("code_exec") {
            return Err("安全拦截：禁止在 code_exec 内递归调用 code_exec。".to_string());
        }
        let n = self.call_count.fetch_add(1, Ordering::SeqCst) + 1;
        if n > MAX_CODE_MODE_TOOL_CALLS {
            return Err(format!(
                "安全拦截：单次 code_exec 最多允许调用 {MAX_CODE_MODE_TOOL_CALLS} 次工具。"
            ));
        }

        let child_call_id = format!("{}_cm_{n}", self.parent_ctx.call_id);

        // 1. 内置工具
        if let Some(reg) = self.reg_weak.get().and_then(Weak::upgrade) {
            if let Some(tool) = reg.get(tool_name) {
                let meta = tool.catalog_meta();
                let source = ToolSourceKind::from_catalog_source(&meta.source);
                if !self
                    .access_policy
                    .is_allowed_with_revealed(source, &meta.group_id, tool_name)
                {
                    return Err(format!(
                        "安全拦截：工具 '{tool_name}'（组 '{}'）未在当前会话启用，禁止经 code_exec 越权调用。",
                        meta.group_id
                    ));
                }
                let args = self.intercept_tool_before(&child_call_id, tool_name, args).await?;
                if let Err(err) = mio_tools::validate_known_args(tool.as_ref(), &args) {
                    self.emit_nested_tool_after(&child_call_id, tool_name, true, &err)
                        .await;
                    return Err(err);
                }
                let access = tool.effective_access(&args);
                let _exclusive_guard = if access != ToolAccess::Read
                    || tool.effective_execution_mode() == mio_model::ToolExecutionMode::Exclusive
                {
                    Some(self.exclusive_lock.lock().await)
                } else {
                    None
                };
                let display = format!("[code_exec] {}", tool.approval_display(&args));
                if let Err(denied) = self.check_permission(tool_name, access, display).await {
                    self.emit_nested_tool_after(&child_call_id, tool_name, true, &denied)
                        .await;
                    return Err(denied);
                }
                let saved_screenshot = crate::runner::is_saved_screenshot_call(tool_name, &args);
                self.maybe_capture_checkpoint(tool_name, saved_screenshot)
                    .await;
                let mut child_ctx = self.parent_ctx.clone();
                child_ctx.call_id = child_call_id.clone();
                let res = tool.invoke(&args, &child_ctx).await;
                self.emit_nested_tool_after(&child_call_id, tool_name, res.is_error, &res.text)
                    .await;
                crate::runner::emit_tool_mutation_invalidate_for(
                    &self.events_tx,
                    tool_name,
                    saved_screenshot,
                    res.is_error,
                );
                return tool_result_to_js_value(res);
            }
        }

        // 2. 已启用插件工具
        if let Some((plugin, spec)) = find_plugin_tool(&self.plugins, tool_name) {
            let Some(ref manifest) = plugin.manifest else {
                return Err(format!("插件工具 '{tool_name}' 缺少清单。"));
            };
            if !self
                .access_policy
                .is_allowed_with_revealed(ToolSourceKind::Plugin, &manifest.id, tool_name)
            {
                return Err(format!(
                    "安全拦截：插件工具 '{tool_name}' 未在当前会话启用，禁止经 code_exec 越权调用。"
                ));
            }
            let args = self.intercept_tool_before(&child_call_id, tool_name, args).await?;
            let access = effective_plugin_tool_access(spec.access.as_deref());
            let _exclusive_guard = if access != ToolAccess::Read {
                Some(self.exclusive_lock.lock().await)
            } else {
                None
            };
            let display = format!(
                "[code_exec] {}",
                mio_tools::format_compact_approval_display(tool_name, &args)
            );
            if let Err(denied) = self.check_permission(tool_name, access, display).await {
                self.emit_nested_tool_after(&child_call_id, tool_name, true, &denied)
                    .await;
                return Err(denied);
            }
            let handler = if spec.handler.trim().is_empty() {
                spec.name.as_str()
            } else {
                spec.handler.as_str()
            };
            let cfg = serde_json::to_value(self.plugins.config_values(&manifest.id))
                .unwrap_or(Value::Object(Map::new()));
            let out = match invoke_plugin_with_tracking(
                &self.plugins,
                &self.quickjs,
                &manifest.id,
                &manifest.permissions,
                Path::new(&plugin.dir_path),
                &manifest.entry,
                handler,
                &args,
                &cfg,
                spec.timeout_ms.map(|ms| ms as u64),
                self.parent_ctx.cancel.clone(),
            )
            .await
            {
                Ok(v) => v,
                Err(err) => {
                    self.emit_nested_tool_after(&child_call_id, tool_name, true, &err)
                        .await;
                    return Err(err);
                }
            };
            self.emit_nested_tool_after(&child_call_id, tool_name, false, &out)
                .await;
            return Ok(serde_json::from_str::<Value>(&out).unwrap_or(Value::String(out)));
        }

        // 3. 已缓存 MCP 工具（遍历全部同名候选，跳过禁用/未授权服务，避免禁用缓存遮蔽同名启用服务）
        let mcp_candidates: Vec<_> = self
            .mcp_runtime
            .snapshot()
            .cached_tools
            .into_iter()
            .filter(|t| t.name == tool_name)
            .collect();
        if !mcp_candidates.is_empty() {
            let mut matched: Option<(mio_model::ToolDefinitionDto, mio_model::McpServer)> = None;
            let mut last_err: Option<String> = None;
            for dto in mcp_candidates {
                if !self
                    .access_policy
                    .is_allowed_with_revealed(ToolSourceKind::Mcp, &dto.group, tool_name)
                {
                    last_err.get_or_insert_with(|| {
                        format!(
                            "安全拦截：MCP 工具 '{tool_name}' 未在当前会话启用，禁止经 code_exec 越权调用。"
                        )
                    });
                    continue;
                }
                match crate::runner::resolve_enabled_mcp_server(&self.db, &self.plugins, &dto.group)
                    .await
                {
                    Ok(server) => {
                        matched = Some((dto, server));
                        break;
                    }
                    Err(err) => last_err = Some(err),
                }
            }
            let Some((dto, server)) = matched else {
                return Err(last_err.unwrap_or_else(|| format!("MCP 工具 '{tool_name}' 不可用。")));
            };
            let args = self.intercept_tool_before(&child_call_id, tool_name, args).await?;
            let access = if dto.access == ToolAccess::Read {
                ToolAccess::Unknown
            } else {
                dto.access
            };
            let _exclusive_guard = if access != ToolAccess::Read {
                Some(self.exclusive_lock.lock().await)
            } else {
                None
            };
            let display = format!(
                "[code_exec] {}",
                mio_tools::format_compact_approval_display(tool_name, &args)
            );
            if let Err(denied) = self.check_permission(tool_name, access, display).await {
                self.emit_nested_tool_after(&child_call_id, tool_name, true, &denied)
                    .await;
                return Err(denied);
            }
            let res = match self
                .mcp_runtime
                .call_tool_with_ui(
                    &server,
                    tool_name,
                    &args,
                    dto.mcp_ui.as_ref(),
                    Some(self.parent_ctx.cancel.clone()),
                )
                .await
            {
                Ok(r) => r,
                Err(err) => {
                    self.emit_nested_tool_after(&child_call_id, tool_name, true, &err)
                        .await;
                    return Err(err);
                }
            };
            self.emit_nested_tool_after(&child_call_id, tool_name, res.is_error, &res.text)
                .await;
            return tool_result_to_js_value(res);
        }

        Err(format!("未找到工具：{tool_name}"))
    }
}

impl KernelCodeModeInvoker {
    fn active_run_id(&self) -> String {
        self.runs
            .lock()
            .ok()
            .and_then(|g| g.get(&self.parent_ctx.session_id).map(|r| r.run_id.clone()))
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| self.parent_ctx.call_id.clone())
    }

    async fn intercept_tool_before(
        &self,
        child_call_id: &str,
        tool_name: &str,
        args: Map<String, Value>,
    ) -> Result<Map<String, Value>, String> {
        let verdict = self
            .hooks
            .dispatch_intercept(HookEvent::ToolBefore {
                session_id: self.parent_ctx.session_id.clone(),
                run_id: self.active_run_id(),
                call_id: child_call_id.to_string(),
                tool_name: tool_name.to_string(),
                arguments: Value::Object(args.clone()),
            })
            .await;
        match verdict {
            HookVerdict::Block(reason) => {
                let err_msg = format!("插件钩子已拦截工具调用：{reason}");
                self.emit_nested_tool_after(child_call_id, tool_name, true, &err_msg)
                    .await;
                Err(err_msg)
            }
            HookVerdict::Modify(Value::Object(m)) => Ok(m),
            _ => Ok(args),
        }
    }

    async fn emit_nested_tool_after(
        &self,
        child_call_id: &str,
        tool_name: &str,
        is_error: bool,
        output: &str,
    ) {
        let run_id = self.active_run_id();
        self.hooks
            .emit(HookEvent::ToolAfter {
                session_id: self.parent_ctx.session_id.clone(),
                run_id: run_id.clone(),
                call_id: child_call_id.to_string(),
                tool_name: tool_name.to_string(),
                is_error,
                output_preview: output.chars().take(240).collect(),
            })
            .await;
        if is_error {
            self.hooks
                .emit(HookEvent::ToolError {
                    session_id: self.parent_ctx.session_id.clone(),
                    run_id,
                    call_id: child_call_id.to_string(),
                    tool_name: tool_name.to_string(),
                    error: output.to_string(),
                })
                .await;
        }
    }

    async fn maybe_capture_checkpoint(&self, tool_name: &str, saved_screenshot: bool) {
        if !self.auto_checkpoints
            || (!mio_tools::is_workspace_mutating_tool(tool_name) && !saved_screenshot)
        {
            return;
        }
        let Some(mgr) = self.shadow_checkpoints.clone() else {
            return;
        };
        if self.checkpoint_taken.swap(true, Ordering::SeqCst) {
            return;
        }
        crate::runner::capture_shadow_checkpoint_best_effort(
            mgr,
            self.parent_ctx.session_id.clone(),
            self.parent_ctx.workspace_id.clone(),
            self.parent_ctx.workspace_root.clone(),
            Some(self.parent_ctx.call_id.clone()),
            0,
            tool_name.to_string(),
            None,
        )
        .await;
    }

    async fn check_permission(
        &self,
        tool_name: &str,
        access: ToolAccess,
        display_summary: String,
    ) -> Result<(), String> {
        if self.parent_ctx.session_id.trim().is_empty() {
            return Err("安全拦截：缺少有效 session_id，拒绝在 code_exec 中执行工具。".to_string());
        }
        let is_schedule_run = self.runs.lock().ok().is_some_and(|m| {
            m.values().any(|r| {
                r.session_id == self.parent_ctx.session_id
                    && r.state == "RUNNING"
                    && r.source == RunSource::Schedule
            })
        });
        crate::runner::check_headless_schedule_approval_block(
            &self.interactions,
            &self.events_tx,
            &self.parent_ctx.session_id,
            tool_name,
            access,
            None,
            is_schedule_run,
        )?;
        self.interactions
            .check_and_approve(
                &self.parent_ctx.session_id,
                tool_name,
                access,
                display_summary,
                None,
                self.parent_ctx.cancel.clone(),
            )
            .await
    }
}

fn tool_result_to_js_value(res: ToolResult) -> Result<Value, String> {
    if res.is_error {
        Err(res.text)
    } else {
        Ok(serde_json::from_str::<Value>(&res.text).unwrap_or(Value::String(res.text)))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::AgentKernel;
    use mio_model::{McpServer, McpTransport, SessionPermission, ToolDefinitionDto};
    use std::time::Duration;

    fn make_mcp_server(id: &str, enabled: bool) -> McpServer {
        McpServer {
            id: id.to_string(),
            name: id.to_string(),
            transport: McpTransport::Http,
            url: "http://127.0.0.1:9".to_string(),
            command: String::new(),
            args: Vec::new(),
            headers_json: String::new(),
            enabled,
        }
    }

    fn make_mcp_dto(name: &str, group: &str) -> ToolDefinitionDto {
        ToolDefinitionDto {
            name: name.to_string(),
            group: group.to_string(),
            description: "mcp test tool".to_string(),
            input_schema: Map::new(),
            source: "MCP".to_string(),
            approval: "ASK".to_string(),
            access: ToolAccess::Change,
            execution_mode: "AUTO".to_string(),
            timeout_ms: None,
            mcp_ui: None,
            requires_interaction_host: false,
            hidden_from_model_catalog: false,
        }
    }

    #[tokio::test]
    async fn code_mode_hides_and_blocks_disabled_or_deleted_mcp_servers_even_when_cached() {
        let dir = std::env::temp_dir().join(format!("mio-cm-mcp-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());

        let srv_on = make_mcp_server("srv-on", true);
        let srv_off = make_mcp_server("srv-off", false);
        let srv_deleted = make_mcp_server("srv-deleted", true);
        db.upsert_mcp_server(&srv_on).unwrap();
        db.upsert_mcp_server(&srv_off).unwrap();
        // 模拟陈旧运行时缓存：禁用与已删除服务仍残留在 McpRuntimeManager 中（且缓存副本 enabled=true）
        let mut stale_off = srv_off.clone();
        stale_off.enabled = true;
        kernel.mcp_runtime().insert_cached_for_test(
            srv_on.clone(),
            vec![make_mcp_dto("mcp_enabled_tool", "mcp:srv-on")],
        );
        kernel.mcp_runtime().insert_cached_for_test(
            stale_off,
            vec![make_mcp_dto("mcp_disabled_tool", "mcp:srv-off")],
        );
        kernel.mcp_runtime().insert_cached_for_test(
            srv_deleted,
            vec![make_mcp_dto("mcp_deleted_tool", "srv-deleted")],
        );

        let invoker = KernelCodeModeInvoker {
            db: db.clone(),
            interactions: kernel.interactions().clone(),
            events_tx: kernel.events_sender().clone(),
            runs: kernel.runs.clone(),
            plugins: kernel.plugins().clone(),
            quickjs: kernel.plugin_runtime().quickjs.clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            reg_weak: Arc::new(OnceLock::new()),
            hooks: AgentHookBus::new(),
            shadow_checkpoints: None,
            auto_checkpoints: false,
            checkpoint_taken: AtomicBool::new(false),
            parent_ctx: ToolCallContext {
                session_id: "sess-cm-1".into(),
                call_id: "c1".into(),
                ..ToolCallContext::default()
            },
            access_policy: ToolAccessPolicy::allow_all(),
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        };
        kernel
            .interactions()
            .set_permission_direct("sess-cm-1", SessionPermission::Full);

        // 正例 + 反例：list_available_tools 只暴露已启用 MCP 工具，彻底屏蔽已禁用/已删除服务
        let listed = invoker.list_available_tools();
        assert!(listed.contains(&"mcp_enabled_tool".to_string()), "got: {listed:?}");
        assert!(!listed.contains(&"mcp_disabled_tool".to_string()), "got: {listed:?}");
        assert!(!listed.contains(&"mcp_deleted_tool".to_string()), "got: {listed:?}");

        // 反例：call_tool 强行调用已禁用或已删除 MCP 工具必须闭口拦截（绝不回落 cached_server）
        let err_off = invoker
            .call_tool("mcp_disabled_tool", Map::new())
            .await
            .expect_err("disabled MCP server must be blocked in code_exec");
        assert!(err_off.contains("禁用"), "got: {err_off}");

        let err_del = invoker
            .call_tool("mcp_deleted_tool", Map::new())
            .await
            .expect_err("deleted MCP server must be blocked in code_exec");
        assert!(err_del.contains("不存在"), "got: {err_del}");

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn code_mode_headless_schedule_guarded_fails_fast_without_deadlock() {
        let dir = std::env::temp_dir().join(format!("mio-cm-sched-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
        let sid = "sess-sched-cm";
        kernel
            .interactions()
            .set_permission_direct(sid, SessionPermission::Guarded);
        kernel.runs.lock().unwrap().insert(
            "run-sched-1".into(),
            RunViewDto {
                run_id: "run-sched-1".into(),
                session_id: sid.into(),
                state: "RUNNING".into(),
                source: RunSource::Schedule,
                started_at: 1,
                result_message_id: None,
                failure_code: None,
            },
        );

        let invoker = KernelCodeModeInvoker {
            db,
            interactions: kernel.interactions().clone(),
            events_tx: kernel.events_sender().clone(),
            runs: kernel.runs.clone(),
            plugins: kernel.plugins().clone(),
            quickjs: kernel.plugin_runtime().quickjs.clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            reg_weak: Arc::new(OnceLock::new()),
            hooks: AgentHookBus::new(),
            shadow_checkpoints: None,
            auto_checkpoints: false,
            checkpoint_taken: AtomicBool::new(false),
            parent_ctx: ToolCallContext {
                session_id: sid.into(),
                call_id: "c-sched".into(),
                ..ToolCallContext::default()
            },
            access_policy: ToolAccessPolicy::allow_all(),
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        };

        // 反例：无在线客户端 + Schedule + Guarded 必须立即拒绝而非永久挂起等待审批
        let timed = tokio::time::timeout(
            Duration::from_millis(500),
            invoker.check_permission(
                "workenv_write_file",
                ToolAccess::Change,
                "[code_exec] write".to_string(),
            ),
        )
        .await
        .expect("headless schedule check_permission must fail fast");
        let err = timed.expect_err("must reject write in headless schedule guarded mode");
        assert!(err.contains("后台无人值守"), "got: {err}");

        // 正例：只读工具不等待审批，仍可放行
        invoker
            .check_permission(
                "workenv_read_file",
                ToolAccess::Read,
                "[code_exec] read".to_string(),
            )
            .await
            .expect("read tool must pass in headless schedule guarded mode");

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn code_exec_preserves_workenv_shell_root_approval_display_and_risk_warning() {
        use mio_tools::{PlatformAdapters, SandboxError, SandboxExecSpec, SandboxExecutor, SandboxSpawned};

        struct RootDefaultSandbox;
        #[async_trait]
        impl SandboxExecutor for RootDefaultSandbox {
            fn backend_name(&self) -> &str {
                "mock-root-track"
            }
            fn is_ready(&self) -> bool {
                true
            }
            fn default_shell_track(&self) -> Option<String> {
                Some("root".to_string())
            }
            async fn spawn_sandboxed(&self, _spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
                Err(SandboxError::LaunchFailed("mock".into()))
            }
        }

        let dir = std::env::temp_dir().join(format!("mio-cm-root-warn-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let mut adapters = PlatformAdapters::minimal("android");
        adapters.sandbox_executor = Some(Arc::new(RootDefaultSandbox));
        let kernel = AgentKernel::with_adapters(db.clone(), dir.clone(), adapters);
        let sid = "sess-cm-root-warn";
        kernel
            .interactions()
            .set_permission_direct(sid, SessionPermission::Guarded);

        let reg_weak = Arc::new(OnceLock::new());
        let _ = reg_weak.set(Arc::downgrade(kernel.tools()));
        let make_invoker = || KernelCodeModeInvoker {
            db: db.clone(),
            interactions: kernel.interactions().clone(),
            events_tx: kernel.events_sender().clone(),
            runs: kernel.runs.clone(),
            plugins: kernel.plugins().clone(),
            quickjs: kernel.plugin_runtime().quickjs.clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            reg_weak: Arc::clone(&reg_weak),
            hooks: AgentHookBus::new(),
            shadow_checkpoints: None,
            auto_checkpoints: false,
            checkpoint_taken: AtomicBool::new(false),
            parent_ctx: ToolCallContext {
                session_id: sid.into(),
                call_id: "c-root".into(),
                ..ToolCallContext::default()
            },
            access_policy: ToolAccessPolicy::allow_all(),
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        };

        // Case 1: 显式 target="root"；Case 2: 省略 target 且默认执行轨为 "root"
        let cases = [
            json!({ "command": "id", "target": "root" }),
            json!({ "command": "id" }),
        ];
        for (idx, payload) in cases.into_iter().enumerate() {
            let invoker = make_invoker();
            let args = payload.as_object().unwrap().clone();
            let call_task = tokio::spawn(async move { invoker.call_tool("workenv_shell", args).await });
            let deadline = tokio::time::Instant::now() + Duration::from_secs(2);
            let pending = loop {
                let (approvals, _) = kernel.interactions().snapshot_interactions(sid);
                if let Some(dto) = approvals.into_iter().next() {
                    break dto;
                }
                assert!(
                    tokio::time::Instant::now() < deadline,
                    "case {idx}: timed out waiting for pending approval"
                );
                tokio::time::sleep(Duration::from_millis(15)).await;
            };
            assert!(
                pending.display_text.contains("[root]"),
                "case {idx}: approval display must preserve [root] tag, got: {}",
                pending.display_text
            );
            assert!(
                pending.risk_warning.is_some(),
                "case {idx}: approval must carry privileged risk_warning"
            );
            assert!(kernel.interactions().resolve_approval(sid, &pending.id, false, None));
            let res = call_task.await.unwrap();
            assert!(res.is_err(), "rejected approval must fail call_tool");
        }

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn code_mode_skips_disabled_mcp_shadow_and_selects_enabled_duplicate() {
        let dir = std::env::temp_dir().join(format!("mio-cm-shadow-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());

        // BTreeMap 字典序 aaa-off 排在 zzz-on 前面，禁用服务不得遮蔽同名已启用服务
        let srv_off = make_mcp_server("aaa-off", false);
        let srv_on = make_mcp_server("zzz-on", true);
        db.upsert_mcp_server(&srv_off).unwrap();
        db.upsert_mcp_server(&srv_on).unwrap();
        kernel.mcp_runtime().insert_cached_for_test(
            srv_off,
            vec![make_mcp_dto("dup_mcp_tool", "mcp:aaa-off")],
        );
        kernel.mcp_runtime().insert_cached_for_test(
            srv_on,
            vec![make_mcp_dto("dup_mcp_tool", "mcp:zzz-on")],
        );

        let invoker = KernelCodeModeInvoker {
            db: db.clone(),
            interactions: kernel.interactions().clone(),
            events_tx: kernel.events_sender().clone(),
            runs: kernel.runs.clone(),
            plugins: kernel.plugins().clone(),
            quickjs: kernel.plugin_runtime().quickjs.clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            reg_weak: Arc::new(OnceLock::new()),
            hooks: AgentHookBus::new(),
            shadow_checkpoints: None,
            auto_checkpoints: false,
            checkpoint_taken: AtomicBool::new(false),
            parent_ctx: ToolCallContext {
                session_id: "sess-shadow".into(),
                call_id: "c-shadow".into(),
                ..ToolCallContext::default()
            },
            access_policy: ToolAccessPolicy::allow_all(),
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        };
        kernel
            .interactions()
            .set_permission_direct("sess-shadow", SessionPermission::Full);

        // 调用 dup_mcp_tool 时应跳过 aaa-off 命中 zzz-on（因端口 9 不可达返回传输错误而非“已禁用”错误）
        let err = invoker
            .call_tool("dup_mcp_tool", Map::new())
            .await
            .expect_err("unreachable port 9 should fail at transport, not disabled shadow");
        assert!(
            !err.contains("禁用"),
            "disabled aaa-off must NOT shadow enabled zzz-on; got: {err}"
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn code_mode_dispatches_hooks_emits_tool_error_and_invalidate_events() {
        use mio_agent::{AgentHook, AgentHookBus, HookEvent, HookVerdict};

        struct ScriptedHook {
            events: Arc<Mutex<Vec<HookEvent>>>,
            mode: String,
        }

        #[async_trait]
        impl AgentHook for ScriptedHook {
            fn id(&self) -> &str {
                "cm-test-hook"
            }

            async fn on_event(&self, event: &HookEvent) -> HookVerdict {
                self.events.lock().unwrap().push(event.clone());
                if let HookEvent::ToolBefore { tool_name, .. } = event {
                    if self.mode == "block" {
                        return HookVerdict::Block("blocked-by-test".into());
                    }
                    if self.mode == "modify" && tool_name == "workenv_write_file" {
                        return HookVerdict::Modify(json!({
                            "path": "modified.txt",
                            "content": "hook-rewritten"
                        }));
                    }
                }
                HookVerdict::Allow
            }
        }

        let dir = std::env::temp_dir().join(format!("mio-cm-hooks-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
        let sid = "sess-cm-hooks";
        kernel
            .interactions()
            .set_permission_direct(sid, SessionPermission::Full);

        let reg_weak = Arc::new(OnceLock::new());
        let _ = reg_weak.set(Arc::downgrade(kernel.tools()));

        // 1. Block aborts nested call and emits ToolAfter + ToolError (no file written, no invalidate)
        let block_events = Arc::new(Mutex::new(Vec::new()));
        let block_bus = AgentHookBus::new();
        block_bus.register(Arc::new(ScriptedHook {
            events: block_events.clone(),
            mode: "block".into(),
        }));
        let mut rx = kernel.subscribe_events();
        let invoker_block = KernelCodeModeInvoker {
            db: db.clone(),
            interactions: kernel.interactions().clone(),
            events_tx: kernel.events_sender().clone(),
            runs: kernel.runs.clone(),
            plugins: kernel.plugins().clone(),
            quickjs: kernel.plugin_runtime().quickjs.clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            reg_weak: Arc::clone(&reg_weak),
            hooks: block_bus,
            shadow_checkpoints: None,
            auto_checkpoints: false,
            checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            parent_ctx: ToolCallContext {
                session_id: sid.into(),
                call_id: "c-block".into(),
                workspace_root: dir.clone(),
                ..ToolCallContext::default()
            },
            access_policy: ToolAccessPolicy::allow_all(),
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        };
        let err = invoker_block
            .call_tool(
                "workenv_write_file",
                json!({ "path": "orig.txt", "content": "nope" })
                    .as_object()
                    .unwrap()
                    .clone(),
            )
            .await
            .expect_err("ToolBefore Block must abort nested call");
        assert!(err.contains("blocked-by-test"), "got: {err}");
        assert!(!dir.join("orig.txt").exists());
        let recorded = block_events.lock().unwrap().clone();
        assert!(recorded.iter().any(|e| matches!(e, HookEvent::ToolBefore { .. })));
        assert!(recorded.iter().any(|e| matches!(e, HookEvent::ToolAfter { is_error: true, .. })));
        assert!(recorded.iter().any(|e| matches!(e, HookEvent::ToolError { error, .. } if error.contains("blocked-by-test"))));

        // 2. Modify rewrites args before execution, and mutating success emits ServerEvent::Invalidate
        let mod_events = Arc::new(Mutex::new(Vec::new()));
        let mod_bus = AgentHookBus::new();
        mod_bus.register(Arc::new(ScriptedHook {
            events: mod_events.clone(),
            mode: "modify".into(),
        }));
        let invoker_mod = KernelCodeModeInvoker {
            db,
            interactions: kernel.interactions().clone(),
            events_tx: kernel.events_sender().clone(),
            runs: kernel.runs.clone(),
            plugins: kernel.plugins().clone(),
            quickjs: kernel.plugin_runtime().quickjs.clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            reg_weak,
            hooks: mod_bus,
            shadow_checkpoints: None,
            auto_checkpoints: false,
            checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            parent_ctx: ToolCallContext {
                session_id: sid.into(),
                call_id: "c-mod".into(),
                workspace_root: dir.clone(),
                ..ToolCallContext::default()
            },
            access_policy: ToolAccessPolicy::allow_all(),
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        };
        invoker_mod
            .call_tool(
                "workenv_write_file",
                json!({ "path": "orig.txt", "content": "old" })
                    .as_object()
                    .unwrap()
                    .clone(),
            )
            .await
            .expect("modified write must succeed");
        assert!(!dir.join("orig.txt").exists());
        assert_eq!(
            std::fs::read_to_string(dir.join("modified.txt")).unwrap(),
            "hook-rewritten"
        );
        let mut scopes = Vec::new();
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, .. } = ev {
                scopes.push(scope);
            }
        }
        assert!(
            scopes.iter().any(|s| s == mio_model::invalidate_scopes::WORKENV),
            "expected WORKENV invalidation, got: {scopes:?}"
        );
        assert!(
            scopes.iter().any(|s| s == mio_model::invalidate_scopes::WORKSPACE),
            "expected WORKSPACE invalidation, got: {scopes:?}"
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn code_mode_uses_effective_access_in_plan_mode() {
        use mio_tools::{BrowserBackend, BrowserTabInfo, PlatformAdapters};

        struct PlanMockBrowser;
        #[async_trait]
        impl BrowserBackend for PlanMockBrowser {
            fn is_available(&self) -> bool {
                true
            }
            fn backend_name(&self) -> &str {
                "plan-mock"
            }
            async fn open(&self, _url: &str) -> Result<BrowserTabInfo, String> {
                Err("noop".into())
            }
            async fn navigate(&self, _tab: Option<&str>, _url: &str) -> Result<BrowserTabInfo, String> {
                Err("noop".into())
            }
            async fn snapshot(&self, _tab: Option<&str>) -> Result<String, String> {
                Err("noop".into())
            }
            async fn click(&self, _tab: Option<&str>, _sel: &str) -> Result<String, String> {
                Err("noop".into())
            }
            async fn type_text(&self, _tab: Option<&str>, _sel: &str, _txt: &str) -> Result<String, String> {
                Err("noop".into())
            }
            async fn scroll(&self, _tab: Option<&str>, _dy: i32) -> Result<String, String> {
                Err("noop".into())
            }
            async fn eval_js(&self, _tab: Option<&str>, _js: &str) -> Result<String, String> {
                Err("noop".into())
            }
            async fn screenshot(&self, _tab: Option<&str>) -> Result<Vec<u8>, String> {
                Ok(vec![137, 80, 78, 71, 13, 10, 26, 10])
            }
            async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
                Ok(Vec::new())
            }
            async fn back(&self, _tab: Option<&str>) -> Result<String, String> {
                Err("noop".into())
            }
            async fn close(&self, _tab: Option<&str>) -> Result<String, String> {
                Err("noop".into())
            }
            async fn wait(&self, _ms: u64) -> Result<String, String> {
                Ok("ok".into())
            }
        }

        let dir = std::env::temp_dir().join(format!("mio-cm-plan-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let mut adapters = PlatformAdapters::minimal("windows");
        adapters.browser = Some(Arc::new(PlanMockBrowser));
        let kernel = AgentKernel::with_adapters(db.clone(), dir.clone(), adapters);
        let sid = "sess-cm-plan";
        kernel
            .interactions()
            .set_permission_direct(sid, SessionPermission::Plan);

        let reg_weak = Arc::new(OnceLock::new());
        let _ = reg_weak.set(Arc::downgrade(kernel.tools()));
        let invoker = KernelCodeModeInvoker {
            db,
            interactions: kernel.interactions().clone(),
            events_tx: kernel.events_sender().clone(),
            runs: kernel.runs.clone(),
            plugins: kernel.plugins().clone(),
            quickjs: kernel.plugin_runtime().quickjs.clone(),
            mcp_runtime: kernel.mcp_runtime().clone(),
            reg_weak,
            hooks: mio_agent::AgentHookBus::new(),
            shadow_checkpoints: None,
            auto_checkpoints: false,
            checkpoint_taken: std::sync::atomic::AtomicBool::new(false),
            parent_ctx: ToolCallContext {
                session_id: sid.into(),
                call_id: "c-plan".into(),
                workspace_root: dir.clone(),
                ..ToolCallContext::default()
            },
            access_policy: ToolAccessPolicy::allow_all(),
            call_count: AtomicUsize::new(0),
            exclusive_lock: tokio::sync::Mutex::new(()),
        };

        let deny_save = invoker
            .call_tool(
                "browser_screenshot",
                json!({ "save_path": "shot.png" }).as_object().unwrap().clone(),
            )
            .await
            .expect_err("browser_screenshot with save_path must be DENIED in PLAN mode");
        assert!(deny_save.contains("PLAN"), "got: {deny_save}");

        let ok_shot = invoker
            .call_tool("browser_screenshot", Map::new())
            .await
            .expect("browser_screenshot without save_path must be ALLOWED in PLAN mode");
        assert!(ok_shot.to_string().contains("已截取"), "got: {ok_shot}");

        let ok_list = invoker
            .call_tool(
                "workenv_process",
                json!({ "action": "list" }).as_object().unwrap().clone(),
            )
            .await
            .expect("workenv_process(list) must be ALLOWED in PLAN mode");
        assert!(ok_list.to_string().contains("无托管进程"), "got: {ok_list}");

        let _ = std::fs::remove_dir_all(&dir);
    }
}
