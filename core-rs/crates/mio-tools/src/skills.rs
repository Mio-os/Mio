use crate::registry::resolve_safe_path;
use mio_model::{SkillFileEntry, SkillSummary};
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

pub(crate) const MAX_SKILL_TEXT_BYTES: usize = 2 * 1024 * 1024;
const MAX_SKILL_FRONTMATTER_SCAN_BYTES: usize = 64 * 1024;
pub(crate) const MAX_SKILL_SCAN_ENTRIES: usize = 10_000;

/// 项目内规范技能目录（创建/写入默认目标）。
pub const CANONICAL_PROJECT_SKILL_SUBDIR: &str = ".agents/skills";
/// 项目内技能目录扫描顺序（单点权威来源）。
pub const PROJECT_SKILL_SUBDIRS: &[&str] = &[".agents/skills", "skills", ".mio/skills"];
/// `SKILL.md` frontmatter `description` 最大 Unicode 字符数。
pub const MAX_SKILL_DESCRIPTION_CHARS: usize = 512;

/// 严格校验后的 `SKILL.md` frontmatter 元数据。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedSkillMeta {
    pub name: String,
    pub description: String,
    pub allowed_tools: Vec<String>,
}

pub use crate::skill_ops::{
    compute_skill_dir_bundle_sha256, delete_skill_in_base, edit_skill_file_in_base,
    has_internal_skill_temp_segment, is_internal_skill_temp_name, list_skill_auxiliary_files,
    skill_file_sha256, write_skill_file_in_base, SkillDeleteOutcome, SkillMutationOutcome,
};

fn read_text_bounded(path: &Path, max_bytes: usize) -> Option<String> {
    let file = fs::File::open(path).ok()?;
    let mut buf = Vec::new();
    file.take(max_bytes as u64).read_to_end(&mut buf).ok()?;
    Some(String::from_utf8_lossy(&buf).into_owned())
}

/// `SKILL.md` 技能目录仓库：扫描 `<skills_root>/<skill_name>/SKILL.md`、解析 YAML Frontmatter 并供 `{{skill}}` 宏渲染。
#[derive(Debug, Clone)]
pub struct SkillStore {
    root: PathBuf,
}

impl SkillStore {
    pub fn new(root: impl Into<PathBuf>) -> Self {
        Self { root: root.into() }
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    pub fn list(&self) -> Vec<SkillSummary> {
        let Ok(rd) = fs::read_dir(&self.root) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        for entry in rd.flatten() {
            if !entry.file_type().map(|t| t.is_dir()).unwrap_or(false) {
                continue;
            }
            let dir = entry.path();
            let dir_name = entry.file_name().to_string_lossy().to_string();
            if dir_name.starts_with('.') {
                continue;
            }
            let skill_md = dir.join("SKILL.md");
            let has_skill_md = skill_md.is_file();
            let description = if has_skill_md {
                let raw = read_text_bounded(&skill_md, MAX_SKILL_FRONTMATTER_SCAN_BYTES)
                    .unwrap_or_default();
                let (_parsed_name, desc) = parse_skill_frontmatter(&raw, &dir_name);
                desc
            } else {
                String::new()
            };
            let (file_count, last_modified_millis) = scan_skill_dir_stats(&dir);
            out.push(SkillSummary {
                name: dir_name,
                description,
                file_count,
                has_skill_md,
                last_modified_millis,
            });
        }
        out.sort_by(|a, b| a.name.cmp(&b.name));
        out
    }

    pub fn list_tree(&self, name: &str, rel_path: &str) -> Option<Vec<SkillFileEntry>> {
        let safe = sanitize_skill_name(name).ok()?;
        let base = self.root.join(safe);
        if !base.is_dir() {
            return None;
        }
        let target = if rel_path.trim().is_empty() {
            base.clone()
        } else {
            resolve_safe_path(&base, rel_path).ok()?
        };
        if !target.is_dir() {
            return None;
        }
        let Ok(rd) = fs::read_dir(&target) else {
            return Some(Vec::new());
        };
        let mut entries = Vec::new();
        for item in rd.flatten() {
            let path = item.path();
            let meta = fs::symlink_metadata(&path).ok();
            let is_dir = meta
                .as_ref()
                .map(|m| !m.file_type().is_symlink() && m.file_type().is_dir())
                .unwrap_or(false);
            let size_bytes = if is_dir {
                0
            } else {
                meta.as_ref().map(|m| m.len() as i64).unwrap_or(0)
            };
            let rel = path
                .strip_prefix(&base)
                .map(|p| p.to_string_lossy().replace('\\', "/"))
                .unwrap_or_default();
            entries.push(SkillFileEntry {
                rel_path: rel,
                name: item.file_name().to_string_lossy().to_string(),
                is_dir,
                size_bytes,
            });
        }
        entries.sort_by(|a, b| b.is_dir.cmp(&a.is_dir).then_with(|| a.name.cmp(&b.name)));
        Some(entries)
    }

    pub fn create_folder(&self, name: &str, rel_path: &str) -> Result<bool, String> {
        let safe = sanitize_skill_name(name)?;
        let base = self.root.join(safe);
        if !base.is_dir() {
            return Ok(false);
        }
        if rel_path.trim().is_empty() {
            return Ok(false);
        }
        let target = resolve_safe_path(&base, rel_path)?;
        fs::create_dir_all(target).map_err(|e| e.to_string())?;
        Ok(true)
    }

    pub fn delete_entry(&self, name: &str, rel_path: &str) -> Result<bool, String> {
        let safe = sanitize_skill_name(name)?;
        let base = self.root.join(safe);
        if !base.is_dir() || rel_path.trim().is_empty() {
            return Ok(false);
        }
        let target = resolve_safe_path(&base, rel_path)?;
        if target == base {
            return Ok(false);
        }
        let meta = match fs::symlink_metadata(&target) {
            Ok(m) => m,
            Err(_) => return Ok(false),
        };
        let ft = meta.file_type();
        if ft.is_symlink() {
            #[cfg(windows)]
            {
                if let Err(file_err) = fs::remove_file(&target) {
                    fs::remove_dir(&target).map_err(|_| file_err.to_string())?;
                }
            }
            #[cfg(not(windows))]
            {
                fs::remove_file(&target).map_err(|e| e.to_string())?;
            }
        } else if ft.is_dir() {
            fs::remove_dir_all(&target).map_err(|e| e.to_string())?;
        } else {
            fs::remove_file(&target).map_err(|e| e.to_string())?;
        }
        Ok(true)
    }

    pub fn create(&self, name: &str) -> Result<bool, String> {
        let safe = validate_new_skill_name(name)?;
        let dir = self.root.join(&safe);
        if dir.exists() {
            return Ok(false);
        }
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let template = format!("---\nname: {safe}\ndescription: \n---\n\n# {safe}\n");
        fs::write(dir.join("SKILL.md"), template).map_err(|e| e.to_string())?;
        Ok(true)
    }

    pub fn delete(&self, name: &str) -> Result<bool, String> {
        let safe = sanitize_skill_name(name)?;
        let dir = self.root.join(&safe);
        let Ok(meta) = fs::symlink_metadata(&dir) else {
            return Ok(false);
        };
        let ft = meta.file_type();
        if ft.is_symlink() {
            #[cfg(windows)]
            {
                if let Err(file_err) = fs::remove_file(&dir) {
                    fs::remove_dir(&dir).map_err(|_| file_err.to_string())?;
                }
            }
            #[cfg(not(windows))]
            {
                fs::remove_file(&dir).map_err(|e| e.to_string())?;
            }
        } else if ft.is_dir() {
            fs::remove_dir_all(&dir).map_err(|e| e.to_string())?;
        } else {
            fs::remove_file(&dir).map_err(|e| e.to_string())?;
        }
        Ok(true)
    }

    pub fn read_text(&self, name: &str, rel_path: &str) -> Option<String> {
        let safe = sanitize_skill_name(name).ok()?;
        let base = self.root.join(safe);
        let rel = if rel_path.trim().is_empty() {
            "SKILL.md"
        } else {
            rel_path
        };
        let target = resolve_safe_path(&base, rel).ok()?;
        read_text_bounded(&target, MAX_SKILL_TEXT_BYTES)
    }

    pub fn write_text(&self, name: &str, rel_path: &str, content: &str) -> Result<bool, String> {
        let safe = sanitize_skill_name(name)?;
        let base = self.root.join(safe);
        if !base.is_dir() {
            return Ok(false);
        }
        let rel = if rel_path.trim().is_empty() {
            "SKILL.md"
        } else {
            rel_path
        };
        let target = resolve_safe_path(&base, rel)?;
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        fs::write(target, content.as_bytes()).map_err(|e| e.to_string())?;
        Ok(true)
    }

    /// 拼装供 `{{skill}}` 宏注入的简洁技能清单。
    pub fn prompt_catalog(&self) -> String {
        let list = self.list();
        if list.is_empty() {
            return String::new();
        }
        let mut lines = vec!["<available_skills>".to_string()];
        for s in list {
            lines.push(format!("- {}: {}", s.name, s.description));
        }
        lines.push("</available_skills>".to_string());
        lines.join("\n")
    }
}

fn scan_skill_dir_stats(dir: &Path) -> (i32, i64) {
    let mut file_count = 0i32;
    let mut latest_ms = fs::metadata(dir)
        .and_then(|m| m.modified())
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0);
    let mut visited = 0usize;
    let mut stack = vec![dir.to_path_buf()];
    while let Some(cur) = stack.pop() {
        let Ok(rd) = fs::read_dir(&cur) else {
            continue;
        };
        for item in rd.flatten() {
            visited += 1;
            if visited > MAX_SKILL_SCAN_ENTRIES {
                return (file_count, latest_ms);
            }
            let p = item.path();
            if let Ok(meta) = fs::symlink_metadata(&p) {
                if let Ok(mtime) = meta.modified() {
                    if let Ok(d) = mtime.duration_since(UNIX_EPOCH) {
                        latest_ms = latest_ms.max(d.as_millis() as i64);
                    }
                }
                let ft = meta.file_type();
                if !ft.is_symlink() && ft.is_dir() {
                    stack.push(p);
                } else {
                    file_count += 1;
                }
            }
        }
    }
    (file_count, latest_ms)
}

/// 新建技能严格校验（1–64 位 kebab-case 且禁止保留名 `bundled`，与桌面端 `validateSkillName` 1:1 对齐）。
pub fn validate_new_skill_name(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("请填写技能名称".to_string());
    }
    if trimmed.len() > 64 {
        return Err("技能名称长度不能超过 64 个字符".to_string());
    }
    if trimmed.eq_ignore_ascii_case("bundled") {
        return Err("技能名称不能使用保留名「bundled」".to_string());
    }
    let valid_kebab = trimmed
        .split('-')
        .all(|seg| !seg.is_empty() && seg.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit()));
    if !valid_kebab {
        return Err(format!(
            "技能名称非法（需 kebab-case 格式）：{raw}，仅支持小写字母、数字与连字符（如 sql-audit）"
        ));
    }
    Ok(trimmed.to_string())
}

pub(crate) fn sanitize_skill_name(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed == "."
        || trimmed == ".."
        || trimmed.starts_with('.')
        || trimmed.eq_ignore_ascii_case("bundled")
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
        || trimmed.contains(':')
        || trimmed.contains('\0')
    {
        return Err(format!("非法技能名：{raw}"));
    }
    Ok(trimmed.to_string())
}

/// 提取 YAML frontmatter 内容（先剥离 UTF-8 BOM 再 `trim_start`，兼容 `\n` 与 `\r\n`）。
pub(crate) fn extract_frontmatter_block(raw: &str) -> Option<String> {
    let stripped = raw.strip_prefix('\u{feff}').unwrap_or(raw).trim_start();
    let mut lines = stripped.lines();
    if lines.next()?.trim_end() != "---" {
        return None;
    }
    let mut block = Vec::new();
    for line in lines {
        if line.trim_end() == "---" {
            return Some(block.join("\n"));
        }
        block.push(line);
    }
    None
}

fn unquote_yaml_scalar(raw: &str) -> &str {
    let t = raw.trim();
    if t.len() >= 2
        && ((t.starts_with('"') && t.ends_with('"'))
            || (t.starts_with('\'') && t.ends_with('\'')))
    {
        &t[1..t.len() - 1]
    } else {
        t
    }
}

fn leading_indent_len(line: &str) -> usize {
    line.bytes().take_while(|b| *b == b' ' || *b == b'\t').count()
}

fn parse_block_scalar(lines: &[&str], start: usize, folded: bool) -> (String, usize) {
    let mut idx = start;
    let mut collected = Vec::new();
    while idx < lines.len() {
        let line = lines[idx];
        if line.trim().is_empty() || leading_indent_len(line) > 0 {
            collected.push(line);
            idx += 1;
        } else {
            break;
        }
    }
    let min_indent = collected
        .iter()
        .filter(|l| !l.trim().is_empty())
        .map(|l| leading_indent_len(l))
        .min()
        .unwrap_or(0);
    let dedented: Vec<&str> = collected
        .iter()
        .map(|l| {
            if l.trim().is_empty() {
                ""
            } else {
                &l[min_indent..]
            }
        })
        .collect();
    let value = if folded {
        fold_yaml_paragraphs(&dedented)
    } else {
        dedented.join("\n").trim().to_string()
    };
    (value, idx)
}

fn fold_yaml_paragraphs(lines: &[&str]) -> String {
    let mut paragraphs = Vec::new();
    let mut current = Vec::new();
    for line in lines {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            if !current.is_empty() {
                paragraphs.push(current.join(" "));
                current.clear();
            }
        } else {
            current.push(trimmed);
        }
    }
    if !current.is_empty() {
        paragraphs.push(current.join(" "));
    }
    paragraphs.join("\n\n").trim().to_string()
}

fn parse_frontmatter_fields(block: &str) -> (Option<String>, Option<String>) {
    let mut name = None;
    let mut description = None;
    let lines: Vec<&str> = block.lines().collect();
    let mut i = 0usize;
    while i < lines.len() {
        let line = lines[i];
        if line.trim().is_empty() || leading_indent_len(line) > 0 {
            i += 1;
            continue;
        }
        let Some((k, v)) = line.split_once(':') else {
            i += 1;
            continue;
        };
        let key = k.trim().to_ascii_lowercase();
        let val = v.trim();
        if key == "name" {
            let clean = unquote_yaml_scalar(val).trim();
            if !clean.is_empty() {
                name = Some(clean.to_string());
            }
            i += 1;
        } else if key == "description" {
            if matches!(val, "|" | "|-" | "|+" | ">" | ">-" | ">+") {
                let (scalar, next_i) = parse_block_scalar(&lines, i + 1, val.starts_with('>'));
                if !scalar.is_empty() {
                    description = Some(scalar);
                }
                i = next_i;
            } else {
                let clean = unquote_yaml_scalar(val).trim();
                if !clean.is_empty() {
                    description = Some(clean.to_string());
                }
                i += 1;
            }
        } else {
            i += 1;
        }
    }
    (name, description)
}

pub fn parse_skill_frontmatter(raw: &str, fallback_name: &str) -> (String, String) {
    let Some(block) = extract_frontmatter_block(raw) else {
        return (fallback_name.to_string(), String::new());
    };
    let (parsed_name, parsed_desc) = parse_frontmatter_fields(&block);
    (
        parsed_name.unwrap_or_else(|| fallback_name.to_string()),
        parsed_desc.unwrap_or_default(),
    )
}

/// 严格校验 `SKILL.md` 内容并返回解析后的元数据（名称一致、描述非空且按 Unicode 字符计数 <= 512）。
pub fn validate_skill_md_content(
    expected_name: &str,
    content: &str,
) -> Result<ParsedSkillMeta, String> {
    if content.len() > MAX_SKILL_TEXT_BYTES {
        return Err(format!(
            "SKILL.md 内容体积（{} 字节）超过 {} 字节上限",
            content.len(),
            MAX_SKILL_TEXT_BYTES
        ));
    }
    let safe_name = validate_new_skill_name(expected_name)?;
    let block = extract_frontmatter_block(content).ok_or_else(|| {
        "SKILL.md 缺少合法的 YAML frontmatter（须以 --- 开头并以 --- 结束）".to_string()
    })?;
    let (parsed_name, parsed_desc) = parse_frontmatter_fields(&block);
    let name = parsed_name
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "SKILL.md frontmatter 缺少必填字段 name".to_string())?;
    if name != safe_name {
        return Err(format!(
            "SKILL.md frontmatter 中的 name「{name}」与目标技能名「{safe_name}」不一致"
        ));
    }
    let description = parsed_desc
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "SKILL.md frontmatter 缺少必填字段 description".to_string())?;
    let char_count = description.chars().count();
    if char_count > MAX_SKILL_DESCRIPTION_CHARS {
        return Err(format!(
            "SKILL.md description 长度（{char_count} 字符）超过上限（{MAX_SKILL_DESCRIPTION_CHARS} 字符）"
        ));
    }
    let allowed_tools = crate::skill_tools::parse_allowed_tools(content);
    Ok(ParsedSkillMeta {
        name,
        description,
        allowed_tools,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn skill_store_bounds_oversized_reads_and_parses_frontmatter_safely() {
        let dir = std::env::temp_dir().join(format!("mio_skill_bound_{}", uuid::Uuid::new_v4()));
        let store = SkillStore::new(&dir);
        assert!(store.create("audit-skill").unwrap());
        let big = format!(
            "---\nname: audit-skill\ndescription: Bounded test\n---\n{}",
            "x".repeat(MAX_SKILL_TEXT_BYTES + 1024)
        );
        fs::write(dir.join("audit-skill").join("SKILL.md"), big).unwrap();

        let listed = store.list();
        assert_eq!(listed.len(), 1);
        assert_eq!(listed[0].description, "Bounded test");

        let text = store.read_text("audit-skill", "SKILL.md").unwrap();
        assert_eq!(text.len(), MAX_SKILL_TEXT_BYTES);

        assert!(!store.delete_entry("audit-skill", ".").unwrap());
        assert!(dir.join("audit-skill").is_dir());

        let _ = fs::remove_dir_all(&dir);
    }
}
