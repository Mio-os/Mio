//! 插件宿主领域能力桥接实现（补齐 `mio.voice.{tts,asr}`、`mio.memory.{read,write,delete}`、
//! `mio.knowledge.{listDocuments,createBase,deleteBase,importText,deleteDocument}`、
//! `mio.workspace.{list,delete}`、`mio.automation.{upsert,delete}` 共 14 项及回合活动投影/插件运行归属追踪）。

use crate::plugin_host::req_arg;
use crate::AgentKernel;
use base64::Engine;
use mio_llm::voice_asr::transcribe_asr_protocol;
use mio_llm::voice_tts::{synthesize_tts_protocol, VoiceProtocol};
use mio_model::{
    invalidate_scopes, AutomationTask, KnowledgeBase, MemoryCategory, MemoryScope, Provider,
    ProviderKind, ProviderType, ServerEvent,
};
use mio_tools::resolve_safe_path;
use serde_json::{json, Value};
use std::collections::{HashMap, VecDeque};
use std::sync::{LazyLock, Mutex};
use uuid::Uuid;

const MAX_PLUGIN_RUN_OWNERS: usize = 2048;
/// `mio.voice.asr` base64 音频负载上限（36 MiB 编码 ≈ 27 MiB 原音频，防止恶意/故障插件撑爆内存）。
const MAX_PLUGIN_ASR_BASE64_BYTES: usize = 36 * 1024 * 1024;

fn emit_invalidate(kernel: &AgentKernel, scope: &str, id: Option<String>) {
    let _ = kernel.events_sender().send(ServerEvent::Invalidate {
        scope: scope.to_string(),
        id,
        reply_id: None,
        message: None,
        versions: None,
    });
}

#[derive(Default)]
struct PluginRunOwnerCache {
    map: HashMap<String, String>,
    order: VecDeque<String>,
}

impl PluginRunOwnerCache {
    fn insert(&mut self, run_id: String, plugin_id: String, cap: usize) {
        if cap == 0 {
            return;
        }
        if let Some(existing) = self.map.get_mut(&run_id) {
            *existing = plugin_id;
            if let Some(pos) = self.order.iter().position(|k| k == &run_id) {
                self.order.remove(pos);
            }
            self.order.push_back(run_id);
            return;
        }
        while self.map.len() >= cap {
            if let Some(oldest) = self.order.pop_front() {
                self.map.remove(&oldest);
            } else {
                break;
            }
        }
        self.order.push_back(run_id.clone());
        self.map.insert(run_id, plugin_id);
    }

    fn get(&self, run_id: &str) -> Option<String> {
        self.map.get(run_id).cloned()
    }
}

/// 记录由某个插件（经 `mio.agent.send` / `steer` / `regenerate`）发起的 `run_id -> plugin_id`，
/// 供 `UnifiedSignalBridge` 准确标注 `initiatedBySelf`；超过 2048 条时按 FIFO/LRU 淘汰最旧项，绝不整表清空抹掉在飞运行。
static PLUGIN_RUN_OWNERS: LazyLock<Mutex<PluginRunOwnerCache>> =
    LazyLock::new(|| Mutex::new(PluginRunOwnerCache::default()));

pub fn record_plugin_run_owner(run_id: &str, plugin_id: &str) {
    if run_id.trim().is_empty() || plugin_id.trim().is_empty() {
        return;
    }
    if let Ok(mut cache) = PLUGIN_RUN_OWNERS.lock() {
        cache.insert(run_id.to_string(), plugin_id.to_string(), MAX_PLUGIN_RUN_OWNERS);
    }
}

pub fn lookup_plugin_run_owner(run_id: &str) -> Option<String> {
    if run_id.trim().is_empty() {
        return None;
    }
    PLUGIN_RUN_OWNERS
        .lock()
        .ok()
        .and_then(|c| c.get(run_id))
}

pub fn is_domain_bridge(name: &str) -> bool {
    matches!(
        name,
        "__mio_voice_tts"
            | "__mio_voice_asr"
            | "__mio_memory_read"
            | "__mio_memory_write"
            | "__mio_memory_delete"
            | "__mio_knowledge_list_docs"
            | "__mio_knowledge_create_base"
            | "__mio_knowledge_delete_base"
            | "__mio_knowledge_import_text"
            | "__mio_knowledge_delete_doc"
            | "__mio_workspace_list"
            | "__mio_workspace_delete"
            | "__mio_automation_upsert"
            | "__mio_automation_delete"
    )
}

fn parse_scope(q: &Value) -> MemoryScope {
    let st = q
        .get("scopeType")
        .or_else(|| q.get("scope").and_then(|s| s.get("type")))
        .and_then(Value::as_str)
        .unwrap_or("global");
    let sid = q
        .get("scopeId")
        .or_else(|| q.get("scope").and_then(|s| s.get("id")))
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim()
        .to_string();
    if st.eq_ignore_ascii_case("workspace") && !sid.is_empty() {
        MemoryScope::workspace(sid)
    } else {
        MemoryScope::global()
    }
}

fn parse_category(q: &Value) -> MemoryCategory {
    let raw = q
        .get("category")
        .and_then(Value::as_str)
        .unwrap_or("COMPREHENSIVE");
    MemoryCategory::parse_db(raw)
}

fn voice_profile_to_provider(v: &Value) -> Provider {
    Provider {
        id: v
            .get("id")
            .and_then(Value::as_str)
            .unwrap_or("voice")
            .to_string(),
        name: v
            .get("name")
            .and_then(Value::as_str)
            .unwrap_or("voice")
            .to_string(),
        provider_type: ProviderType::OpenAI,
        base_url: v
            .get("baseUrl")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string(),
        api_key: v
            .get("apiKey")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string(),
        path: v
            .get("path")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string(),
        enabled: true,
        kind: ProviderKind::Voice,
        thinking_passback: false,
        protocol_config: String::new(),
    }
}

fn mime_for_audio_format(fmt: &str) -> &'static str {
    match fmt.trim().to_ascii_lowercase().as_str() {
        "wav" => "audio/wav",
        "opus" | "ogg" => "audio/ogg",
        "flac" => "audio/flac",
        "aac" => "audio/aac",
        "pcm" => "audio/pcm",
        _ => "audio/mpeg",
    }
}

fn pick_voice_profile(
    profiles: &[Value],
    kind: &str,
    requested_id: Option<&str>,
) -> Result<Value, String> {
    let wanted_id = requested_id.map(str::trim).filter(|s| !s.is_empty());
    let matched = if let Some(id) = wanted_id {
        profiles.iter().find(|p| {
            p.get("id").and_then(Value::as_str) == Some(id)
                && p.get("kind")
                    .and_then(Value::as_str)
                    .is_some_and(|k| k.eq_ignore_ascii_case(kind))
        })
    } else {
        profiles.iter().find(|p| {
            p.get("enabled").and_then(Value::as_bool).unwrap_or(false)
                && p.get("kind")
                    .and_then(Value::as_str)
                    .is_some_and(|k| k.eq_ignore_ascii_case(kind))
        })
    };
    matched
        .cloned()
        .ok_or_else(|| format!("未找到已启用的 {kind} 语音渠道配置"))
}

pub(crate) async fn handle_domain_bridges(
    kernel: &AgentKernel,
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    match bridge_name {
        "__mio_voice_tts" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let text = q
                .get("text")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "mio.voice.tts 缺少文本内容".to_string())?;
            let profiles = kernel
                .db()
                .run_blocking(|d| d.list_voice_profiles())
                .await
                .map_err(|e| e.to_string())?;
            let profile = pick_voice_profile(
                &profiles,
                "TTS",
                q.get("profileId").and_then(Value::as_str),
            )?;
            let provider = voice_profile_to_provider(&profile);
            let proto_str = profile
                .get("protocol")
                .and_then(Value::as_str)
                .unwrap_or("OpenAI");
            let proto = VoiceProtocol::parse(proto_str);
            let model = profile
                .get("model")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            let voice = q
                .get("voice")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .or_else(|| {
                    profile
                        .get("voice")
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                })
                .unwrap_or_else(|| proto.default_voice());
            let requested_fmt = q
                .get("format")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| proto.default_tts_format());
            let effective_fmt = if proto.fixed_tts_format() {
                proto.default_tts_format()
            } else {
                requested_fmt
            };
            let instruction = q
                .get("instruction")
                .and_then(Value::as_str)
                .or_else(|| profile.get("instruction").and_then(Value::as_str))
                .unwrap_or("");
            let bytes = synthesize_tts_protocol(
                &kernel.llm.traced_http(),
                &provider,
                proto_str,
                model,
                voice,
                text,
                effective_fmt,
                instruction,
            )
            .await?;
            let b64 = base64::engine::general_purpose::STANDARD.encode(&bytes);
            let mime = mime_for_audio_format(effective_fmt);
            Ok(Some(
                json!({
                    "base64": b64,
                    "mime": mime,
                    "mimeType": mime,
                    "format": effective_fmt,
                    "sizeBytes": bytes.len(),
                })
                .to_string(),
            ))
        }
        "__mio_voice_asr" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let b64 = q
                .get("audioBase64")
                .or_else(|| q.get("base64"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "mio.voice.asr 缺少 audioBase64".to_string())?;
            if b64.len() > MAX_PLUGIN_ASR_BASE64_BYTES {
                return Err(format!(
                    "mio.voice.asr 音频体积超过上限（最大 {} MiB base64）",
                    MAX_PLUGIN_ASR_BASE64_BYTES / (1024 * 1024)
                ));
            }
            let audio = base64::engine::general_purpose::STANDARD
                .decode(b64)
                .map_err(|e| format!("mio.voice.asr base64 解码失败：{e}"))?;
            let profiles = kernel
                .db()
                .run_blocking(|d| d.list_voice_profiles())
                .await
                .map_err(|e| e.to_string())?;
            let profile = pick_voice_profile(
                &profiles,
                "ASR",
                q.get("profileId").and_then(Value::as_str),
            )?;
            let provider = voice_profile_to_provider(&profile);
            let proto_str = profile
                .get("protocol")
                .and_then(Value::as_str)
                .unwrap_or("OpenAI");
            let model = profile
                .get("model")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            let file_name = q
                .get("fileName")
                .or_else(|| q.get("filename"))
                .and_then(Value::as_str)
                .unwrap_or("audio.wav");
            let language = q.get("language").and_then(Value::as_str).unwrap_or("");
            let prompt = q.get("prompt").and_then(Value::as_str).unwrap_or("");
            let text = transcribe_asr_protocol(
                &kernel.llm.traced_http(),
                &provider,
                proto_str,
                model,
                &audio,
                file_name,
                language,
                prompt,
            )
            .await?;
            Ok(Some(json!({ "text": text }).to_string()))
        }
        "__mio_memory_read" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let scope = parse_scope(&q);
            let cat = parse_category(&q);
            let name = q
                .get("name")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "mio.memory.read 缺少 name".to_string())?
                .to_string();
            let file = kernel
                .memory()
                .run_blocking(move |m| m.get_file(&scope, cat, &name))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&file).map_err(|e| e.to_string())?))
        }
        "__mio_memory_write" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let scope = parse_scope(&q);
            let cat = parse_category(&q);
            let name = q
                .get("name")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "mio.memory.write 缺少 name".to_string())?
                .to_string();
            let content = q
                .get("content")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            crate::plugin_host_helpers::ensure_bounded_file_size(
                content.len() as u64,
                "记忆写入内容",
            )?;
            let expected = q
                .get("expectedVersion")
                .or_else(|| q.get("ifVersion"))
                .and_then(Value::as_str)
                .map(ToOwned::to_owned);
            let scope_id = scope.normalized().id;
            let res = kernel
                .memory()
                .run_blocking(move |m| m.write_file(&scope, cat, &name, &content, expected.as_deref()))
                .await
                .map_err(|e| e.to_string())?;
            if matches!(res, mio_model::MemoryWriteResult::Success { .. }) {
                emit_invalidate(kernel, invalidate_scopes::MEMORY, Some(scope_id));
            }
            Ok(Some(serde_json::to_string(&res).map_err(|e| e.to_string())?))
        }
        "__mio_memory_delete" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let scope = parse_scope(&q);
            let cat = parse_category(&q);
            let name = q
                .get("name")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "mio.memory.delete 缺少 name".to_string())?
                .to_string();
            let scope_id = scope.normalized().id;
            let deleted = kernel
                .memory()
                .run_blocking(move |m| m.delete_file(&scope, cat, &name, None))
                .await
                .map_err(|e| e.to_string())?;
            if matches!(deleted, mio_model::MemoryWriteResult::Success { .. }) {
                emit_invalidate(kernel, invalidate_scopes::MEMORY, Some(scope_id));
            }
            Ok(Some(json!({ "ok": true, "result": deleted }).to_string()))
        }
        "__mio_knowledge_list_docs" => {
            let kb_id = req_arg(args, 0, "kbId")?;
            let docs = kernel
                .knowledge()
                .run_blocking(move |k| k.list_documents(&kb_id))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&docs).map_err(|e| e.to_string())?))
        }
        "__mio_knowledge_create_base" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let name = q
                .get("name")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "mio.knowledge.createBase 缺少 name".to_string())?
                .to_string();
            let kb = KnowledgeBase {
                id: q
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(ToOwned::to_owned)
                    .unwrap_or_else(|| Uuid::new_v4().to_string()),
                name,
                embedding_model_id: q
                    .get("embeddingModelId")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
                rerank_model_id: q
                    .get("rerankModelId")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
                top_k: q.get("topK").and_then(Value::as_i64).unwrap_or(5) as i32,
                threshold: q.get("threshold").and_then(Value::as_f64).unwrap_or(0.5) as f32,
                dimensions: q.get("dimensions").and_then(Value::as_i64).map(|v| v as i32),
                created_at: crate::runner::now_epoch_ms(),
            };
            let out = kb.clone();
            let kb_id = kb.id.clone();
            kernel
                .knowledge()
                .run_blocking(move |k| k.upsert_base(&kb))
                .await
                .map_err(|e| e.to_string())?;
            emit_invalidate(kernel, invalidate_scopes::KNOWLEDGE, Some(kb_id));
            Ok(Some(serde_json::to_string(&out).map_err(|e| e.to_string())?))
        }
        "__mio_knowledge_delete_base" => {
            let id = req_arg(args, 0, "kbId")?;
            let id_for_evt = id.clone();
            kernel
                .knowledge()
                .run_blocking(move |k| k.delete_base(&id))
                .await
                .map_err(|e| e.to_string())?;
            emit_invalidate(kernel, invalidate_scopes::KNOWLEDGE, Some(id_for_evt));
            Ok(Some("true".to_string()))
        }
        "__mio_knowledge_import_text" => {
            let kb_id = req_arg(args, 0, "kbId")?;
            let q: Value = args
                .get(1)
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let file_name = q
                .get("fileName")
                .or_else(|| q.get("name"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("plugin_note.md");
            let text = q
                .get("text")
                .or_else(|| q.get("content"))
                .and_then(Value::as_str)
                .ok_or_else(|| "mio.knowledge.importText 缺少 text/content".to_string())?;
            crate::plugin_host_helpers::ensure_bounded_file_size(
                text.len() as u64,
                "知识库导入文本",
            )?;
            let doc = kernel
                .knowledge_pipeline()
                .import_document(&kb_id, file_name, "text/plain", text.as_bytes().to_vec())
                .await?;
            emit_invalidate(kernel, invalidate_scopes::KNOWLEDGE, Some(kb_id));
            Ok(Some(serde_json::to_string(&doc).map_err(|e| e.to_string())?))
        }
        "__mio_knowledge_delete_doc" => {
            let doc_id = req_arg(args, 0, "docId")?;
            kernel
                .knowledge()
                .run_blocking(move |k| k.delete_document(&doc_id))
                .await
                .map_err(|e| e.to_string())?;
            emit_invalidate(kernel, invalidate_scopes::KNOWLEDGE, None);
            Ok(Some("true".to_string()))
        }
        "__mio_workspace_list" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let rel = q
                .get("path")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            let root = kernel.workspaces().default_dir().to_path_buf();
            let entries = tokio::task::spawn_blocking(move || {
                let dir = if rel.is_empty() || rel == "." {
                    root.clone()
                } else {
                    resolve_safe_path(&root, &rel)?
                };
                let mut entries = Vec::new();
                if let Ok(rd) = std::fs::read_dir(&dir) {
                    for ent in rd.flatten() {
                        let meta = ent.metadata().ok();
                        let name = ent.file_name().to_string_lossy().to_string();
                        let is_dir = meta.as_ref().is_some_and(|m| m.is_dir());
                        let size = meta.as_ref().map(|m| m.len()).unwrap_or(0);
                        let child_rel = if rel.is_empty() || rel == "." {
                            name.clone()
                        } else {
                            format!("{}/{}", rel.trim_end_matches('/'), name)
                        };
                        entries.push(json!({
                            "name": name,
                            "path": child_rel,
                            "isDir": is_dir,
                            "sizeBytes": size,
                        }));
                    }
                }
                entries.sort_by(|a, b| a["name"].as_str().cmp(&b["name"].as_str()));
                Ok::<Vec<Value>, String>(entries)
            })
            .await
            .map_err(|e| format!("列举工作区目录线程异常：{e}"))??;
            Ok(Some(serde_json::to_string(&entries).map_err(|e| e.to_string())?))
        }
        "__mio_workspace_delete" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let rel = q
                .get("path")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty() && *s != "." && *s != "/")
                .ok_or_else(|| "mio.workspace.delete 缺少有效路径".to_string())?
                .to_string();
            let root = kernel.workspaces().default_dir().to_path_buf();
            let deleted = tokio::task::spawn_blocking(move || {
                let target = resolve_safe_path(&root, &rel)?;
                if target == root {
                    return Err("拒绝删除工作区根目录".to_string());
                }
                let Ok(meta) = std::fs::symlink_metadata(&target) else {
                    return Ok(false);
                };
                if meta.file_type().is_symlink() {
                    std::fs::remove_file(&target)
                        .or_else(|_| std::fs::remove_dir(&target))
                        .map_err(|e| format!("删除符号链接失败：{e}"))?;
                    Ok(true)
                } else if meta.is_dir() {
                    std::fs::remove_dir_all(&target).map_err(|e| format!("删除目录失败：{e}"))?;
                    Ok(true)
                } else {
                    std::fs::remove_file(&target).map_err(|e| format!("删除文件失败：{e}"))?;
                    Ok(true)
                }
            })
            .await
            .map_err(|e| format!("删除工作区路径线程异常：{e}"))??;
            if !deleted {
                return Ok(Some("false".to_string()));
            }
            emit_invalidate(kernel, invalidate_scopes::WORKSPACE, None);
            Ok(Some("true".to_string()))
        }
        "__mio_automation_upsert" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .ok_or_else(|| "mio.automation.upsert 缺少 JSON 参数".to_string())?;
            let task: AutomationTask =
                serde_json::from_value(q).map_err(|e| format!("自动化任务参数非法：{e}"))?;
            let saved = kernel.automations().upsert(task)?;
            kernel.automations().sync_next_wakeup();
            emit_invalidate(kernel, invalidate_scopes::AUTOMATIONS, Some(saved.id.clone()));
            Ok(Some(serde_json::to_string(&saved).map_err(|e| e.to_string())?))
        }
        "__mio_automation_delete" => {
            let id = req_arg(args, 0, "id")?;
            let ok = kernel.automations().delete(&id)?;
            kernel.automations().sync_next_wakeup();
            if ok {
                emit_invalidate(kernel, invalidate_scopes::AUTOMATIONS, Some(id));
            }
            Ok(Some(if ok { "true".into() } else { "false".into() }))
        }
        other => Err(format!("未知领域桥接方法：{other}")),
    }
}

/// 将 `mio.turn.reportActivity(label)` 实时投影到当前活跃运行会话的 `LiveViewDto.activity` 并广播 SSE。
pub fn project_turn_activity(kernel: &AgentKernel, label: &str) {
    kernel.goals.report_activity(label);
}

/// 解析 `mio.agent.send` / `mio.agent.steer` 入参（支持 `parts`、`text`/`content` 与 `images` 数组）。
pub fn parse_agent_send_parts(input: &Value) -> Result<Vec<mio_model::ChatMessagePart>, String> {
    if let Some(parts_val) = input.get("parts") {
        if let Ok(mut parts) = serde_json::from_value::<Vec<mio_model::ChatMessagePart>>(parts_val.clone()) {
            parts.retain(|p| !matches!(p, mio_model::ChatMessagePart::NativeState { .. }));
            if !parts.is_empty() {
                return Ok(parts);
            }
        }
    }
    let mut parts = Vec::new();
    let text = input
        .get("text")
        .or_else(|| input.get("content"))
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim()
        .to_string();
    if !text.is_empty() {
        parts.push(mio_model::ChatMessagePart::Text { content: text });
    }
    if let Some(imgs) = input.get("images").and_then(Value::as_array) {
        for item in imgs {
            let url = item
                .as_str()
                .or_else(|| item.get("url").and_then(Value::as_str))
                .or_else(|| item.get("reference").and_then(Value::as_str))
                .map(str::trim)
                .filter(|s| !s.is_empty());
            if let Some(u) = url {
                parts.push(mio_model::ChatMessagePart::Image { url: u.to_string() });
            }
        }
    }
    if parts.is_empty() {
        return Err("发送消息内容不能为空".to_string());
    }
    Ok(parts)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plugin_run_owner_cache_evicts_oldest_entries_without_clearing_inflight_runs() {
        let mut cache = PluginRunOwnerCache::default();
        for i in 0..5 {
            cache.insert(format!("run-{i}"), format!("plugin-{i}"), 4);
        }
        // run-0 最旧被淘汰，其余 4 个在飞运行必须全部保留（绝不整表 clear）
        assert_eq!(cache.get("run-0"), None);
        for i in 1..5 {
            assert_eq!(cache.get(&format!("run-{i}")).as_deref(), Some(format!("plugin-{i}").as_str()));
        }

        // 更新已有 run-1 应刷新其新近度，下一轮淘汰应先淘汰 run-2 而非 run-1
        cache.insert("run-1".into(), "plugin-1-updated".into(), 4);
        cache.insert("run-5".into(), "plugin-5".into(), 4);
        assert_eq!(cache.get("run-2"), None);
        assert_eq!(cache.get("run-1").as_deref(), Some("plugin-1-updated"));
        assert_eq!(cache.get("run-5").as_deref(), Some("plugin-5"));
    }

    #[tokio::test]
    async fn domain_bridge_emits_memory_and_knowledge_invalidations_and_caps_asr_base64() {
        let dir = std::env::temp_dir().join(format!("mio_domain_bridge_{}", Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_in_memory().unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());
        let mut rx = kernel.subscribe_events();

        // 1. Oversized ASR base64 must be rejected before base64 decoding
        let huge_b64 = "A".repeat(MAX_PLUGIN_ASR_BASE64_BYTES + 4);
        let asr_arg = json!({ "audioBase64": huge_b64 }).to_string();
        let err = handle_domain_bridges(&kernel, "__mio_voice_asr", &[asr_arg])
            .await
            .unwrap_err();
        assert!(err.contains("超过上限"), "unexpected error: {err}");

        // 2. Memory write emits MEMORY invalidation
        let mem_arg = json!({ "name": "note.md", "content": "hello plugin" }).to_string();
        handle_domain_bridges(&kernel, "__mio_memory_write", &[mem_arg])
            .await
            .unwrap();
        let mut saw_memory = false;
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, .. } = ev {
                if scope == invalidate_scopes::MEMORY {
                    saw_memory = true;
                }
            }
        }
        assert!(saw_memory, "mio.memory.write must emit MEMORY invalidation");

        // 3. Knowledge base create emits KNOWLEDGE invalidation
        let kb_arg = json!({ "name": "Plugin KB" }).to_string();
        handle_domain_bridges(&kernel, "__mio_knowledge_create_base", &[kb_arg])
            .await
            .unwrap();
        let mut saw_kb = false;
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, .. } = ev {
                if scope == invalidate_scopes::KNOWLEDGE {
                    saw_kb = true;
                }
            }
        }
        assert!(saw_kb, "mio.knowledge.createBase must emit KNOWLEDGE invalidation");

        let _ = std::fs::remove_dir_all(&dir);
    }
}
