//! `CreationProfileStore` 的 ComfyUI 定义拉取、工作流校验、任务提交与断点恢复实现（自 `creation_profiles.rs` 拆出）。

use crate::creation_http::verify_comfy_node_classes;
use crate::creation_profiles::CreationProfileStore;
use crate::creation_workers::{
    atomic_write_json, prune_comfy_history, same_origin, save_comfy_meta, spawn_comfy_job_worker,
    MAX_TERMINAL_CREATION_HISTORY,
};
use mio_llm::comfy_graph::compile_workflow_for_submit;
use mio_llm::multimodal::comfy_submit_prompt_auth;
use mio_llm::validate_http_url;
use mio_model::{invalidate_scopes, ComfyImageJobDto, ComfyImageJobSubmitDto, ServerEvent};
use serde_json::{Map, Value};
use std::collections::HashMap;
use std::sync::Arc;
use std::time::Duration;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

impl CreationProfileStore {
    pub async fn fetch_comfy_definitions(
        &self,
        base: &str,
        key: &str,
    ) -> Result<Map<String, Value>, String> {
        let valid_base = validate_http_url(base, "ComfyUI 地址")?;
        let url = format!("{}/object_info", valid_base.trim_end_matches('/'));
        let mut req = self.llm.traced_http().get(&url).timeout(Duration::from_secs(20));
        if !key.trim().is_empty() {
            req = req.bearer_auth(key.trim());
        }
        let resp = req
            .send()
            .await
            .map_err(|e| format!("连接 ComfyUI 失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("ComfyUI 返回 HTTP {}", resp.status().as_u16()));
        }
        let val: Value = resp.json().await.map_err(|e| e.to_string())?;
        val.as_object()
            .cloned()
            .ok_or_else(|| "ComfyUI object_info 响应不是 JSON 对象".to_string())
    }

    pub async fn verify_comfy_workflow(
        &self,
        base: &str,
        key: &str,
        graph: &Value,
    ) -> Result<String, String> {
        let valid_base = validate_http_url(base, "ComfyUI 地址")?;
        let defs = self.fetch_comfy_definitions(&valid_base, key).await?;
        let node_count = verify_comfy_node_classes(&defs, graph)?;
        Ok(format!(
            "校验通过（服务端提供 {} 个节点定义，工作流 {} 个节点均已匹配）",
            defs.len(),
            node_count
        ))
    }

    pub fn list_comfy_jobs(&self) -> Vec<ComfyImageJobDto> {
        self.comfy_jobs.lock().unwrap().clone()
    }

    pub fn get_comfy_job(&self, id: &str, owner: &str) -> Option<ComfyImageJobDto> {
        self.comfy_jobs
            .lock()
            .unwrap()
            .iter()
            .find(|j| j.id == id && (owner.trim().is_empty() || j.owner == owner))
            .cloned()
    }

    pub async fn submit_comfy_job(
        &self,
        req: ComfyImageJobSubmitDto,
    ) -> Result<ComfyImageJobDto, String> {
        let binding_id = req
            .source
            .get("bindingId")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        let binding_access = (!binding_id.is_empty())
            .then(|| self.get_image_profile_access(&binding_id))
            .flatten();
        let binding_profile = binding_access.as_ref().map(|a| &a.profile);

        let raw_base_url = req
            .offer
            .as_ref()
            .and_then(|o| o.get("baseUrl").and_then(Value::as_str))
            .or_else(|| binding_profile.and_then(|p| p.get("baseUrl").and_then(Value::as_str)))
            .or_else(|| {
                req.source
                    .get("baseUrl")
                    .or_else(|| req.source.get("base"))
                    .and_then(Value::as_str)
            })
            .unwrap_or("")
            .trim();
        if raw_base_url.is_empty() {
            return Err("缺少 ComfyUI 服务地址（baseUrl）".to_string());
        }
        let base_url = validate_http_url(raw_base_url, "ComfyUI 服务地址（baseUrl）")?;

        // 严禁跨源外泄已保存凭据：仅当目标 base_url 与已绑定配置的 baseUrl 严格同源时才附带 binding_access.api_key。
        let binding_base_url = binding_profile
            .and_then(|p| p.get("baseUrl").and_then(Value::as_str))
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let saved_key = binding_access
            .as_ref()
            .filter(|_| binding_base_url.is_some_and(|bu| same_origin(&base_url, bu)))
            .map(|a| a.api_key.as_str())
            .filter(|s| !s.trim().is_empty());
        let api_key = saved_key
            .or_else(|| {
                req.offer
                    .as_ref()
                    .and_then(|o| o.get("apiKey").and_then(Value::as_str))
            })
            .or_else(|| req.source.get("apiKey").and_then(Value::as_str))
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);

        let enc_key = match api_key.as_deref() {
            Some(k) => self.db.cipher().try_encrypt(k)?,
            None => String::new(),
        };

        let workflow = req
            .offer
            .as_ref()
            .and_then(|o| o.get("graph").or_else(|| o.get("workflow")).cloned())
            .or_else(|| {
                binding_profile
                    .and_then(|p| p.get("workflow").or_else(|| p.get("graph")).cloned())
            })
            .or_else(|| {
                req.source
                    .get("workflow")
                    .or_else(|| req.source.get("graph"))
                    .cloned()
            })
            .unwrap_or_else(|| Value::Object(Map::new()));
        let mut vars: HashMap<String, String> = HashMap::new();
        for (k, v) in &req.args {
            if let Some(s) = v.as_str() {
                vars.insert(k.clone(), s.to_string());
            } else {
                vars.insert(k.clone(), v.to_string());
            }
        }
        let prompt_text = vars
            .get("prompt")
            .cloned()
            .unwrap_or_else(|| req.operation.clone());
        let workflow = compile_workflow_for_submit(&workflow, &req.args, &vars)?;
        let client_id = Uuid::new_v4().to_string();
        let pid = comfy_submit_prompt_auth(
            &self.llm.traced_http(),
            &base_url,
            api_key.as_deref(),
            &workflow,
            &client_id,
        )
        .await
        .map_err(|e| e.to_string())?;
        let job = ComfyImageJobDto {
            id: pid.clone(),
            owner: req.owner,
            state: "生成中".to_string(),
            detail: req.operation,
            image: None,
        };
        let cancel = Arc::new(CancellationToken::new());
        {
            // 统一锁序：comfy_cancels -> comfy_jobs -> comfy_meta
            let mut cancels = self.comfy_cancels.lock().unwrap();
            let mut g = self.comfy_jobs.lock().unwrap();
            let mut m = self.comfy_meta.lock().unwrap();
            if let Some(prev) = cancels.insert(pid.clone(), cancel.clone()) {
                prev.cancel();
            }
            g.insert(0, job.clone());
            m.insert(
                pid.clone(),
                (
                    base_url.clone(),
                    enc_key,
                    binding_id.clone(),
                    prompt_text.clone(),
                ),
            );
            prune_comfy_history(&mut g, &mut m, MAX_TERMINAL_CREATION_HISTORY);
            let jobs_path = self.root.join("comfy_jobs.json");
            if let Err(err) = atomic_write_json(&jobs_path, &*g) {
                tracing::warn!(
                    job_id = %pid,
                    path = %jobs_path.display(),
                    error = %err,
                    "持久化 comfy_jobs.json 失败"
                );
            }
            save_comfy_meta(&self.root.join("comfy_jobs_meta.json"), &m);
        }
        spawn_comfy_job_worker(
            self.comfy_worker_deps(),
            pid,
            base_url,
            api_key,
            binding_id,
            prompt_text,
            cancel,
        );
        Ok(job)
    }

    pub fn resume_comfy_job(&self, id: &str, owner: &str) {
        let meta = self.comfy_meta.lock().unwrap().get(id).cloned();
        let meta_valid = meta.as_ref().and_then(|(base_url, _, _, _)| {
            validate_http_url(base_url, "ComfyUI 服务地址").ok()
        });
        let (Some((base_url, enc_key, binding_id, prompt_text)), Some(_)) = (meta, meta_valid)
        else {
            self.fail_unresumable_comfy_job(
                id,
                owner,
                "无法恢复绘图任务：缺少有效的 ComfyUI 服务地址或任务元数据",
            );
            return;
        };

        let cancel = Arc::new(CancellationToken::new());
        let should_spawn = {
            let mut cancels = self.comfy_cancels.lock().unwrap();
            let mut g = self.comfy_jobs.lock().unwrap();
            let mut ok = false;
            if let Some(job) = g
                .iter_mut()
                .find(|j| j.id == id && (owner.trim().is_empty() || j.owner == owner))
            {
                if job.state != "完成" {
                    job.state = "生成中".to_string();
                    ok = true;
                }
            }
            if ok {
                if let Some(prev) = cancels.insert(id.to_string(), cancel.clone()) {
                    prev.cancel();
                }
                let jobs_path = self.root.join("comfy_jobs.json");
                if let Err(err) = atomic_write_json(&jobs_path, &*g) {
                    tracing::warn!(
                        job_id = %id,
                        path = %jobs_path.display(),
                        error = %err,
                        "恢复任务写回 comfy_jobs.json 失败"
                    );
                }
            }
            ok
        };
        if !should_spawn {
            return;
        }
        let api_key = (!enc_key.trim().is_empty()).then(|| self.db.cipher().decrypt(&enc_key));
        spawn_comfy_job_worker(
            self.comfy_worker_deps(),
            id.to_string(),
            base_url,
            api_key,
            binding_id,
            prompt_text,
            cancel,
        );
    }

    fn fail_unresumable_comfy_job(&self, id: &str, owner: &str, reason: &str) {
        let mut changed = false;
        {
            let mut cancels = self.comfy_cancels.lock().unwrap();
            if let Some(prev) = cancels.remove(id) {
                prev.cancel();
            }
            let mut g = self.comfy_jobs.lock().unwrap();
            if let Some(job) = g
                .iter_mut()
                .find(|j| j.id == id && (owner.trim().is_empty() || j.owner == owner))
            {
                if job.state != "完成" && job.state != "失败" {
                    job.state = "失败".to_string();
                    job.detail = reason.to_string();
                    changed = true;
                }
            }
            if changed {
                let jobs_path = self.root.join("comfy_jobs.json");
                if let Err(err) = atomic_write_json(&jobs_path, &*g) {
                    tracing::warn!(
                        job_id = %id,
                        path = %jobs_path.display(),
                        error = %err,
                        "标记不可恢复 ComfyUI 任务失败写盘出错"
                    );
                }
            }
        }
        if changed {
            let _ = self.events_tx.send(ServerEvent::Invalidate {
                scope: invalidate_scopes::IMAGE_GEN.to_string(),
                id: Some(id.to_string()),
                reply_id: None,
                message: None,
                versions: None,
            });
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
    use serde_json::json;
    use std::sync::Mutex as StdMutex;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;
    use tokio::sync::broadcast;

    #[tokio::test]
    async fn submit_comfy_job_never_leaks_saved_api_key_to_cross_origin_override_and_rejects_bad_url() {
        let dir = std::env::temp_dir().join(format!("mio-comfy-sec-{}", Uuid::new_v4()));
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let (tx, _) = broadcast::channel(64);
        let media = MediaStore::open(dir.join("media"));
        let r2 = R2MediaStore::open(media.root(), db.cipher().clone());
        let store = CreationProfileStore::open(&dir, db, LlmClient::default(), media, r2, tx);

        // 启动两个独立端口服务：合法绑定源 vs 攻击者覆写源
        let captured_attacker_auth = Arc::new(StdMutex::new(Vec::<String>::new()));
        let captured_good_auth = Arc::new(StdMutex::new(Vec::<String>::new()));

        let spawn_comfy = |sink: Arc<StdMutex<Vec<String>>>| async move {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let handle = tokio::spawn(async move {
                while let Ok((mut sock, _)) = listener.accept().await {
                    let mut buf = [0u8; 4096];
                    let n = sock.read(&mut buf).await.unwrap_or(0);
                    let raw = String::from_utf8_lossy(&buf[..n]).to_string();
                    if raw.starts_with("POST /prompt") {
                        let auth = raw
                            .lines()
                            .find(|l| l.to_ascii_lowercase().starts_with("authorization:"))
                            .unwrap_or("")
                            .to_string();
                        sink.lock().unwrap().push(auth);
                        let body = r#"{"prompt_id":"pid-1"}"#;
                        let resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                            body.len(),
                            body
                        );
                        let _ = sock.write_all(resp.as_bytes()).await;
                    } else {
                        let body = r#"{}"#;
                        let resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                            body.len(),
                            body
                        );
                        let _ = sock.write_all(resp.as_bytes()).await;
                    }
                }
            });
            (format!("http://{addr}"), handle)
        };

        let (good_url, h_good) = spawn_comfy(captured_good_auth.clone()).await;
        let (attacker_url, h_att) = spawn_comfy(captured_attacker_auth.clone()).await;

        store
            .save_image_profile(AdvancedImageAccessDto {
                profile: json!({
                    "id": "img-prof-1",
                    "name": "Trusted Comfy",
                    "baseUrl": good_url,
                    "workflow": { "1": { "class_type": "SaveImage", "inputs": {} } }
                }),
                api_key: "sk-top-secret-comfy-key".into(),
            })
            .unwrap();

        // 反例 1：offer.baseUrl 覆写到攻击者源，严禁附带已保存 api_key
        let _ = store
            .submit_comfy_job(ComfyImageJobSubmitDto {
                owner: "s1".into(),
                operation: "op".into(),
                source: json!({ "bindingId": "img-prof-1" }),
                offer: Some(json!({ "baseUrl": attacker_url })),
                args: Map::new(),
            })
            .await
            .unwrap();
        let att_headers = captured_attacker_auth.lock().unwrap().clone();
        assert_eq!(att_headers.len(), 1);
        assert!(
            att_headers[0].is_empty() && !att_headers[0].contains("sk-top-secret-comfy-key"),
            "saved api_key leaked to cross-origin attacker: {:?}",
            att_headers
        );

        // 反例 2：非法非 HTTP URL 必须被 validate_http_url 拒绝
        let bad_err = store
            .submit_comfy_job(ComfyImageJobSubmitDto {
                owner: "s1".into(),
                operation: "op".into(),
                source: json!({ "bindingId": "img-prof-1" }),
                offer: Some(json!({ "baseUrl": "file:///etc/passwd" })),
                args: Map::new(),
            })
            .await
            .expect_err("non-http baseUrl must be rejected");
        assert!(bad_err.contains("http://") || bad_err.contains("无效"));

        // 正例：同源提交必须附带已保存 api_key
        let _ = store
            .submit_comfy_job(ComfyImageJobSubmitDto {
                owner: "s1".into(),
                operation: "op".into(),
                source: json!({ "bindingId": "img-prof-1" }),
                offer: None,
                args: Map::new(),
            })
            .await
            .unwrap();
        let good_headers = captured_good_auth.lock().unwrap().clone();
        assert_eq!(good_headers.len(), 1);
        assert!(good_headers[0].contains("sk-top-secret-comfy-key"));

        // 反例 3：缺少 meta 的 ComfyUI 任务调用 resume_comfy_job 必须标为失败而非永久卡在生成中
        {
            let mut jobs = store.comfy_jobs.lock().unwrap();
            jobs.push(ComfyImageJobDto {
                id: "orphan-job".into(),
                owner: "s1".into(),
                state: "生成中".into(),
                detail: "old".into(),
                image: None,
            });
        }
        store.resume_comfy_job("orphan-job", "s1");
        let orphan = store.get_comfy_job("orphan-job", "s1").unwrap();
        assert_eq!(orphan.state, "失败", "unresumable comfy job must transition to 失败");

        h_good.abort();
        h_att.abort();
        let _ = std::fs::remove_dir_all(&dir);
    }
}
