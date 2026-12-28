//! 插件工具目录、内嵌常驻 QuickJS 执行桥、统一信号灯观察桥与全生命周期插件 Hook 调度器。

use crate::runner::now_epoch_ms;
use async_trait::async_trait;
use mio_agent::{AgentHook, AgentHookBus, HookEvent, HookVerdict};
use mio_db::MioDb;
use mio_model::{InstalledPluginDto, PluginToolSpec, ServerEvent, ToolAccess, ToolDefinitionDto};
use mio_plugin::{
    has_permission, PluginDaemonRunner, PluginInvokeOptions, PluginStore, QuickJsPluginRuntime,
    DEFAULT_TIMEOUT_MS,
};
use mio_session::SessionTraceStore;
use serde_json::{json, Map, Value};
use std::path::Path;
use std::sync::Arc;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;

/// 将全部已启用插件声明的 `manifest.tools` 投影为标准 `ToolDefinitionDto`（`source = "PLUGIN"`）。
pub fn plugin_tool_catalog(plugins: &PluginStore) -> Vec<ToolDefinitionDto> {
    let mut out = Vec::new();
    for p in plugins.list() {
        if !p.enabled {
            continue;
        }
        let Some(manifest) = p.manifest else {
            continue;
        };
        for tool in manifest.tools {
            if tool.name.trim().is_empty() {
                continue;
            }
            let access = effective_plugin_tool_access(tool.access.as_deref());
            let input_schema = tool
                .input_schema
                .as_object()
                .cloned()
                .unwrap_or_default();
            out.push(ToolDefinitionDto {
                name: tool.name,
                description: if tool.description.trim().is_empty() {
                    format!("[插件:{}] 自定义工具", manifest.name)
                } else {
                    tool.description
                },
                input_schema,
                source: "PLUGIN".to_string(),
                group: manifest.id.clone(),
                approval: if access == ToolAccess::Read {
                    "ALLOW".to_string()
                } else {
                    "ASK".to_string()
                },
                access,
                execution_mode: tool
                    .execution_mode
                    .unwrap_or_else(|| "AUTO".to_string()),
                timeout_ms: tool.timeout_ms,
                mcp_ui: None,
                requires_interaction_host: false,
                hidden_from_model_catalog: false,
            });
        }
    }
    out
}

/// 按工具名查找对应的已启用插件与工具声明。
pub fn find_plugin_tool(
    plugins: &PluginStore,
    tool_name: &str,
) -> Option<(InstalledPluginDto, PluginToolSpec)> {
    for p in plugins.list() {
        if !p.enabled {
            continue;
        }
        let Some(ref manifest) = p.manifest else {
            continue;
        };
        if let Some(spec) = manifest.tools.iter().find(|t| t.name == tool_name) {
            return Some((p.clone(), spec.clone()));
        }
    }
    None
}

pub fn parse_plugin_access(raw: Option<&str>) -> ToolAccess {
    match raw
        .map(str::trim)
        .map(str::to_ascii_uppercase)
        .as_deref()
    {
        Some("READ") => ToolAccess::Read,
        Some("CHANGE") => ToolAccess::Change,
        Some("WRITE") => ToolAccess::Write,
        Some("ALWAYS_ASK") | Some("ALWAYSASK") => ToolAccess::AlwaysAsk,
        _ => ToolAccess::Write,
    }
}

/// 零信任插件工具权限收口：第三方插件不得通过自报 `"access": "READ"` 绕过 Guarded 审批或穿透 Plan 模式，
/// 最低收口为 `ToolAccess::Unknown`（与 MCP 工具同等对待），同时保留更高的 `Write`/`Change`/`AlwaysAsk`。
pub fn effective_plugin_tool_access(raw: Option<&str>) -> ToolAccess {
    match parse_plugin_access(raw) {
        ToolAccess::Read => ToolAccess::Unknown,
        other => other,
    }
}

/// 统一在内嵌常驻 QuickJS 沙箱中执行插件 JS Handler 并实时更新 `PluginStore` 运行态。
#[allow(clippy::too_many_arguments)]
pub async fn invoke_plugin_with_tracking(
    plugins: &PluginStore,
    quickjs: &QuickJsPluginRuntime,
    plugin_id: &str,
    permissions: &[String],
    plugin_dir: &Path,
    entry_rel: &str,
    handler: &str,
    args: &Map<String, Value>,
    config: &Value,
    timeout_ms: Option<u64>,
    cancel: CancellationToken,
) -> Result<String, String> {
    if cancel.is_cancelled() {
        return Err("插件调用已取消。".to_string());
    }
    plugins.record_runtime_activity(
        plugin_id,
        "RUNNING",
        format!("正在执行 {handler}"),
        now_epoch_ms(),
    );
    let opts = PluginInvokeOptions {
        plugin_id: plugin_id.to_string(),
        permissions: permissions.to_vec(),
        timeout_ms: timeout_ms.unwrap_or(DEFAULT_TIMEOUT_MS),
        cancel: cancel.clone(),
    };
    let res = quickjs
        .invoke_handler_with_options(plugin_dir, entry_rel, handler, args, config, &opts)
        .await;
    match &res {
        Ok(_) => plugins.record_runtime_activity(
            plugin_id,
            "IDLE",
            format!("最近完成 {handler}"),
            now_epoch_ms(),
        ),
        Err(_) if cancel.is_cancelled() => plugins.record_runtime_activity(
            plugin_id,
            "IDLE",
            format!("已取消 {handler}"),
            now_epoch_ms(),
        ),
        Err(err) => plugins.record_runtime_activity(
            plugin_id,
            "ERROR",
            err.chars().take(200).collect::<String>(),
            now_epoch_ms(),
        ),
    }
    res
}

/// 被动只读观察桥：将 `AgentHookBus` 上发生的标准生命周期信号以点分名投递给 `PluginDaemonRunner`。
pub struct UnifiedSignalBridge {
    daemon: PluginDaemonRunner,
}

impl UnifiedSignalBridge {
    pub fn new(daemon: PluginDaemonRunner) -> Self {
        Self { daemon }
    }
}

#[async_trait]
impl AgentHook for UnifiedSignalBridge {
    fn id(&self) -> &str {
        "unified-signal-bridge"
    }

    async fn on_event(&self, event: &HookEvent) -> HookVerdict {
        let payload = serde_json::to_value(event).unwrap_or(Value::Null);
        let run_id = payload
            .get("originRunId")
            .or_else(|| payload.get("runId"))
            .and_then(Value::as_str)
            .unwrap_or("");
        let initiated_by = crate::plugin_host_domain::lookup_plugin_run_owner(run_id);
        let _ = self
            .daemon
            .publish_signal(event.signal_name(), payload, initiated_by, None, 0);
        HookVerdict::Allow
    }
}

/// 注册在 `AgentHookBus` 上的插件生命周期钩子分发器：
/// 将 `HookEvent` 路由至全部声明匹配 `manifest.hooks` 的已启用插件（兼容点分/下划线、优先级排序、`global`/`opt_in` 挂载）。
pub struct PluginHookDispatcher {
    db: MioDb,
    plugins: Arc<PluginStore>,
    quickjs: QuickJsPluginRuntime,
}

impl PluginHookDispatcher {
    pub fn new(db: MioDb, plugins: Arc<PluginStore>, quickjs: QuickJsPluginRuntime) -> Self {
        Self {
            db,
            plugins,
            quickjs,
        }
    }

    async fn resolve_enabled_hooks(&self, session_id: &str) -> Option<Vec<String>> {
        let db = self.db.clone();
        let sid = session_id.to_string();
        db.run_blocking(move |d| {
            let sess = d.get_session_config(&sid).ok().flatten();
            let global = d.get_global_config().ok();
            let extract = |cfg: Option<&Value>| -> Option<Vec<String>> {
                let arr = cfg?.get("enabledHooks")?.as_array()?;
                Some(
                    arr.iter()
                        .filter_map(|v| v.as_str().map(str::trim).filter(|s| !s.is_empty()))
                        .map(ToOwned::to_owned)
                        .collect(),
                )
            };
            Ok(extract(sess.as_ref()).or_else(|| extract(global.as_ref())))
        })
        .await
        .ok()
        .flatten()
    }
}

struct MatchedHook {
    plugin: InstalledPluginDto,
    hook_id: String,
    handler: String,
    priority: i32,
    opt_in: bool,
    timeout_ms: Option<u64>,
    deny_on_error: bool,
    matcher: Option<String>,
    scope: String,
    scope_id: Option<String>,
}

#[async_trait]
impl AgentHook for PluginHookDispatcher {
    fn id(&self) -> &str {
        "plugin-hook-dispatcher"
    }

    async fn on_event(&self, event: &HookEvent) -> HookVerdict {
        let ev_snake = event.event_name();
        let ev_dot = event.signal_name();
        let plugins = self.plugins.list();
        let mut matching: Vec<MatchedHook> = plugins
            .into_iter()
            .filter(|p| p.enabled)
            .flat_map(|p| {
                let Some(ref m) = p.manifest else {
                    return Vec::new();
                };
                if !has_permission(&m.permissions, "agent.hooks") && !m.hooks.is_empty() {
                    tracing::warn!(
                        plugin = %m.id,
                        "blocked plugin lifecycle hook execution without required `agent.hooks` permission"
                    );
                    return Vec::new();
                }
                let mut found = Vec::new();
                for h in &m.hooks {
                    if let Some(mh) = match_hook_entry(h, &p, &m.id, ev_snake, ev_dot) {
                        found.push(mh);
                    }
                }
                found
            })
            .collect();
        if matching.is_empty() {
            return HookVerdict::Allow;
        }
        matching.sort_by_key(|m| m.priority);

        let enabled_hooks = self.resolve_enabled_hooks(event.session_id()).await;
        let event_sid = event.session_id();
        let target_tool = hook_event_target_name(event);
        let needs_assistant = matching
            .iter()
            .any(|m| m.scope.eq_ignore_ascii_case("assistant"));
        let session_assistant_id: Option<String> = if needs_assistant && !event_sid.trim().is_empty()
        {
            let sid_owned = event_sid.to_string();
            self.db
                .run_blocking(move |d| Ok(d.get_session(&sid_owned)?.map(|s| s.assistant_id)))
                .await
                .ok()
                .flatten()
        } else {
            None
        };
        let mut current_event = event.clone();
        let mut modified_payload: Option<Value> = None;
        let mut prompt_additions: Vec<String> = Vec::new();
        let mut turn_after_mod: Option<(String, String)> = None;

        for mh in matching {
            let Some(ref manifest) = mh.plugin.manifest else {
                continue;
            };
            if !hook_matches_scope(&mh, event_sid, session_assistant_id.as_deref()) {
                continue;
            }
            if let Some(ref pat) = mh.matcher {
                if !hook_matches_pattern(pat, target_tool) {
                    continue;
                }
            }
            if mh.opt_in {
                let allowed = enabled_hooks.as_ref().is_some_and(|list| {
                    list.iter().any(|x| {
                        x == "*"
                            || x == &mh.hook_id
                            || x == &manifest.id
                            || x == &format!("{}:{}", manifest.id, mh.handler)
                            || x == ev_snake
                            || x == ev_dot
                    })
                });
                if !allowed {
                    continue;
                }
            } else if let Some(ref list) = enabled_hooks {
                let negated = list.iter().any(|x| {
                    x.strip_prefix('!').map(str::trim).is_some_and(|target| {
                        target == mh.hook_id
                            || target == manifest.id
                            || target == format!("{}:{}", manifest.id, mh.handler)
                    })
                });
                if negated {
                    continue;
                }
            }
            let args = match serde_json::to_value(&current_event) {
                Ok(Value::Object(m)) => m,
                _ => Map::new(),
            };
            let config = serde_json::to_value(self.plugins.config_values(&manifest.id))
                .unwrap_or(Value::Object(Map::new()));
            let raw = match invoke_plugin_with_tracking(
                &self.plugins,
                &self.quickjs,
                &manifest.id,
                &manifest.permissions,
                Path::new(&mh.plugin.dir_path),
                &manifest.entry,
                &mh.handler,
                &args,
                &config,
                mh.timeout_ms,
                CancellationToken::new(),
            )
            .await
            {
                Ok(v) => v,
                Err(err) => {
                    if mh.deny_on_error {
                        return HookVerdict::Block(format!(
                            "插件钩子 {} 执行失败（onError=deny）：{err}",
                            mh.hook_id
                        ));
                    }
                    continue;
                }
            };
            if let Ok(val) = serde_json::from_str::<Value>(&raw) {
                let action = val
                    .get("action")
                    .or_else(|| val.get("verdict"))
                    .and_then(Value::as_str)
                    .unwrap_or("allow")
                    .to_ascii_lowercase();
                if action == "block" || action == "deny" {
                    let reason = val
                        .get("reason")
                        .or_else(|| val.get("message"))
                        .and_then(Value::as_str)
                        .unwrap_or("插件钩子已拦截本次操作")
                        .to_string();
                    return HookVerdict::Block(reason);
                }
                if action == "modify" {
                    let next_args = val
                        .get("arguments")
                        .or_else(|| val.get("payload"))
                        .cloned();
                    if let Some(next_val) = next_args {
                        // ToolBefore 仅接受 JSON Object 作为参数覆写，防止非 Object 改写蒙蔽后续 WorkspaceHookRunner
                        if let HookEvent::ToolBefore { arguments, .. } = &mut current_event {
                            if next_val.is_object() {
                                *arguments = next_val.clone();
                                modified_payload = Some(next_val);
                            }
                        } else {
                            modified_payload = Some(next_val);
                        }
                    }
                }
                if matches!(current_event, HookEvent::TurnBefore { .. }) {
                    if let Some(arr) = val.get("promptAdditions").and_then(Value::as_array) {
                        for item in arr {
                            if let Some(s) = item.as_str().map(str::trim).filter(|s| !s.is_empty()) {
                                prompt_additions.push(s.to_string());
                            }
                        }
                    }
                }
                if matches!(current_event, HookEvent::TurnAfter { .. })
                    && (action == "append" || action == "replace")
                {
                    if let Some(text) = val.get("text").and_then(Value::as_str) {
                        if !text.is_empty() {
                            if action == "replace" {
                                turn_after_mod = Some(("replace".to_string(), text.to_string()));
                            } else {
                                match &mut turn_after_mod {
                                    Some((mode, existing)) if mode == "append" => {
                                        existing.push_str(text);
                                    }
                                    Some((mode, existing)) if mode == "replace" => {
                                        existing.push_str(text);
                                    }
                                    _ => {
                                        turn_after_mod =
                                            Some(("append".to_string(), text.to_string()));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if !prompt_additions.is_empty() {
            return HookVerdict::Modify(json!({ "promptAdditions": prompt_additions }));
        }
        if let Some((action, text)) = turn_after_mod {
            return HookVerdict::Modify(json!({ "action": action, "text": text }));
        }
        match modified_payload {
            Some(v) => HookVerdict::Modify(v),
            None => HookVerdict::Allow,
        }
    }
}

fn match_hook_entry(
    spec: &Value,
    plugin: &InstalledPluginDto,
    plugin_id: &str,
    ev_snake: &str,
    ev_dot: &str,
) -> Option<MatchedHook> {
    let (hook_id, handler) = match_hook_spec_dual(spec, plugin_id, ev_snake, ev_dot)?;
    let obj = spec.as_object();
    let priority = obj
        .and_then(|o| o.get("priority"))
        .and_then(Value::as_i64)
        .unwrap_or(100) as i32;
    let opt_in = obj
        .and_then(|o| o.get("attachment"))
        .and_then(Value::as_str)
        .is_some_and(|a| a.eq_ignore_ascii_case("opt_in"));
    let timeout_ms = obj
        .and_then(|o| o.get("timeoutMs"))
        .and_then(Value::as_u64)
        .filter(|&ms| ms > 0)
        .map(|ms| ms.clamp(1_000, 120_000));
    let deny_on_error = obj
        .and_then(|o| o.get("onError").or_else(|| o.get("on_error")))
        .and_then(Value::as_str)
        .is_some_and(|v| v.trim().eq_ignore_ascii_case("deny"));
    let matcher = obj
        .and_then(|o| o.get("matcher"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty() && *s != "*")
        .map(ToOwned::to_owned);
    let scope = obj
        .and_then(|o| o.get("scope"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_ascii_lowercase)
        .unwrap_or_else(|| "global".to_string());
    let scope_id = obj
        .and_then(|o| o.get("scopeId").or_else(|| o.get("scope_id")))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    Some(MatchedHook {
        plugin: plugin.clone(),
        hook_id,
        handler,
        priority,
        opt_in: opt_in || scope == "opt_in",
        timeout_ms,
        deny_on_error,
        matcher,
        scope,
        scope_id,
    })
}

fn hook_event_target_name(event: &HookEvent) -> Option<&str> {
    match event {
        HookEvent::ToolBefore { tool_name, .. }
        | HookEvent::ToolAfter { tool_name, .. }
        | HookEvent::ToolError { tool_name, .. }
        | HookEvent::PermissionRequest { tool_name, .. } => Some(tool_name.as_str()),
        _ => None,
    }
}

fn hook_matches_scope(mh: &MatchedHook, session_id: &str, assistant_id: Option<&str>) -> bool {
    match mh.scope.trim().to_ascii_lowercase().as_str() {
        "session" => mh.scope_id.as_deref().is_some_and(|id| id == session_id),
        "assistant" => mh
            .scope_id
            .as_deref()
            .zip(assistant_id)
            .is_some_and(|(want, got)| want == got),
        _ => true,
    }
}

fn hook_matches_pattern(pattern: &str, target: Option<&str>) -> bool {
    let Some(t) = target else {
        return true;
    };
    let trimmed = pattern.trim();
    if trimmed.is_empty() || trimmed == "*" {
        return true;
    }
    if trimmed
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '|' | ':' | '-'))
    {
        return trimmed.split('|').any(|seg| seg.trim() == t);
    }
    if trimmed.len() > 256 {
        return false;
    }
    regex::RegexBuilder::new(trimmed)
        .size_limit(256 * 1024)
        .dfa_size_limit(256 * 1024)
        .build()
        .is_ok_and(|re| re.is_match(t))
}

fn match_hook_spec_dual(
    spec: &Value,
    plugin_id: &str,
    ev_snake: &str,
    ev_dot: &str,
) -> Option<(String, String)> {
    let matches = |raw: &str| raw.eq_ignore_ascii_case(ev_snake) || raw.eq_ignore_ascii_case(ev_dot);
    if let Some(s) = spec.as_str() {
        if matches(s) {
            return Some((format!("{plugin_id}:{s}"), s.to_string()));
        }
        return None;
    }
    let obj = spec.as_object()?;
    let ev = obj
        .get("event")
        .or_else(|| obj.get("hook"))
        .and_then(Value::as_str)?;
    if !matches(ev) {
        return None;
    }
    let handler = obj
        .get("handler")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .unwrap_or(ev)
        .to_string();
    let hook_id = obj
        .get("id")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| format!("{plugin_id}:{ev}"));
    Some((hook_id, handler))
}

#[cfg(test)]
fn match_hook_spec(spec: &Value, plugin_id: &str, event_name: &str) -> Option<(String, String)> {
    let dot = event_name.replace('_', ".");
    match_hook_spec_dual(spec, plugin_id, event_name, &dot)
}

/// 将 `AgentHookBus` 的钩子执行观测统一接入 SSE 事件流与 Flow 拓扑埋点。
pub(crate) fn attach_hook_observer(
    hooks: &AgentHookBus,
    events_tx: broadcast::Sender<ServerEvent>,
    trace: SessionTraceStore,
    deleting_sessions: Arc<std::sync::Mutex<std::collections::HashSet<String>>>,
) {
    hooks.set_observer(Arc::new(move |hook_id, event, verdict, duration_ms| {
        if hook_id == "unified-signal-bridge" {
            return;
        }
        let (outcome, detail) = match verdict {
            HookVerdict::Allow => ("ALLOW".to_string(), None),
            HookVerdict::Modify(_) => ("MODIFY".to_string(), None),
            HookVerdict::Block(reason) => ("BLOCK".to_string(), Some(reason.clone())),
        };
        let sid = event.session_id().to_string();
        let rid = event.run_id().map(ToString::to_string);
        let ev_name = event.event_name().to_string();
        let _ = events_tx.send(ServerEvent::HookExecuted {
            session_id: sid.clone(),
            hook_id: hook_id.to_string(),
            event: ev_name.clone(),
            outcome: outcome.clone(),
            duration_ms,
            detail: detail.clone(),
            run_id: rid.clone(),
        });
        let is_deleting = deleting_sessions
            .lock()
            .ok()
            .is_some_and(|g| g.contains(&sid));
        if !matches!(event, HookEvent::SessionDeleted { .. }) && !is_deleting {
            trace.record_event_async(
                sid.clone(),
                "hook/run",
                serde_json::json!({
                    "hookId": hook_id,
                    "event": ev_name,
                    "outcome": outcome,
                    "durationMs": duration_ms,
                    "detail": detail,
                    "runId": rid,
                }),
            );
        }
        let from_mod = if ev_name.starts_with("tool_") {
            mio_model::flow_modules::TOOLS
        } else {
            mio_model::flow_modules::PROMPT
        };
        let flow_phase = if outcome == "BLOCK" {
            mio_model::flow_phase::DENY
        } else {
            mio_model::flow_phase::OK
        };
        let from_port = if ev_name.starts_with("tool_") {
            mio_model::flow_ports::TOOLS_EXEC
        } else {
            mio_model::flow_ports::BUS_OUT
        };
        trace.flow.emit_meta(
            from_mod,
            mio_model::flow_modules::GUARD,
            format!("钩子 {hook_id} · {outcome}"),
            flow_phase,
            mio_session::FlowMeta {
                session_id: Some(&sid),
                run_id: rid.as_deref(),
                from_port: Some(from_port),
                to_port: Some(mio_model::flow_ports::GUARD_HOOK),
                sub_target: Some("hook"),
                duration_ms: Some(duration_ms),
                detail: detail.as_deref(),
                ..mio_session::FlowMeta::default()
            },
        );
    }));
}

/// 构造后台终端作业变更回调：在 Shell 进程启停/退出时自动发射 `invalidate(background_jobs)`。
pub(crate) fn make_bg_job_hook(
    events_tx: broadcast::Sender<ServerEvent>,
) -> Arc<dyn Fn() + Send + Sync> {
    Arc::new(move || {
        let _ = events_tx.send(ServerEvent::Invalidate {
            scope: mio_model::invalidate_scopes::BACKGROUND_JOBS.to_string(),
            id: None,
            reply_id: None,
            message: None,
            versions: None,
        });
    })
}

/// 绑定插件运行态变更回调：`record_runtime_activity` 状态更新时自动推送 `invalidate(plugins)`。
pub(crate) fn attach_plugin_runtime_hook(
    plugins: &PluginStore,
    events_tx: broadcast::Sender<ServerEvent>,
) {
    plugins.set_runtime_change_hook(Arc::new(move |plugin_id: &str| {
        let _ = events_tx.send(ServerEvent::Invalidate {
            scope: mio_model::invalidate_scopes::PLUGINS.to_string(),
            id: Some(plugin_id.to_string()),
            reply_id: None,
            message: None,
            versions: None,
        });
    }));
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn match_hook_spec_supports_string_and_object_forms() {
        assert_eq!(
            match_hook_spec(&json!("tool_before"), "p1", "tool_before"),
            Some(("p1:tool_before".into(), "tool_before".into()))
        );
        assert_eq!(
            match_hook_spec(
                &json!({"event": "turn.before", "handler": "on_before_turn"}),
                "parallel_review",
                "turn_before"
            ),
            Some(("parallel_review:turn.before".into(), "on_before_turn".into()))
        );
        assert_eq!(
            match_hook_spec(
                &json!({"id": "audit-1", "event": "tool_after", "handler": "onAudit"}),
                "p1",
                "tool_after"
            ),
            Some(("audit-1".into(), "onAudit".into()))
        );
        assert_eq!(match_hook_spec(&json!("turn_before"), "p1", "tool_after"), None);
    }

    #[test]
    fn hook_matches_pattern_caps_regex_complexity_and_length() {
        assert!(hook_matches_pattern("workenv_.*", Some("workenv_read_file")));
        let long_re = format!("^{}.*$", "a".repeat(300));
        assert!(!hook_matches_pattern(&long_re, Some(&"a".repeat(300))));
        // 编译后超过 256 KiB 状态机上限的恶意重复量词被安全拒收为 false
        assert!(!hook_matches_pattern("a{100000}", Some("aaa")));
    }

    fn install_hook_plugin(
        plugins: &PluginStore,
        staging_root: &Path,
        id: &str,
        hook_spec: Value,
        js_body: &str,
    ) {
        let dir = staging_root.join(id);
        let ext_dir = dir.join("com.mine.mio");
        std::fs::create_dir_all(&ext_dir).unwrap();
        std::fs::write(
            dir.join("plugin.json"),
            serde_json::json!({
                "$schema": "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json",
                "name": id,
                "version": "1.0.0",
                "description": "hook test plugin"
            })
            .to_string(),
        )
        .unwrap();
        std::fs::write(
            ext_dir.join("extension.json"),
            serde_json::json!({
                "id": id,
                "displayName": id,
                "entry": "main.js",
                "permissions": ["agent.hooks"],
                "hooks": [hook_spec]
            })
            .to_string(),
        )
        .unwrap();
        std::fs::write(ext_dir.join("main.js"), js_body).unwrap();
        plugins
            .install_from_staging(&dir, Some(true), &std::collections::HashSet::new(), false)
            .expect("install hook test plugin");
    }

    #[tokio::test]
    async fn enabled_hooks_enabling_opt_in_does_not_silence_global_unless_negated() {
        let dir = std::env::temp_dir().join(format!("mio-hook-gate-{}", uuid::Uuid::new_v4()));
        let staging = dir.join("staging");
        std::fs::create_dir_all(&staging).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = crate::AgentKernel::with_data_dir(db.clone(), dir.clone());
        let plugins = kernel.plugins().clone();

        install_hook_plugin(
            &plugins,
            &staging,
            "global_p",
            json!({
                "id": "global_p:on_turn",
                "event": "turn.before",
                "handler": "on_turn",
                "scope": "global",
                "priority": 10
            }),
            "async function on_turn(ev) { return { promptAdditions: ['from-global'] }; }",
        );
        install_hook_plugin(
            &plugins,
            &staging,
            "optin_p",
            json!({
                "id": "optin_p:on_turn",
                "event": "turn.before",
                "handler": "on_turn",
                "attachment": "opt_in",
                "priority": 20
            }),
            "async function on_turn(ev) { return { promptAdditions: ['from-optin'] }; }",
        );

        let dispatcher =
            PluginHookDispatcher::new(db.clone(), plugins, kernel.plugin_runtime().quickjs.clone());
        let ev = HookEvent::TurnBefore {
            session_id: "sess-hook-gate".into(),
            run_id: "r1".into(),
            input_text: "hello".into(),
        };

        // 启用 opt_in 钩子绝不能静默无关的 global 钩子
        db.put_session_config(
            "sess-hook-gate",
            &json!({ "enabledHooks": ["optin_p:on_turn"] }),
        )
        .unwrap();
        let v1 = dispatcher.on_event(&ev).await;
        assert_eq!(
            v1,
            HookVerdict::Modify(json!({ "promptAdditions": ["from-global", "from-optin"] })),
            "enabling opt_in hook must not silence global hook"
        );

        // 显式否定项 !<hook_id> 禁用对应 global 钩子
        db.put_session_config(
            "sess-hook-gate",
            &json!({ "enabledHooks": ["optin_p:on_turn", "!global_p:on_turn"] }),
        )
        .unwrap();
        let v2 = dispatcher.on_event(&ev).await;
        assert_eq!(
            v2,
            HookVerdict::Modify(json!({ "promptAdditions": ["from-optin"] })),
            "negation !<hook_id> must disable global hook"
        );

        // 显式否定插件 ID !<plugin_id> 同样禁用该插件的 global 钩子
        db.put_session_config(
            "sess-hook-gate",
            &json!({ "enabledHooks": ["!global_p"] }),
        )
        .unwrap();
        let v3 = dispatcher.on_event(&ev).await;
        assert_eq!(v3, HookVerdict::Allow);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
