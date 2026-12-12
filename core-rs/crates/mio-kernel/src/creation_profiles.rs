//! 语音与创作库配置及任务存储（严格对齐 JVM `VoiceAndCreationRoutes.kt` 全部 33 个路由）。

use crate::runner::now_epoch_ms;
use mio_db::MioDb;
use mio_llm::multimodal::{
    comfy_submit_prompt, generate_image, inject_comfy_placeholders, synthesize_speech,
    transcribe_audio,
};
use mio_llm::LlmClient;
use mio_model::{
    AdvancedImageAccessDto, ComfyImageJobDto, ComfyImageJobSubmitDto, GeminiVoiceDto, Provider,
    ProviderType, VideoAccessDto, VideoSubmitDto, VideoTaskDto,
};
use serde_json::{Map, Value};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use uuid::Uuid;

#[derive(Clone)]
pub struct CreationProfileStore {
    root: PathBuf,
    videos_dir: PathBuf,
    db: MioDb,
    llm: LlmClient,
    voice_profiles: Arc<Mutex<Vec<Value>>>,
    image_profiles: Arc<Mutex<Vec<AdvancedImageAccessDto>>>,
    video_profiles: Arc<Mutex<Vec<VideoAccessDto>>>,
    comfy_jobs: Arc<Mutex<Vec<ComfyImageJobDto>>>,
    video_tasks: Arc<Mutex<Vec<VideoTaskDto>>>,
}

impl CreationProfileStore {
    pub fn open(data_dir: &Path, db: MioDb, llm: LlmClient) -> Self {
        let root = data_dir.join("creation");
        let videos_dir = root.join("videos");
        let _ = fs::create_dir_all(&videos_dir);
        let voice_profiles = load_db_profiles::<Value>(&db, "VOICE");
        let image_profiles = load_db_profiles::<AdvancedImageAccessDto>(&db, "IMAGE");
        let video_profiles = load_db_profiles::<VideoAccessDto>(&db, "VIDEO");
        let video_tasks = db.list_video_tasks().unwrap_or_default();
        Self {
            voice_profiles: Arc::new(Mutex::new(voice_profiles)),
            image_profiles: Arc::new(Mutex::new(image_profiles)),
            video_profiles: Arc::new(Mutex::new(video_profiles)),
            comfy_jobs: Arc::new(Mutex::new(load_json(&root.join("comfy_jobs.json")))),
            video_tasks: Arc::new(Mutex::new(video_tasks)),
            root,
            videos_dir,
            db,
            llm,
        }
    }

    // ── Voice Profiles & Operations ───────────────────────────────────────────

    pub fn list_voice_profiles(&self) -> Vec<Value> {
        self.voice_profiles.lock().unwrap().clone()
    }

    pub fn save_voice_profiles(&self, profiles: Vec<Value>) -> Result<(), String> {
        let items: Vec<(String, String)> = profiles
            .iter()
            .enumerate()
            .map(|(idx, v)| {
                let raw_id = profile_id(v);
                let id = if raw_id.is_empty() {
                    format!("voice_{idx}")
                } else {
                    format!("voice:{raw_id}")
                };
                (id, serde_json::to_string(v).unwrap_or_else(|_| "{}".into()))
            })
            .collect();
        self.db
            .replace_media_profiles_of_kind("VOICE", &items)
            .map_err(|e| e.to_string())?;
        let mut g = self.voice_profiles.lock().unwrap();
        *g = profiles;
        Ok(())
    }

    pub async fn transcribe_asr(
        &self,
        provider: &Provider,
        model_name: &str,
        audio_bytes: &[u8],
        file_name: &str,
        language: &str,
        prompt: &str,
    ) -> Result<String, String> {
        let lang = (!language.trim().is_empty()).then_some(language);
        let pr = (!prompt.trim().is_empty()).then_some(prompt);
        let mime = if file_name.ends_with(".mp3") {
            "audio/mpeg"
        } else if file_name.ends_with(".m4a") {
            "audio/mp4"
        } else {
            "audio/wav"
        };
        transcribe_audio(
            self.llm.http_client(),
            provider,
            model_name,
            audio_bytes,
            file_name,
            mime,
            lang,
            pr,
        )
        .await
        .map_err(|e| e.to_string())
    }

    pub async fn synthesize_tts(
        &self,
        provider: &Provider,
        model_name: &str,
        voice: &str,
        text: &str,
        format: &str,
    ) -> Result<Vec<u8>, String> {
        let (bytes, _mime) =
            synthesize_speech(self.llm.http_client(), provider, model_name, text, voice, format)
                .await
                .map_err(|e| e.to_string())?;
        Ok(bytes)
    }

    pub async fn list_gemini_voices(&self, profile: &Value) -> Result<Vec<GeminiVoiceDto>, String> {
        let base = gemini_effective_base(profile);
        let key = profile.get("apiKey").and_then(Value::as_str).unwrap_or("").trim();
        if key.is_empty() {
            return Err("未配置 Gemini API Key".to_string());
        }
        let url = format!("{base}/v1beta/voices?type=replicated&type=prompted");
        let resp = self
            .llm
            .http_client()
            .get(&url)
            .header("x-goog-api-key", key)
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| format!("拉取 Gemini 音色列表失败：{e}"))?;
        if !resp.status().is_success() {
            return Err(format!("Gemini 音色接口返回 HTTP {}", resp.status().as_u16()));
        }
        let v: Value = resp.json().await.unwrap_or_default();
        let list: Vec<GeminiVoiceDto> = v
            .get("voices")
            .and_then(Value::as_array)
            .map(|arr| {
                arr.iter()
                    .filter_map(|item| {
                        let id = item.get("name").or_else(|| item.get("id")).and_then(Value::as_str)?;
                        let display = item
                            .get("displayName")
                            .or_else(|| item.get("display_name"))
                            .and_then(Value::as_str)
                            .unwrap_or(id);
                        let vtype = item
                            .get("type")
                            .and_then(Value::as_str)
                            .unwrap_or("replicated");
                        Some(GeminiVoiceDto {
                            id: id.to_string(),
                            display_name: display.to_string(),
                            voice_type: vtype.to_string(),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default();
        Ok(list)
    }

    pub async fn replicate_gemini_voice(
        &self,
        profile: &Value,
        name: &str,
        sample_bytes: &[u8],
        consent_bytes: &[u8],
    ) -> Result<GeminiVoiceDto, String> {
        if name.trim().is_empty() || sample_bytes.is_empty() || consent_bytes.is_empty() {
            return Err("音色名称、样本音频与授权音频均不能为空".to_string());
        }
        let base = gemini_effective_base(profile);
        let key = profile
            .get("apiKey")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim();
        if key.is_empty() {
            return Err("未配置 Gemini API Key".to_string());
        }
        let model = profile
            .get("model")
            .or_else(|| profile.get("wireId"))
            .and_then(Value::as_str)
            .unwrap_or("gemini-2.5-flash-preview-tts");
        use base64::Engine;
        let payload = serde_json::json!({
            "store": true,
            "voice": {
                "model": model,
                "type": "replicated",
                "display_name": name,
                "replicated": {
                    "source_audio": base64::engine::general_purpose::STANDARD.encode(sample_bytes),
                    "consent_audio": base64::engine::general_purpose::STANDARD.encode(consent_bytes),
                }
            }
        });
        let url = format!("{base}/v1beta/voices");
        let resp = self
            .llm
            .http_client()
            .post(&url)
            .header("x-goog-api-key", key)
            .timeout(Duration::from_secs(60))
            .json(&payload)
            .send()
            .await
            .map_err(|e| format!("Gemini 音色复刻请求失败：{e}"))?;
        if !resp.status().is_success() {
            let status = resp.status().as_u16();
            let body = resp.text().await.unwrap_or_default();
            return Err(format!("Gemini 音色复刻返回 HTTP {status}: {body}"));
        }
        let val: Value = resp.json().await.unwrap_or_default();
        let id = val
            .get("name")
            .or_else(|| val.get("id"))
            .and_then(Value::as_str)
            .unwrap_or(name)
            .to_string();
        Ok(GeminiVoiceDto {
            id,
            display_name: name.to_string(),
            voice_type: "replicated".to_string(),
        })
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
        let id = profile_id(&access.profile);
        let payload = serde_json::to_string(&access).map_err(|e| e.to_string())?;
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
        self.db.delete_media_profile(id).map_err(|e| e.to_string())?;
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
        let imgs = generate_image(self.llm.http_client(), provider, model_name, prompt, None, 1)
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
        let base_url = profile
            .get("baseUrl")
            .or_else(|| profile.get("endpoint"))
            .and_then(Value::as_str)
            .unwrap_or("https://api.openai.com/v1")
            .to_string();
        let model_name = profile
            .get("wireId")
            .or_else(|| profile.get("model"))
            .or_else(|| profile.get("modelId"))
            .and_then(Value::as_str)
            .unwrap_or("gpt-image-1")
            .to_string();
        let path = profile
            .get("path")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        let ptype_str = profile
            .get("protocol")
            .or_else(|| profile.get("type"))
            .and_then(Value::as_str)
            .unwrap_or("OpenAI");
        let provider_type = if ptype_str.to_ascii_lowercase().contains("google")
            || ptype_str.to_ascii_lowercase().contains("gemini")
        {
            ProviderType::Google
        } else {
            ProviderType::OpenAI
        };
        let provider = Provider {
            id: profile_id(profile),
            name: profile
                .get("name")
                .and_then(Value::as_str)
                .unwrap_or("AdvancedImage")
                .to_string(),
            provider_type,
            base_url,
            api_key: api_key.to_string(),
            path,
            enabled: true,
            kind: mio_model::ProviderKind::Model,
            thinking_passback: false,
        };
        let size = match aspect_ratio.trim() {
            "16:9" => Some("1792x1024"),
            "9:16" => Some("1024x1792"),
            _ => Some("1024x1024"),
        };
        let imgs = generate_image(self.llm.http_client(), &provider, &model_name, prompt, size, 1)
            .await
            .map_err(|e| e.to_string())?;
        let first = imgs
            .into_iter()
            .next()
            .ok_or_else(|| "上游未返回高级生图结果".to_string())?;
        Ok(first.bytes)
    }

    // ── ComfyUI Definitions / Verify / Jobs ───────────────────────────────────

    pub async fn fetch_comfy_definitions(&self, base: &str, key: &str) -> Result<Map<String, Value>, String> {
        let url = format!("{}/object_info", base.trim().trim_end_matches('/'));
        let mut req = self.llm.http_client().get(&url).timeout(Duration::from_secs(20));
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
        let node_count = graph
            .get("nodes")
            .and_then(Value::as_object)
            .or_else(|| graph.as_object())
            .map(|m| m.len())
            .unwrap_or(0);
        Ok(format!(
            "连接成功（服务端提供 {} 个节点定义，工作流包含 {} 个节点）",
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
        let binding_profile = req
            .source
            .get("bindingId")
            .and_then(Value::as_str)
            .and_then(|bid| self.get_image_profile_access(bid))
            .map(|a| a.profile);
        let base_url = req
            .offer
            .as_ref()
            .and_then(|o| o.get("baseUrl").and_then(Value::as_str))
            .or_else(|| {
                binding_profile
                    .as_ref()
                    .and_then(|p| p.get("baseUrl").and_then(Value::as_str))
            })
            .or_else(|| {
                req.source
                    .get("baseUrl")
                    .or_else(|| req.source.get("base"))
                    .and_then(Value::as_str)
            })
            .unwrap_or("")
            .trim()
            .to_string();
        let mut workflow = req
            .offer
            .as_ref()
            .and_then(|o| o.get("graph").or_else(|| o.get("workflow")).cloned())
            .or_else(|| {
                binding_profile
                    .as_ref()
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
        inject_comfy_placeholders(&mut workflow, &vars);
        let client_id = Uuid::new_v4().to_string();
        let (id, state) = if !base_url.is_empty() {
            let pid = comfy_submit_prompt(self.llm.http_client(), &base_url, &workflow, &client_id)
                .await
                .map_err(|e| e.to_string())?;
            (pid, "生成中".to_string())
        } else {
            (client_id, "待提交".to_string())
        };
        let job = ComfyImageJobDto {
            id,
            owner: req.owner,
            state,
            detail: req.operation,
            image: None,
        };
        let mut g = self.comfy_jobs.lock().unwrap();
        g.insert(0, job.clone());
        let _ = save_json(&self.root.join("comfy_jobs.json"), &*g);
        Ok(job)
    }

    pub fn resume_comfy_job(&self, id: &str, owner: &str) {
        let mut g = self.comfy_jobs.lock().unwrap();
        if let Some(job) = g
            .iter_mut()
            .find(|j| j.id == id && (owner.trim().is_empty() || j.owner == owner))
        {
            if job.state == "已暂停" || job.state == "失败" || job.state == "待提交" {
                job.state = "生成中".to_string();
            }
        }
        let _ = save_json(&self.root.join("comfy_jobs.json"), &*g);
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
        let id = profile_id(&access.profile);
        let payload = serde_json::to_string(&access).map_err(|e| e.to_string())?;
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
        self.db.delete_media_profile(id).map_err(|e| e.to_string())?;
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
        let profile_name = self
            .get_video_profile_access(&req.profile_id)
            .and_then(|a| a.profile.get("name").and_then(Value::as_str).map(ToString::to_string))
            .unwrap_or_else(|| req.profile_id.clone());
        let task = VideoTaskDto {
            id: Uuid::new_v4().to_string(),
            owner: req.owner,
            prompt: req.prompt,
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
        let mut g = self.video_tasks.lock().unwrap();
        g.insert(0, task.clone());
        Ok(task)
    }

    pub fn stop_video_task(&self, id: &str) {
        let mut g = self.video_tasks.lock().unwrap();
        if let Some(t) = g.iter_mut().find(|x| x.id == id) {
            t.phase = "PAUSED".to_string();
            t.updated = now_epoch_ms();
            let _ = self.db.upsert_video_task(t, "");
        }
    }

    pub fn resume_video_task(&self, id: &str) {
        let mut g = self.video_tasks.lock().unwrap();
        if let Some(t) = g.iter_mut().find(|x| x.id == id) {
            t.phase = "RUNNING".to_string();
            t.updated = now_epoch_ms();
            let _ = self.db.upsert_video_task(t, "");
        }
    }

    pub fn delete_video_task(&self, id: &str) {
        let mut g = self.video_tasks.lock().unwrap();
        g.retain(|x| x.id != id);
        let _ = self.db.delete_video_task(id);
        let _ = fs::remove_file(self.videos_dir.join(format!("{id}.mp4")));
    }

    pub fn video_file_path(&self, id: &str) -> Option<PathBuf> {
        let p = self.videos_dir.join(format!("{id}.mp4"));
        p.is_file().then_some(p)
    }
}

fn profile_id(v: &Value) -> String {
    v.get("id")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string()
}

fn gemini_effective_base(profile: &Value) -> String {
    let raw = profile
        .get("baseUrl")
        .and_then(Value::as_str)
        .unwrap_or("https://generativelanguage.googleapis.com")
        .trim()
        .trim_end_matches('/');
    raw.strip_suffix("/v1beta")
        .or_else(|| raw.strip_suffix("/v1"))
        .unwrap_or(raw)
        .to_string()
}

fn load_db_profiles<T: serde::de::DeserializeOwned>(db: &MioDb, kind: &str) -> Vec<T> {
    db.list_media_profiles(kind)
        .unwrap_or_default()
        .into_iter()
        .filter_map(|(_, payload)| serde_json::from_str::<T>(&payload).ok())
        .collect()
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
