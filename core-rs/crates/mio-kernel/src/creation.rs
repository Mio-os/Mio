//! 多模态创作与语音服务（生图 / ComfyUI / 视频任务 / ASR / TTS）及对应 3 个 AI 工具
//! （`generate_image`、`generate_image_advanced`、`get_image_task`）。

use crate::creation_profiles::CreationProfileStore;
use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use crate::runner::now_epoch_ms;
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::comfy_graph::compile_workflow_for_submit;
use mio_llm::multimodal::{
    comfy_poll_history_auth, comfy_submit_prompt_auth, generate_image,
};
use mio_llm::{LlmClient, ToolDefinition};
use mio_model::{
    ImageCreationMode, ImageCreationOrigin, ImageCreationSource, ModelInfo, ModelType, Provider,
    ToolAccess,
};
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use uuid::Uuid;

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
    db: MioDb,
    llm: LlmClient,
    media: MediaStore,
    r2_media: R2MediaStore,
    tasks_file: PathBuf,
    tasks: Arc<Mutex<HashMap<String, CreationTaskDto>>>,
    events_tx: Option<tokio::sync::broadcast::Sender<mio_model::ServerEvent>>,
}

impl CreationService {
    pub fn open(
        db: MioDb,
        llm: LlmClient,
        media: MediaStore,
        r2_media: R2MediaStore,
        tasks_file: PathBuf,
    ) -> Self {
        let mut loaded: HashMap<String, CreationTaskDto> = fs::read_to_string(&tasks_file)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        prune_terminal_creation_tasks(&mut loaded, MAX_TERMINAL_CREATION_TASKS);
        Self {
            db,
            llm,
            media,
            r2_media,
            tasks_file,
            tasks: Arc::new(Mutex::new(loaded)),
            events_tx: None,
        }
    }

    pub fn with_events(
        mut self,
        events_tx: tokio::sync::broadcast::Sender<mio_model::ServerEvent>,
    ) -> Self {
        self.events_tx = Some(events_tx);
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

    fn save_task(&self, task: CreationTaskDto) -> CreationTaskDto {
        let mut guard = self.tasks.lock().expect("creation tasks lock poisoned");
        guard.insert(task.task_id.clone(), task.clone());
        prune_terminal_creation_tasks(&mut guard, MAX_TERMINAL_CREATION_TASKS);
        if let Some(parent) = self.tasks_file.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if let Ok(json) = serde_json::to_string_pretty(&*guard) {
            let _ = fs::write(&self.tasks_file, json);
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
            let uploaded = self
                .r2_media
                .put_if_absent_when_enabled(&r2_key, &item.bytes, &item.mime)
                .await
                .unwrap_or(false);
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
        let compiled = compile_workflow_for_submit(&workflow, typed_args, vars)?;
        let client_id = Uuid::new_v4().to_string();
        let prompt_id = comfy_submit_prompt_auth(
            &self.llm.traced_http(),
            base_url,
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
        let enc_key = api_key
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|k| self.db.cipher().encrypt(k));
        Ok(self.save_task(CreationTaskDto {
            task_id: Uuid::new_v4().to_string(),
            kind: "comfy".into(),
            status: "running".into(),
            prompt: prompt_desc,
            media_refs: Vec::new(),
            remote_task_id: Some(prompt_id),
            remote_base_url: Some(base_url.to_string()),
            provider_id: enc_key,
            video_url: None,
            error: None,
            session_id,
            created_at: now,
            updated_at: now,
        }))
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
        let api_key = task
            .provider_id
            .as_deref()
            .map(|k| self.db.cipher().decrypt(k))
            .filter(|k| !k.trim().is_empty());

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
            return Ok(self.save_task(task));
        }
        if polled.done {
            let mut refs = Vec::new();
            for img in polled.images {
                let r2_key = format!("creations/{}", Uuid::new_v4());
                let uploaded = self
                    .r2_media
                    .put_if_absent_when_enabled(&r2_key, &img.bytes, &img.mime)
                    .await
                    .unwrap_or(false);
                let source = ImageCreationSource {
                    mode: ImageCreationMode::Advanced,
                    binding_id: task.provider_id.clone().unwrap_or_default(),
                    origin: ImageCreationOrigin::Toolcall,
                    prompt: task.prompt.clone(),
                    session_id: None,
                    operation_id: Some(task.task_id.clone()),
                };
                let saved = self.media.publish_creation_with_r2_key(
                    &img.mime,
                    &img.bytes,
                    source,
                    uploaded.then_some(r2_key),
                )?;
                refs.push(saved.reference);
            }
            if !refs.is_empty() {
                self.emit_media_invalidate();
            }
            task.media_refs = refs;
            task.status = "completed".into();
            task.updated_at = now_epoch_ms();
            return Ok(self.save_task(task));
        }
        Ok(task)
    }
}

// ── 3 个多模态生图 AI 工具注册（1:1 对齐 JVM）──────────────────────────────────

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
        let n = mio_tools::opt_positive_u64(args, "n")
            .unwrap_or(1)
            .clamp(1, 4) as u32;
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
            description: "向 ComfyUI 提交画布或 API 工作流（支持直接传 profile_id 复用已保存高级绘图配置与密钥，或传 base_url + workflow），返回任务 ID 供 get_image_task 轮询。".into(),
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
        let Some(base_url) = base_url else {
            return ToolResult::err("缺少参数 base_url，且未找到可用的已保存高级绘图配置。");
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
        let api_key = profile_access
            .as_ref()
            .map(|a| a.api_key.trim().to_string())
            .filter(|k| !k.is_empty());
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
            .submit_comfy_for_session_auth(
                &base_url,
                api_key.as_deref(),
                workflow,
                &typed_args,
                &vars,
                owner,
            )
            .await
        {
            Ok(task) => ToolResult::ok(
                serde_json::to_string_pretty(&task).unwrap_or(task.task_id),
            ),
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
