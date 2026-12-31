//! 统一后台作业与长期自主目标公共工具组：
//! - `job` 组（4 件）：`job_list`、`job_output`（含 ComfyUI 主动轮询与结构化 `mediaRefs`）、`job_input`（向后台进程写 stdin / EOF）、`job_cancel`
//! - `goal` 组（2 件）：`goal_set`、`goal_complete` + `GoalStore`（位于 `goal_tools.rs`）

pub use crate::goal_tools::{GoalStore, SessionGoal};

use crate::creation::CreationService;
use crate::creation_profiles::CreationProfileStore;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ToolAccess, ToolExecutionMode};
use mio_tools::{
    ProcessManager, ProcessStatus, ProcessStopOutcome, Tool, ToolCallContext, ToolRegistry,
    ToolResult,
};
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::collections::HashSet;
use std::sync::Arc;
use std::time::Duration;

const DEFAULT_OUTPUT_LIMIT: usize = 8_000;
const MAX_OUTPUT_LIMIT: usize = 20_000;
const MAX_WAIT_SECONDS: u64 = 60;

pub fn register_job_and_goal_tools(
    registry: &mut ToolRegistry,
    processes: Arc<ProcessManager>,
    creation: CreationService,
    creation_profiles: CreationProfileStore,
    goals: GoalStore,
) {
    registry.register(Arc::new(JobListTool {
        processes: processes.clone(),
        creation: creation.clone(),
        profiles: creation_profiles.clone(),
    }));
    registry.register(Arc::new(JobOutputTool {
        processes: processes.clone(),
        creation: creation.clone(),
        profiles: creation_profiles.clone(),
    }));
    registry.register(Arc::new(JobInputTool {
        processes: processes.clone(),
    }));
    registry.register(Arc::new(JobCancelTool {
        processes,
        creation,
        profiles: creation_profiles,
    }));
    crate::goal_tools::register_goal_tools(registry, goals);
}

// ── job 组（4 件）─────────────────────────────────────────────────────────────

struct UnifiedJobRow {
    id: String,
    kind: &'static str,
    state: String,
    title: String,
    detail: String,
}

/// 统一媒体作业会话可见性判据：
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
    creation: &CreationService,
    profiles: &CreationProfileStore,
) -> Vec<UnifiedJobRow> {
    let mut rows = Vec::new();
    let mut seen = HashSet::new();
    for (id, cmd, st) in processes.list_for_session(session_id) {
        let detail = match st {
            ProcessStatus::Running => String::new(),
            ProcessStatus::Exited(c) => format!("exit={c}"),
            ProcessStatus::Killed => "killed".to_string(),
        };
        seen.insert(id.clone());
        rows.push(UnifiedJobRow {
            id,
            kind: "命令",
            state: st.state_label().to_string(),
            title: cmd.chars().take(60).collect(),
            detail,
        });
    }
    for v in profiles.list_video_tasks() {
        if !is_media_owner_visible(&v.owner, session_id) || !seen.insert(v.id.clone()) {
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
    for t in creation.list_tasks() {
        if t.kind != "comfy" {
            continue;
        }
        let owner = t.session_id.as_deref().unwrap_or("");
        if !is_media_owner_visible(owner, session_id) || !seen.insert(t.task_id.clone()) {
            continue;
        }
        rows.push(UnifiedJobRow {
            id: t.task_id,
            kind: "媒体",
            state: comfy_job_state(&t.status).to_string(),
            title: format!("ComfyUI {}", t.prompt.chars().take(50).collect::<String>()),
            detail: t.error.unwrap_or(t.status),
        });
    }
    for c in profiles.list_comfy_jobs() {
        if !is_media_owner_visible(&c.owner, session_id) || !seen.insert(c.id.clone()) {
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
    creation: CreationService,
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
        let rows = collect_session_jobs(&ctx.session_id, &self.processes, &self.creation, &self.profiles);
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
    creation: CreationService,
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
            description: "按 job_id 查看当前会话后台作业的增量日志、ComfyUI 主动轮询结果与结构化媒体产出（mediaRefs）或视频任务进度（常规后台任务完成后会自动推送回执，请勿循环空转）。".into(),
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

        // 2. CreationService 任务（ComfyUI 主动轮询 poll_comfy_task + 结构化 mediaRefs 输出）
        if let Some(existing) = self.creation.get_task(id) {
            let owner = existing.session_id.as_deref().unwrap_or("");
            if !is_media_owner_visible(owner, &ctx.session_id) {
                return ToolResult::err("无权访问其他会话的后台作业。");
            }
            let mut latest = existing;
            if latest.kind == "comfy" {
                let deadline = tokio::time::Instant::now() + Duration::from_secs(wait_secs);
                loop {
                    if ctx.cancel.is_cancelled() {
                        return ToolResult::err("已取消等待后台作业输出。");
                    }
                    let polled = tokio::select! {
                        biased;
                        _ = ctx.cancel.cancelled() => {
                            return ToolResult::err("已取消等待后台作业输出。");
                        }
                        res = self.creation.poll_comfy_task(id) => res,
                    };
                    match polled {
                        Ok(updated) => {
                            latest = updated;
                            if comfy_job_state(&latest.status) != "running"
                                || wait_secs == 0
                                || tokio::time::Instant::now() >= deadline
                            {
                                break;
                            }
                        }
                        Err(e) => return ToolResult::err(format!("轮询 ComfyUI 作业失败：{e}")),
                    }
                    let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
                    let step = remain.min(Duration::from_millis(400));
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
            return ToolResult::ok(
                serde_json::to_string_pretty(&latest).unwrap_or(latest.task_id),
            );
        }

        // 3. 视频/ComfyUI 媒体作业（CreationProfileStore，支持会话可见性与等待）
        if let Some(mut v) = self
            .profiles
            .get_video_task(id)
            .filter(|t| is_media_owner_visible(&t.owner, &ctx.session_id))
        {
            if wait_secs > 0 && video_phase_state(&v.phase) == "running" {
                let deadline = tokio::time::Instant::now() + Duration::from_secs(wait_secs);
                while tokio::time::Instant::now() < deadline {
                    if ctx.cancel.is_cancelled() {
                        return ToolResult::err("已取消等待后台作业输出。");
                    }
                    let remain = deadline.saturating_duration_since(tokio::time::Instant::now());
                    let step = remain.min(Duration::from_millis(300));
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
                    if let Some(next) = self.profiles.get_video_task(id) {
                        v = next;
                        if video_phase_state(&v.phase) != "running" {
                            break;
                        }
                    } else {
                        break;
                    }
                }
            }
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
            let media_refs: Vec<String> = c.image.into_iter().collect();
            let payload = json!({
                "jobId": c.id,
                "kind": "comfy",
                "status": comfy_job_state(&c.state),
                "rawState": c.state,
                "detail": c.detail,
                "mediaRefs": media_refs,
            });
            return ToolResult::ok(serde_json::to_string_pretty(&payload).unwrap_or_default());
        }
        ToolResult::err(format!("未找到属于当前会话的后台作业 {id}。"))
    }
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct JobInputArgs {
    #[serde(default)]
    job_id: Option<String>,
    #[serde(default)]
    input: Option<String>,
    #[serde(default)]
    eof: Option<bool>,
}

struct JobInputTool {
    processes: Arc<ProcessManager>,
}

#[async_trait]
impl Tool for JobInputTool {
    fn name(&self) -> &str {
        "job_input"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn execution_mode(&self) -> ToolExecutionMode {
        ToolExecutionMode::Exclusive
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "向运行中的后台 Shell 作业标准输入（stdin）写入文本行，或发送 EOF 关闭标准输入（支持同时写入 input 并设置 eof=true）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "job_id": { "type": "string", "description": "后台 Shell 作业 ID" },
                    "input": { "type": "string", "description": "要写入进程标准输入的文本内容（自动追加换行）" },
                    "eof": { "type": "boolean", "description": "true = 写完 input（如有）后关闭进程标准输入（EOF）" }
                },
                "required": ["job_id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let parsed: JobInputArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "job_input 参数格式错误：{e}（支持参数：job_id, input, eof）"
                ));
            }
        };
        let Some(job_id) = parsed
            .job_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("缺少参数 job_id。");
        };
        let close_stdin = parsed.eof.unwrap_or(false);
        if parsed.input.is_none() && !close_stdin {
            return ToolResult::err("请提供 input 文本或设置 eof=true。");
        }
        let bytes = parsed
            .input
            .map(|raw| format!("{raw}\n").into_bytes())
            .unwrap_or_default();
        match self
            .processes
            .send_input(&ctx.session_id, job_id, bytes, close_stdin)
            .await
        {
            Ok(()) => {
                if close_stdin {
                    ToolResult::ok(format!("已向作业 {job_id} 发送输入并关闭标准输入（EOF）。"))
                } else {
                    ToolResult::ok(format!("已向作业 {job_id} 发送标准输入。"))
                }
            }
            Err(e) => ToolResult::err(e),
        }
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
    creation: CreationService,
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
        if let Some(t) = self
            .creation
            .get_task(id)
            .filter(|t| is_media_owner_visible(t.session_id.as_deref().unwrap_or(""), &ctx.session_id))
        {
            let state = comfy_job_state(&t.status);
            if state != "running" {
                return ToolResult::ok(format!("作业 {id} 已处于 {state}，无需取消。"));
            }
            return ToolResult::err(format!("作业 {id} 当前不支持取消，未发送取消请求。"));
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
