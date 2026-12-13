//! 统一应用配置管理工具五件套（1:1 对齐 JVM `AppConfigTools.kt`）：
//! `config_schema` / `config_get` / `config_create` / `config_patch` / `config_delete`。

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

const DOMAINS: &[&str] = &[
    "global_config",
    "session_config",
    "selection",
    "provider",
    "model",
    "assistant",
    "preset",
    "regex",
    "regex_group",
];

pub fn register_appconfig_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
) {
    registry.register(Arc::new(ConfigSchemaTool));
    registry.register(Arc::new(ConfigGetTool { db: db.clone() }));
    registry.register(Arc::new(ConfigCreateTool {
        db: db.clone(),
        events_tx: events_tx.clone(),
    }));
    registry.register(Arc::new(ConfigPatchTool {
        db: db.clone(),
        events_tx: events_tx.clone(),
    }));
    registry.register(Arc::new(ConfigDeleteTool { db, events_tx }));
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

fn normalize_domain(raw: &str) -> &str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "providers" | "provider" => "provider",
        "models" | "model" => "model",
        "assistants" | "assistant" => "assistant",
        "presets" | "preset" => "preset",
        "regex" | "regex_script" | "regex_scripts" => "regex",
        "regex_group" | "regex_groups" => "regex_group",
        "global_config" => "global_config",
        "session_config" => "session_config",
        "selection" => "selection",
        _ => raw.trim(),
    }
}

fn arg_domain(args: &Map<String, Value>) -> Option<&str> {
    args.get("domain")
        .or_else(|| args.get("resource"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
}

// 1. config_schema
pub struct ConfigSchemaTool;

#[async_trait]
impl Tool for ConfigSchemaTool {
    fn name(&self) -> &str {
        "config_schema"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "查询配置域总目录或指定域的字段说明书（字段名、类型、枚举、操作说明）。修改不熟悉的配置域前先调用本工具。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "domain": {
                        "type": "string",
                        "enum": DOMAINS,
                        "description": "配置域 id；省略则返回全部配置域总目录"
                    }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = arg_domain(args) else {
            return ToolResult::ok(
                "可用配置域：\n\
                - global_config（单态，支持 get/patch）：全局默认对话、压缩、本地工具与记忆配置\n\
                - session_config（单态，支持 get/patch）：当前或指定会话覆盖配置（id 省略取当前会话）\n\
                - selection（单态，支持 get）：当前默认选中的模型/助手/会话\n\
                - provider（集合，支持 get/create/patch/delete）：模型服务提供商（密钥自动脱敏）\n\
                - model（集合，支持 get/create/patch/delete）：聊天/嵌入/生图/重排模型\n\
                - assistant（集合，支持 get/create/patch/delete）：助手角色卡\n\
                - preset（集合，支持 get/create/patch/delete）：提示词预设\n\
                - regex（集合，支持 get/create/patch/delete）：显示正则脚本\n\
                - regex_group（集合，支持 get/create/delete）：正则分组",
            );
        };
        let desc = match normalize_domain(raw) {
            "global_config" => "global_config：chatModelId, compressModelId, imageModelId, advancedImageProfileId, memoryAutoExtract(bool), memoryExtractModelId, memoryExtractPresetId, defaultAssistantId, presetId, knowledgeBaseId, workspaceId, workenvId, localTools(string[]), compressTriggerPercent(int), compressKeepPercent(int), compressPrecompactPercent(int), compressRatio(int), regexEnabled(bool) 等。",
            "session_config" => "session_config：与 global_config 字段一致，稀疏覆盖；传 null 可清除某项覆盖恢复跟随全局，传 reset=true 一键重置。",
            "selection" => "selection：只读，返回 modelId / assistantId / sessionId。",
            "provider" => "provider：id, name, type(OpenAI|Claude|Google|OpenAIResponses), baseUrl, apiKey(只写脱敏), path, enabled, thinkingPassback。",
            "model" => "model：id, providerId, wireId, name, type(CHAT|EMBEDDING|IMAGE|RERANK), contextTokens, temperature, topP, maxOutputTokens, inputModalities, thinking, capabilityConfig。",
            "assistant" => "assistant：id, name, description, systemPrompt, firstMessage, avatar。",
            "preset" => "preset：id, name, entries(PresetEntry[])。",
            "regex" => "regex：id, name, findRegex, replaceString, disabled, placement。",
            "regex_group" => "regex_group：id, name, ownerAssistantId。",
            other => return ToolResult::err(format!("未知配置域：{other}")),
        };
        ToolResult::ok(desc)
    }
}

// 2. config_get
pub struct ConfigGetTool {
    db: MioDb,
}

#[async_trait]
impl Tool for ConfigGetTool {
    fn name(&self) -> &str {
        "config_get"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取配置列表索引、单条资源详情或单态配置现值。集合域省略 id 返回列表，传 id 返回详情；密钥字段恒脱敏不返回明文。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "domain": { "type": "string", "enum": DOMAINS, "description": "配置域 id（必填）" },
                    "id": { "type": "string", "description": "资源 id；集合域省略则列列表，session_config 省略则取当前会话" },
                    "limit": { "type": "integer", "description": "列表最多返回条数" }
                },
                "required": ["domain"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = arg_domain(args) else {
            return ToolResult::err("缺少参数 domain。");
        };
        let domain = normalize_domain(raw).to_string();
        let id = args
            .get("id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let limit = args
            .get("limit")
            .and_then(Value::as_u64)
            .map(|n| n.clamp(1, 500) as usize);
        let fallback_sid = ctx.session_id.clone();

        let out = self
            .db
            .run_blocking(move |d| {
                let cap_arr = |mut v: Vec<Value>| -> Value {
                    if let Some(lim) = limit {
                        v.truncate(lim);
                    }
                    Value::Array(v)
                };
                let val: Option<Value> = match (domain.as_str(), id.as_deref()) {
                    ("global_config", _) => Some(d.get_global_config()?),
                    ("session_config", sid) => {
                        let target = sid.unwrap_or(&fallback_sid);
                        Some(d.get_session_config(target)?.unwrap_or(json!({})))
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
                        let mut groups = d.list_regex_groups()?;
                        let mut scripts = d.list_global_regex_scripts()?;
                        if let Some(lim) = limit {
                            groups.truncate(lim);
                            scripts.truncate(lim);
                        }
                        Some(json!({
                            "groups": groups,
                            "globalScripts": scripts
                        }))
                    }
                    ("regex", Some(k)) => d.get_regex_script(k)?.and_then(|v| serde_json::to_value(v).ok()),
                    ("regex_group", _) => {
                        let mut list = d.list_regex_groups()?;
                        if let Some(lim) = limit {
                            list.truncate(lim);
                        }
                        Some(serde_json::to_value(list).unwrap_or(Value::Null))
                    }
                    (other, _) => return Ok(Err(format!("未知配置域：{other}"))),
                };
                Ok(Ok(val))
            })
            .await;

        match out {
            Ok(Ok(Some(v))) => ToolResult::ok(serde_json::to_string_pretty(&v).unwrap_or_default()),
            Ok(Ok(None)) => ToolResult::err(format!("未找到 {raw} 对应记录。")),
            Ok(Err(msg)) => ToolResult::err(msg),
            Err(e) => ToolResult::err(format!("读取配置失败：{e}")),
        }
    }
}

// 3. config_create
pub struct ConfigCreateTool {
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
}

#[async_trait]
impl Tool for ConfigCreateTool {
    fn name(&self) -> &str {
        "config_create"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "在指定配置域新建资源（provider / model / assistant / preset / regex / regex_group），写前可先查 config_schema。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "domain": {
                        "type": "string",
                        "enum": ["provider", "model", "assistant", "preset", "regex", "regex_group"],
                        "description": "目标配置域 id（必填）"
                    },
                    "fields": { "type": "object", "description": "新建字段对象" }
                },
                "required": ["domain", "fields"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = arg_domain(args) else {
            return ToolResult::err("缺少参数 domain。");
        };
        let Some(fields) = args.get("fields").or_else(|| args.get("payload")).cloned() else {
            return ToolResult::err("缺少参数 fields。");
        };
        let domain = normalize_domain(raw).to_string();
        let events = self.events_tx.clone();
        let out: Result<Result<String, String>, mio_db::DbError> = self
            .db
            .run_blocking(move |d| match domain.as_str() {
                "provider" => {
                    let mut p: Provider = match serde_json::from_value(fields) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if p.id.trim().is_empty() {
                        p.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_provider(&p)?;
                    emit_invalidate(&events, invalidate_scopes::PROVIDERS, Some(p.id.clone()));
                    Ok(Ok(format!("已创建提供商 {} ({})", p.name, p.id)))
                }
                "model" => {
                    let mut m: ModelInfo = match serde_json::from_value(fields) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if m.id.trim().is_empty() {
                        m.id = Uuid::new_v4().to_string();
                    }
                    let saved = d.upsert_model(&m)?;
                    emit_invalidate(&events, invalidate_scopes::MODELS, Some(saved.id.clone()));
                    Ok(Ok(format!("已创建模型 {} ({})", saved.name, saved.id)))
                }
                "assistant" => {
                    let mut a: Assistant = match serde_json::from_value(fields) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if a.id.trim().is_empty() {
                        a.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_assistant(&a)?;
                    emit_invalidate(&events, invalidate_scopes::ASSISTANTS, Some(a.id.clone()));
                    Ok(Ok(format!("已创建角色卡 {} ({})", a.name, a.id)))
                }
                "preset" => {
                    let mut pr: TavernPreset = match serde_json::from_value(fields) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if pr.id.trim().is_empty() {
                        pr.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_preset(&pr)?;
                    emit_invalidate(&events, invalidate_scopes::PRESETS, Some(pr.id.clone()));
                    Ok(Ok(format!("已创建预设 {} ({})", pr.name, pr.id)))
                }
                "regex" => {
                    let mut sc: RegexScript = match serde_json::from_value(fields) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    if sc.id.trim().is_empty() {
                        sc.id = Uuid::new_v4().to_string();
                    }
                    d.upsert_regex_script(&sc)?;
                    emit_invalidate(&events, invalidate_scopes::REGEX, Some(sc.id.clone()));
                    Ok(Ok(format!("已创建正则脚本 {} ({})", sc.name, sc.id)))
                }
                "regex_group" => {
                    let name = fields.get("name").and_then(Value::as_str).unwrap_or("新正则组");
                    let owner = fields.get("ownerAssistantId").and_then(Value::as_str);
                    let id = d.create_regex_group(name, owner)?;
                    emit_invalidate(&events, invalidate_scopes::REGEX, Some(id.clone()));
                    Ok(Ok(format!("已创建正则分组 {name} ({id})")))
                }
                other => Ok(Err(format!("配置域 {other} 不支持 create。"))),
            })
            .await;

        match out {
            Ok(Ok(msg)) => ToolResult::ok(msg),
            Ok(Err(msg)) => ToolResult::err(format!("创建配置失败：{msg}")),
            Err(e) => ToolResult::err(format!("创建配置失败：{e}")),
        }
    }
}

// 4. config_patch
pub struct ConfigPatchTool {
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
}

#[async_trait]
impl Tool for ConfigPatchTool {
    fn name(&self) -> &str {
        "config_patch"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "局部增量修改指定配置或资源，未传入的字段保持原值；支持 global_config、session_config（省略 id 改当前会话，传 null 删除覆盖）与集合资源。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "domain": { "type": "string", "enum": DOMAINS, "description": "目标配置域 id（必填）" },
                    "id": { "type": "string", "description": "目标资源 id；session_config 省略取当前会话，global_config 可省" },
                    "fields": { "type": "object", "description": "要增量修改的字段键值对" },
                    "reset": { "type": "boolean", "description": "仅 session_config：true 时清空覆盖跟随全局" }
                },
                "required": ["domain"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = arg_domain(args) else {
            return ToolResult::err("缺少参数 domain。");
        };
        let domain = normalize_domain(raw).to_string();
        let id = args
            .get("id")
            .or_else(|| args.get("session_id"))
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let reset = args.get("reset").and_then(Value::as_bool).unwrap_or(false);
        let patch_obj = args
            .get("fields")
            .or_else(|| args.get("patch"))
            .and_then(Value::as_object)
            .cloned()
            .unwrap_or_default();
        let fallback_sid = ctx.session_id.clone();
        let events = self.events_tx.clone();

        let out: Result<Result<String, String>, mio_db::DbError> = self
            .db
            .run_blocking(move |d| match domain.as_str() {
                "global_config" => {
                    let mut cur = d.get_global_config()?;
                    merge_config_patch(&mut cur, &patch_obj);
                    d.put_global_config(&cur)?;
                    emit_invalidate(&events, invalidate_scopes::CONFIG, None);
                    Ok(Ok(serde_json::to_string_pretty(&cur).unwrap_or_default()))
                }
                "session_config" => {
                    let sid = id.unwrap_or(fallback_sid);
                    let mut cur = if reset {
                        json!({})
                    } else {
                        d.get_session_config(&sid)?.unwrap_or(json!({}))
                    };
                    merge_config_patch(&mut cur, &patch_obj);
                    d.put_session_config(&sid, &cur)?;
                    emit_invalidate(&events, invalidate_scopes::SESSIONS, Some(sid));
                    Ok(Ok(serde_json::to_string_pretty(&cur).unwrap_or_default()))
                }
                "provider" => {
                    let Some(k) = id else { return Ok(Err("provider patch 需要 id。".into())); };
                    let Some(cur) = d.get_provider(&k)? else { return Ok(Err(format!("提供商 '{k}' 不存在。"))); };
                    let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
                    merge_config_patch(&mut val, &patch_obj);
                    let mut next: Provider = match serde_json::from_value(val) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    next.id = k.clone();
                    d.upsert_provider(&next)?;
                    emit_invalidate(&events, invalidate_scopes::PROVIDERS, Some(k));
                    Ok(Ok(serde_json::to_string_pretty(&mask_provider(next)).unwrap_or_default()))
                }
                "model" => {
                    let Some(k) = id else { return Ok(Err("model patch 需要 id。".into())); };
                    let Some(cur) = d.get_model(&k)? else { return Ok(Err(format!("模型 '{k}' 不存在。"))); };
                    let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
                    merge_config_patch(&mut val, &patch_obj);
                    let mut next: ModelInfo = match serde_json::from_value(val) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    next.id = k.clone();
                    let saved = d.upsert_model(&next)?;
                    emit_invalidate(&events, invalidate_scopes::MODELS, Some(k));
                    Ok(Ok(serde_json::to_string_pretty(&saved).unwrap_or_default()))
                }
                "assistant" => {
                    let Some(k) = id else { return Ok(Err("assistant patch 需要 id。".into())); };
                    let Some(cur) = d.get_assistant(&k)? else { return Ok(Err(format!("助手 '{k}' 不存在。"))); };
                    let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
                    merge_config_patch(&mut val, &patch_obj);
                    let mut next: Assistant = match serde_json::from_value(val) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    next.id = k.clone();
                    d.upsert_assistant(&next)?;
                    emit_invalidate(&events, invalidate_scopes::ASSISTANTS, Some(k));
                    Ok(Ok(serde_json::to_string_pretty(&next).unwrap_or_default()))
                }
                "preset" => {
                    let Some(k) = id else { return Ok(Err("preset patch 需要 id。".into())); };
                    let Some(cur) = d.get_preset(&k)? else { return Ok(Err(format!("预设 '{k}' 不存在。"))); };
                    let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
                    merge_config_patch(&mut val, &patch_obj);
                    let mut next: TavernPreset = match serde_json::from_value(val) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    next.id = k.clone();
                    d.upsert_preset(&next)?;
                    emit_invalidate(&events, invalidate_scopes::PRESETS, Some(k));
                    Ok(Ok(serde_json::to_string_pretty(&next).unwrap_or_default()))
                }
                "regex" => {
                    let Some(k) = id else { return Ok(Err("regex patch 需要 id。".into())); };
                    let Some(cur) = d.get_regex_script(&k)? else { return Ok(Err(format!("正则脚本 '{k}' 不存在。"))); };
                    let mut val = serde_json::to_value(cur).unwrap_or(json!({}));
                    merge_config_patch(&mut val, &patch_obj);
                    let mut next: RegexScript = match serde_json::from_value(val) {
                        Ok(v) => v,
                        Err(e) => return Ok(Err(e.to_string())),
                    };
                    next.id = k.clone();
                    d.upsert_regex_script(&next)?;
                    emit_invalidate(&events, invalidate_scopes::REGEX, Some(k));
                    Ok(Ok(serde_json::to_string_pretty(&next).unwrap_or_default()))
                }
                other => Ok(Err(format!("配置域 {other} 不支持 patch。"))),
            })
            .await;

        match out {
            Ok(Ok(updated)) => ToolResult::ok(format!("配置已更新：\n{updated}")),
            Ok(Err(msg)) => ToolResult::err(format!("更新配置失败：{msg}")),
            Err(e) => ToolResult::err(format!("更新配置失败：{e}")),
        }
    }
}

// 5. config_delete
pub struct ConfigDeleteTool {
    db: MioDb,
    events_tx: broadcast::Sender<ServerEvent>,
}

#[async_trait]
impl Tool for ConfigDeleteTool {
    fn name(&self) -> &str {
        "config_delete"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "删除指定配置域中的资源（内置默认助手与内置预设受后端守卫保护禁止删除）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "domain": {
                        "type": "string",
                        "enum": ["provider", "model", "assistant", "preset", "regex", "regex_group"]
                    },
                    "id": { "type": "string" }
                },
                "required": ["domain", "id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = arg_domain(args) else {
            return ToolResult::err("缺少参数 domain。");
        };
        let Some(id) = args
            .get("id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("缺少参数 id。");
        };
        let domain = normalize_domain(raw).to_string();
        let key = id.to_string();
        let events = self.events_tx.clone();
        let out: Result<Result<String, String>, mio_db::DbError> = self
            .db
            .run_blocking(move |d| {
                let scope = match domain.as_str() {
                    "provider" => {
                        d.delete_provider(&key)?;
                        invalidate_scopes::PROVIDERS
                    }
                    "model" => {
                        d.delete_model(&key)?;
                        invalidate_scopes::MODELS
                    }
                    "assistant" => {
                        if key == mio_model::DEFAULT_ASSISTANT_ID {
                            return Ok(Err("内置默认助手禁止删除。".into()));
                        }
                        d.delete_assistant(&key)?;
                        invalidate_scopes::ASSISTANTS
                    }
                    "preset" => {
                        d.delete_preset(&key)?;
                        invalidate_scopes::PRESETS
                    }
                    "regex" => {
                        d.delete_regex_script(&key)?;
                        invalidate_scopes::REGEX
                    }
                    "regex_group" => {
                        d.delete_regex_group(&key)?;
                        invalidate_scopes::REGEX
                    }
                    other => return Ok(Err(format!("配置域 {other} 不支持 delete。"))),
                };
                emit_invalidate(&events, scope, Some(key.clone()));
                Ok(Ok(format!("已删除 {domain} '{key}'。")))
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
