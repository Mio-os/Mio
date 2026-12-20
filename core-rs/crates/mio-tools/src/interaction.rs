use crate::registry::{arg_bool, arg_str, Tool, ToolCallContext, ToolResult};
use crate::todo_store::TodoDiskStore;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{
    ApprovalRememberOptionDto, PendingQuestionDto, QuestionOptionDto, ServerEvent,
    SessionPermission, SessionPermissionState, TodoItem, ToolAccess, ToolApprovalDto,
    ToolExecutionMode,
};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::{broadcast, oneshot};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 单一审批决策枚举（由 `evaluate_approval` 统一产出，`check_and_approve` 与 `would_wait_for_approval` 共用）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ApprovalDecision {
    Allow,
    Deny,
    Wait,
}

/// 纯函数审批判定器：按 `(mode, access, remembered)` 唯一口径决定直接放行、只读拒绝或挂起等待人工审批。
pub fn evaluate_approval(
    mode: SessionPermission,
    access: ToolAccess,
    remembered: bool,
) -> ApprovalDecision {
    if access == ToolAccess::Read {
        return ApprovalDecision::Allow;
    }
    if mode == SessionPermission::Plan {
        return ApprovalDecision::Deny;
    }
    if access != ToolAccess::AlwaysAsk && (mode == SessionPermission::Full || remembered) {
        return ApprovalDecision::Allow;
    }
    ApprovalDecision::Wait
}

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
    permission_loaded: bool,
    remembered_patterns: HashSet<String>,
    approvals: Vec<PendingApproval>,
    questions: Vec<PendingQuestion>,
    todos: Vec<TodoItem>,
    todos_loaded: bool,
}

/// Harness 三档权限、工具审批、问答与待办中枢（跨端 SSE 实时同步）。
pub struct InteractionHub {
    sessions: Mutex<HashMap<String, SessionInteractionState>>,
    events_tx: broadcast::Sender<ServerEvent>,
    todo_store: Option<TodoDiskStore>,
}

impl InteractionHub {
    pub fn new(events_tx: broadcast::Sender<ServerEvent>) -> Self {
        Self {
            sessions: Mutex::new(HashMap::new()),
            events_tx,
            todo_store: None,
        }
    }

    pub fn with_data_dir(events_tx: broadcast::Sender<ServerEvent>, data_dir: PathBuf) -> Self {
        Self {
            sessions: Mutex::new(HashMap::new()),
            events_tx,
            todo_store: Some(TodoDiskStore::open(&data_dir)),
        }
    }

    pub fn permission_state(&self, session_id: &str) -> SessionPermissionState {
        let guard = self.sessions.lock().expect("interaction lock poisoned");
        guard
            .get(session_id)
            .map(|s| s.permission.clone())
            .unwrap_or_default()
    }

    pub fn permission_state_if_loaded(&self, session_id: &str) -> Option<SessionPermissionState> {
        let guard = self.sessions.lock().expect("interaction lock poisoned");
        guard
            .get(session_id)
            .filter(|s| s.permission_loaded)
            .map(|s| s.permission.clone())
    }

    /// 仅当内存尚未初始化该会话权限时，用 SQLite 持久化值回填；绝不覆盖已加载或刚降级的内存态。
    pub fn set_permission_if_unloaded(
        &self,
        session_id: &str,
        mode: SessionPermission,
    ) -> SessionPermissionState {
        let mut guard = self.sessions.lock().expect("interaction lock poisoned");
        let entry = guard.entry(session_id.to_string()).or_default();
        if !entry.permission_loaded {
            entry.permission.mode = mode;
            entry.permission.challenge_id = None;
            entry.permission_loaded = true;
        }
        entry.permission.clone()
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
            entry.permission_loaded = true;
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
                entry.permission_loaded = true;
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
        let prev = entry.permission.mode;
        entry.permission.mode = mode;
        entry.permission.challenge_id = None;
        entry.permission_loaded = true;
        if permission_rank(mode) < permission_rank(prev) {
            entry.remembered_patterns.clear();
        }
    }

    pub fn set_permission_direct(&self, session_id: &str, mode: SessionPermission) {
        let state = {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            let entry = guard.entry(session_id.to_string()).or_default();
            let prev = entry.permission.mode;
            entry.permission.mode = mode;
            entry.permission.challenge_id = None;
            entry.permission_loaded = true;
            if permission_rank(mode) < permission_rank(prev) {
                entry.remembered_patterns.clear();
            }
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
        if let Some(ref store) = self.todo_store {
            store.delete(session_id);
        }
    }

    fn lookup_mode_and_remembered(
        &self,
        session_id: &str,
        remember_pattern: Option<&str>,
    ) -> (SessionPermission, bool) {
        let guard = self.sessions.lock().expect("interaction lock poisoned");
        let entry = guard.get(session_id);
        let mode = entry
            .map(|e| e.permission.mode)
            .unwrap_or(SessionPermission::Guarded);
        let matched = entry
            .zip(remember_pattern)
            .map(|(e, pat)| e.remembered_patterns.contains(pat))
            .unwrap_or(false);
        (mode, matched)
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
        let (mode, remembered) = self.lookup_mode_and_remembered(
            session_id,
            remember_option.as_ref().map(|(pat, _)| pat.as_str()),
        );
        match evaluate_approval(mode, access, remembered) {
            ApprovalDecision::Allow => return Ok(()),
            ApprovalDecision::Deny => {
                return Err(format!(
                    "当前会话处于只读（PLAN）模式，已阻止执行 {tool_name}。"
                ));
            }
            ApprovalDecision::Wait => {}
        }

        if cancel.is_cancelled() {
            return Err("已取消等待审批。".to_string());
        }
        let request_id = Uuid::new_v4().to_string();
        let (tx, rx) = oneshot::channel();
        let risk_warning =
            crate::approval_format::infer_approval_risk_warning(tool_name, access, &display_text);
        let dto = ToolApprovalDto {
            id: request_id.clone(),
            session_id: session_id.to_string(),
            tool_name: tool_name.to_string(),
            display_text,
            remember_option: remember_option
                .map(|(pattern, label)| ApprovalRememberOptionDto { pattern, label }),
            risk_warning,
        };

        {
            let mut guard = self.sessions.lock().expect("interaction lock poisoned");
            guard
                .entry(session_id.to_string())
                .or_default()
                .approvals
                .push(PendingApproval { dto, responder: tx });
        }
        let mut cleanup = PendingDropGuard::approval(self, session_id, request_id);
        self.publish_interactions(session_id);

        let decision = tokio::select! {
            biased;
            _ = cancel.cancelled() => return Err("已取消等待审批。".to_string()),
            res = rx => {
                cleanup.disarm();
                res.unwrap_or(false)
            }
        };

        if decision {
            Ok(())
        } else {
            Err(format!("用户已拒绝执行 {tool_name}。"))
        }
    }

    /// 判定给定调用是否会挂起等待交互式人工审批（供后台无人值守自动化无在线客户端时快速失败，避免死等）。
    pub fn would_wait_for_approval(
        &self,
        session_id: &str,
        access: ToolAccess,
        remember_option: Option<&(String, String)>,
    ) -> bool {
        let (mode, remembered) = self.lookup_mode_and_remembered(
            session_id,
            remember_option.map(|(pat, _)| pat.as_str()),
        );
        evaluate_approval(mode, access, remembered) == ApprovalDecision::Wait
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
            let pending = entry.approvals.remove(pos);
            if allow {
                if let Some(pat) = remember_pattern.filter(|s| !s.trim().is_empty()) {
                    // 严格比对挂起卡片本身提供的记住模式，禁止调用方伪造注入任意模式
                    if pending
                        .dto
                        .remember_option
                        .as_ref()
                        .is_some_and(|opt| opt.pattern == pat)
                    {
                        entry.remembered_patterns.insert(pat);
                    }
                }
            }
            pending.responder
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
        if cancel.is_cancelled() {
            return Err("已取消提问。".to_string());
        }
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
        let mut cleanup = PendingDropGuard::question(self, session_id, qid);
        self.publish_interactions(session_id);

        tokio::select! {
            biased;
            _ = cancel.cancelled() => Err("已取消提问。".to_string()),
            res = rx => {
                cleanup.disarm();
                res.map_err(|_| "用户未回答问题。".to_string())
            }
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
            let entry = guard.entry(session_id.to_string()).or_default();
            entry.todos = items.clone();
            entry.todos_loaded = true;
        }
        if let Some(ref store) = self.todo_store {
            store.save(session_id, &items);
        }
        let _ = self.events_tx.send(ServerEvent::TodoState {
            session_id: session_id.to_string(),
            items,
        });
    }

    pub fn todos(&self, session_id: &str) -> Vec<TodoItem> {
        let mut guard = self.sessions.lock().expect("interaction lock poisoned");
        let entry = guard.entry(session_id.to_string()).or_default();
        if !entry.todos_loaded {
            entry.todos_loaded = true;
            if let Some(loaded) = self.todo_store.as_ref().and_then(|s| s.load(session_id)) {
                entry.todos = loaded;
            }
        }
        entry.todos.clone()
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

struct PendingDropGuard<'a> {
    hub: &'a InteractionHub,
    session_id: &'a str,
    id: Option<String>,
    is_approval: bool,
}
impl<'a> PendingDropGuard<'a> {
    fn approval(hub: &'a InteractionHub, session_id: &'a str, id: String) -> Self {
        Self { hub, session_id, id: Some(id), is_approval: true }
    }
    fn question(hub: &'a InteractionHub, session_id: &'a str, id: String) -> Self {
        Self { hub, session_id, id: Some(id), is_approval: false }
    }
    fn disarm(&mut self) { self.id = None; }
}
impl Drop for PendingDropGuard<'_> {
    fn drop(&mut self) {
        if let Some(id) = self.id.take() {
            if self.is_approval { self.hub.drop_approval(self.session_id, &id); }
            else { self.hub.drop_question(self.session_id, &id); }
        }
    }
}

fn permission_rank(mode: SessionPermission) -> u8 {
    match mode {
        SessionPermission::Plan => 0,
        SessionPermission::Guarded => 1,
        SessionPermission::Full => 2,
    }
}

// ---- ask_user_question tool (todo_write / todo_read live in todo_store.rs) ----

pub use crate::todo_store::{TodoReadTool, TodoWriteTool};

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

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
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

pub use crate::present_tool::PresentTool;

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn evaluate_approval_covers_all_mode_access_remembered_combinations() {
        let modes = [
            SessionPermission::Plan,
            SessionPermission::Guarded,
            SessionPermission::Full,
        ];
        let accesses = [
            ToolAccess::Read,
            ToolAccess::Write,
            ToolAccess::Change,
            ToolAccess::Shell,
            ToolAccess::Native,
            ToolAccess::AlwaysAsk,
            ToolAccess::Unknown,
        ];

        for mode in modes {
            for access in accesses {
                for remembered in [false, true] {
                    let expected = match (mode, access, remembered) {
                        (_, ToolAccess::Read, _) => ApprovalDecision::Allow,
                        (SessionPermission::Plan, _, _) => ApprovalDecision::Deny,
                        (_, ToolAccess::AlwaysAsk, _) => ApprovalDecision::Wait,
                        (SessionPermission::Full, _, _) => ApprovalDecision::Allow,
                        (SessionPermission::Guarded, _, true) => ApprovalDecision::Allow,
                        (SessionPermission::Guarded, _, false) => ApprovalDecision::Wait,
                    };
                    assert_eq!(
                        evaluate_approval(mode, access, remembered),
                        expected,
                        "mismatch for mode={mode:?}, access={access:?}, remembered={remembered}"
                    );
                }
            }
        }
    }

    #[tokio::test]
    async fn interaction_hub_check_and_would_wait_share_single_decision_contract() {
        let (tx, _rx) = broadcast::channel(16);
        let hub = Arc::new(InteractionHub::new(tx));
        let sid = "s-eval";
        let rem = ("cargo:*".to_string(), "允许 cargo:*".to_string());

        // 1. PLAN：Read 放行不等待；Shell 直接拒绝不等待（反例：即使传 remember 也不放行）
        hub.set_permission_direct(sid, SessionPermission::Plan);
        assert!(!hub.would_wait_for_approval(sid, ToolAccess::Read, None));
        assert!(!hub.would_wait_for_approval(sid, ToolAccess::Shell, Some(&rem)));
        assert!(hub
            .check_and_approve(sid, "read_file", ToolAccess::Read, "r".into(), None, CancellationToken::new())
            .await
            .is_ok());
        assert!(hub
            .check_and_approve(sid, "workenv_shell", ToolAccess::Shell, "s".into(), Some(rem.clone()), CancellationToken::new())
            .await
            .is_err());

        // 2. GUARDED：未记住必等；用户批准并记住后免等；AlwaysAsk 永不免等
        hub.set_permission_direct(sid, SessionPermission::Guarded);
        assert!(hub.would_wait_for_approval(sid, ToolAccess::Shell, Some(&rem)));
        let hub_bg = hub.clone();
        let rem_bg = rem.clone();
        let waiter = tokio::spawn(async move {
            hub_bg
                .check_and_approve(sid, "workenv_shell", ToolAccess::Shell, "cargo test".into(), Some(rem_bg), CancellationToken::new())
                .await
        });
        let req_id = loop {
            let (approvals, _) = hub.snapshot_interactions(sid);
            if let Some(first) = approvals.first() {
                break first.id.clone();
            }
            tokio::task::yield_now().await;
        };
        assert!(hub.resolve_approval(sid, &req_id, true, Some(rem.0.clone())));
        assert!(waiter.await.unwrap().is_ok());

        // 记住后同类 Shell 免等，但 AlwaysAsk 仍必等
        assert!(!hub.would_wait_for_approval(sid, ToolAccess::Shell, Some(&rem)));
        assert!(hub.would_wait_for_approval(sid, ToolAccess::AlwaysAsk, Some(&rem)));
        assert!(hub
            .check_and_approve(sid, "workenv_shell", ToolAccess::Shell, "cargo build".into(), Some(rem.clone()), CancellationToken::new())
            .await
            .is_ok());

        // 3. FULL：普通 Shell 免等，AlwaysAsk 仍必等
        hub.set_permission_direct(sid, SessionPermission::Full);
        assert!(!hub.would_wait_for_approval(sid, ToolAccess::Shell, None));
        assert!(hub.would_wait_for_approval(sid, ToolAccess::AlwaysAsk, Some(&rem)));
        assert!(hub
            .check_and_approve(sid, "workenv_shell", ToolAccess::Shell, "rm -rf build".into(), None, CancellationToken::new())
            .await
            .is_ok());

        // 4. 降级（set_permission_direct / set_permission_silent）必须清空已记住放行规则，
        // 且已加载权限不能被 set_permission_if_unloaded 用过期持久态回写
        hub.set_permission_direct(sid, SessionPermission::Guarded);
        assert!(
            hub.would_wait_for_approval(sid, ToolAccess::Shell, Some(&rem)),
            "downgrade via set_permission_direct must clear remembered patterns"
        );
        let kept = hub.set_permission_if_unloaded(sid, SessionPermission::Full);
        assert_eq!(kept.mode, SessionPermission::Guarded);
    }
}
