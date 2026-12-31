//! `appconfig_tools` 嵌套 `fields` 白名单与领域语义校验原语（唯一真相源，与 `config_schema` 对齐）。

use mio_model::{Assistant, ModelInfo, Provider, RegexScript, TavernPreset};
use serde_json::{Map, Value};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum ConfigWriteOp {
    Create,
    Patch,
}

pub(crate) const BLOCKED_CONFIG_SECURITY_KEYS: &[&str] = &[
    "localTools",
    "local_tools",
    "containerId",
    "container_id",
    "workspaceId",
    "workspace_id",
    "workspaceCwd",
    "workspace_cwd",
    "workspaceBindingId",
    "workspace_binding_id",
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

pub(crate) const GLOBAL_SESSION_CONFIG_FIELDS: &[&str] = &[
    "advancedImageProfileId",
    "autoCheckpoints",
    "chatModelId",
    "compressKeepPercent",
    "compressModelId",
    "compressPrecompactPercent",
    "compressRatio",
    "compressTriggerPercent",
    "defaultAssistantId",
    "imageModelId",
    "knowledgeBaseId",
    "memoryAutoExtract",
    "memoryExtractModelId",
    "memoryExtractPresetId",
    "presetId",
    "regexEnabled",
    "regexGroupIds",
    "videoProfileId",
    "workspaceContext",
];

pub(crate) const PROVIDER_CREATE_FIELDS: &[&str] = &[
    "apiKey",
    "baseUrl",
    "enabled",
    "id",
    "kind",
    "name",
    "path",
    "protocolConfig",
    "thinkingPassback",
    "type",
];

pub(crate) const PROVIDER_PATCH_FIELDS: &[&str] = &[
    "apiKey",
    "baseUrl",
    "enabled",
    "kind",
    "name",
    "path",
    "protocolConfig",
    "thinkingPassback",
    "type",
];

pub(crate) const MODEL_CREATE_FIELDS: &[&str] = &[
    "capabilityConfig",
    "contextTokens",
    "id",
    "inputModalities",
    "maxOutputTokens",
    "name",
    "outputModalities",
    "providerId",
    "temperature",
    "thinking",
    "topP",
    "type",
    "wireId",
];

pub(crate) const MODEL_PATCH_FIELDS: &[&str] = &[
    "capabilityConfig",
    "contextTokens",
    "inputModalities",
    "maxOutputTokens",
    "name",
    "outputModalities",
    "providerId",
    "temperature",
    "thinking",
    "topP",
    "type",
    "wireId",
];

pub(crate) const ASSISTANT_CREATE_FIELDS: &[&str] = &[
    "alternateGreetings",
    "avatar",
    "description",
    "firstMessage",
    "id",
    "mesExamples",
    "name",
    "personality",
    "scenario",
];

pub(crate) const ASSISTANT_PATCH_FIELDS: &[&str] = &[
    "alternateGreetings",
    "avatar",
    "description",
    "firstMessage",
    "mesExamples",
    "name",
    "personality",
    "scenario",
];

pub(crate) const PRESET_CREATE_FIELDS: &[&str] = &[
    "entries",
    "id",
    "name",
    "squashSystemMessages",
];

pub(crate) const PRESET_PATCH_FIELDS: &[&str] = &[
    "entries",
    "name",
    "squashSystemMessages",
];

pub(crate) const PRESET_ENTRY_FIELDS: &[&str] = &[
    "content",
    "enabled",
    "entryIndex",
    "forbidOverrides",
    "identifier",
    "injectionDepth",
    "injectionOrder",
    "injectionPosition",
    "marker",
    "mounted",
    "name",
    "role",
    "systemPrompt",
];

pub(crate) const REGEX_CREATE_FIELDS: &[&str] = &[
    "disabled",
    "findRegex",
    "groupId",
    "id",
    "maxDepth",
    "minDepth",
    "name",
    "ownerAssistantId",
    "placement",
    "replaceString",
    "scope",
    "sortOrder",
    "trimStrings",
];

pub(crate) const REGEX_PATCH_FIELDS: &[&str] = &[
    "disabled",
    "findRegex",
    "groupId",
    "maxDepth",
    "minDepth",
    "name",
    "ownerAssistantId",
    "placement",
    "replaceString",
    "scope",
    "sortOrder",
    "trimStrings",
];

pub(crate) const REGEX_GROUP_CREATE_FIELDS: &[&str] = &["name", "ownerAssistantId"];

pub(crate) const REGEX_GROUP_PATCH_FIELDS: &[&str] = &["name"];

pub(crate) fn allowed_fields_for(domain: &str, op: ConfigWriteOp) -> Option<&'static [&'static str]> {
    match (domain, op) {
        ("global_config" | "workspace_config" | "session_config", ConfigWriteOp::Patch) => {
            Some(GLOBAL_SESSION_CONFIG_FIELDS)
        }
        ("provider", ConfigWriteOp::Create) => Some(PROVIDER_CREATE_FIELDS),
        ("provider", ConfigWriteOp::Patch) => Some(PROVIDER_PATCH_FIELDS),
        ("model", ConfigWriteOp::Create) => Some(MODEL_CREATE_FIELDS),
        ("model", ConfigWriteOp::Patch) => Some(MODEL_PATCH_FIELDS),
        ("assistant", ConfigWriteOp::Create) => Some(ASSISTANT_CREATE_FIELDS),
        ("assistant", ConfigWriteOp::Patch) => Some(ASSISTANT_PATCH_FIELDS),
        ("preset", ConfigWriteOp::Create) => Some(PRESET_CREATE_FIELDS),
        ("preset", ConfigWriteOp::Patch) => Some(PRESET_PATCH_FIELDS),
        ("regex", ConfigWriteOp::Create) => Some(REGEX_CREATE_FIELDS),
        ("regex", ConfigWriteOp::Patch) => Some(REGEX_PATCH_FIELDS),
        ("regex_group", ConfigWriteOp::Create) => Some(REGEX_GROUP_CREATE_FIELDS),
        ("regex_group", ConfigWriteOp::Patch) => Some(REGEX_GROUP_PATCH_FIELDS),
        _ => None,
    }
}

/// 校验 `global_config` / `session_config` 安全字段禁区（优先于未知字段提示，确保自提权被明确拦截）。
pub(crate) fn validate_config_security_keys(patch: &Map<String, Value>) -> Result<(), String> {
    for key in patch.keys() {
        if BLOCKED_CONFIG_SECURITY_KEYS
            .iter()
            .any(|b| b.eq_ignore_ascii_case(key))
        {
            return Err(format!(
                "安全拦截：字段 '{key}' 属于权限/沙箱/工具授权边界，禁止模型通过 config_patch 自提权修改，请由用户在设置页操作。"
            ));
        }
    }
    Ok(())
}

/// 严格校验嵌套 `fields` 键白名单，拒收任何未在规范 Schema 中的幻觉字段并返回合法字段清单。
pub(crate) fn validate_domain_fields(
    domain: &str,
    op: ConfigWriteOp,
    fields: &Map<String, Value>,
) -> Result<(), String> {
    if matches!(domain, "global_config" | "workspace_config" | "session_config") {
        validate_config_security_keys(fields)?;
    }
    let Some(allowed) = allowed_fields_for(domain, op) else {
        let op_name = match op {
            ConfigWriteOp::Create => "create",
            ConfigWriteOp::Patch => "patch",
        };
        return Err(format!("配置域 {domain} 不支持 {op_name}。"));
    };

    let mut unknown: Vec<&str> = fields
        .keys()
        .filter(|k| !allowed.contains(&k.as_str()))
        .map(String::as_str)
        .collect();
    if !unknown.is_empty() {
        unknown.sort_unstable();
        return Err(format!(
            "配置域 '{domain}' 的 fields 包含未知或不支持的字段 [{}]。合法字段列表：[{}]。请先调用 config_schema(domain=\"{domain}\") 核对字段后重试。",
            unknown.join(", "),
            allowed.join(", ")
        ));
    }

    if domain == "preset" {
        if let Some(entries_val) = fields.get("entries") {
            validate_preset_entries_keys(entries_val)?;
        }
    }
    if matches!(domain, "global_config" | "workspace_config" | "session_config") {
        validate_global_or_session_field_types(fields)?;
    }

    Ok(())
}

fn validate_preset_entries_keys(entries_val: &Value) -> Result<(), String> {
    if entries_val.is_null() {
        return Ok(());
    }
    let Some(arr) = entries_val.as_array() else {
        return Err("preset.entries 必须是条目对象数组。".into());
    };
    for (idx, item) in arr.iter().enumerate() {
        let Some(obj) = item.as_object() else {
            return Err(format!("preset.entries[{idx}] 必须是 JSON 对象。"));
        };
        let mut unknown: Vec<&str> = obj
            .keys()
            .filter(|k| !PRESET_ENTRY_FIELDS.contains(&k.as_str()))
            .map(String::as_str)
            .collect();
        if !unknown.is_empty() {
            unknown.sort_unstable();
            return Err(format!(
                "配置域 'preset' 的 entries[{idx}] 包含未知字段 [{}]。合法字段列表：[{}]。",
                unknown.join(", "),
                PRESET_ENTRY_FIELDS.join(", ")
            ));
        }
    }
    Ok(())
}

fn validate_global_or_session_field_types(fields: &Map<String, Value>) -> Result<(), String> {
    for (k, v) in fields {
        if v.is_null() {
            continue;
        }
        match k.as_str() {
            "chatModelId"
            | "compressModelId"
            | "imageModelId"
            | "advancedImageProfileId"
            | "videoProfileId"
            | "defaultAssistantId"
            | "knowledgeBaseId"
            | "memoryExtractModelId"
            | "memoryExtractPresetId" => {
                if !v.is_string() {
                    return Err(format!("字段 '{k}' 必须是字符串或 null。"));
                }
            }
            "presetId" => {
                let Some(s) = v.as_str() else {
                    return Err("字段 'presetId' 必须是字符串或 null。".to_string());
                };
                if s.trim().is_empty() {
                    return Err("字段 'presetId' 不能为空。".to_string());
                }
            }
            "memoryAutoExtract" | "regexEnabled" | "workspaceContext" | "autoCheckpoints" => {
                if !v.is_boolean() {
                    return Err(format!("字段 '{k}' 必须是布尔值或 null。"));
                }
            }
            "compressPrecompactPercent"
            | "compressTriggerPercent"
            | "compressKeepPercent"
            | "compressRatio" => {
                let Some(n) = v.as_i64() else {
                    return Err(format!("字段 '{k}' 必须是整数或 null。"));
                };
                let (min, max) = match k.as_str() {
                    "compressPrecompactPercent" => (0, 100),
                    "compressTriggerPercent" => (0, 100),
                    "compressKeepPercent" => (0, 100),
                    "compressRatio" => (1, 100),
                    _ => unreachable!(),
                };
                if !(min..=max).contains(&n) {
                    return Err(format!("字段 '{k}' 越界：必须在 {min}..={max} 范围内（当前为 {n}）。"));
                }
            }
            "regexGroupIds" => {
                let Some(arr) = v.as_array() else {
                    return Err("字段 'regexGroupIds' 必须是字符串数组或 null。".into());
                };
                if !arr.iter().all(Value::is_string) {
                    return Err("字段 'regexGroupIds' 的每一项都必须是字符串。".into());
                }
            }
            _ => {}
        }
    }
    Ok(())
}

/// 在已通过键白名单校验后，移除显式 `null` 的顶层可选字段（及 `preset.entries` 内可选 `null` 字段），
/// 避免 `#[serde(default)]` 非 `Option` 字段因显式 `null` 报 serde 反序列化类型错。
pub(crate) fn strip_nulls_for_create(domain: &str, fields: &Map<String, Value>) -> Value {
    let mut cleaned = Map::new();
    for (k, v) in fields {
        if v.is_null() {
            continue;
        }
        if domain == "preset" && k == "entries" {
            if let Some(arr) = v.as_array() {
                let cleaned_entries: Vec<Value> = arr
                    .iter()
                    .map(|item| {
                        if let Some(obj) = item.as_object() {
                            let inner: Map<String, Value> = obj
                                .iter()
                                .filter(|(_, iv)| !iv.is_null())
                                .map(|(ik, iv)| (ik.clone(), iv.clone()))
                                .collect();
                            Value::Object(inner)
                        } else {
                            item.clone()
                        }
                    })
                    .collect();
                cleaned.insert(k.clone(), Value::Array(cleaned_entries));
                continue;
            }
        }
        cleaned.insert(k.clone(), v.clone());
    }
    Value::Object(cleaned)
}

pub(crate) fn validate_and_normalize_provider(p: &mut Provider) -> Result<(), String> {
    let trimmed_name = p.name.trim();
    if trimmed_name.is_empty() {
        return Err("请填写提供商名称".into());
    }
    p.name = trimmed_name.to_string();
    p.base_url = mio_llm::validate_optional_http_url(&p.base_url, "Base URL")?;
    p.path = p.path.trim().to_string();
    p.protocol_config = p.protocol_config.trim().to_string();
    mio_model::validate_strict_dialect_patch_json(&p.protocol_config)?;
    Ok(())
}

pub(crate) fn validate_and_normalize_model(m: &mut ModelInfo) -> Result<(), String> {
    m.name = m.name.trim().to_string();
    if m.name.is_empty() {
        return Err("请填写模型名称".into());
    }
    m.wire_id = m.wire_id.trim().to_string();
    if m.wire_id.is_empty() {
        return Err("请填写模型 wireId".into());
    }
    m.provider_id = m.provider_id.trim().to_string();
    if m.provider_id.is_empty() {
        return Err("请填写所属提供商 providerId".into());
    }
    if m.context_tokens < 0 {
        return Err("contextTokens 不能为负数".into());
    }
    if let Some(t) = m.temperature {
        if !t.is_finite() || !(0.0..=2.0).contains(&t) {
            return Err("temperature 必须在 0 到 2 之间".into());
        }
    }
    if let Some(p) = m.top_p {
        if !p.is_finite() || !(0.0..=1.0).contains(&p) {
            return Err("topP 必须在 0 到 1 之间".into());
        }
    }
    if let Some(max_out) = m.max_output_tokens {
        if max_out <= 0 {
            return Err("maxOutputTokens 必须为正整数".into());
        }
    }
    let cap = m.capability_config.trim();
    if !cap.is_empty() {
        let parsed = serde_json::from_str::<Value>(cap)
            .map_err(|_| "capabilityConfig 必须为空串或合法 JSON 对象".to_string())?;
        if !parsed.is_object() {
            return Err("capabilityConfig 必须为空串或合法 JSON 对象".into());
        }
    }
    m.capability_config = cap.to_string();
    mio_model::validate_strict_model_capability_dialect(&m.capability_config)?;
    Ok(())
}

pub(crate) fn validate_and_normalize_assistant(a: &mut Assistant) -> Result<(), String> {
    let trimmed = a.name.trim();
    if trimmed.is_empty() {
        return Err("请填写助手名称".into());
    }
    a.name = trimmed.to_string();
    Ok(())
}

pub(crate) fn validate_and_normalize_preset(pr: &mut TavernPreset) -> Result<(), String> {
    let trimmed = pr.name.trim();
    if trimmed.is_empty() {
        return Err("请填写预设名称".into());
    }
    pr.name = trimmed.to_string();
    Ok(())
}

pub(crate) fn validate_and_normalize_regex(sc: &mut RegexScript) -> Result<(), String> {
    let trimmed = sc.name.trim();
    if trimmed.is_empty() {
        return Err("请填写显示正则名称".into());
    }
    sc.name = trimmed.to_string();
    mio_prompt::validate_regex_pattern(&sc.find_regex)?;
    sc.group_id = sc
        .group_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    sc.owner_assistant_id = sc
        .owner_assistant_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    Ok(())
}

pub(crate) fn merge_config_patch(base: &mut Value, patch: &Map<String, Value>) {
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

pub(crate) fn domain_schema_doc(domain: &str) -> Option<&'static str> {
    match domain {
        "global_config" => Some(
            "global_config（单态，get/patch）：\n\
            - chatModelId / compressModelId / imageModelId / advancedImageProfileId / videoProfileId / defaultAssistantId / presetId / knowledgeBaseId: string\n\
            - compressTriggerPercent / compressKeepPercent / compressPrecompactPercent / compressRatio: integer\n\
            - memoryAutoExtract / regexEnabled / workspaceContext / autoCheckpoints: boolean\n\
            - regexGroupIds: string[]\n\
            - memoryExtractModelId / memoryExtractPresetId: string\n\
            - 安全字段（localTools / containerId / workspaceId / workspaceCwd / workspaceBindingId / sandboxMode / sandboxNetwork / enabledHooks / enabledMcpServers / enabledPlugins）禁止经 config_patch 修改，请在设置界面调整。",
        ),
        "workspace_config" => Some(
            "workspace_config（单态，get/patch）：工作区默认配置（与 global_config 相同 19 个非安全字段与安全字段禁区；id 省略取当前会话绑定工作区）。\n\
            - patch 仅允许修改当前会话绑定的工作区，禁止跨工作区篡改；传 null 清除本工作区覆写回归继承全局，传 reset=true 重置工作区默认配置。\n\
            - 返回 { effective, overrides }（与 HTTP GET /workspaces/{id}/config 一致）。",
        ),
        "session_config" => Some(
            "session_config（单态，get/patch）：仅限修改当前会话的非安全覆盖字段（与 global_config 同口径）；禁止跨会话篡改与修改安全字段。传 null 可将单项重置为所属工作区默认，传 reset=true 重新物化拷贝所属工作区默认（保留 workspaceId/workspaceCwd/workspaceBindingId）。",
        ),
        "selection" => Some(
            "selection（单态，只读 get）：返回 { modelId: string, assistantId: string, sessionId: string }。",
        ),
        "provider" => Some(
            "provider（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
            - 必填：name(string), type(\"OpenAI\"|\"Claude\"|\"Google\"|\"OpenAIResponses\"|\"GeminiInteractions\")\n\
            - 可选：id(string, 仅 create 可省略自动生成), baseUrl(string, 可空或合法 http(s) URL), apiKey(string, 读时脱敏), path(string), enabled(boolean, 默认 true), kind(\"MODEL\"|\"VOICE\", 默认 \"MODEL\"), thinkingPassback(boolean), protocolConfig(string, 空串或协议方言 JSON 对象)\n\
            - create 示例：{\"name\":\"Demo\",\"type\":\"OpenAI\",\"baseUrl\":\"https://api.example.com/v1\"}",
        ),
        "model" => Some(
            "model（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
            - 必填：providerId(string), wireId(string), name(string)\n\
            - 可选：id(string, 仅 create 可省略自动生成), type(\"CHAT\"|\"EMBEDDING\"|\"IMAGE\"|\"RERANK\"|\"TTS\"|\"ASR\", 默认 \"CHAT\"), contextTokens(int), temperature(number, 0..2), topP(number, 0..1), maxOutputTokens(int, >0), inputModalities((\"TEXT\"|\"IMAGE\"|\"AUDIO\")[]), outputModalities((\"TEXT\"|\"IMAGE\"|\"AUDIO\")[]), thinking(object), capabilityConfig(string, 空串或 JSON 对象)",
        ),
        "assistant" => Some(
            "assistant（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
            - 必填：name(string)\n\
            - 可选：id(string, 仅 create 可省略自动生成), description(string), personality(string), scenario(string), firstMessage(string), mesExamples(string), avatar(string), alternateGreetings(string[])",
        ),
        "preset" => Some(
            "preset（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
            - 必填：name(string)\n\
            - 可选：id(string, 仅 create 可省略自动生成), squashSystemMessages(boolean), entries(PresetEntry[])",
        ),
        "regex" => Some(
            "regex（集合，get/create/patch/delete；create 时 id 可省略自动生成 UUID）：\n\
            - 必填：name(string), findRegex(string, 合法裸正则或 /pattern/flags)\n\
            - 可选：id(string, 仅 create 可省略自动生成), replaceString(string, 默认 \"\"), placement((\"USER_INPUT\"|\"AI_OUTPUT\"|\"REASONING\")[], 默认 []), scope(\"GLOBAL\"|\"SCOPED\", 默认 \"GLOBAL\"), disabled(boolean, 默认 false), trimStrings(string[]), ownerAssistantId(string|null), groupId(string|null), minDepth(int|null), maxDepth(int|null), sortOrder(int)\n\
            - get 不传 id 返回 { groups, globalScripts, scopedScripts }（包含角色私有分组与脚本）\n\
            - create 示例：{\"name\":\"脱敏\",\"findRegex\":\"foo\",\"replaceString\":\"bar\",\"placement\":[\"AI_OUTPUT\"]}",
        ),
        "regex_group" => Some(
            "regex_group（集合，get/create/patch/delete；create 时 id 自动生成）：\n\
            - create 必填：name(string)，可选：ownerAssistantId(string|null)\n\
            - patch 必填：id + name(string)，用于重命名分组（含角色私有分组）",
        ),
        _ => None,
    }
}

pub(crate) fn parse_and_validate_regex_group_fields(
    fields: &Map<String, Value>,
) -> Result<(String, Option<String>), String> {
    let Some(raw_name) = fields.get("name").and_then(Value::as_str) else {
        return Err("缺少必填字段 name（正则分组名称）".into());
    };
    let name = raw_name.trim();
    if name.is_empty() {
        return Err("请填写正则分组名称".into());
    }
    let owner = match fields.get("ownerAssistantId") {
        None | Some(Value::Null) => None,
        Some(Value::String(s)) => {
            let trimmed = s.trim();
            if trimmed.is_empty() {
                None
            } else {
                Some(trimmed.to_string())
            }
        }
        Some(_) => return Err("字段 'ownerAssistantId' 必须是字符串或 null".into()),
    };
    Ok((name.to_string(), owner))
}
