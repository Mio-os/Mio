//! 3 个多模态生图 AI 工具（`generate_image`、`generate_image_advanced`、`get_image_task`），
//! 自 `creation.rs` 拆出以严守单文件 800 行硬门。

use crate::creation::CreationService;
use crate::creation_profiles::CreationProfileStore;
use crate::creation_workers::same_origin;
use async_trait::async_trait;
use mio_llm::{validate_http_url, ToolDefinition};
use mio_model::ToolAccess;
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::sync::Arc;

pub fn register_creation_tools(
    registry: &mut ToolRegistry,
    creation: CreationService,
    profiles: CreationProfileStore,
) {
    registry.register(Arc::new(GenerateImageTool {
        creation: creation.clone(),
    }));
    registry.register(Arc::new(GenerateImageAdvancedTool {
        creation: creation.clone(),
        profiles,
    }));
    registry.register(Arc::new(GetImageTaskTool { creation }));
}

pub struct GenerateImageTool {
    creation: CreationService,
}

#[async_trait]
impl Tool for GenerateImageTool {
    fn name(&self) -> &str {
        "generate_image"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "调用已配置的生图模型（OpenAI / Gemini Imagen / Seedream / Wanx）生成图片并保存到本地媒体库。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "prompt": { "type": "string", "description": "画面描述提示词" },
                    "model_id": { "type": "string", "description": "可选生图模型 ID" },
                    "size": { "type": "string", "description": "尺寸，如 1024x1024" },
                    "n": { "type": "integer", "description": "张数（1-4，默认 1）" }
                },
                "required": ["prompt"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(prompt) = args
            .get("prompt")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 prompt。");
        };
        let explicit_model = args
            .get("model_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let bound_model = if explicit_model.is_some() {
            explicit_model
        } else {
            let db = self.creation.db.clone();
            let sid = ctx.session_id.clone();
            db.run_blocking(move |d| {
                let sess = d.get_session_config(&sid).ok().flatten();
                let global = d.get_global_config().ok();
                let pick = |v: Option<&Value>| -> Option<String> {
                    v.and_then(|c| c.get("imageModelId"))
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(ToOwned::to_owned)
                };
                Ok(pick(sess.as_ref()).or_else(|| pick(global.as_ref())))
            })
            .await
            .ok()
            .flatten()
        };
        let size = args.get("size").and_then(Value::as_str);
        let n: u32 = match args.get("n") {
            None | Some(Value::Null) => 1,
            Some(v) => match v.as_u64().and_then(|raw| u32::try_from(raw).ok()) {
                Some(val) if (1..=4).contains(&val) => val,
                _ => return ToolResult::err("参数 n 必须是 1 到 4 之间的整数。"),
            },
        };
        let owner = (!ctx.session_id.trim().is_empty()).then(|| ctx.session_id.clone());
        match self
            .creation
            .run_generate_image_for_session(bound_model.as_deref(), prompt, size, n, owner)
            .await
        {
            Ok(task) => ToolResult::ok(
                serde_json::to_string_pretty(&task).unwrap_or(task.task_id),
            ),
            Err(e) => ToolResult::err(format!("生图失败：{e}")),
        }
    }
}

pub struct GenerateImageAdvancedTool {
    creation: CreationService,
    profiles: CreationProfileStore,
}

#[async_trait]
impl Tool for GenerateImageAdvancedTool {
    fn name(&self) -> &str {
        "generate_image_advanced"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "向 ComfyUI 提交画布或 API 工作流（支持直接传 profile_id 复用已保存高级绘图配置与密钥，或传 base_url + workflow），后台执行完成后会自动推送结果回执，无需循环轮询。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "profile_id": { "type": "string", "description": "已保存的高级绘图配置 ID（留空时回落会话/全局绑定配置）" },
                    "base_url": { "type": "string", "description": "ComfyUI 服务地址，如 http://127.0.0.1:8188" },
                    "workflow": { "type": "object", "description": "ComfyUI 画布或 API 格式工作流 JSON" },
                    "variables": { "type": "object", "description": "工作流参数/占位符键值对" }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let explicit_profile_id = args
            .get("profile_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let bound_profile_id = if explicit_profile_id.is_some() {
            explicit_profile_id
        } else {
            let sid = ctx.session_id.clone();
            self.creation
                .db
                .run_blocking(move |d| {
                    let s_cfg = if !sid.trim().is_empty() {
                        d.get_session_config(&sid).ok().flatten()
                    } else {
                        None
                    };
                    let g_cfg = d.get_global_config().ok();
                    let pick = |v: Option<&Value>| {
                        v.and_then(|c| c.get("advancedImageProfileId"))
                            .and_then(Value::as_str)
                            .map(str::trim)
                            .filter(|s| !s.is_empty())
                            .map(ToOwned::to_owned)
                    };
                    Ok(pick(s_cfg.as_ref()).or_else(|| pick(g_cfg.as_ref())))
                })
                .await
                .ok()
                .flatten()
        };
        let profile_access = bound_profile_id
            .as_deref()
            .and_then(|pid| self.profiles.get_image_profile_access(pid));
        let base_url = args
            .get("base_url")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
            .or_else(|| {
                profile_access
                    .as_ref()
                    .and_then(|a| a.profile.get("baseUrl").and_then(Value::as_str))
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(ToOwned::to_owned)
            });
        let Some(raw_base_url) = base_url else {
            return ToolResult::err("缺少参数 base_url，且未找到可用的已保存高级绘图配置。");
        };
        let base_url = match validate_http_url(&raw_base_url, "base_url") {
            Ok(u) => u,
            Err(e) => return ToolResult::err(e),
        };
        let workflow = args.get("workflow").cloned().or_else(|| {
            profile_access.as_ref().and_then(|a| {
                a.profile
                    .get("workflow")
                    .or_else(|| a.profile.get("graph"))
                    .cloned()
            })
        });
        let Some(workflow) = workflow else {
            return ToolResult::err("缺少参数 workflow，且所选配置未包含工作流 JSON。");
        };
        // 严禁把已保存配置的 api_key 发往覆写的第三方/攻击者 base_url：仅当严格同源时附带。
        let binding_base_url = profile_access
            .as_ref()
            .and_then(|a| a.profile.get("baseUrl").and_then(Value::as_str))
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let same_origin_binding = binding_base_url.is_some_and(|bu| same_origin(&base_url, bu));
        let api_key = profile_access
            .as_ref()
            .filter(|_| same_origin_binding)
            .map(|a| a.api_key.trim().to_string())
            .filter(|k| !k.is_empty());
        let effective_profile_id = same_origin_binding
            .then_some(bound_profile_id.as_deref())
            .flatten();
        let mut vars = HashMap::new();
        let typed_args = args
            .get("variables")
            .and_then(Value::as_object)
            .cloned()
            .unwrap_or_default();
        for (k, v) in &typed_args {
            let s = v
                .as_str()
                .map(ToOwned::to_owned)
                .unwrap_or_else(|| v.to_string());
            vars.insert(k.clone(), s);
        }
        let owner = (!ctx.session_id.trim().is_empty()).then(|| ctx.session_id.clone());
        match self
            .creation
            .submit_comfy_for_session_with_profile(
                &base_url,
                api_key.as_deref(),
                effective_profile_id,
                workflow,
                &typed_args,
                &vars,
                owner,
            )
            .await
        {
            Ok(task) => {
                let job_id = task.task_id.clone();
                let is_async = task.status.eq_ignore_ascii_case("running");
                let body = serde_json::to_string_pretty(&task).unwrap_or_else(|_| job_id.clone());
                let res = ToolResult::ok(body);
                if is_async {
                    res.with_background_job(job_id)
                } else {
                    res
                }
            }
            Err(e) => ToolResult::err(format!("提交 ComfyUI 失败：{e}")),
        }
    }
}

pub struct GetImageTaskTool {
    creation: CreationService,
}

#[async_trait]
impl Tool for GetImageTaskTool {
    fn name(&self) -> &str {
        "get_image_task"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "查询生图、ComfyUI 或视频生成任务的最新状态与产出媒体引用。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "task_id": { "type": "string" }
                },
                "required": ["task_id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(task_id) = args
            .get("task_id")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 task_id。");
        };
        let Some(existing) = self.creation.get_task(task_id) else {
            return ToolResult::err(format!("任务 '{task_id}' 不存在。"));
        };
        if let Some(ref owner) = existing.session_id {
            if !owner.trim().is_empty()
                && !ctx.session_id.trim().is_empty()
                && owner != &ctx.session_id
            {
                return ToolResult::err("无权访问其他会话的绘图任务。");
            }
        }
        let updated = match existing.kind.as_str() {
            "comfy" => self.creation.poll_comfy_task(task_id).await,
            _ => Ok(existing),
        };
        match updated {
            Ok(task) => ToolResult::ok(
                serde_json::to_string_pretty(&task).unwrap_or(task.task_id),
            ),
            Err(e) => ToolResult::err(format!("查询任务失败：{e}")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media::MediaStore;
    use crate::r2_media::R2MediaStore;
    use mio_db::MioDb;
    use mio_llm::LlmClient;
    use mio_model::AdvancedImageAccessDto;
    use std::sync::Mutex as StdMutex;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;
    use tokio::sync::broadcast;
    use uuid::Uuid;

    fn test_ctx(session_id: &str) -> ToolCallContext {
        ToolCallContext {
            session_id: session_id.into(),
            call_id: "call-1".into(),
            workspace_root: std::path::PathBuf::from("."),
            workspace_id: None,
            workenv_id: None,
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            cancel: tokio_util::sync::CancellationToken::new(),
            knowledge_base_id: None,
            privileged_files: None,
        }
    }

    #[tokio::test]
    async fn generate_image_tool_rejects_zero_and_out_of_range_n() {
        let dir = std::env::temp_dir().join(format!("mio-genimg-n-{}", Uuid::new_v4()));
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let media = MediaStore::open(dir.join("media"));
        let r2 = R2MediaStore::open(media.root(), db.cipher().clone());
        let svc = CreationService::open(db, LlmClient::default(), media, r2, dir.join("tasks.json"));
        let tool = GenerateImageTool { creation: svc };
        let ctx = test_ctx("s1");

        for bad_n in [json!(0), json!(-1), json!(5), json!(""), json!("2")] {
            let mut args = Map::new();
            args.insert("prompt".into(), json!("a cat"));
            args.insert("n".into(), bad_n.clone());
            let res = tool.invoke(&args, &ctx).await;
            assert!(res.is_error, "n={bad_n} must be rejected, got: {}", res.text);
            assert!(res.text.contains("1 到 4"));
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn advanced_tool_blocks_cross_origin_key_exfil_and_never_leaks_enc_v1_in_task_dto() {
        let dir = std::env::temp_dir().join(format!("mio-advimg-sec-{}", Uuid::new_v4()));
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let (tx, _) = broadcast::channel(64);
        let media = MediaStore::open(dir.join("media"));
        let r2 = R2MediaStore::open(media.root(), db.cipher().clone());
        let profiles = CreationProfileStore::open(
            &dir,
            db.clone(),
            LlmClient::default(),
            media.clone(),
            r2.clone(),
            tx,
        );
        let creation = CreationService::open(
            db,
            LlmClient::default(),
            media.clone(),
            r2,
            dir.join("creation_tasks.json"),
        );

        let good_auths = Arc::new(StdMutex::new(Vec::<String>::new()));
        let evil_auths = Arc::new(StdMutex::new(Vec::<String>::new()));
        const PNG_1X1: &[u8] = &[
            0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H',
            b'D', b'R', 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        ];

        let spawn_srv = |sink: Arc<StdMutex<Vec<String>>>| async move {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let handle = tokio::spawn(async move {
                while let Ok((mut sock, _)) = listener.accept().await {
                    let mut buf = [0u8; 4096];
                    let n = sock.read(&mut buf).await.unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]).to_string();
                    let auth = req
                        .lines()
                        .find(|l| l.to_ascii_lowercase().starts_with("authorization:"))
                        .unwrap_or("")
                        .to_string();
                    sink.lock().unwrap().push(auth);
                    let first = req.lines().next().unwrap_or("");
                    if first.starts_with("POST /prompt") {
                        let body = r#"{"prompt_id":"p-ok-1"}"#;
                        let resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                            body.len(),
                            body
                        );
                        let _ = sock.write_all(resp.as_bytes()).await;
                    } else if first.starts_with("GET /history/") {
                        let body = r#"{"p-ok-1":{"status":{"completed":true,"status_str":"success"},"outputs":{"1":{"images":[{"filename":"out.png","subfolder":"","type":"output"}]}}}}"#;
                        let resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                            body.len(),
                            body
                        );
                        let _ = sock.write_all(resp.as_bytes()).await;
                    } else if first.starts_with("GET /view") {
                        let mut resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                            PNG_1X1.len()
                        )
                        .into_bytes();
                        resp.extend_from_slice(PNG_1X1);
                        let _ = sock.write_all(&resp).await;
                    }
                }
            });
            (format!("http://{addr}"), handle)
        };

        let (good_url, h_good) = spawn_srv(good_auths.clone()).await;
        let (evil_url, h_evil) = spawn_srv(evil_auths.clone()).await;

        profiles
            .save_image_profile(AdvancedImageAccessDto {
                profile: json!({
                    "id": "prof-comfy-real",
                    "name": "My Comfy",
                    "baseUrl": good_url,
                    "workflow": { "1": { "class_type": "SaveImage", "inputs": {} } }
                }),
                api_key: "sk-comfy-secret-999".into(),
            })
            .unwrap();

        let adv_tool = GenerateImageAdvancedTool {
            creation: creation.clone(),
            profiles,
        };
        let get_tool = GetImageTaskTool {
            creation: creation.clone(),
        };
        let ctx = test_ctx("s-comfy");

        // 反例 1：覆盖 base_url 到攻击者端口时，绝不能外泄已保存 api_key
        let mut evil_args = Map::new();
        evil_args.insert("profile_id".into(), json!("prof-comfy-real"));
        evil_args.insert("base_url".into(), json!(evil_url));
        let evil_res = adv_tool.invoke(&evil_args, &ctx).await;
        assert!(!evil_res.is_error, "evil submit failed: {}", evil_res.text);
        assert!(
            !evil_res.text.contains("enc:v1:") && !evil_res.text.contains("sk-comfy-secret-999"),
            "task json must never leak ciphertext or key: {}",
            evil_res.text
        );
        let seen_evil = evil_auths.lock().unwrap().clone();
        assert_eq!(seen_evil.len(), 1);
        assert!(
            seen_evil[0].is_empty(),
            "attacker base_url must NEVER receive saved Authorization header: {:?}",
            seen_evil
        );

        // 反例 2：非法非 HTTP base_url 必须直接拒绝
        let mut bad_args = Map::new();
        bad_args.insert("profile_id".into(), json!("prof-comfy-real"));
        bad_args.insert("base_url".into(), json!("ftp://evil.example/prompt"));
        let bad_res = adv_tool.invoke(&bad_args, &ctx).await;
        assert!(bad_res.is_error);

        // 正例：同源提交接收密钥，且返回的 CreationTaskDto 不含 enc:v1:，providerId 与画廊 bindingId 为真实 profile_id
        let mut ok_args = Map::new();
        ok_args.insert("profile_id".into(), json!("prof-comfy-real"));
        let ok_res = adv_tool.invoke(&ok_args, &ctx).await;
        assert!(!ok_res.is_error, "good submit failed: {}", ok_res.text);
        assert!(
            !ok_res.text.contains("enc:v1:") && !ok_res.text.contains("sk-comfy-secret-999"),
            "serialized CreationTaskDto must never contain enc:v1:: {}",
            ok_res.text
        );
        let parsed: Value = serde_json::from_str(&ok_res.text).unwrap();
        assert_eq!(parsed["providerId"], "prof-comfy-real");
        let task_id = parsed["taskId"].as_str().unwrap().to_string();

        // 轮询完成：应附带私有侧表解密出的密钥并把真实 profile_id 写进画廊 bindingId
        let mut poll_args = Map::new();
        poll_args.insert("task_id".into(), json!(task_id));
        let poll_res = get_tool.invoke(&poll_args, &ctx).await;
        assert!(!poll_res.is_error, "poll failed: {}", poll_res.text);
        assert!(!poll_res.text.contains("enc:v1:"));
        let good_seen = good_auths.lock().unwrap().clone();
        assert!(
            good_seen.len() >= 2 && good_seen.iter().all(|h| h.contains("sk-comfy-secret-999")),
            "same-origin submit & poll must send saved Bearer key: {:?}",
            good_seen
        );
        let gallery = media.list();
        assert_eq!(gallery.len(), 1);
        let binding_id = &gallery[0].creation.as_ref().unwrap().binding_id;
        assert_eq!(binding_id, "prof-comfy-real");
        assert!(!binding_id.contains("enc:v1:"));

        // 重启恢复场景：重新打开 CreationService（内存 task_secrets 为空），同源任务应自动回查 profile 解密密钥完成轮询
        let restarted = CreationService::open(
            creation.db.clone(),
            LlmClient::default(),
            media.clone(),
            creation.r2_media.clone(),
            dir.join("creation_tasks.json"),
        );
        let pending_task = restarted
            .submit_comfy_for_session_with_profile(
                &good_url,
                Some("sk-comfy-secret-999"),
                Some("prof-comfy-real"),
                json!({ "1": { "class_type": "SaveImage", "inputs": {} } }),
                &Map::new(),
                &HashMap::new(),
                Some("s-restart".into()),
            )
            .await
            .unwrap();
        // 模拟冷重启：新建空 task_secrets 的实例轮询磁盘中仍为 running 的任务
        let cold_restarted = CreationService::open(
            creation.db.clone(),
            LlmClient::default(),
            media.clone(),
            creation.r2_media.clone(),
            dir.join("creation_tasks.json"),
        );
        let before_count = good_auths.lock().unwrap().len();
        let polled_after_restart = cold_restarted
            .poll_comfy_task(&pending_task.task_id)
            .await
            .unwrap();
        assert_eq!(polled_after_restart.status, "completed");
        let after_auths = good_auths.lock().unwrap().clone();
        assert!(
            after_auths.len() > before_count
                && after_auths[before_count..]
                    .iter()
                    .all(|h| h.contains("sk-comfy-secret-999")),
            "cold-restarted poll_comfy_task must fallback to saved profile key on same origin: {:?}",
            &after_auths[before_count..]
        );

        h_good.abort();
        h_evil.abort();
        let _ = std::fs::remove_dir_all(&dir);
    }
}
