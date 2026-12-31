//! 本地媒体安全路径校验、URI 剥离、有界文件读取与视频魔数头嗅探原语。

use std::path::{Component, Path, PathBuf, Prefix};

fn is_verbatim_local_drive_str(s: &str) -> bool {
    let Some(rest) = s.strip_prefix(r"\\?\") else {
        return false;
    };
    let b = rest.as_bytes();
    b.len() >= 3 && b[0].is_ascii_alphabetic() && b[1] == b':' && matches!(b[2], b'\\' | b'/')
}

pub(crate) fn has_unsafe_local_media_components(path: &Path) -> bool {
    let raw = path.to_string_lossy();
    if raw.contains('\0')
        || raw.starts_with("//")
        || raw.starts_with(r"\/")
        || raw.starts_with(r"/\")
        || (raw.starts_with(r"\\") && !is_verbatim_local_drive_str(&raw))
    {
        return true;
    }
    path.components().any(|c| match c {
        Component::ParentDir => true,
        Component::Prefix(p) => matches!(
            p.kind(),
            Prefix::UNC(_, _)
                | Prefix::VerbatimUNC(_, _)
                | Prefix::DeviceNS(_)
                | Prefix::Verbatim(_)
        ),
        Component::Normal(seg) => seg.to_string_lossy().contains(':'),
        _ => false,
    })
}

fn is_safe_local_media_path(path: &Path) -> bool {
    path.is_absolute() && !has_unsafe_local_media_components(path)
}

/// 在任何 `std::fs::metadata` 之前，拦截 UNC、混合斜杠、设备命名空间、非空 authority `file://` 与 NTFS ADS `:`。
pub fn parse_safe_local_media_path(raw: &str) -> Option<PathBuf> {
    let stripped = strip_file_uri(raw);
    if stripped.is_empty() {
        return None;
    }
    let path = PathBuf::from(stripped);
    is_safe_local_media_path(&path).then_some(path)
}

fn has_ntfs_ads_colon(path: &Path) -> bool {
    path.components().any(|c| match c {
        Component::Normal(seg) => seg.to_string_lossy().contains(':'),
        _ => false,
    })
}

/// 单源内部敏感文件黑名单：严禁通过 `/api/v1/files/*`、`/assistants/{id}/asset`、本地媒体解析
/// 或聊天附件文档读取任何位于资产/工作区子目录内的凭据、密钥、SQLite 数据库、临时文件、NTFS ADS 或内部索引元数据文件。
pub fn is_denied_internal_file(path: &Path) -> bool {
    if has_ntfs_ads_colon(path) {
        return true;
    }
    let Some(raw_name) = path.file_name().and_then(|s| s.to_str()) else {
        return true;
    };
    let clean = raw_name
        .trim()
        .trim_end_matches(['.', ' '])
        .to_ascii_lowercase();
    if clean.is_empty() {
        return true;
    }
    if matches!(
        clean.as_str(),
        "r2_settings.json"
            | "media-credentials.json"
            | "index.json"
            | "web_auth.json"
            | "state.json"
            | "enabled.json"
            | "ui_enabled.json"
            | "server_settings.json"
            | "comfy_jobs.json"
            | "comfy_jobs_meta.json"
            | "video_tasks.json"
            | "server.json"
            | "trusted_workspace_hooks.json"
            | "creation_tasks.json"
            | "voice_profiles.json"
            | "image_profiles.json"
            | "video_profiles.json"
    ) || clean.starts_with(".env.")
    {
        return true;
    }
    const DENIED_SUFFIXES: &[&str] = &[
        ".db",
        ".db-wal",
        ".db-shm",
        ".db-journal",
        ".sqlite",
        ".sqlite3",
        ".key",
        ".pem",
        ".p12",
        ".jks",
        ".keystore",
        ".dpapi",
        ".tmp",
        ".env",
    ];
    DENIED_SUFFIXES.iter().any(|sfx| clean.ends_with(sfx))
}

/// 严格在受控附件根目录内有界读取本地文本附件摘要（Fail-Closed）：
/// - `allowed_roots` 为空时一律拒绝读盘；
/// - `fs::canonicalize` 消解符号链接后校验严格落于受控根目录内部，且命中内部敏感文件黑名单一律拒绝；
/// - 最多读取 `max_read_bytes` 字节，按合法 UTF-8 字符边界截断并最多返回 `max_chars` 字符。
pub fn read_authorized_local_document_snippet(
    url: &str,
    allowed_roots: &[PathBuf],
    max_read_bytes: usize,
    max_chars: usize,
) -> Option<(PathBuf, String, bool)> {
    use std::io::Read;
    if allowed_roots.is_empty() || max_read_bytes == 0 || max_chars == 0 {
        return None;
    }
    let candidate = parse_safe_local_media_path(url)?;
    let canonical = std::fs::canonicalize(&candidate).ok()?;
    if is_denied_internal_file(&canonical) {
        return None;
    }
    let in_allowed = allowed_roots.iter().any(|root| {
        std::fs::canonicalize(root)
            .map(|cr| canonical.starts_with(&cr) && canonical != cr)
            .unwrap_or(false)
    });
    if !in_allowed {
        return None;
    }
    let meta = std::fs::metadata(&canonical).ok()?;
    if !meta.is_file() {
        return None;
    }
    let file = std::fs::File::open(&canonical).ok()?;
    let mut bytes = Vec::new();
    file.take((max_read_bytes as u64).saturating_add(1))
        .read_to_end(&mut bytes)
        .ok()?;
    let hit_byte_cap = bytes.len() > max_read_bytes;
    if hit_byte_cap {
        bytes.truncate(max_read_bytes);
    }
    let valid_len = match std::str::from_utf8(&bytes) {
        Ok(_) => bytes.len(),
        Err(e) if hit_byte_cap && e.error_len().is_none() => e.valid_up_to(),
        Err(_) => return None,
    };
    let raw = std::str::from_utf8(&bytes[..valid_len]).ok()?;
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let count = trimmed.chars().count();
    let snippet: String = trimmed.chars().take(max_chars).collect();
    let truncated = hit_byte_cap || count > max_chars;
    Some((canonical, snippet, truncated))
}

/// 将受信内置截屏工具（`browser_screenshot` / `device_screenshot`）产出的本地截图路径即时编码为内联 `(mime_type, base64)`：
/// - 经 `parse_safe_local_media_path` 拦截 UNC / ADS / 路径穿越，再 `canonicalize` 校验绝非内部敏感文件；
/// - 经 `encode_image_file` 校验魔数头、20 MiB 上限并缩放重编码，确保临时/缓存/工作区截图发往视觉模型时不会被 `MediaResolver` 白名单误拦，
///   同时无需放宽用户消息/历史附件的 `allowed_roots` 边界。
pub fn encode_trusted_local_image_for_tool(raw: &str) -> Option<(String, String)> {
    encode_trusted_local_image_for_tool_with(raw, None)
}

pub fn encode_trusted_local_image_for_tool_with(
    raw: &str,
    encoder: Option<&crate::util::HostImageEncoderFn>,
) -> Option<(String, String)> {
    let candidate = parse_safe_local_media_path(raw)?;
    let canonical = std::fs::canonicalize(&candidate).ok()?;
    if is_denied_internal_file(&canonical) {
        return None;
    }
    crate::util::encode_image_file_with(&canonical, None, encoder)
}

pub(crate) fn read_file_header(path: &Path, max_bytes: usize) -> Option<Vec<u8>> {
    use std::io::Read;
    let file = std::fs::File::open(path).ok()?;
    let mut buf = Vec::with_capacity(max_bytes);
    file.take(max_bytes as u64).read_to_end(&mut buf).ok()?;
    Some(buf)
}

pub(crate) fn read_bounded_file(path: &Path, max_bytes: usize) -> Option<Vec<u8>> {
    use std::io::Read;
    let meta = std::fs::metadata(path).ok()?;
    if !meta.is_file() || meta.len() == 0 || meta.len() > max_bytes as u64 {
        return None;
    }
    let file = std::fs::File::open(path).ok()?;
    let mut buf = Vec::with_capacity((meta.len() as usize).min(max_bytes));
    file.take((max_bytes as u64).saturating_add(1))
        .read_to_end(&mut buf)
        .ok()?;
    if buf.is_empty() || buf.len() > max_bytes {
        return None;
    }
    Some(buf)
}

/// 严格校验 MP4 / MOV / WebM 视频文件魔数头；拒绝文本、密钥、SQLite、JSON 或伪装图片字节。
pub fn sniff_valid_video_mime(bytes: &[u8]) -> Option<&'static str> {
    if bytes.len() >= 12 && &bytes[4..8] == b"ftyp" {
        let box_size = u32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
        if box_size >= 12 {
            return match &bytes[8..12] {
                b"qt  " => Some("video/quicktime"),
                b"isom" | b"iso2" | b"iso3" | b"iso4" | b"iso5" | b"iso6" | b"mp41" | b"mp42"
                | b"M4V " | b"m4v " | b"avc1" | b"av01" | b"hev1" | b"hvc1" | b"mp71" | b"dash"
                | b"msdh" | b"msix" | b"f4v " | b"MSNV" | b"3gp4" | b"3gp5" | b"3gp6" | b"3gp7"
                | b"3g2a" => Some("video/mp4"),
                _ => None,
            };
        }
    }
    if bytes.len() >= 4 && bytes.starts_with(&[0x1A, 0x45, 0xDF, 0xA3]) {
        return Some("video/webm");
    }
    None
}

/// 跨平台剥离 `file://` URI 并解码 `%XX` 百分号转义（Windows `file:///D:/My%20File` -> `D:/My File`）；
/// 对 UNC、混合斜杠、设备路径、非空 authority `file://host/...` 与 NTFS ADS `:` 返回空串，避免后续触发 SMB 出站。
pub fn strip_file_uri(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.contains('\0')
        || trimmed.starts_with("//")
        || trimmed.starts_with(r"\/")
        || trimmed.starts_with(r"/\")
        || (trimmed.starts_with(r"\\") && !is_verbatim_local_drive_str(trimmed))
    {
        return String::new();
    }
    let candidate = if trimmed
        .as_bytes()
        .get(..7)
        .is_some_and(|p| p.eq_ignore_ascii_case(b"file://"))
    {
        let after_scheme = &trimmed[7..];
        if !after_scheme.starts_with('/') {
            return String::new();
        }
        let decoded = percent_decode_path(after_scheme);
        if decoded.contains('\0') {
            return String::new();
        }
        let Some(rest) = decoded.strip_prefix('/') else {
            return String::new();
        };
        if rest.is_empty() || rest.starts_with('/') || rest.starts_with('\\') {
            return String::new();
        }
        let b = rest.as_bytes();
        if b.len() >= 2 && b[0].is_ascii_alphabetic() && b[1] == b':' {
            rest.to_string()
        } else {
            format!("/{rest}")
        }
    } else {
        trimmed.to_string()
    };
    if has_unsafe_local_media_components(Path::new(&candidate)) {
        return String::new();
    }
    candidate
}

fn percent_decode_path(s: &str) -> String {
    if !s.contains('%') {
        return s.to_string();
    }
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8(out).unwrap_or_else(|_| s.to_string())
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}
