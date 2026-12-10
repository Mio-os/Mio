use crate::registry::{arg_bool, arg_str, Tool, ToolCallContext, ToolResult};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{
    ApprovalRememberOptionDto, PendingQuestionDto, QuestionOptionDto, ServerEvent,
    SessionPermission, SessionPermissionState, TodoItem, TodoPriority, TodoStatus, ToolAccess,
    ToolApprovalDto,
};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::{broadcast, oneshot};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

struct PendingApproval {
    dto: ToolApprovalDto,
    responder: oneshot::Sender<bool>,
}

struct PendingQuestion {
    dto: PendingQuestionDto,
    responder: oneshot::Sender<String>,
}

#[derive(Default)]
struct SessionInteractionState {
    permission: SessionPermissionState,
    remembered_patterns: HashSet<String>,
    approvals: Vec<PendingApproval>,
    questions: Vec<PendingQuestion>,
    todos: Vec<TodoItem>,
}

/// Harness 三档权限、工具审批、问答与待办中枢（跨端 SSE 实时同步）。
pub struct InteractionHub {
    sessions: Mutex<HashMap<String, SessionInteractionState>>,
    events_tx: broadcast::Sender<ServerEvent>,
}

impl InteractionHub {
    pub fn new(events_tx: broadcast::Sender<ServerEvent>) -> Self {
        Self {
            sessions: Mutex::new(HashMap::new()),
            events_tx,
        }
    }

    pub fn permission_state(&self, session_id: &str) -> SessionPermissionState {
        let guard = self.sessions.lock().expect("interaction lock poisoned");
        guard
            .get(session_id)
            .map(|s| s.permission.clone())
            .unwrap_or_default()
    }

    /// 切换会话权限模式：升至 `Full` 自动进入两步二次确认（返回 `challenge_id`），其余直接生效。
    pub fn request_permission_change(
        &self,
        session_id: &str,
        target: SessionPermission,
    ) -> SessionPermissionState {
        let state = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.entry(session_id.to_string()).or_default();
            if target == SessionPermission::Full && entry.permission.mode != SessionPermission::Full
            {
                entry.permission.challenge_id = Some(Uuid::new_v4().to_string());
            } else {
                entry.permission.mode = target;
                entry.permission.challenge_id = None;
            }
            entry.permission.clone()
        };
        let _ = self.events_tx.send(ServerEvent::PermissionState {
            session_id: session_id.to_string(),
            state: state.clone(),
        });
        state
    }

    pub fn confirm_permission_change(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> SessionPermissionState {
        let state = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.entry(session_id.to_string()).or_default();
            if entry.permission.challenge_id.as_deref() == Some(challenge_id) {
                entry.permission.mode = SessionPermission::Full;
                entry.permission.challenge_id = None;
            }
            entry.permission.clone()
        };
        let _ = self.events_tx.send(ServerEvent::PermissionState {
            session_id: session_id.to_string(),
            state: state.clone(),
        });
        state
    }

    pub fn cancel_permission_change(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> SessionPermissionState {
        let state = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.entry(session_id.to_string()).or_default();
            if entry.permission.challenge_id.as_deref() == Some(challenge_id) {
                entry.permission.challenge_id = None;
            }
            entry.permission.clone()
        };
        let _ = self.events_tx.send(ServerEvent::PermissionState {
            session_id: session_id.to_string(),
            state: state.clone(),
        });
        state
    }

    pub fn set_permission_direct(&self, session_id: &str, mode: SessionPermission) {
        let state = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.entry(session_id.to_string()).or_default();
            entry.permission.mode = mode;
            entry.permission.challenge_id = None;
            entry.permission.clone()
        };
        let _ = self.events_tx.send(ServerEvent::PermissionState {
            session_id: session_id.to_string(),
            state,
        });
    }

    /// 按会话权限档位判定工具是否放行、直接拒绝或挂起等待用户审批。
    pub async fn check_and_approve(
        &self,
        session_id: &str,
        tool_name: &str,
        access: ToolAccess,
        display_text: String,
        remember_option: Option<(String, String)>,
        cancel: CancellationToken,
    ) -> Result<(), String> {
        if access == ToolAccess::Read {
            return Ok(());
        }

        let (mode, remembered) = {
            let guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.get(session_id);
            let mode = entry
                .map(|e| e.permission.mode)
                .unwrap_or(SessionPermission::Guarded);
            let matched = entry
                .zip(remember_option.as_ref())
                .map(|(e, (pat, _))| e.remembered_patterns.contains(pat))
                .unwrap_or(false);
            (mode, matched)
        };

        if mode == SessionPermission::Plan && access != ToolAccess::AlwaysAsk {
            return Err(format!(
                "当前会话处于只读（PLAN）模式，已阻止执行 {tool_name}。"
            ));
        }
        if mode == SessionPermission::Full && access != ToolAccess::AlwaysAsk {
            return Ok(());
        }
        if remembered && access != ToolAccess::AlwaysAsk {
            return Ok(());
        }

        let request_id = Uuid::new_v4().to_string();
        let (tx, rx) = oneshot::channel();
        let dto = ToolApprovalDto {
            id: request_id.clone(),
            session_id: session_id.to_string(),
            tool_name: tool_name.to_string(),
            display_text,
            remember_option: remember_option
                .map(|(pattern, label)| ApprovalRememberOptionDto { pattern, label }),
            risk_warning: (access == ToolAccess::Shell || access == ToolAccess::Change)
                .then(|| "此操作将修改工作区或执行宿主机命令，请确认后放行。".to_string()),
        };

        {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            guard
                .entry(session_id.to_string())
                .or_default()
                .approvals
                .push(PendingApproval { dto, responder: tx });
        }
        self.publish_interactions(session_id);

        let decision = tokio::select! {
            biased;
            _ = cancel.cancelled() => {
                self.drop_approval(session_id, &request_id);
                return Err("已取消等待审批。".to_string());
            }
            res = rx => res.unwrap_or(false),
        };

        if decision {
            Ok(())
        } else {
            Err(format!("用户已拒绝执行 {tool_name}。"))
        }
    }

    pub fn resolve_approval(
        &self,
        session_id: &str,
        request_id: &str,
        allow: bool,
        remember_pattern: Option<String>,
    ) -> bool {
        let responder = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let Some(entry) = guard.get_mut(session_id) else {
                return false;
            };
            if allow {
                if let Some(pat) = remember_pattern.filter(|s| !s.trim().is_empty()) {
                    entry.remembered_patterns.insert(pat);
                }
            }
            let Some(pos) = entry.approvals.iter().position(|a| a.dto.id == request_id) else {
                return false;
            };
            entry.approvals.remove(pos).responder
        };
        self.publish_interactions(session_id);
        responder.send(allow).is_ok()
    }

    pub async fn ask_question(
        &self,
        session_id: &str,
        question: String,
        options: Vec<QuestionOptionDto>,
        multi_select: bool,
        header: Option<String>,
        cancel: CancellationToken,
    ) -> Result<String, String> {
        let qid = Uuid::new_v4().to_string();
        let (tx, rx) = oneshot::channel();
        let dto = PendingQuestionDto {
            id: qid.clone(),
            question,
            options,
            multi_select,
            created_at: now_ms(),
            header,
            session_id: session_id.to_string(),
            root_session_id: session_id.to_string(),
        };
        {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            guard
                .entry(session_id.to_string())
                .or_default()
                .questions
                .push(PendingQuestion { dto, responder: tx });
        }
        self.publish_interactions(session_id);

        tokio::select! {
            biased;
            _ = cancel.cancelled() => {
                self.drop_question(session_id, &qid);
                Err("已取消提问。".to_string())
            }
            res = rx => res.map_err(|_| "用户未回答问题。".to_string()),
        }
    }

    pub fn answer_question(&self, session_id: &str, question_id: &str, answer: String) -> bool {
        let responder = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let Some(entry) = guard.get_mut(session_id) else {
                return false;
            };
            let Some(pos) = entry.questions.iter().position(|q| q.dto.id == question_id) else {
                return false;
            };
            entry.questions.remove(pos).responder
        };
        self.publish_interactions(session_id);
        responder.send(answer).is_ok()
    }

    pub fn set_todos(&self, session_id: &str, items: Vec<TodoItem>) {
        {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            guard.entry(session_id.to_string()).or_default().todos = items.clone();
        }
        let _ = self.events_tx.send(ServerEvent::TodoState {
            session_id: session_id.to_string(),
            items,
        });
    }

    pub fn todos(&self, session_id: &str) -> Vec<TodoItem> {
        let guard = self.sessions.lock().expect("interaction lock poisoned");
        guard
            .get(session_id)
            .map(|e| e.todos.clone())
            .unwrap_or_default()
    }

    pub fn snapshot_interactions(
        &self,
        session_id: &str,
    ) -> (Vec<ToolApprovalDto>, Vec<PendingQuestionDto>) {
        let guard = self.sessions.lock().expect("interaction lock poisoned");
        match guard.get(session_id) {
            Some(e) => (
                e.approvals.iter().map(|a| a.dto.clone()).collect(),
                e.questions.iter().map(|q| q.dto.clone()).collect(),
            ),
            None => (Vec::new(), Vec::new()),
        }
    }

    fn drop_approval(&self, session_id: &str, request_id: &str) {
        if let Ok(mut guard) = self.sessions.lock() {
            if let Some(entry) = guard.get_mut(session_id) {
                entry.approvals.retain(|a| a.dto.id != request_id);
            }
        }
        self.publish_interactions(session_id);
    }

    fn drop_question(&self, session_id: &str, question_id: &str) {
        if let Ok(mut guard) = self.sessions.lock() {
            if let Some(entry) = guard.get_mut(session_id) {
                entry.questions.retain(|q| q.dto.id != question_id);
            }
        }
        self.publish_interactions(session_id);
    }

    fn publish_interactions(&self, session_id: &str) {
        let (approvals, questions) = self.snapshot_interactions(session_id);
        let _ = self.events_tx.send(ServerEvent::InteractionsSnapshot {
            session_id: session_id.to_string(),
            approvals,
            questions,
        });
    }
}

// ---- todo_write & ask_user tools ----

pub struct TodoWriteTool {
    pub hub: Arc<InteractionHub>,
}

#[async_trait]
impl Tool for TodoWriteTool {
    fn name(&self) -> &str {
        "todo_write"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "更新当前会话的多步骤待办任务清单。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "items": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "text": { "type": "string" },
                                "status": { "type": "string", "enum": ["pending", "in_progress", "completed"] },
                                "priority": { "type": "string", "enum": ["high", "medium", "low"] }
                            },
                            "required": ["text"]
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
        for item in arr {
            let Some(obj) = item.as_object() else {
                continue;
            };
            let Some(text) = obj.get("text").and_then(Value::as_str).filter(|s| !s.trim().is_empty()) else {
                continue;
            };
            let status = match obj
                .get("status")
                .and_then(Value::as_str)
                .map(|s| s.to_ascii_lowercase())
                .as_deref()
            {
                Some("in_progress") => TodoStatus::InProgress,
                Some("completed") => TodoStatus::Completed,
                _ => TodoStatus::Pending,
            };
            let priority = match obj
                .get("priority")
                .and_then(Value::as_str)
                .map(|s| s.to_ascii_lowercase())
                .as_deref()
            {
                Some("high") => TodoPriority::High,
                Some("low") => TodoPriority::Low,
                _ => TodoPriority::Medium,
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

pub struct AskUserTool {
    pub hub: Arc<InteractionHub>,
}

#[async_trait]
impl Tool for AskUserTool {
    fn name(&self) -> &str {
        "ask_user"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "向用户发起结构化选择题或澄清问题并等待回答。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "question": { "type": "string" },
                    "header": { "type": "string" },
                    "multi_select": { "type": "boolean" },
                    "options": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "label": { "type": "string" },
                                "description": { "type": "string" }
                            },
                            "required": ["label"]
                        }
                    }
                },
                "required": ["question"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(question) = arg_str(args, "question") else {
            return ToolResult::err("缺少参数 question。");
        };
        let header = arg_str(args, "header").map(ToOwned::to_owned);
        let multi = arg_bool(args, "multi_select");
        let options = args
            .get("options")
            .and_then(Value::as_array)
            .map(|arr| {
                arr.iter()
                    .filter_map(|v| {
                        let o = v.as_object()?;
                        let label = o.get("label")?.as_str()?.to_string();
                        let description = o
                            .get("description")
                            .and_then(Value::as_str)
                            .map(ToOwned::to_owned);
                        Some(QuestionOptionDto { label, description })
                    })
                    .collect()
            })
            .unwrap_or_default();

        match self
            .hub
            .ask_question(
                &ctx.session_id,
                question.to_string(),
                options,
                multi,
                header,
                ctx.cancel.clone(),
            )
            .await
        {
            Ok(answer) => ToolResult::ok(answer),
            Err(e) => ToolResult::err(e),
        }
    }
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
