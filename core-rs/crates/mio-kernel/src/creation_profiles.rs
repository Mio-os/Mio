//! 语音与创作库配置及任务存储（严格对齐 JVM `VoiceAndCreationRoutes.kt` 全部 33 个路由）。

use crate::creation_http::{
    fetch_gemini_voices, generate_advanced_image_http, replicate_gemini_voice_http,
    verify_comfy_node_classes, GeminiReplicateError,
};
use crate::creation_profile_io::{
    encode_flat_media_profile, load_image_profiles_from_db, load_video_profiles_from_db,
    validate_and_extract_media_profile_id, validate_voice_profiles,
};
use crate::creation_workers::{
    prune_comfy_history, prune_video_history, save_comfy_meta, spawn_comfy_job_worker,
    spawn_video_worker, ComfyWorkerDeps, VideoWorkerDeps, MAX_TERMINAL_CREATION_HISTORY,
};
use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use crate::runner::now_epoch_ms;
use mio_db::MioDb;
use mio_llm::comfy_graph::compile_workflow_for_submit;
use mio_llm::multimodal::{comfy_submit_prompt_auth, generate_image};
use mio_llm::voice_asr::transcribe_asr_protocol;
use mio_llm::voice_tts::{stream_tts_pcm_protocol, synthesize_tts_protocol};
use mio_llm::LlmClient;
use mio_model::{
    AdvancedImageAccessDto, ComfyImageJobDto, ComfyImageJobSubmitDto, GeminiVoiceDto, Provider,
    ServerEvent, VideoAccessDto, VideoSubmitDto, VideoTaskDto,
};
use serde_json::{Map, Value};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 持久化 ComfyUI 任务元数据：`(base_url, enc_api_key, binding_id, prompt_text)`。
type ComfyJobMetaMap = HashMap<String, (String, String, String, String)>;

#[derive(Clone)]
pub struct CreationProfileStore {
    root: PathBuf,
    videos_dir: PathBuf,
    db: MioDb,
    llm: LlmClient,
    media: MediaStore,
    r2_media: R2MediaStore,
    events_tx: broadcast::Sender<ServerEvent>,
    voice_profiles: Arc<Mutex<Vec<Value>>>,
    image_profiles: Arc<Mutex<Vec<AdvancedImageAccessDto>>>,
    video_profiles: Arc<Mutex<Vec<VideoAccessDto>>>,
    comfy_jobs: Arc<Mutex<Vec<ComfyImageJobDto>>>,
    comfy_meta: Arc<Mutex<ComfyJobMetaMap>>,
    video_tasks: Arc<Mutex<Vec<VideoTaskDto>>>,
    video_cancels: Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    comfy_cancels: Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    media_codec: Option<Arc<dyn mio_tools::HostMediaCodecBackend>>,
}

impl CreationProfileStore {
    pub fn open(
        data_dir: &Path,
        db: MioDb,
        llm: LlmClient,
        media: MediaStore,
        r2_media: R2MediaStore,
        events_tx: broadcast::Sender<ServerEvent>,
    ) -> Self {
        let root = data_dir.join("creation");
        let videos_dir = root.join("videos");
        let _ = fs::create_dir_all(&videos_dir);
        let voice_profiles = db.list_voice_profiles().unwrap_or_default();
        let image_profiles = load_image_profiles_from_db(&db, data_dir);
        let video_profiles = load_video_profiles_from_db(&db, data_dir);
        let mut video_tasks = db.list_video_tasks().unwrap_or_default();
        prune_video_history(&mut video_tasks, MAX_TERMINAL_CREATION_HISTORY);
        let mut comfy_jobs: Vec<ComfyImageJobDto> = load_json(&root.join("comfy_jobs.json"));
        let mut comfy_meta: ComfyJobMetaMap = load_json(&root.join("comfy_jobs_meta.json"));
        prune_comfy_history(&mut comfy_jobs, &mut comfy_meta, MAX_TERMINAL_CREATION_HISTORY);
        Self {
            voice_profiles: Arc::new(Mutex::new(voice_profiles)),
            image_profiles: Arc::new(Mutex::new(image_profiles)),
            video_profiles: Arc::new(Mutex::new(video_profiles)),
            comfy_jobs: Arc::new(Mutex::new(comfy_jobs)),
            comfy_meta: Arc::new(Mutex::new(comfy_meta)),
            video_tasks: Arc::new(Mutex::new(video_tasks)),
            video_cancels: Arc::new(Mutex::new(HashMap::new())),
            comfy_cancels: Arc::new(Mutex::new(HashMap::new())),
            media_codec: None,
            root,
            videos_dir,
            db,
            llm,
            media,
            r2_media,
            events_tx,
        }
    }

    pub fn with_media_codec(
        mut self,
        codec: Option<Arc<dyn mio_tools::HostMediaCodecBackend>>,
    ) -> Self {
        self.media_codec = codec;
        self
    }

    // ── Voice Profiles & Operations ───────────────────────────────────────────

    pub fn list_voice_profiles(&self) -> Vec<Value> {
        self.voice_profiles.lock().unwrap().clone()
    }

    pub fn save_voice_profiles(&self, profiles: Vec<Value>) -> Result<(), String> {
        validate_voice_profiles(&profiles)?;
        self.db
            .replace_voice_profiles(&profiles)
            .map_err(|e| e.to_string())?;
        let reloaded = self.db.list_voice_profiles().unwrap_or(profiles);
        let mut g = self.voice_profiles.lock().unwrap();
        *g = reloaded;
        Ok(())
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn transcribe_asr(
        &self,
        provider: &Provider,
        model_name: &str,
        audio_bytes: &[u8],
        file_name: &str,
        language: &str,
        prompt: &str,
        protocol: &str,
    ) -> Result<String, String> {
        transcribe_asr_protocol(
            &self.llm.traced_http(),
            provider,
            protocol,
            model_name,
            audio_bytes,
            file_name,
            language,
            prompt,
        )
        .await
    }

    #[allow(clippy::too_many_arguments)]
    pub async fn synthesize_tts(
        &self,
        provider: &Provider,
        model_name: &str,
        voice: &str,
        text: &str,
        format: &str,
        protocol: &str,
        instruction: &str,
    ) -> Result<Vec<u8>, String> {
        synthesize_tts_protocol(
            &self.llm.traced_http(),
            provider,
            protocol,
            model_name,
            voice,
            text,
            format,
            instruction,
        )
        .await
    }

    pub async fn stream_tts_pcm(
        &self,
        provider: &Provider,
        model_name: &str,
        voice: &str,
        text: &str,
        protocol: &str,
        instruction: &str,
    ) -> Result<tokio::sync::mpsc::Receiver<Result<Vec<u8>, String>>, String> {
        stream_tts_pcm_protocol(
            &self.llm.traced_http(),
            provider,
            protocol,
            model_name,
            voice,
            text,
            instruction,
        )
        .await
    }

    pub async fn list_gemini_voices(&self, profile: &Value) -> Result<Vec<GeminiVoiceDto>, String> {
        fetch_gemini_voices(&self.llm.traced_http(), profile).await
    }

    pub async fn replicate_gemini_voice(
        &self,
        profile: &Value,
        name: &str,
        sample_bytes: &[u8],
        consent_bytes: &[u8],
    ) -> Result<GeminiVoiceDto, GeminiReplicateError> {
        replicate_gemini_voice_http(
            &self.llm.traced_http(),
            profile,
            name,
            sample_bytes,
            consent_bytes,
        )
        .await
    }

    // ── Image Profiles & Generation ───────────────────────────────────────────

    pub fn list_image_profiles(&self) -> Vec<Value> {
        self.image_profiles
            .lock()
            .unwrap()
            .iter()
            .map(|a| a.profile.clone())
            .collect()
    }

    pub fn get_image_profile_access(&self, id: &str) -> Option<AdvancedImageAccessDto> {
        self.image_profiles
            .lock()
            .unwrap()
            .iter()
            .find(|a| profile_id(&a.profile) == id)
            .cloned()
    }

    pub fn save_image_profile(&self, access: AdvancedImageAccessDto) -> Result<(), String> {
        let id = validate_and_extract_media_profile_id(&access.profile, "图像渠道")?;
        let payload = encode_flat_media_profile(&self.db, &access.profile, &access.api_key)?;
        self.db
            .upsert_media_profile(&id, "IMAGE", &payload)
            .map_err(|e| e.to_string())?;
        let mut g = self.image_profiles.lock().unwrap();
        if let Some(existing) = g.iter_mut().find(|a| profile_id(&a.profile) == id) {
            *existing = access;
        } else {
            g.push(access);
        }
        Ok(())
    }

    pub fn delete_image_profile(&self, id: &str) -> Result<(), String> {
        self.db
            .delete_media_profile_of_kind(id, "IMAGE")
            .map_err(|e| e.to_string())?;
        let mut g = self.image_profiles.lock().unwrap();
        g.retain(|a| profile_id(&a.profile) != id);
        Ok(())
    }

    pub async fn generate_simple_image_bytes(
        &self,
        provider: &Provider,
        model_name: &str,
        prompt: &str,
    ) -> Result<Vec<u8>, String> {
        let imgs = generate_image(&self.llm.traced_http(), provider, model_name, prompt, None, 1)
            .await
            .map_err(|e| e.to_string())?;
        let first = imgs
            .into_iter()
            .next()
            .ok_or_else(|| "上游未返回图片数据".to_string())?;
        Ok(first.bytes)
    }

    pub async fn generate_advanced_image_bytes(
        &self,
        profile: &Value,
        api_key: &str,
        prompt: &str,
        aspect_ratio: &str,
    ) -> Result<Vec<u8>, String> {
        generate_advanced_image_http(&self.llm.traced_http(), profile, api_key, prompt, aspect_ratio)
            .await
    }

    // ── ComfyUI Definitions / Verify / Jobs ───────────────────────────────────

    pub async fn fetch_comfy_definitions(&self, base: &str, key: &str) -> Result<Map<String, Value>, String> {
        let url = format!("{}/object_info", base.trim().trim_end_matches('/'));
        let mut req = self.llm.traced_http().get(&url).timeout(Duration::from_secs(20));
        if !key.trim().is_empty() {
            req = req.bearer_auth(key.trim());
        }
        let resp = req.send().await.map_err(|e| format!("连接 ComfyUI 失败：{e}"))?;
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
        if base.trim().is_empty() {
            return Err("ComfyUI 地址不能为空".to_string());
        }
        let defs = self.fetch_comfy_definitions(base, key).await?;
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

    pub async fn submit_comfy_job(&self, req: ComfyImageJobSubmitDto) -> Result<ComfyImageJobDto, String> {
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
        let api_key = binding_access
            .as_ref()
            .map(|a| a.api_key.as_str())
            .filter(|s| !s.trim().is_empty())
            .or_else(|| {
                req.offer
                    .as_ref()
                    .and_then(|o| o.get("apiKey").and_then(Value::as_str))
            })
            .or_else(|| req.source.get("apiKey").and_then(Value::as_str))
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let base_url = req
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
            .trim()
            .to_string();
        if base_url.is_empty() {
            return Err("缺少 ComfyUI 服务地址（baseUrl）".to_string());
        }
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
        {
            let enc_key = api_key.as_deref().map(|k| self.db.cipher().encrypt(k)).unwrap_or_default();
            let mut g = self.comfy_jobs.lock().unwrap();
            let mut m = self.comfy_meta.lock().unwrap();
            g.insert(0, job.clone());
            m.insert(pid.clone(), (base_url.clone(), enc_key, binding_id.clone(), prompt_text.clone()));
            prune_comfy_history(&mut g, &mut m, MAX_TERMINAL_CREATION_HISTORY);
            let _ = save_json(&self.root.join("comfy_jobs.json"), &*g);
            save_comfy_meta(&self.root.join("comfy_jobs_meta.json"), &m);
        }
        let cancel = Arc::new(CancellationToken::new());
        self.comfy_cancels
            .lock()
            .unwrap()
            .insert(pid.clone(), cancel.clone());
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
        let Some((base_url, enc_key, binding_id, prompt_text)) = meta else {
            return;
        };
        if base_url.trim().is_empty() {
            return;
        }
        let should_spawn = {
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
                let _ = save_json(&self.root.join("comfy_jobs.json"), &*g);
            }
            ok
        };
        if !should_spawn {
            return;
        }
        let api_key = (!enc_key.trim().is_empty()).then(|| self.db.cipher().decrypt(&enc_key));
        let cancel = Arc::new(CancellationToken::new());
        if let Some(prev) = self
            .comfy_cancels
            .lock()
            .unwrap()
            .insert(id.to_string(), cancel.clone())
        {
            prev.cancel();
        }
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

    fn comfy_worker_deps(&self) -> ComfyWorkerDeps {
        ComfyWorkerDeps {
            root: self.root.clone(),
            llm: self.llm.clone(),
            media: self.media.clone(),
            r2_media: self.r2_media.clone(),
            comfy_jobs: self.comfy_jobs.clone(),
            cancels: self.comfy_cancels.clone(),
            events_tx: self.events_tx.clone(),
        }
    }

    fn video_worker_deps(&self) -> VideoWorkerDeps {
        VideoWorkerDeps {
            db: self.db.clone(),
            llm: self.llm.clone(),
            videos_dir: self.videos_dir.clone(),
            video_tasks: self.video_tasks.clone(),
            cancels: self.video_cancels.clone(),
            events_tx: self.events_tx.clone(),
            media_codec: self.media_codec.clone(),
        }
    }

    // ── Video Profiles & Tasks ────────────────────────────────────────────────

    pub fn list_video_profiles(&self) -> Vec<Value> {
        self.video_profiles
            .lock()
            .unwrap()
            .iter()
            .map(|a| a.profile.clone())
            .collect()
    }

    pub fn get_video_profile_access(&self, id: &str) -> Option<VideoAccessDto> {
        self.video_profiles
            .lock()
            .unwrap()
            .iter()
            .find(|a| profile_id(&a.profile) == id)
            .cloned()
    }

    pub fn save_video_profile(&self, access: VideoAccessDto) -> Result<(), String> {
        let id = validate_and_extract_media_profile_id(&access.profile, "视频渠道")?;
        let payload = encode_flat_media_profile(&self.db, &access.profile, &access.api_key)?;
        self.db
            .upsert_media_profile(&id, "VIDEO", &payload)
            .map_err(|e| e.to_string())?;
        let mut g = self.video_profiles.lock().unwrap();
        if let Some(existing) = g.iter_mut().find(|a| profile_id(&a.profile) == id) {
            *existing = access;
        } else {
            g.push(access);
        }
        Ok(())
    }

    pub fn delete_video_profile(&self, id: &str) -> Result<(), String> {
        self.db
            .delete_media_profile_of_kind(id, "VIDEO")
            .map_err(|e| e.to_string())?;
        let mut g = self.video_profiles.lock().unwrap();
        g.retain(|a| profile_id(&a.profile) != id);
        Ok(())
    }

    pub fn video_profile_workflow(&self, profile_id_str: &str) -> Option<Value> {
        let access = self.get_video_profile_access(profile_id_str)?;
        access
            .profile
            .get("workflow")
            .or_else(|| access.profile.get("graph"))
            .cloned()
    }

    pub fn video_profile_offer(&self, profile_id_str: &str) -> Option<Value> {
        let access = self.get_video_profile_access(profile_id_str)?;
        if let Some(existing) = access.profile.get("offer") {
            return Some(existing.clone());
        }
        let graph = access
            .profile
            .get("workflow")
            .or_else(|| access.profile.get("graph"))?
            .clone();
        let base_url = access
            .profile
            .get("baseUrl")
            .and_then(Value::as_str)
            .unwrap_or("");
        Some(serde_json::json!({
            "profileId": profile_id_str,
            "baseUrl": base_url,
            "graph": graph,
        }))
    }

    pub fn list_video_tasks(&self) -> Vec<VideoTaskDto> {
        self.video_tasks.lock().unwrap().clone()
    }

    pub fn get_video_task(&self, id: &str) -> Option<VideoTaskDto> {
        self.video_tasks
            .lock()
            .unwrap()
            .iter()
            .find(|t| t.id == id)
            .cloned()
    }

    pub fn find_video_task(&self, id: &str, owner: &str) -> Option<VideoTaskDto> {
        self.video_tasks
            .lock()
            .unwrap()
            .iter()
            .find(|t| t.id == id && (owner.trim().is_empty() || t.owner == owner))
            .cloned()
    }

    pub fn submit_video_task(&self, req: VideoSubmitDto) -> Result<VideoTaskDto, String> {
        let Some(access) = self.get_video_profile_access(&req.profile_id) else {
            return Err(format!("视频配置 '{}' 不存在", req.profile_id));
        };
        let profile_name = access
            .profile
            .get("name")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .map(ToString::to_string)
            .unwrap_or_else(|| req.profile_id.clone());
        let duration_sec = req
            .arguments
            .as_ref()
            .and_then(|a| a.get("duration").or_else(|| a.get("durationSec")))
            .and_then(Value::as_u64)
            .map(|n| n as u32)
            .or_else(|| {
                access
                    .profile
                    .get("duration")
                    .or_else(|| access.profile.get("durationSec"))
                    .and_then(Value::as_u64)
                    .map(|n| n as u32)
            });
        let image_url = req
            .arguments
            .as_ref()
            .and_then(|a| a.get("imageUrl").or_else(|| a.get("image_url")))
            .and_then(Value::as_str)
            .map(ToOwned::to_owned);
        let task = VideoTaskDto {
            id: Uuid::new_v4().to_string(),
            owner: req.owner,
            prompt: req.prompt.clone(),
            profile_name,
            phase: "QUEUED".to_string(),
            detail: req.operation,
            updated: now_epoch_ms(),
            duration_ms: 0,
            width: 0,
            height: 0,
        };
        self.db
            .upsert_video_task(&task, &req.profile_id)
            .map_err(|e| e.to_string())?;
        {
            let mut g = self.video_tasks.lock().unwrap();
            g.insert(0, task.clone());
            prune_video_history(&mut g, MAX_TERMINAL_CREATION_HISTORY);
        }
        let cancel = Arc::new(CancellationToken::new());
        self.video_cancels
            .lock()
            .unwrap()
            .insert(task.id.clone(), cancel.clone());
        spawn_video_worker(
            self.video_worker_deps(),
            task.id.clone(),
            req.prompt,
            access,
            None,
            duration_sec,
            image_url,
            cancel,
        );
        Ok(task)
    }

    pub fn stop_video_task(&self, id: &str) -> bool {
        let updated = {
            let mut g = self.video_tasks.lock().unwrap();
            let Some(t) = g.iter_mut().find(|x| x.id == id) else { return false; };
            if !matches!(t.phase.trim().to_ascii_uppercase().as_str(), "QUEUED" | "RUNNING") {
                return false;
            }
            t.phase = "PAUSED".to_string();
            t.updated = now_epoch_ms();
            t.clone()
        };
        if let Some(tok) = self.video_cancels.lock().unwrap().remove(id) {
            tok.cancel();
        }
        let _ = self.db.upsert_video_task(&updated, "");
        true
    }

    pub fn resume_video_task(&self, id: &str) {
        let Ok(Some((profile_id, remote_id))) = self.db.get_video_task_meta(id) else {
            return;
        };
        let Some(access) = self.get_video_profile_access(&profile_id) else {
            return;
        };
        let prompt = {
            let mut g = self.video_tasks.lock().unwrap();
            let Some(t) = g.iter_mut().find(|x| x.id == id) else {
                return;
            };
            if t.phase == "DONE" {
                return;
            }
            t.phase = "RUNNING".to_string();
            t.updated = now_epoch_ms();
            let _ = self.db.upsert_video_task(t, "");
            t.prompt.clone()
        };
        let cancel = Arc::new(CancellationToken::new());
        if let Some(prev) = self
            .video_cancels
            .lock()
            .unwrap()
            .insert(id.to_string(), cancel.clone())
        {
            prev.cancel();
        }
        spawn_video_worker(
            self.video_worker_deps(),
            id.to_string(),
            prompt,
            access,
            (!remote_id.trim().is_empty()).then_some(remote_id),
            None,
            None,
            cancel,
        );
    }

    pub fn delete_video_task(&self, id: &str) {
        if let Some(tok) = self.video_cancels.lock().unwrap().remove(id) {
            tok.cancel();
        }
        let mut g = self.video_tasks.lock().unwrap();
        g.retain(|x| x.id != id);
        let _ = self.db.delete_video_task(id);
        if is_safe_video_id(id) {
            let _ = fs::remove_file(self.videos_dir.join(format!("{id}.mp4")));
        }
    }

    pub fn video_file_path(&self, id: &str) -> Option<PathBuf> {
        if !is_safe_video_id(id) {
            return None;
        }
        let p = self.videos_dir.join(format!("{id}.mp4"));
        p.is_file().then_some(p)
    }
}

fn is_safe_video_id(id: &str) -> bool {
    let t = id.trim();
    !t.is_empty()
        && t == id
        && !t.contains('/')
        && !t.contains('\\')
        && !t.contains("..")
        && !t.contains('\0')
}

fn profile_id(v: &Value) -> String {
    v.get("id")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string()
}

fn load_json<T: serde::de::DeserializeOwned + Default>(path: &Path) -> T {
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_json<T: serde::Serialize + ?Sized>(path: &Path, val: &T) -> Result<(), String> {
    if let Some(p) = path.parent() {
        fs::create_dir_all(p).map_err(|e| e.to_string())?;
    }
    let text = serde_json::to_string_pretty(val).map_err(|e| e.to_string())?;
    fs::write(path, text).map_err(|e| e.to_string())
}
