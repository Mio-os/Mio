use crate::registry::resolve_safe_path;
use mio_model::SkillSummary;
use std::fs;
use std::path::{Path, PathBuf};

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
            let skill_md = dir.join("SKILL.md");
            if !skill_md.is_file() {
                continue;
            }
            let dir_name = entry.file_name().to_string_lossy().to_string();
            let raw = fs::read_to_string(&skill_md).unwrap_or_default();
            let (name, description) = parse_skill_frontmatter(&raw, &dir_name);
            out.push(SkillSummary {
                name,
                description,
                path: skill_md.to_string_lossy().to_string(),
            });
        }
        out.sort_by(|a, b| a.name.cmp(&b.name));
        out
    }

    pub fn create(&self, name: &str) -> Result<bool, String> {
        let safe = sanitize_skill_name(name)?;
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
        if !dir.exists() {
            return Ok(false);
        }
        fs::remove_dir_all(&dir).map_err(|e| e.to_string())?;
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
        fs::read_to_string(target).ok()
    }

    pub fn write_text(&self, name: &str, rel_path: &str, content: &str) -> Result<bool, String> {
        let safe = sanitize_skill_name(name)?;
        let base = self.root.join(safe);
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

fn sanitize_skill_name(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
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
