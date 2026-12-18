//! 单轨 Agent 时间线与开场白锁死数据库回归测试（正反例成对）：
//! 1. 首条用户消息前：多版本开场白可自由切换（`versions.len() == 3`，`select_version` 返回 `Ok(true)`）；
//! 2. 发出首条用户消息：原子删除本会话全部 `is_selected = 0` 废稿，并锁死开场白（`versions` 收口为单元素）；
//! 3. 反例：发消息后调 `select_version`（含旧库遗留未选中兄弟行）必返回 `Ok(false)` 且 `get_timeline`/`get_window`/`list_message_versions` 全收口单元素；
//! 4. `edit_message` 原地更新（同 `id`、清旧统计/回执、不派生新版本）；
//! 5. `reset_from` 截断目标助手消息及全部下游轮次。

use mio_db::MioDb;
use mio_model::{
    ChatMessagePart, ChatSession, SessionType, TimelineWindowMode, TimelineWindowRequest,
};

fn test_session(id: &str) -> ChatSession {
    ChatSession {
        id: id.into(),
        assistant_id: "".into(),
        title: "SingleTrack".into(),
        model_id: None,
        created_at: 100,
        updated_at: 100,
        pinned: false,
        config: None,
        parent_session_id: None,
        origin_message_id: None,
        session_type: SessionType::Main,
        depth: 0,
        dispatched_by_automation: false,
    }
}

struct TempDir(std::path::PathBuf);
impl TempDir {
    fn new() -> Self {
        let p = std::env::temp_dir().join(format!("mio_single_track_{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&p).unwrap();
        Self(p)
    }
}
impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

#[test]
fn greeting_switches_before_first_user_message_then_locks_and_prunes_on_first_send() {
    let dir = TempDir::new();
    let db_path = dir.0.join("mio.db");
    let db = MioDb::open(&db_path).unwrap();
    db.upsert_session(&test_session("s1")).unwrap();

    // 正例：首条用户消息前，3 个开场白版本均暴露且可自由切换
    let g = db
        .seed_greeting(
            "s1",
            &["Hello A".into(), "Hello B".into(), "Hello C".into()],
            0,
            1_000,
        )
        .unwrap()
        .unwrap();
    assert!(!db.has_user_message("s1").unwrap());

    let tl0 = db.get_timeline("s1").unwrap();
    assert_eq!(tl0.messages.len(), 1);
    let g_versions = tl0.versions.get(&g.id).unwrap();
    assert_eq!(g_versions.len(), 3);
    let second_greeting = g_versions[1].clone();

    let win0 = db
        .get_window(
            "s1",
            &TimelineWindowRequest {
                anchor_id: None,
                mode: TimelineWindowMode::Around,
                fallback_id: None,
                last_id: None,
            },
        )
        .unwrap();
    assert_eq!(win0.timeline.versions.get(&g.id).unwrap().len(), 3);
    assert_eq!(db.list_message_versions(&g.id).unwrap().len(), 3);

    assert!(db.select_version(&second_greeting).unwrap());
    let tl1 = db.get_timeline("s1").unwrap();
    assert_eq!(tl1.messages[0].id, second_greeting);
    assert_eq!(tl1.versions.get(&second_greeting).unwrap().len(), 3);

    // 发出首条用户消息：立即锁死开场白，并物理清理 2 条未选中的开场白废稿
    db.append_user(
        "s1",
        "u1",
        &[ChatMessagePart::Text {
            content: "hi".into(),
        }],
        "user",
    )
    .unwrap();
    assert!(db.has_user_message("s1").unwrap());

    let raw = rusqlite::Connection::open(&db_path).unwrap();
    let row_count: i64 = raw
        .query_row("SELECT COUNT(*) FROM message WHERE session_id = 's1'", [], |r| {
            r.get(0)
        })
        .unwrap();
    assert_eq!(row_count, 2, "2 unselected greeting rows must be physically pruned");

    let tl2 = db.get_timeline("s1").unwrap();
    assert_eq!(tl2.messages.len(), 2);
    assert_eq!(
        tl2.versions.get(&second_greeting).unwrap(),
        &vec![second_greeting.clone()]
    );
    assert_eq!(tl2.versions.get("u1").unwrap(), &vec!["u1".to_string()]);
    assert_eq!(db.list_message_versions(&second_greeting).unwrap().len(), 1);

    // 反例：发消息后即使旧库残留未选中同槽兄弟行，切换必被拒且全读取面仍收口单元素
    raw.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at)
         VALUES ('legacy-unselected', 's1', 'Assistant', ?1, 10000, 9, 0, 'stale', 999)",
        rusqlite::params![tl2.messages[0].slot_id.as_deref().unwrap()],
    )
    .unwrap();

    assert!(
        !db.select_version("legacy-unselected").unwrap(),
        "select_version MUST return false once session has any user message"
    );
    let tl_legacy = db.get_timeline("s1").unwrap();
    assert_eq!(
        tl_legacy.versions.get(&second_greeting).unwrap(),
        &vec![second_greeting.clone()]
    );
    let win_legacy = db
        .get_window(
            "s1",
            &TimelineWindowRequest {
                anchor_id: None,
                mode: TimelineWindowMode::Around,
                fallback_id: None,
                last_id: None,
            },
        )
        .unwrap();
    assert_eq!(
        win_legacy.timeline.versions.get(&second_greeting).unwrap(),
        &vec![second_greeting.clone()]
    );
    assert_eq!(db.list_message_versions(&second_greeting).unwrap().len(), 1);
}

#[test]
fn edit_updates_in_place_and_reset_from_truncates_target_and_downstream() {
    let db = MioDb::open_in_memory().unwrap();
    db.upsert_session(&test_session("s2")).unwrap();

    db.append_user(
        "s2",
        "u1",
        &[ChatMessagePart::Text { content: "q1".into() }],
        "user",
    )
    .unwrap();
    db.save_assistant_reply(
        "s2",
        "a1",
        &[ChatMessagePart::Text { content: "r1".into() }],
        Some("m1"),
        100,
        Some(200),
        None,
        r#"{"usage":{"inputTokens":1,"outputTokens":2,"totalTokens":3}}"#,
    )
    .unwrap();
    db.append_user(
        "s2",
        "u2",
        &[ChatMessagePart::Text { content: "q2".into() }],
        "user",
    )
    .unwrap();
    db.save_assistant_reply(
        "s2",
        "a2",
        &[ChatMessagePart::Text { content: "r2".into() }],
        Some("m1"),
        300,
        Some(400),
        None,
        "",
    )
    .unwrap();

    // 原地编辑：不换 ID、不派生版本、清空旧统计
    let edited = db
        .edit_message(
            "a1",
            &[ChatMessagePart::Text {
                content: "r1-edited".into(),
            }],
        )
        .unwrap()
        .unwrap();
    assert_eq!(edited.id, "a1");
    assert!(edited.usage.is_none(), "in-place edit must clear stale stats_json");
    assert_eq!(db.list_message_versions("a1").unwrap().len(), 1);

    // reset_from("a1") 必须删除 a1、u2、a2，仅保留 u1
    db.reset_from("a1").unwrap();
    let tl = db.get_timeline("s2").unwrap();
    let ids: Vec<&str> = tl.messages.iter().map(|m| m.id.as_str()).collect();
    assert_eq!(ids, vec!["u1"]);
}

#[test]
fn role_source_and_receipt_placement_decode_case_insensitively_in_sqlite() {
    let dir = TempDir::new();
    let db_path = dir.0.join("mio.db");
    let db = MioDb::open(&db_path).unwrap();
    db.upsert_session(&test_session("s_case")).unwrap();

    let raw = rusqlite::Connection::open(&db_path).unwrap();
    raw.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, source, receipt_placement, created_at)
         VALUES
           ('u_upper', 's_case', 'USER', 'u_upper', 1000, 0, 1, 'upper prompt', ' USER ', NULL, 100),
           ('a_lower', 's_case', 'assistant', 'a_lower', 2000, 0, 1, 'lower reply', NULL, NULL, 200),
           ('ev_same', 's_case', 'user', 'ev_same', 3000, 0, 1, 'subagent note', '  SUBAGENT ', 'same_run', 300),
           ('bad_role', 's_case', 'BOGUS_ROLE', 'bad_role', 4000, 0, 1, 'unknown role fallback', '  ', 'INVALID', 400)",
        [],
    )
    .unwrap();

    assert!(db.has_user_message("s_case").unwrap());
    let tl = db.get_timeline("s_case").unwrap();
    assert_eq!(tl.messages.len(), 4);

    assert_eq!(tl.messages[0].id, "u_upper");
    assert_eq!(tl.messages[0].role, mio_model::ChatRole::User);
    assert_eq!(tl.messages[0].source, "user");

    assert_eq!(tl.messages[1].id, "a_lower");
    assert_eq!(tl.messages[1].role, mio_model::ChatRole::Assistant);
    assert_eq!(tl.messages[1].source, "user");

    assert_eq!(tl.messages[2].id, "ev_same");
    assert_eq!(tl.messages[2].role, mio_model::ChatRole::User);
    assert_eq!(tl.messages[2].source, "subagent");
    assert_eq!(
        tl.messages[2].receipt_placement,
        Some(mio_model::ReceiptPlacement::SameRun)
    );

    assert_eq!(tl.messages[3].id, "bad_role");
    assert_eq!(tl.messages[3].role, mio_model::ChatRole::Assistant);
    assert_eq!(tl.messages[3].source, "user");
    assert_eq!(tl.messages[3].receipt_placement, None);

    // 验证带前后空白的小写 ' user ' 同样锁死开场白单轨版本，且 append_user 写侧归一 source
    db.upsert_session(&test_session("s_ws")).unwrap();
    let g = db
        .seed_greeting("s_ws", &["g0".into(), "g1".into()], 0, 100)
        .unwrap()
        .unwrap();
    raw.execute(
        "INSERT INTO message (id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, source, created_at)
         VALUES ('u_ws', 's_ws', '  user  ', 'u_ws', 50000, 0, 1, 'ws prompt', '  USER ', 500)",
        [],
    )
    .unwrap();
    assert!(db.has_user_message("s_ws").unwrap(), "'  user  ' must satisfy has_user_message");
    let tl_ws = db.get_timeline("s_ws").unwrap();
    assert_eq!(
        tl_ws.versions.get(&g.id).unwrap().len(),
        1,
        "'  user  ' must lock greeting versions to single-track"
    );

    let written = db
        .append_user(
            "s_ws",
            "u_goal_norm",
            &[ChatMessagePart::Text { content: "next".into() }],
            "  GOAL  ",
        )
        .unwrap();
    assert_eq!(written.source, "goal");
    let tl_after_write = db.get_timeline("s_ws").unwrap();
    assert_eq!(tl_after_write.messages.last().unwrap().source, "goal");
}
