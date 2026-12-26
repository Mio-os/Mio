//! 插件宿主数据库领域桥（从 `plugin_host.rs` 拆出，保持主入口精简）：
//! - 会话/消息/助手/模型/预设/设置/统计/提供商/MCP 桥接；
//! - 严格实施跨会话隔离（`__mio_messages_get`/`delete` 校验 `msg.session_id == sid`）；
//! - 严禁仅凭 `assistants.read` 泄露全局配置（`__mio_assistants_config` 强制校验 `settings.read`）；
//! - 全部写删 DB 异常经 `tracing::warn!` 留痕，杜绝 `.is_ok()` 静默吞错。

use crate::plugin_host::req_arg;
use crate::AgentKernel;
use mio_model::{Assistant, ChatMessagePart, NewChatDto, TavernPreset};
use mio_plugin::has_permission;
use serde_json::{json, Value};

pub(crate) async fn handle_db_bridges(
    kernel: &AgentKernel,
    permissions: &[String],
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    if bridge_name.starts_with("__mio_sessions_") || bridge_name.starts_with("__mio_messages_") {
        return handle_session_message_bridges(kernel, bridge_name, args).await;
    }
    if bridge_name.starts_with("__mio_assistants_")
        || bridge_name.starts_with("__mio_models_")
        || bridge_name.starts_with("__mio_presets_")
    {
        return handle_assistant_preset_bridges(kernel, permissions, bridge_name, args).await;
    }
    handle_settings_meta_bridges(kernel, bridge_name, args).await
}

async fn handle_session_message_bridges(
    kernel: &AgentKernel,
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    let db = kernel.db().clone();
    match bridge_name {
        "__mio_sessions_list" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let aid = q
                .get("assistantId")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            let limit = q
                .get("limit")
                .and_then(Value::as_u64)
                .filter(|&v| v > 0)
                .unwrap_or(50)
                .clamp(1, 200) as usize;
            let list = db
                .run_blocking(move |d| d.list_sessions(aid.as_deref(), None))
                .await
                .map_err(|e| e.to_string())?;
            let out: Vec<_> = list.into_iter().take(limit).collect();
            Ok(Some(serde_json::to_string(&out).map_err(|e| e.to_string())?))
        }
        "__mio_sessions_get" => {
            let id = req_arg(args, 0, "sessionId")?;
            let item = db
                .run_blocking(move |d| d.get_session(&id))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&item).map_err(|e| e.to_string())?))
        }
        "__mio_sessions_get_config" => {
            let id = req_arg(args, 0, "sessionId")?;
            let cfg = db
                .run_blocking(move |d| d.get_session_config(&id))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&cfg).map_err(|e| e.to_string())?))
        }
        "__mio_sessions_create" => {
            let v: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let title_opt = v
                .get("title")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            let req = NewChatDto {
                assistant_id: v
                    .get("assistantId")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
                model_id: v
                    .get("modelId")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
                workspace_id: v
                    .get("workspaceId")
                    .and_then(Value::as_str)
                    .map(ToOwned::to_owned),
                draft_config: v.get("draftConfig").filter(|x| !x.is_null()).cloned(),
                workspace: v.get("workspace").filter(|x| !x.is_null()).cloned(),
                permission_mode: None,
            };
            let mut created = kernel.create_session(&req).await?;
            if let Some(title) = title_opt {
                let cid = created.id.clone();
                let cid_log = cid.clone();
                let t = title.clone();
                match db.run_blocking(move |d| d.rename_session(&cid, &t)).await {
                    Ok(()) => created.title = title,
                    Err(err) => {
                        tracing::warn!(session_id = %cid_log, error = %err, "插件创建会话后设置标题失败");
                    }
                }
            }
            Ok(Some(
                serde_json::to_string(&created).map_err(|e| e.to_string())?,
            ))
        }
        "__mio_sessions_update" => {
            let id = req_arg(args, 0, "sessionId")?;
            let patch: Value = args
                .get(1)
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let updated = db
                .run_blocking(move |d| {
                    if let Some(title) = patch.get("title").and_then(Value::as_str) {
                        d.rename_session(&id, title)?;
                    }
                    if let Some(aid) = patch.get("assistantId").and_then(Value::as_str) {
                        d.set_session_assistant(&id, Some(aid))?;
                    }
                    d.get_session(&id)
                })
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(
                serde_json::to_string(&updated).map_err(|e| e.to_string())?,
            ))
        }
        "__mio_sessions_update_config" => {
            let id = req_arg(args, 0, "sessionId")?;
            let patch: Value = args
                .get(1)
                .and_then(|s| serde_json::from_str(s).ok())
                .ok_or_else(|| "mio.sessions.updateConfig 缺少 JSON 对象".to_string())?;
            let cleaned = mio_model::sanitize_session_config_update(&patch)?;
            let merged = db
                .run_blocking(move |d| {
                    if d.get_session(&id)?.is_none() {
                        return Err(mio_db::DbError::Rejected(format!("会话 {id} 不存在")));
                    }
                    if let Err(msg) = d.validate_config_preset_ref(&cleaned)? {
                        return Err(mio_db::DbError::Rejected(msg));
                    }
                    match d.put_session_config_materialized(&id, &Value::Object(cleaned))? {
                        Ok(saved) => Ok(saved),
                        Err(mio_db::SessionConfigOpError::NotFound) => {
                            Err(mio_db::DbError::Rejected(format!("会话 {id} 不存在")))
                        }
                        Err(mio_db::SessionConfigOpError::Invalid(msg)) => {
                            Err(mio_db::DbError::Rejected(msg))
                        }
                    }
                })
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&merged).map_err(|e| e.to_string())?))
        }
        "__mio_sessions_delete" => {
            let id = req_arg(args, 0, "sessionId")?;
            let ok = match kernel.delete_session_clean(&id).await {
                Ok(()) => true,
                Err(err) => {
                    tracing::warn!(session_id = %id, error = %err, "插件删除会话失败");
                    false
                }
            };
            Ok(Some(if ok { "true".into() } else { "false".into() }))
        }
        "__mio_sessions_fork" => {
            let id = req_arg(args, 0, "sessionId")?;
            let new_id = db
                .run_blocking(move |d| d.branch_session(&id))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(json!({ "sessionId": new_id }).to_string()))
        }
        "__mio_messages_list" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let q: Value = args
                .get(1)
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let limit = q
                .get("limit")
                .and_then(Value::as_u64)
                .filter(|&v| v > 0)
                .unwrap_or(50)
                .clamp(1, 200) as usize;
            let role_filter = q
                .get("role")
                .and_then(Value::as_str)
                .map(str::to_ascii_lowercase);
            let tl = db
                .run_blocking(move |d| d.get_timeline(&sid))
                .await
                .map_err(|e| e.to_string())?;
            let mut msgs: Vec<_> = tl
                .messages
                .into_iter()
                .filter(|m| {
                    role_filter
                        .as_deref()
                        .is_none_or(|rf| m.role.as_db_str().eq_ignore_ascii_case(rf))
                })
                .collect();
            if msgs.len() > limit {
                msgs = msgs.split_off(msgs.len() - limit);
            }
            for m in &mut msgs {
                m.parts
                    .retain(|p| !matches!(p, ChatMessagePart::NativeState { .. }));
            }
            Ok(Some(serde_json::to_string(&msgs).map_err(|e| e.to_string())?))
        }
        "__mio_messages_get" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let mid = req_arg(args, 1, "messageId")?;
            let mut msg = db
                .run_blocking(move |d| {
                    let owner = d.get_message_session_id(&mid)?;
                    match owner {
                        None => Ok(None),
                        Some(owner_sid) if owner_sid == sid => d.get_message(&mid),
                        Some(_) => Err(mio_db::DbError::Rejected(format!(
                            "安全拦截：消息 '{mid}' 不属于会话 '{sid}'，拒绝跨会话读取"
                        ))),
                    }
                })
                .await
                .map_err(|e| e.to_string())?;
            if let Some(m) = msg.as_mut() {
                m.parts
                    .retain(|p| !matches!(p, ChatMessagePart::NativeState { .. }));
            }
            Ok(Some(serde_json::to_string(&msg).map_err(|e| e.to_string())?))
        }
        "__mio_messages_append" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let input: Value = args
                .get(1)
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let text = input
                .get("text")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let role = input
                .get("role")
                .and_then(Value::as_str)
                .unwrap_or("user")
                .to_string();
            let mid = uuid::Uuid::new_v4().to_string();
            let parts = vec![ChatMessagePart::Text { content: text }];
            let now = crate::runner::now_epoch_ms();
            let saved = db
                .run_blocking(move |d| {
                    if role.eq_ignore_ascii_case("assistant") {
                        d.append_assistant(&sid, &mid, &parts, None, now, Some(now))
                    } else {
                        d.append_user(&sid, &mid, &parts, "external")
                    }
                })
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&saved).map_err(|e| e.to_string())?))
        }
        "__mio_messages_delete" => {
            let sid = req_arg(args, 0, "sessionId")?;
            let mid = req_arg(args, 1, "messageId")?;
            if kernel.is_session_running(&sid).await {
                return Err("会话正在运行中，无法删除消息".to_string());
            }
            let sid_log = sid.clone();
            let mid_log = mid.clone();
            let res = db
                .run_blocking(move |d| {
                    let owner = d.get_message_session_id(&mid)?;
                    match owner {
                        None => Ok(false),
                        Some(owner_sid) if owner_sid == sid => {
                            d.delete_message(&mid)?;
                            Ok(true)
                        }
                        Some(_) => Err(mio_db::DbError::Rejected(format!(
                            "安全拦截：消息 '{mid}' 不属于会话 '{sid}'，拒绝跨会话删除"
                        ))),
                    }
                })
                .await;
            match res {
                Ok(deleted) => Ok(Some(if deleted { "true".into() } else { "false".into() })),
                Err(mio_db::DbError::Rejected(reason)) => Err(reason),
                Err(err) => {
                    tracing::warn!(session_id = %sid_log, message_id = %mid_log, error = %err, "插件删除消息失败");
                    Ok(Some("false".into()))
                }
            }
        }
        other => Err(format!("未知会话/消息桥接方法：{other}")),
    }
}

async fn handle_assistant_preset_bridges(
    kernel: &AgentKernel,
    permissions: &[String],
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    let db = kernel.db().clone();
    match bridge_name {
        "__mio_assistants_list" => {
            let list = db
                .run_blocking(|d| d.list_assistants())
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_assistants_get" => {
            let id = req_arg(args, 0, "assistantId")?;
            let item = db
                .run_blocking(move |d| d.get_assistant(&id))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&item).map_err(|e| e.to_string())?))
        }
        "__mio_assistants_default" => {
            let item = db
                .run_blocking(|d| {
                    let sel = d.get_selection().unwrap_or_default();
                    if !sel.assistant_id.is_empty() {
                        if let Some(a) = d.get_assistant(&sel.assistant_id)? {
                            return Ok(Some(a));
                        }
                    }
                    Ok(d.list_assistants()?.into_iter().next())
                })
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&item).map_err(|e| e.to_string())?))
        }
        "__mio_assistants_config" => {
            if !has_permission(permissions, "settings.read") {
                return Err(
                    "安全拦截：mio.assistants.getConfig 读取全局配置基线需要 settings.read 权限"
                        .to_string(),
                );
            }
            let id = req_arg(args, 0, "assistantId")?;
            let cfg = db
                .run_blocking(move |d| {
                    let Some(_a) = d.get_assistant(&id)? else {
                        return Ok(None);
                    };
                    Ok(Some(d.get_global_config()?))
                })
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&cfg).map_err(|e| e.to_string())?))
        }
        "__mio_assistants_create" | "__mio_assistants_update" => {
            let raw = if bridge_name == "__mio_assistants_create" {
                args.first().map(String::as_str).unwrap_or("{}")
            } else {
                args.get(1).map(String::as_str).unwrap_or("{}")
            };
            let mut a: Assistant =
                serde_json::from_str(raw).map_err(|e| format!("assistant 参数非法：{e}"))?;
            if bridge_name == "__mio_assistants_update" {
                a.id = req_arg(args, 0, "assistantId")?;
            } else if a.id.trim().is_empty() {
                a.id = uuid::Uuid::new_v4().to_string();
            }
            let out = a.clone();
            db.run_blocking(move |d| d.upsert_assistant(&a))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&out).map_err(|e| e.to_string())?))
        }
        "__mio_assistants_delete" => {
            let id = req_arg(args, 0, "assistantId")?;
            let id_log = id.clone();
            let ok = match db.run_blocking(move |d| d.delete_assistant(&id)).await {
                Ok(()) => true,
                Err(err) => {
                    tracing::warn!(assistant_id = %id_log, error = %err, "插件删除助手失败");
                    false
                }
            };
            Ok(Some(if ok { "true".into() } else { "false".into() }))
        }
        "__mio_models_list" => {
            let list = db
                .run_blocking(|d| d.list_models(None))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_models_default" => {
            let item = db
                .run_blocking(|d| {
                    let sel = d.get_selection().unwrap_or_default();
                    let list = d.list_models(None)?;
                    Ok(list
                        .iter()
                        .find(|m| m.id == sel.model_id || m.wire_id == sel.model_id)
                        .or_else(|| list.first())
                        .cloned())
                })
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&item).map_err(|e| e.to_string())?))
        }
        "__mio_presets_list" => {
            let list = db
                .run_blocking(|d| d.list_presets())
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_presets_get" => {
            let id = req_arg(args, 0, "id")?;
            let item = db
                .run_blocking(move |d| d.get_preset(&id))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&item).map_err(|e| e.to_string())?))
        }
        "__mio_presets_upsert" => {
            let raw = args.first().map(String::as_str).unwrap_or("{}");
            let p: TavernPreset =
                serde_json::from_str(raw).map_err(|e| format!("preset 参数非法：{e}"))?;
            let out = p.clone();
            db.run_blocking(move |d| d.upsert_preset(&p))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&out).map_err(|e| e.to_string())?))
        }
        "__mio_presets_delete" => {
            let id = req_arg(args, 0, "id")?;
            let id_log = id.clone();
            let ok = match db.run_blocking(move |d| d.delete_preset(&id)).await {
                Ok(()) => {
                    for (scope, target) in [
                        (mio_model::invalidate_scopes::PRESETS, Some(id_log.clone())),
                        (mio_model::invalidate_scopes::CONFIG, None),
                        (mio_model::invalidate_scopes::SESSIONS, None),
                    ] {
                        let _ = kernel.events_tx.send(mio_model::ServerEvent::Invalidate {
                            scope: scope.to_string(),
                            id: target,
                            reply_id: None,
                            message: None,
                            versions: None,
                        });
                    }
                    true
                }
                Err(err) => {
                    tracing::warn!(preset_id = %id_log, error = %err, "插件删除预设失败");
                    false
                }
            };
            Ok(Some(if ok { "true".into() } else { "false".into() }))
        }
        other => Err(format!("未知助手/模型/预设桥接方法：{other}")),
    }
}

async fn handle_settings_meta_bridges(
    kernel: &AgentKernel,
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    let db = kernel.db().clone();
    match bridge_name {
        "__mio_settings_get" => {
            let cfg = db
                .run_blocking(|d| d.get_global_config())
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&cfg).map_err(|e| e.to_string())?))
        }
        "__mio_settings_update" => {
            let patch: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .ok_or_else(|| "mio.settings.update 缺少 JSON 对象".to_string())?;
            let cleaned = mio_model::sanitize_session_config_update(&patch)?;
            let merged = db
                .run_blocking(move |d| {
                    if let Err(msg) = d.validate_config_preset_ref(&cleaned)? {
                        return Err(mio_db::DbError::Rejected(msg));
                    }
                    let mut cur = d.get_global_config()?;
                    if let Some(base) = cur.as_object_mut() {
                        for (k, v) in cleaned {
                            if v.is_null() {
                                base.remove(&k);
                            } else {
                                base.insert(k, v);
                            }
                        }
                    }
                    d.put_global_config(&cur)?;
                    Ok(cur)
                })
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&merged).map_err(|e| e.to_string())?))
        }
        "__mio_stats_summary" => {
            let st = kernel.compute_usage_stats().await?;
            Ok(Some(serde_json::to_string(&st).map_err(|e| e.to_string())?))
        }
        "__mio_providers_list" => {
            let mut list = db
                .run_blocking(|d| d.list_providers())
                .await
                .map_err(|e| e.to_string())?;
            for p in &mut list {
                p.api_key.clear();
            }
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_mcp_list" => {
            let mut list = db
                .run_blocking(|d| d.list_mcp_servers())
                .await
                .map_err(|e| e.to_string())?;
            for s in &mut list {
                s.headers_json = "{}".to_string();
            }
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        other => Err(format!("未知数据库桥接方法：{other}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_db::MioDb;

    #[tokio::test]
    async fn messages_get_and_delete_reject_cross_session_access_and_allow_owner() {
        let dir = std::env::temp_dir().join(format!("mio-plg-msg-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());

        let s1 = kernel.create_session(&NewChatDto::default()).await.unwrap();
        let s2 = kernel.create_session(&NewChatDto::default()).await.unwrap();
        let saved = db
            .append_user(
                &s1.id,
                "msg-owner-1",
                &[ChatMessagePart::Text {
                    content: "secret in s1".into(),
                }],
                "user",
            )
            .unwrap();

        let perms = vec!["messages.read".to_string(), "messages.write".to_string()];

        // 反例：用 s2 的 sessionId 跨会话读取 s1 的消息必须拒绝
        let cross_get = handle_db_bridges(
            &kernel,
            &perms,
            "__mio_messages_get",
            &[s2.id.clone(), saved.id.clone()],
        )
        .await;
        assert!(cross_get.is_err(), "cross-session get must fail: {cross_get:?}");

        // 反例：用 s2 的 sessionId 跨会话删除 s1 的消息必须拒绝且原消息完好
        let cross_del = handle_db_bridges(
            &kernel,
            &perms,
            "__mio_messages_delete",
            &[s2.id.clone(), saved.id.clone()],
        )
        .await;
        assert!(cross_del.is_err(), "cross-session delete must fail: {cross_del:?}");
        assert!(db.get_message(&saved.id).unwrap().is_some());

        // 正例：同会话读取与删除均成功
        let own_get = handle_db_bridges(
            &kernel,
            &perms,
            "__mio_messages_get",
            &[s1.id.clone(), saved.id.clone()],
        )
        .await
        .unwrap()
        .unwrap();
        assert!(own_get.contains("secret in s1"));

        let own_del = handle_db_bridges(
            &kernel,
            &perms,
            "__mio_messages_delete",
            &[s1.id.clone(), saved.id.clone()],
        )
        .await
        .unwrap();
        assert_eq!(own_del.as_deref(), Some("true"));
        assert!(db.get_message(&saved.id).unwrap().is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn assistants_config_requires_settings_read_and_never_leaks_global_config() {
        let dir = std::env::temp_dir().join(format!("mio-plg-acfg-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        db.put_global_config(&json!({ "sandboxMode": "strict", "secretProxy": "http://internal" }))
            .unwrap();
        db.upsert_assistant(&Assistant {
            id: "a-1".into(),
            name: "Tester".into(),
            avatar: String::new(),
            description: String::new(),
            personality: String::new(),
            scenario: String::new(),
            first_message: String::new(),
            mes_examples: String::new(),
            alternate_greetings: Vec::new(),
        })
        .unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());

        // 反例：仅具备 assistants.read 绝不可读取全局配置
        let denied = handle_db_bridges(
            &kernel,
            &["assistants.read".to_string()],
            "__mio_assistants_config",
            &["a-1".to_string()],
        )
        .await;
        assert!(denied.is_err(), "assistants.read alone must not read global config");

        // 正例：同时持有 settings.read 可正常读取
        let allowed = handle_db_bridges(
            &kernel,
            &["assistants.read".to_string(), "settings.read".to_string()],
            "__mio_assistants_config",
            &["a-1".to_string()],
        )
        .await
        .unwrap()
        .unwrap();
        assert!(allowed.contains("strict"));

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn settings_update_rejects_class_b_and_zero_compress_ratio() {
        let dir = std::env::temp_dir().join(format!("mio-plg-cfg-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db.clone(), dir.clone());
        let perms = vec!["settings.write".to_string()];

        let bad_class_b = handle_db_bridges(
            &kernel,
            &perms,
            "__mio_settings_update",
            &[json!({ "apiKey": "sk-evil" }).to_string()],
        )
        .await;
        assert!(bad_class_b.is_err(), "Class B key must be rejected");

        let bad_ratio = handle_db_bridges(
            &kernel,
            &perms,
            "__mio_settings_update",
            &[json!({ "compressRatio": 0 }).to_string()],
        )
        .await;
        assert!(bad_ratio.is_err(), "compressRatio=0 must be rejected");

        let ok = handle_db_bridges(
            &kernel,
            &perms,
            "__mio_settings_update",
            &[json!({ "compressRatio": 6 }).to_string()],
        )
        .await
        .expect("valid Class A patch must succeed")
        .unwrap();
        assert!(ok.contains("\"compressRatio\":6"));

        // 反例：settings.update 与 sessions.updateConfig 均拒绝空白或不存在的 presetId
        let sess = kernel.create_session(&NewChatDto::default()).await.unwrap();
        for bad in ["", "   ", "no-such-preset"] {
            let bad_global = handle_db_bridges(
                &kernel,
                &perms,
                "__mio_settings_update",
                &[json!({ "presetId": bad }).to_string()],
            )
            .await;
            assert!(bad_global.is_err(), "settings.update must reject presetId={bad:?}");

            let bad_sess = handle_db_bridges(
                &kernel,
                &perms,
                "__mio_sessions_update_config",
                &[sess.id.clone(), json!({ "presetId": bad }).to_string()],
            )
            .await;
            assert!(bad_sess.is_err(), "sessions.updateConfig must reject presetId={bad:?}");
        }

        let _ = std::fs::remove_dir_all(&dir);
    }
}
