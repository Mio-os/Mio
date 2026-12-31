//! 多模态创作与语音服务（生图 / ComfyUI / 视频任务 / ASR / TTS）及对应 2 个生图 AI 工具
//! （`media_generate_image`、`media_generate_image_advanced`）。

use crate::creation_workers::atomic_write_json;
use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use crate::runner::now_epoch_ms;
use mio_db::MioDb;
use mio_llm::comfy_graph::compile_workflow_for_submit;
use mio_llm::multimodal::{
    comfy_poll_history_auth, comfy_submit_prompt_auth, generate_image,
};
use mio_llm::{validate_http_url, LlmClient};
use mio_model::{
    ImageCreationMode, ImageCreationOrigin, ImageCreationSource, ModelInfo, ModelType, Provider,
};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use uuid::Uuid;

pub use crate::creation_tools::{
    register_creation_tools, GenerateImageAdvancedTool, GenerateImageTool,
};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreationTaskDto {
    pub task_id: String,
    pub kind: String,
    pub status: String,
    pub prompt: String,
    #[serde(default)]
    pub media_refs: Vec<String>,
    #[serde(default)]
    pub remote_task_id: Option<String>,
    #[serde(default)]
    pub remote_base_url: Option<String>,
    #[serde(default)]
    pub provider_id: Option<String>,
    #[serde(default)]
    pub video_url: Option<String>,
    #[serde(default)]
    pub error: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_id: Option<String>,
    pub created_at: i64,
    pub updated_at: i64,
}

/// 创作任务内存中保留的终态记录上限（进行中任务永不淘汰，避免 `tasks.json` 无限增长与写放大）。
pub const MAX_TERMINAL_CREATION_TASKS: usize = 200;

#[derive(Clone)]
pub struct CreationService {
    pub(crate) db: MioDb,
    llm: LlmClient,
    media: MediaStore,
    pub(crate) r2_media: R2MediaStore,
    tasks_file: PathBuf,
    tasks: Arc<Mutex<HashMap<String, CreationTaskDto>>>,
    /// 私有加密凭据侧表（`task_id -> enc:v1:...`），严禁写入可对外序列化的 `CreationTaskDto.provider_id`。
    task_secrets: Arc<Mutex<HashMap<String, String>>>,
    events_tx: Option<tokio::sync::broadcast::Sender<mio_model::ServerEvent>>,
    keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
}

impl CreationService {
    pub fn open(
        db: MioDb,
        llm: LlmClient,
        media: MediaStore,
        r2_media: R2MediaStore,
        tasks_file: PathBuf,
    ) -> Self {
        let mut loaded: HashMap<String, CreationTaskDto> =
            crate::node_stores::read_json_bounded(&tasks_file, 16 * 1024 * 1024)
                .unwrap_or_default();
        let mut secrets = HashMap::new();
        let mut scrubbed = false;
        for (tid, task) in loaded.iter_mut() {
            if let Some(pid) = task.provider_id.as_deref() {
                if pid.starts_with("enc:v1:") {
                    if !is_terminal_creation_status(&task.status) {
                        secrets.insert(tid.clone(), pid.to_string());
                    }
                    task.provider_id = None;
                    scrubbed = true;
                }
            }
        }
        prune_terminal_creation_tasks(&mut loaded, MAX_TERMINAL_CREATION_TASKS);
        secrets.retain(|tid, _| loaded.contains_key(tid));
        if scrubbed {
            if let Err(err) = atomic_write_json(&tasks_file, &loaded) {
                tracing::warn!(path = %tasks_file.display(), error = %err, "清理历史 creation_tasks.json 密文写回失败");
            }
        }
        Self {
            db,
            llm,
            media,
            r2_media,
            tasks_file,
            tasks: Arc::new(Mutex::new(loaded)),
            task_secrets: Arc::new(Mutex::new(secrets)),
            events_tx: None,
            keepalive: crate::keepalive_tracker::WeakKeepAliveTracker::default(),
        }
    }

    pub fn with_events(
        mut self,
        events_tx: tokio::sync::broadcast::Sender<mio_model::ServerEvent>,
    ) -> Self {
        self.events_tx = Some(events_tx);
        self
    }

    pub(crate) fn with_keepalive(
        mut self,
        keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
    ) -> Self {
        self.keepalive = keepalive;
        self
    }

    fn emit_media_invalidate(&self) {
        if let Some(tx) = &self.events_tx {
            let _ = tx.send(mio_model::ServerEvent::Invalidate {
                scope: mio_model::invalidate_scopes::MEDIA.to_string(),
                id: None,
                reply_id: None,
                message: None,
                versions: None,
            });
        }
    }

    pub fn get_task(&self, task_id: &str) -> Option<CreationTaskDto> {
        self.tasks
            .lock()
            .expect("creation tasks lock poisoned")
            .get(task_id)
            .cloned()
    }

    pub fn list_tasks(&self) -> Vec<CreationTaskDto> {
        let mut out: Vec<CreationTaskDto> = self
            .tasks
            .lock()
            .expect("creation tasks lock poisoned")
            .values()
            .cloned()
            .collect();
        out.sort_by_key(|t| std::cmp::Reverse(t.updated_at));
        out
    }

    fn save_task(&self, task: CreationTaskDto) -> CreationTaskDto {
        let mut guard = self.tasks.lock().expect("creation tasks lock poisoned");
        guard.insert(task.task_id.clone(), task.clone());
        prune_terminal_creation_tasks(&mut guard, MAX_TERMINAL_CREATION_TASKS);
        if let Ok(mut secrets) = self.task_secrets.lock() {
            secrets.retain(|tid, _| {
                guard
                    .get(tid)
                    .is_some_and(|t| !is_terminal_creation_status(&t.status))
            });
        }
        if let Err(err) = atomic_write_json(&self.tasks_file, &*guard) {
            tracing::warn!(
                task_id = %task.task_id,
                path = %self.tasks_file.display(),
                error = %err,
                "持久化 creation_tasks.json 失败"
            );
        }
        task
    }

    async fn resolve_model_by_hint(
        &self,
        model_hint: Option<&str>,
        provider_hint: Option<&str>,
        preferred_type: Option<ModelType>,
    ) -> Result<(Provider, ModelInfo), String> {
        let mh = model_hint
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let ph = provider_hint
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let db = self.db.clone();
        db.run_blocking(move |d| {
            let providers = d.list_providers()?;
            let models = d.list_models(None)?;

            if let Some(mid) = &mh {
                if let Some(m) = models.iter().find(|m| m.id == *mid || m.wire_id == *mid) {
                    if let Some(p) = providers.iter().find(|p| p.id == m.provider_id) {
                        if !p.enabled {
                            return Ok(Err(format!("模型 '{}' 所属提供商 '{}' 已禁用。", m.name, p.name)));
                        }
                        return Ok(Ok((p.clone(), m.clone())));
                    }
                }
            }
            if let Some(pid) = &ph {
                if let Some(p) = providers.iter().find(|p| p.id == *pid) {
                    if !p.enabled {
                        return Ok(Err(format!("提供商 '{}' 已禁用。", p.name)));
                    }
                    if let Some(m) = models.iter().find(|m| m.provider_id == p.id) {
                        return Ok(Ok((p.clone(), m.clone())));
                    }
                    let fallback = ModelInfo {
                        id: mh.clone().unwrap_or_else(|| "default".into()),
                        wire_id: mh.clone().unwrap_or_else(|| "default".into()),
                        name: mh.clone().unwrap_or_else(|| "default".into()),
                        provider_id: p.id.clone(),
                        provider_name: p.name.clone(),
                        model_type: preferred_type.unwrap_or(ModelType::Chat),
                        input_modalities: Default::default(),
                        output_modalities: Default::default(),
                        context_tokens: 0,
                        temperature: None,
                        top_p: None,
                        thinking: None,
                        capability_config: String::new(),
                        max_output_tokens: None,
                    };
                    return Ok(Ok((p.clone(), fallback)));
                }
            }
            if let Some(pt) = preferred_type {
                for m in models.iter().filter(|m| m.model_type == pt) {
                    if let Some(p) = providers.iter().find(|p| p.id == m.provider_id && p.enabled) {
                        return Ok(Ok((p.clone(), m.clone())));
                    }
                }
            }
            for m in &models {
                if let Some(p) = providers.iter().find(|p| p.id == m.provider_id && p.enabled) {
                    return Ok(Ok((p.clone(), m.clone())));
                }
            }
            Ok(Err("未找到可用的已启用多模态/语音模型或提供商配置。".to_string()))
        })
        .await
        .map_err(|e| e.to_string())?
    }

    pub async fn run_generate_image(
        &self,
        model_id: Option<&str>,
        prompt: &str,
        size: Option<&str>,
        n: u32,
    ) -> Result<CreationTaskDto, String> {
        self.run_generate_image_for_session(model_id, prompt, size, n, None)
            .await
    }

    pub async fn run_generate_image_for_session(
        &self,
        model_id: Option<&str>,
        prompt: &str,
        size: Option<&str>,
        n: u32,
        session_id: Option<String>,
    ) -> Result<CreationTaskDto, String> {
        let (provider, model) = self
            .resolve_model_by_hint(model_id, None, Some(ModelType::Image))
            .await?;
        let generated = generate_image(
            &self.llm.traced_http(),
            &provider,
            &model.wire_id,
            prompt,
            size,
            n,
        )
        .await
        .map_err(|e| e.to_string())?;

        let mut refs = Vec::with_capacity(generated.len());
        for item in generated {
            let r2_key = format!("creations/{}", Uuid::new_v4());
            let uploaded = match self
                .r2_media
                .put_if_absent_when_enabled(&r2_key, &item.bytes, &item.mime)
                .await
            {
                Ok(ok) => ok,
                Err(err) => {
                    tracing::warn!(
                        r2_key = %r2_key,
                        error = %err,
                        "生图产出上传 R2 失败，已回落本地存储"
                    );
                    false
                }
            };
            let source = ImageCreationSource {
                mode: ImageCreationMode::Simple,
                binding_id: model.id.clone(),
                origin: ImageCreationOrigin::Toolcall,
                prompt: prompt.to_string(),
                session_id: session_id.clone(),
                operation_id: None,
            };
            let entry = self.media.publish_creation_with_r2_key(
                &item.mime,
                &item.bytes,
                source,
                uploaded.then_some(r2_key),
            )?;
            refs.push(entry.reference);
        }
        if !refs.is_empty() {
            self.emit_media_invalidate();
        }
        let now = now_epoch_ms();
        Ok(self.save_task(CreationTaskDto {
            task_id: Uuid::new_v4().to_string(),
            kind: "image".into(),
            status: "completed".into(),
            prompt: prompt.to_string(),
            media_refs: refs,
            remote_task_id: None,
            remote_base_url: None,
            provider_id: Some(provider.id),
            video_url: None,
            error: None,
            session_id,
            created_at: now,
            updated_at: now,
        }))
    }

    pub async fn submit_comfy(
        &self,
        base_url: &str,
        workflow: Value,
        vars: &HashMap<String, String>,
    ) -> Result<CreationTaskDto, String> {
        self.submit_comfy_for_session(base_url, workflow, vars, None)
            .await
    }

    pub async fn submit_comfy_for_session(
        &self,
        base_url: &str,
        workflow: Value,
        vars: &HashMap<String, String>,
        session_id: Option<String>,
    ) -> Result<CreationTaskDto, String> {
        self.submit_comfy_for_session_auth(base_url, None, workflow, &Map::new(), vars, session_id)
            .await
    }

    pub async fn submit_comfy_for_session_auth(
        &self,
        base_url: &str,
        api_key: Option<&str>,
        workflow: Value,
        typed_args: &Map<String, Value>,
        vars: &HashMap<String, String>,
        session_id: Option<String>,
    ) -> Result<CreationTaskDto, String> {
        self.submit_comfy_for_session_with_profile(
            base_url,
            api_key,
            None,
            workflow,
            typed_args,
            vars,
            session_id,
        )
        .await
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn submit_comfy_for_session_with_profile(
        &self,
        base_url: &str,
        api_key: Option<&str>,
        profile_id: Option<&str>,
        workflow: Value,
        typed_args: &Map<String, Value>,
        vars: &HashMap<String, String>,
        session_id: Option<String>,
    ) -> Result<CreationTaskDto, String> {
        let valid_base_url = validate_http_url(base_url, "base_url")?;
        let enc_key = match api_key.map(str::trim).filter(|s| !s.is_empty()) {
            Some(k) => Some(self.db.cipher().try_encrypt(k)?),
            None => None,
        };
        let compiled = compile_workflow_for_submit(&workflow, typed_args, vars)?;
        let client_id = Uuid::new_v4().to_string();
        let prompt_id = comfy_submit_prompt_auth(
            &self.llm.traced_http(),
            &valid_base_url,
            api_key,
            &compiled,
            &client_id,
        )
        .await
        .map_err(|e| e.to_string())?;
        let now = now_epoch_ms();
        let prompt_desc = vars
            .get("prompt")
            .cloned()
            .unwrap_or_else(|| "ComfyUI workflow".into());
        let task_id = Uuid::new_v4().to_string();
        if let Some(enc) = enc_key {
            self.task_secrets
                .lock()
                .expect("creation task secrets lock poisoned")
                .insert(task_id.clone(), enc);
        }
        let clean_profile_id = profile_id
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let saved = self.save_task(CreationTaskDto {
            task_id,
            kind: "comfy".into(),
            status: "running".into(),
            prompt: prompt_desc,
            media_refs: Vec::new(),
            remote_task_id: Some(prompt_id),
            remote_base_url: Some(valid_base_url),
            provider_id: clean_profile_id,
            video_url: None,
            error: None,
            session_id,
            created_at: now,
            updated_at: now,
        });
        if saved.status == "running" && tokio::runtime::Handle::try_current().is_ok() {
            let worker_lease = self.keepalive.acquire_background_job_lease();
            let svc = self.clone();
            let tid = saved.task_id.clone();
            tokio::spawn(async move {
                let _worker_lease = worker_lease;
                svc.poll_comfy_task_until_terminal(&tid).await;
                tokio::task::yield_now().await;
            });
        }
        Ok(saved)
    }

    async fn poll_comfy_task_until_terminal(&self, task_id: &str) {
        let mut consecutive_errors = 0u32;
        for attempt in 1..=180u32 {
            let delay_ms = if attempt <= 5 { 1500 } else { 3000 };
            tokio::time::sleep(std::time::Duration::from_millis(delay_ms)).await;
            let Some(cur) = self.get_task(task_id) else {
                return;
            };
            if is_terminal_creation_status(&cur.status) {
                return;
            }
            match self.poll_comfy_task(task_id).await {
                Ok(updated) => {
                    consecutive_errors = 0;
                    if is_terminal_creation_status(&updated.status) {
                        return;
                    }
                }
                Err(_) => {
                    consecutive_errors += 1;
                    if consecutive_errors >= 6 {
                        if let Some(mut cur) = self.get_task(task_id) {
                            if !is_terminal_creation_status(&cur.status) {
                                cur.status = "failed".into();
                                cur.error = Some("ComfyUI 后台轮询连续失败".into());
                                cur.updated_at = now_epoch_ms();
                                let tid = cur.task_id.clone();
                                self.save_task(cur);
                                self.emit_image_gen_invalidate(&tid);
                            }
                        }
                        return;
                    }
                }
            }
        }
    }

    fn emit_image_gen_invalidate(&self, task_id: &str) {
        if let Some(tx) = &self.events_tx {
            let _ = tx.send(mio_model::ServerEvent::Invalidate {
                scope: mio_model::invalidate_scopes::IMAGE_GEN.to_string(),
                id: Some(task_id.to_string()),
                reply_id: None,
                message: None,
                versions: None,
            });
        }
    }

    pub async fn poll_comfy_task(&self, task_id: &str) -> Result<CreationTaskDto, String> {
        let mut task = self
            .get_task(task_id)
            .ok_or_else(|| format!("任务 '{task_id}' 不存在"))?;
        if task.status == "completed" || task.status == "failed" {
            return Ok(task);
        }
        let base_url = task
            .remote_base_url
            .clone()
            .ok_or_else(|| "缺少 ComfyUI 地址".to_string())?;
        let prompt_id = task
            .remote_task_id
            .clone()
            .ok_or_else(|| "缺少 ComfyUI prompt_id".to_string())?;
        let enc_secret = self
            .task_secrets
            .lock()
            .expect("creation task secrets lock poisoned")
            .get(task_id)
            .cloned();
        let api_key = match enc_secret
            .as_deref()
            .map(|k| self.db.cipher().decrypt(k))
            .filter(|k| !k.trim().is_empty())
        {
            Some(k) => Some(k),
            None => {
                let svc = self.clone();
                let pid = task.provider_id.clone();
                let base = base_url.clone();
                tokio::task::spawn_blocking(move || {
                    svc.fallback_profile_api_key(pid.as_deref(), &base)
                })
                .await
                .ok()
                .flatten()
            }
        };

        let polled = comfy_poll_history_auth(
            &self.llm.traced_http(),
            &base_url,
            api_key.as_deref(),
            &prompt_id,
        )
        .await
        .map_err(|e| e.to_string())?;
        if polled.failed {
            task.status = "failed".into();
            task.error = polled.error;
            task.updated_at = now_epoch_ms();
            let svc = self.clone();
            let saved = tokio::task::spawn_blocking(move || svc.save_task(task))
                .await
                .map_err(|e| format!("保存 ComfyUI 任务失败：{e}"))?;
            self.emit_image_gen_invalidate(&saved.task_id);
            return Ok(saved);
        }
        if polled.done {
            let mut refs = Vec::new();
            for img in polled.images {
                let r2_key = format!("creations/{}", Uuid::new_v4());
                let uploaded = match self
                    .r2_media
                    .put_if_absent_when_enabled(&r2_key, &img.bytes, &img.mime)
                    .await
                {
                    Ok(ok) => ok,
                    Err(err) => {
                        tracing::warn!(
                            task_id = %task.task_id,
                            r2_key = %r2_key,
                            error = %err,
                            "ComfyUI 轮询产出上传 R2 失败，已回落本地存储"
                        );
                        false
                    }
                };
                let source = ImageCreationSource {
                    mode: ImageCreationMode::Advanced,
                    binding_id: task.provider_id.clone().unwrap_or_default(),
                    origin: ImageCreationOrigin::Toolcall,
                    prompt: task.prompt.clone(),
                    session_id: task.session_id.clone(),
                    operation_id: Some(task.task_id.clone()),
                };
                let media = self.media.clone();
                let mime = img.mime;
                let bytes = img.bytes;
                let r2_opt = uploaded.then_some(r2_key);
                let saved = tokio::task::spawn_blocking(move || {
                    media.publish_creation_with_r2_key(&mime, &bytes, source, r2_opt)
                })
                .await
                .map_err(|e| format!("写入 ComfyUI 媒体产物失败：{e}"))??;
                refs.push(saved.reference);
            }
            if !refs.is_empty() {
                self.emit_media_invalidate();
            }
            task.media_refs = refs;
            task.status = "completed".into();
            task.updated_at = now_epoch_ms();
            let svc = self.clone();
            let saved = tokio::task::spawn_blocking(move || svc.save_task(task))
                .await
                .map_err(|e| format!("保存 ComfyUI 任务失败：{e}"))?;
            self.emit_image_gen_invalidate(&saved.task_id);
            return Ok(saved);
        }
        Ok(task)
    }

    /// 进程重启后内存 `task_secrets` 侧表为空时，按 `task.provider_id` 回查数据库中的图片配置解密密钥，
    /// 但严格要求 `same_origin(base_url, profile.baseUrl)` 同源匹配，绝不向跨源地址外泄已保存密钥。
    fn fallback_profile_api_key(&self, profile_id: Option<&str>, base_url: &str) -> Option<String> {
        let pid = profile_id
            .map(str::trim)
            .filter(|s| !s.is_empty() && !s.starts_with("enc:v1:"))?;
        let data_dir = self
            .tasks_file
            .parent()
            .unwrap_or_else(|| std::path::Path::new("."));
        let profiles = crate::creation_profile_io::load_image_profiles_from_db(&self.db, data_dir);
        let matched = profiles.into_iter().find(|p| {
            p.profile
                .get("id")
                .and_then(Value::as_str)
                .is_some_and(|id| id == pid)
        })?;
        let profile_base_url = matched
            .profile
            .get("baseUrl")
            .and_then(Value::as_str)
            .unwrap_or("");
        if !crate::creation_workers::same_origin(base_url, profile_base_url) {
            return None;
        }
        let key = matched.api_key.trim();
        (!key.is_empty()).then(|| key.to_string())
    }
}

fn is_terminal_creation_status(status: &str) -> bool {
    matches!(
        status.trim().to_ascii_uppercase().as_str(),
        "COMPLETED" | "DONE" | "FAILED" | "ERROR" | "CANCELLED" | "CANCELED"
    )
}

fn prune_terminal_creation_tasks(
    map: &mut HashMap<String, CreationTaskDto>,
    max_terminal: usize,
) {
    let mut terminal: Vec<(String, i64)> = map
        .iter()
        .filter(|(_, t)| is_terminal_creation_status(&t.status))
        .map(|(k, t)| (k.clone(), t.updated_at))
        .collect();
    if terminal.len() <= max_terminal {
        return;
    }
    terminal.sort_by_key(|(_, ts)| *ts);
    let excess = terminal.len() - max_terminal;
    for (id, _) in terminal.into_iter().take(excess) {
        map.remove(&id);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_task(id: &str, status: &str, updated_at: i64) -> CreationTaskDto {
        CreationTaskDto {
            task_id: id.into(),
            kind: "image".into(),
            status: status.into(),
            prompt: "p".into(),
            media_refs: Vec::new(),
            remote_task_id: None,
            remote_base_url: None,
            provider_id: None,
            video_url: None,
            error: None,
            session_id: None,
            created_at: updated_at,
            updated_at,
        }
    }

    #[test]
    fn prune_terminal_tasks_evicts_oldest_terminal_but_preserves_active() {
        let mut map = HashMap::new();
        map.insert("active-1".into(), make_task("active-1", "RUNNING", 1));
        for i in 0..5 {
            let id = format!("done-{i}");
            map.insert(id.clone(), make_task(&id, "COMPLETED", 100 + i));
        }
        prune_terminal_creation_tasks(&mut map, 2);
        assert!(map.contains_key("active-1"), "活跃任务绝不可被淘汰");
        assert_eq!(map.len(), 3);
        assert!(map.contains_key("done-3") && map.contains_key("done-4"));
        assert!(!map.contains_key("done-0") && !map.contains_key("done-1") && !map.contains_key("done-2"));
    }
}
