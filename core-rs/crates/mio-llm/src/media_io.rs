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
