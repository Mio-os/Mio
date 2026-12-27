use crate::registry::{arg_str, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};

pub struct PresentTool;

#[async_trait]
impl Tool for PresentTool {
    fn name(&self) -> &str {
        "present"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "将已存在的文件作为本次任务的交付物展示给用户。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "path": {
                        "type": "string",
                        "description": "文件位置：工作区相对路径、file:// URI 或绝对路径"
                    },
                    "description": {
                        "type": "string",
                        "description": "一句话说明这个交付物是什么（显示在卡片上）"
                    }
                },
                "required": ["path", "description"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(raw_path) = arg_str(args, "path") else {
            return ToolResult::err("❌ 缺少参数 path。");
        };
        let Some(description) = arg_str(args, "description") else {
            return ToolResult::err("❌ 缺少参数 description。");
        };
        let resolved = resolve_deliverable_path(raw_path, ctx);
        let Some(file_path) = resolved else {
            let msg = if ctx.sandbox_mode.is_strict() {
                format!("❌ 文件不存在或超出严格沙箱范围：{raw_path}")
            } else {
                format!("❌ 文件不存在或无法访问：{raw_path}")
            };
            return ToolResult::err(msg);
        };
        let file_name = file_path
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or(raw_path);
        let norm = file_path.to_string_lossy().replace('\\', "/");
        let uri = if norm.starts_with('/') {
            format!("file://{norm}")
        } else {
            format!("file:///{norm}")
        };
        ToolResult::with_deliverable(
            format!("✅ 已交付：{file_name}（{description}）——交付卡已展示给用户，可点开查看。"),
            uri,
            description,
        )
    }
}

fn resolve_deliverable_path(raw: &str, ctx: &ToolCallContext) -> Option<std::path::PathBuf> {
    let trimmed = raw.trim();
    let cand = if ctx.sandbox_mode.is_strict() {
        crate::workenv_priv::resolve_tool_path(ctx, trimmed).ok()?
    } else if let Some(s) = mio_model::strip_prefix_ignore_ascii_case(trimmed, "file://") {
        let p = std::path::PathBuf::from(s.trim_start_matches('/'));
        if p.is_file() {
            p
        } else {
            std::path::PathBuf::from(s)
        }
    } else {
        let d = std::path::PathBuf::from(trimmed);
        if d.is_absolute() && d.is_file() {
            d
        } else {
            crate::workenv_priv::resolve_tool_path(ctx, trimmed).ok()?
        }
    };
    cand.is_file().then(|| {
        crate::workenv_priv::strip_windows_verbatim_prefix(cand.canonicalize().ok().unwrap_or(cand))
    })
}
