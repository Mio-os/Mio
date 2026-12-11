//! 多模态创作与语音服务（生图 / ComfyUI / 视频任务 / ASR / TTS）及对应 4 个 AI 工具
//! （`generate_image`、`generate_image_advanced`、`get_image_task`、`read_image`）。

use crate::media::MediaStore;
use crate::runner::now_epoch_ms;
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::multimodal::{
    comfy_poll_history, comfy_submit_prompt, detect_image_mime, generate_image,
    inject_comfy_placeholders, poll_video_task, submit_video_task, synthesize_speech,
    transcribe_audio,
};
use mio_llm::{LlmClient, ToolDefinition};
use mio_model::{ModelInfo, ModelType, Provider, ToolAccess};
use mio_tools::{resolve_safe_path, Tool, ToolCallContext, ToolRegistry, ToolResult};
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
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Clone)]
pub struct CreationService {
    db: MioDb,
    llm: LlmClient,
    media: MediaStore,
    tasks_file: PathBuf,
    tasks: Arc<Mutex<HashMap<String, CreationTaskDto>>>,
}

impl CreationService {
    pub fn open(db: MioDb, llm: LlmClient, media: MediaStore, tasks_file: PathBuf) -> Self {
        let loaded: HashMap<String, CreationTaskDto> = fs::read_to_string(&tasks_file)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            db,
            llm,
            media,
            tasks_file,
            tasks: Arc::new(Mutex::new(loaded)),
        }
    }

    pub fn list_tasks(&self, kind_filter: Option<&str>) -> Vec<CreationTaskDto> {
        let mut out: Vec<CreationTaskDto> = self
            .tasks
            .lock()
            .expect("creation tasks lock poisoned")
            .values()
            .filter(|t| kind_filter.is_none_or(|k| t.kind == k))
            .cloned()
            .collect();
        out.sort_by_key(|t| std::cmp::Reverse(t.created_at));
        out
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
                        return Ok(Ok((p.clone(), m.clone())));
                    }
                }
            }
            if let Some(pid) = &ph {
                if let Some(p) = providers.iter().find(|p| p.id == *pid) {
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
                if let Some(m) = models.iter().find(|m| m.model_type == pt) {
                    if let Some(p) = providers.iter().find(|p| p.id == m.provider_id) {
                        return Ok(Ok((p.clone(), m.clone())));
                    }
                }
            }
            if let Some(m) = models.first() {
                if let Some(p) = providers.iter().find(|p| p.id == m.provider_id) {
                    return Ok(Ok((p.clone(), m.clone())));
                }
            }
            Ok(Err("未找到可用的多模态/语音模型或提供商配置。".to_string()))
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
        let (provider, model) = self
            .resolve_model_by_hint(model_id, None, Some(ModelType::Image))
            .await?;
        let generated = generate_image(
            self.llm.http_client(),
            &provider,
            &model.wire_id,
            prompt,
            size,
            n,
        )
        .await
        .map_err(|e| e.to_string())?;

        let mut refs = Vec::with_capacity(generated.len());
        for (idx, item) in generated.into_iter().enumerate() {
            let entry = self
                .media
                .upload(&format!("gen_{idx}.png"), &item.mime, &item.bytes)?;
            refs.push(entry.reference);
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
            created_at: now,
            updated_at: now,
        }))
    }

    pub async fn submit_comfy(
        &self,
        base_url: &str,
        mut workflow: Value,
        vars: &HashMap<String, String>,
    ) -> Result<CreationTaskDto, String> {
        inject_comfy_placeholders(&mut workflow, vars);
        let client_id = Uuid::new_v4().to_string();
        let prompt_id =
            comfy_submit_prompt(self.llm.http_client(), base_url, &workflow, &client_id)
                .await
                .map_err(|e| e.to_string())?;
        let now = now_epoch_ms();
        let prompt_desc = vars
            .get("prompt")
            .cloned()
            .unwrap_or_else(|| "ComfyUI workflow".into());
        Ok(self.save_task(CreationTaskDto {
            task_id: Uuid::new_v4().to_string(),
            kind: "comfy".into(),
            status: "running".into(),
            prompt: prompt_desc,
            media_refs: Vec::new(),
            remote_task_id: Some(prompt_id),
            remote_base_url: Some(base_url.to_string()),
            provider_id: None,
            video_url: None,
            error: None,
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

        let polled = comfy_poll_history(self.llm.http_client(), &base_url, &prompt_id)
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
                let saved = self.media.upload(&img.filename, &img.mime, &img.bytes)?;
                refs.push(saved.reference);
            }
            task.media_refs = refs;
            task.status = "completed".into();
            task.updated_at = now_epoch_ms();
            return Ok(self.save_task(task));
        }
        Ok(task)
    }

    pub async fn submit_video(
        &self,
        model_id: Option<&str>,
        prompt: &str,
        image_url: Option<&str>,
        duration_sec: Option<u32>,
    ) -> Result<CreationTaskDto, String> {
        let (provider, model) = self
            .resolve_model_by_hint(model_id, None, Some(ModelType::Video))
            .await?;
        let res = submit_video_task(
            self.llm.http_client(),
            &provider,
            &model.wire_id,
            prompt,
            image_url,
            duration_sec,
        )
        .await
        .map_err(|e| e.to_string())?;
        let now = now_epoch_ms();
        Ok(self.save_task(CreationTaskDto {
            task_id: Uuid::new_v4().to_string(),
            kind: "video".into(),
            status: normalize_task_status(&res.status),
            prompt: prompt.to_string(),
            media_refs: Vec::new(),
            remote_task_id: Some(res.remote_task_id),
            remote_base_url: Some(provider.base_url),
            provider_id: Some(provider.id),
            video_url: res.video_url,
            error: res.error,
            created_at: now,
            updated_at: now,
        }))
    }

    pub async fn poll_video(&self, task_id: &str) -> Result<CreationTaskDto, String> {
        let mut task = self
            .get_task(task_id)
            .ok_or_else(|| format!("视频任务 '{task_id}' 不存在"))?;
        if task.status == "completed" || task.status == "failed" {
            return Ok(task);
        }
        let remote_id = task
            .remote_task_id
            .clone()
            .ok_or_else(|| "缺少远端视频任务 ID".to_string())?;
        let pid = task.provider_id.clone();
        let provider = self
            .db
            .run_blocking(move |d| {
                let list = d.list_providers()?;
                Ok(pid
                    .and_then(|id| list.iter().find(|p| p.id == id).cloned())
                    .or_else(|| list.into_iter().next()))
            })
            .await
            .map_err(|e| e.to_string())?
            .ok_or_else(|| "缺少视频生成提供商配置".to_string())?;

        let polled = poll_video_task(self.llm.http_client(), &provider, &remote_id)
            .await
            .map_err(|e| e.to_string())?;
        task.status = normalize_task_status(&polled.status);
        if polled.video_url.is_some() {
            task.video_url = polled.video_url;
        }
        if polled.error.is_some() {
            task.error = polled.error;
        }
        task.updated_at = now_epoch_ms();
        Ok(self.save_task(task))
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn voice_asr(
        &self,
        provider_id: Option<&str>,
        model_id: Option<&str>,
        audio_bytes: &[u8],
        file_name: &str,
        mime: &str,
        language: Option<&str>,
        prompt: Option<&str>,
    ) -> Result<String, String> {
        let (provider, model) = self
            .resolve_model_by_hint(model_id, provider_id, Some(ModelType::Asr))
            .await?;
        transcribe_audio(
            self.llm.http_client(),
            &provider,
            &model.wire_id,
            audio_bytes,
            file_name,
            mime,
            language,
            prompt,
        )
        .await
        .map_err(|e| e.to_string())
    }

    pub async fn voice_tts(
        &self,
        provider_id: Option<&str>,
        model_id: Option<&str>,
        text: &str,
        voice: &str,
        format: &str,
    ) -> Result<(Vec<u8>, String), String> {
        let (provider, model) = self
            .resolve_model_by_hint(model_id, provider_id, Some(ModelType::Tts))
            .await?;
        synthesize_speech(
            self.llm.http_client(),
            &provider,
            &model.wire_id,
            text,
            voice,
            format,
        )
        .await
        .map_err(|e| e.to_string())
    }
}

fn normalize_task_status(raw: &str) -> String {
    match raw.trim().to_ascii_lowercase().as_str() {
        "succeeded" | "completed" | "success" | "done" => "completed".into(),
        "failed" | "error" | "cancelled" => "failed".into(),
        "queued" | "pending" => "queued".into(),
        _ => "running".into(),
    }
}

// ── 4 个多模态 AI 工具注册 ────────────────────────────────────────────────────

pub fn register_creation_tools(
    registry: &mut ToolRegistry,
    creation: CreationService,
    media: MediaStore,
) {
    registry.register(Arc::new(GenerateImageTool {
        creation: creation.clone(),
    }));
    registry.register(Arc::new(GenerateImageAdvancedTool {
        creation: creation.clone(),
    }));
    registry.register(Arc::new(GetImageTaskTool { creation }));
    registry.register(Arc::new(ReadImageTool { media }));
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

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(prompt) = args
            .get("prompt")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 prompt。");
        };
        let model_id = args.get("model_id").and_then(Value::as_str);
        let size = args.get("size").and_then(Value::as_str);
        let n = args.get("n").and_then(Value::as_u64).unwrap_or(1) as u32;
        match self
            .creation
            .run_generate_image(model_id, prompt, size, n)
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
            description: "向 ComfyUI 提交自定义节点工作流（自动注入 {{prompt}}/{{seed}} 等占位符），返回任务 ID 供 get_image_task 轮询。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "base_url": { "type": "string", "description": "ComfyUI 服务地址，如 http://127.0.0.1:8188" },
                    "workflow": { "type": "object", "description": "ComfyUI API 格式工作流 JSON" },
                    "variables": { "type": "object", "description": "占位符替换表（键值字符串）" }
                },
                "required": ["base_url", "workflow"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let Some(base_url) = args
            .get("base_url")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 base_url。");
        };
        let Some(workflow) = args.get("workflow").cloned() else {
            return ToolResult::err("缺少参数 workflow。");
        };
        let mut vars = HashMap::new();
        if let Some(obj) = args.get("variables").and_then(Value::as_object) {
            for (k, v) in obj {
                let s = v
                    .as_str()
                    .map(ToOwned::to_owned)
                    .unwrap_or_else(|| v.to_string());
                vars.insert(k.clone(), s);
            }
        }
        match self.creation.submit_comfy(base_url, workflow, &vars).await {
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

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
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
        let updated = match existing.kind.as_str() {
            "comfy" => self.creation.poll_comfy_task(task_id).await,
            "video" => self.creation.poll_video(task_id).await,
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

pub struct ReadImageTool {
    media: MediaStore,
}

#[async_trait]
impl Tool for ReadImageTool {
    fn name(&self) -> &str {
        "read_image"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取工作区图片文件或本地媒体库图片引用的元信息（MIME、大小与像素尺寸）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "工作区相对路径或媒体引用 ID（如 media_xxx.png）" }
                },
                "required": ["path"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw) = args
            .get("path")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        else {
            return ToolResult::err("缺少参数 path。");
        };
        let (bytes, mime, label) = if let Some((meta, file_path)) = self.media.get(raw.trim()) {
            match fs::read(&file_path) {
                Ok(b) => (b, meta.mime, meta.reference),
                Err(e) => return ToolResult::err(format!("读取媒体失败：{e}")),
            }
        } else {
            match resolve_safe_path(&ctx.workspace_root, raw) {
                Ok(p) => match fs::read(&p) {
                    Ok(b) => {
                        let m = detect_image_mime(&b).to_string();
                        (b, m, raw.to_string())
                    }
                    Err(e) => return ToolResult::err(format!("读取工作区图片失败：{e}")),
                },
                Err(e) => return ToolResult::err(e),
            }
        };
        let dims = probe_png_dims(&bytes);
        ToolResult::ok(
            serde_json::to_string_pretty(&json!({
                "source": label,
                "mime": mime,
                "sizeBytes": bytes.len(),
                "width": dims.map(|(w, _)| w),
                "height": dims.map(|(_, h)| h),
            }))
            .unwrap_or_default(),
        )
    }
}

fn probe_png_dims(bytes: &[u8]) -> Option<(u32, u32)> {
    if bytes.len() >= 24 && bytes.starts_with(&[0x89, 0x50, 0x4E, 0x47]) {
        let w = u32::from_be_bytes([bytes[16], bytes[17], bytes[18], bytes[19]]);
        let h = u32::from_be_bytes([bytes[20], bytes[21], bytes[22], bytes[23]]);
        return Some((w, h));
    }
    None
}
