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
                let prev = entry.permission.mode;
                entry.permission.mode = target;
                entry.permission.challenge_id = None;
                // 权限降级时清空本次会话记住的放行白名单，防止低权限档位绕过审批
                if permission_rank(target) < permission_rank(prev) {
                    entry.remembered_patterns.clear();
                }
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
        self.confirm_permission_change_checked(session_id, challenge_id)
            .0
    }

    pub fn confirm_permission_change_checked(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> (SessionPermissionState, bool) {
        let (state, confirmed) = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.entry(session_id.to_string()).or_default();
            let matched = !challenge_id.trim().is_empty()
                && entry.permission.challenge_id.as_deref() == Some(challenge_id);
            if matched {
                entry.permission.mode = SessionPermission::Full;
                entry.permission.challenge_id = None;
            }
            (entry.permission.clone(), matched)
        };
        if confirmed {
            let _ = self.events_tx.send(ServerEvent::PermissionState {
                session_id: session_id.to_string(),
                state: state.clone(),
            });
        }
        (state, confirmed)
    }

    pub fn cancel_permission_change(
        &self,
        session_id: &str,
        challenge_id: &str,
    ) -> SessionPermissionState {
        let (state, changed) = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.entry(session_id.to_string()).or_default();
            let matched = !challenge_id.trim().is_empty()
                && entry.permission.challenge_id.as_deref() == Some(challenge_id);
            if matched {
                entry.permission.challenge_id = None;
            }
            (entry.permission.clone(), matched)
        };
        if changed {
            let _ = self.events_tx.send(ServerEvent::PermissionState {
                session_id: session_id.to_string(),
                state: state.clone(),
            });
        }
        state
    }

    pub fn set_permission_silent(&self, session_id: &str, mode: SessionPermission) {
        let mut guard = self.sessions.lock().expect("interaction lock poisoned");
        let entry = guard.entry(session_id.to_string()).or_default();
        entry.permission.mode = mode;
        entry.permission.challenge_id = None;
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

    pub fn clear_session(&self, session_id: &str) {
        if let Ok(mut guard) = self.sessions.lock() {
            guard.remove(session_id);
        }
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
            let Some(pos) = entry.approvals.iter().position(|a| a.dto.id == request_id) else {
                return false;
            };
            if allow {
                if let Some(pat) = remember_pattern.filter(|s| !s.trim().is_empty()) {
                    entry.remembered_patterns.insert(pat);
                }
            }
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

fn permission_rank(mode: SessionPermission) -> u8 {
    match mode {
        SessionPermission::Plan => 0,
        SessionPermission::Guarded => 1,
        SessionPermission::Full => 2,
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
                Some("skipped") => TodoStatus::Skipped,
                Some("failed") => TodoStatus::Failed,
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
        "ask_user_question"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "向用户收集必要确认、选择或缺失信息，等待回答后继续；一次支持 1..4 题。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "questions": {
                        "type": "array",
                        "description": "问题列表（1..4 题），逐题作答",
                        "items": {
                            "type": "object",
                            "properties": {
                                "question": { "type": "string", "description": "要问的问题（一句话，自包含）" },
                                "header": { "type": "string", "description": "短标题（≤12 字，区分多题；可省略）" },
                                "options": {
                                    "type": "array",
                                    "description": "选项列表（1..8 项；用户也可自填选项外的答案）",
                                    "items": {
                                        "anyOf": [
                                            { "type": "string" },
                                            {
                                                "type": "object",
                                                "properties": {
                                                    "label": { "type": "string" },
                                                    "description": { "type": "string" }
                                                },
                                                "required": ["label"]
                                            }
                                        ]
                                    }
                                },
                                "multi_select": { "type": "boolean", "description": "允许多选（缺省 false = 单选）" }
                            },
                            "required": ["question", "options"]
                        }
                    }
                },
                "required": ["questions"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let items = parse_ask_questions(args);
        if items.is_empty() {
            return ToolResult::err("❌ 缺少参数 questions（1..4 题，每题 {question, options}）。");
        }
        if items.len() > 4 {
            return ToolResult::err(format!("❌ questions 最多 4 题（当前 {} 题）。", items.len()));
        }
        let mut answers = Vec::with_capacity(items.len());
        for (idx, (question, header, options, multi)) in items.into_iter().enumerate() {
            match self
                .hub
                .ask_question(
                    &ctx.session_id,
                    question,
                    options,
                    multi,
                    header.clone(),
                    ctx.cancel.clone(),
                )
                .await
            {
                Ok(ans) => {
                    let label = header.unwrap_or_else(|| format!("第 {} 题", idx + 1));
                    answers.push((label, ans));
                }
                Err(e) => return ToolResult::err(e),
            }
        }
        if answers.len() == 1 {
            ToolResult::ok(format!("用户回答：{}", answers[0].1))
        } else {
            let joined = answers
                .into_iter()
                .map(|(lbl, ans)| format!("「{lbl}」用户回答：{ans}"))
                .collect::<Vec<_>>()
                .join("\n");
            ToolResult::ok(joined)
        }
    }
}

type ParsedQuestion = (String, Option<String>, Vec<QuestionOptionDto>, bool);

fn parse_ask_questions(args: &Map<String, Value>) -> Vec<ParsedQuestion> {
    let parse_opts = |v: Option<&Value>| -> Vec<QuestionOptionDto> {
        v.and_then(Value::as_array)
            .map(|arr| {
                arr.iter()
                    .filter_map(|item| {
                        if let Some(s) = item.as_str().map(str::trim).filter(|s| !s.is_empty()) {
                            return Some(QuestionOptionDto {
                                label: s.to_string(),
                                description: None,
                            });
                        }
                        let o = item.as_object()?;
                        let label = o.get("label")?.as_str()?.trim().to_string();
                        if label.is_empty() {
                            return None;
                        }
                        let description = o
                            .get("description")
                            .and_then(Value::as_str)
                            .map(ToOwned::to_owned);
                        Some(QuestionOptionDto { label, description })
                    })
                    .collect()
            })
            .unwrap_or_default()
    };
    if let Some(arr) = args.get("questions").and_then(Value::as_array) {
        return arr
            .iter()
            .filter_map(|v| {
                let o = v.as_object()?;
                let q = arg_str(o, "question")?.to_string();
                let header = arg_str(o, "header").map(ToOwned::to_owned);
                let multi = arg_bool(o, "multi_select");
                Some((q, header, parse_opts(o.get("options")), multi))
            })
            .collect();
    }
    // 兼容单题扁平传参
    if let Some(q) = arg_str(args, "question") {
        return vec![(
            q.to_string(),
            arg_str(args, "header").map(ToOwned::to_owned),
            parse_opts(args.get("options")),
            arg_bool(args, "multi_select"),
        )];
    }
    Vec::new()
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
        let resolved = resolve_deliverable_path(raw_path, &ctx.workspace_root);
        let Some(file_path) = resolved else {
            return ToolResult::err(format!(
                "❌ 文件不存在：{raw_path}（工作区相对路径、file:// URI 或绝对路径）"
            ));
        };
        let file_name = file_path
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or(raw_path);
        let uri = format!(
            "file://{}",
            file_path.to_string_lossy().replace('\\', "/")
        );
        ToolResult::with_deliverable(
            format!("✅ 已交付：{file_name}（{description}）——交付卡已展示给用户，可点开查看。"),
            uri,
            description,
        )
    }
}

fn resolve_deliverable_path(raw: &str, workspace_root: &std::path::Path) -> Option<std::path::PathBuf> {
    let trimmed = raw.trim();
    if let Some(stripped) = trimmed.strip_prefix("file://") {
        let candidate = std::path::PathBuf::from(stripped.trim_start_matches('/'));
        if candidate.is_file() {
            return candidate.canonicalize().ok().or(Some(candidate));
        }
        let raw_abs = std::path::PathBuf::from(stripped);
        if raw_abs.is_file() {
            return raw_abs.canonicalize().ok().or(Some(raw_abs));
        }
    }
    let direct = std::path::PathBuf::from(trimmed);
    if direct.is_absolute() && direct.is_file() {
        return direct.canonicalize().ok().or(Some(direct));
    }
    let rel = crate::registry::resolve_safe_path(workspace_root, trimmed).ok()?;
    if rel.is_file() {
        return rel.canonicalize().ok().or(Some(rel));
    }
    None
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
