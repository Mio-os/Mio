//! 统一应用配置管理工具五件套（1:1 对齐 JVM `AppConfigTools.kt`）：
//! `config_schema` / `config_get` / `config_create` / `config_patch` / `config_delete`。

use crate::appconfig_ops::{execute_create, execute_delete, execute_get, execute_patch};
use crate::appconfig_validate::{
    allowed_fields_for, domain_schema_doc, strip_nulls_for_create, validate_domain_fields,
    ConfigWriteOp,
};
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{ServerEvent, ToolAccess};
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult, WorkspaceStore};
use serde_json::{json, Map, Value};
use std::sync::Arc;
use tokio::sync::broadcast;

const DOMAINS: &[&str] = &[
    "global_config",
    "workspace_config",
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
    workspaces: Arc<WorkspaceStore>,
    events_tx: broadcast::Sender<ServerEvent>,
) {
    registry.register(Arc::new(ConfigSchemaTool));
    registry.register(Arc::new(ConfigGetTool {
        db: db.clone(),
        workspaces: workspaces.clone(),
    }));
    registry.register(Arc::new(ConfigCreateTool {
        db: db.clone(),
        events_tx: events_tx.clone(),
    }));
    registry.register(Arc::new(ConfigPatchTool {
        db: db.clone(),
        workspaces,
        events_tx: events_tx.clone(),
    }));
    registry.register(Arc::new(ConfigDeleteTool { db, events_tx }));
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
        "workspace_config" | "workspace" => "workspace_config",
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
        if let Err(msg) = mio_tools::validate_known_args(self, args) {
            return ToolResult::err(msg);
        }
        let Some(raw) = arg_domain(args) else {
            return ToolResult::ok(
                "可用配置域：\n\
                - global_config（单态，支持 get/patch）：全局默认对话、压缩、本地工具与记忆配置\n\
                - workspace_config（单态，支持 get/patch）：当前或指定工作区默认配置（id 省略取当前会话绑定工作区）\n\
                - session_config（单态，支持 get/patch）：当前或指定会话覆盖配置（id 省略取当前会话）\n\
                - selection（单态，支持 get）：当前默认选中的模型/助手/会话\n\
                - provider（集合，支持 get/create/patch/delete）：模型服务提供商（密钥自动脱敏）\n\
                - model（集合，支持 get/create/patch/delete）：聊天/嵌入/生图/重排模型\n\
                - assistant（集合，支持 get/create/patch/delete）：助手角色卡\n\
                - preset（集合，支持 get/create/patch/delete）：提示词预设\n\
                - regex（集合，支持 get/create/patch/delete）：显示正则脚本（含角色私有脚本）\n\
                - regex_group（集合，支持 get/create/patch/delete）：正则分组（含角色私有分组，patch 支持重命名）",
            );
        };
        let Some(desc) = domain_schema_doc(normalize_domain(raw)) else {
            return ToolResult::err(format!("未知配置域：{raw}"));
        };
        ToolResult::ok(desc)
    }
}

// 2. config_get
pub struct ConfigGetTool {
    db: MioDb,
    workspaces: Arc<WorkspaceStore>,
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
                    "id": { "type": "string", "description": "资源 id；集合域省略则列列表，session_config 省略取当前会话，workspace_config 省略取当前绑定工作区" },
                    "limit": { "type": "integer", "description": "列表最多返回条数" }
                },
                "required": ["domain"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if let Err(msg) = mio_tools::validate_known_args(self, args) {
            return ToolResult::err(msg);
        }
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
        let fallback_ws = ctx.workspace_id.clone();
        let workspaces = self.workspaces.clone();

        let out = self
            .db
            .run_blocking(move |d| {
                execute_get(
                    d,
                    &workspaces,
                    &domain,
                    id.as_deref(),
                    &fallback_sid,
                    fallback_ws.as_deref(),
                    limit,
                )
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
        if let Err(msg) = mio_tools::validate_known_args(self, args) {
            return ToolResult::err(msg);
        }
        let Some(raw) = arg_domain(args) else {
            return ToolResult::err("缺少参数 domain。");
        };
        let domain = normalize_domain(raw).to_string();
        if !DOMAINS.contains(&domain.as_str()) {
            return ToolResult::err(format!("创建配置失败：未知配置域：{raw}"));
        }
        let Some(fields_val) = args.get("fields").filter(|v| !v.is_null()) else {
            return ToolResult::err("缺少参数 fields。");
        };
        let Some(fields_obj) = fields_val.as_object() else {
            return ToolResult::err("创建配置失败：参数 fields 必须是 JSON 对象。");
        };
        if let Err(msg) = validate_domain_fields(&domain, ConfigWriteOp::Create, fields_obj) {
            return ToolResult::err(format!("创建配置失败：{msg}"));
        }
        let fields_map = fields_obj.clone();
        let cleaned_fields = strip_nulls_for_create(&domain, fields_obj);
        let events = self.events_tx.clone();
        let out = self
            .db
            .run_blocking(move |d| execute_create(d, &events, &domain, &fields_map, cleaned_fields))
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
    workspaces: Arc<WorkspaceStore>,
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
            description: "局部增量修改指定配置或资源，未传入的字段保持原值；支持 global_config、workspace_config、session_config（传 null 清除覆写）与集合资源（regex_group 支持重命名）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "domain": { "type": "string", "enum": DOMAINS, "description": "目标配置域 id（必填）" },
                    "id": { "type": "string", "description": "目标资源 id；session_config 省略取当前会话，workspace_config 省略取当前绑定工作区，global_config 可省" },
                    "fields": { "type": "object", "description": "要增量修改的字段键值对" },
                    "reset": { "type": "boolean", "description": "session_config / workspace_config：true 时先重置为上层默认配置" }
                },
                "required": ["domain"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if let Err(msg) = mio_tools::validate_known_args(self, args) {
            return ToolResult::err(msg);
        }
        let Some(raw) = arg_domain(args) else {
            return ToolResult::err("缺少参数 domain。");
        };
        let domain = normalize_domain(raw).to_string();
        if !DOMAINS.contains(&domain.as_str()) {
            return ToolResult::err(format!("更新配置失败：未知配置域：{raw}"));
        }
        let id = args
            .get("id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let reset = args.get("reset").and_then(Value::as_bool).unwrap_or(false);
        let mut patch_obj = match args.get("fields") {
            None | Some(Value::Null) => Map::new(),
            Some(Value::Object(obj)) => obj.clone(),
            Some(_) => return ToolResult::err("更新配置失败：参数 fields 必须是 JSON 对象。"),
        };
        let fallback_sid = ctx.session_id.clone();
        let fallback_ws = ctx.workspace_id.clone();
        if let Err(msg) = validate_domain_fields(&domain, ConfigWriteOp::Patch, &patch_obj) {
            return ToolResult::err(msg);
        }
        if matches!(domain.as_str(), "global_config" | "workspace_config" | "session_config") {
            if let Some(Value::String(s)) = patch_obj.get_mut("presetId") {
                *s = s.trim().to_string();
            }
        }
        if domain == "session_config" {
            let bound_sid = fallback_sid.trim();
            if bound_sid.is_empty() {
                return ToolResult::err(
                    "安全拦截：session_config 缺少当前会话绑定上下文，禁止修改任意会话配置。",
                );
            }
            if let Some(ref target_sid) = id {
                if target_sid != bound_sid {
                    return ToolResult::err(
                        "安全拦截：session_config 仅允许修改当前会话自身配置，禁止跨会话篡改。",
                    );
                }
            }
        }
        if domain == "workspace_config" {
            let bound = fallback_ws
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty());
            match (bound, id.as_deref()) {
                (Some(_), None) => {}
                (Some(bound_ws), Some(target_ws)) if bound_ws == target_ws.trim() => {}
                _ => {
                    return ToolResult::err(
                        "安全拦截：workspace_config 仅允许修改当前会话绑定的工作区配置，禁止未绑定会话或跨工作区篡改。",
                    );
                }
            }
        }
        if patch_obj.is_empty() && !(matches!(domain.as_str(), "session_config" | "workspace_config") && reset) {
            let allowed = allowed_fields_for(&domain, ConfigWriteOp::Patch)
                .map(|fs| fs.join(", "))
                .unwrap_or_default();
            return ToolResult::err(format!(
                "更新配置失败：fields 不能为空，至少提供一个待修改字段。合法字段列表：[{allowed}]。"
            ));
        }
        let events = self.events_tx.clone();
        let workspaces = self.workspaces.clone();
        let out = self
            .db
            .run_blocking(move |d| {
                execute_patch(
                    d,
                    &workspaces,
                    &events,
                    &domain,
                    id,
                    fallback_sid,
                    fallback_ws,
                    reset,
                    patch_obj,
                )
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
        if let Err(msg) = mio_tools::validate_known_args(self, args) {
            return ToolResult::err(msg);
        }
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
        let out = self
            .db
            .run_blocking(move |d| execute_delete(d, &events, &domain, key))
            .await;

        match out {
            Ok(Ok(msg)) => ToolResult::ok(msg),
            Ok(Err(msg)) => ToolResult::err(format!("删除配置失败：{msg}")),
            Err(e) => ToolResult::err(format!("删除配置失败：{e}")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::appconfig_ops::mask_provider;
    use mio_model::{invalidate_scopes, ChatSession, Provider, SessionType, TavernPreset};
    use tokio_util::sync::CancellationToken;
    use uuid::Uuid;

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

    fn test_ws(dir: &std::path::Path) -> Arc<WorkspaceStore> {
        Arc::new(WorkspaceStore::open(dir.join("workspaces.json"), dir.join("default")))
    }

    #[tokio::test]
    async fn config_create_auto_generates_id_and_delete_rejects_missing_id() {
        let dir = std::env::temp_dir().join(format!("mio-appconfig-test-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let (tx, _rx) = broadcast::channel(16);
        let ctx = test_ctx();

        let schema_res = ConfigSchemaTool
            .invoke(json!({ "domain": "regex" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!schema_res.is_error);
        assert!(schema_res.text.contains("USER_INPUT"));
        assert!(schema_res.text.contains("自动生成"));

        let create = ConfigCreateTool { db: db.clone(), events_tx: tx.clone() };
        let created = create
            .invoke(
                json!({
                    "domain": "regex",
                    "fields": { "name": "NoIdRegex", "findRegex": "foo", "replaceString": "bar", "placement": ["AI_OUTPUT"] }
                })
                .as_object()
                .unwrap(),
                &ctx,
            )
            .await;
        assert!(!created.is_error, "create failed: {}", created.text);

        let delete = ConfigDeleteTool { db, events_tx: tx };
        let missing = delete
            .invoke(json!({ "domain": "regex", "id": "does-not-exist-999" }).as_object().unwrap(), &ctx)
            .await;
        assert!(missing.is_error && missing.text.contains("未找到"), "{}", missing.text);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn provider_and_model_config_tools_enforce_protocol_config_and_gemini_interactions() {
        let dir = std::env::temp_dir().join(format!("mio-appconfig-dialect-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let ws = test_ws(&dir);
        let (tx, _rx) = broadcast::channel(16);
        let ctx = test_ctx();

        let schema_res = ConfigSchemaTool
            .invoke(json!({ "domain": "provider" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!schema_res.is_error);
        assert!(schema_res.text.contains("GeminiInteractions"));
        assert!(schema_res.text.contains("protocolConfig"));

        let create = ConfigCreateTool { db: db.clone(), events_tx: tx.clone() };
        let patch = ConfigPatchTool { db: db.clone(), workspaces: ws, events_tx: tx };

        let ok_prov = create
            .invoke(
                json!({
                    "domain": "provider",
                    "fields": {
                        "id": "p-gi-1", "name": "Gemini GA", "type": "GeminiInteractions",
                        "protocolConfig": "  {\"presetId\":\"gemini_interactions_ga\",\"fallbackMaxTokens\":8192}  "
                    }
                })
                .as_object()
                .unwrap(),
                &ctx,
            )
            .await;
        assert!(!ok_prov.is_error, "valid provider create failed: {}", ok_prov.text);
        let saved = db.get_provider("p-gi-1").unwrap().expect("provider saved");
        assert_eq!(saved.provider_type, mio_model::ProviderType::GeminiInteractions);
        assert_eq!(saved.protocol_config, r#"{"presetId":"gemini_interactions_ga","fallbackMaxTokens":8192}"#);

        for bad_cfg in [r#"{"hallucinatedKey":true}"#, r#"{"fallbackMaxTokens":0}"#, r#"{"presetId":"unknown_preset_999"}"#] {
            let bad_create = create
                .invoke(
                    json!({ "domain": "provider", "fields": { "name": "BadProv", "type": "OpenAI", "protocolConfig": bad_cfg } })
                        .as_object().unwrap(),
                    &ctx,
                )
                .await;
            assert!(bad_create.is_error, "expected error for {bad_cfg}, got {}", bad_create.text);
            let bad_patch = patch
                .invoke(
                    json!({ "domain": "provider", "id": "p-gi-1", "fields": { "protocolConfig": bad_cfg } })
                        .as_object().unwrap(),
                    &ctx,
                )
                .await;
            assert!(bad_patch.is_error, "expected patch error for {bad_cfg}, got {}", bad_patch.text);
        }

        let ok_model = create
            .invoke(
                json!({
                    "domain": "model",
                    "fields": {
                        "id": "m-gi-1", "providerId": "p-gi-1", "wireId": "gemini-2.5-pro",
                        "name": "Gemini 2.5 Pro", "capabilityConfig": "{\"dialect\":{\"fallbackMaxTokens\":4096}}"
                    }
                })
                .as_object().unwrap(),
                &ctx,
            )
            .await;
        assert!(!ok_model.is_error, "valid model create failed: {}", ok_model.text);

        let bad_model = create
            .invoke(
                json!({
                    "domain": "model",
                    "fields": {
                        "providerId": "p-gi-1", "wireId": "gemini-2.5-pro",
                        "name": "BadDialectModel", "capabilityConfig": "{\"dialect\":{\"unknownDialectKey\":1}}"
                    }
                })
                .as_object().unwrap(),
                &ctx,
            )
            .await;
        assert!(bad_model.is_error, "invalid model dialect must fail: {}", bad_model.text);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn short_api_key_is_fully_masked_and_empty_session_config_patch_is_rejected() {
        let dir = std::env::temp_dir().join(format!("mio-appconfig-mask-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let ws = test_ws(&dir);
        let (tx, _rx) = broadcast::channel(16);

        assert_eq!(
            mask_provider(Provider { id: "p-short".into(), name: "ShortKey".into(), api_key: "abcd".into(), ..Provider::default() })["apiKey"].as_str(),
            Some("***")
        );
        assert_eq!(
            mask_provider(Provider { id: "p-long".into(), name: "LongKey".into(), api_key: "sk-1234567890".into(), ..Provider::default() })["apiKey"].as_str(),
            Some("sk-1***")
        );

        let patch = ConfigPatchTool { db, workspaces: ws, events_tx: tx };
        let empty_ctx = ToolCallContext { session_id: "   ".into(), ..test_ctx() };
        let err = patch
            .invoke(json!({ "domain": "session_config", "fields": { "regexEnabled": true } }).as_object().unwrap(), &empty_ctx)
            .await;
        assert!(err.is_error, "empty session_id must fail: {}", err.text);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn config_patch_rejects_blank_or_missing_preset_and_delete_emits_config_and_sessions_invalidations() {
        let dir = std::env::temp_dir().join(format!("mio-appconfig-preset-{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        db.upsert_session(&ChatSession {
            id: "s-test".into(),
            title: "preset-test".into(),
            assistant_id: String::new(),
            model_id: None,
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: None,
            session_type: SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();
        let ws = test_ws(&dir);
        let (tx, mut rx) = broadcast::channel(32);
        let ctx = test_ctx();

        let patch = ConfigPatchTool { db: db.clone(), workspaces: ws, events_tx: tx.clone() };
        for domain in ["global_config", "session_config"] {
            for bad in ["", "   ", "missing-preset-999"] {
                let res = patch
                    .invoke(json!({ "domain": domain, "fields": { "presetId": bad } }).as_object().unwrap(), &ctx)
                    .await;
                assert!(
                    res.is_error && (res.text.contains("presetId") || res.text.contains("不存在")),
                    "{domain} patch must reject presetId={bad:?}, got: {}",
                    res.text
                );
            }
        }

        db.upsert_preset(&TavernPreset {
            id: "p-tool".into(),
            name: "Tool Preset".into(),
            squash_system_messages: false,
            entries: Vec::new(),
        })
        .unwrap();
        let ok = patch
            .invoke(json!({ "domain": "global_config", "fields": { "presetId": "p-tool" } }).as_object().unwrap(), &ctx)
            .await;
        assert!(!ok.is_error, "valid preset patch failed: {}", ok.text);

        while rx.try_recv().is_ok() {}
        let del = ConfigDeleteTool { db, events_tx: tx };
        let del_res = del
            .invoke(json!({ "domain": "preset", "id": "p-tool" }).as_object().unwrap(), &ctx)
            .await;
        assert!(!del_res.is_error, "preset delete failed: {}", del_res.text);

        let mut scopes = Vec::new();
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, .. } = ev {
                scopes.push(scope);
            }
        }
        assert!(scopes.contains(&invalidate_scopes::PRESETS.to_string()), "scopes: {scopes:?}");
        assert!(scopes.contains(&invalidate_scopes::CONFIG.to_string()), "scopes: {scopes:?}");
        assert!(scopes.contains(&invalidate_scopes::SESSIONS.to_string()), "scopes: {scopes:?}");

        let _ = std::fs::remove_dir_all(&dir);
    }
}
