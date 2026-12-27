//! 跨根目录原子技能变更、附属文件枚举与确定性目录包 SHA-256 计算原语。

use crate::registry::resolve_safe_path;
use crate::skills::{
    sanitize_skill_name, validate_new_skill_name, validate_skill_md_content,
    MAX_SKILL_SCAN_ENTRIES, MAX_SKILL_TEXT_BYTES,
};
use sha2::{Digest, Sha256};
use std::fmt::Write;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use uuid::Uuid;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SkillMutationOutcome {
    pub created: bool,
    pub rel_path: String,
    pub bytes: usize,
    pub sha256: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SkillDeleteOutcome {
    pub deleted_whole_skill: bool,
    pub rel_path: Option<String>,
}

const SYMLINK_REJECT_ERR: &str = "安全拦截：技能目录包含符号链接，已拒绝计算信任指纹";
const INTERNAL_TEMP_REJECT_ERR: &str = "安全拦截：禁止读写或删除技能内部临时文件（.mio_skill_*.tmp）";
const TRAILING_DOT_REJECT_ERR: &str = "安全拦截：文件路径段不能以点号或空格结尾";
const MAX_SKILL_BUNDLE_TOTAL_BYTES: u64 = 16 * 1024 * 1024;

fn has_trailing_dot_or_space_segment(rel_path: &str) -> bool {
    rel_path.split(['/', '\\']).any(|seg| {
        !seg.is_empty()
            && seg != "."
            && seg != ".."
            && (seg.ends_with('.') || seg.ends_with(' '))
    })
}

fn ensure_no_symlink_in_rel(base_dir: &Path, rel_path: &str) -> Result<(), String> {
    let mut cur = base_dir.to_path_buf();
    for seg in rel_path.split(['/', '\\']) {
        if seg.is_empty() || seg == "." {
            continue;
        }
        cur.push(seg);
        if let Ok(meta) = fs::symlink_metadata(&cur) {
            if is_reparse_or_symlink(&meta) {
                return Err(format!("安全拦截：路径包含符号链接或重解析点：{rel_path}"));
            }
        }
    }
    Ok(())
}

/// 判断单个文件名是否为技能原子写入使用的内部临时文件（`.mio_skill_*.tmp`，ASCII 大小写不敏感并忽略 Windows 尾随点/空格）。
pub fn is_internal_skill_temp_name(name: &str) -> bool {
    let lower = name.trim_end_matches(['.', ' ']).to_ascii_lowercase();
    lower.starts_with(".mio_skill_") && lower.ends_with(".tmp")
}

/// 判断相对路径中任意路径段（按 `/` 或 `\` 切分）是否为内部临时文件 `.mio_skill_*.tmp`。
pub fn has_internal_skill_temp_segment(rel_path: &str) -> bool {
    rel_path.split(['/', '\\']).any(is_internal_skill_temp_name)
}

fn is_reparse_or_symlink(meta: &fs::Metadata) -> bool {
    if meta.file_type().is_symlink() {
        return true;
    }
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const FILE_ATTRIBUTE_REPARSE_POINT: u32 = 0x0400;
        if (meta.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT) != 0 {
            return true;
        }
    }
    false
}

fn hex_lower(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

fn sha256_hex(bytes: &[u8]) -> String {
    hex_lower(&Sha256::digest(bytes))
}

fn read_bytes_checked(path: &Path) -> Result<Vec<u8>, String> {
    let meta = fs::symlink_metadata(path).map_err(|e| format!("无法读取文件元数据：{e}"))?;
    if is_reparse_or_symlink(&meta) {
        return Err(SYMLINK_REJECT_ERR.to_string());
    }
    if !meta.file_type().is_file() {
        return Err("目标路径不是常规文件".to_string());
    }
    if meta.len() > MAX_SKILL_TEXT_BYTES as u64 {
        return Err(format!("文件体积超过 {} 字节上限", MAX_SKILL_TEXT_BYTES));
    }
    let file = fs::File::open(path).map_err(|e| format!("无法打开文件：{e}"))?;
    let mut buf = Vec::with_capacity((meta.len() as usize).min(MAX_SKILL_TEXT_BYTES));
    file.take((MAX_SKILL_TEXT_BYTES as u64).saturating_add(1))
        .read_to_end(&mut buf)
        .map_err(|e| format!("读取文件失败：{e}"))?;
    if buf.len() > MAX_SKILL_TEXT_BYTES {
        return Err(format!("文件体积超过 {} 字节上限", MAX_SKILL_TEXT_BYTES));
    }
    Ok(buf)
}

fn normalize_rel_to(base: &Path, target: &Path, fallback: &str) -> String {
    target
        .strip_prefix(base)
        .map(|p| p.to_string_lossy().replace('\\', "/"))
        .unwrap_or_else(|_| fallback.replace('\\', "/"))
}

fn ensure_safe_skill_dir(base_dir: &Path, skill_name: &str) -> Result<PathBuf, String> {
    let skill_dir = resolve_safe_path(base_dir, skill_name)?;
    if let Ok(meta) = fs::symlink_metadata(&skill_dir) {
        if is_reparse_or_symlink(&meta) {
            return Err(format!("安全拦截：技能目录「{skill_name}」是符号链接"));
        }
        if !meta.file_type().is_dir() {
            return Err(format!("技能路径「{skill_name}」不是目录"));
        }
    }
    Ok(skill_dir)
}

fn check_if_sha256_digest(current: Option<&str>, if_sha256: Option<&str>) -> Result<(), String> {
    let Some(expected) = if_sha256.map(str::trim).filter(|s| !s.is_empty()) else {
        return Ok(());
    };
    if expected.eq_ignore_ascii_case("new") {
        if current.is_some() {
            return Err("目标文件已存在（if_sha256=\"new\" 要求仅新建）".to_string());
        }
        return Ok(());
    }
    let Some(digest) = current else {
        return Err(format!(
            "目标文件不存在，无法匹配 if_sha256（期望 {expected}）"
        ));
    };
    if expected.len() < 8 || !expected.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err("if_sha256 必须为 \"new\" 或至少 8 位十六进制 SHA-256 前缀".to_string());
    }
    if !digest.starts_with(&expected.to_ascii_lowercase()) {
        return Err(format!(
            "SHA-256 校验不匹配：期望 {expected}，当前为 {}（{digest}）",
            &digest[..12]
        ));
    }
    Ok(())
}

fn check_if_sha256(target: &Path, existed: bool, if_sha256: Option<&str>) -> Result<(), String> {
    let Some(expected) = if_sha256.map(str::trim).filter(|s| !s.is_empty()) else {
        return Ok(());
    };
    if !existed {
        return check_if_sha256_digest(None, Some(expected));
    }
    if expected.eq_ignore_ascii_case("new") {
        return check_if_sha256_digest(Some(""), Some(expected));
    }
    let current = skill_file_sha256(target)
        .ok_or_else(|| "无法计算目标文件当前 SHA-256".to_string())?;
    check_if_sha256_digest(Some(&current), Some(expected))
}

fn atomic_write_skill_bytes(target: &Path, bytes: &[u8]) -> Result<(), String> {
    let parent = target
        .parent()
        .ok_or_else(|| "目标文件路径缺少父目录".to_string())?;
    let tmp = parent.join(format!(".mio_skill_{}.tmp", Uuid::new_v4()));
    if let Err(e) = fs::write(&tmp, bytes) {
        let _ = fs::remove_file(&tmp);
        return Err(format!("写入临时文件失败：{e}"));
    }
    if let Err(e) = fs::rename(&tmp, target) {
        let _ = fs::remove_file(&tmp);
        return Err(format!("原子替换目标文件失败：{e}"));
    }
    Ok(())
}

fn remove_path_no_follow(target: &Path) -> Result<(), String> {
    let meta = fs::symlink_metadata(target).map_err(|e| e.to_string())?;
    if is_reparse_or_symlink(&meta) {
        #[cfg(windows)]
        {
            if let Err(file_err) = fs::remove_file(target) {
                fs::remove_dir(target).map_err(|_| file_err.to_string())?;
            }
        }
        #[cfg(not(windows))]
        {
            fs::remove_file(target).map_err(|e| e.to_string())?;
        }
    } else if meta.file_type().is_dir() {
        fs::remove_dir_all(target).map_err(|e| e.to_string())?;
    } else {
        fs::remove_file(target).map_err(|e| e.to_string())?;
    }
    Ok(())
}

fn collect_skill_files(skill_dir: &Path, reject_symlinks: bool) -> Result<Vec<(String, PathBuf)>, String> {
    if reject_symlinks {
        let root_meta = fs::symlink_metadata(skill_dir)
            .map_err(|e| format!("无法读取技能目录元数据：{e}"))?;
        if is_reparse_or_symlink(&root_meta) {
            return Err(SYMLINK_REJECT_ERR.to_string());
        }
        if !root_meta.file_type().is_dir() {
            return Err("目标技能路径不是目录".to_string());
        }
    }
    let canon_dir = fs::canonicalize(skill_dir).map_err(|e| format!("无法规范化技能目录：{e}"))?;
    if !canon_dir.is_dir() {
        return Err("目标技能路径不是目录".to_string());
    }
    let mut visited = 0usize;
    let mut stack = vec![canon_dir.clone()];
    let mut files = Vec::new();
    while let Some(cur) = stack.pop() {
        let rd = match fs::read_dir(&cur) {
            Ok(rd) => rd,
            Err(e) if !reject_symlinks => {
                let _ = e;
                continue;
            }
            Err(e) => return Err(format!("读取技能目录失败：{e}")),
        };
        for item in rd {
            let entry = match item {
                Ok(entry) => entry,
                Err(e) if !reject_symlinks => {
                    let _ = e;
                    continue;
                }
                Err(e) => return Err(format!("遍历技能目录条目失败：{e}")),
            };
            visited += 1;
            if visited > MAX_SKILL_SCAN_ENTRIES {
                if reject_symlinks {
                    return Err(format!("技能目录条目超过 {MAX_SKILL_SCAN_ENTRIES} 上限"));
                }
                break;
            }
            let path = entry.path();
            let meta = match fs::symlink_metadata(&path) {
                Ok(m) => m,
                Err(e) if !reject_symlinks => {
                    let _ = e;
                    continue;
                }
                Err(e) => return Err(format!("读取条目元数据失败：{e}")),
            };
            // 先拦截符号链接/NTFS 重解析点，避免隐藏链接绕过信任指纹校验
            if is_reparse_or_symlink(&meta) {
                if reject_symlinks {
                    return Err(SYMLINK_REJECT_ERR.to_string());
                }
                continue;
            }
            let entry_name = entry.file_name().to_string_lossy().to_string();
            if is_internal_skill_temp_name(&entry_name) {
                if meta.file_type().is_dir() {
                    // 严禁跳过名为 .mio_skill_*.tmp 的目录（防隐藏脚本/软链绕过整包 SHA-256 校验）
                    if reject_symlinks {
                        return Err(INTERNAL_TEMP_REJECT_ERR.to_string());
                    }
                    stack.push(path);
                }
                continue;
            }
            if meta.file_type().is_dir() {
                stack.push(path);
            } else if meta.file_type().is_file() {
                let rel = normalize_rel_to(&canon_dir, &path, "");
                if !rel.is_empty() {
                    files.push((rel, path));
                }
            }
        }
    }
    files.sort_by(|a, b| a.0.cmp(&b.0));
    Ok(files)
}

/// 有界读取单文件并返回 64 位小写 hex SHA-256（符号链接、不可读或超过 2 MiB 时返回 `None`）。
pub fn skill_file_sha256(path: &Path) -> Option<String> {
    let bytes = read_bytes_checked(path).ok()?;
    Some(sha256_hex(&bytes))
}

/// 确定性计算技能目录包 SHA-256（拒绝目录内任意符号链接/重解析点并强制 16 MiB 总包体积上限），
/// 返回 `(bundle_sha256, auxiliary_files, total_bytes)`。
pub fn compute_skill_dir_bundle_sha256(skill_dir: &Path) -> Result<(String, Vec<String>, u64), String> {
    let files = collect_skill_files(skill_dir, true)?;
    let mut outer = Sha256::new();
    let mut auxiliary_files = Vec::new();
    let mut total_bytes = 0u64;
    for (rel_path, path) in files {
        let bytes = read_bytes_checked(&path)?;
        total_bytes = total_bytes.saturating_add(bytes.len() as u64);
        if total_bytes > MAX_SKILL_BUNDLE_TOTAL_BYTES {
            return Err(format!(
                "安全拦截：技能目录总大小超过 {} 字节上限（16 MiB），已拒绝计算信任指纹",
                MAX_SKILL_BUNDLE_TOTAL_BYTES
            ));
        }
        let digest = sha256_hex(&bytes);
        outer.update(format!("{rel_path}\0{digest}\0").as_bytes());
        if !rel_path.eq_ignore_ascii_case("SKILL.md") {
            auxiliary_files.push(rel_path);
        }
    }
    Ok((hex_lower(&outer.finalize()), auxiliary_files, total_bytes))
}

/// 枚举技能目录内的附属文件相对路径（跳过符号链接与内部 `.mio_skill_*.tmp` 临时文件，排除 `SKILL.md`），按字典序排序并截断至 `max_entries`。
pub fn list_skill_auxiliary_files(skill_dir: &Path, max_entries: usize) -> Vec<String> {
    if max_entries == 0 || !skill_dir.is_dir() {
        return Vec::new();
    }
    let Ok(files) = collect_skill_files(skill_dir, false) else {
        return Vec::new();
    };
    files
        .into_iter()
        .map(|(rel, _)| rel)
        .filter(|rel| rel != "SKILL.md")
        .take(max_entries)
        .collect()
}

/// 在指定技能根目录下原子写入 `SKILL.md` 或附属文件，支持 `if_sha256` 乐观并发控制与新建校验。
pub fn write_skill_file_in_base(
    base_dir: &Path,
    skill_name: &str,
    rel_path: &str,
    content: &str,
    if_sha256: Option<&str>,
    allow_create_dir: bool,
) -> Result<SkillMutationOutcome, String> {
    if content.len() > MAX_SKILL_TEXT_BYTES {
        return Err(format!("文件内容超过 {} 字节上限", MAX_SKILL_TEXT_BYTES));
    }
    let candidate = sanitize_skill_name(skill_name)?;
    let probe_dir = base_dir.join(&candidate);
    let safe_name = if fs::symlink_metadata(&probe_dir).is_err() {
        validate_new_skill_name(skill_name)?
    } else {
        candidate
    };
    let skill_dir = ensure_safe_skill_dir(base_dir, &safe_name)?;
    let rel = if rel_path.trim().is_empty() {
        "SKILL.md"
    } else {
        rel_path.trim()
    };
    if has_trailing_dot_or_space_segment(rel) {
        return Err(TRAILING_DOT_REJECT_ERR.to_string());
    }
    if has_internal_skill_temp_segment(rel) {
        return Err(INTERNAL_TEMP_REJECT_ERR.to_string());
    }
    ensure_no_symlink_in_rel(&skill_dir, rel)?;
    let target = resolve_safe_path(&skill_dir, rel)?;
    if target == skill_dir {
        return Err("目标文件路径不能指向技能根目录本身".to_string());
    }
    let norm_rel = normalize_rel_to(&skill_dir, &target, rel);
    if has_internal_skill_temp_segment(&norm_rel) {
        return Err(INTERNAL_TEMP_REJECT_ERR.to_string());
    }
    let is_skill_md = norm_rel.eq_ignore_ascii_case("SKILL.md");
    if is_skill_md {
        validate_skill_md_content(&safe_name, content)?;
    } else if !skill_dir.is_dir() || !skill_dir.join("SKILL.md").is_file() {
        return Err(format!(
            "技能「{safe_name}」尚未创建 SKILL.md，禁止先写入孤儿附属文件：{norm_rel}"
        ));
    }
    if is_skill_md && !skill_dir.is_dir() && !allow_create_dir {
        return Err(format!("技能「{safe_name}」不存在"));
    }
    let existed = match fs::symlink_metadata(&target) {
        Ok(meta) => {
            if is_reparse_or_symlink(&meta) {
                return Err(format!("安全拦截：目标文件是符号链接：{norm_rel}"));
            }
            if meta.file_type().is_dir() {
                return Err(format!("目标路径是目录，不能按文件写入：{norm_rel}"));
            }
            true
        }
        Err(_) => false,
    };
    check_if_sha256(&target, existed, if_sha256)?;
    if !skill_dir.is_dir() && allow_create_dir && is_skill_md {
        fs::create_dir_all(&skill_dir).map_err(|e| e.to_string())?;
    }
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let bytes = content.as_bytes();
    atomic_write_skill_bytes(&target, bytes)?;
    Ok(SkillMutationOutcome {
        created: !existed,
        rel_path: norm_rel,
        bytes: bytes.len(),
        sha256: sha256_hex(bytes),
    })
}

/// 在指定技能根目录下执行精确唯一匹配替换，校验 `if_sha256` 与 `SKILL.md` frontmatter 后原子落盘。
pub fn edit_skill_file_in_base(
    base_dir: &Path,
    skill_name: &str,
    rel_path: &str,
    old_str: &str,
    new_str: &str,
    if_sha256: Option<&str>,
) -> Result<SkillMutationOutcome, String> {
    if old_str.is_empty() {
        return Err("old_str 不能为空".to_string());
    }
    let safe_name = sanitize_skill_name(skill_name)?;
    let skill_dir = ensure_safe_skill_dir(base_dir, &safe_name)?;
    if !skill_dir.is_dir() {
        return Err(format!("技能「{safe_name}」不存在"));
    }
    let rel = if rel_path.trim().is_empty() {
        "SKILL.md"
    } else {
        rel_path.trim()
    };
    if has_trailing_dot_or_space_segment(rel) {
        return Err(TRAILING_DOT_REJECT_ERR.to_string());
    }
    if has_internal_skill_temp_segment(rel) {
        return Err(INTERNAL_TEMP_REJECT_ERR.to_string());
    }
    ensure_no_symlink_in_rel(&skill_dir, rel)?;
    let target = resolve_safe_path(&skill_dir, rel)?;
    if target == skill_dir {
        return Err("目标文件路径不能指向技能根目录本身".to_string());
    }
    let norm_rel = normalize_rel_to(&skill_dir, &target, rel);
    if has_internal_skill_temp_segment(&norm_rel) {
        return Err(INTERNAL_TEMP_REJECT_ERR.to_string());
    }
    let raw_bytes = read_bytes_checked(&target)?;
    let current_sha256 = sha256_hex(&raw_bytes);
    check_if_sha256_digest(Some(&current_sha256), if_sha256)?;
    let current = String::from_utf8(raw_bytes)
        .map_err(|_| format!("目标文件不是有效的 UTF-8 文本：{norm_rel}"))?;
    let count = current.matches(old_str).count();
    if count == 0 {
        return Err("未找到匹配的 old_str 片段".to_string());
    }
    if count > 1 {
        return Err(format!(
            "old_str 在文件中匹配了 {count} 处，请提供更长上下文确保唯一匹配"
        ));
    }
    let next = current.replacen(old_str, new_str, 1);
    if next.len() > MAX_SKILL_TEXT_BYTES {
        return Err(format!("编辑后文件内容超过 {} 字节上限", MAX_SKILL_TEXT_BYTES));
    }
    if norm_rel.eq_ignore_ascii_case("SKILL.md") {
        validate_skill_md_content(&safe_name, &next)?;
    }
    let bytes = next.as_bytes();
    atomic_write_skill_bytes(&target, bytes)?;
    Ok(SkillMutationOutcome {
        created: false,
        rel_path: norm_rel,
        bytes: bytes.len(),
        sha256: sha256_hex(bytes),
    })
}

/// 删除整个技能目录（`rel_path` 为 `None`/空白）或技能内指定附属文件/子目录（禁止单独删除 `SKILL.md`）。
pub fn delete_skill_in_base(
    base_dir: &Path,
    skill_name: &str,
    rel_path: Option<&str>,
) -> Result<SkillDeleteOutcome, String> {
    let safe_name = sanitize_skill_name(skill_name)?;
    let skill_dir = resolve_safe_path(base_dir, &safe_name)?;
    let skill_meta = fs::symlink_metadata(&skill_dir)
        .map_err(|_| format!("技能「{safe_name}」不存在"))?;
    let trimmed_rel = rel_path.map(str::trim).filter(|s| !s.is_empty());
    let Some(rel) = trimmed_rel else {
        remove_path_no_follow(&skill_dir)?;
        return Ok(SkillDeleteOutcome {
            deleted_whole_skill: true,
            rel_path: None,
        });
    };
    if is_reparse_or_symlink(&skill_meta) || !skill_meta.file_type().is_dir() {
        return Err(format!("技能「{safe_name}」不是有效目录"));
    }
    if has_trailing_dot_or_space_segment(rel) {
        return Err(TRAILING_DOT_REJECT_ERR.to_string());
    }
    if has_internal_skill_temp_segment(rel) {
        return Err(INTERNAL_TEMP_REJECT_ERR.to_string());
    }
    ensure_no_symlink_in_rel(&skill_dir, rel)?;
    let target = resolve_safe_path(&skill_dir, rel)?;
    if target == skill_dir {
        return Err("禁止通过 file 参数删除整个技能目录；如需删除整项技能请省略 file 参数".to_string());
    }
    let norm_rel = normalize_rel_to(&skill_dir, &target, rel);
    if has_internal_skill_temp_segment(&norm_rel) {
        return Err(INTERNAL_TEMP_REJECT_ERR.to_string());
    }
    if norm_rel.eq_ignore_ascii_case("SKILL.md") {
        return Err("禁止单独删除 SKILL.md；如需删除整项技能请省略 file 参数".to_string());
    }
    if fs::symlink_metadata(&target).is_err() {
        return Err(format!("目标文件或目录不存在：{norm_rel}"));
    }
    remove_path_no_follow(&target)?;
    Ok(SkillDeleteOutcome {
        deleted_whole_skill: false,
        rel_path: Some(norm_rel),
    })
}
