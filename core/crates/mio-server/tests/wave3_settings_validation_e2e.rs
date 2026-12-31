//! Wave 3 技能/知识库/记忆/工作环境/自动化 双端校验与安全边界 E2E 回归测试。

mod common;

use axum::http::StatusCode;
use common::FreshServer;
use serde_json::json;

#[tokio::test]
async fn wave3_knowledge_base_validation_rejects_bad_bounds_and_accepts_valid_boundaries() {
    let srv = FreshServer::open("wave3_kb_validate");

    // 反例 #12：负维度、0 维度、超上限维度、非法 topK、非法 threshold、空名称均必须 400 且拒绝落库
    let invalid_cases = [
        ("neg_dim", json!({ "id": "kb-bad", "name": "KB", "topK": 5, "threshold": 0.5, "dimensions": -10 })),
        ("zero_dim", json!({ "id": "kb-bad", "name": "KB", "topK": 5, "threshold": 0.5, "dimensions": 0 })),
        ("huge_dim", json!({ "id": "kb-bad", "name": "KB", "topK": 5, "threshold": 0.5, "dimensions": 65537 })),
        ("neg_topk", json!({ "id": "kb-bad", "name": "KB", "topK": -5, "threshold": 0.5, "dimensions": null })),
        ("zero_topk", json!({ "id": "kb-bad", "name": "KB", "topK": 0, "threshold": 0.5, "dimensions": null })),
        ("over_topk", json!({ "id": "kb-bad", "name": "KB", "topK": 51, "threshold": 0.5, "dimensions": null })),
        ("high_threshold", json!({ "id": "kb-bad", "name": "KB", "topK": 5, "threshold": 9.9, "dimensions": null })),
        ("neg_threshold", json!({ "id": "kb-bad", "name": "KB", "topK": 5, "threshold": -0.1, "dimensions": null })),
        ("empty_name", json!({ "id": "kb-bad", "name": "   ", "topK": 5, "threshold": 0.5, "dimensions": null })),
    ];
    for (label, payload) in invalid_cases {
        let (st, body) = srv.put("/api/v1/knowledge/bases/kb-bad", payload).await;
        assert_eq!(st, StatusCode::BAD_REQUEST, "case={label} must return 400, got {body}");
        assert!(
            !body["message"].as_str().unwrap_or("").is_empty(),
            "case={label} must return readable message"
        );
    }

    let (st, list_after_bad) = srv.get("/api/v1/knowledge/bases").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(list_after_bad.as_array().unwrap().len(), 0, "invalid bases must not persist");

    // 正例边界：空维度（模型默认）、dimensions=1/64/1536/65536、topK=1/50、threshold=0/1 均正常保存与回显
    let valid_cases = [
        ("kb-default", "默认维度库", 1, 0.0, json!(null)),
        ("kb-min-dim", "最小维库", 1, 0.0, json!(1)),
        ("kb-64", "低维库", 50, 1.0, json!(64)),
        ("kb-1536", "标准维库", 10, 0.75, json!(1536)),
        ("kb-max-dim", "最大维库", 50, 1.0, json!(65536)),
    ];
    for (id, name, top_k, threshold, dims) in valid_cases {
        let (st, saved) = srv
            .put(
                &format!("/api/v1/knowledge/bases/{id}"),
                json!({
                    "id": id,
                    "name": name,
                    "topK": top_k,
                    "threshold": threshold,
                    "dimensions": dims
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK, "valid kb {id} must save");
        assert_eq!(saved["name"], name);
        assert_eq!(saved["topK"], top_k);
        assert_eq!(saved["dimensions"], dims);

        let (st, got) = srv.get(&format!("/api/v1/knowledge/bases/{id}")).await;
        assert_eq!(st, StatusCode::OK);
        assert_eq!(got["topK"], top_k);
        assert_eq!(got["dimensions"], dims);
    }
}

#[tokio::test]
async fn wave3_memory_filename_validation_blocks_traversal_across_all_write_routes() {
    let srv = FreshServer::open("wave3_memory_validate");
    let scope = json!({ "type": "GLOBAL", "id": "" });

    // 反例 #17：路径穿越与非法名在 write / append 均返回 rejected 且不落库
    for bad_name in [
        "",
        "   ",
        ".",
        "..",
        "../evil.md",
        "a/b.md",
        "a\\b.md",
        ".hidden",
        "foo..bar.md",
        "C:evil.md",
    ] {
        let (st, wr) = srv
            .post(
                "/api/v1/memory/write",
                json!({
                    "scope": scope,
                    "category": "PROFILE",
                    "name": bad_name,
                    "content": "should reject"
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK);
        assert_eq!(wr["type"], "rejected", "write must reject {bad_name:?}, got {wr}");
        assert!(!wr["reason"].as_str().unwrap_or("").is_empty());

        let (st, ap) = srv
            .post(
                "/api/v1/memory/append",
                json!({
                    "scope": scope,
                    "category": "PROFILE",
                    "name": bad_name,
                    "line": "should reject"
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK);
        assert_eq!(ap["type"], "rejected", "append must reject {bad_name:?}, got {ap}");
    }

    let (st, files) = srv.get("/api/v1/memory/files?scopeType=GLOBAL&scopeId=").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(files.as_array().unwrap().len(), 0);

    // 正例：合法文件名（ASCII 与中文）正常写入，且 fields 拒绝重命名为 ../escape.md
    for good_name in ["coding-style.md", "用户偏好.md"] {
        let (st, wr) = srv
            .post(
                "/api/v1/memory/write",
                json!({
                    "scope": scope,
                    "category": "PROFILE",
                    "name": good_name,
                    "content": "喜欢大白话"
                }),
            )
            .await;
        assert_eq!(st, StatusCode::OK);
        assert_eq!(wr["type"], "success", "write must accept {good_name:?}, got {wr}");
    }

    let (st, bad_rename) = srv
        .post(
            "/api/v1/memory/fields",
            json!({
                "scope": scope,
                "category": "PROFILE",
                "name": "coding-style.md",
                "newName": "../escape.md",
                "description": "",
                "aliases": [],
                "body": "updated"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(bad_rename["type"], "rejected");
}

#[tokio::test]
async fn wave3_skills_container_and_automation_validation_contracts() {
    let srv = FreshServer::open_with_linux_container("wave3_skills_ctr_auto");

    // 1. Skills #1：反例非法名均返回 400 且不创建目录
    let long_bad = "a".repeat(65);
    for bad_skill in [
        "../evil-path",
        "Bad_Skill",
        "Bad Name",
        "bundled",
        "BUNDLED",
        "-leading",
        "trailing-",
        "double--dash",
        "",
        long_bad.as_str(),
    ] {
        let (st, body) = srv.post("/api/v1/skills", json!({ "name": bad_skill })).await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "skill name {bad_skill:?} must return 400, got {body}"
        );
        assert!(!body["message"].as_str().unwrap_or("").is_empty());
    }
    let (st, sk_list) = srv.get("/api/v1/skills").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(sk_list["summaries"].as_array().unwrap().len(), 0);

    // Skills 正例边界
    let max_good = "a".repeat(64);
    for good_skill in ["qa-wave3-skill", "a", max_good.as_str()] {
        let (st, res) = srv.post("/api/v1/skills", json!({ "name": good_skill })).await;
        assert_eq!(st, StatusCode::OK);
        assert_eq!(res["ok"], true);
    }

    // 2. Container #16：非法路径/条目名返 400，合法创建返 200 ok:true，同名重复返 200 ok:false
    let (st, we) = srv.post("/api/v1/containers", json!({ "name": "QA容器" })).await;
    assert_eq!(st, StatusCode::CREATED);
    let we_id = we["id"].as_str().unwrap().to_string();

    for (rel_dir, bad_name) in [
        ("", "../escape.py"),
        ("", "sub/a.py"),
        ("", "sub\\a.py"),
        ("", ".."),
        ("", "."),
        ("", "C:evil.py"),
        ("", "   "),
        ("../outside", "ok.py"),
    ] {
        let (st, body) = srv
            .post(
                &format!("/api/v1/containers/{we_id}/files/entry"),
                json!({ "relDir": rel_dir, "name": bad_name, "isDirectory": false }),
            )
            .await;
        assert_eq!(
            st,
            StatusCode::BAD_REQUEST,
            "container entry rel_dir={rel_dir:?} name={bad_name:?} must return 400, got {body}"
        );
        assert!(!body["message"].as_str().unwrap_or("").is_empty());
    }

    let (st, files_empty) = srv.get(&format!("/api/v1/containers/{we_id}/files?path=")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(files_empty.as_array().unwrap().len(), 0);

    let (st, created) = srv
        .post(
            &format!("/api/v1/containers/{we_id}/files/entry"),
            json!({ "relDir": "", "name": "hello.py", "isDirectory": false }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(created["ok"], true);

    let (st, dup) = srv
        .post(
            &format!("/api/v1/containers/{we_id}/files/entry"),
            json!({ "relDir": "", "name": "hello.py", "isDirectory": false }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(dup["ok"], false, "duplicate file must keep 200 ok:false contract");

    let (st, del_skill) = srv.delete("/api/v1/skills/qa-wave3-skill").await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del_skill["ok"], true);

    let (st, del_we) = srv.delete(&format!("/api/v1/containers/{we_id}")).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(del_we["ok"], true);
    let (st, _) = srv.get(&format!("/api/v1/containers/{we_id}/files?path=")).await;
    assert_eq!(st, StatusCode::NOT_FOUND);

    // 3. Automation #26：非法 Cron 返回 HTTP 400 与清晰中文文案，合法 5 段 Cron 创建成功
    let (st, bad_auto) = srv
        .put(
            "/api/v1/automations/auto-bad-cron",
            json!({
                "id": "auto-bad-cron",
                "title": "QA定时任务",
                "enabled": true,
                "triggers": [{ "type": "cron", "expression": "invalid-cron", "zone": "Asia/Shanghai" }],
                "prompt": "ping"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::BAD_REQUEST);
    let msg = bad_auto["message"].as_str().unwrap_or("");
    assert!(
        msg.contains("Cron 表达式必须是 5 段"),
        "expected clear Chinese cron error, got: {bad_auto}"
    );

    let (st, ok_auto) = srv
        .put(
            "/api/v1/automations/auto-good-cron",
            json!({
                "id": "auto-good-cron",
                "title": "QA定时任务",
                "enabled": true,
                "triggers": [{ "type": "cron", "expression": "*/15 * * * *", "zone": "Asia/Shanghai" }],
                "prompt": "ping"
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(ok_auto["id"], "auto-good-cron");
}
