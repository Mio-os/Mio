use crate::registry::{arg_str, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{json, Map, Value};

pub struct PresentTool;

#[async_trait]
impl Tool for PresentTool {
    fn name(&self) -> &str {
        "present_file"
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

fn normalize_deliverable_input(trimmed: &str) -> Option<String> {
    let Some(rest) = mio_model::strip_prefix_ignore_ascii_case(trimmed, "file://") else {
        return Some(trimmed.to_string());
    };
    let local_part = if let Some(after_localhost) =
        mio_model::strip_prefix_ignore_ascii_case(rest, "localhost/")
    {
        format!("/{after_localhost}")
    } else if rest.starts_with('/') {
        rest.to_string()
    } else {
        // 拒绝带远端主机/UNC authority 的 file://host/... URI
        return None;
    };
    #[cfg(windows)]
    {
        let stripped = local_part.trim_start_matches('/');
        if stripped.len() >= 2
            && stripped.as_bytes()[0].is_ascii_alphabetic()
            && stripped.as_bytes()[1] == b':'
        {
            return Some(stripped.to_string());
        }
    }
    Some(local_part)
}

fn resolve_deliverable_path(raw: &str, ctx: &ToolCallContext) -> Option<std::path::PathBuf> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let normalized = normalize_deliverable_input(trimmed)?;
    let cand = crate::workspace_priv::resolve_tool_path(ctx, &normalized).ok()?;
    let meta = std::fs::symlink_metadata(&cand).ok()?;
    if meta.file_type().is_symlink() {
        return None;
    }
    cand.is_file().then(|| {
        crate::workspace_priv::strip_windows_verbatim_prefix(cand.canonicalize().ok().unwrap_or(cand))
    })
}
