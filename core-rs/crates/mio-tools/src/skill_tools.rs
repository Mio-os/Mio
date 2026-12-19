//! 技能工具两件套（1:1 对齐 JVM `SkillTools.kt`）：
//! - `skill_list`：分页列出可用技能名称与简介（每页 12 项）；
//! - `skill`：按名称加载 `SKILL.md` 全文，并按 Frontmatter `allowed-tools` 为本会话揭示匹配工具。

use crate::registry::{arg_str, arg_usize, Tool, ToolCallContext, ToolResult};
use crate::reveal::ToolRevealRegistry;
use crate::skills::SkillStore;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use serde_json::{json, Map, Value};
use std::sync::Arc;

pub type SkillAllowedToolLookup = Arc<dyn Fn() -> Vec<String> + Send + Sync>;

pub struct SkillListTool {
    pub store: Arc<SkillStore>,
}

#[async_trait]
impl Tool for SkillListTool {
    fn name(&self) -> &str {
        "skill_list"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "分页列出可用技能的名称和描述，每页 12 项。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "offset": {
                        "type": "integer",
                        "minimum": 0,
                        "description": "跳过的技能数量，默认 0"
                    }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let all: Vec<_> = self
            .store
            .list()
            .into_iter()
            .filter(|s| s.has_skill_md)
            .collect();
        if all.is_empty() {
            return ToolResult::ok("当前没有可用的技能（没有含 SKILL.md 的技能目录）。");
        }
        let offset = arg_usize(args, "offset").unwrap_or(0).min(all.len());
        let page: Vec<_> = all.iter().skip(offset).take(12).collect();
        let next = offset + page.len();
        let lines: Vec<String> = page
            .iter()
            .map(|s| {
                let desc = s.description.trim();
                if desc.is_empty() {
                    format!("- global:{}", s.name)
                } else {
                    format!("- global:{} — {desc}", s.name)
                }
            })
            .collect();
        let suffix = if next < all.len() {
            format!("\n可用 offset={next} 继续查看。")
        } else {
            String::new()
        };
        ToolResult::ok(format!(
            "可用技能共 {} 个，本页 {} 个：\n{}{}",
            all.len(),
            page.len(),
            lines.join("\n"),
            suffix
        ))
    }
}

pub struct SkillTool {
    pub store: Arc<SkillStore>,
    pub reveal: ToolRevealRegistry,
    pub available_tools: SkillAllowedToolLookup,
}

#[async_trait]
impl Tool for SkillTool {
    fn name(&self) -> &str {
        "skill"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按名称或完整标识加载技能指令正文（SKILL.md）。附属资料按返回的位置或技能指引读取。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "name": {
                        "type": "string",
                        "description": "技能名称，或带来源的完整标识：project:<相对路径>、global:<名称>"
                    }
                },
                "required": ["name"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw_name) = arg_str(args, "name") else {
            return ToolResult::err("❌ 缺少参数 name。");
        };

        // 1. 若位于项目工作区 `.agents/skills/<name>/SKILL.md` 或 `skills/<name>/SKILL.md` 且未强制 global:，优先检查项目技能（严禁路径穿越）
        if !raw_name.starts_with("global:") && !raw_name.starts_with("plugin:") {
            let rel = raw_name.strip_prefix("project:").unwrap_or(raw_name).trim();
            let candidates = [
                crate::registry::resolve_safe_path(&ctx.workspace_root, &format!("{rel}/SKILL.md")),
                crate::registry::resolve_safe_path(
                    &ctx.workspace_root,
                    &format!(".agents/skills/{rel}/SKILL.md"),
                ),
                crate::registry::resolve_safe_path(
                    &ctx.workspace_root,
                    &format!("skills/{rel}/SKILL.md"),
                ),
            ];
            for path in candidates.into_iter().flatten() {
                if path.is_file() {
                    if let Some(text) = read_bounded_project_skill(&path) {
                        let note = self.reveal_allowed_tools(&text, ctx);
                        let loc = path
                            .parent()
                            .and_then(|p| p.strip_prefix(&ctx.workspace_root).ok())
                            .map(|p| p.to_string_lossy().replace('\\', "/"))
                            .unwrap_or_else(|| rel.to_string());
                        return ToolResult::ok(format!(
                            "已加载项目技能「{raw_name}」的指令全文：\n\n{text}\n\n附属文件：{loc}/{note}"
                        ));
                    }
                }
            }
            if raw_name.starts_with("project:") {
                return ToolResult::err(format!("项目技能不可用：{raw_name}"));
            }
        }

        // 2. 全局技能库（`<data_dir>/skills/<name>/SKILL.md`）
        let global_name = raw_name.strip_prefix("global:").unwrap_or(raw_name);
        if let Some(text) = self.store.read_text(global_name, "SKILL.md") {
            let note = self.reveal_allowed_tools(&text, ctx);
            return ToolResult::ok(format!(
                "已加载技能「{raw_name}」的指令全文：\n\n{text}\n\n附属文件：skills/{global_name}/{note}"
            ));
        }
        ToolResult::err(format!("❌ 未找到可加载的技能「{raw_name}」。"))
    }
}

impl SkillTool {
    fn reveal_allowed_tools(&self, skill_text: &str, ctx: &ToolCallContext) -> String {
        let declared = parse_allowed_tools(skill_text);
        if declared.is_empty() {
            return String::new();
        }
        let wanted: Vec<String> = declared
            .iter()
            .map(|s| s.split('(').next().unwrap_or(s).trim().to_ascii_lowercase())
            .filter(|s| !s.is_empty())
            .collect();
        let pool = (self.available_tools)();
        let matched: Vec<String> = pool
            .into_iter()
            .filter(|name| wanted.iter().any(|w| w == &name.to_ascii_lowercase()))
            .collect();
        if !matched.is_empty() && !ctx.session_id.trim().is_empty() {
            self.reveal.reveal(&ctx.session_id, &matched);
            format!(
                "\n\n声明允许工具：{}（已为本会话揭示：{}；仍遵守既有审批与权限规则）",
                declared.join(", "),
                matched.join(", ")
            )
        } else {
            format!(
                "\n\n声明允许工具：{}（供参考，以本会话实际可用工具与审批规则为准）",
                declared.join(", ")
            )
        }
    }
}

pub fn parse_allowed_tools(raw: &str) -> Vec<String> {
    let trimmed = raw.trim_start();
    let Some(rest) = trimmed.strip_prefix("---") else {
        return Vec::new();
    };
    let Some(end) = rest.find("\n---") else {
        return Vec::new();
    };
    let block = &rest[..end];
    let mut out = Vec::new();
    let mut in_list = false;
    for line in block.lines() {
        let t = line.trim();
        if in_list {
            if let Some(item) = t.strip_prefix('-') {
                let v = item.trim().trim_matches('"').trim_matches('\'');
                if !v.is_empty() {
                    out.push(v.to_string());
                }
                continue;
            } else if !t.is_empty() {
                in_list = false;
            }
        }
        if let Some((k, v)) = line.split_once(':') {
            let key = k.trim().to_ascii_lowercase();
            if key == "allowed-tools" || key == "allowed_tools" {
                let val = v.trim();
                if val.is_empty() {
                    in_list = true;
                } else {
                    let cleaned = val.trim_start_matches('[').trim_end_matches(']');
                    for part in cleaned.split([',', ' ']) {
                        let item = part.trim().trim_matches('"').trim_matches('\'');
                        if !item.is_empty() {
                            out.push(item.to_string());
                        }
                    }
                }
            }
        }
    }
    out
}

fn read_bounded_project_skill(path: &std::path::Path) -> Option<String> {
    use std::io::Read;
    const MAX_PROJECT_SKILL_BYTES: usize = 2 * 1024 * 1024;
    let file = std::fs::File::open(path).ok()?;
    let mut buf = Vec::new();
    file.take((MAX_PROJECT_SKILL_BYTES as u64) + 1)
        .read_to_end(&mut buf)
        .ok()?;
    if buf.len() > MAX_PROJECT_SKILL_BYTES {
        return None;
    }
    String::from_utf8(buf).ok()
}
