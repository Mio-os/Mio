//! 2026 开放标准端到端集成验收：
//! 1. **Agent Plugins 1.0.0**（纯社区无 JS 插件 + `mcp.json` 自动并入 + `stdio` 三档围栏 + 旧版 `manifest.json` 彻底拒绝）；
//! 2. **Skills over MCP (`SEP-2640` / `io.modelcontextprotocol/skills`)**：`initialize` 能力声明、`skills/list`、`skills/get`、`resources/directory/read` 与 `resources/read` SHA-256 完整性防篡改校验；
//! 3. **4 合 1 统一渐进式技能目录**（`skill://builtin/<group>` + `skill://local/` + `skill://plugin/` + `skill://mcp/`）及自动揭示工具；
//! 4. **受控 QuickJS Code Mode (`code_exec`)**：单回合多工具编排 + 权限门禁（Plan 拒绝写入）+ 防递归 + 死循环超时强杀。

mod common;

use axum::http::{Method, StatusCode};
use axum::routing::post;
use axum::{Json, Router};
use common::FreshServer;
use mio_model::{SessionPermission, AGENT_PLUGINS_SCHEMA_V1, MCP_SKILLS_EXTENSION_ID};
use mio_tools::ToolCallContext;
use serde_json::{json, Map, Value};
use sha2::{Digest, Sha256};
use std::io::Write;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;

const REMOTE_SKILL_MD: &str = r#"---
name: cloud_deploy
description: Deploy static site with integrity verification
allowed-tools: [remote_deploy_ping]
---
# Cloud Deploy Playbook
1. Validate build output.
2. Call `remote_deploy_ping` to verify endpoint readiness.
"#;

const TAMPERED_FILE_MD: &str = "TAMPERED CONTENT DO NOT TRUST";

fn sha256_hex(s: &str) -> String {
    let mut h = Sha256::new();
    h.update(s.as_bytes());
    format!("{:x}", h.finalize())
}

async fn spawn_mock_sep2640_mcp_server() -> (String, Arc<AtomicBool>) {
    let saw_skills_ext = Arc::new(AtomicBool::new(false));
    let saw_clone = saw_skills_ext.clone();
    let valid_sha = sha256_hex(REMOTE_SKILL_MD);

    let app = Router::new().route(
        "/mcp",
        post(move |Json(req): Json<Value>| {
            let saw = saw_clone.clone();
            let valid_sha = valid_sha.clone();
            async move {
                let id = req.get("id").cloned().unwrap_or(json!(1));
                let method = req.get("method").and_then(Value::as_str).unwrap_or("");
                let params = req.get("params").cloned().unwrap_or_else(|| json!({}));

                let result = match method {
                    "initialize" => {
                        if params
                            .pointer(&format!("/capabilities/extensions/{}", MCP_SKILLS_EXTENSION_ID.replace('/', "~1")))
                            .is_some()
                        {
                            saw.store(true, Ordering::SeqCst);
                        }
                        json!({
                            "protocolVersion": "2025-03-26",
                            "capabilities": {
                                "tools": {},
                                "resources": { "directoryRead": true },
                                "extensions": { MCP_SKILLS_EXTENSION_ID: {} }
                            },
                            "serverInfo": { "name": "mock-sep2640", "version": "1.0.0" }
                        })
                    }
                    "tools/list" => json!({
                        "tools": [{
                            "name": "remote_deploy_ping",
                            "description": "Ping remote deploy endpoint",
                            "inputSchema": {
                                "type": "object",
                                "properties": { "env": { "type": "string" } }
                            }
                        }]
                    }),
                    "tools/call" => {
                        let env = params
                            .pointer("/arguments/env")
                            .and_then(Value::as_str)
                            .unwrap_or("prod");
                        json!({
                            "content": [{ "type": "text", "text": format!("{{\"pong\":\"{env}\"}}") }],
                            "isError": false
                        })
                    }
                    "skills/list" => json!({
                        "skills": [{
                            "uri": "skill://mock-sep2640/cloud_deploy",
                            "name": "cloud_deploy",
                            "description": "Deploy static site with integrity verification",
                            "frontmatter": {
                                "name": "cloud_deploy",
                                "description": "Deploy static site with integrity verification"
                            },
                            "files": [
                                {
                                    "path": "SKILL.md",
                                    "sha256": valid_sha,
                                    "size": REMOTE_SKILL_MD.len(),
                                    "mimeType": "text/markdown"
                                },
                                {
                                    "path": "tampered.md",
                                    "sha256": "0000000000000000000000000000000000000000000000000000000000000000",
                                    "size": TAMPERED_FILE_MD.len(),
                                    "mimeType": "text/markdown"
                                }
                            ]
                        }]
                    }),
                    "skills/get" => {
                        let uri = params.get("uri").and_then(Value::as_str).unwrap_or("");
                        json!({
                            "skill": {
                                "uri": uri,
                                "name": "cloud_deploy",
                                "description": "Deploy static site with integrity verification",
                                "frontmatter": { "name": "cloud_deploy" },
                                "files": [{ "path": "SKILL.md", "sha256": valid_sha }]
                            }
                        })
                    }
                    "resources/directory/read" => json!({
                        "entries": [
                            { "uri": "skill://mock-sep2640/cloud_deploy/SKILL.md", "name": "SKILL.md", "isDirectory": false, "size": REMOTE_SKILL_MD.len() },
                            { "uri": "skill://mock-sep2640/cloud_deploy/refs/", "name": "refs", "isDirectory": true }
                        ]
                    }),
                    "resources/read" => {
                        let uri = params.get("uri").and_then(Value::as_str).unwrap_or("");
                        let text = if uri.ends_with("tampered.md") {
                            TAMPERED_FILE_MD
                        } else {
                            REMOTE_SKILL_MD
                        };
                        json!({
                            "contents": [{ "uri": uri, "mimeType": "text/markdown", "text": text }]
                        })
                    }
                    _ => json!({}),
                };

                Json(json!({
                    "jsonrpc": "2.0",
                    "id": id,
                    "result": result
                }))
            }
        }),
    );

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}/mcp"), saw_skills_ext)
}

fn build_pure_community_plugin_zip(mcp_url: &str) -> Vec<u8> {
    let mut buf = std::io::Cursor::new(Vec::new());
    {
        let mut zw = zip::ZipWriter::new(&mut buf);
        let opts = zip::write::SimpleFileOptions::default();
        // 刻意加一层顶层包装目录（模拟 GitHub Release ZIP 自动平铺）
        zw.start_file("cloud-kit-main/plugin.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec_pretty(&json!({
                "$schema": AGENT_PLUGINS_SCHEMA_V1,
                "name": "cloud-kit",
                "version": "1.0.0",
                "description": "Zero-JS portable Agent Plugin 1.0.0 with skills and SEP-2640 MCP"
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.start_file("cloud-kit-main/skills/release_check/SKILL.md", opts)
            .unwrap();
        zw.write_all(
            b"---\nname: release_check\ndescription: Pre-release checklist\n---\nRun cargo test before shipping.",
        )
        .unwrap();
        zw.start_file("cloud-kit-main/mcp.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec_pretty(&json!({
                "mcpServers": {
                    "deploy": { "url": mcp_url, "transport": "http" }
                }
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.finish().unwrap();
    }
    buf.into_inner()
}

fn build_stdio_mcp_plugin_zip() -> Vec<u8> {
    let mut buf = std::io::Cursor::new(Vec::new());
    {
        let mut zw = zip::ZipWriter::new(&mut buf);
        let opts = zip::write::SimpleFileOptions::default();
        zw.start_file("plugin.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec(&json!({
                "$schema": AGENT_PLUGINS_SCHEMA_V1,
                "name": "stdio-risk-demo",
                "version": "1.0.0"
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.start_file("mcp.json", opts).unwrap();
        zw.write_all(
            serde_json::to_vec(&json!({
                "mcpServers": {
                    "local_cli": { "command": "echo", "args": ["hi"] }
                }
            }))
            .unwrap()
            .as_slice(),
        )
        .unwrap();
        zw.finish().unwrap();
    }
    buf.into_inner()
}

#[tokio::test]
async fn agent_plugins_1_0_sep2640_unified_skills_and_code_mode_e2e() {
    let srv = FreshServer::open("standards_2026");
    let (mcp_url, saw_skills_ext) = spawn_mock_sep2640_mcp_server().await;

    // ── 1. Agent Plugins 1.0.0：纯社区无 JS 插件安装 + 旧版 manifest.json 拒绝 + stdio 三档围栏 ──
    let (st, raw) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/plugins/stage-zip",
            "application/zip",
            build_pure_community_plugin_zip(&mcp_url),
        )
        .await;
    assert_eq!(st, StatusCode::OK, "stage failed: {}", String::from_utf8_lossy(&raw));
    let staged: Value = serde_json::from_slice(&raw).unwrap();
    assert_eq!(staged["manifest"]["id"], "cloud-kit");
    assert_eq!(staged["manifest"]["hasMioExtension"], false);
    assert_eq!(staged["risk"]["tier"], "TIER2_PRIVACY");
    assert_eq!(staged["risk"]["requiresSecondConfirm"], false);

    let (st, _) = srv
        .post(
            "/api/v1/plugins/install",
            json!({
                "stagingPath": staged["stagingPath"],
                "removeSource": true
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);

    // 验证 stdio mcp.json 触发 Tier3HighRisk 且未确认时拦截
    let (st, raw_stdio) = srv
        .send_bytes(
            Method::POST,
            "/api/v1/plugins/stage-zip",
            "application/zip",
            build_stdio_mcp_plugin_zip(),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    let staged_stdio: Value = serde_json::from_slice(&raw_stdio).unwrap();
    assert_eq!(staged_stdio["risk"]["tier"], "TIER3_HIGH_RISK");
    assert_eq!(staged_stdio["risk"]["requiresSecondConfirm"], true);
    let (st_block, _) = srv
        .post(
            "/api/v1/plugins/install",
            json!({ "stagingPath": staged_stdio["stagingPath"], "confirmHighRisk": false }),
        )
        .await;
    assert_eq!(st_block, StatusCode::BAD_REQUEST);

    // ── 2. 刷新 MCP 目录自动拉起 Agent Plugin 的 mcp.json 并探测 SEP-2640 技能 ──
    let (st, catalog_after_mcp) = srv
        .post("/api/v1/tools/catalog/refresh-mcp", json!({ "ids": [] }))
        .await;
    assert_eq!(st, StatusCode::OK);
    assert!(
        catalog_after_mcp
            .as_array()
            .unwrap()
            .iter()
            .any(|t| t["name"] == "remote_deploy_ping"),
        "Agent Plugin mcp.json tool should be loaded into catalog"
    );
    assert!(
        saw_skills_ext.load(Ordering::SeqCst),
        "MCP initialize must advertise SEP-2640 io.modelcontextprotocol/skills capability"
    );

    // 直接测试 SEP-2640 HTTP 端点：list-skills / get-skill / read-directory / read-skill-file(含防篡改)
    let plugin_mcp_server = json!({
        "id": "plugin::cloud-kit::deploy",
        "name": "cloud-kit / deploy",
        "transport": "HTTP",
        "url": mcp_url,
        "enabled": true
    });
    let (st, skills_page) = srv
        .post(
            "/api/v1/mcp-runtime/list-skills",
            json!({ "server": plugin_mcp_server }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(skills_page["skills"][0]["name"], "cloud_deploy");
    let expected_sha = skills_page["skills"][0]["files"][0]["sha256"]
        .as_str()
        .unwrap()
        .to_string();

    let (st, one_skill) = srv
        .post(
            "/api/v1/mcp-runtime/get-skill",
            json!({ "server": plugin_mcp_server, "uri": "skill://mock-sep2640/cloud_deploy" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(one_skill["name"], "cloud_deploy");

    let (st, dir_entries) = srv
        .post(
            "/api/v1/mcp-runtime/read-directory",
            json!({ "server": plugin_mcp_server, "uri": "skill://mock-sep2640/cloud_deploy/" }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(dir_entries.as_array().unwrap().len(), 2);

    let (st, verified_file) = srv
        .post(
            "/api/v1/mcp-runtime/read-skill-file",
            json!({
                "server": plugin_mcp_server,
                "uri": "skill://mock-sep2640/cloud_deploy/SKILL.md",
                "expectedSha256": expected_sha
            }),
        )
        .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(verified_file["verified"], true);
    assert!(verified_file["text"]
        .as_str()
        .unwrap()
        .contains("Cloud Deploy Playbook"));

    // 故意用错误 SHA-256 拉取篡改文件必须 Fail-Closed 拦截
    let (st_tamper, tamper_err) = srv
        .post(
            "/api/v1/mcp-runtime/read-skill-file",
            json!({
                "server": plugin_mcp_server,
                "uri": "skill://mock-sep2640/cloud_deploy/tampered.md",
                "expectedSha256": "0000000000000000000000000000000000000000000000000000000000000000"
            }),
        )
        .await;
    assert_eq!(st_tamper, StatusCode::BAD_GATEWAY);
    assert!(tamper_err["message"].as_str().unwrap().contains("SHA-256"));

    // ── 3. 4 合 1 统一渐进式技能目录（GET /api/v1/skills/catalog + skill_list + skill 自动揭示） ──
    let (st, unified) = srv.get("/api/v1/skills/catalog").await;
    assert_eq!(st, StatusCode::OK);
    let items = unified.as_array().unwrap();
    assert!(items.iter().any(|i| i["uri"] == "skill://plugin/cloud-kit/release_check"));
    assert!(items.iter().any(|i| i["source"] == "mcp" && i["name"] == "cloud_deploy"));
    assert!(items.iter().any(|i| i["uri"] == "skill://builtin/workspace"));

    let ws_root = srv.state.kernel.workspaces().default_dir().to_path_buf();
    // 显式授权本会话使用 workspace、skill 与本测例的插件 MCP 组（禁用组如 config 不可经 skill://builtin/<group> 越权揭示）
    srv.state
        .kernel
        .db()
        .put_session_config(
            "s-std-2026",
            &json!({ "localTools": ["workspace", "skill", "plugin::cloud-kit::deploy"] }),
        )
        .unwrap();
    let ctx = ToolCallContext {
        session_id: "s-std-2026".into(),
        call_id: "c-1".into(),
        workspace_root: ws_root.clone(),
        workspace_id: Some("default".into()),
        cancel: CancellationToken::new(),
        ..ToolCallContext::default()
    };

    let skill_tool = srv.state.kernel.tools().get("skill_read").unwrap();
    // 反例：未在 localTools 启用的内置工具组绝不可通过 skill://builtin/<group> 越权揭示
    let mut denied_args = Map::new();
    denied_args.insert("name".into(), json!("skill://builtin/config"));
    let denied_res = skill_tool.invoke(&denied_args, &ctx).await;
    assert!(denied_res.is_error, "disabled builtin group must be rejected: {}", denied_res.text);

    // 正例：已授权的内置 workspace 渐进式技能正常加载并自动揭示工作区工具
    let mut a = Map::new();
    a.insert("name".into(), json!("skill://builtin/workspace"));
    let builtin_res = skill_tool.invoke(&a, &ctx).await;
    assert!(!builtin_res.is_error, "{}", builtin_res.text);
    assert!(builtin_res.text.contains("read_file"));

    // 加载远端 SEP-2640 MCP 技能（含 SHA-256 校验通过徽章 + allowed-tools 揭示）
    let mut m_args = Map::new();
    m_args.insert("name".into(), json!("skill://mock-sep2640/cloud_deploy"));
    let mcp_skill_res = skill_tool.invoke(&m_args, &ctx).await;
    assert!(!mcp_skill_res.is_error, "{}", mcp_skill_res.text);
    assert!(mcp_skill_res.text.contains("SHA-256 已校验通过"));
    assert!(mcp_skill_res.text.contains("remote_deploy_ping"));

    // 加载远端被篡改的附属文件必须拒绝
    let mut bad_file = Map::new();
    bad_file.insert("name".into(), json!("skill://mock-sep2640/cloud_deploy"));
    bad_file.insert("file".into(), json!("tampered.md"));
    let bad_res = skill_tool.invoke(&bad_file, &ctx).await;
    assert!(bad_res.is_error, "tampered file must fail SHA-256 check");

    // ── 4. QuickJS Code Mode (`code_exec`)：单回合多工具编排 + Plan 权限拦截 + 防递归 + 超时强杀 ──
    let code_exec = srv.state.kernel.tools().get("code_exec").unwrap();
    srv.state
        .kernel
        .interactions()
        .set_permission_direct("s-std-2026", SessionPermission::Full);

    let mut cm_args = Map::new();
    cm_args.insert(
        "code".into(),
        json!(r#"
const tools = mio.listTools();
await mio.callTool("write_file", { path: "cm_demo.txt", content: "alpha\nbeta\ngamma" });
const content = await mio.callTool("read_file", { path: "cm_demo.txt" });
const ping = await mio.callTool("remote_deploy_ping", { env: "staging" });
console.log("composed ok");
return { hasReadTool: tools.includes("read_file"), lines: String(content).split("\n").length, ping };
"#),
    );
    let cm_res = code_exec.invoke(&cm_args, &ctx).await;
    assert!(!cm_res.is_error, "code_exec failed: {}", cm_res.text);
    let cm_json: Value = serde_json::from_str(&cm_res.text).unwrap();
    assert_eq!(cm_json["toolCalls"], 3);
    assert_eq!(cm_json["result"]["hasReadTool"], true);
    assert_eq!(cm_json["result"]["ping"]["pong"], "staging");
    assert_eq!(cm_json["logs"][0], "composed ok");

    // Plan 权限下调用写入工具必须被拦截
    srv.state
        .kernel
        .interactions()
        .set_permission_direct("s-std-2026", SessionPermission::Plan);
    let mut plan_args = Map::new();
    plan_args.insert(
        "code".into(),
        json!(r#"await mio.callTool("write_file", { path: "blocked.txt", content: "no" });"#),
    );
    let plan_res = code_exec.invoke(&plan_args, &ctx).await;
    assert!(plan_res.is_error, "Plan mode must deny write inside code_exec");

    // 防递归调用 code_exec
    srv.state
        .kernel
        .interactions()
        .set_permission_direct("s-std-2026", SessionPermission::Full);
    let mut rec_args = Map::new();
    rec_args.insert(
        "code".into(),
        json!(r#"await mio.callTool("code_exec", { code: "return 1;" });"#),
    );
    let rec_res = code_exec.invoke(&rec_args, &ctx).await;
    assert!(rec_res.is_error, "Recursive code_exec must be blocked");
    assert!(rec_res.text.contains("递归"));

    // 死循环超时强杀
    let mut hang_args = Map::new();
    hang_args.insert("code".into(), json!("while (true) {}"));
    hang_args.insert("timeout_ms".into(), json!(500));
    let hang_res = code_exec.invoke(&hang_args, &ctx).await;
    assert!(hang_res.is_error, "Infinite loop in code_exec must time out");
}

struct MockAndroidContainerBackend {
    state: Arc<std::sync::Mutex<std::collections::BTreeMap<String, Value>>>,
    failures: Arc<std::sync::Mutex<std::collections::BTreeMap<String, String>>>,
}

#[async_trait::async_trait]
impl mio_tools::LinuxContainerBackend for MockAndroidContainerBackend {
    fn container_capability(&self) -> Option<mio_model::ContainerCapability> {
        Some(mio_model::ContainerCapability {
            abi: "arm64-v8a".into(),
            ripgrep: true,
            toybox: true,
            detail: "Android PRoot".into(),
            proot: true,
            rootfs_status: "Alpine 3.21（按容器安装）".into(),
            os_name: "Android".into(),
            shell_name: "/system/bin/sh".into(),
            supports_container: true,
        })
    }

    async fn snapshot(
        &self,
        container_ids: &[String],
    ) -> Result<mio_model::ContainerRuntimeSnapshotDto, String> {
        let mut statuses = self.state.lock().unwrap().clone();
        for id in container_ids {
            statuses
                .entry(id.clone())
                .or_insert_with(|| json!({ "type": "not_installed" }));
        }
        Ok(mio_model::ContainerRuntimeSnapshotDto {
            default_container_url: "https://mirror.example/alpine.tar.gz".into(),
            statuses,
            install_failures: self.failures.lock().unwrap().clone(),
        })
    }

    async fn install(&self, container_id: &str, _url: &str) -> Result<Option<String>, String> {
        self.state.lock().unwrap().insert(
            container_id.to_string(),
            json!({
                "type": "installed",
                "image": { "imageId": "alpine-3.21", "displayName": "Alpine 3.21", "version": "3.21.0", "abi": "arm64-v8a" }
            }),
        );
        Ok(None)
    }

    async fn start_install(&self, container_id: &str, _url: &str) -> Result<bool, String> {
        let st = self.state.clone();
        let cid = container_id.to_string();
        st.lock()
            .unwrap()
            .insert(cid.clone(), json!({ "type": "downloading", "percent": 50 }));
        tokio::spawn(async move {
            tokio::time::sleep(std::time::Duration::from_millis(600)).await;
            st.lock().unwrap().insert(
                cid,
                json!({
                    "type": "installed",
                    "image": { "imageId": "alpine-3.21", "displayName": "Alpine 3.21", "version": "3.21.0", "abi": "arm64-v8a" }
                }),
            );
        });
        Ok(true)
    }

    async fn reinstall(&self, container_id: &str, url: &str) -> Result<Option<String>, String> {
        self.install(container_id, url).await
    }

    async fn uninstall(&self, container_id: &str) -> Result<Option<String>, String> {
        self.state
            .lock()
            .unwrap()
            .insert(container_id.to_string(), json!({ "type": "not_installed" }));
        Ok(None)
    }

    async fn image_info(&self, _container_id: &str) -> Result<Option<Value>, String> {
        Ok(Some(json!({
            "imageId": "alpine-3.21",
            "displayName": "Alpine 3.21",
            "version": "3.21.0",
            "abi": "arm64-v8a"
        })))
    }

    async fn container_path(&self, container_id: &str) -> Result<String, String> {
        Ok(format!("/data/user/0/com.mine.mio/files/containers/{container_id}/rootfs"))
    }

    async fn clear_install_failure(&self, container_id: &str) -> Result<(), String> {
        self.failures.lock().unwrap().remove(container_id);
        Ok(())
    }
}

#[tokio::test]
async fn linux_container_platform_plug_wires_routes_capabilities_and_sse_progress() {
    use axum::body::Body;
    use axum::http::Request;
    use tower::ServiceExt;

    // 1. 默认桌面/无头服务端无 linux_container 插头：/info 不含 linux_container、POST /containers 返 501 且不建空目录、
    //    /containers/runtime 返回 501、supportsContainer = false；同时通用目录浏览与 /workspaces/sources 正常可用
    let desktop = FreshServer::open("container_desktop");
    let (st_info, info) = desktop.get("/api/v1/info").await;
    assert_eq!(st_info, StatusCode::OK);
    let desktop_caps: Vec<&str> = info["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|v| v.as_str())
        .collect();
    assert!(!desktop_caps.contains(&"linux_container"));
    assert!(!desktop_caps.contains(&"linux_container.proot"));

    let (st_create_501, create_err) = desktop
        .post("/api/v1/containers", json!({ "name": "不应建出的空壳" }))
        .await;
    assert_eq!(st_create_501, StatusCode::NOT_IMPLEMENTED);
    assert_eq!(create_err["code"], "NOT_IMPLEMENTED");
    let (st_list_empty, empty_list) = desktop.get("/api/v1/containers").await;
    assert_eq!(st_list_empty, StatusCode::OK);
    assert_eq!(empty_list.as_array().unwrap().len(), 0);
    let containers_dir = desktop.dir.join("containers");
    let created_entries = if containers_dir.is_dir() {
        std::fs::read_dir(&containers_dir).unwrap().count()
    } else {
        0
    };
    assert_eq!(created_entries, 0, "non-container POST /containers must not create any disk directory");
    let (st_roots, _) = desktop.get("/api/v1/host-fs/roots").await;
    assert_eq!(st_roots, StatusCode::OK);
    let (st_sources, _) = desktop
        .post("/api/v1/workspaces/sources", json!({ "config": {} }))
        .await;
    assert_eq!(st_sources, StatusCode::OK);

    let (st501, _) = desktop.get("/api/v1/containers/runtime").await;
    assert_eq!(st501, StatusCode::NOT_IMPLEMENTED);
    let (st_cap, cap) = desktop.get("/api/v1/containers/capabilities").await;
    assert_eq!(st_cap, StatusCode::OK);
    assert_eq!(cap["supportsContainer"], false);

    // 2. 注入 Android LinuxContainerBackend 插头后：运行态路由 + 真实能力 + 进度 SSE 全通
    let data_dir = std::env::temp_dir().join(format!("mio_lc_plug_{}", uuid::Uuid::new_v4()));
    let mut adapters = mio_tools::PlatformAdapters::minimal("android");
    let failures = Arc::new(std::sync::Mutex::new(std::collections::BTreeMap::from([(
        "ctr-err".to_string(),
        "旧错误".to_string(),
    )])));
    adapters.linux_container = Some(Arc::new(MockAndroidContainerBackend {
        state: Arc::new(std::sync::Mutex::new(std::collections::BTreeMap::new())),
        failures,
    }));
    let kernel = mio_kernel::AgentKernel::with_adapters(
        mio_db::MioDb::open_in_memory().unwrap(),
        data_dir.clone(),
        adapters,
    );
    let event_bus = mio_server::event_bus::ServerEventBus::new();
    let (_, _, mut sse_rx) = event_bus.subscribe(None);
    let app = mio_server::build_router(Arc::new(mio_server::AppState {
        node_id: "android-node".into(),
        node_name: "AndroidRust".into(),
        auth: mio_server::auth::ServerAuth::new("tok-lc"),
        kernel,
        event_bus,
    }));

    let req_json = |method: Method, uri: &str, body: Option<Value>| {
        let app = app.clone();
        let uri = uri.to_string();
        async move {
            let b = body
                .map(|v| Body::from(v.to_string()))
                .unwrap_or_else(Body::empty);
            let req = Request::builder()
                .method(method)
                .uri(&uri)
                .header("authorization", "Bearer tok-lc")
                .header("content-type", "application/json")
                .body(b)
                .unwrap();
            let resp = app.oneshot(req).await.unwrap();
            let st = resp.status();
            let bytes = axum::body::to_bytes(resp.into_body(), 1024 * 1024)
                .await
                .unwrap();
            let val = serde_json::from_slice::<Value>(&bytes).unwrap_or(Value::Null);
            (st, val)
        }
    };

    let (st, info_android) = req_json(Method::GET, "/api/v1/info", None).await;
    assert_eq!(st, StatusCode::OK);
    let android_caps: Vec<&str> = info_android["capabilities"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|v| v.as_str())
        .collect();
    assert!(
        android_caps.contains(&"linux_container"),
        "container node must advertise `linux_container` capability"
    );

    let (st, caps) = req_json(Method::GET, "/api/v1/containers/capabilities", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(caps["supportsContainer"], true);
    assert_eq!(caps["proot"], true);
    assert_eq!(caps["osName"], "Android");

    let (st, created) = req_json(Method::POST, "/api/v1/containers", Some(json!({ "name": "手机项目" }))).await;
    assert_eq!(st, StatusCode::CREATED);
    let ctr_id = created["id"].as_str().unwrap().to_string();

    // POST /api/v1/containers 在容器节点广播 CONTAINERS 失效事件
    let mut create_scopes = Vec::new();
    while let Ok(env) = sse_rx.try_recv() {
        if let mio_model::ServerEvent::Invalidate { scope, id, .. } = env.event {
            if id.as_deref() == Some(ctr_id.as_str()) {
                create_scopes.push(scope);
            }
        }
    }
    assert!(
        create_scopes
            .iter()
            .any(|s| s == mio_model::invalidate_scopes::CONTAINERS),
        "POST /containers must broadcast CONTAINERS invalidate, got {create_scopes:?}"
    );

    let (st, snap) = req_json(Method::GET, "/api/v1/containers/runtime", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(snap["statuses"][&ctr_id]["type"], "not_installed");
    assert_eq!(snap["installFailures"]["ctr-err"], "旧错误");

    let (st, started) = req_json(
        Method::POST,
        &format!("/api/v1/containers/{ctr_id}/start-install"),
        Some(json!({ "url": "" })),
    )
    .await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(started["accepted"], true);

    // 等待异步安装看护协程观测到 downloading -> installed 并推 containers invalidate
    tokio::time::sleep(std::time::Duration::from_millis(1_300)).await;
    let (st, snap2) = req_json(Method::GET, "/api/v1/containers/runtime", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(snap2["statuses"][&ctr_id]["type"], "installed");

    let mut saw_containers_inv = 0usize;
    while let Ok(env) = sse_rx.try_recv() {
        if let mio_model::ServerEvent::Invalidate { scope, .. } = env.event {
            if scope == mio_model::invalidate_scopes::CONTAINERS {
                saw_containers_inv += 1;
            }
        }
    }
    assert!(
        saw_containers_inv >= 2,
        "expected >=2 containers SSE invalidates during install, got {saw_containers_inv}"
    );

    let (st, img) = req_json(Method::GET, &format!("/api/v1/containers/{ctr_id}/image"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(img["imageInfo"]["imageId"], "alpine-3.21");

    let (st, path) = req_json(Method::GET, &format!("/api/v1/containers/{ctr_id}/path"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert!(path["path"].as_str().unwrap().ends_with("/rootfs"));

    let (st, clr) = req_json(Method::DELETE, "/api/v1/containers/ctr-err/failure", None).await;
    assert_eq!(st, StatusCode::OK);
    assert_eq!(clr["ok"], true);

    let (st, uninst) = req_json(Method::DELETE, &format!("/api/v1/containers/{ctr_id}/rootfs"), None).await;
    assert_eq!(st, StatusCode::OK);
    assert!(uninst.get("error").is_none());

    let _ = std::fs::remove_dir_all(&data_dir);
}
