//! 三层配置（全局默认 → 工作区默认 → 物化会话独立副本）SQLite 读写原语。
//!
//! 复用既有 `agent_config` 表（`PRIMARY KEY(scope, owner_id)`），零 Schema 迁移：
//! - `scope = 'GLOBAL', owner_id = ''`：全局默认；
//! - `scope = 'WORKSPACE', owner_id = <workspaceId>`：工作区默认稀疏覆写（缺键继承全局）；
//! - `scope = 'SESSION', owner_id = <sessionId>`：创建即独立物化副本（Copy-on-Create，全量 27 Class A 字段）。

use crate::entities::now_ms;
use crate::sessions_db::{get_agent_config, get_global_config, put_agent_config};
use crate::DbError;
use mio_model::{
    sanitize_session_config_patch, sanitize_session_config_update, WorkspaceConfigDto,
};
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{Map, Value};

const SCOPE_WORKSPACE: &str = "WORKSPACE";
const SCOPE_SESSION: &str = "SESSION";
const DEFAULT_WORKSPACE_ID: &str = "default";

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SessionConfigOpError {
    NotFound,
    Invalid(String),
}

/// 读取指定工作区的显式覆写稀疏对象（无记录返回空 `{}`）。
pub fn get_workspace_config_overrides(
    conn: &Connection,
    workspace_id: &str,
) -> Result<Value, DbError> {
    let ws = workspace_id.trim();
    if ws.is_empty() {
        return Ok(Value::Object(Map::new()));
    }
    let raw = get_agent_config(conn, SCOPE_WORKSPACE, ws)?;
    let mut cleaned = Map::new();
    if let Some(obj) = raw.as_ref().and_then(Value::as_object) {
        for (k, v) in obj {
            if !v.is_null() && k != "workspaceId" {
                cleaned.insert(k.clone(), v.clone());
            }
        }
    }
    Ok(Value::Object(cleaned))
}

/// 解析指定工作区的生效默认配置视图：`effective = GlobalDefaults ⊕ Workspace[ws].overrides`（并锁定 `workspaceId`）。
pub fn get_effective_workspace_config(
    conn: &Connection,
    workspace_id: &str,
) -> Result<WorkspaceConfigDto, DbError> {
    let ws = workspace_id.trim();
    let mut effective = get_global_config(conn)?;
    let overrides = get_workspace_config_overrides(conn, ws)?;
    if let (Some(dst), Some(ov)) = (effective.as_object_mut(), overrides.as_object()) {
        for (k, v) in ov {
            if !v.is_null() {
                dst.insert(k.clone(), v.clone());
            }
        }
        if !ws.is_empty() {
            dst.insert("workspaceId".to_string(), Value::String(ws.to_string()));
        }
    }
    Ok(WorkspaceConfigDto {
        effective,
        overrides,
    })
}

/// 更新指定工作区的默认覆写（严格 Class A 白名单与 4 态脏输入校验；`null` 键表示清除本工作区覆写、回归继承全局）。
pub fn put_workspace_config(
    conn: &Connection,
    workspace_id: &str,
    patch: &Value,
) -> Result<Result<WorkspaceConfigDto, String>, DbError> {
    let ws = workspace_id.trim();
    if ws.is_empty() {
        return Ok(Err("workspaceId 不能为空".to_string()));
    }
    let sanitized = match sanitize_session_config_patch(patch, false) {
        Ok(m) => m,
        Err(msg) => return Ok(Err(msg)),
    };
    let mut current = match get_workspace_config_overrides(conn, ws)? {
        Value::Object(m) => m,
        _ => Map::new(),
    };
    for (k, v) in sanitized {
        if v.is_null() {
            current.remove(&k);
        } else {
            current.insert(k, v);
        }
    }
    if current.is_empty() {
        delete_workspace_config(conn, ws)?;
    } else {
        put_agent_config(conn, SCOPE_WORKSPACE, ws, &Value::Object(current))?;
    }
    Ok(Ok(get_effective_workspace_config(conn, ws)?))
}

/// 重置指定工作区默认配置为纯继承全局（清空其 `WORKSPACE` 行）。
pub fn reset_workspace_config(
    conn: &Connection,
    workspace_id: &str,
) -> Result<WorkspaceConfigDto, DbError> {
    let ws = workspace_id.trim();
    if !ws.is_empty() {
        delete_workspace_config(conn, ws)?;
    }
    get_effective_workspace_config(conn, ws)
}

/// 删除工作区时清理对应的 `WORKSPACE` 默认配置行。
pub fn delete_workspace_config(conn: &Connection, workspace_id: &str) -> Result<(), DbError> {
    let ws = workspace_id.trim();
    if ws.is_empty() {
        return Ok(());
    }
    conn.execute(
        "DELETE FROM agent_config WHERE scope = ?1 AND owner_id = ?2",
        params![SCOPE_WORKSPACE, ws],
    )?;
    Ok(())
}

/// 以完整扁平物化快照语义写入已建会话配置：
/// 校验会话存在，合并旧快照（兼容历史稀疏行先补平所属工作区有效默认）+ 新补丁，
/// 锁定原 `workspaceId` 并同步 `session.workspace_cwd / workspace_binding_id` 列，消除双核列漂移。
pub fn put_session_config_materialized(
    conn: &Connection,
    session_id: &str,
    patch: &Value,
) -> Result<Result<Value, SessionConfigOpError>, DbError> {
    let sanitized = match sanitize_session_config_update(patch) {
        Ok(m) => m,
        Err(msg) => return Ok(Err(SessionConfigOpError::Invalid(msg))),
    };
    let Some((col_cwd, col_bid)): Option<(String, String)> = conn
        .query_row(
            "SELECT COALESCE(workspace_cwd, ''), COALESCE(workspace_binding_id, '') FROM session WHERE id = ?1",
            params![session_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?
    else {
        return Ok(Err(SessionConfigOpError::NotFound));
    };
    let existing = get_agent_config(conn, SCOPE_SESSION, session_id)?;
    let existing_ws_explicit_empty = existing
        .as_ref()
        .and_then(|c| c.get("workspaceId"))
        .and_then(Value::as_str)
        .is_some_and(|s| s.trim().is_empty());
    let existing_ws = existing
        .as_ref()
        .and_then(|c| c.get("workspaceId"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let patch_ws = sanitized
        .get("workspaceId")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let stored_ws = patch_ws.clone().or(existing_ws).unwrap_or_else(|| {
        if existing_ws_explicit_empty {
            String::new()
        } else {
            DEFAULT_WORKSPACE_ID.to_string()
        }
    });
    let lookup_ws = if stored_ws.is_empty() {
        DEFAULT_WORKSPACE_ID.to_string()
    } else {
        stored_ws.clone()
    };

    let mut materialized = get_effective_workspace_config(conn, &lookup_ws)?.effective;
    if let Some(dst) = materialized.as_object_mut() {
        if let Some(prev) = existing.as_ref().and_then(Value::as_object) {
            for (k, v) in prev {
                if !v.is_null() {
                    dst.insert(k.clone(), v.clone());
                }
            }
        }
        // 兼容历史行：仅当旧快照尚未落位 workspaceCwd/workspaceBindingId 时从 session 列兜底补入
        if dst
            .get("workspaceCwd")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("")
            .is_empty()
            && !col_cwd.trim().is_empty()
            && col_cwd.trim() != "/workspace"
        {
            dst.insert("workspaceCwd".to_string(), Value::String(col_cwd.trim().to_string()));
        }
        if dst
            .get("workspaceBindingId")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("")
            .is_empty()
            && !col_bid.trim().is_empty()
        {
            dst.insert(
                "workspaceBindingId".to_string(),
                Value::String(col_bid.trim().to_string()),
            );
        }
        for (k, v) in sanitized {
            if !v.is_null() {
                if k == "workspaceId" && v.as_str().is_some_and(|s| s.trim().is_empty()) {
                    continue;
                }
                dst.insert(k, v);
            }
        }
        dst.insert("workspaceId".to_string(), Value::String(stored_ws));
    }
    let next_cwd = materialized
        .get("workspaceCwd")
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("");
    let next_bid = materialized
        .get("workspaceBindingId")
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("");
    let tx = conn.unchecked_transaction()?;
    put_agent_config(&tx, SCOPE_SESSION, session_id, &materialized)?;
    tx.execute(
        "UPDATE session SET workspace_cwd = ?1, workspace_binding_id = ?2, updated_at = ?3 WHERE id = ?4",
        params![next_cwd, next_bid, now_ms(), session_id],
    )?;
    tx.commit()?;
    Ok(Ok(materialized))
}

/// 重置已建会话配置：校验会话存在，保留原 `workspaceId`/`workspaceCwd`/`workspaceBindingId`，
/// 重新物化拷贝当前所属工作区有效默认快照并同步 `session` 表列。
pub fn reset_session_config_to_workspace(
    conn: &Connection,
    session_id: &str,
) -> Result<Option<Value>, DbError> {
    let Some((col_cwd, col_bid)): Option<(String, String)> = conn
        .query_row(
            "SELECT COALESCE(workspace_cwd, ''), COALESCE(workspace_binding_id, '') FROM session WHERE id = ?1",
            params![session_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?
    else {
        return Ok(None);
    };
    let existing = get_agent_config(conn, SCOPE_SESSION, session_id)?;
    let existing_ws_explicit_empty = existing
        .as_ref()
        .and_then(|c| c.get("workspaceId"))
        .and_then(Value::as_str)
        .is_some_and(|s| s.trim().is_empty());
    let stored_ws = existing
        .as_ref()
        .and_then(|c| c.get("workspaceId"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| {
            if existing_ws_explicit_empty {
                String::new()
            } else {
                DEFAULT_WORKSPACE_ID.to_string()
            }
        });
    let lookup_ws = if stored_ws.is_empty() {
        DEFAULT_WORKSPACE_ID.to_string()
    } else {
        stored_ws.clone()
    };
    let preserved_container = existing
        .as_ref()
        .and_then(|c| c.get("containerId"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let preserved_cwd = existing
        .as_ref()
        .and_then(|c| c.get("workspaceCwd"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .or_else(|| {
            let trimmed = col_cwd.trim();
            (!trimmed.is_empty() && trimmed != "/workspace").then(|| trimmed.to_string())
        })
        .unwrap_or_default();
    let preserved_bid = existing
        .as_ref()
        .and_then(|c| c.get("workspaceBindingId"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .or_else(|| (!col_bid.trim().is_empty()).then(|| col_bid.trim().to_string()))
        .unwrap_or_default();

    let mut effective = get_effective_workspace_config(conn, &lookup_ws)?.effective;
    if let Some(obj) = effective.as_object_mut() {
        obj.insert("workspaceId".to_string(), Value::String(stored_ws));
        if let Some(cid) = preserved_container {
            obj.insert("containerId".to_string(), Value::String(cid));
        }
        obj.insert("workspaceCwd".to_string(), Value::String(preserved_cwd.clone()));
        obj.insert(
            "workspaceBindingId".to_string(),
            Value::String(preserved_bid.clone()),
        );
    }
    let tx = conn.unchecked_transaction()?;
    put_agent_config(&tx, SCOPE_SESSION, session_id, &effective)?;
    tx.execute(
        "UPDATE session SET workspace_cwd = ?1, workspace_binding_id = ?2, updated_at = ?3 WHERE id = ?4",
        params![preserved_cwd, preserved_bid, now_ms(), session_id],
    )?;
    tx.commit()?;
    Ok(Some(effective))
}

#[cfg(test)]
mod tests {
    use crate::MioDb;
    use serde_json::json;

    #[test]
    fn workspace_defaults_isolate_workspaces_and_never_mutate_global_or_existing_sessions() {
        let db = MioDb::open_in_memory().unwrap();
        db.put_global_config(&json!({
            "localTools": ["search"],
            "presetId": "global-p",
            "sandboxMode": "off"
        }))
        .unwrap();

        // WS1 自定义工作区默认（含显式空数组覆盖全局工具）
        let ws1 = db
            .put_workspace_config(
                "ws-1",
                &json!({
                    "localTools": ["workspace", "skill"],
                    "sandboxMode": "strict"
                }),
            )
            .unwrap()
            .expect("valid ws-1 config");
        assert_eq!(ws1.effective["localTools"], json!(["workspace", "skill"]));
        assert_eq!(ws1.effective["sandboxMode"], json!("strict"));
        assert_eq!(ws1.effective["presetId"], json!("global-p"));
        assert_eq!(ws1.effective["workspaceId"], json!("ws-1"));

        // WS2 显式清空工具（[] 必须胜过全局 ["search"]），且与 WS1 完全隔离
        let ws2 = db
            .put_workspace_config("ws-2", &json!({ "localTools": [] }))
            .unwrap()
            .expect("valid ws-2 config");
        assert_eq!(ws2.effective["localTools"], json!([]));
        assert_eq!(ws2.effective["sandboxMode"], json!("off"));
        assert_eq!(ws2.effective["workspaceId"], json!("ws-2"));

        // GLOBAL 纹丝不动
        let global_after = db.get_global_config().unwrap();
        assert_eq!(global_after["localTools"], json!(["search"]));
        assert_eq!(global_after["sandboxMode"], json!("off"));

        // null 清除工作区覆写，回归继承全局
        let ws1_cleared = db
            .put_workspace_config("ws-1", &json!({ "sandboxMode": null }))
            .unwrap()
            .expect("clear sandbox override");
        assert_eq!(ws1_cleared.effective["sandboxMode"], json!("off"));
        assert!(ws1_cleared.overrides.get("sandboxMode").is_none());

        // 反例：工作区默认拒收 Class B 键与 0 compressRatio
        assert!(db
            .put_workspace_config("ws-1", &json!({ "apiKey": "secret" }))
            .unwrap()
            .is_err());
        assert!(db
            .put_workspace_config("ws-1", &json!({ "compressRatio": 0 }))
            .unwrap()
            .is_err());
    }

    #[test]
    fn reset_session_config_preserves_workspace_id_cwd_and_rejects_missing_session() {
        let db = MioDb::open_in_memory().unwrap();
        assert_eq!(
            db.put_session_config_materialized("missing-s", &json!({ "presetId": "x" }))
                .unwrap(),
            Err(super::SessionConfigOpError::NotFound)
        );
        assert!(!db.reset_session_config("missing-s").unwrap());

        db.put_workspace_config(
            "ws-2",
            &json!({
                "localTools": ["workspace"],
                "presetId": "ws2-preset"
            }),
        )
        .unwrap()
        .unwrap();
        db.upsert_session(&mio_model::ChatSession {
            id: "s-ws2".to_string(),
            title: "WS2".to_string(),
            assistant_id: String::new(),
            model_id: None,
            created_at: 1,
            updated_at: 1,
            pinned: false,
            parent_session_id: None,
            origin_message_id: None,
            config: Some(json!({
                "workspaceId": "ws-2",
                "workspaceCwd": "/work/ws2",
                "workspaceBindingId": "bind-1",
                "localTools": ["workspace", "skill", "browser", "search"],
                "presetId": "custom-temp"
            })),
            session_type: mio_model::SessionType::Main,
            depth: 0,
            dispatched_by_automation: false,
        })
        .unwrap();

        assert!(db.reset_session_config("s-ws2").unwrap());
        let after = db.get_session_config("s-ws2").unwrap().unwrap();
        assert_eq!(after["workspaceId"], json!("ws-2"));
        assert_eq!(after["workspaceCwd"], json!("/work/ws2"));
        assert_eq!(after["workspaceBindingId"], json!("bind-1"));
        assert_eq!(after["localTools"], json!(["workspace"]));
        assert_eq!(after["presetId"], json!("ws2-preset"));

        // 显式清空 workspaceCwd 后，重读 get_session 不得被旧 session 列复活
        db.put_session_config_materialized("s-ws2", &json!({ "workspaceCwd": "" }))
            .unwrap()
            .unwrap();
        let reloaded = db.get_session("s-ws2").unwrap().unwrap();
        assert_eq!(reloaded.config.unwrap()["workspaceCwd"], json!(""));
    }
}
