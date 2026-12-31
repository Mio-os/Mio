//! 会话出生构造器（Copy-on-Create 独立快照）：
//! 将 `GlobalDefaults ⊕ Workspace[wsId].overrides ⊕ draftConfig` + 显式模型物化为完整扁平的 Class A 独立副本，
//! 彻底消除跨工作区串台、老会话被全局改动倒灌污染、`encodeDefaults` 反向冲毁与偷塞 `"a1"` 助手等根因。

use mio_db::{DbError, MioDb};
use mio_model::{
    sanitize_session_config_patch, ChatSession, NewChatDto, SessionPermission, SessionType,
};
use serde_json::{Map, Value};
use uuid::Uuid;

/// 预校验错误前缀，供 `routes/runtime.rs` 确定性映射为 HTTP 400（区别于内部/存储错误）。
pub const VALIDATION_ERROR_PREFIX: &str = "INVALID_SESSION_CONFIG:";

pub fn strip_validation_error(err: &str) -> Option<&str> {
    err.strip_prefix(VALIDATION_ERROR_PREFIX)
}

/// 预校验并解析 `NewChatDto` 的目标工作区与净化草稿补丁。
pub(crate) struct PreparedSessionBirth {
    pub workspace_id: String,
    pub assistant_id: String,
    pub model_id: String,
    pub draft_patch: Option<Map<String, Value>>,
    pub legacy_workspace: Option<Value>,
    pub initial_permission: Option<SessionPermission>,
}

pub(crate) fn prepare_session_birth(req: &NewChatDto) -> Result<PreparedSessionBirth, String> {
    let draft_patch = match req.draft_config.as_ref() {
        Some(raw) => Some(
            sanitize_session_config_patch(raw, true)
                .map_err(|msg| format!("{VALIDATION_ERROR_PREFIX}{msg}"))?,
        ),
        None => None,
    };
    let workspace_id = req
        .workspace_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .or_else(|| {
            draft_patch
                .as_ref()
                .and_then(|m| m.get("workspaceId"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
        })
        .or_else(|| {
            req.workspace
                .as_ref()
                .and_then(|v| v.get("workspaceId"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
        })
        .map(ToOwned::to_owned)
        .unwrap_or_default();

    Ok(PreparedSessionBirth {
        workspace_id,
        assistant_id: req.assistant_id.trim().to_string(),
        model_id: req.model_id.trim().to_string(),
        draft_patch,
        legacy_workspace: req.workspace.clone(),
        initial_permission: req.permission_mode,
    })
}

/// 在 SQLite 阻塞闭包内原子物化并落库新会话独立快照。
pub(crate) fn materialize_and_insert_session(
    db: &MioDb,
    prep: PreparedSessionBirth,
    now_ms: i64,
) -> Result<ChatSession, DbError> {
    if let Some(ref draft) = prep.draft_patch {
        if let Err(msg) = db.validate_config_preset_ref(draft)? {
            return Err(DbError::Rejected(format!("{VALIDATION_ERROR_PREFIX}{msg}")));
        }
    } else if let Some(ov) = prep.legacy_workspace.as_ref().and_then(Value::as_object) {
        if let Some(pid) = ov
            .get("presetId")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            if let Err(msg) = db.ensure_preset_exists(pid)? {
                return Err(DbError::Rejected(format!("{VALIDATION_ERROR_PREFIX}{msg}")));
            }
        }
    }

    let lookup_ws = if prep.workspace_id.is_empty() {
        "default"
    } else {
        prep.workspace_id.as_str()
    };
    let ws_cfg = db.get_workspace_config(lookup_ws)?;
    let mut snapshot = ws_cfg.effective;
    let mut explicit_draft_assistant: Option<String> = None;

    if let Some(base) = snapshot.as_object_mut() {
        if let Some(ref draft) = prep.draft_patch {
            for (k, v) in draft {
                if v.is_null() {
                    continue;
                }
                if k == "workspaceId" && v.as_str().is_some_and(|s| s.trim().is_empty()) {
                    continue;
                }
                if k == "defaultAssistantId" {
                    if let Some(s) = v.as_str() {
                        explicit_draft_assistant = Some(s.trim().to_string());
                    }
                }
                base.insert(k.clone(), v.clone());
            }
        } else if let Some(ov) = prep.legacy_workspace.as_ref().and_then(Value::as_object) {
            // 兼容旧调用方时仅吸收出厂默认本就为空串/空数组/false 的显式非空字段，
            // 彻底阻断 Kotlin encodeDefaults=true 附带的 11 个非空默认字段冲毁全局/工作区配置。
            for key in [
                "containerId",
                "workspaceBindingId",
                "workspaceCwd",
                "presetId",
                "knowledgeBaseId",
                "imageModelId",
                "advancedImageProfileId",
                "videoProfileId",
                "compressModelId",
            ] {
                if let Some(s) = ov
                    .get(key)
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    base.insert(key.to_string(), Value::String(s.to_string()));
                }
            }
            for key in ["localTools", "regexGroupIds", "enabledHooks"] {
                if let Some(arr) = ov.get(key).and_then(Value::as_array) {
                    let cleaned: Vec<Value> = arr
                        .iter()
                        .filter_map(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(|s| Value::String(s.to_string()))
                        .collect();
                    if !cleaned.is_empty() {
                        base.insert(key.to_string(), Value::Array(cleaned));
                    }
                }
            }
            if ov.get("workspaceContext").and_then(Value::as_bool) == Some(true) {
                base.insert("workspaceContext".to_string(), Value::Bool(true));
            }
        }
        base.insert(
            "workspaceId".to_string(),
            Value::String(prep.workspace_id.clone()),
        );
        if !prep.model_id.is_empty() {
            base.insert("chatModelId".to_string(), Value::String(prep.model_id.clone()));
        }
    }

    let effective_model = snapshot
        .get("chatModelId")
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
        .map(ToOwned::to_owned);

    let candidate_assistant = if !prep.assistant_id.is_empty() {
        prep.assistant_id
    } else if let Some(draft_aid) = explicit_draft_assistant {
        draft_aid
    } else {
        snapshot
            .get("defaultAssistantId")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
            .unwrap_or_default()
    };
    let effective_assistant = if !candidate_assistant.is_empty()
        && db.get_assistant(&candidate_assistant).ok().flatten().is_some()
    {
        candidate_assistant
    } else {
        String::new()
    };

    let session = ChatSession {
        id: Uuid::new_v4().to_string(),
        title: "新对话".to_string(),
        assistant_id: effective_assistant,
        model_id: effective_model,
        created_at: now_ms,
        updated_at: now_ms,
        pinned: false,
        parent_session_id: None,
        origin_message_id: None,
        config: Some(snapshot),
        session_type: SessionType::Main,
        depth: 0,
        dispatched_by_automation: false,
    };
    db.upsert_session(&session)?;
    if let Some(perm) = prep.initial_permission {
        db.set_session_permission(&session.id, perm, None)?;
    }
    Ok(session)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::effective_config::EffectiveSessionConfig;
    use mio_model::Assistant;
    use serde_json::json;

    #[test]
    fn copy_on_create_isolates_sessions_from_later_global_and_workspace_mutations() {
        let db = MioDb::open_in_memory().unwrap();
        db.put_global_config(&json!({
            "localTools": ["tool_search"],
            "presetId": "global-p",
            "sandboxMode": "off"
        }))
        .unwrap();
        db.put_workspace_config(
            "ws-1",
            &json!({
                "localTools": ["workspace", "skill"],
                "sandboxMode": "strict"
            }),
        )
        .unwrap()
        .unwrap();

        // 会话 S1 出生时带 4 个草稿工具与模型 m1，绝不污染全局或 WS1/WS2 默认
        let req1 = NewChatDto {
            assistant_id: String::new(),
            model_id: "m1".to_string(),
            workspace_id: Some("ws-1".to_string()),
            draft_config: Some(json!({
                "localTools": ["workspace", "skill", "browser", "tool_search"]
            })),
            workspace: None,
            permission_mode: None,
        };
        let s1 = materialize_and_insert_session(
            &db,
            prepare_session_birth(&req1).unwrap(),
            1000,
        )
        .unwrap();
        assert_eq!(
            s1.config.as_ref().unwrap()["localTools"],
            json!(["workspace", "skill", "browser", "tool_search"])
        );
        assert_eq!(s1.config.as_ref().unwrap()["sandboxMode"], json!("strict"));
        assert_eq!(s1.model_id.as_deref(), Some("m1"));

        // 事后大改全局和 WS1 默认，S1 独立副本纹丝不动（保护 KV 缓存）
        db.put_global_config(&json!({
            "localTools": ["memory"],
            "presetId": "new-global",
            "sandboxMode": "off"
        }))
        .unwrap();
        db.put_workspace_config(
            "ws-1",
            &json!({
                "localTools": [],
                "presetId": "new-ws1",
                "sandboxMode": "off"
            }),
        )
        .unwrap()
        .unwrap();
        let s1_eff = EffectiveSessionConfig::load_sync(&db, &s1.id).unwrap();
        assert_eq!(
            s1_eff.local_tools(),
            vec!["workspace", "skill", "browser", "tool_search"]
        );
        assert_eq!(s1_eff.str_field("presetId").as_deref(), Some("global-p"));
        assert_eq!(
            s1_eff.resolve_sandbox_mode(),
            mio_model::SandboxMode::Strict
        );

        // 切到新工作区 WS2 建会话：只拷模型 m1，零 WS1 工具泄露，且显式空数组草稿胜过全局
        let req2 = NewChatDto {
            assistant_id: String::new(),
            model_id: "m1".to_string(),
            workspace_id: Some("ws-2".to_string()),
            draft_config: Some(json!({ "localTools": [] })),
            workspace: None,
            permission_mode: None,
        };
        let s2 = materialize_and_insert_session(
            &db,
            prepare_session_birth(&req2).unwrap(),
            2000,
        )
        .unwrap();
        assert_eq!(s2.config.as_ref().unwrap()["workspaceId"], json!("ws-2"));
        assert_eq!(s2.config.as_ref().unwrap()["localTools"], json!([]));
        assert_eq!(s2.model_id.as_deref(), Some("m1"));
    }

    #[test]
    fn legacy_workspace_encode_defaults_cannot_clobber_global_settings_and_blank_assistant_never_ghost_mounts_a1() {
        let db = MioDb::open_in_memory().unwrap();
        // 即使库里存在 a1，显式空 assistant_id 也不得被强塞 a1
        db.upsert_assistant(&Assistant {
            id: "a1".to_string(),
            name: "默认助手".to_string(),
            avatar: String::new(),
            description: String::new(),
            personality: String::new(),
            scenario: String::new(),
            first_message: String::new(),
            mes_examples: String::new(),
            alternate_greetings: Vec::new(),
        })
        .unwrap();
        db.put_global_config(&json!({
            "sandboxMode": "strict",
            "regexEnabled": false,
            "autoCheckpoints": true,
            "compressTriggerPercent": 88
        }))
        .unwrap();

        // 模拟旧客户端带 encodeDefaults=true 发来整包默认 SessionConfig
        let req = NewChatDto {
            assistant_id: String::new(),
            model_id: "m1".to_string(),
            workspace_id: None,
            draft_config: None,
            workspace: Some(json!({
                "workspaceId": "ws-2",
                "sandboxMode": "off",
                "regexEnabled": true,
                "autoCheckpoints": false,
                "compressTriggerPercent": 75,
                "workspaceCwd": "/tmp/ws2"
            })),
            permission_mode: None,
        };
        let sess = materialize_and_insert_session(
            &db,
            prepare_session_birth(&req).unwrap(),
            3000,
        )
        .unwrap();
        let cfg = sess.config.as_ref().unwrap();
        assert_eq!(sess.assistant_id, "");
        assert_eq!(cfg["workspaceId"], json!("ws-2"));
        assert_eq!(cfg["workspaceCwd"], json!("/tmp/ws2"));
        assert_eq!(cfg["sandboxMode"], json!("strict"));
        assert_eq!(cfg["regexEnabled"], json!(false));
        assert_eq!(cfg["autoCheckpoints"], json!(true));
        assert_eq!(cfg["compressTriggerPercent"], json!(88));
    }

    #[test]
    fn omitted_workspace_id_still_inherits_default_workspace_overrides() {
        let db = MioDb::open_in_memory().unwrap();
        db.put_workspace_config("default", &json!({ "localTools": ["workspace"] }))
            .unwrap()
            .unwrap();
        let req = NewChatDto {
            model_id: "m1".to_string(),
            ..NewChatDto::default()
        };
        let sess =
            materialize_and_insert_session(&db, prepare_session_birth(&req).unwrap(), 4000)
                .unwrap();
        assert_eq!(
            sess.config.as_ref().unwrap()["localTools"],
            json!(["workspace"])
        );
    }

    #[test]
    fn dirty_draft_config_rejects_class_b_keys_and_zero_compress_ratio() {
        let bad_key_req = NewChatDto {
            draft_config: Some(json!({ "apiKey": "sk-hack" })),
            ..NewChatDto::default()
        };
        let err = prepare_session_birth(&bad_key_req).err().unwrap();
        assert!(strip_validation_error(&err).is_some());

        let bad_ratio_req = NewChatDto {
            draft_config: Some(json!({ "compressRatio": 0 })),
            ..NewChatDto::default()
        };
        let err2 = prepare_session_birth(&bad_ratio_req).err().unwrap();
        assert!(strip_validation_error(&err2).is_some());
    }

    #[test]
    fn initial_soft_permission_persists_atomically_without_polluting_defaults() {
        let db = MioDb::open_in_memory().unwrap();

        let plan_req = NewChatDto {
            model_id: "m1".to_string(),
            permission_mode: Some(SessionPermission::Plan),
            ..NewChatDto::default()
        };
        let s_plan =
            materialize_and_insert_session(&db, prepare_session_birth(&plan_req).unwrap(), 5000)
                .unwrap();
        assert_eq!(
            db.get_session_permission(&s_plan.id).unwrap(),
            SessionPermission::Plan
        );

        let full_req = NewChatDto {
            model_id: "m1".to_string(),
            permission_mode: Some(SessionPermission::Full),
            ..NewChatDto::default()
        };
        let s_full =
            materialize_and_insert_session(&db, prepare_session_birth(&full_req).unwrap(), 6000)
                .unwrap();
        assert_eq!(
            db.get_session_permission(&s_full.id).unwrap(),
            SessionPermission::Full
        );
        // 后续不传 permission_mode 的新会话仍默认 GUARDED，绝不受污染
        let default_req = NewChatDto {
            model_id: "m1".to_string(),
            ..NewChatDto::default()
        };
        let s_def =
            materialize_and_insert_session(&db, prepare_session_birth(&default_req).unwrap(), 7000)
                .unwrap();
        assert_eq!(
            db.get_session_permission(&s_def.id).unwrap(),
            SessionPermission::Guarded
        );
    }

    #[test]
    fn session_birth_rejects_nonexistent_preset_id_without_persisting_session() {
        let db = MioDb::open_in_memory().unwrap();
        let before = db.list_sessions(None, None).unwrap().len();

        // draftConfig 指定不存在的 presetId 必须被拒收并带 VALIDATION_ERROR_PREFIX
        let bad_draft = NewChatDto {
            draft_config: Some(json!({ "presetId": "nonexistent" })),
            ..NewChatDto::default()
        };
        let err = materialize_and_insert_session(
            &db,
            prepare_session_birth(&bad_draft).unwrap(),
            8000,
        )
        .unwrap_err();
        let err_str = err.to_string();
        assert!(
            strip_validation_error(&err_str).is_some(),
            "expected validation error prefix, got: {err_str}"
        );

        // legacy workspace 指定非空且不存在的 presetId 同样必须拒收
        let bad_legacy = NewChatDto {
            workspace: Some(json!({ "presetId": "nonexistent_legacy" })),
            ..NewChatDto::default()
        };
        let err_legacy = materialize_and_insert_session(
            &db,
            prepare_session_birth(&bad_legacy).unwrap(),
            8001,
        )
        .unwrap_err();
        assert!(
            strip_validation_error(&err_legacy.to_string()).is_some(),
            "expected validation error prefix, got: {err_legacy}"
        );
        assert_eq!(
            db.list_sessions(None, None).unwrap().len(),
            before,
            "rejected session birth must not persist any session"
        );

        // draftConfig 中 presetId=null 以及 legacy 空串仍正常继承默认预设
        let null_draft = NewChatDto {
            draft_config: Some(json!({ "presetId": null })),
            ..NewChatDto::default()
        };
        let s_null = materialize_and_insert_session(
            &db,
            prepare_session_birth(&null_draft).unwrap(),
            8002,
        )
        .unwrap();
        assert_eq!(
            s_null.config.as_ref().unwrap()["presetId"],
            json!(mio_model::BUILTIN_PRESET_ID)
        );

        let empty_legacy = NewChatDto {
            workspace: Some(json!({ "presetId": "" })),
            ..NewChatDto::default()
        };
        let s_legacy = materialize_and_insert_session(
            &db,
            prepare_session_birth(&empty_legacy).unwrap(),
            8003,
        )
        .unwrap();
        assert_eq!(
            s_legacy.config.as_ref().unwrap()["presetId"],
            json!(mio_model::BUILTIN_PRESET_ID)
        );
    }
}
