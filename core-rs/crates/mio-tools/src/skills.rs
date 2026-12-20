use crate::registry::resolve_safe_path;
use mio_model::{SkillFileEntry, SkillSummary};
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

const MAX_SKILL_TEXT_BYTES: usize = 2 * 1024 * 1024;
const MAX_SKILL_FRONTMATTER_SCAN_BYTES: usize = 64 * 1024;
const MAX_SKILL_SCAN_ENTRIES: usize = 10_000;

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

fn sanitize_skill_name(raw: &str) -> Result<String, String> {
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

pub fn parse_skill_frontmatter(raw: &str, fallback_name: &str) -> (String, String) {
    let mut name = fallback_name.to_string();
    let mut description = String::new();

    let trimmed = raw.trim_start();
    if let Some(rest) = trimmed.strip_prefix("---") {
        if let Some(end) = rest.find("\n---") {
            let block = &rest[..end];
            for line in block.lines() {
                if let Some((k, v)) = line.split_once(':') {
                    let key = k.trim().to_ascii_lowercase();
                    let val = v.trim().trim_matches('"').trim_matches('\'');
                    if key == "name" && !val.is_empty() {
                        name = val.to_string();
                    } else if key == "description" && !val.is_empty() {
                        description = val.to_string();
                    }
                }
            }
        }
    }
    (name, description)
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
