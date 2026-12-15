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
            let access = parse_plugin_access(tool.access.as_deref());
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
        _ => ToolAccess::Write,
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
) -> Result<String, String> {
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
        cancel: CancellationToken::new(),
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
        let mut current_event = event.clone();
        let mut modified_payload: Option<Value> = None;
        let mut prompt_additions: Vec<String> = Vec::new();
        let mut turn_after_mod: Option<(String, String)> = None;

        for mh in matching {
            if mh.opt_in {
                let allowed = enabled_hooks.as_ref().is_some_and(|list| {
                    list.iter().any(|x| {
                        x == "*" || x == &mh.hook_id || x == ev_snake || x == ev_dot
                    })
                });
                if !allowed {
                    continue;
                }
            } else if let Some(ref allow_list) = enabled_hooks {
                if !allow_list.is_empty()
                    && !allow_list.iter().any(|x| {
                        x == "*" || x == &mh.hook_id || x == ev_snake || x == ev_dot
                    })
                {
                    continue;
                }
            }

            let Some(ref manifest) = mh.plugin.manifest else {
                continue;
            };
            let args = match serde_json::to_value(&current_event) {
                Ok(Value::Object(m)) => m,
                _ => Map::new(),
            };
            let config = serde_json::to_value(self.plugins.config_values(&manifest.id))
                .unwrap_or(Value::Object(Map::new()));
            let Ok(raw) = invoke_plugin_with_tracking(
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
            )
            .await
            else {
                continue;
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
                        if let HookEvent::ToolBefore { arguments, .. } = &mut current_event {
                            *arguments = next_val.clone();
                        }
                        modified_payload = Some(next_val);
                    }
                }
                if let Some(arr) = val.get("promptAdditions").and_then(Value::as_array) {
                    for item in arr {
                        if let Some(s) = item.as_str().map(str::trim).filter(|s| !s.is_empty()) {
                            prompt_additions.push(s.to_string());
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
        .map(|ms| ms.clamp(1_000, 120_000));
    Some(MatchedHook {
        plugin: plugin.clone(),
        hook_id,
        handler,
        priority,
        opt_in,
        timeout_ms,
    })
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
}
