//! 三层会话配置（全局默认 → 工作区默认 → 创建即独立会话副本）共享契约与 Class A 字段净化器。
//!
//! 职责边界：
//! - **Class A（会话执行配方）**：本文件列出的 27 个配置键，允许出现在全局默认、工作区默认、新会话草稿与持久化会话快照中；
//! - **Class B（凭据/服务商地址/全局禁用总开关/实时文件与安全底线）**：严禁进入工作区默认或新会话草稿，由运行期按 ID 实时查询。

use crate::{BUILTIN_PRESET_ID, MEMORY_PRESET_ID};
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};

/// 工作区默认配置视图（`GET/PUT /api/v1/workspaces/{id}/config` 与 `POST .../config/reset`）。
#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceConfigDto {
    /// 生效默认配置（`GlobalDefaults` 叠加本工作区显式覆写后的完整扁平视图，含 `workspaceId`）。
    pub effective: Value,
    /// 本工作区显式覆写的稀疏键集合（缺键表示继承全局默认）。
    pub overrides: Value,
}

/// Class A 全部合法配置键（严格对齐 Kotlin `SessionConfig` 27 字段）。
pub const CLASS_A_SESSION_CONFIG_KEYS: &[&str] = &[
    "localTools",
    "presetId",
    "regexEnabled",
    "regexGroupIds",
    "compressModelId",
    "compressPrecompactPercent",
    "compressTriggerPercent",
    "compressKeepPercent",
    "compressRatio",
    "knowledgeBaseId",
    "containerId",
    "workspaceId",
    "defaultAssistantId",
    "imageModelId",
    "advancedImageProfileId",
    "chatModelId",
    "workspaceContext",
    "workspaceBindingId",
    "workspaceCwd",
    "memoryAutoExtract",
    "memoryExtractModelId",
    "memoryExtractPresetId",
    "videoProfileId",
    "enabledHooks",
    "sandboxMode",
    "sandboxNetwork",
    "autoCheckpoints",
];

/// 内置出厂基线（单一真相源，供 `mio-db`、`mio-kernel` 与单测共享）。
pub fn builtin_session_config_defaults() -> Value {
    json!({
        "localTools": [],
        "presetId": BUILTIN_PRESET_ID,
        "regexEnabled": true,
        "regexGroupIds": [],
        "compressModelId": "",
        "compressPrecompactPercent": 50,
        "compressTriggerPercent": 75,
        "compressKeepPercent": 30,
        "compressRatio": 4,
        "knowledgeBaseId": "",
        "containerId": "",
        "workspaceId": "",
        "defaultAssistantId": "",
        "imageModelId": "",
        "advancedImageProfileId": "",
        "chatModelId": "",
        "workspaceContext": false,
        "workspaceBindingId": "",
        "workspaceCwd": "",
        "memoryAutoExtract": false,
        "memoryExtractModelId": "",
        "memoryExtractPresetId": MEMORY_PRESET_ID,
        "videoProfileId": "",
        "enabledHooks": [],
        "sandboxMode": "off",
        "sandboxNetwork": "inherit",
        "autoCheckpoints": false
    })
}

/// 严禁进入工作区默认或会话配置的 Class B 凭据/安全底线键。
pub const CLASS_B_FORBIDDEN_CONFIG_KEYS: &[&str] = &[
    "apiKey",
    "baseUrl",
    "providerId",
    "token",
    "authToken",
    "secret",
];

/// 严格校验并净化稀疏配置补丁（覆盖 4 态脏输入：缺键 / 显式 `null` / 越界 `0` 或错类型 / 未知及 Class B 键拒收）。
///
/// - `allow_workspace_id = false`：用于 `PUT /workspaces/{id}/config`，禁止在工作区默认里篡改 `workspaceId`。
/// - `null` 值会原样保留在返回 `Map` 中，由调用方按语义处理（工作区默认：`null` = 清除覆写、回归继承全局；草稿：`null` = 未覆写）。
/// - 显式空数组 `[]`、空串 `""`、`false` 均为合法显式覆写，绝不静默丢弃。
pub fn sanitize_session_config_patch(
    raw: &Value,
    allow_workspace_id: bool,
) -> Result<Map<String, Value>, String> {
    sanitize_session_config_inner(raw, allow_workspace_id, true)
}

/// 兼容 `PUT /sessions/{id}/config` 的宽容更新净化：仍严拒 Class B 凭据键与已知 Class A 字段的非法类型/越界值，
/// 仅忽略旧版客户端附带的非安全未知键（1:1 对齐 JVM `CoreRoutes` 的 `ignoreUnknownKeys = true`）。
pub fn sanitize_session_config_update(raw: &Value) -> Result<Map<String, Value>, String> {
    sanitize_session_config_inner(raw, true, false)
}

fn sanitize_session_config_inner(
    raw: &Value,
    allow_workspace_id: bool,
    reject_unknown: bool,
) -> Result<Map<String, Value>, String> {
    let Some(obj) = raw.as_object() else {
        return Err("配置补丁必须是 JSON 对象".to_string());
    };
    let mut out = Map::with_capacity(obj.len());
    for (key, val) in obj {
        if CLASS_B_FORBIDDEN_CONFIG_KEYS.contains(&key.as_str()) {
            return Err(format!("不允许的配置字段: '{key}'"));
        }
        if !CLASS_A_SESSION_CONFIG_KEYS.contains(&key.as_str()) {
            if reject_unknown {
                return Err(format!("不允许的配置字段: '{key}'"));
            }
            continue;
        }
        if key == "workspaceId" && !allow_workspace_id {
            return Err("工作区默认配置不允许修改 'workspaceId'".to_string());
        }
        if val.is_null() {
            out.insert(key.clone(), Value::Null);
            continue;
        }
        let normalized = validate_class_a_value(key, val)?;
        out.insert(key.clone(), normalized);
    }
    Ok(out)
}

fn validate_class_a_value(key: &str, val: &Value) -> Result<Value, String> {
    match key {
        "localTools" | "regexGroupIds" | "enabledHooks" => {
            let Some(arr) = val.as_array() else {
                return Err(format!("字段 '{key}' 必须是字符串数组"));
            };
            let mut list = Vec::with_capacity(arr.len());
            for item in arr {
                let Some(s) = item.as_str() else {
                    return Err(format!("字段 '{key}' 的元素必须是字符串"));
                };
                let trimmed = s.trim();
                if !trimmed.is_empty() && !list.iter().any(|x: &String| x == trimmed) {
                    list.push(trimmed.to_string());
                }
            }
            Ok(Value::Array(list.into_iter().map(Value::String).collect()))
        }
        "regexEnabled" | "workspaceContext" | "memoryAutoExtract" | "autoCheckpoints" => {
            let Some(b) = val.as_bool() else {
                return Err(format!("字段 '{key}' 必须是布尔值"));
            };
            Ok(Value::Bool(b))
        }
        "compressRatio" => {
            let Some(n) = val.as_i64() else {
                return Err("字段 'compressRatio' 必须是正整数".to_string());
            };
            if !(1..=100).contains(&n) {
                return Err(format!("字段 'compressRatio' 超出范围 (1..=100): {n}"));
            }
            Ok(json!(n))
        }
        "compressPrecompactPercent" | "compressTriggerPercent" | "compressKeepPercent" => {
            let Some(n) = val.as_i64() else {
                return Err(format!("字段 '{key}' 必须是整数"));
            };
            if !(0..=100).contains(&n) {
                return Err(format!("字段 '{key}' 超出范围 (0..=100): {n}"));
            }
            Ok(json!(n))
        }
        "sandboxMode" => {
            if let Some(s) = val.as_str() {
                match s.trim() {
                    "off" => Ok(Value::String("off".to_string())),
                    "strict" => Ok(Value::String("strict".to_string())),
                    other => Err(format!("字段 'sandboxMode' 非法取值: '{other}'")),
                }
            } else if let Some(b) = val.as_bool() {
                Ok(Value::String(if b { "strict" } else { "off" }.to_string()))
            } else {
                Err("字段 'sandboxMode' 必须是 'off' 或 'strict'".to_string())
            }
        }
        "sandboxNetwork" => {
            let Some(s) = val.as_str() else {
                return Err("字段 'sandboxNetwork' 必须是 'inherit' 或 'deny'".to_string());
            };
            match s.trim() {
                "inherit" => Ok(Value::String("inherit".to_string())),
                "deny" => Ok(Value::String("deny".to_string())),
                other => Err(format!("字段 'sandboxNetwork' 非法取值: '{other}'")),
            }
        }
        "presetId" => {
            let Some(s) = val.as_str() else {
                return Err("字段 'presetId' 必须是字符串".to_string());
            };
            let trimmed = s.trim();
            if trimmed.is_empty() {
                return Err("字段 'presetId' 不能为空".to_string());
            }
            Ok(Value::String(trimmed.to_string()))
        }
        _ => {
            let Some(s) = val.as_str() else {
                return Err(format!("字段 '{key}' 必须是字符串"));
            };
            Ok(Value::String(s.to_string()))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::BUILTIN_PRESET_ID;

    #[test]
    fn builtin_defaults_bind_builtin_default_preset_and_reject_blank_preset_id() {
        let defaults = builtin_session_config_defaults();
        assert_eq!(defaults["presetId"], json!(BUILTIN_PRESET_ID));

        for bad in ["", "   ", "\t\n"] {
            let err_patch = sanitize_session_config_patch(&json!({ "presetId": bad }), false)
                .expect_err("blank presetId must be rejected by patch sanitizer");
            assert!(err_patch.contains("presetId"), "unexpected error: {err_patch}");

            let err_update = sanitize_session_config_update(&json!({ "presetId": bad }))
                .expect_err("blank presetId must be rejected by update sanitizer");
            assert!(err_update.contains("presetId"), "unexpected error: {err_update}");
        }

        // null 保留（工作区清除覆写语义），省略 presetId 放行，非空自动 trim
        let null_ok = sanitize_session_config_patch(&json!({ "presetId": null }), false)
            .expect("null presetId should pass for workspace override clear");
        assert_eq!(null_ok["presetId"], Value::Null);

        let omitted_ok = sanitize_session_config_patch(&json!({ "regexEnabled": false }), false)
            .expect("omitted presetId should pass");
        assert!(!omitted_ok.contains_key("presetId"));

        let trimmed_ok = sanitize_session_config_patch(&json!({ "presetId": "  p-custom  " }), false)
            .expect("trimmed non-empty presetId should pass");
        assert_eq!(trimmed_ok["presetId"], json!("p-custom"));
    }

    #[test]
    fn sanitize_accepts_explicit_empty_values_and_null_and_rejects_dirty_inputs() {
        // 1. 合法显式空数组、可空业务字段空串、false 与 null 均原样保留
        let ok = sanitize_session_config_patch(
            &json!({
                "localTools": [],
                "containerId": "",
                "presetId": BUILTIN_PRESET_ID,
                "regexEnabled": false,
                "sandboxMode": "strict",
                "compressRatio": 4,
                "knowledgeBaseId": null
            }),
            false,
        )
        .expect("valid patch should pass");
        assert_eq!(ok["localTools"], json!([]));
        assert_eq!(ok["containerId"], json!(""));
        assert_eq!(ok["presetId"], json!(BUILTIN_PRESET_ID));
        assert_eq!(ok["regexEnabled"], json!(false));
        assert_eq!(ok["sandboxMode"], json!("strict"));
        assert_eq!(ok["knowledgeBaseId"], Value::Null);

        // 2. 反例：拒绝 0 作为正整数 compressRatio（绝不静默 clamp 为 1）
        let err_zero = sanitize_session_config_patch(&json!({ "compressRatio": 0 }), false)
            .expect_err("zero compressRatio must be rejected");
        assert!(err_zero.contains("compressRatio"));

        // 3. 反例：拒绝 Class B 凭据/未知幻觉键
        for bad_key in ["apiKey", "baseUrl", "providerId", "hallucinatedField"] {
            let err = sanitize_session_config_patch(&json!({ bad_key: "x" }), true)
                .expect_err("unknown or Class B key must be rejected");
            assert!(err.contains(bad_key), "unexpected error: {err}");
        }

        // 4. 反例：工作区默认禁止覆写 workspaceId
        let err_ws = sanitize_session_config_patch(&json!({ "workspaceId": "ws-2" }), false)
            .expect_err("workspaceId must be rejected for workspace defaults");
        assert!(err_ws.contains("workspaceId"));
    }
}
