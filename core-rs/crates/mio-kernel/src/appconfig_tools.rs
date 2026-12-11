//! 统一应用配置管理工具五件套（`appconfig_list` / `appconfig_get` / `appconfig_upsert` / `appconfig_patch_config` / `appconfig_delete`）：
//! 让 AI 可在权限治理下安全读写提供商、模型、角色卡、预设、正则与全局/会话配置，自动脱敏密钥并广播 SSE 失效。

use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{
    invalidate_scopes, Assistant, ModelInfo, Provider, RegexScript, ServerEvent, TavernPreset,
    ToolAccess,
};
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde_json::{json, Map, Value};
use std::sync::Arc;
use tokio::sync::broadcast;
use uuid::Uuid;

pub fn register_appconfig_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
) {
    registry.register(Arc::new(AppConfigListTool { db: db.clone() }));
    registry.register(Arc::new(AppConfigGetTool { db: db.clone() }));
    registry.register(Arc::new(AppConfigUpsertTool {
        db: db.clone(),
        events_tx: events_tx.clone(),
    }));
    registry.register(Arc::new(AppConfigPatchConfigTool {
        db: db.clone(),
        events_tx: events_tx.clone(),
    }));
    registry.register(Arc::new(AppConfigDeleteTool { db, events_tx }));
}

fn mask_provider(mut p: Provider) -> Value {
    if !p.api_key.is_empty() {
        let prefix: String = p.api_key.chars().take(4).collect();
        p.api_key = format!("{prefix}***");
    }
    serde_json::to_value(p).unwrap_or(Value::Null)
}

fn emit_invalidate(events_tx: &broadcast::Sender<ServerEvent>, scope: &str, id: Option<String>) {
    let _ = events_tx.send(ServerEvent::Invalidate {
        scope: scope.to_string(),
        id,
        reply_id: None,
        message: None,
        versions: None,
    });
}

/// 1. 列出配置资产摘要
pub struct AppConfigListTool {
    db: MioDb,
}

#[async_trait]
impl Tool for AppConfigListTool {
    fn name(&self) -> &str {
        "appconfig_list"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "列出应用配置资源（providers / models / assistants / presets / regex / global_config / session_config / selection）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "resource": {
                        "type": "string",
                        "enum": ["providers", "models", "assistants", "presets", "regex", "global_config", "session_config", "selection"]
                    },
                    "session_id": { "type": "string", "description": "仅 resource=session_config 时可选，留空取当前会话" }
                },
                "required": ["resource"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(res) = args.get("resource").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 resource。");
        };
        let resource = res.to_string();
        let target_sid = args
            .get("session_id")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .unwrap_or(&ctx.session_id)
            .to_string();

        let out = self
            .db
            .run_blocking(move |d| {
                let val = match resource.as_str() {
                    "providers" => {
                        let list: Vec<Value> = d
                            .list_providers()?
                            .into_iter()
                            .map(mask_provider)
                            .collect();
                        Value::Array(list)
                    }
                    "models" => serde_json::to_value(d.list_models(None)?).unwrap_or(Value::Null),
                    "assistants" => {
                        serde_json::to_value(d.list_assistants()?).unwrap_or(Value::Null)
                    }
                    "presets" => serde_json::to_value(d.list_presets()?).unwrap_or(Value::Null),
                    "regex" => {
                        let groups = d.list_regex_groups()?;
                        let global = d.list_global_regex_scripts()?;
                        json!({ "groups": groups, "globalScripts": global })
                    }
                    "global_config" => d.get_global_config()?,
                    "session_config" => d.get_session_config(&target_sid)?.unwrap_or(json!({})),
                    "selection" => serde_json::to_value(d.get_selection()?).unwrap_or(Value::Null),
                    other => return Ok(Err(format!("未知资源类型：{other}"))),
                };
                Ok(Ok(val))
            })
            .await;

        match out {
            Ok(Ok(v)) => ToolResult::ok(serde_json::to_string_pretty(&v).unwrap_or_default()),
            Ok(Err(msg)) => ToolResult::err(msg),
            Err(e) => ToolResult::err(format!("读取配置失败：{e}")),
        }
    }
}

/// 2. 读取单个配置对象详情
pub struct AppConfigGetTool {
    db: MioDb,
}

#[async_trait]
impl Tool for AppConfigGetTool {
    fn name(&self) -> &str {
        "appconfig_get"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按 resource 与 id 读取单个提供商、模型、角色卡、预设或正则脚本详情（密钥自动脱敏）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "resource": {
                        "type": "string",
                        "enum": ["provider", "model", "assistant", "preset", "regex_script"]
                    },
                    "id": { "type": "string" }
                },
                "required": ["resource", "id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(res) = args.get("resource").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 resource。");
        };
        let Some(id) = args.get("id").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 id。");
        };
        let resource = res.to_string();
        let key = id.to_string();
        let out = self
            .db
            .run_blocking(move |d| {
                let val: Option<Value> = match resource.as_str() {
                    "provider" => d.get_provider(&key)?.map(mask_provider),
                    "model" => d
                        .get_model(&key)?
                        .and_then(|v| serde_json::to_value(v).ok()),
                    "assistant" => d
                        .get_assistant(&key)?
                        .and_then(|v| serde_json::to_value(v).ok()),
                    "preset" => d
                        .get_preset(&key)?
                        .and_then(|v| serde_json::to_value(v).ok()),
                    "regex_script" => d
                        .get_regex_script(&key)?
                        .and_then(|v| serde_json::to_value(v).ok()),
                    other => return Ok(Err(format!("未知资源类型：{other}"))),
                };
                Ok(Ok(val))
            })
            .await;

        match out {
            Ok(Ok(Some(v))) => ToolResult::ok(serde_json::to_string_pretty(&v).unwrap_or_default()),
            Ok(Ok(None)) => ToolResult::err(format!("未找到 {res} '{id}'。")),
            Ok(Err(msg)) => ToolResult::err(msg),
            Err(e) => ToolResult::err(format!("读取配置详情失败：{e}")),
        }
    }
}

/// 3. 创建或更新配置实体
pub struct AppConfigUpsertTool {
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
}

#[async_trait]
impl Tool for AppConfigUpsertTool {
    fn name(&self) -> &str {
        "appconfig_upsert"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "新建或更新 provider / model / assistant / preset / regex_script / regex_group，自动落库并通知前端刷新。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "resource": {
                        "type": "string",
                        "enum": ["provider", "model", "assistant", "preset", "regex_script", "regex_group"]
                    },
                    "payload": { "type": "object", "description": "目标实体 JSON 数据" }
                },
                "required": ["resource", "payload"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(res) = args.get("resource").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 resource。");
        };
        let Some(payload) = args.get("payload").cloned() else {
            return ToolResult::err("缺少参数 payload。");
        };
        let resource = res.to_string();
        let events = self.events_tx.clone();
        let out: Result<Result<String, String>, mio_db::DbError> = self
            .db
            .run_blocking(move |d| match resource.as_str() {
                "provider" => {
                    let mut p: Provider = match serde_json::from_value(payload) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if p.id.trim().is_empty() {
                        p.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_provider(&p)?;
                    emit_invalidate(&events, invalidate_scopes::PROVIDERS, Some(p.id.clone()));
                    Ok(Ok(format!("已保存提供商 {} ({})", p.name, p.id)))
                }
                "model" => {
                    let mut m: ModelInfo = match serde_json::from_value(payload) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if m.id.trim().is_empty() {
                        m.id = Uuid::new_v4().to_string();
                    }
                    let saved = d.upsert_model(&m)?;
                    emit_invalidate(&events, invalidate_scopes::MODELS, Some(saved.id.clone()));
                    Ok(Ok(format!("已保存模型 {} ({})", saved.name, saved.id)))
                }
                "assistant" => {
                    let mut a: Assistant = match serde_json::from_value(payload) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if a.id.trim().is_empty() {
                        a.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_assistant(&a)?;
                    emit_invalidate(&events, invalidate_scopes::ASSISTANTS, Some(a.id.clone()));
                    Ok(Ok(format!("已保存角色卡 {} ({})", a.name, a.id)))
                }
                "preset" => {
                    let mut pr: TavernPreset = match serde_json::from_value(payload) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if pr.id.trim().is_empty() {
                        pr.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_preset(&pr)?;
                    emit_invalidate(&events, invalidate_scopes::PRESETS, Some(pr.id.clone()));
                    Ok(Ok(format!("已保存预设 {} ({})", pr.name, pr.id)))
                }
                "regex_script" => {
                    let mut sc: RegexScript = match serde_json::from_value(payload) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if sc.id.trim().is_empty() {
                        sc.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_regex_script(&sc)?;
                    emit_invalidate(&events, invalidate_scopes::REGEX, Some(sc.id.clone()));
                    Ok(Ok(format!("已保存正则脚本 {} ({})", sc.name, sc.id)))
                }
                "regex_group" => {
                    let name = payload
                        .get("name")
                        .and_then(Value::as_str)
                        .unwrap_or("新正则组");
                    let owner = payload.get("ownerAssistantId").and_then(Value::as_str);
                    let id = d.create_regex_group(name, owner)?;
                    emit_invalidate(&events, invalidate_scopes::REGEX, Some(id.clone()));
                    Ok(Ok(format!("已创建正则分组 {name} ({id})")))
                }
                other => Ok(Err(format!("不支持的资源类型：{other}"))),
            })
            .await;

        match out {
            Ok(Ok(msg)) => ToolResult::ok(msg),
            Ok(Err(msg)) => ToolResult::err(format!("写入配置失败：{msg}")),
            Err(e) => ToolResult::err(format!("写入配置失败：{e}")),
        }
    }
}

/// 4. 稀疏补丁修改全局或会话运行配置（`null` 表示清除覆盖恢复跟随全局）
pub struct AppConfigPatchConfigTool {
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
}

#[async_trait]
impl Tool for AppConfigPatchConfigTool {
    fn name(&self) -> &str {
        "appconfig_patch_config"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "增量修改全局配置（GLOBAL）或指定会话覆盖配置（SESSION）；字段设 null 可删除覆盖键，reset=true 可一键跟随全局。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "scope": { "type": "string", "enum": ["GLOBAL", "SESSION"], "default": "SESSION" },
                    "session_id": { "type": "string", "description": "scope=SESSION 时可选，留空取当前会话" },
                    "patch": { "type": "object", "description": "需要增量合并的键值对象" },
                    "reset": { "type": "boolean", "description": "仅 scope=SESSION 有效：true 时清空所有会话覆盖" }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let scope = args
            .get("scope")
            .and_then(Value::as_str)
            .unwrap_or("SESSION")
            .to_ascii_uppercase();
        let target_sid = args
            .get("session_id")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .unwrap_or(&ctx.session_id)
            .to_string();
        let reset = args.get("reset").and_then(Value::as_bool).unwrap_or(false);
        let patch_obj = args
            .get("patch")
            .and_then(Value::as_object)
            .cloned()
            .unwrap_or_default();
        let events = self.events_tx.clone();

        let out = self
            .db
            .run_blocking(move |d| {
                if scope == "GLOBAL" {
                    let mut cur = d.get_global_config()?;
                    merge_config_patch(&mut cur, &patch_obj);
                    d.put_global_config(&cur)?;
                    emit_invalidate(&events, invalidate_scopes::CONFIG, None);
                    Ok(serde_json::to_string_pretty(&cur).unwrap_or_default())
                } else {
                    let mut cur = if reset {
                        json!({})
                    } else {
                        d.get_session_config(&target_sid)?.unwrap_or(json!({}))
                    };
                    merge_config_patch(&mut cur, &patch_obj);
                    d.put_session_config(&target_sid, &cur)?;
                    emit_invalidate(&events, invalidate_scopes::SESSIONS, Some(target_sid));
                    Ok(serde_json::to_string_pretty(&cur).unwrap_or_default())
                }
            })
            .await;

        match out {
            Ok(updated) => ToolResult::ok(format!("配置已更新：\n{updated}")),
            Err(e) => ToolResult::err(format!("更新配置失败：{e}")),
        }
    }
}

/// 5. 删除配置实体
pub struct AppConfigDeleteTool {
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
}

#[async_trait]
impl Tool for AppConfigDeleteTool {
    fn name(&self) -> &str {
        "appconfig_delete"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "删除指定 provider / model / assistant / preset / regex_script / regex_group。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "resource": {
                        "type": "string",
                        "enum": ["provider", "model", "assistant", "preset", "regex_script", "regex_group"]
                    },
                    "id": { "type": "string" }
                },
                "required": ["resource", "id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(res) = args.get("resource").and_then(Value::as_str) else {
            return ToolResult::err("缺少参数 resource。");
        };
        let Some(id) = args.get("id").and_then(Value::as_str).filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 id。");
        };
        let resource = res.to_string();
        let key = id.to_string();
        let events = self.events_tx.clone();
        let out: Result<Result<String, String>, mio_db::DbError> = self
            .db
            .run_blocking(move |d| {
                let scope = match resource.as_str() {
                    "provider" => {
                        d.delete_provider(&key)?;
                        invalidate_scopes::PROVIDERS
                    }
                    "model" => {
                        d.delete_model(&key)?;
                        invalidate_scopes::MODELS
                    }
                    "assistant" => {
                        d.delete_assistant(&key)?;
                        invalidate_scopes::ASSISTANTS
                    }
                    "preset" => {
                        d.delete_preset(&key)?;
                        invalidate_scopes::PRESETS
                    }
                    "regex_script" => {
                        d.delete_regex_script(&key)?;
                        invalidate_scopes::REGEX
                    }
                    "regex_group" => {
                        d.delete_regex_group(&key)?;
                        invalidate_scopes::REGEX
                    }
                    other => return Ok(Err(format!("不支持的资源类型：{other}"))),
                };
                emit_invalidate(&events, scope, Some(key.clone()));
                Ok(Ok(format!("已删除 {resource} '{key}'。")))
            })
            .await;

        match out {
            Ok(Ok(msg)) => ToolResult::ok(msg),
            Ok(Err(msg)) => ToolResult::err(format!("删除配置失败：{msg}")),
            Err(e) => ToolResult::err(format!("删除配置失败：{e}")),
        }
    }
}

fn merge_config_patch(base: &mut Value, patch: &Map<String, Value>) {
    if !base.is_object() {
        *base = Value::Object(Map::new());
    }
    if let Some(obj) = base.as_object_mut() {
        for (k, v) in patch {
            if v.is_null() {
                obj.remove(k);
            } else {
                obj.insert(k.clone(), v.clone());
            }
        }
    }
}
