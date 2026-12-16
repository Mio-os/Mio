//! 会话待办清单磁盘原子持久化（对齐 JVM `TodoListStore.kt`）：
//! - 落盘路径：`<data_dir>/todos/<safe_session_id>.json`；
//! - 采用临时文件 + 原子 rename 写入，避免中途崩溃损坏 JSON；
//! - 删除会话时同步回收磁盘待办文件。

use crate::interaction::InteractionHub;
use crate::registry::{Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{TodoItem, TodoPriority, TodoStatus, ToolAccess};
use serde_json::{json, Map, Value};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Arc;

#[derive(Clone, Debug)]
pub(crate) struct TodoDiskStore {
    root: PathBuf,
}

impl TodoDiskStore {
    pub fn open(data_dir: &Path) -> Self {
        Self {
            root: data_dir.join("todos"),
        }
    }

    fn path_for(&self, session_id: &str) -> PathBuf {
        let safe: String = session_id
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() || matches!(c, '-' | '_') {
                    c
                } else {
                    '_'
                }
            })
            .collect();
        let name = if safe.is_empty() {
            "default".to_string()
        } else {
            safe
        };
        self.root.join(format!("{name}.json"))
    }

    pub fn load(&self, session_id: &str) -> Option<Vec<TodoItem>> {
        let path = self.path_for(session_id);
        let raw = fs::read_to_string(&path).ok()?;
        serde_json::from_str::<Vec<TodoItem>>(&raw).ok()
    }

    pub fn save(&self, session_id: &str, items: &[TodoItem]) {
        if session_id.trim().is_empty() {
            return;
        }
        if items.is_empty() {
            self.delete(session_id);
            return;
        }
        if fs::create_dir_all(&self.root).is_err() {
            return;
        }
        let target = self.path_for(session_id);
        let tmp = self
            .root
            .join(format!(".todo_{}.tmp", uuid::Uuid::new_v4().simple()));
        if let Ok(body) = serde_json::to_string_pretty(items) {
            if fs::write(&tmp, body).is_ok() && fs::rename(&tmp, &target).is_err() {
                let _ = fs::copy(&tmp, &target);
                let _ = fs::remove_file(&tmp);
            }
        }
    }

    pub fn delete(&self, session_id: &str) {
        if session_id.trim().is_empty() {
            return;
        }
        let _ = fs::remove_file(self.path_for(session_id));
    }
}

pub struct TodoWriteTool {
    pub hub: Arc<InteractionHub>,
}

#[async_trait]
impl Tool for TodoWriteTool {
    fn name(&self) -> &str {
        "todo_write"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "更新当前会话的多步骤待办任务清单（自动持久化落盘）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "items": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "content": { "type": "string", "description": "待办事项内容（兼容旧别名 text）" },
                                "text": { "type": "string", "description": "content 的兼容别名" },
                                "status": { "type": "string", "enum": ["pending", "in_progress", "completed", "skipped", "failed"] },
                                "priority": { "type": "string", "enum": ["high", "medium", "low"] }
                            }
                        }
                    }
                },
                "required": ["items"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(arr) = args.get("items").and_then(Value::as_array) else {
            return ToolResult::err("缺少数组参数 items。");
        };
        let mut parsed = Vec::with_capacity(arr.len());
        for (idx, item) in arr.iter().enumerate() {
            let Some(obj) = item.as_object() else {
                return ToolResult::err(format!("items[{idx}] 必须是 JSON 对象。"));
            };
            let Some(text) = obj
                .get("content")
                .or_else(|| obj.get("text"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
            else {
                return ToolResult::err(format!("items[{idx}] 缺少非空的 content（或 text）字段。"));
            };
            let status = match obj.get("status").filter(|v| !v.is_null()) {
                None => TodoStatus::Pending,
                Some(v) => match v.as_str().map(str::trim).map(str::to_ascii_lowercase).as_deref() {
                    Some("pending") => TodoStatus::Pending,
                    Some("in_progress") => TodoStatus::InProgress,
                    Some("completed") => TodoStatus::Completed,
                    Some("skipped") => TodoStatus::Skipped,
                    Some("failed") => TodoStatus::Failed,
                    _ => return ToolResult::err(format!("items[{idx}].status 非法：仅支持 pending / in_progress / completed / skipped / failed。")),
                },
            };
            let priority = match obj.get("priority").filter(|v| !v.is_null()) {
                None => TodoPriority::Medium,
                Some(v) => match v.as_str().map(str::trim).map(str::to_ascii_lowercase).as_deref() {
                    Some("high") => TodoPriority::High,
                    Some("medium") => TodoPriority::Medium,
                    Some("low") => TodoPriority::Low,
                    _ => return ToolResult::err(format!("items[{idx}].priority 非法：仅支持 high / medium / low。")),
                },
            };
            parsed.push(TodoItem {
                text: text.to_string(),
                status,
                priority,
            });
        }
        let count = parsed.len();
        self.hub.set_todos(&ctx.session_id, parsed);
        ToolResult::ok(format!("已更新待办清单（共 {count} 项）。"))
    }
}

pub struct TodoReadTool {
    pub hub: Arc<InteractionHub>,
}

#[async_trait]
impl Tool for TodoReadTool {
    fn name(&self) -> &str {
        "todo_read"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "读取当前会话的任务清单、状态和高优先级标记。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {}
            }),
        }
    }

    async fn invoke(&self, _args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("❌ 任务清单缺少会话上下文。");
        }
        let items = self.hub.todos(&ctx.session_id);
        if items.is_empty() {
            return ToolResult::ok("（任务清单为空）");
        }
        let done = items.iter().filter(|i| i.status == TodoStatus::Completed).count();
        let doing = items.iter().filter(|i| i.status == TodoStatus::InProgress).count();
        let lines: Vec<String> = items
            .iter()
            .map(|item| {
                let mark = match item.status {
                    TodoStatus::Completed => "[x]",
                    TodoStatus::InProgress => "[>]",
                    TodoStatus::Pending => "[ ]",
                    TodoStatus::Skipped => "[-]",
                    TodoStatus::Failed => "[!]",
                };
                let pri = if item.priority == TodoPriority::High {
                    "（高）"
                } else {
                    ""
                };
                format!("{mark}{pri} {}", item.text)
            })
            .collect();
        let doing_note = if doing > 0 {
            format!(" · {doing} 进行中")
        } else {
            String::new()
        };
        ToolResult::ok(format!(
            "当前任务清单（{} 项 · {done} 完成{doing_note}）\n{}",
            items.len(),
            lines.join("\n")
        ))
    }
}
