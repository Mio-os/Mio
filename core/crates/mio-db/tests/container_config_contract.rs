//! T11 契约测试（先红后绿）：`SessionConfig.containerId` 读写、重置保留 `containerId`、默认键无旧字段。

use mio_db::MioDb;
use mio_model::{ChatSession, SessionType};
use serde_json::json;

#[test]
fn t11_global_config_uses_container_id_and_has_exact_27_keys() {
    let db = MioDb::open_in_memory().unwrap();
    let global = db.get_global_config().unwrap();
    let obj = global.as_object().expect("global config must be JSON object");

    assert_eq!(obj.len(), 27, "SessionConfig must have exactly 27 keys");
    assert_eq!(
        obj.get("containerId").and_then(|v| v.as_str()),
        Some(""),
        "global config default must contain containerId=\"\""
    );
    let legacy_key = format!("work{}Id", "env");
    assert!(
        !obj.contains_key(&legacy_key),
        "legacy key must not exist in default global config"
    );
}

#[test]
fn t11_session_config_container_id_roundtrip_and_reset_preserves_container_id() {
    let db = MioDb::open_in_memory().unwrap();
    db.put_workspace_config(
        "ws-t11",
        &json!({
            "localTools": ["workspace"],
            "presetId": "ws-t11-preset"
        }),
    )
    .unwrap()
    .expect("valid workspace config");

    db.upsert_session(&ChatSession {
        id: "s-t11".to_string(),
        title: "T11".to_string(),
        assistant_id: String::new(),
        model_id: None,
        created_at: 1,
        updated_at: 1,
        pinned: false,
        parent_session_id: None,
        origin_message_id: None,
        config: Some(json!({
            "workspaceId": "ws-t11",
            "containerId": "ctr-alpha-1",
            "presetId": "temp-preset"
        })),
        session_type: SessionType::Main,
        depth: 0,
        dispatched_by_automation: false,
    })
    .unwrap();

    // 更新 containerId
    let updated = db
        .put_session_config_materialized("s-t11", &json!({ "containerId": "ctr-beta-2" }))
        .unwrap()
        .expect("put_session_config_materialized must accept containerId");
    assert_eq!(updated["containerId"], json!("ctr-beta-2"));
    assert_eq!(updated["workspaceId"], json!("ws-t11"));

    // 重置会话配置必须保留 containerId 与 workspaceId，同时回到工作区默认 presetId
    assert!(db.reset_session_config("s-t11").unwrap());
    let after = db.get_session_config("s-t11").unwrap().unwrap();
    assert_eq!(after["containerId"], json!("ctr-beta-2"));
    assert_eq!(after["workspaceId"], json!("ws-t11"));
    assert_eq!(after["presetId"], json!("ws-t11-preset"));
    let legacy_key = format!("work{}Id", "env");
    assert!(
        after.get(&legacy_key).is_none(),
        "reset config must not contain legacy key"
    );
}
