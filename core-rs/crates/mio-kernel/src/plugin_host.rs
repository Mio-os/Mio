//! 内核全量插件宿主桥（`KernelPluginHost` + `PluginRuntimeBundle`）：
//! 经零环 `KernelUpgrader` 将 QuickJS 插件沙箱的 `mio.*` 异步调用全部路由至真实 `AgentKernel` 领域服务。

use crate::agent_tools::KernelUpgrader;
use crate::plugin_host_helpers::{
    handle_media_voice_tools_data, media_file_slice, run_isolated_agent_task, run_llm_complete,
};
use crate::workspace_hooks::WorkspaceHooksManager;
use crate::AgentKernel;
use async_trait::async_trait;
use mio_model::NewChatDto;
use mio_plugin::{
    has_permission, PluginDaemonRunner, PluginHostDispatcher, PluginHttpClient, PluginKvStore,
    PluginStore, PluginWebSocketHub, PluginWsConnectRequest, QuickJsPluginRuntime,
};
use serde_json::{json, Value};
use std::path::Path;
use std::sync::{Arc, OnceLock};

/// 收纳所有插件与工作区护栏运行态底座（单字段挂载在 `AgentKernel` 上，避免 `lib.rs` 字段膨胀）。
#[derive(Clone)]
pub struct PluginRuntimeBundle {
    pub quickjs: QuickJsPluginRuntime,
    pub ws_hub: PluginWebSocketHub,
    pub daemon: PluginDaemonRunner,
    pub kv: Arc<PluginKvStore>,
    pub workspace_hooks: WorkspaceHooksManager,
    pub shadow_checkpoints: Option<mio_tools::ShadowGitCheckpointManager>,
    pub upgrader_slot: Arc<OnceLock<KernelUpgrader>>,
}

impl PluginRuntimeBundle {
    pub fn open(data_dir: &Path, plugins: Arc<PluginStore>) -> Self {
        let kv = Arc::new(PluginKvStore::open(plugins.root().join(".data")));
        let ws_hub = PluginWebSocketHub::new();
        let upgrader_slot = Arc::new(OnceLock::new());
        let host = Arc::new(KernelPluginHost {
            upgrader_slot: Arc::clone(&upgrader_slot),
            plugins: Arc::clone(&plugins),
            kv: Arc::clone(&kv),
            http: PluginHttpClient::new(),
            ws_hub: ws_hub.clone(),
        });
        let quickjs = QuickJsPluginRuntime::new(host);
        let daemon = PluginDaemonRunner::new(plugins, quickjs.clone(), ws_hub.clone());
        let workspace_hooks = WorkspaceHooksManager::open(data_dir);
        let shadow_checkpoints = mio_tools::ShadowGitCheckpointManager::open(data_dir).ok();
        Self {
            quickjs,
            ws_hub,
            daemon,
            kv,
            workspace_hooks,
            shadow_checkpoints,
            upgrader_slot,
        }
    }

    pub fn bind_upgrader(&self, upgrader: KernelUpgrader) {
        let _ = self.upgrader_slot.set(upgrader);
    }
}

struct KernelPluginHost {
    upgrader_slot: Arc<OnceLock<KernelUpgrader>>,
    plugins: Arc<PluginStore>,
    kv: Arc<PluginKvStore>,
    http: PluginHttpClient,
    ws_hub: PluginWebSocketHub,
}

impl KernelPluginHost {
    fn kernel(&self) -> Result<AgentKernel, String> {
        self.upgrader_slot
            .get()
            .and_then(|u| u())
            .ok_or_else(|| "AgentKernel 尚未完成初始化或已关闭".to_string())
    }
}

#[async_trait]
impl PluginHostDispatcher for KernelPluginHost {
    async fn call_bridge(
        &self,
        plugin_id: &str,
        permissions: &[String],
        bridge_name: &str,
        args: Vec<String>,
    ) -> Result<Option<String>, String> {
        // 1. 私有内置（零内核依赖，始终可用）
        match bridge_name {
            "__mio_config_get" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                let val = self
                    .plugins
                    .config_values(plugin_id)
                    .get(k)
                    .cloned()
                    .unwrap_or_default();
                return Ok(Some(val));
            }
            "__mio_config_all" => {
                let map = self.plugins.config_values(plugin_id);
                return Ok(Some(serde_json::to_string(&map).unwrap_or_else(|_| "{}".into())));
            }
            "__mio_kv_get" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                return Ok(self.kv.get(plugin_id, k));
            }
            "__mio_kv_set" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                let v = args.get(1).map(String::as_str).unwrap_or("");
                self.kv.set(plugin_id, k, v)?;
                return Ok(Some("ok".to_string()));
            }
            "__mio_kv_remove" => {
                let k = args.first().map(String::as_str).unwrap_or("");
                self.kv.remove(plugin_id, k)?;
                return Ok(Some("ok".to_string()));
            }
            "__mio_kv_keys" => {
                return Ok(Some(
                    serde_json::to_string(&self.kv.keys(plugin_id)).unwrap_or_else(|_| "[]".into()),
                ));
            }
            "__mio_log" => {
                let lvl = args.first().map(String::as_str).unwrap_or("info");
                let msg = args.get(1).map(String::as_str).unwrap_or("");
                tracing::info!(plugin = %plugin_id, level = %lvl, "{msg}");
                return Ok(Some("ok".to_string()));
            }
            "__mio_ws_connect" => {
                let raw = args.first().map(String::as_str).unwrap_or("{}");
                let req: PluginWsConnectRequest =
                    serde_json::from_str(raw).map_err(|e| format!("mio.ws.connect 参数非法：{e}"))?;
                let st = self.ws_hub.connect(plugin_id, permissions, req).await?;
                return Ok(Some(serde_json::to_string(&st).map_err(|e| e.to_string())?));
            }
            "__mio_ws_send" => {
                let cid = args.first().map(String::as_str).unwrap_or("default");
                let text = args.get(1).cloned().unwrap_or_default();
                return Ok(Some(if self.ws_hub.send(plugin_id, cid, text) {
                    "true".to_string()
                } else {
                    "false".to_string()
                }));
            }
            "__mio_ws_close" => {
                let raw = args.first().map(String::as_str).unwrap_or("{}");
                let v: Value = serde_json::from_str(raw).unwrap_or_else(|_| json!({}));
                let cid = v
                    .get("connectionId")
                    .and_then(Value::as_str)
                    .unwrap_or("default");
                let code = v.get("code").and_then(Value::as_u64).unwrap_or(1000) as u16;
                let reason = v
                    .get("reason")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                return Ok(Some(if self.ws_hub.close(plugin_id, cid, code, reason) {
                    "true".to_string()
                } else {
                    "false".to_string()
                }));
            }
            "__mio_ws_status" => {
                let cid = args.first().map(String::as_str).unwrap_or("default");
                let st = self.ws_hub.status(plugin_id, cid);
                return Ok(Some(serde_json::to_string(&st).map_err(|e| e.to_string())?));
            }
            "__mio_ws_list" => {
                let list = self.ws_hub.list(plugin_id);
                return Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?));
            }
            _ => {}
        }

        let kernel = self.kernel()?;
        let res = match bridge_name {
            "__mio_http_request" => {
                let raw = args.first().map(String::as_str).unwrap_or("{}");
                let parsed_req: Value = serde_json::from_str(raw).unwrap_or_else(|_| json!({}));
                let resolved_body = if let Some(bm) = parsed_req.get("bodyMedia").and_then(Value::as_object) {
                    let reference = bm
                        .get("reference")
                        .and_then(Value::as_str)
                        .ok_or_else(|| "bodyMedia 缺少 reference".to_string())?;
                    if !has_permission(permissions, "media.read")
                        && !(has_permission(permissions, "media.write")
                            && reference.starts_with("mio-video://v1/"))
                    {
                        return Err("bodyMedia 上传需要 media.read 权限".to_string());
                    }
                    let offset = bm.get("offset").and_then(Value::as_u64).unwrap_or(0);
                    let length = bm.get("length").and_then(Value::as_u64);
                    let k_bg = kernel.clone();
                    let ref_bg = reference.to_string();
                    let (bytes, mime) = tokio::task::spawn_blocking(move || {
                        media_file_slice(&k_bg, &ref_bg, offset, length)
                    })
                    .await
                    .map_err(|e| format!("读取上传媒体分片线程异常：{e}"))??;
                    Some((bytes, Some(mime)))
                } else {
                    None
                };
                let resp = self
                    .http
                    .execute_json(permissions, raw, resolved_body)
                    .await?;
                Ok(Some(serde_json::to_string(&resp).map_err(|e| e.to_string())?))
            }
            "__mio_events_emit" => {
                let ev_name = args.first().map(String::as_str).unwrap_or("").trim();
                if !ev_name.starts_with("custom.") {
                    return Err("mio.events.emit 仅允许发射 custom.* 自定义信号灯".to_string());
                }
                let payload: Value = args
                    .get(1)
                    .and_then(|s| serde_json::from_str(s).ok())
                    .unwrap_or(Value::Null);
                let depth = kernel
                    .plugin_runtime()
                    .daemon
                    .current_event_depth(plugin_id)
                    .saturating_add(1);
                let seq = kernel.plugin_runtime().daemon.publish_signal(
                    ev_name.to_string(),
                    payload,
                    Some(plugin_id.to_string()),
                    None,
                    depth,
                )?;
                Ok(Some(json!({ "ok": true, "seq": seq }).to_string()))
            }
            "__mio_turn_report_activity" => {
                let label = args.first().cloned().unwrap_or_default();
                crate::plugin_host_domain::project_turn_activity(&kernel, &label);
                Ok(Some("ok".to_string()))
            }
            _ if crate::plugin_host_extra::is_system_extra_bridge(bridge_name) => {
                crate::plugin_host_extra::handle_system_extra_bridges(&kernel, bridge_name, &args)
                    .await
            }
            _ if crate::plugin_host_domain::is_domain_bridge(bridge_name) => {
                crate::plugin_host_domain::handle_domain_bridges(&kernel, bridge_name, &args).await
            }
            _ if bridge_name.starts_with("__mio_sessions_")
                || bridge_name.starts_with("__mio_messages_")
                || bridge_name.starts_with("__mio_assistants_")
                || bridge_name.starts_with("__mio_models_")
                || bridge_name.starts_with("__mio_presets_")
                || bridge_name.starts_with("__mio_settings_")
                || bridge_name.starts_with("__mio_stats_")
                || bridge_name.starts_with("__mio_providers_")
                || bridge_name.starts_with("__mio_mcp_") =>
            {
                crate::plugin_host_messages::handle_db_bridges(
                    &kernel,
                    permissions,
                    bridge_name,
                    &args,
                )
                .await
            }
            _ if bridge_name.starts_with("__mio_agent_") || bridge_name == "__mio_llm_complete" => {
                handle_agent_llm_bridges(&kernel, plugin_id, permissions, bridge_name, &args).await
            }
            _ => {
                handle_media_voice_tools_data(&kernel, plugin_id, permissions, bridge_name, &args)
                    .await
            }
        };
        if res.is_ok() {
            crate::plugin_host_helpers::emit_plugin_write_invalidate(&kernel, bridge_name, &args);
        }
        res
    }
}

async fn handle_agent_llm_bridges(
    kernel: &AgentKernel,
    plugin_id: &str,
    permissions: &[String],
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    match bridge_name {
        "__mio_agent_send" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let input: Value = args
                .get(1)
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let parts = crate::plugin_host_domain::parse_agent_send_parts(&input)?;
            let new_chat = NewChatDto::default();
            let (resolved_sid, reply) = kernel
                .send_chat(Some(sid), &new_chat, parts, "external")
                .await?;
            crate::plugin_host_domain::record_plugin_run_owner(&reply.run_id, plugin_id);
            Ok(Some(
                json!({
                    "ok": true,
                    "runId": reply.run_id,
                    "sessionId": resolved_sid,
                    "queued": reply.queued,
                })
                .to_string(),
            ))
        }
        "__mio_agent_stop" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let stopped = kernel.stop_session(&sid).await.is_some();
            Ok(Some(if stopped { "true".into() } else { "false".into() }))
        }
        "__mio_agent_status" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let running = kernel.is_session_running(&sid).await;
            Ok(Some(json!({ "sessionId": sid, "running": running }).to_string()))
        }
        "__mio_agent_steer" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let input: Value = args
                .get(1)
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let parts = crate::plugin_host_domain::parse_agent_send_parts(&input)?;
            let queued = kernel.enqueue_steer(&sid, parts, "external").await;
            Ok(Some(json!({ "ok": queued, "queued": queued }).to_string()))
        }
        "__mio_agent_regenerate" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let mid = args
                .get(1)
                .map(|s| s.trim())
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            let target_mid = match mid {
                Some(m) => m,
                None => {
                    let s = sid.clone();
                    kernel
                        .db()
                        .run_blocking(move |d| d.get_timeline(&s))
                        .await
                        .map_err(|e| e.to_string())?
                        .messages
                        .into_iter()
                        .rev()
                        .find(|m| m.role == mio_model::ChatRole::Assistant)
                        .map(|m| m.id)
                        .ok_or_else(|| "当前会话没有可重新生成的助手消息".to_string())?
                }
            };
            let reply_id = uuid::Uuid::new_v4().to_string();
            let run_id = kernel.regenerate(&sid, &target_mid, &reply_id).await?;
            if let Some(ref rid) = run_id {
                crate::plugin_host_domain::record_plugin_run_owner(rid, plugin_id);
            }
            let started = run_id.is_some();
            Ok(Some(
                json!({ "ok": started, "started": started, "runId": run_id }).to_string(),
            ))
        }
        "__mio_agent_compact" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let res = kernel.compress_session(&sid).await?;
            let mut val = serde_json::to_value(&res).map_err(|e| e.to_string())?;
            if let Some(obj) = val.as_object_mut() {
                let compacted = obj
                    .get("foldedCount")
                    .and_then(Value::as_i64)
                    .unwrap_or(0)
                    > 0;
                obj.entry("compacted".to_string()).or_insert(json!(compacted));
            }
            Ok(Some(val.to_string()))
        }
        "__mio_agent_run_task" => {
            let input: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let out = run_isolated_agent_task(kernel, &input, permissions).await?;
            Ok(Some(out.to_string()))
        }
        "__mio_llm_complete" => {
            let input: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let out = run_llm_complete(kernel, &input).await?;
            Ok(Some(out.to_string()))
        }
        other => Err(format!("未知 Agent/LLM 桥接方法：{other}")),
    }
}

pub(crate) fn req_arg(args: &[String], idx: usize, name: &str) -> Result<String, String> {
    args.get(idx)
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .ok_or_else(|| format!("缺少必填参数 {name}"))
}
