//! 统一后台作业与长期自主目标公共工具组（1:1 对齐 JVM `JobListTool`/`JobControlTools`/`GoalTools`）：
//! - `job` 组：`job_list`、`job_output`、`job_cancel`（聚合 Shell 进程 + 视频任务 + ComfyUI 任务）
//! - `goal` 组：`goal_set`、`goal_complete` + `GoalStore`（与 `SessionActor` 自动续跑与 `LiveState.goal` 联动）

use crate::creation_profiles::CreationProfileStore;
use crate::runner::now_epoch_ms;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ServerEvent, ToolAccess};
use mio_tools::{
    ProcessManager, ProcessStatus, ProcessStopOutcome, Tool, ToolCallContext, ToolRegistry,
    ToolResult,
};
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::broadcast;

const DEFAULT_OUTPUT_LIMIT: usize = 8_000;
const MAX_OUTPUT_LIMIT: usize = 20_000;
const MAX_WAIT_SECONDS: u64 = 60;

// ── GoalStore（1:1 对齐 JVM Goal.kt JSON）────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SessionGoal {
    pub text: String,
    pub status: String,
    pub turn_count: i32,
    pub max_turns: i32,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub completed_at: Option<i64>,
}

impl SessionGoal {
    pub fn should_continue(&self) -> bool {
        self.status == "ACTIVE" && (self.max_turns <= 0 || self.turn_count < self.max_turns)
    }

    pub fn to_json(&self) -> Value {
        serde_json::to_value(self).unwrap_or(Value::Null)
    }
}

#[derive(Clone)]
pub struct GoalStore {
    by_session: Arc<Mutex<HashMap<String, SessionGoal>>>,
    active_live: Arc<Mutex<HashMap<String, mio_model::LiveViewDto>>>,
    events_tx: broadcast::Sender<ServerEvent>,
}

impl GoalStore {
    pub fn new(events_tx: broadcast::Sender<ServerEvent>) -> Self {
        Self {
            by_session: Arc::new(Mutex::new(HashMap::new())),
            active_live: Arc::new(Mutex::new(HashMap::new())),
            events_tx,
        }
    }

    pub fn update_live_view(&self, session_id: &str, view: Option<mio_model::LiveViewDto>) {
        if let Ok(mut map) = self.active_live.lock() {
            match view {
                Some(v) => {
                    map.insert(session_id.to_string(), v);
                }
                None => {
                    map.remove(session_id);
                }
            }
        }
    }

    pub fn report_activity(&self, label: &str) {
        let trimmed = label.trim();
        let updates: Vec<(String, mio_model::LiveViewDto)> = {
            let Ok(mut map) = self.active_live.lock() else {
                return;
            };
            map.iter_mut()
                .map(|(sid, view)| {
                    view.activity = if trimmed.is_empty() {
                        None
                    } else {
                        Some(mio_model::ActivityDto {
                            hook_id: "plugin.turn".to_string(),
                            stage: view.phase.clone(),
                            label: trimmed.to_string(),
                        })
                    };
                    (sid.clone(), view.clone())
                })
                .collect()
        };
        for (sid, live_view) in updates {
            let _ = self.events_tx.send(ServerEvent::LiveState {
                session_id: sid.clone(),
                running: true,
                live: Some(live_view),
                goal: self.get(&sid).map(|g| g.to_json()),
            });
        }
    }

    pub fn get(&self, session_id: &str) -> Option<SessionGoal> {
        self.by_session
            .lock()
            .expect("goal store lock poisoned")
            .get(session_id)
            .cloned()
    }

    pub fn set_active(&self, session_id: &str, text: String, max_turns: i32) -> SessionGoal {
        let goal = SessionGoal {
            text,
            status: "ACTIVE".to_string(),
            turn_count: 0,
            // 0 表示无硬上限（由 goal_complete / 死循环熔断 / 用户停止结束），正数按指定轮次上限运行
            max_turns: max_turns.max(0),
            completed_at: None,
        };
        {
            let mut g = self.by_session.lock().expect("goal store lock poisoned");
            g.insert(session_id.to_string(), goal.clone());
        }
        self.broadcast(session_id, Some(&goal));
        goal
    }

    pub fn complete(&self, session_id: &str) -> Option<SessionGoal> {
        let updated = {
            let mut g = self.by_session.lock().expect("goal store lock poisoned");
            let cur = g.get_mut(session_id)?;
            cur.status = "COMPLETED".to_string();
            cur.completed_at = Some(now_epoch_ms());
            cur.clone()
        };
        self.broadcast(session_id, Some(&updated));
        Some(updated)
    }

    pub fn stop(&self, session_id: &str) {
        let updated = {
            let mut g = self.by_session.lock().expect("goal store lock poisoned");
            let Some(cur) = g.get_mut(session_id) else {
                return;
            };
            if cur.status != "ACTIVE" {
                return;
            }
            cur.status = "STOPPED".to_string();
            cur.completed_at = Some(now_epoch_ms());
            cur.clone()
        };
        self.broadcast(session_id, Some(&updated));
    }

    /// 回合完成时检查目标预算：若活跃且未耗尽则递增轮次并返回续跑提示，否则标记 `EXHAUSTED` 返回 `None`。
    pub fn advance_for_next_turn(&self, session_id: &str) -> Option<SessionGoal> {
        let (next_opt, broadcast_goal) = {
            let mut g = self.by_session.lock().expect("goal store lock poisoned");
            let cur = g.get_mut(session_id)?;
            if cur.status != "ACTIVE" {
                return None;
            }
            cur.turn_count += 1;
            if cur.max_turns > 0 && cur.turn_count >= cur.max_turns {
                cur.status = "EXHAUSTED".to_string();
                cur.completed_at = Some(now_epoch_ms());
                (None, cur.clone())
            } else {
                (Some(cur.clone()), cur.clone())
            }
        };
        self.broadcast(session_id, Some(&broadcast_goal));
        next_opt
    }

    pub fn clear_session(&self, session_id: &str) {
        if let Ok(mut g) = self.by_session.lock() {
            g.remove(session_id);
        }
        if let Ok(mut live) = self.active_live.lock() {
            live.remove(session_id);
        }
    }

    fn broadcast(&self, session_id: &str, goal: Option<&SessionGoal>) {
        let live = self
            .active_live
            .lock()
            .ok()
            .and_then(|m| m.get(session_id).cloned());
        let running = live.is_some() || goal.is_some_and(SessionGoal::should_continue);
        let _ = self.events_tx.send(ServerEvent::LiveState {
            session_id: session_id.to_string(),
            running,
            live,
            goal: goal.map(SessionGoal::to_json),
        });
    }
}

pub fn register_job_and_goal_tools(
    registry: &mut ToolRegistry,
    processes: Arc<ProcessManager>,
    creation_profiles: CreationProfileStore,
    goals: GoalStore,
) {
    registry.register(Arc::new(JobListTool {
        processes: processes.clone(),
        profiles: creation_profiles.clone(),
    }));
    registry.register(Arc::new(JobOutputTool {
        processes: processes.clone(),
        profiles: creation_profiles.clone(),
    }));
    registry.register(Arc::new(JobCancelTool {
        processes,
        profiles: creation_profiles,
    }));
    registry.register(Arc::new(GoalSetTool {
        goals: goals.clone(),
    }));
    registry.register(Arc::new(GoalCompleteTool { goals }));
}

// ── job 组（3 件）─────────────────────────────────────────────────────────────

struct UnifiedJobRow {
    id: String,
    kind: &'static str,
    state: String,
    title: String,
    detail: String,
}

/// 统一媒体作业会话可见性判据（对齐 JVM `BackgroundJobSnapshot.visibleTo`）：
/// 无归属（全局/旧数据）或空调用会话放行；否则仅对同会话（`session:{sid}` 或裸 `{sid}`）可见。
pub(crate) fn is_media_owner_visible(owner: &str, caller_session_id: &str) -> bool {
    let owner = owner.trim();
    let sid = caller_session_id.trim();
    if sid.is_empty() || owner.is_empty() {
        return true;
    }
    owner == sid || owner.strip_prefix("session:") == Some(sid)
}

/// 统一视频任务阶段到标准后台作业小写状态（`running` / `finished` / `cancelled` / `failed`）。
pub(crate) fn video_phase_state(phase: &str) -> &'static str {
    let trimmed = phase.trim();
    match trimmed {
        "排队中" | "生成中" | "处理中" => return "running",
        "完成" | "已完成" => return "finished",
        "已暂停" | "已停止" | "已取消" => return "cancelled",
        "失败" => return "failed",
        _ => {}
    }
    match trimmed.to_ascii_uppercase().as_str() {
        "QUEUED" | "RUNNING" => "running",
        "COMPLETED" | "DONE" | "SUCCEEDED" => "finished",
        "PAUSED" | "CANCELLED" | "CANCELED" | "STOPPED" => "cancelled",
        _ => "failed",
    }
}

/// 统一 ComfyUI 任务状态到标准后台作业小写状态（`running` / `finished` / `cancelled` / `failed`）。
pub(crate) fn comfy_job_state(state: &str) -> &'static str {
    let trimmed = state.trim();
    match trimmed {
        "生成中" | "待提交" | "排队中" => return "running",
        "完成" | "已完成" | "已保存" => return "finished",
        "已暂停" | "已停止" | "已取消" => return "cancelled",
        "失败" => return "failed",
        _ => {}
    }
    match trimmed.to_ascii_uppercase().as_str() {
        "RUNNING" | "QUEUED" | "PENDING" => "running",
        "COMPLETED" | "DONE" | "SUCCEEDED" => "finished",
        "PAUSED" | "CANCELLED" | "CANCELED" | "STOPPED" => "cancelled",
        _ => "failed",
    }
}

fn collect_session_jobs(
    session_id: &str,
    processes: &ProcessManager,
    profiles: &CreationProfileStore,
) -> Vec<UnifiedJobRow> {
    let mut rows = Vec::new();
    for (id, cmd, st) in processes.list_for_session(session_id) {
        let detail = match st {
            ProcessStatus::Running => String::new(),
            ProcessStatus::Exited(c) => format!("exit={c}"),
            ProcessStatus::Killed => "killed".to_string(),
        };
        rows.push(UnifiedJobRow {
            id,
            kind: "命令",
            state: st.state_label().to_string(),
            title: cmd.chars().take(60).collect(),
            detail,
        });
    }
    for v in profiles.list_video_tasks() {
        if !is_media_owner_visible(&v.owner, session_id) {
            continue;
        }
        rows.push(UnifiedJobRow {
            id: v.id,
            kind: "媒体",
            state: video_phase_state(&v.phase).to_string(),
            title: v.prompt.chars().take(60).collect(),
            detail: v.detail,
        });
    }
    for c in profiles.list_comfy_jobs() {
        if !is_media_owner_visible(&c.owner, session_id) {
            continue;
        }
        rows.push(UnifiedJobRow {
            id: c.id,
            kind: "媒体",
            state: comfy_job_state(&c.state).to_string(),
            title: format!("ComfyUI {}", c.detail),
            detail: c.state,
        });
    }
    rows
}

struct JobListTool {
    processes: Arc<ProcessManager>,
    profiles: CreationProfileStore,
}

#[async_trait]
impl Tool for JobListTool {
    fn name(&self) -> &str {
        "job_list"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "跨类型后台总管：列出当前会话最近 20 个后台作业（聚合 Shell / 生视频 / ComfyUI）的 ID、状态及摘要。".into(),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }

    async fn invoke(&self, _args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let rows = collect_session_jobs(&ctx.session_id, &self.processes, &self.profiles);
        if rows.is_empty() {
            return ToolResult::ok("当前没有后台作业。");
        }
        let running = rows.iter().filter(|r| r.state == "running").count();
        let lines: Vec<String> = rows
            .iter()
            .take(20)
            .map(|r| {
                let tail = if r.detail.is_empty() {
                    String::new()
                } else {
                    format!("（{}）", r.detail)
                };
                format!("· {} [{}] ({}) {}{}", r.id, r.state, r.kind, r.title, tail)
            })
            .collect();
        ToolResult::ok(format!(
            "后台作业 {} 个（运行中 {running}）：\n{}",
            rows.len(),
            lines.join("\n")
        ))
    }
}

struct JobOutputTool {
    processes: Arc<ProcessManager>,
    profiles: CreationProfileStore,
}

#[async_trait]
impl Tool for JobOutputTool {
    fn name(&self) -> &str {
        "job_output"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按 job_id 分片读取当前会话后台作业的输出正文或状态回执，支持 offset+limit、tail_chars 与 wait_seconds。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "job_id": { "type": "string", "description": "后台作业 ID" },
                    "offset": { "type": "integer", "description": "字符起始偏移，默认 0" },
                    "limit": { "type": "integer", "description": "最多读取字符数，默认 8000，上限 20000" },
                    "tail_chars": { "type": "integer", "description": "直接读取末尾 N 字符" },
                    "wait_seconds": { "type": "integer", "description": "若运行中最多等待 N 秒（0..60）" }
                },
                "required": ["job_id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.cancel.is_cancelled() {
            return ToolResult::err("已取消等待后台作业输出。");
        }
        let Some(id) = args
            .get("job_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("缺少参数 job_id。");
        };
        let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
        let limit = mio_tools::opt_positive_usize(args, "limit")
            .unwrap_or(DEFAULT_OUTPUT_LIMIT)
            .clamp(1, MAX_OUTPUT_LIMIT);
        let tail = mio_tools::opt_positive_usize(args, "tail_chars")
            .map(|v| v.clamp(1, MAX_OUTPUT_LIMIT));
        let wait_secs = args
            .get("wait_seconds")
            .and_then(Value::as_u64)
            .unwrap_or(0)
            .min(MAX_WAIT_SECONDS);

        // 1. Shell 进程作业
        if self
            .processes
            .read_log(&ctx.session_id, id, 0, Some(1), 1)
            .is_ok()
        {
            if wait_secs > 0 {
                let deadline = tokio::time::Instant::now() + Duration::from_secs(wait_secs);
                while tokio::time::Instant::now() < deadline {
                    if ctx.cancel.is_cancelled() {
                        return ToolResult::err("已取消等待后台作业输出。");
                    }
                    if let Ok((st, _, _)) = self.processes.read_log(&ctx.session_id, id, 0, Some(1), 1) {
                        if st != ProcessStatus::Running {
                            break;
                        }
                    }
                    let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
                    let step = remain.min(Duration::from_millis(150));
                    if step.is_zero() {
                        break;
                    }
                    tokio::select! {
                        biased;
                        _ = ctx.cancel.cancelled() => {
                            return ToolResult::err("已取消等待后台作业输出。");
                        }
                        _ = tokio::time::sleep(step) => {}
                    }
                }
            }
            if let Ok((st, chunk, next_off)) =
                self.processes.read_log(&ctx.session_id, id, offset, tail, limit)
            {
                if chunk.is_empty() {
                    return ToolResult::ok(format!("作业 {id}（{st:?}）暂无正文输出。"));
                }
                return ToolResult::ok(format!("{chunk}\n\n（status={st:?} | next_offset={next_off}）"));
            }
        }

        // 2. 视频/ComfyUI 媒体作业（与 job_list / job_cancel 共享同一会话可见性与状态映射）
        if let Some(v) = self
            .profiles
            .get_video_task(id)
            .filter(|t| is_media_owner_visible(&t.owner, &ctx.session_id))
        {
            return ToolResult::ok(format!(
                "视频作业 {id}\n状态：{}（{}）\n配置：{}\n提示词：{}\n详情：{}",
                video_phase_state(&v.phase),
                v.phase,
                v.profile_name,
                v.prompt,
                v.detail
            ));
        }
        if let Some(c) = self
            .profiles
            .get_comfy_job(id, "")
            .filter(|j| is_media_owner_visible(&j.owner, &ctx.session_id))
        {
            return ToolResult::ok(format!(
                "ComfyUI 作业 {id}\n状态：{}（{}）\n详情：{}",
                comfy_job_state(&c.state),
                c.state,
                c.detail
            ));
        }
        ToolResult::err(format!("未找到属于当前会话的后台作业 {id}。"))
    }
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct JobCancelArgs {
    #[serde(default)]
    job_id: Option<String>,
}

struct JobCancelTool {
    processes: Arc<ProcessManager>,
    profiles: CreationProfileStore,
}

#[async_trait]
impl Tool for JobCancelTool {
    fn name(&self) -> &str {
        "job_cancel"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "取消当前会话的后台作业（Shell 终止进程；视频停止本地跟踪；ComfyUI 不支持远端取消）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "job_id": { "type": "string", "description": "后台作业 ID" }
                },
                "required": ["job_id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let parsed: JobCancelArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "job_cancel 参数格式错误：{e}（支持参数：job_id）"
                ));
            }
        };
        let Some(id) = parsed
            .job_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("缺少参数 job_id。");
        };
        match self.processes.stop(&ctx.session_id, id) {
            ProcessStopOutcome::Signalled => {
                return ToolResult::ok(format!("已请求取消后台进程作业 {id}。"));
            }
            ProcessStopOutcome::AlreadyStopping => {
                return ToolResult::ok(format!("作业 {id} 正在终止中，无需重复取消。"));
            }
            ProcessStopOutcome::AlreadyTerminal(status) => {
                return ToolResult::ok(format!(
                    "作业 {id} 已处于 {}，无需取消。",
                    status.state_label()
                ));
            }
            ProcessStopOutcome::NotFound => {}
        }
        if let Some(v) = self
            .profiles
            .get_video_task(id)
            .filter(|t| is_media_owner_visible(&t.owner, &ctx.session_id))
        {
            let state = video_phase_state(&v.phase);
            if state != "running" {
                return ToolResult::ok(format!("作业 {id} 已处于 {state}，无需取消。"));
            }
            if self.profiles.stop_video_task(id) {
                return ToolResult::ok(format!(
                    "已停止跟踪视频作业 {id}，远端生成不会因此取消。"
                ));
            }
            let latest = self
                .profiles
                .get_video_task(id)
                .map(|t| video_phase_state(&t.phase))
                .unwrap_or("cancelled");
            return ToolResult::ok(format!("作业 {id} 已处于 {latest}，无需取消。"));
        }
        if let Some(c) = self
            .profiles
            .get_comfy_job(id, "")
            .filter(|j| is_media_owner_visible(&j.owner, &ctx.session_id))
        {
            let state = comfy_job_state(&c.state);
            if state != "running" {
                return ToolResult::ok(format!("作业 {id} 已处于 {state}，无需取消。"));
            }
            return ToolResult::err(format!("作业 {id} 当前不支持取消，未发送取消请求。"));
        }
        ToolResult::err(format!("未找到后台作业 {id}。"))
    }
}

// ── goal 组（2 件）────────────────────────────────────────────────────────────

struct GoalSetTool {
    goals: GoalStore,
}

#[async_trait]
impl Tool for GoalSetTool {
    fn name(&self) -> &str {
        "goal_set"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "设置或替换当前会话的自动续跑目标；每轮结束后自动继续，直到调用 goal_complete、轮次用尽或用户停止。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "text": { "type": "string", "description": "目标描述（一句话；下一轮会作为输入回给你）" },
                    "max_turns": { "type": "integer", "description": "可选最大自动续跑轮次（正整数；省略或传 0 表示无硬上限，直至调用 goal_complete 或用户停止）" }
                },
                "required": ["text"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("❌ goal_set 缺少会话上下文。");
        }
        let Some(text) = args
            .get("text")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ goal_set 缺少 text 参数。");
        };
        let max_turns = args
            .get("max_turns")
            .and_then(Value::as_i64)
            .map(|n| n.clamp(0, i32::MAX as i64) as i32)
            .unwrap_or(0);
        let goal = self
            .goals
            .set_active(&ctx.session_id, text.to_string(), max_turns);
        let limit_desc = if goal.max_turns > 0 {
            format!("最多自动续跑 {} 轮", goal.max_turns)
        } else {
            "无轮次硬上限，直至完成或人工停止".to_string()
        };
        ToolResult::ok(format!(
            "✅ 目标已设定（{limit_desc}）：{}\n目标保持活跃时，本轮结束后自动续跑。完成后调用 goal_complete。",
            goal.text
        ))
    }
}

struct GoalCompleteTool {
    goals: GoalStore,
}

#[async_trait]
impl Tool for GoalCompleteTool {
    fn name(&self) -> &str {
        "goal_complete"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "将当前会话目标标记为完成，停止该目标的自动续跑。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "summary": { "type": "string", "description": "可选：目标完成总结说明" }
                }
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("❌ goal_complete 缺少会话上下文。");
        }
        let summary = args
            .get("summary")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty());
        match self.goals.complete(&ctx.session_id) {
            Some(goal) => match summary {
                Some(s) => ToolResult::ok(format!("✅ 目标已完成：{}（{s}）", goal.text)),
                None => ToolResult::ok(format!("✅ 目标已完成：{}", goal.text)),
            },
            None => ToolResult::ok("当前没有活跃目标，无需 complete。"),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn goal_store_clear_session_evicts_both_goal_and_active_live() {
        let (tx, mut rx) = broadcast::channel(8);
        let store = GoalStore::new(tx);
        store.set_active("s-del", "long task".into(), 3);
        store.update_live_view(
            "s-del",
            Some(mio_model::LiveViewDto {
                run_id: Some("r1".into()),
                reply_id: None,
                phase: "STREAMING".into(),
                flow_node: None,
                output: None,
                awaiting_confirmation: false,
                retry: None,
                activity: None,
            }),
        );
        // Drain set_active broadcast
        let _ = rx.try_recv();

        store.clear_session("s-del");
        assert!(store.get("s-del").is_none());
        store.report_activity("plugin ping");
        assert!(
            rx.try_recv().is_err(),
            "deleted session must not receive live activity broadcasts"
        );
    }
}
