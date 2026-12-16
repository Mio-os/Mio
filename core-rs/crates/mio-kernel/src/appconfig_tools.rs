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
            "global_config" => "global_config（单态，get/patch）：\n\
                - chatModelId / compressModelId / imageModelId / advancedImageProfileId / defaultAssistantId / presetId / knowledgeBaseId: string\n\
                - compressTriggerPercent / compressKeepPercent / compressPrecompactPercent / compressRatio: integer\n\
                - memoryAutoExtract / regexEnabled: boolean\n\
                - memoryExtractModelId / memoryExtractPresetId: string\n\
                - 安全字段（localTools / workenvId / workspaceId / workspaceCwd / sandboxMode / sandboxNetwork / enabledHooks / enabledMcpServers / enabledPlugins）禁止经 config_patch 修改，请在设置界面调整。",
            "session_config" => "session_config（单态，get/patch）：仅限修改当前会话的非安全覆盖字段（与 global_config 同口径）；禁止跨会话篡改与修改安全字段。传 null 可清除单项覆盖恢复跟随全局，传 reset=true 一键重置。",
            "selection" => "selection（单态，只读 get）：返回 { modelId: string, assistantId: string, sessionId: string }。",
            "provider" => "provider（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
                - 必填：name(string), type(\"OpenAI\"|\"Claude\"|\"Google\"|\"OpenAIResponses\")\n\
                - 可选：id(string, 省略自动生成), baseUrl(string), apiKey(string, 读时脱敏), path(string), enabled(boolean, 默认 true), thinkingPassback(boolean)\n\
                - create 示例：{\"name\":\"Demo\",\"type\":\"OpenAI\",\"baseUrl\":\"https://api.example.com/v1\"}",
            "model" => "model（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
                - 必填：providerId(string), wireId(string), name(string)\n\
                - 可选：id(string, 省略自动生成), type(\"CHAT\"|\"EMBEDDING\"|\"IMAGE\"|\"RERANK\", 默认 \"CHAT\"), contextTokens(int), temperature(number), topP(number), maxOutputTokens(int), inputModalities((\"TEXT\"|\"IMAGE\"|\"AUDIO\"|\"VIDEO\")[]), thinking(object), capabilityConfig(object)",
            "assistant" => "assistant（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
                - 必填：name(string)\n\
                - 可选：id(string, 省略自动生成), description(string), personality(string), scenario(string), firstMessage(string), avatar(string), alternateGreetings(string[])",
            "preset" => "preset（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
                - 必填：name(string)\n\
                - 可选：id(string, 省略自动生成), squashSystemMessages(boolean), entries(PresetEntry[])",
            "regex" => "regex（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
                - 必填：name(string), findRegex(string)\n\
                - 可选：id(string, 省略自动生成), replaceString(string, 默认 \"\"), placement((\"USER_INPUT\"|\"AI_OUTPUT\"|\"REASONING\")[], 默认 []), scope(\"GLOBAL\"|\"SCOPED\", 默认 \"GLOBAL\"), disabled(boolean, 默认 false), trimStrings(string[]), ownerAssistantId(string|null), groupId(string|null), minDepth(int|null), maxDepth(int|null)\n\
                - create 示例：{\"name\":\"脱敏\",\"findRegex\":\"foo\",\"replaceString\":\"bar\",\"placement\":[\"AI_OUTPUT\"]}",
            "regex_group" => "regex_group（集合，get/create/delete；create 时 id 自动生成）：\n\
                - 必填：name(string)\n\
                - 可选：ownerAssistantId(string|null)",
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
        let limit = mio_tools::opt_positive_usize(args, "limit").map(|n| n.clamp(1, 500));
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
                    "fields": { "type": "object", "description": "新建字段对象（id 可省略，后端自动生成 UUID；写前可调 config_schema 查字段类型与枚举）" }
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
        if matches!(domain.as_str(), "global_config" | "session_config") {
            if let Err(msg) = validate_config_patch_keys(&patch_obj) {
                return ToolResult::err(msg);
            }
        }
        if domain == "session_config" {
            if let Some(ref target_sid) = id {
                if !fallback_sid.trim().is_empty() && target_sid != fallback_sid.trim() {
                    return ToolResult::err(
                        "安全拦截：session_config 仅允许修改当前会话自身配置，禁止跨会话篡改。",
                    );
                }
            }
        }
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
                        if d.get_provider(&key)?.is_none() {
                            return Ok(Err(format!("未找到 provider '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
                        }
                        d.delete_provider(&key)?;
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
                        invalidate_scopes::ASSISTANTS
                    }
                    "preset" => {
                        if d.get_preset(&key)?.is_none() {
                            return Ok(Err(format!("未找到 preset '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
                        }
                        d.delete_preset(&key)?;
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
                        let exists = d.list_regex_groups()?.into_iter().any(|g| g.id == key);
                        if !exists {
                            return Ok(Err(format!("未找到 regex_group '{key}'，未执行删除（请先通过 config_get 确认 ID）。")));
                        }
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

fn validate_config_patch_keys(patch: &Map<String, Value>) -> Result<(), String> {
    const BLOCKED: &[&str] = &[
        "localTools",
        "local_tools",
        "workenvId",
        "workenv_id",
        "workspaceId",
        "workspace_id",
        "workspaceCwd",
        "workspace_cwd",
        "sandboxMode",
        "sandbox_mode",
        "sandboxNetwork",
        "sandbox_network",
        "enabledHooks",
        "enabled_hooks",
        "enabledMcpServers",
        "enabled_mcp_servers",
        "enabledPlugins",
        "enabled_plugins",
        "sessionPermission",
        "session_permission",
        "permissionMode",
        "permission_mode",
    ];
    for key in patch.keys() {
        if BLOCKED.iter().any(|b| b.eq_ignore_ascii_case(key)) {
            return Err(format!(
                "安全拦截：字段 '{key}' 属于权限/沙箱/工具授权边界，禁止模型通过 config_patch 自提权修改，请由用户在设置页操作。"
            ));
        }
    }
    Ok(())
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

#[cfg(test)]
mod tests {
    use super::*;
    use tokio_util::sync::CancellationToken;

    fn test_ctx() -> ToolCallContext {
        ToolCallContext {
            session_id: "s-test".into(),
            call_id: "c-1".into(),
            workspace_root: std::env::temp_dir(),
            workspace_id: Some("default".into()),
            cancel: CancellationToken::new(),
            ..ToolCallContext::default()
        }
    }

    #[tokio::test]
    async fn config_create_auto_generates_id_and_delete_rejects_missing_id() {
        let dir = std::env::temp_dir().join(format!("mio-appconfig-test-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let (tx, _rx) = broadcast::channel(16);
        let ctx = test_ctx();

        // 1. config_schema("regex") 包含 placement 数组枚举与 id 可省略提示
        let schema_res = ConfigSchemaTool
            .invoke(json!({ "domain": "regex" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!schema_res.is_error);
        assert!(schema_res.text.contains("USER_INPUT"));
        assert!(schema_res.text.contains("自动生成"));

        // 2. config_create 省略 id 也能一次成功创建 regex
        let create = ConfigCreateTool {
            db: db.clone(),
            events_tx: tx.clone(),
        };
        let created = create
            .invoke(
                json!({
                    "domain": "regex",
                    "fields": {
                        "name": "NoIdRegex",
                        "findRegex": "foo",
                        "replaceString": "bar",
                        "placement": ["AI_OUTPUT"]
                    }
                })
                .as_object()
                .unwrap(),
                &ctx,
            )
            .await;
        assert!(!created.is_error, "create failed: {}", created.text);

        // 3. config_delete 删除不存在 ID 必须返回明确错误，不再误报“已删除”
        let delete = ConfigDeleteTool { db, events_tx: tx };
        let missing = delete
            .invoke(
                json!({ "domain": "regex", "id": "does-not-exist-999" })
                    .as_object()
                    .unwrap(),
                &ctx,
            )
            .await;
        assert!(missing.is_error, "missing id delete must return error: {}", missing.text);
        assert!(missing.text.contains("未找到"));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
