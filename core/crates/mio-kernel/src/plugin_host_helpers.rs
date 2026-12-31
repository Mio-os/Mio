//! 插件宿主桥辅助实现：媒体文件有界异步读取与 MD5/SHA-1 分片摘要（兼容 QQ Bot 官方分片上传）、
//! 语音/记忆/知识库/技能/工作区受控 IO（统一 16 MiB 上限 + `spawn_blocking`）及失效广播。

use crate::plugin_host::req_arg;
pub use crate::plugin_host_tools::{
    resolve_plugin_model, run_isolated_agent_task, run_llm_complete,
};
use crate::AgentKernel;
use base64::Engine;
use mio_knowledge::KnowledgeSearcher;
use mio_model::{invalidate_scopes, MemoryScope, ServerEvent};
use mio_tools::resolve_safe_path;
use serde_json::{json, Map, Value};
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};

const MAX_FIRST_PART_BYTES: usize = 10_002_432;
/// 插件文件与媒体读写单次安全上限（16 MiB），防恶意大文件耗尽内存或阻塞异步工作线程。
pub const MAX_PLUGIN_FS_BYTES: u64 = 16 * 1024 * 1024;

pub(crate) fn ensure_bounded_file_size(size: u64, label: &str) -> Result<(), String> {
    if size > MAX_PLUGIN_FS_BYTES {
        return Err(format!(
            "{label} 大小超过插件单次安全上限（{size} > {MAX_PLUGIN_FS_BYTES} 字节，最大 16 MiB）"
        ));
    }
    Ok(())
}

pub(crate) fn read_file_bounded(path: &Path, label: &str) -> Result<Vec<u8>, String> {
    let file = File::open(path).map_err(|e| format!("打开{label}失败：{e}"))?;
    let meta_len = file.metadata().map(|m| m.len()).unwrap_or(0);
    ensure_bounded_file_size(meta_len, label)?;
    let mut buf = Vec::with_capacity((meta_len as usize).min(MAX_PLUGIN_FS_BYTES as usize));
    let mut limited = file.take(MAX_PLUGIN_FS_BYTES + 1);
    limited
        .read_to_end(&mut buf)
        .map_err(|e| format!("读取{label}失败：{e}"))?;
    ensure_bounded_file_size(buf.len() as u64, label)?;
    Ok(buf)
}

/// 仅接受标准 `mio-image://v1/...`、合法单段 `media_<hash>.<ext>` 或 `mio-video://v1/...` 引用，解析为本地真实文件路径与文件名/MIME。
pub fn resolve_media_file(
    kernel: &AgentKernel,
    reference: &str,
) -> Result<(PathBuf, String, String, u64), String> {
    let trimmed = reference.trim();
    if let Some(safe_key) = crate::media_resolve::extract_safe_media_key(trimmed) {
        let (rec, path) = kernel
            .media()
            .get(&safe_key)
            .ok_or_else(|| format!("图库图片不存在：{trimmed}"))?;
        let size = std::fs::metadata(&path).map(|m| m.len()).unwrap_or(rec.size_bytes);
        return Ok((path, rec.name, rec.mime, size));
    }
    if let Some(task_id) = trimmed.strip_prefix("mio-video://v1/") {
        if task_id.is_empty()
            || task_id.contains('/')
            || task_id.contains('\\')
            || task_id.contains("..")
            || task_id.contains('\0')
        {
            return Err(format!("安全拒绝：非法视频媒体引用（{trimmed}）"));
        }
        let path = kernel
            .creation_profiles()
            .video_file_path(task_id)
            .ok_or_else(|| format!("视频文件不存在：{trimmed}"))?;
        let size = std::fs::metadata(&path).map(|m| m.len()).unwrap_or(0);
        let name = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("video.mp4")
            .to_string();
        return Ok((path, name, "video/mp4".to_string(), size));
    }
    Err(format!(
        "安全拒绝：仅接受 mio-image://v1/、media_* 或 mio-video://v1/ 媒体引用（拒绝磁盘路径：{trimmed}）"
    ))
}

pub fn media_file_info_json(kernel: &AgentKernel, reference: &str) -> Result<Value, String> {
    let (path, name, mime, size) = resolve_media_file(kernel, reference)?;
    let bytes = read_file_bounded(&path, "媒体文件")?;
    let md5 = md5_hex(&bytes);
    let sha1 = sha1_hex(&bytes);
    let first_part = &bytes[..bytes.len().min(MAX_FIRST_PART_BYTES)];
    let first_part_md5 = md5_hex(first_part);
    Ok(json!({
        "reference": reference,
        "fileName": name,
        "mime": mime,
        "mimeType": mime,
        "sizeBytes": size,
        "md5": md5,
        "sha1": sha1,
        "firstPartMd5": first_part_md5,
        "md5First10m": first_part_md5,
    }))
}

pub fn media_file_slice(
    kernel: &AgentKernel,
    reference: &str,
    offset: u64,
    length: Option<u64>,
) -> Result<(Vec<u8>, String), String> {
    let (path, _name, mime, total) = resolve_media_file(kernel, reference)?;
    if offset > total {
        return Err(format!("分片偏移越界：{offset} > {total}"));
    }
    let to_read_u64 = length.unwrap_or(total - offset).min(total - offset);
    ensure_bounded_file_size(to_read_u64, "媒体分片")?;
    let to_read = to_read_u64 as usize;
    let mut file = File::open(&path).map_err(|e| format!("打开媒体文件失败：{e}"))?;
    file.seek(SeekFrom::Start(offset))
        .map_err(|e| format!("定位媒体偏移失败：{e}"))?;
    let mut buf = vec![0u8; to_read];
    file.read_exact(&mut buf)
        .map_err(|e| format!("读取媒体分片失败：{e}"))?;
    Ok((buf, mime))
}

pub fn media_to_base64_json(kernel: &AgentKernel, reference: &str) -> Result<Value, String> {
    let (path, name, mime, size) = resolve_media_file(kernel, reference)?;
    let bytes = read_file_bounded(&path, "媒体文件")?;
    let b64 = base64::engine::general_purpose::STANDARD.encode(&bytes);
    Ok(json!({
        "reference": reference,
        "fileName": name,
        "mime": mime,
        "mimeType": mime,
        "sizeBytes": size,
        "base64": b64,
    }))
}

/// 纯 Rust RFC 1321 MD5（供 QQ Bot 官方媒体分片上传校验，零额外依赖）。
pub fn md5_hex(data: &[u8]) -> String {
    const S: [u32; 64] = [
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 5, 9, 14, 20, 5, 9, 14, 20, 5,
        9, 14, 20, 5, 9, 14, 20, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 6, 10,
        15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    ];
    const K: [u32; 64] = [
        0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee, 0xf57c0faf, 0x4787c62a, 0xa8304613,
        0xfd469501, 0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be, 0x6b901122, 0xfd987193,
        0xa679438e, 0x49b40821, 0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa, 0xd62f105d,
        0x02441453, 0xd8a1e681, 0xe7d3fbc8, 0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed,
        0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a, 0xfffa3942, 0x8771f681, 0x6d9d6122,
        0xfde5380c, 0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70, 0x289b7ec6, 0xeaa127fa,
        0xd4ef3085, 0x04881d05, 0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665, 0xf4292244,
        0x432aff97, 0xab9423a7, 0xfc93a039, 0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
        0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1, 0xf7537e82, 0xbd3af235, 0x2ad7d2bb,
        0xeb86d391,
    ];
    let mut msg = data.to_vec();
    let bit_len = (data.len() as u64).wrapping_mul(8);
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_le_bytes());

    let (mut a0, mut b0, mut c0, mut d0): (u32, u32, u32, u32) =
        (0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476);
    for chunk in msg.as_chunks::<64>().0 {
        let mut m = [0u32; 16];
        for (i, w) in m.iter_mut().enumerate() {
            *w = u32::from_le_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        let (mut a, mut b, mut c, mut d) = (a0, b0, c0, d0);
        for i in 0..64 {
            let (f, g) = match i {
                0..=15 => ((b & c) | ((!b) & d), i),
                16..=31 => ((d & b) | ((!d) & c), (5 * i + 1) % 16),
                32..=47 => (b ^ c ^ d, (3 * i + 5) % 16),
                _ => (c ^ (b | (!d)), (7 * i) % 16),
            };
            let tmp = d;
            d = c;
            c = b;
            b = b.wrapping_add(
                a.wrapping_add(f)
                    .wrapping_add(K[i])
                    .wrapping_add(m[g])
                    .rotate_left(S[i]),
            );
            a = tmp;
        }
        a0 = a0.wrapping_add(a);
        b0 = b0.wrapping_add(b);
        c0 = c0.wrapping_add(c);
        d0 = d0.wrapping_add(d);
    }
    let mut out = String::with_capacity(32);
    for word in [a0, b0, c0, d0] {
        for byte in word.to_le_bytes() {
            use std::fmt::Write;
            let _ = write!(&mut out, "{byte:02x}");
        }
    }
    out
}

/// 纯 Rust FIPS 180-4 SHA-1（供媒体摘要对齐 JVM `mio.media.fileInfo`，零额外依赖）。
pub fn sha1_hex(data: &[u8]) -> String {
    let mut msg = data.to_vec();
    let bit_len = (data.len() as u64).wrapping_mul(8);
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    let (mut h0, mut h1, mut h2, mut h3, mut h4): (u32, u32, u32, u32, u32) = (
        0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0,
    );
    for chunk in msg.as_chunks::<64>().0 {
        let mut w = [0u32; 80];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }
        let (mut a, mut b, mut c, mut d, mut e) = (h0, h1, h2, h3, h4);
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5a827999u32),
                20..=39 => (b ^ c ^ d, 0x6ed9eba1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8f1bbcdcu32),
                _ => (b ^ c ^ d, 0xca62c1d6u32),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }
    format!("{h0:08x}{h1:08x}{h2:08x}{h3:08x}{h4:08x}")
}

#[allow(dead_code)]
pub fn parse_json_obj(raw: Option<&String>) -> Map<String, Value> {
    raw.and_then(|s| serde_json::from_str::<Value>(s).ok())
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default()
}

pub(crate) async fn handle_media_voice_tools_data(
    kernel: &AgentKernel,
    plugin_id: &str,
    permissions: &[String],
    bridge_name: &str,
    args: &[String],
) -> Result<Option<String>, String> {
    match bridge_name {
        "__mio_media_info" => {
            let r = req_arg(args, 0, "reference")?;
            let info = kernel
                .media()
                .info(&r)
                .ok_or_else(|| format!("媒体不存在：{r}"))?;
            Ok(Some(serde_json::to_string(&info).map_err(|e| e.to_string())?))
        }
        "__mio_media_outbound_url" => {
            let r = req_arg(args, 0, "reference")?;
            let cfg = kernel.r2_media().settings();
            let url = kernel
                .media()
                .get_record(&r)
                .and_then(|rec| rec.r2_key)
                .filter(|_| cfg.connected && !cfg.r2_endpoint.trim().is_empty())
                .map(|key| {
                    format!(
                        "{}/{}/{}",
                        cfg.r2_endpoint.trim_end_matches('/'),
                        cfg.r2_bucket.trim(),
                        key.trim_start_matches('/')
                    )
                });
            Ok(Some(serde_json::to_string(&url).map_err(|e| e.to_string())?))
        }
        "__mio_media_to_base64" | "__mio_media_video_to_base64" => {
            let r = req_arg(args, 0, "reference")?;
            let k_bg = kernel.clone();
            let out = tokio::task::spawn_blocking(move || media_to_base64_json(&k_bg, &r))
                .await
                .map_err(|e| format!("读取媒体线程异常：{e}"))??;
            Ok(Some(out.to_string()))
        }
        "__mio_media_file_info" => {
            let r = req_arg(args, 0, "reference")?;
            let k_bg = kernel.clone();
            let out = tokio::task::spawn_blocking(move || media_file_info_json(&k_bg, &r))
                .await
                .map_err(|e| format!("读取媒体信息线程异常：{e}"))??;
            Ok(Some(out.to_string()))
        }
        "__mio_media_file_digest" => {
            let r = req_arg(args, 0, "reference")?;
            let off: u64 = args.get(1).and_then(|s| s.parse().ok()).unwrap_or(0);
            let len: Option<u64> = args
                .get(2)
                .map(|s| s.trim())
                .filter(|s| !s.is_empty())
                .map(|s| s.parse::<u64>().map_err(|_| format!("非法的 length 参数：{s}")))
                .transpose()?;
            let k_bg = kernel.clone();
            let digest = tokio::task::spawn_blocking(move || {
                let (slice, _) = media_file_slice(&k_bg, &r, off, len)?;
                Ok::<String, String>(md5_hex(&slice))
            })
            .await
            .map_err(|e| format!("计算媒体分片摘要线程异常：{e}"))??;
            Ok(Some(digest))
        }
        "__mio_media_video_info" => {
            let r = req_arg(args, 0, "reference")?;
            let k_bg = kernel.clone();
            let res = tokio::task::spawn_blocking(move || media_file_info_json(&k_bg, &r))
                .await
                .map_err(|e| format!("读取视频信息线程异常：{e}"))?;
            Ok(Some(
                res.map(|v| v.to_string())
                    .unwrap_or_else(|_| "null".to_string()),
            ))
        }
        "__mio_media_import_image" => {
            const MAX_PLUGIN_IMG_B64_BYTES: usize = (MAX_PLUGIN_FS_BYTES as usize).div_ceil(3) * 4 + 4;
            let v: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let b64 = v
                .get("base64")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            if b64.is_empty() {
                return Err("mio.media.importImage 缺少 base64 图片数据".to_string());
            }
            if b64.len() > MAX_PLUGIN_IMG_B64_BYTES {
                return Err("导入图片 base64 大小超过插件单次安全上限（最大 16 MiB）".to_string());
            }
            let name = v
                .get("name")
                .and_then(Value::as_str)
                .unwrap_or("plugin.png")
                .to_string();
            let k_bg = kernel.clone();
            let reference = tokio::task::spawn_blocking(move || {
                let bytes = base64::engine::general_purpose::STANDARD
                    .decode(&b64)
                    .map_err(|e| format!("base64 解码失败：{e}"))?;
                ensure_bounded_file_size(bytes.len() as u64, "导入图片")?;
                let mime = mio_llm::multimodal::sniff_valid_image_mime(&bytes)
                    .ok_or_else(|| "导入图片格式无效或非受支持图片魔数头".to_string())?;
                let rec = k_bg.media().upload(&name, mime, &bytes)?;
                Ok::<String, String>(rec.reference)
            })
            .await
            .map_err(|e| format!("导入图片线程异常：{e}"))??;
            Ok(Some(reference))
        }
        "__mio_media_delete" => {
            let refs: Vec<String> = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_default();
            let k_bg = kernel.clone();
            let deleted = tokio::task::spawn_blocking(move || k_bg.media().delete(&refs))
                .await
                .map_err(|e| format!("删除媒体线程异常：{e}"))?;
            Ok(Some(deleted.to_string()))
        }
        "__mio_voice_profiles" => {
            let mut list = kernel
                .db()
                .run_blocking(|d| d.list_voice_profiles())
                .await
                .map_err(|e| e.to_string())?;
            for item in &mut list {
                if let Some(obj) = item.as_object_mut() {
                    let enabled = obj.get("enabled").and_then(Value::as_bool).unwrap_or(false);
                    let has_key = obj
                        .get("apiKey")
                        .and_then(Value::as_str)
                        .is_some_and(|s| !s.trim().is_empty());
                    let has_model = obj
                        .get("model")
                        .and_then(Value::as_str)
                        .is_some_and(|s| !s.trim().is_empty());
                    obj.insert("ready".to_string(), json!(enabled && has_key && has_model));
                    obj.insert("apiKey".to_string(), json!(""));
                }
            }
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_tools_list" => {
            let list = kernel.tool_catalog();
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_tools_call" => {
            crate::plugin_host_tools::handle_tools_call(kernel, plugin_id, permissions, args).await
        }
        "__mio_memory_list" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let st = q.get("scopeType").and_then(Value::as_str).unwrap_or("global");
            let sid = q
                .get("scopeId")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let scope = if st.eq_ignore_ascii_case("workspace") && !sid.is_empty() {
                MemoryScope::workspace(sid)
            } else {
                MemoryScope::global()
            };
            let list = kernel
                .memory()
                .run_blocking(move |m| m.get_files(&scope))
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_knowledge_list" => {
            let list = kernel
                .knowledge()
                .run_blocking(|k| k.list_bases())
                .await
                .map_err(|e| e.to_string())?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_knowledge_search" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let kb_id = q
                .get("kbId")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let query = q
                .get("query")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let hits = kernel.knowledge_pipeline().search(&kb_id, &query).await?;
            Ok(Some(serde_json::to_string(&hits).map_err(|e| e.to_string())?))
        }
        "__mio_skills_list" => {
            let skills = kernel.skills().clone();
            let list = tokio::task::spawn_blocking(move || skills.list())
                .await
                .map_err(|e| format!("列举技能线程异常：{e}"))?;
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_skills_read" => {
            let name = req_arg(args, 0, "name")?;
            let skills = kernel.skills().clone();
            let name_bg = name.clone();
            let body = tokio::task::spawn_blocking(move || skills.read_text(&name_bg, "SKILL.md"))
                .await
                .map_err(|e| format!("读取技能线程异常：{e}"))?
                .ok_or_else(|| format!("技能 '{}' 不存在", name))?;
            Ok(Some(json!({ "name": name, "content": body }).to_string()))
        }
        "__mio_skills_create" => {
            let name = req_arg(args, 0, "name")?;
            let skills = kernel.skills().clone();
            let name_bg = name.clone();
            let created = tokio::task::spawn_blocking(move || skills.create(&name_bg))
                .await
                .map_err(|e| format!("创建技能线程异常：{e}"))??;
            if !created {
                return Err(format!("技能 '{name}' 已存在"));
            }
            let _ = kernel.events_tx.send(mio_model::ServerEvent::Invalidate {
                scope: mio_model::invalidate_scopes::SKILLS.to_string(),
                id: Some(name.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
            Ok(Some(json!({ "ok": true, "name": name }).to_string()))
        }
        "__mio_skills_write" => {
            const MAX_PLUGIN_SKILL_BYTES: usize = 2 * 1024 * 1024;
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let name = q
                .get("name")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "mio.skills.write 缺少必填参数 name".to_string())?
                .to_string();
            let rel = q
                .get("file")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("SKILL.md")
                .to_string();
            let content = q
                .get("content")
                .and_then(Value::as_str)
                .ok_or_else(|| "mio.skills.write 缺少必填字符串参数 content".to_string())?
                .to_string();
            if content.len() > MAX_PLUGIN_SKILL_BYTES {
                return Err(format!(
                    "技能文件内容超过插件单次安全上限（{} > {MAX_PLUGIN_SKILL_BYTES} 字节，最大 2 MiB）",
                    content.len()
                ));
            }
            let skills = kernel.skills().clone();
            let name_bg = name.clone();
            let outcome = tokio::task::spawn_blocking(move || {
                mio_tools::write_skill_file_in_base(skills.root(), &name_bg, &rel, &content, None, true)
            })
            .await
            .map_err(|e| format!("写入技能线程异常：{e}"))??;
            let _ = kernel.events_tx.send(mio_model::ServerEvent::Invalidate {
                scope: mio_model::invalidate_scopes::SKILLS.to_string(),
                id: Some(name.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
            Ok(Some(
                json!({
                    "ok": true,
                    "name": name,
                    "file": outcome.rel_path,
                    "created": outcome.created,
                    "bytes": outcome.bytes,
                    "sha256": outcome.sha256,
                })
                .to_string(),
            ))
        }
        "__mio_skills_delete" => {
            let name = req_arg(args, 0, "name")?;
            let opt_rel = match args.get(1) {
                None => None,
                Some(raw) => {
                    let trimmed = raw.trim();
                    if trimmed.is_empty() {
                        return Err("mio.skills.delete 的 relPath 不能为空字符串；如需删除整个技能请省略该参数".to_string());
                    }
                    Some(trimmed.to_string())
                }
            };
            let skills = kernel.skills().clone();
            let name_bg = name.clone();
            let outcome = tokio::task::spawn_blocking(move || {
                mio_tools::delete_skill_in_base(skills.root(), &name_bg, opt_rel.as_deref())
            })
            .await
            .map_err(|e| format!("删除技能线程异常：{e}"))??;
            let _ = kernel.events_tx.send(mio_model::ServerEvent::Invalidate {
                scope: mio_model::invalidate_scopes::SKILLS.to_string(),
                id: Some(name.clone()),
                reply_id: None,
                message: None,
                versions: None,
            });
            Ok(Some(
                json!({
                    "ok": true,
                    "name": name,
                    "deletedWholeSkill": outcome.deleted_whole_skill,
                    "file": outcome.rel_path,
                })
                .to_string(),
            ))
        }
        "__mio_automation_list" => {
            let list = kernel.automations().list();
            Ok(Some(serde_json::to_string(&list).map_err(|e| e.to_string())?))
        }
        "__mio_workspace_read" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let rel = q
                .get("path")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let root = kernel.workspaces().default_dir().to_path_buf();
            let rel_bg = rel.clone();
            let text = tokio::task::spawn_blocking(move || {
                let target = resolve_safe_path(&root, &rel_bg)?;
                let bytes = read_file_bounded(&target, "工作区文件")?;
                String::from_utf8(bytes).map_err(|e| format!("工作区文件不是有效 UTF-8：{e}"))
            })
            .await
            .map_err(|e| format!("读取工作区文件线程异常：{e}"))??;
            Ok(Some(json!({ "path": rel, "content": text }).to_string()))
        }
        "__mio_workspace_write" => {
            let q: Value = args
                .first()
                .and_then(|s| serde_json::from_str(s).ok())
                .unwrap_or_else(|| json!({}));
            let rel = q
                .get("path")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let content = q
                .get("content")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            ensure_bounded_file_size(content.len() as u64, "写入工作区文件")?;
            let root = kernel.workspaces().default_dir().to_path_buf();
            let rel_bg = rel.clone();
            tokio::task::spawn_blocking(move || {
                let target = resolve_safe_path(&root, &rel_bg)?;
                if let Some(parent) = target.parent() {
                    std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                std::fs::write(&target, content.as_bytes()).map_err(|e| e.to_string())
            })
            .await
            .map_err(|e| format!("写入工作区文件线程异常：{e}"))??;
            let _ = kernel.events_sender().send(ServerEvent::Invalidate {
                scope: invalidate_scopes::WORKSPACE.to_string(),
                id: None,
                reply_id: None,
                message: None,
                versions: None,
            });
            Ok(Some(json!({ "ok": true, "path": rel }).to_string()))
        }
        other => Err(format!("暂未实现或未授权的桥接方法：{other}")),
    }
}

/// 插件 JS 宿主桥写操作成功后的统一 `ServerEvent::Invalidate` 广播（覆盖会话/消息/助手/预设/设置/媒体/工作区）。
pub(crate) fn emit_plugin_write_invalidate(
    kernel: &AgentKernel,
    bridge_name: &str,
    args: &[String],
) {
    let first_id = args
        .first()
        .map(|s| s.trim())
        .filter(|s| !s.is_empty() && !s.starts_with('{'))
        .map(ToOwned::to_owned);
    let send = |scope: &str, id: Option<String>| {
        let _ = kernel.events_sender().send(ServerEvent::Invalidate {
            scope: scope.to_string(),
            id,
            reply_id: None,
            message: None,
            versions: None,
        });
    };
    match bridge_name {
        "__mio_sessions_create"
        | "__mio_sessions_update"
        | "__mio_sessions_update_config"
        | "__mio_sessions_delete"
        | "__mio_sessions_fork" => send(invalidate_scopes::SESSIONS, first_id),
        "__mio_messages_append" | "__mio_messages_delete" => {
            send(invalidate_scopes::MESSAGES, first_id);
            send(invalidate_scopes::SESSIONS, None);
        }
        "__mio_assistants_create" | "__mio_assistants_update" => {
            send(invalidate_scopes::ASSISTANTS, first_id);
        }
        "__mio_assistants_delete" => {
            send(invalidate_scopes::ASSISTANTS, first_id);
            send(invalidate_scopes::SESSIONS, None);
            send(invalidate_scopes::REGEX, None);
        }
        "__mio_presets_upsert" | "__mio_presets_delete" => {
            send(invalidate_scopes::PRESETS, first_id);
        }
        "__mio_settings_update" => {
            send(invalidate_scopes::CONFIG, None);
            send(invalidate_scopes::SESSIONS, None);
        }
        "__mio_agent_compact" => {
            send(invalidate_scopes::MESSAGES, first_id);
        }
        "__mio_media_import_image" | "__mio_media_delete" => {
            send(invalidate_scopes::MEDIA, first_id);
        }
        // 注：`__mio_workspace_write` 与 `__mio_workspace_delete` 已在各自真实写/删成功处单源发射
        // `invalidate_scopes::WORKSPACE`（含删除不存在文件返回 `"false"` 时不发射的精确语义），此处禁止二次广播。
        "__mio_memory_write" | "__mio_memory_delete" => send(invalidate_scopes::MEMORY, None),
        "__mio_knowledge_create_base"
        | "__mio_knowledge_delete_base"
        | "__mio_knowledge_import_text"
        | "__mio_knowledge_delete_doc" => send(invalidate_scopes::KNOWLEDGE, first_id),
        "__mio_automation_upsert" | "__mio_automation_delete" => {
            send(invalidate_scopes::AUTOMATIONS, first_id);
        }
        "__mio_skills_create" | "__mio_skills_write" | "__mio_skills_delete" => {
            let id = first_id.or_else(|| {
                args.first()
                    .and_then(|s| serde_json::from_str::<Value>(s).ok())
                    .and_then(|v| v.get("name").and_then(Value::as_str).map(ToOwned::to_owned))
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
            });
            send(invalidate_scopes::SKILLS, id);
        }
        _ => {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn md5_and_sha1_match_rfc_test_vectors() {
        assert_eq!(md5_hex(b""), "d41d8cd98f00b204e9800998ecf8427e");
        assert_eq!(md5_hex(b"abc"), "900150983cd24fb0d6963f7d28e17f72");
        assert_eq!(sha1_hex(b""), "da39a3ee5e6b4b0d3255bfef95601890afd80709");
        assert_eq!(
            sha1_hex(b"abc"),
            "a9993e364706816aba3e25717850c26c9cd0d89d"
        );
    }

    #[tokio::test]
    async fn plugin_fs_ops_enforce_16_mib_cap_and_run_via_spawn_blocking() {
        let dir = std::env::temp_dir().join(format!("mio-plg-fs-cap-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());

        // 1. 正例边界：正常大小写入与读取成功
        let write_ok = handle_media_voice_tools_data(
            &kernel,
            "plg-fs",
            &["workspace.write".into()],
            "__mio_workspace_write",
            &[json!({ "path": "notes/ok.txt", "content": "hello mio" }).to_string()],
        )
        .await;
        assert!(write_ok.is_ok(), "got: {write_ok:?}");

        let read_ok = handle_media_voice_tools_data(
            &kernel,
            "plg-fs",
            &["workspace.read".into()],
            "__mio_workspace_read",
            &[json!({ "path": "notes/ok.txt" }).to_string()],
        )
        .await
        .unwrap()
        .unwrap();
        assert!(read_ok.contains("hello mio"));

        // 2. 反例：超过 16 MiB 必须被 ensure_bounded_file_size 与 read_file_bounded 拒绝
        assert!(ensure_bounded_file_size(MAX_PLUGIN_FS_BYTES, "ok").is_ok());
        assert!(ensure_bounded_file_size(MAX_PLUGIN_FS_BYTES + 1, "oversize").is_err());

        let huge_path = kernel.workspaces().default_dir().join("huge.bin");
        let f = File::create(&huge_path).unwrap();
        f.set_len(MAX_PLUGIN_FS_BYTES + 1).unwrap();
        drop(f);
        let read_huge = handle_media_voice_tools_data(
            &kernel,
            "plg-fs",
            &["workspace.read".into()],
            "__mio_workspace_read",
            &[json!({ "path": "huge.bin" }).to_string()],
        )
        .await;
        assert!(read_huge.is_err(), "reading >16 MiB file must be rejected");

        // 3. 反例：插件导入图片必须先验 base64 上限与图片魔数头，拒绝伪造文本/脚本负载
        let bad_img = handle_media_voice_tools_data(
            &kernel,
            "plg-img",
            &["media.write".into()],
            "__mio_media_import_image",
            &[json!({
                "name": "evil.png",
                "base64": base64::engine::general_purpose::STANDARD.encode(b"<script>alert(1)</script>")
            })
            .to_string()],
        )
        .await;
        assert!(bad_img.is_err(), "non-image payload must be rejected by magic header check");

        // 4. 正反例：resolve_media_file 接受 media_* 与 mio-image://v1/media_*，同时严拒磁盘路径与路径穿越
        let tiny_png = base64::engine::general_purpose::STANDARD
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2dIAAAAASUVORK5CYII=")
            .unwrap();
        let rec = kernel.media().upload("t.png", "image/png", &tiny_png).unwrap();
        assert!(resolve_media_file(&kernel, &rec.reference).is_ok());
        assert!(resolve_media_file(&kernel, &format!("mio-image://v1/{}", rec.reference)).is_ok());
        for bad in ["../secret.png", "/etc/passwd", "media_../../evil.png", "mio-video://v1/../../evil"] {
            assert!(resolve_media_file(&kernel, bad).is_err(), "must reject unsafe ref: {bad}");
        }

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn plugin_skills_write_bridge_creates_writes_deletes_and_isolates_read_only_plugins() {
        let dir = std::env::temp_dir().join(format!("mio-plg-skills-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());
        let mut rx = kernel.events_sender().subscribe();

        let script = r##"
async function probe_read_only() {
  return {
    create: typeof (mio.skills && mio.skills.create),
    write: typeof (mio.skills && mio.skills.write),
    del: typeof (mio.skills && mio.skills.delete),
    read: typeof (mio.skills && mio.skills.read),
  };
}
async function run_lifecycle() {
  const c = await mio.skills.create("plg-skill");
  const w1 = await mio.skills.write("plg-skill", "---\nname: plg-skill\ndescription: From plugin\n---\nBody\n");
  const w2 = await mio.skills.write("plg-skill", "references/guide.md", "# Guide");
  const w3 = await mio.skills.write({ name: "plg-skill", file: "references/obj.md", content: "# Obj" });
  const d1 = await mio.skills.delete("plg-skill", "references/guide.md");
  let blankRejected = false;
  try {
    await mio.skills.delete("plg-skill", "");
  } catch (e) {
    blankRejected = true;
  }
  const d2 = await mio.skills.delete("plg-skill");
  return { c, w1, w2, w3, d1, blankRejected, d2 };
}
"##;
        let read_opts = mio_plugin::PluginInvokeOptions::basic("plg-ro", vec!["skills.read".into()]);
        let ro_raw = kernel
            .plugin_runtime()
            .quickjs
            .invoke_script_handler(script, "probe_read_only", &Map::new(), &json!({}), &read_opts)
            .await
            .expect("read-only plugin script must run");
        let ro: Value = serde_json::from_str(&ro_raw).unwrap();
        assert_eq!(ro["read"], "function");
        assert_eq!(ro["create"], "undefined");
        assert_eq!(ro["write"], "undefined");
        assert_eq!(ro["del"], "undefined");

        let write_opts = mio_plugin::PluginInvokeOptions::basic("plg-rw", vec!["skills.write".into()]);
        let rw_raw = kernel
            .plugin_runtime()
            .quickjs
            .invoke_script_handler(script, "run_lifecycle", &Map::new(), &json!({}), &write_opts)
            .await
            .expect("skills.write plugin lifecycle must succeed");
        let rw: Value = serde_json::from_str(&rw_raw).unwrap();
        assert_eq!(rw["c"]["ok"], true);
        assert_eq!(rw["w1"]["file"], "SKILL.md");
        assert_eq!(rw["w2"]["file"], "references/guide.md");
        assert_eq!(rw["w3"]["file"], "references/obj.md");
        assert_eq!(rw["d1"]["deletedWholeSkill"], false);
        assert_eq!(rw["blankRejected"], true);
        assert_eq!(rw["d2"]["deletedWholeSkill"], true);
        assert!(!kernel.skills().root().join("plg-skill").exists());

        let mut skill_ev_count = 0usize;
        while let Ok(ev) = rx.try_recv() {
            if let ServerEvent::Invalidate { scope, .. } = ev {
                if scope == invalidate_scopes::SKILLS {
                    skill_ev_count += 1;
                }
            }
        }
        assert!(skill_ev_count >= 6, "expected >=6 SKILLS invalidations, got {skill_ev_count}");

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn plugin_workspace_write_and_delete_emit_single_invalidation_and_skip_missing_delete() {
        let dir = std::env::temp_dir().join(format!("mio-plg-ws-inv-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = mio_db::MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).unwrap();
        let kernel = AgentKernel::with_data_dir(db, dir.clone());
        let mut rx = kernel.events_sender().subscribe();

        let script = r#"
async function do_write() {
  return await mio.workspace.write({ path: "single_inv.txt", content: "hello" });
}
async function do_delete_existing() {
  return await mio.workspace.delete({ path: "single_inv.txt" });
}
async function do_delete_missing() {
  return await mio.workspace.delete({ path: "never_existed.txt" });
}
"#;
        let opts = mio_plugin::PluginInvokeOptions::basic(
            "plg-ws-inv",
            vec!["workspace.read".into(), "workspace.write".into()],
        );
        let drain_ws_count = |rx: &mut tokio::sync::broadcast::Receiver<ServerEvent>| {
            let mut count = 0usize;
            while let Ok(ev) = rx.try_recv() {
                if let ServerEvent::Invalidate { scope, .. } = ev {
                    if scope == invalidate_scopes::WORKSPACE {
                        count += 1;
                    }
                }
            }
            count
        };

        // 1. write 成功后仅广播 1 次 WORKSPACE
        let w_raw = kernel
            .plugin_runtime()
            .quickjs
            .invoke_script_handler(script, "do_write", &Map::new(), &json!({}), &opts)
            .await
            .expect("workspace.write must succeed");
        let w_val: Value = serde_json::from_str(&w_raw).unwrap();
        assert_eq!(w_val["ok"], true);
        assert_eq!(
            drain_ws_count(&mut rx),
            1,
            "workspace.write must emit WORKSPACE invalidation exactly once"
        );

        // 2. delete 已存在文件返回 true 且仅广播 1 次 WORKSPACE
        let d_ok_raw = kernel
            .plugin_runtime()
            .quickjs
            .invoke_script_handler(script, "do_delete_existing", &Map::new(), &json!({}), &opts)
            .await
            .expect("workspace.delete existing must succeed");
        assert_eq!(serde_json::from_str::<Value>(&d_ok_raw).unwrap(), Value::Bool(true));
        assert_eq!(
            drain_ws_count(&mut rx),
            1,
            "workspace.delete on existing file must emit WORKSPACE invalidation exactly once"
        );

        // 3. delete 不存在文件返回 false 且 0 广播
        let d_miss_raw = kernel
            .plugin_runtime()
            .quickjs
            .invoke_script_handler(script, "do_delete_missing", &Map::new(), &json!({}), &opts)
            .await
            .expect("workspace.delete missing must succeed with false");
        assert_eq!(serde_json::from_str::<Value>(&d_miss_raw).unwrap(), Value::Bool(false));
        assert_eq!(
            drain_ws_count(&mut rx),
            0,
            "workspace.delete on missing file must not emit WORKSPACE invalidation"
        );

        let _ = std::fs::remove_dir_all(&dir);
    }
}
