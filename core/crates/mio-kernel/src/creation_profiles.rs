//! 语音与创作库配置及任务存储（严格对齐 JVM `VoiceAndCreationRoutes.kt` 全部 33 个路由；
//! ComfyUI 路由与视频路由实现分别拆至 `creation_profile_comfy.rs` 与 `creation_profile_video.rs`）。

use crate::creation_http::{
    fetch_gemini_voices, generate_advanced_image_http, replicate_gemini_voice_http,
    GeminiReplicateError,
};
use crate::creation_profile_io::{
    encode_flat_media_profile, load_image_profiles_from_db, load_video_profiles_from_db,
    validate_and_extract_media_profile_id, validate_voice_profiles,
};
use crate::creation_workers::{
    prune_comfy_history, prune_video_history, ComfyWorkerDeps, VideoWorkerDeps,
    MAX_TERMINAL_CREATION_HISTORY,
};
use crate::media::MediaStore;
use crate::r2_media::R2MediaStore;
use mio_db::MioDb;
use mio_llm::multimodal::generate_image;
use mio_llm::voice_asr::transcribe_asr_protocol;
use mio_llm::voice_tts::{stream_tts_pcm_protocol, synthesize_tts_protocol};
use mio_llm::LlmClient;
use mio_model::{
    AdvancedImageAccessDto, ComfyImageJobDto, GeminiVoiceDto, Provider, ServerEvent,
    VideoAccessDto, VideoTaskDto,
};
use serde_json::Value;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;

/// 持久化 ComfyUI 任务元数据：`(base_url, enc_api_key, binding_id, prompt_text)`。
pub(crate) type ComfyJobMetaMap = HashMap<String, (String, String, String, String)>;

#[derive(Clone)]
pub struct CreationProfileStore {
    pub(crate) root: PathBuf,
    pub(crate) videos_dir: PathBuf,
    pub(crate) db: MioDb,
    pub(crate) llm: LlmClient,
    pub(crate) media: MediaStore,
    pub(crate) r2_media: R2MediaStore,
    pub(crate) events_tx: broadcast::Sender<ServerEvent>,
    pub(crate) voice_profiles: Arc<Mutex<Vec<Value>>>,
    pub(crate) image_profiles: Arc<Mutex<Vec<AdvancedImageAccessDto>>>,
    pub(crate) video_profiles: Arc<Mutex<Vec<VideoAccessDto>>>,
    pub(crate) comfy_jobs: Arc<Mutex<Vec<ComfyImageJobDto>>>,
    pub(crate) comfy_meta: Arc<Mutex<ComfyJobMetaMap>>,
    pub(crate) video_tasks: Arc<Mutex<Vec<VideoTaskDto>>>,
    pub(crate) video_cancels: Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    pub(crate) comfy_cancels: Arc<Mutex<HashMap<String, Arc<CancellationToken>>>>,
    pub(crate) media_codec: Option<Arc<dyn mio_tools::HostMediaCodecBackend>>,
    pub(crate) keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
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
            keepalive: crate::keepalive_tracker::WeakKeepAliveTracker::default(),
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

    pub(crate) fn with_keepalive(
        mut self,
        keepalive: crate::keepalive_tracker::WeakKeepAliveTracker,
    ) -> Self {
        self.keepalive = keepalive;
        self
    }

    /// 判定 ComfyUI 任务状态是否属于冷启动可恢复活跃态（与 `spawn_startup_housekeeping` 严格同源）。
    pub fn is_resumable_comfy_job_state(state: &str) -> bool {
        let trimmed = state.trim();
        matches!(trimmed, "排队中" | "生成中" | "待提交")
            || matches!(
                trimmed.to_ascii_uppercase().as_str(),
                "QUEUED" | "RUNNING" | "PENDING"
            )
    }

    /// 返回当前 `comfy_jobs.json` 中所有待冷启动续跑的 ComfyUI `job_id` 集合。
    pub fn resumable_comfy_job_ids(&self) -> std::collections::HashSet<String> {
        self.comfy_jobs
            .lock()
            .unwrap()
            .iter()
            .filter(|j| Self::is_resumable_comfy_job_state(&j.state) && !j.id.trim().is_empty())
            .map(|j| j.id.trim().to_string())
            .collect()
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
        generate_advanced_image_http(
            &self.llm.traced_http(),
            profile,
            api_key,
            prompt,
            aspect_ratio,
        )
        .await
    }

    pub(crate) fn comfy_worker_deps(&self) -> ComfyWorkerDeps {
        ComfyWorkerDeps {
            root: self.root.clone(),
            llm: self.llm.clone(),
            media: self.media.clone(),
            r2_media: self.r2_media.clone(),
            comfy_jobs: self.comfy_jobs.clone(),
            cancels: self.comfy_cancels.clone(),
            events_tx: self.events_tx.clone(),
            keepalive: self.keepalive.clone(),
        }
    }

    pub(crate) fn video_worker_deps(&self) -> VideoWorkerDeps {
        VideoWorkerDeps {
            db: self.db.clone(),
            llm: self.llm.clone(),
            videos_dir: self.videos_dir.clone(),
            video_tasks: self.video_tasks.clone(),
            cancels: self.video_cancels.clone(),
            events_tx: self.events_tx.clone(),
            media_codec: self.media_codec.clone(),
            keepalive: self.keepalive.clone(),
        }
    }
}

pub(crate) fn profile_id(v: &Value) -> String {
    v.get("id")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string()
}

fn load_json<T: serde::de::DeserializeOwned + Default>(path: &Path) -> T {
    crate::node_stores::read_json_bounded(path, 4 * 1024 * 1024).unwrap_or_default()
}
