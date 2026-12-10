use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use serde_json::{Map, Value};
use std::collections::{BTreeMap, BTreeSet};
use std::path::{Component, Path, PathBuf};
use std::sync::Arc;
use tokio_util::sync::CancellationToken;

/// 工具调用上下文（按会话和当前工作区真实根目录隔离）。
#[derive(Debug, Clone)]
pub struct ToolCallContext {
    pub session_id: String,
    pub call_id: String,
    pub workspace_root: PathBuf,
    pub cancel: CancellationToken,
}

/// 单次工具执行产物。
#[derive(Debug, Clone)]
pub struct ToolResult {
    pub text: String,
    pub is_error: bool,
}

impl ToolResult {
    pub fn ok(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            is_error: false,
        }
    }

    pub fn err(text: impl Into<String>) -> Self {
        Self {
            text: text.into(),
            is_error: true,
        }
    }
}

/// 统一异步工具接口。
#[async_trait]
pub trait Tool: Send + Sync {
    fn name(&self) -> &str;
    fn access(&self) -> ToolAccess;
    fn definition(&self) -> ToolDefinition;

    /// 审批卡片展示文案（如 shell 命令或待写入路径）。
    fn approval_display(&self, args: &Map<String, Value>) -> String {
        format!(
            "{} {}",
            self.name(),
            serde_json::to_string(args).unwrap_or_default()
        )
    }

    /// 可选「本会话记住」模式前缀。
    fn remember_pattern(&self, _args: &Map<String, Value>) -> Option<(String, String)> {
        None
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult;
}

/// 进程级工具注册表。
#[derive(Default)]
pub struct ToolRegistry {
    tools: BTreeMap<String, Arc<dyn Tool>>,
}

impl ToolRegistry {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn register(&mut self, tool: Arc<dyn Tool>) {
        self.tools.insert(tool.name().to_string(), tool);
    }

    pub fn get(&self, name: &str) -> Option<Arc<dyn Tool>> {
        self.tools.get(name).cloned()
    }

    pub fn definitions(&self) -> Vec<ToolDefinition> {
        self.tools.values().map(|t| t.definition()).collect()
    }

    pub fn names(&self) -> BTreeSet<String> {
        self.tools.keys().cloned().collect()
    }
}

/// 把用户相对路径安全解析到 `workspace_root` 内部，拒绝 `..` 路径逃逸。
pub fn resolve_safe_path(root: &Path, raw: &str) -> Result<PathBuf, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed == "." || trimmed == "/" {
        return Ok(root.to_path_buf());
    }
    let rel = trimmed.trim_start_matches('/').trim_start_matches('\\');
    let candidate = Path::new(rel);
    let mut normalized = PathBuf::new();
    for comp in candidate.components() {
        match comp {
            Component::Normal(part) => normalized.push(part),
            Component::CurDir => {}
            Component::ParentDir => {
                if !normalized.pop() {
                    return Err(format!("路径越界，禁止访问工作区外目录：{raw}"));
                }
            }
            Component::RootDir | Component::Prefix(_) => {
                return Err(format!("请使用相对工作区的路径：{raw}"));
            }
        }
    }
    Ok(root.join(normalized))
}

pub fn arg_str<'a>(args: &'a Map<String, Value>, key: &str) -> Option<&'a str> {
    args.get(key)
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
}

pub fn arg_raw_str<'a>(args: &'a Map<String, Value>, key: &str) -> Option<&'a str> {
    args.get(key).and_then(Value::as_str)
}

pub fn arg_usize(args: &Map<String, Value>, key: &str) -> Option<usize> {
    args.get(key)
        .and_then(Value::as_u64)
        .and_then(|v| usize::try_from(v).ok())
}

pub fn arg_bool(args: &Map<String, Value>, key: &str) -> bool {
    args.get(key).and_then(Value::as_bool).unwrap_or(false)
}
