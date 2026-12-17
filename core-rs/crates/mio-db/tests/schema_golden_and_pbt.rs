//! 黄金快照 + 属性模糊测试（PBT）：
//! 1. 真实运行期 `MioDb::open` 的 19 张表 `PRAGMA table_info` 与 `docs/specs/sqlite_columns_golden.json` 逐列比对；
//! 2. 固定种子 500 轮对抗脏配置载荷（随机 `null`、Unicode、极端数字、缺省字段）验证 `get_global_config` / `get_session_config`
//!    永远不崩溃、永远不把非空字符串字段透出成 JSON `null`。

use mio_db::MioDb;
use mio_model::{Assistant, ChatSession, SessionType};
use rand::rngs::StdRng;
use rand::{Rng, SeedableRng};
use rusqlite::Connection;
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::path::PathBuf;

const NON_NULL_STRING_CONFIG_KEYS: &[&str] = &[
    "presetId",
    "compressModelId",
    "knowledgeBaseId",
    "workenvId",
    "workspaceId",
    "defaultAssistantId",
    "imageModelId",
    "advancedImageProfileId",
    "chatModelId",
    "workspaceBindingId",
    "workspaceCwd",
    "memoryExtractModelId",
    "memoryExtractPresetId",
    "videoProfileId",
    "sandboxMode",
    "sandboxNetwork",
];

fn resolve_repo_root(runtime_manifest_dir: Option<&str>, compile_time_manifest_dir: &str) -> PathBuf {
    // 优先取运行期 CARGO_MANIFEST_DIR：共享 CARGO_TARGET_DIR 跨 Git Worktree 复用编译缓存时，
    // 编译期 env!("CARGO_MANIFEST_DIR") 可能仍指向已销毁的旧 Worktree 路径。
    let manifest_dir = runtime_manifest_dir
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(compile_time_manifest_dir);
    // CARGO_MANIFEST_DIR = <repo>/core-rs/crates/mio-db
    PathBuf::from(manifest_dir)
        .parent()
        .and_then(|p| p.parent())
        .and_then(|p| p.parent())
        .expect("resolve repo root")
        .to_path_buf()
}

fn repo_root() -> PathBuf {
    let runtime = std::env::var("CARGO_MANIFEST_DIR").ok();
    resolve_repo_root(runtime.as_deref(), env!("CARGO_MANIFEST_DIR"))
}

#[test]
fn resolve_repo_root_prefers_runtime_manifest_over_stale_worktree_compile_path() {
    let live_manifest = env!("CARGO_MANIFEST_DIR");
    let stale_worktree_manifest = r"Z:\deleted-worktree\core-rs\crates\mio-db";
    let resolved = resolve_repo_root(Some(live_manifest), stale_worktree_manifest);
    assert!(
        resolved.join("docs/specs/sqlite_columns_golden.json").is_file(),
        "runtime CARGO_MANIFEST_DIR must override stale compile-time worktree path: {resolved:?}"
    );
    // 反例边界：运行期缺失或空串时回退编译期路径，不静默返回无效空路径
    let fallback = resolve_repo_root(Some("   "), live_manifest);
    assert_eq!(fallback, resolved);
    let fallback_none = resolve_repo_root(None, live_manifest);
    assert_eq!(fallback_none, resolved);
}

#[test]
fn live_mio_db_pragma_matches_golden_columns_json() {
    let dir = std::env::temp_dir().join(format!("mio_golden_db_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db_path = dir.join("mio.db");
    let _db = MioDb::open(&db_path).expect("open fresh MioDb");
    drop(_db);

    let golden_path = repo_root().join("docs/specs/sqlite_columns_golden.json");
    let golden_json: Value =
        serde_json::from_str(&std::fs::read_to_string(&golden_path).unwrap()).unwrap();
    let expected_tables = golden_json["databases"]["mio"].as_object().unwrap();

    let conn = Connection::open(&db_path).unwrap();
    let mut actual_tables: BTreeMap<String, BTreeMap<String, Value>> = BTreeMap::new();
    {
        let mut stmt = conn
            .prepare(
                "SELECT name FROM sqlite_master WHERE type='table' \
                 AND name NOT IN ('room_master_table', 'sqlite_sequence') \
                 AND name NOT LIKE '_mio_mig_%' ORDER BY name",
            )
            .unwrap();
        let names: Vec<String> = stmt
            .query_map([], |r| r.get::<_, String>(0))
            .unwrap()
            .map(Result::unwrap)
            .collect();
        for tname in names {
            let mut cols = BTreeMap::new();
            let mut p = conn
                .prepare(&format!("PRAGMA table_info(\"{tname}\")"))
                .unwrap();
            let rows = p
                .query_map([], |r| {
                    let name: String = r.get(1)?;
                    let ctype: String = r.get::<_, Option<String>>(2)?.unwrap_or_default();
                    let notnull: i32 = r.get(3)?;
                    let pk: i32 = r.get(5)?;
                    Ok((name, ctype.to_uppercase(), notnull != 0 || pk != 0, pk != 0))
                })
                .unwrap();
            for row in rows {
                let (name, ctype, not_null, pk) = row.unwrap();
                cols.insert(
                    name,
                    json!({ "type": ctype, "notNull": not_null, "pk": pk }),
                );
            }
            actual_tables.insert(tname, cols);
        }
    }

    assert_eq!(
        actual_tables.len(),
        expected_tables.len(),
        "mio.db 表数量与黄金快照不一致"
    );
    for (tname, exp_cols_val) in expected_tables {
        let exp_cols = exp_cols_val.as_object().unwrap();
        let act_cols = actual_tables
            .get(tname)
            .unwrap_or_else(|| panic!("mio.db 缺少黄金快照表 `{tname}`"));
        assert_eq!(
            act_cols.len(),
            exp_cols.len(),
            "表 `{tname}` 列数与黄金快照不一致"
        );
        for (col, exp_meta) in exp_cols {
            let act_meta = act_cols
                .get(col)
                .unwrap_or_else(|| panic!("表 `{tname}` 缺少黄金列 `{col}`"));
            assert_eq!(
                act_meta, exp_meta,
                "表 `{tname}.{col}` 元数据偏离黄金快照"
            );
        }
    }

    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn pbt_500_dirty_config_payloads_never_leak_null_or_fail_roundtrip() {
    let dir = std::env::temp_dir().join(format!("mio_pbt_cfg_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let db = MioDb::open(dir.join("mio.db")).unwrap();

    db.upsert_assistant(&Assistant {
        id: "a1".into(),
        name: "PBT Assistant".into(),
        avatar: String::new(),
        description: String::new(),
        personality: String::new(),
        scenario: String::new(),
        first_message: String::new(),
        mes_examples: String::new(),
        alternate_greetings: Vec::new(),
    })
    .unwrap();

    let session = ChatSession {
        id: "pbt-session-1".to_string(),
        title: "PBT".to_string(),
        assistant_id: "a1".to_string(),
        session_type: SessionType::Main,
        parent_session_id: None,
        origin_message_id: None,
        pinned: false,
        config: None,
        dispatched_by_automation: false,
        model_id: None,
        depth: 0,
        created_at: 1,
        updated_at: 1,
    };
    db.upsert_session(&session).unwrap();

    let mut rng = StdRng::seed_from_u64(0x2026_1215);
    let sample_strings = [
        "",
        "builtin_default",
        "中文/路径 🚀",
        "with\"quotes'and\\slash",
        "off",
        "strict",
        "inherit",
        "deny",
    ];

    for round in 0..500u32 {
        let mut obj = Map::new();
        for &key in NON_NULL_STRING_CONFIG_KEYS {
            match rng.random_range(0..4) {
                0 => {
                    obj.insert(key.to_string(), Value::Null);
                }
                1 => {
                    let s = sample_strings[rng.random_range(0..sample_strings.len())];
                    obj.insert(key.to_string(), Value::String(s.to_string()));
                }
                2 => {
                    // Omit key completely
                }
                _ => {
                    obj.insert(key.to_string(), Value::String(format!("v-{round}")));
                }
            }
        }
        obj.insert(
            "compressPrecompactPercent".to_string(),
            if rng.random_bool(0.2) {
                Value::Null
            } else {
                json!(rng.random_range(0..=95))
            },
        );
        obj.insert(
            "autoCheckpoints".to_string(),
            if rng.random_bool(0.2) {
                Value::Null
            } else {
                json!(rng.random_bool(0.5))
            },
        );

        let payload = Value::Object(obj);
        db.put_global_config(&payload)
            .unwrap_or_else(|e| panic!("round {round} put_global_config failed: {e}"));
        let global_out = db
            .get_global_config()
            .unwrap_or_else(|e| panic!("round {round} get_global_config failed: {e}"));
        for &key in NON_NULL_STRING_CONFIG_KEYS {
            assert!(
                global_out.get(key).is_some_and(Value::is_string),
                "round {round} global config `{key}` leaked non-string/null: {:?}",
                global_out.get(key)
            );
        }

        db.put_session_config(&session.id, &payload)
            .unwrap_or_else(|e| panic!("round {round} put_session_config failed: {e}"));
        let sess_out = db
            .get_session_config(&session.id)
            .unwrap()
            .expect("session config must exist");
        for (k, v) in sess_out.as_object().unwrap() {
            assert!(
                !v.is_null(),
                "round {round} session config `{k}` leaked JSON null"
            );
        }
    }

    let _ = std::fs::remove_dir_all(&dir);
}
