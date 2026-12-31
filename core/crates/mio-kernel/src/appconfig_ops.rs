//! `appconfig_tools` 数据库读写与 SSE 失效编排辅助模块（保持 `appconfig_tools.rs` 精简低于行数硬门）。

use crate::appconfig_validate::{
    merge_config_patch, parse_and_validate_regex_group_fields, validate_and_normalize_assistant,
    validate_and_normalize_model, validate_and_normalize_preset, validate_and_normalize_provider,
    validate_and_normalize_regex,
};
use mio_db::{DbError, MioDb, SessionConfigOpError};
use mio_model::{
    invalidate_scopes, Assistant, ModelInfo, Provider, RegexScript, ServerEvent, TavernPreset,
};
use mio_tools::{WorkspaceStore, DEFAULT_WORKSPACE_ID};
use serde_json::{json, Map, Value};
use tokio::sync::broadcast;
use uuid::Uuid;

pub(crate) fn mask_provider(mut p: Provider) -> Value {
    if !p.api_key.is_empty() {
        p.api_key = if p.api_key.chars().count() <= 4 {
            "***".to_string()
        } else {
            let prefix: String = p.api_key.chars().take(4).collect();
            format!("{prefix}***")
        };
    }
    serde_json::to_value(p).unwrap_or(Value::Null)
}

pub(crate) fn emit_invalidate(
    events_tx: &broadcast::Sender<ServerEvent>,
    scope: &str,
    id: Option<String>,
) {
    let _ = events_tx.send(ServerEvent::Invalidate {
        scope: scope.to_string(),
        id,
        reply_id: None,
        message: None,
        versions: None,
    });
}

fn resolve_workspace_id(
    explicit_id: Option<&str>,
    fallback_ws: Option<&str>,
) -> Result<String, String> {
    let candidate = explicit_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .or_else(|| fallback_ws.map(str::trim).filter(|s| !s.is_empty()));
    candidate
        .map(ToOwned::to_owned)
        .ok_or_else(|| "workspace_config 需要指定工作区 id，或请在已绑定工作区的会话中调用。".into())
}

fn ensure_workspace_exists(workspaces: &WorkspaceStore, ws_id: &str) -> Result<(), String> {
    if ws_id == DEFAULT_WORKSPACE_ID || workspaces.get(ws_id).is_some() {
        Ok(())
    } else {
        Err(format!("工作区 '{ws_id}' 不存在。"))
    }
}

pub(crate) fn execute_get(
    d: &MioDb,
    workspaces: &WorkspaceStore,
    domain: &str,
    id: Option<&str>,
    fallback_sid: &str,
    fallback_ws: Option<&str>,
    limit: Option<usize>,
) -> Result<Result<Option<Value>, String>, DbError> {
    let cap_arr = |mut v: Vec<Value>| -> Value {
        if let Some(lim) = limit {
            v.truncate(lim);
        }
        Value::Array(v)
    };
    let val: Option<Value> = match (domain, id) {
        ("global_config", _) => Some(d.get_global_config()?),
        ("workspace_config", explicit_ws) => {
            let bound = fallback_ws
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let ws_id = match (bound, explicit_ws.map(str::trim).filter(|s| !s.is_empty())) {
                (Some(bound_ws), None) => bound_ws.to_string(),
                (Some(bound_ws), Some(target_ws)) if bound_ws == target_ws => bound_ws.to_string(),
                (None, None) => {
                    return Ok(Err("workspace_config 需要指定工作区 id（当前会话未绑定工作区）。".into()));
                }
                _ => {
                    return Ok(Err(
                        "安全拦截：workspace_config 仅允许读取当前会话绑定的工作区配置，禁止未绑定会话或跨工作区读取。".into(),
                    ));
                }
            };
            if let Err(msg) = ensure_workspace_exists(workspaces, &ws_id) {
                return Ok(Err(msg));
            }
            Some(serde_json::to_value(d.get_workspace_config(&ws_id)?).unwrap_or(Value::Null))
        }
        ("session_config", sid) => {
            let bound_sid = fallback_sid.trim();
            if bound_sid.is_empty() {
                return Ok(Err("安全拦截：session_config 缺少当前会话绑定上下文，已拒绝读取。".into()));
            }
            if let Some(target_sid) = sid.map(str::trim).filter(|s| !s.is_empty()) {
                if target_sid != bound_sid {
                    return Ok(Err("安全拦截：session_config 仅允许读取当前会话自身配置，禁止跨会话读取。".into()));
                }
            }
            if d.get_session(bound_sid)?.is_none() {
                return Ok(Err(format!("会话 '{bound_sid}' 不存在。")));
            }
            Some(d.get_session_config(bound_sid)?.unwrap_or(json!({})))
        }
        ("selection", _) => Some(serde_json::to_value(d.get_selection()?).unwrap_or(Value::Null)),
        ("provider", None) => {
            Some(cap_arr(d.list_providers()?.into_iter().map(mask_provider).collect()))
        }
        ("provider", Some(k)) => d.get_provider(k)?.map(mask_provider),
        ("model", None) => {
            let mut list = d.list_models(None)?;
            if let Some(lim) = limit {
                list.truncate(lim);
            }
            Some(serde_json::to_value(list).unwrap_or(Value::Null))
        }
        ("model", Some(k)) => d.get_model(k)?.and_then(|v| serde_json::to_value(v).ok()),
        ("assistant", None) => {
            let mut list = d.list_assistants()?;
            if let Some(lim) = limit {
                list.truncate(lim);
            }
            Some(serde_json::to_value(list).unwrap_or(Value::Null))
        }
        ("assistant", Some(k)) => d.get_assistant(k)?.and_then(|v| serde_json::to_value(v).ok()),
        ("preset", None) => {
            let mut list = d.list_presets()?;
            if let Some(lim) = limit {
                list.truncate(lim);
            }
            Some(serde_json::to_value(list).unwrap_or(Value::Null))
        }
        ("preset", Some(k)) => d.get_preset(k)?.and_then(|v| serde_json::to_value(v).ok()),
        ("regex", None) => {
            let mut groups = d.list_all_regex_groups()?;
            let mut global_scripts = d.list_global_regex_scripts()?;
            let mut scoped_scripts = d.list_scoped_regex_scripts()?;
            if let Some(lim) = limit {
                groups.truncate(lim);
                global_scripts.truncate(lim);
                scoped_scripts.truncate(lim);
            }
            Some(json!({
                "groups": groups,
                "globalScripts": global_scripts,
                "scopedScripts": scoped_scripts
            }))
        }
        ("regex", Some(k)) => d.get_regex_script(k)?.and_then(|v| serde_json::to_value(v).ok()),
        ("regex_group", None) => {
            let mut list = d.list_all_regex_groups()?;
            if let Some(lim) = limit {
                list.truncate(lim);
            }
            Some(serde_json::to_value(list).unwrap_or(Value::Null))
        }
        ("regex_group", Some(k)) => d.get_regex_group(k)?.and_then(|v| serde_json::to_value(v).ok()),
        (other, _) => return Ok(Err(format!("未知配置域：{other}"))),
    };
    Ok(Ok(val))
}

pub(crate) fn execute_create(
    d: &MioDb,
    events: &broadcast::Sender<ServerEvent>,
    domain: &str,
    fields_map: &Map<String, Value>,
    cleaned_fields: Value,
) -> Result<Result<String, String>, DbError> {
    match domain {
        "provider" => {
            let mut p: Provider = match serde_json::from_value(cleaned_fields) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_provider(&mut p) {
                return Ok(Err(msg));
            }
            if p.id.trim().is_empty() {
                p.id = Uuid::new_v4().to_string();
            }
            d.upsert_provider(&p)?;
            emit_invalidate(events, invalidate_scopes::PROVIDERS, Some(p.id.clone()));
            Ok(Ok(format!("已创建提供商 {} ({})", p.name, p.id)))
        }
        "model" => {
            let mut m: ModelInfo = match serde_json::from_value(cleaned_fields) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_model(&mut m) {
                return Ok(Err(msg));
            }
            if m.id.trim().is_empty() {
                m.id = Uuid::new_v4().to_string();
            }
            let saved = d.upsert_model(&m)?;
            emit_invalidate(events, invalidate_scopes::MODELS, Some(saved.id.clone()));
            Ok(Ok(format!("已创建模型 {} ({})", saved.name, saved.id)))
        }
        "assistant" => {
            let mut a: Assistant = match serde_json::from_value(cleaned_fields) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_assistant(&mut a) {
                return Ok(Err(msg));
            }
            if a.id.trim().is_empty() {
                a.id = Uuid::new_v4().to_string();
            }
            d.upsert_assistant(&a)?;
            emit_invalidate(events, invalidate_scopes::ASSISTANTS, Some(a.id.clone()));
            Ok(Ok(format!("已创建角色卡 {} ({})", a.name, a.id)))
        }
        "preset" => {
            let mut pr: TavernPreset = match serde_json::from_value(cleaned_fields) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_preset(&mut pr) {
                return Ok(Err(msg));
            }
            if pr.id.trim().is_empty() {
                pr.id = Uuid::new_v4().to_string();
            }
            d.upsert_preset(&pr)?;
            emit_invalidate(events, invalidate_scopes::PRESETS, Some(pr.id.clone()));
            Ok(Ok(format!("已创建预设 {} ({})", pr.name, pr.id)))
        }
        "regex" => {
            let mut sc: RegexScript = match serde_json::from_value(cleaned_fields) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_regex(&mut sc) {
                return Ok(Err(msg));
            }
            if sc.id.trim().is_empty() {
                sc.id = Uuid::new_v4().to_string();
            }
            d.upsert_regex_script(&sc)?;
            emit_invalidate(events, invalidate_scopes::REGEX, Some(sc.id.clone()));
            Ok(Ok(format!("已创建正则脚本 {} ({})", sc.name, sc.id)))
        }
        "regex_group" => {
            let (name, owner) = match parse_and_validate_regex_group_fields(fields_map) {
                Ok(v) => v,
                Err(msg) => return Ok(Err(msg)),
            };
            let id = d.create_regex_group(&name, owner.as_deref())?;
            emit_invalidate(events, invalidate_scopes::REGEX, Some(id.clone()));
            Ok(Ok(format!("已创建正则分组 {name} ({id})")))
        }
        other => Ok(Err(format!("配置域 {other} 不支持 create。"))),
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn execute_patch(
    d: &MioDb,
    workspaces: &WorkspaceStore,
    events: &broadcast::Sender<ServerEvent>,
    domain: &str,
    id: Option<String>,
    fallback_sid: String,
    fallback_ws: Option<String>,
    reset: bool,
    patch_obj: Map<String, Value>,
) -> Result<Result<String, String>, DbError> {
    match domain {
        "global_config" => {
            if let Err(msg) = d.validate_config_preset_ref(&patch_obj)? {
                return Ok(Err(msg));
            }
            let mut cur = d.get_global_config()?;
            merge_config_patch(&mut cur, &patch_obj);
            d.put_global_config(&cur)?;
            emit_invalidate(events, invalidate_scopes::CONFIG, None);
            emit_invalidate(events, invalidate_scopes::SESSIONS, None);
            Ok(Ok(serde_json::to_string_pretty(&cur).unwrap_or_default()))
        }
        "workspace_config" => {
            apply_workspace_config_patch(
                d,
                workspaces,
                events,
                id.as_deref(),
                fallback_ws.as_deref(),
                reset,
                patch_obj,
            )
        }
        "session_config" => {
            let sid = id.unwrap_or(fallback_sid);
            apply_session_config_patch(d, events, sid, reset, patch_obj)
        }
        "provider" => {
            let Some(k) = id else {
                return Ok(Err("provider patch 需要 id。".into()));
            };
            let Some(cur) = d.get_provider(&k)? else {
                return Ok(Err(format!("提供商 '{k}' 不存在。")));
            };
            let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
            merge_config_patch(&mut val, &patch_obj);
            let mut next: Provider = match serde_json::from_value(val) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_provider(&mut next) {
                return Ok(Err(msg));
            }
            next.id = k.clone();
            d.upsert_provider(&next)?;
            emit_invalidate(events, invalidate_scopes::PROVIDERS, Some(k));
            Ok(Ok(serde_json::to_string_pretty(&mask_provider(next)).unwrap_or_default()))
        }
        "model" => {
            let Some(k) = id else {
                return Ok(Err("model patch 需要 id。".into()));
            };
            let Some(cur) = d.get_model(&k)? else {
                return Ok(Err(format!("模型 '{k}' 不存在。")));
            };
            let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
            merge_config_patch(&mut val, &patch_obj);
            let mut next: ModelInfo = match serde_json::from_value(val) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_model(&mut next) {
                return Ok(Err(msg));
            }
            next.id = k.clone();
            let saved = d.upsert_model(&next)?;
            emit_invalidate(events, invalidate_scopes::MODELS, Some(k));
            Ok(Ok(serde_json::to_string_pretty(&saved).unwrap_or_default()))
        }
        "assistant" => {
            let Some(k) = id else {
                return Ok(Err("assistant patch 需要 id。".into()));
            };
            let Some(cur) = d.get_assistant(&k)? else {
                return Ok(Err(format!("助手 '{k}' 不存在。")));
            };
            let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
            merge_config_patch(&mut val, &patch_obj);
            let mut next: Assistant = match serde_json::from_value(val) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_assistant(&mut next) {
                return Ok(Err(msg));
            }
            next.id = k.clone();
            d.upsert_assistant(&next)?;
            emit_invalidate(events, invalidate_scopes::ASSISTANTS, Some(k));
            Ok(Ok(serde_json::to_string_pretty(&next).unwrap_or_default()))
        }
        "preset" => {
            let Some(k) = id else {
                return Ok(Err("preset patch 需要 id。".into()));
            };
            let Some(cur) = d.get_preset(&k)? else {
                return Ok(Err(format!("预设 '{k}' 不存在。")));
            };
            let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
            merge_config_patch(&mut val, &patch_obj);
            let mut next: TavernPreset = match serde_json::from_value(val) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_preset(&mut next) {
                return Ok(Err(msg));
            }
            next.id = k.clone();
            d.upsert_preset(&next)?;
            emit_invalidate(events, invalidate_scopes::PRESETS, Some(k));
            Ok(Ok(serde_json::to_string_pretty(&next).unwrap_or_default()))
        }
        "regex" => {
            let Some(k) = id else {
                return Ok(Err("regex patch 需要 id。".into()));
            };
            let Some(cur) = d.get_regex_script(&k)? else {
                return Ok(Err(format!("正则脚本 '{k}' 不存在。")));
            };
            let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
            merge_config_patch(&mut val, &patch_obj);
            let mut next: RegexScript = match serde_json::from_value(val) {
                Ok(v) => v,
                Err(e) => return Ok(Err(e.to_string())),
            };
            if let Err(msg) = validate_and_normalize_regex(&mut next) {
                return Ok(Err(msg));
            }
            next.id = k.clone();
            d.upsert_regex_script(&next)?;
            emit_invalidate(events, invalidate_scopes::REGEX, Some(k));
            Ok(Ok(serde_json::to_string_pretty(&next).unwrap_or_default()))
        }
        "regex_group" => {
            let Some(k) = id else {
                return Ok(Err("regex_group patch 需要 id。".into()));
            };
            let Some(new_name) = patch_obj
                .get("name")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
            else {
                return Ok(Err("请填写正则分组名称".into()));
            };
            if d.get_regex_group(&k)?.is_none() {
                return Ok(Err(format!("正则分组 '{k}' 不存在。")));
            }
            d.rename_regex_group(&k, new_name)?;
            emit_invalidate(events, invalidate_scopes::REGEX, Some(k.clone()));
            let updated = d.get_regex_group(&k)?;
            Ok(Ok(serde_json::to_string_pretty(&updated).unwrap_or_default()))
        }
        other => Ok(Err(format!("配置域 {other} 不支持 patch。"))),
    }
}

fn apply_workspace_config_patch(
    d: &MioDb,
    workspaces: &WorkspaceStore,
    events: &broadcast::Sender<ServerEvent>,
    explicit_id: Option<&str>,
    fallback_ws: Option<&str>,
    reset: bool,
    patch_obj: Map<String, Value>,
) -> Result<Result<String, String>, DbError> {
    let ws_id = match resolve_workspace_id(explicit_id, fallback_ws) {
        Ok(v) => v,
        Err(msg) => return Ok(Err(msg)),
    };
    if let Err(msg) = ensure_workspace_exists(workspaces, &ws_id) {
        return Ok(Err(msg));
    }
    if let Err(msg) = d.validate_config_preset_ref(&patch_obj)? {
        return Ok(Err(msg));
    }
    if reset {
        // 严禁模型通过 config_patch(reset=true) 擦除用户已锁定的工作区安全策略键
        let preserved_security: Map<String, Value> = d
            .get_workspace_config(&ws_id)?
            .overrides
            .as_object()
            .map(|obj| {
                obj.iter()
                    .filter(|(k, _)| {
                        crate::appconfig_validate::BLOCKED_CONFIG_SECURITY_KEYS
                            .iter()
                            .any(|b| b.eq_ignore_ascii_case(k))
                    })
                    .map(|(k, v)| (k.clone(), v.clone()))
                    .collect()
            })
            .unwrap_or_default();
        d.reset_workspace_config(&ws_id)?;
        if !preserved_security.is_empty() {
            if let Err(msg) = d.put_workspace_config(&ws_id, &Value::Object(preserved_security))? {
                return Ok(Err(msg));
            }
        }
    }
    if !patch_obj.is_empty() {
        // `put_workspace_config` takes sparse overrides directly so `null` removes the key to inherit global.
        if let Err(msg) = d.put_workspace_config(&ws_id, &Value::Object(patch_obj))? {
            return Ok(Err(msg));
        }
    }
    let dto = d.get_workspace_config(&ws_id)?;
    emit_invalidate(events, invalidate_scopes::WORKSPACE, Some(ws_id));
    emit_invalidate(events, invalidate_scopes::CONFIG, None);
    Ok(Ok(serde_json::to_string_pretty(&dto).unwrap_or_default()))
}

fn apply_session_config_patch(
    d: &MioDb,
    events: &broadcast::Sender<ServerEvent>,
    sid: String,
    reset: bool,
    patch_obj: Map<String, Value>,
) -> Result<Result<String, String>, DbError> {
    if sid.trim().is_empty() {
        return Ok(Err("session_config 需要有效的会话 id。".into()));
    }
    if d.get_session(&sid)?.is_none() {
        return Ok(Err(format!("会话 '{sid}' 不存在。")));
    }
    if let Err(msg) = d.validate_config_preset_ref(&patch_obj)? {
        return Ok(Err(msg));
    }
    if reset {
        // 严禁模型通过 config_patch(reset=true) 擦除会话级已收紧的安全策略键
        let preserved_security: Map<String, Value> = d
            .get_session_config(&sid)?
            .and_then(|v| v.as_object().cloned())
            .map(|obj| {
                obj.into_iter()
                    .filter(|(k, _)| {
                        crate::appconfig_validate::BLOCKED_CONFIG_SECURITY_KEYS
                            .iter()
                            .any(|b| b.eq_ignore_ascii_case(k))
                    })
                    .collect()
            })
            .unwrap_or_default();
        if !d.reset_session_config(&sid)? {
            return Ok(Err(format!("会话 '{sid}' 不存在。")));
        }
        if !preserved_security.is_empty() {
            if let Some(mut cur) = d.get_session_config(&sid)? {
                if let Some(obj) = cur.as_object_mut() {
                    for (k, v) in preserved_security {
                        obj.insert(k, v);
                    }
                }
                d.put_session_config(&sid, &cur)?;
            }
        }
    }
    if patch_obj.is_empty() {
        let cur = d.get_session_config(&sid)?.unwrap_or_else(|| json!({}));
        emit_invalidate(events, invalidate_scopes::SESSIONS, Some(sid));
        return Ok(Ok(serde_json::to_string_pretty(&cur).unwrap_or_default()));
    }
    let existing = d.get_session_config(&sid)?;
    let ws_id = existing
        .as_ref()
        .and_then(|c| c.get("workspaceId"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(DEFAULT_WORKSPACE_ID)
        .to_string();
    let ws_effective = d.get_workspace_config(&ws_id)?.effective;
    let mut effective_patch = Map::new();
    let mut remove_keys = Vec::new();
    for (k, v) in patch_obj {
        if v.is_null() {
            if let Some(default_val) = ws_effective.get(&k).filter(|dv| !dv.is_null()) {
                effective_patch.insert(k, default_val.clone());
            } else {
                remove_keys.push(k);
            }
        } else {
            effective_patch.insert(k, v);
        }
    }
    let mut materialized = match d.put_session_config_materialized(&sid, &Value::Object(effective_patch))? {
        Ok(val) => val,
        Err(SessionConfigOpError::NotFound) => return Ok(Err(format!("会话 '{sid}' 不存在。"))),
        Err(SessionConfigOpError::Invalid(msg)) => return Ok(Err(msg)),
    };
    if !remove_keys.is_empty() {
        if let Some(obj) = materialized.as_object_mut() {
            for k in remove_keys {
                obj.remove(&k);
            }
        }
        d.put_session_config(&sid, &materialized)?;
    }
    emit_invalidate(events, invalidate_scopes::SESSIONS, Some(sid));
    Ok(Ok(serde_json::to_string_pretty(&materialized).unwrap_or_default()))
}

pub(crate) fn execute_delete(
    d: &MioDb,
    events: &broadcast::Sender<ServerEvent>,
    domain: &str,
    key: String,
) -> Result<Result<String, String>, DbError> {
    let scope = match domain {
        "provider" => {
            if d.get_provider(&key)?.is_none() {
                return Ok(Err(format!("未找到 provider '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
            }
            d.delete_provider(&key)?;
            emit_invalidate(events, invalidate_scopes::MODELS, None);
            invalidate_scopes::PROVIDERS
        }
        "model" => {
            if d.get_model(&key)?.is_none() {
                return Ok(Err(format!("未找到 model '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
            }
            d.delete_model(&key)?;
            invalidate_scopes::MODELS
        }
        "assistant" => {
            if key == mio_model::DEFAULT_ASSISTANT_ID {
                return Ok(Err("内置默认助手禁止删除。".into()));
            }
            if d.get_assistant(&key)?.is_none() {
                return Ok(Err(format!("未找到 assistant '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
            }
            d.delete_assistant(&key)?;
            emit_invalidate(events, invalidate_scopes::SESSIONS, None);
            emit_invalidate(events, invalidate_scopes::REGEX, None);
            invalidate_scopes::ASSISTANTS
        }
        "preset" => {
            if d.get_preset(&key)?.is_none() {
                return Ok(Err(format!("未找到 preset '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
            }
            d.delete_preset(&key)?;
            emit_invalidate(events, invalidate_scopes::CONFIG, None);
            emit_invalidate(events, invalidate_scopes::SESSIONS, None);
            invalidate_scopes::PRESETS
        }
        "regex" => {
            if d.get_regex_script(&key)?.is_none() {
                return Ok(Err(format!("未找到 regex '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
            }
            d.delete_regex_script(&key)?;
            invalidate_scopes::REGEX
        }
        "regex_group" => {
            if d.get_regex_group(&key)?.is_none() {
                return Ok(Err(format!("未找到 regex_group '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
            }
            d.delete_regex_group(&key)?;
            invalidate_scopes::REGEX
        }
        other => return Ok(Err(format!("配置域 {other} 不支持 delete。"))),
    };
    emit_invalidate(events, scope, Some(key.clone()));
    Ok(Ok(format!("已删除 {domain} '{key}'。")))
}
