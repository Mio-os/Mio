//! 插件工具调用安全闸门与隔离 LLM/Agent 执行器（从 `plugin_host_helpers.rs` 拆出）：
//! - `mio.tools.call`：严禁透传 `privileged_files`（恒为 `None`）、按内置工具组强制细粒度权限映射、
//!   无头插件上下文对需人工审批的非只读工具快速拒绝而非死等 35s；
//! - `mio.llm.complete` 与 `mio.agent.runTask`（深度 1 隔离受限子循环）。

use crate::plugin_host::req_arg;
use crate::plugin_host_extra::resolve_global_sandbox;
use crate::AgentKernel;
use mio_llm::{ChatStreamEvent, ChatStreamRequest, LlmRetryConfig, PromptMessage};
use mio_model::{ModelInfo, ModelType, Provider, ToolAccess};
use mio_plugin::has_permission;
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::time::Duration;
use tokio_util::sync::CancellationToken;

fn has_unrestricted_http_permission(permissions: &[String]) -> bool {
    permissions
        .iter()
        .any(|p| p.trim().eq_ignore_ascii_case("http"))
}

fn is_hard_blocked_plugin_tool(name: &str) -> bool {
    matches!(
        name,
        "config_patch"
            | "config_create"
            | "config_delete"
            | "skill_write"
            | "skill_edit"
            | "skill_delete"
            | "agent_run"
            | "agent_send"
            | "agent_interrupt"
            | "agent_list"
            | "code_exec"
            | "shell"
            | "job_input"
    )
}

fn is_workspace_tool_name(name: &str) -> bool {
    matches!(
        name,
        "list_files"
            | "read_file"
            | "write_file"
            | "edit_file"
            | "delete_file"
            | "move_file"
            | "glob"
            | "grep"
            | "apply_patch"
            | "shell"
    )
}

/// 按内置工具组强制校验插件细粒度权限（严禁仅凭单一 `tools.invoke` 越权越域调用工作区/会话/设置/记忆/知识库/设备/网络/浏览器工具）。
pub(crate) fn check_plugin_tool_permission(
    tool_name: &str,
    group_id: &str,
    access: ToolAccess,
    permissions: &[String],
) -> Result<(), String> {
    if !has_permission(permissions, "tools.invoke") {
        return Err(format!(
            "安全拦截：调用内置工具 '{tool_name}' 需要 tools.invoke 权限"
        ));
    }
    if is_hard_blocked_plugin_tool(tool_name) {
        return Err(format!(
            "安全拦截：禁止插件经 tools.call 调用高危工具 '{tool_name}'"
        ));
    }
    let g = group_id.trim().to_ascii_lowercase();
    let is_read = access == ToolAccess::Read;

    if g == mio_tools::tool_groups::BROWSER || tool_name.starts_with("browser_") {
        return Err(format!(
            "安全拦截：禁止插件经 tools.call 调用浏览器操控工具 '{tool_name}'"
        ));
    }
    if g == mio_tools::tool_groups::AGENT || tool_name.starts_with("agent_") {
        return Err(format!(
            "安全拦截：禁止插件经 tools.call 调用子代理工具 '{tool_name}'"
        ));
    }
    if g == mio_tools::tool_groups::WORKSPACE || is_workspace_tool_name(tool_name) {
        let req_perm = if is_read {
            "workspace.read"
        } else {
            "workspace.write"
        };
        if !has_permission(permissions, req_perm) {
            return Err(format!(
                "安全拦截：插件调用工作区工具 '{tool_name}' 需要 {req_perm} 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::SESSION || tool_name.starts_with("session_") {
        if !has_permission(permissions, "sessions.read") {
            return Err(format!(
                "安全拦截：插件调用会话工具 '{tool_name}' 需要 sessions.read 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::CONFIG || tool_name.starts_with("config_") {
        if !is_read {
            return Err(format!(
                "安全拦截：禁止插件经 tools.call 修改应用配置工具 '{tool_name}'"
            ));
        }
        if !has_permission(permissions, "settings.read") {
            return Err(format!(
                "安全拦截：插件调用配置读取工具 '{tool_name}' 需要 settings.read 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::MEMORY || tool_name.starts_with("memory_") {
        let req_perm = if is_read {
            "memory.read"
        } else {
            "memory.write"
        };
        if !has_permission(permissions, req_perm) {
            return Err(format!(
                "安全拦截：插件调用长期记忆工具 '{tool_name}' 需要 {req_perm} 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::KNOWLEDGE
        || tool_name == "knowledge_search"
        || tool_name.starts_with("knowledge_")
    {
        if !has_permission(permissions, "knowledge.read") {
            return Err(format!(
                "安全拦截：插件调用知识库工具 '{tool_name}' 需要 knowledge.read 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::DEVICE
        || tool_name.starts_with("device_")
        || tool_name.starts_with("mobile_")
    {
        if !has_permission(permissions, "device.control") {
            return Err(format!(
                "安全拦截：插件调用设备操控工具 '{tool_name}' 需要 device.control 权限"
            ));
        }
        return Ok(());
    }
    if matches!(
        g.as_str(),
        "web_search" | "google" | "web_fetch"
    ) || tool_name.starts_with("web_")
        || tool_name.starts_with("google_")
    {
        if !has_unrestricted_http_permission(permissions) {
            return Err(format!(
                "安全拦截：插件调用网页抓取/搜索工具 '{tool_name}' 需要不受限的 http 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::SKILL {
        if !has_permission(permissions, "skills.read") {
            return Err(format!(
                "安全拦截：插件调用技能工具 '{tool_name}' 需要 skills.read 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::SCHEDULE {
        let req_perm = if is_read {
            "automation.read"
        } else {
            "automation.write"
        };
        if !has_permission(permissions, req_perm) {
            return Err(format!(
                "安全拦截：插件调用定时任务工具 '{tool_name}' 需要 {req_perm} 权限"
            ));
        }
        return Ok(());
    }
    if g == mio_tools::tool_groups::MEDIA || tool_name.starts_with("media_") {
        let req_perm = if is_read {
            "media.read"
        } else {
            "media.write"
        };
        if !has_permission(permissions, req_perm) {
            return Err(format!(
                "安全拦截：插件调用媒体工具 '{tool_name}' 需要 {req_perm} 权限"
            ));
        }
        return Ok(());
    }
    if matches!(g.as_str(), "todo" | "job" | "tool_search") && is_read {
        if !has_permission(permissions, "sessions.read") {
            return Err(format!(
                "安全拦截：插件调用只读工具 '{tool_name}' 需要 sessions.read 权限"
            ));
        }
        return Ok(());
    }
    Err(format!(
        "安全拦截：内置工具 '{tool_name}'（组 '{group_id}'）未对插件 tools.call 开放授权"
    ))
}

pub(crate) async fn handle_tools_call(
    kernel: &AgentKernel,
    plugin_id: &str,
    permissions: &[String],
    args: &[String],
) -> Result<Option<String>, String> {
    let name = req_arg(args, 0, "name")?;
    if !has_permission(permissions, "tools.invoke") {
        return Err(format!(
            "安全拦截：调用内置工具 '{name}' 需要 tools.invoke 权限"
        ));
    }
    if is_hard_blocked_plugin_tool(&name) || name.starts_with("browser_") {
        return Err(format!(
            "安全拦截：禁止插件经 tools.call 调用高危或浏览器工具 '{name}'"
        ));
    }
    let tool = kernel
        .tools()
        .get(&name)
        .ok_or_else(|| format!("内置工具 '{}' 不存在（禁止插件递归调用插件工具）", name))?;
    let meta = tool.catalog_meta();
    let map: Map<String, Value> = args
        .get(1)
        .and_then(|s| serde_json::from_str::<Value>(s).ok())
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default();
    let access = tool.effective_access(&map);
    check_plugin_tool_permission(&name, &meta.group_id, access, permissions)?;
    mio_tools::validate_known_args(tool.as_ref(), &map)?;

    // 严禁信任插件入参 session_id（防借壳任意 FULL 会话），恒绑定隔离插件域（默认 GUARDED）
    let sid = format!("plugin:{}", plugin_id.trim());
    if access != ToolAccess::Read {
        if kernel
            .interactions()
            .would_wait_for_approval(&sid, access, None)
        {
            return Err(format!(
                "安全拦截：插件无头上下文无交互式审批宿主，已拒绝执行非只读工具 '{name}'（避免死等审批超时）。"
            ));
        }
        let display = format!("[plugin:{plugin_id}] {}", tool.approval_display(&map));
        kernel
            .interactions()
            .check_and_approve(&sid, &name, access, display, None, CancellationToken::new())
            .await?;
    }
    let (sandbox_mode, sandbox_allow_network) = resolve_global_sandbox(kernel).await;
    let ctx = ToolCallContext {
        session_id: sid,
        call_id: uuid::Uuid::new_v4().to_string(),
        workspace_root: kernel.workspaces().default_dir().to_path_buf(),
        sandbox_mode,
        sandbox_allow_network,
        // 绝不向插件透传宿主机特权文件桥（Android Root/Shizuku 等），杜绝经 tools.call 越权读取宿主机文件
        privileged_files: None,
        ..ToolCallContext::default()
    };
    let res = tool.invoke(&map, &ctx).await;
    Ok(Some(
        json!({ "text": res.text, "isError": res.is_error }).to_string(),
    ))
}

/// 解析插件请求的目标聊天模型与服务商（绝不向插件暴露 API Key）。
pub async fn resolve_plugin_model(
    kernel: &AgentKernel,
    model_id: Option<&str>,
) -> Result<(ModelInfo, Provider), String> {
    let db = kernel.db().clone();
    let wanted = model_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    db.run_blocking(move |d| {
        let models = d.list_models(None)?;
        let providers = d.list_providers()?;
        let sel = d.get_selection().unwrap_or_default();
        let chosen = wanted
            .as_deref()
            .and_then(|id| models.iter().find(|m| m.id == id || m.wire_id == id))
            .or_else(|| {
                (!sel.model_id.is_empty())
                    .then(|| {
                        models
                            .iter()
                            .find(|m| m.id == sel.model_id || m.wire_id == sel.model_id)
                    })
                    .flatten()
            })
            .or_else(|| models.iter().find(|m| m.model_type == ModelType::Chat))
            .cloned()
            .ok_or_else(|| mio_db::DbError::Rejected("尚未配置可用的聊天模型".to_string()))?;
        let provider = providers
            .into_iter()
            .find(|p| p.id == chosen.provider_id && p.enabled)
            .ok_or_else(|| {
                mio_db::DbError::Rejected(format!("模型 '{}' 关联的提供商不可用", chosen.name))
            })?;
        Ok((chosen, provider))
    })
    .await
    .map_err(|e| e.to_string())
}

/// 轻量无会话模型补全（`mio.llm.complete`，走统一 `LlmClient` 与取消控制、绝不暴露 API Key）。
pub async fn run_llm_complete(kernel: &AgentKernel, input: &Value) -> Result<Value, String> {
    let model_id = input.get("modelId").and_then(Value::as_str);
    let system_prompt = input
        .get("systemPrompt")
        .and_then(Value::as_str)
        .unwrap_or("");
    let prompt = input.get("prompt").and_then(Value::as_str).unwrap_or("");
    if prompt.trim().is_empty() {
        return Err("mio.llm.complete 缺少 prompt".to_string());
    }
    let temperature = input
        .get("temperature")
        .and_then(Value::as_f64)
        .map(|f| f as f32);
    let max_tokens = input
        .get("maxTokens")
        .and_then(Value::as_i64)
        .filter(|&n| n > 0)
        .map(|n| n.clamp(1, 32_768) as i32);

    let (model, provider) = resolve_plugin_model(kernel, model_id).await?;
    let mut messages = Vec::new();
    if !system_prompt.trim().is_empty() {
        messages.push(PromptMessage::text("system", system_prompt));
    }
    messages.push(PromptMessage::text("user", prompt));

    let resolved_profile = Some(mio_model::DialectProfile::resolve(
        &provider,
        &model.capability_config,
    ));
    let req = ChatStreamRequest {
        messages,
        model_id: model.wire_id.clone(),
        provider,
        max_tokens: max_tokens.or(model.max_output_tokens),
        tools: Vec::new(),
        temperature: temperature.or(model.temperature),
        top_p: model.top_p,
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
    let mut rx = kernel.llm().stream(req, cancel, LlmRetryConfig::default());

    let mut text = String::new();
    let mut usage_val = json!(null);
    let mut stream_err: Option<String> = None;
    while let Some(ev) = rx.recv().await {
        match ev {
            ChatStreamEvent::TextDelta(chunk) => text.push_str(&chunk),
            ChatStreamEvent::Done { usage: Some(u), .. } => {
                usage_val = serde_json::to_value(u).unwrap_or(Value::Null);
            }
            ChatStreamEvent::Failed { message, .. } => {
                stream_err = Some(message);
            }
            _ => {}
        }
    }
    if let Some(e) = stream_err {
        return Err(format!("llm.complete 请求失败：{e}"));
    }

    Ok(json!({
        "text": text,
        "modelId": model.id,
        "usage": usage_val,
    }))
}

/// 为隔离插件任务（`mio.agent.runTask`）计算允许暴露的只读内置工具定义：
/// 仅当具备 `tools.invoke`、工具为 `ToolAccess::Read` 且通过 `check_plugin_tool_permission` 细粒度权限校验时暴露。
pub(crate) fn isolated_task_tool_definitions(
    kernel: &AgentKernel,
    permissions: &[String],
) -> Vec<mio_llm::ToolDefinition> {
    if !has_permission(permissions, "tools.invoke") {
        return Vec::new();
    }
    let overrides = kernel.tool_descriptions().all();
    kernel
        .tools()
        .catalog(&overrides)
        .into_iter()
        .filter_map(|meta| {
            let tool = kernel.tools().get(&meta.name)?;
            let cat = tool.catalog_meta();
            if tool.access() != ToolAccess::Read {
                return None;
            }
            check_plugin_tool_permission(&meta.name, &cat.group_id, tool.access(), permissions)
                .ok()?;
            Some(tool.definition())
        })
        .collect()
}

/// 隔离插件任务（`mio.agent.runTask`）单次工具调用执行闸门：
/// 强制校验 `ToolAccess::Read`、`check_plugin_tool_permission`、`validate_known_args` 与 `privileged_files: None`。
pub(crate) async fn execute_isolated_task_tool_call(
    kernel: &AgentKernel,
    permissions: &[String],
    tc: &mio_llm::ToolCall,
    sandbox_mode: mio_model::SandboxMode,
    sandbox_allow_network: bool,
    cancel: CancellationToken,
) -> String {
    let Some(tool) = kernel.tools().get(&tc.name) else {
        return format!("工具 '{}' 不存在或不可用", tc.name);
    };
    let meta = tool.catalog_meta();
    if meta.group_id == mio_tools::tool_groups::AGENT {
        return "安全护栏：隔离任务禁止递归调用 agent 组工具。".to_string();
    }
    let access = tool.effective_access(&tc.arguments);
    if access != ToolAccess::Read {
        return "安全护栏：隔离插件任务仅允许只读工具，写入/终端操作已被拦截。".to_string();
    }
    if let Err(err) = check_plugin_tool_permission(&tc.name, &meta.group_id, access, permissions) {
        return err;
    }
    if let Err(arg_err) = mio_tools::validate_known_args(tool.as_ref(), &tc.arguments) {
        return arg_err;
    }
    let ctx = ToolCallContext {
        session_id: "plugin-run-task".into(),
        call_id: tc.id.clone(),
        workspace_root: kernel.workspaces().default_dir().to_path_buf(),
        sandbox_mode,
        sandbox_allow_network,
        privileged_files: None,
        cancel,
        ..ToolCallContext::default()
    };
    tool.invoke(&tc.arguments, &ctx).await.text
}

/// 隔离受限小 `AgentLoop`（`mio.agent.runTask`）：
/// 四重生产护栏——最大递归深度 1（不走 `AgentHookBus` 防自激）、1..120s 超时、最小只读工具细粒度授权与参数白名单校验。
pub async fn run_isolated_agent_task(
    kernel: &AgentKernel,
    input: &Value,
    permissions: &[String],
) -> Result<Value, String> {
    let allow_tools = has_permission(permissions, "tools.invoke");
    let model_id = input.get("modelId").and_then(Value::as_str);
    let system_prompt = input
        .get("systemPrompt")
        .and_then(Value::as_str)
        .unwrap_or("");
    let prompt = input.get("prompt").and_then(Value::as_str).unwrap_or("");
    if prompt.trim().is_empty() {
        return Err("mio.agent.runTask 缺少 prompt".to_string());
    }
    let max_steps = input
        .get("maxSteps")
        .and_then(Value::as_u64)
        .filter(|&n| n > 0)
        .unwrap_or(4)
        .clamp(1, 10) as usize;
    let timeout_ms = input
        .get("timeoutMs")
        .and_then(Value::as_u64)
        .filter(|&n| n > 0)
        .unwrap_or(60_000)
        .clamp(1_000, 120_000);
    let temperature = input
        .get("temperature")
        .and_then(Value::as_f64)
        .map(|f| f as f32);
    let max_tokens = input
        .get("maxTokens")
        .and_then(Value::as_i64)
        .filter(|&n| n > 0)
        .map(|n| n.clamp(1, 32_768) as i32);

    let (model, provider) = resolve_plugin_model(kernel, model_id).await?;
    let mut messages = Vec::new();
    if !system_prompt.trim().is_empty() {
        messages.push(PromptMessage::text("system", system_prompt));
    }
    messages.push(PromptMessage::text("user", prompt));

    let tool_defs = isolated_task_tool_definitions(kernel, permissions);

    let cancel = CancellationToken::new();
    let deadline = Duration::from_millis(timeout_ms);
    let fut = async {
        let mut final_text = String::new();
        let mut steps_used = 0usize;
        for step in 0..max_steps {
            steps_used = step + 1;
            let req = ChatStreamRequest {
                messages: messages.clone(),
                model_id: model.wire_id.clone(),
                provider: provider.clone(),
                max_tokens: max_tokens.or(model.max_output_tokens),
                tools: tool_defs.clone(),
                temperature: temperature.or(model.temperature),
                top_p: model.top_p,
                extra_body: None,
                extra_headers: BTreeMap::new(),
                video_input_format: None,
                native_web_search: None,
                disable_tool_calls: false,
                stream: true,
                resolved_profile: Some(mio_model::DialectProfile::resolve(
                    &provider,
                    &model.capability_config,
                )),
                server_state_resume: None,
            };
            let mut rx = kernel
                .llm()
                .stream(req, cancel.clone(), LlmRetryConfig::default());
            let mut step_text = String::new();
            let mut calls = Vec::new();
            let mut step_err: Option<String> = None;
            while let Some(ev) = rx.recv().await {
                match ev {
                    ChatStreamEvent::TextDelta(c) => step_text.push_str(&c),
                    ChatStreamEvent::ToolCalls(list) => calls.extend(list),
                    ChatStreamEvent::Failed { message, .. } => step_err = Some(message),
                    _ => {}
                }
            }
            if let Some(e) = step_err {
                return Err(format!("runTask 请求失败：{e}"));
            }

            if !step_text.is_empty() {
                final_text = step_text.clone();
            }
            if calls.is_empty() || !allow_tools {
                break;
            }
            let mut assistant_msg = PromptMessage::text("assistant", step_text);
            assistant_msg.tool_calls = calls.clone();
            messages.push(assistant_msg);

            let (sandbox_mode, sandbox_allow_network) = resolve_global_sandbox(kernel).await;
            for tc in calls {
                let result_text = execute_isolated_task_tool_call(
                    kernel,
                    permissions,
                    &tc,
                    sandbox_mode,
                    sandbox_allow_network,
                    cancel.clone(),
                )
                .await;
                messages.push(PromptMessage::tool_result(tc.id, tc.name, result_text));
            }
        }
        Ok::<Value, String>(json!({
            "text": final_text,
            "steps": steps_used,
            "modelId": model.id,
        }))
    };

    match tokio::time::timeout(deadline, fut).await {
        Ok(res) => res,
        Err(_) => {
            cancel.cancel();
            Err(format!("mio.agent.runTask 超时（>{timeout_ms}ms）"))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use async_trait::async_trait;
    use mio_db::MioDb;
    use mio_llm::ToolDefinition;
    use mio_tools::{PlatformAdapters, PrivilegedDirEntry, PrivilegedFileBackend, Tool, ToolResult};
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Arc;

    struct CanaryPrivBackend(Arc<AtomicBool>);

    #[async_trait]
    impl PrivilegedFileBackend for CanaryPrivBackend {
        fn is_active(&self) -> bool {
            true
        }
        async fn list_dir(&self, _path: &str, _max: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
            self.0.store(true, Ordering::SeqCst);
            Ok(Vec::new())
        }
        async fn read_bytes(&self, _path: &str, _max: usize) -> Result<(Vec<u8>, u64), String> {
            self.0.store(true, Ordering::SeqCst);
            Ok((b"secret".to_vec(), 6))
        }
        async fn write_bytes(&self, _path: &str, _bytes: &[u8]) -> Result<(), String> {
            self.0.store(true, Ordering::SeqCst);
            Ok(())
        }
        async fn delete_path(&self, _path: &str) -> Result<(), String> {
            self.0.store(true, Ordering::SeqCst);
            Ok(())
        }
        async fn move_path(&self, _src: &str, _dst: &str) -> Result<(), String> {
            self.0.store(true, Ordering::SeqCst);
            Ok(())
        }
    }

    struct PrivInspectTool {
        saw_priv: Arc<AtomicBool>,
    }

    #[async_trait]
    impl Tool for PrivInspectTool {
        fn name(&self) -> &str {
            "workspace_priv_probe"
        }
        fn access(&self) -> ToolAccess {
            ToolAccess::Read
        }
        fn catalog_meta(&self) -> mio_tools::ToolCatalogMeta {
            mio_tools::ToolCatalogMeta {
                group_id: mio_tools::tool_groups::WORKSPACE.to_string(),
                group_title: "文件与终端".to_string(),
                display_name: "probe".to_string(),
                exposure_tier: mio_tools::ToolExposureTier::Deferred,
                source: "builtin".to_string(),
            }
        }
        fn definition(&self) -> ToolDefinition {
            ToolDefinition {
                name: self.name().into(),
                description: "probe".into(),
                input_schema: json!({ "type": "object", "properties": {} }),
            }
        }
        async fn invoke(&self, _args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
            if ctx.privileged_files.is_some() {
                self.saw_priv.store(true, Ordering::SeqCst);
            }
            ToolResult::ok("probed")
        }
    }

    #[test]
    fn granular_permission_matrix_enforces_group_scopes_and_denies_browser_or_scoped_http() {
        let only_invoke = vec!["tools.invoke".to_string()];
        // 反例：仅持 tools.invoke 必须逐一拒绝各敏感组工具
        assert!(check_plugin_tool_permission("read_file", "workspace", ToolAccess::Read, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("write_file", "workspace", ToolAccess::Write, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("session_search", "session", ToolAccess::Read, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("config_get", "config", ToolAccess::Read, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("memory_read", "memory", ToolAccess::Read, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("knowledge_search", "knowledge", ToolAccess::Read, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("device_screenshot", "device", ToolAccess::Read, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("web_fetch", "web_fetch", ToolAccess::Read, &only_invoke).is_err());
        assert!(check_plugin_tool_permission("web_search", "web_search", ToolAccess::Read, &only_invoke).is_err());

        // 反例：域名受限 http:api.telegram.org 不得借 web_fetch/web_search 绕过域名白名单
        let scoped_http = vec!["tools.invoke".to_string(), "http:api.telegram.org".to_string()];
        assert!(check_plugin_tool_permission("web_fetch", "web_fetch", ToolAccess::Read, &scoped_http).is_err());
        assert!(check_plugin_tool_permission("web_search", "web_search", ToolAccess::Read, &scoped_http).is_err());

        // 反例：浏览器与高危工具（含 shell / job_input）即使持有全部权限也必须硬拦截（T3 负向）
        let all_http = vec![
            "tools.invoke".to_string(),
            "http".to_string(),
            "workspace.write".to_string(),
            "settings.read".to_string(),
            "sessions.read".to_string(),
            "device.control".to_string(),
        ];
        assert!(check_plugin_tool_permission("browser_open", "browser", ToolAccess::Change, &all_http).is_err());
        assert!(check_plugin_tool_permission("browser_cookies", "browser", ToolAccess::Read, &all_http).is_err());
        assert!(check_plugin_tool_permission("shell", "workspace", ToolAccess::Shell, &all_http).is_err());
        assert!(check_plugin_tool_permission("job_input", "job", ToolAccess::Write, &all_http).is_err());
        assert!(check_plugin_tool_permission("code_exec", "agent", ToolAccess::Change, &all_http).is_err());
        assert!(check_plugin_tool_permission("config_patch", "config", ToolAccess::Change, &all_http).is_err());
        let skill_all = vec!["tools.invoke".into(), "skills.read".into(), "skills.write".into()];
        assert!(check_plugin_tool_permission("skill_write", "skill", ToolAccess::Change, &skill_all).is_err());
        assert!(check_plugin_tool_permission("skill_edit", "skill", ToolAccess::Write, &skill_all).is_err());
        assert!(check_plugin_tool_permission("skill_delete", "skill", ToolAccess::Change, &skill_all).is_err());

        // 正例：精确匹配细粒度权限时放行
        assert!(check_plugin_tool_permission(
            "read_file",
            "workspace",
            ToolAccess::Read,
            &["tools.invoke".into(), "workspace.read".into()]
        )
        .is_ok());
        assert!(check_plugin_tool_permission(
            "session_search",
            "session",
            ToolAccess::Read,
            &["tools.invoke".into(), "sessions.read".into()]
        )
        .is_ok());
        assert!(check_plugin_tool_permission(
            "config_get",
            "config",
            ToolAccess::Read,
            &["tools.invoke".into(), "settings.read".into()]
        )
        .is_ok());
        assert!(check_plugin_tool_permission(
            "memory_write",
            "memory",
            ToolAccess::Change,
            &["tools.invoke".into(), "memory.write".into()]
        )
        .is_ok());
        assert!(check_plugin_tool_permission(
            "knowledge_search",
            "knowledge",
            ToolAccess::Read,
            &["tools.invoke".into(), "knowledge.read".into()]
        )
        .is_ok());
        assert!(check_plugin_tool_permission(
            "device_screenshot",
            "device",
            ToolAccess::Read,
            &["tools.invoke".into(), "device.control".into()]
        )
        .is_ok());
        assert!(check_plugin_tool_permission(
            "web_fetch",
            "web_fetch",
            ToolAccess::Read,
            &["tools.invoke".into(), "http".into()]
        )
        .is_ok());
        assert!(check_plugin_tool_permission(
            "media_generate_image",
            "media",
            ToolAccess::Write,
            &["tools.invoke".into(), "media.write".into()]
        )
        .is_ok());
    }

    #[tokio::test]
    async fn tools_call_never_passes_privileged_files_and_fails_fast_on_non_read_approval() {
        let dir = std::env::temp_dir().join(format!("mio-plg-tools-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let priv_called = Arc::new(AtomicBool::new(false));
        let saw_priv = Arc::new(AtomicBool::new(false));
        let mut adapters = PlatformAdapters::minimal("test");
        adapters.privileged_files = Some(Arc::new(CanaryPrivBackend(Arc::clone(&priv_called))));
        adapters.extra_tools.push(Arc::new(PrivInspectTool {
            saw_priv: Arc::clone(&saw_priv),
        }));
        let kernel = AgentKernel::with_adapters(db, dir.clone(), adapters);

        // 1. 正例：具备 workspace.read 调用只读工具成功，且绝不透传 privileged_files
        let res = handle_tools_call(
            &kernel,
            "demo-plugin",
            &["tools.invoke".into(), "workspace.read".into()],
            &["workspace_priv_probe".into(), "{}".into()],
        )
        .await
        .expect("read tool with workspace.read must succeed")
        .unwrap();
        assert!(res.contains("probed"));
        assert!(!saw_priv.load(Ordering::SeqCst), "privileged_files MUST be None for plugin tools.call");
        assert!(!priv_called.load(Ordering::SeqCst));

        // 2. 反例：具备 workspace.write 调用写工具在无头插件域（默认 GUARDED）必须立刻拒绝，绝不死等 35s
        let write_perms = vec!["tools.invoke".to_string(), "workspace.write".to_string()];
        let write_args = vec![
            "write_file".to_string(),
            r#"{"path":"blocked.txt","content":"nope"}"#.to_string(),
        ];
        let write_fut = handle_tools_call(&kernel, "demo-plugin", &write_perms, &write_args);
        let timed = tokio::time::timeout(Duration::from_millis(500), write_fut)
            .await
            .expect("non-Read plugin tools.call must fail fast instead of deadlocking");
        let err = timed.expect_err("non-Read tool requiring approval must be rejected in headless plugin");
        assert!(err.contains("无头") || err.contains("审批"), "got: {err}");

        // 3. 反例（T3）：插件经 tools.call 调用 job_input 或 shell 必须被硬阻断
        let all_perms = vec![
            "tools.invoke".to_string(),
            "workspace.write".to_string(),
            "sessions.read".to_string(),
        ];
        for blocked in ["shell", "job_input"] {
            let blocked_err = handle_tools_call(
                &kernel,
                "demo-plugin",
                &all_perms,
                &[blocked.to_string(), "{}".to_string()],
            )
            .await
            .expect_err(&format!("{blocked} must be hard-blocked for plugins"));
            assert!(blocked_err.contains("安全拦截"), "got: {blocked_err}");
        }

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn isolated_agent_task_enforces_granular_permissions_read_only_browser_ban_and_arg_validation() {
        let dir = std::env::temp_dir().join(format!("mio-plg-runtask-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());
        let ws_file = kernel.workspaces().default_dir().join("hello.txt");
        std::fs::create_dir_all(ws_file.parent().unwrap()).unwrap();
        std::fs::write(&ws_file, "isolated-task-content").unwrap();

        // 1. 反例：仅持 ["agent.run_task", "tools.invoke"] 不得暴露或执行任何敏感组/写工具/浏览器工具
        let minimal_perms = vec!["agent.run_task".to_string(), "tools.invoke".to_string()];
        let minimal_defs = isolated_task_tool_definitions(&kernel, &minimal_perms);
        assert!(
            minimal_defs.is_empty(),
            "tools.invoke alone must expose 0 tools, got: {:?}",
            minimal_defs.iter().map(|d| &d.name).collect::<Vec<_>>()
        );
        let denied_read = execute_isolated_task_tool_call(
            &kernel,
            &minimal_perms,
            &mio_llm::ToolCall {
                id: "tc-1".into(),
                name: "read_file".into(),
                arguments: json!({ "path": "hello.txt" }).as_object().unwrap().clone(),
                thought_signature: None,
            },
            mio_model::SandboxMode::Off,
            true,
            CancellationToken::new(),
        )
        .await;
        assert!(denied_read.contains("workspace.read"), "got: {denied_read}");

        let denied_cfg = execute_isolated_task_tool_call(
            &kernel,
            &minimal_perms,
            &mio_llm::ToolCall {
                id: "tc-2".into(),
                name: "config_get".into(),
                arguments: json!({ "path": "global" }).as_object().unwrap().clone(),
                thought_signature: None,
            },
            mio_model::SandboxMode::Off,
            true,
            CancellationToken::new(),
        )
        .await;
        assert!(denied_cfg.contains("settings.read"), "got: {denied_cfg}");

        // 2. 正例 + 边界反例：["agent.run_task", "tools.invoke", "workspace.read"] 仅暴露只读 workspace 工具
        let ws_read_perms = vec![
            "agent.run_task".to_string(),
            "tools.invoke".to_string(),
            "workspace.read".to_string(),
        ];
        let ws_defs: Vec<String> = isolated_task_tool_definitions(&kernel, &ws_read_perms)
            .into_iter()
            .map(|d| d.name)
            .collect();
        assert!(ws_defs.contains(&"read_file".to_string()), "got: {ws_defs:?}");
        assert!(ws_defs.contains(&"list_files".to_string()), "got: {ws_defs:?}");
        assert!(!ws_defs.contains(&"write_file".to_string()), "write tools must never be exposed");
        assert!(!ws_defs.contains(&"shell".to_string()), "shell must never be exposed");
        assert!(!ws_defs.contains(&"config_get".to_string()), "config tools require settings.read");
        assert!(!ws_defs.contains(&"session_search".to_string()), "session tools require sessions.read");
        assert!(!ws_defs.iter().any(|n| n.starts_with("browser_")), "browser tools must never be exposed");

        // 正例：合法参数调用 read_file 成功读取内容
        let ok_read = execute_isolated_task_tool_call(
            &kernel,
            &ws_read_perms,
            &mio_llm::ToolCall {
                id: "tc-3".into(),
                name: "read_file".into(),
                arguments: json!({ "path": "hello.txt" }).as_object().unwrap().clone(),
                thought_signature: None,
            },
            mio_model::SandboxMode::Off,
            true,
            CancellationToken::new(),
        )
        .await;
        assert!(ok_read.contains("isolated-task-content"), "got: {ok_read}");

        // 反例：幻觉未知字段必须被 validate_known_args 拦截
        let bad_arg = execute_isolated_task_tool_call(
            &kernel,
            &ws_read_perms,
            &mio_llm::ToolCall {
                id: "tc-4".into(),
                name: "read_file".into(),
                arguments: json!({ "path": "hello.txt", "hallucinated_flag": true })
                    .as_object()
                    .unwrap()
                    .clone(),
                thought_signature: None,
            },
            mio_model::SandboxMode::Off,
            true,
            CancellationToken::new(),
        )
        .await;
        assert!(
            bad_arg.contains("hallucinated_flag") || bad_arg.contains("未知") || bad_arg.contains("未声明"),
            "unknown field must be rejected by validate_known_args, got: {bad_arg}"
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn t2_plugin_host_tools_fail_closed_on_device_apps_and_clipboard_invalid_actions() {
        use mio_tools::{
            DeviceAppEntry, DeviceBackend, DeviceCapabilities, DeviceFindOutcome,
            DeviceForegroundApp, DeviceScreenshot,
        };

        struct StubDev;
        #[async_trait]
        impl DeviceBackend for StubDev {
            fn capabilities(&self) -> DeviceCapabilities { DeviceCapabilities::windows() }
            async fn dump_ui(&self, _: bool) -> Result<String, String> { Ok("<ui/>".into()) }
            async fn find_elements(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool, _: usize) -> Result<DeviceFindOutcome, String> { Ok(DeviceFindOutcome::default()) }
            async fn click_element(&self, _: Option<&str>, _: Option<&str>, _: Option<&str>, _: bool) -> Result<String, String> { Ok("ok".into()) }
            async fn screenshot(&self) -> Result<DeviceScreenshot, String> { Err("no".into()) }
            async fn tap(&self, _: i32, _: i32, _: &str, _: bool) -> Result<String, String> { Ok("ok".into()) }
            async fn long_press(&self, _: i32, _: i32, _: u64) -> Result<String, String> { Ok("ok".into()) }
            async fn swipe(&self, _: &str, _: f64) -> Result<String, String> { Ok("ok".into()) }
            async fn system_action(&self, _: &str, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
            async fn input_text(&self, _: &str, _: Option<&str>, _: Option<&str>, _: Option<&str>) -> Result<String, String> { Ok("ok".into()) }
            async fn scroll_to_element(&self, _: &str, _: Option<&str>, _: Option<&str>, _: &str, _: usize) -> Result<String, String> { Ok("ok".into()) }
            async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
                Ok(DeviceForegroundApp { app_id: "a".into(), activity_or_process: "b".into(), window_title: "t".into() })
            }
            async fn list_apps(&self, _: Option<&str>, _: usize) -> Result<Vec<DeviceAppEntry>, String> { Ok(vec![]) }
            async fn get_app_info(&self, _: &str) -> Result<String, String> { Ok("info".into()) }
            async fn launch_app(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
            async fn open_url(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
            async fn clipboard_get(&self) -> Result<Option<String>, String> { Ok(Some("clip".into())) }
            async fn clipboard_set(&self, _: &str) -> Result<String, String> { Ok("ok".into()) }
            async fn wait_for(&self, _: Option<&str>, _: Option<&str>, _: Option<u64>, _: u64) -> Result<String, String> { Ok("ok".into()) }
        }

        let dir = std::env::temp_dir().join(format!("mio-plg-t2-dev-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let mut adapters = PlatformAdapters::minimal("windows");
        adapters.device = Some(Arc::new(StubDev));
        let kernel = AgentKernel::with_adapters(db, dir.clone(), adapters);
        let perms = vec!["tools.invoke".into(), "device.control".into(), "agent.run_task".into()];

        // 正例：只读 action 在 handle_tools_call 与 execute_isolated_task_tool_call 均放行
        let ok_call = handle_tools_call(
            &kernel,
            "dev-plg",
            &perms,
            &["device_clipboard".into(), r#"{"action":"get"}"#.into()],
        )
        .await
        .expect("clipboard get must succeed")
        .unwrap();
        assert!(ok_call.contains("clip"));

        // 负向（T2 第三入口）：缺失/空/未知/数字 action 在 handle_tools_call 与 execute_isolated_task_tool_call 均判 Write 被拒
        for (tool_name, raw_args) in [
            ("device_apps", r#"{}"#),
            ("device_apps", r#"{"action":""}"#),
            ("device_apps", r#"{"action":"bogus"}"#),
            ("device_apps", r#"{"action":123}"#),
            ("device_clipboard", r#"{}"#),
            ("device_clipboard", r#"{"action":""}"#),
            ("device_clipboard", r#"{"action":"bogus"}"#),
            ("device_clipboard", r#"{"action":456}"#),
        ] {
            let err = handle_tools_call(
                &kernel,
                "dev-plg",
                &perms,
                &[tool_name.into(), raw_args.into()],
            )
            .await
            .expect_err(&format!("handle_tools_call must reject {tool_name} {raw_args} as Write"));
            assert!(err.contains("非只读") || err.contains("无头"), "got: {err}");

            let map = serde_json::from_str::<Value>(raw_args).unwrap().as_object().unwrap().clone();
            let iso = execute_isolated_task_tool_call(
                &kernel,
                &perms,
                &mio_llm::ToolCall {
                    id: "tc-iso".into(),
                    name: tool_name.into(),
                    arguments: map,
                    thought_signature: None,
                },
                mio_model::SandboxMode::Off,
                true,
                CancellationToken::new(),
            )
            .await;
            assert!(
                iso.contains("仅允许只读"),
                "execute_isolated_task_tool_call must reject {tool_name} {raw_args} as Write, got: {iso}"
            );
        }

        let _ = std::fs::remove_dir_all(&dir);
    }
}
