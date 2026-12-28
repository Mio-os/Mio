//! 子代理与会话检索公共工具组（1:1 对齐 JVM `AgentRunTool`、`AgentControlTools`、`SessionSearchTool`）：
//! - `agent` 组：`agent_run`、`agent_list`、`agent_send`、`agent_interrupt`
//! - `session` 组：`session_search`

use crate::subagent::SubagentManager;
use crate::AgentKernel;
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{
    message_source, ChatMessagePart, ChatRole, NewChatDto, SessionType, SubagentDispatchDto,
    SubagentStatus, ToolAccess,
};
use mio_session::SessionTraceStore;
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::sync::Arc;

/// 打破 `AgentKernel -> Arc<ToolRegistry> -> Tool -> AgentKernel` 强引用环的零泄漏延迟解析器。
pub type KernelUpgrader = Arc<dyn Fn() -> Option<AgentKernel> + Send + Sync>;

pub fn register_agent_and_session_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    subagents: SubagentManager,
    trace: SessionTraceStore,
    upgrade_kernel: KernelUpgrader,
) {
    registry.register(Arc::new(AgentRunTool {
        upgrade_kernel: upgrade_kernel.clone(),
    }));
    registry.register(Arc::new(AgentListTool {
        db: db.clone(),
        subagents: subagents.clone(),
    }));
    registry.register(Arc::new(AgentSendTool {
        db: db.clone(),
        subagents: subagents.clone(),
        upgrade_kernel: upgrade_kernel.clone(),
    }));
    registry.register(Arc::new(AgentInterruptTool {
        db: db.clone(),
        subagents,
        upgrade_kernel,
    }));
    registry.register(Arc::new(SessionSearchTool { db, trace }));
}

// ── agent 组（4 件）───────────────────────────────────────────────────────────

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct AgentRunArgs {
    #[serde(default)]
    task: Option<String>,
    #[serde(default)]
    title: Option<String>,
    #[serde(default)]
    model_id: Option<String>,
    #[serde(default)]
    require_result: Option<bool>,
    #[serde(default)]
    permission_mode: Option<String>,
    #[serde(default)]
    isolation: Option<String>,
    #[serde(default)]
    max_steps: Option<Value>,
}

struct AgentRunTool {
    upgrade_kernel: KernelUpgrader,
}

#[async_trait]
impl Tool for AgentRunTool {
    fn name(&self) -> &str {
        "agent_run"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "后台派遣子代理完成任务，立即返回子代理 ID；当最终答复需要读取这份结果时设置 require_result=true。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "task": { "type": "string", "description": "任务目标与预期产出" },
                    "title": { "type": "string", "description": "简短任务标题；省略时取任务前 24 字" },
                    "model_id": { "type": "string", "description": "子代理模型 ID；默认继承当前会话模型" },
                    "require_result": { "type": "boolean", "description": "本轮最终答复需要读取结算结果时设为 true，默认 false" },
                    "permission_mode": {
                        "type": "string",
                        "enum": ["plan", "guarded", "full"],
                        "description": "可选权限收窄档位（只收不放，不得宽于父会话当前权限；默认直接继承父会话权限）"
                    },
                    "isolation": {
                        "type": "string",
                        "enum": ["inherit", "worktree"],
                        "description": "工作区隔离模式：inherit（默认共用工作区）或 worktree（创建独立 Git Worktree 与临时分支并行隔离，互不踩脚）"
                    },
                    "max_steps": {
                        "type": "integer",
                        "description": "可选步数上限（正整数；省略表示无硬上限，达限时自动禁用工具做文字软着陆总结）"
                    }
                },
                "required": ["task"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("❌ 子代理缺少会话上下文。");
        }
        let parsed: AgentRunArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "❌ agent_run 参数格式错误：{e}（支持参数：task, title, model_id, require_result, permission_mode, isolation, max_steps）"
                ))
            }
        };
        let task = parsed.task.as_deref().unwrap_or("").trim();
        if task.is_empty() {
            return ToolResult::err("❌ 子代理任务为空（task 必填）。");
        }
        let non_empty = |opt: Option<String>| {
            opt.map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
        };
        let title = non_empty(parsed.title).unwrap_or_else(|| task.chars().take(24).collect());
        let model_id = non_empty(parsed.model_id);
        let require_result = parsed.require_result.unwrap_or(false);
        let validated_perm = match parse_permission_mode_strict(parsed.permission_mode.as_deref()) {
            Ok(v) => v,
            Err(e) => return ToolResult::err(format!("❌ {e}")),
        };
        let validated_iso = match parse_isolation_strict(parsed.isolation.as_deref()) {
            Ok(v) => v,
            Err(e) => return ToolResult::err(format!("❌ {e}")),
        };
        let permission_mode = validated_perm.map(|p| match p {
            mio_model::SessionPermission::Plan => "plan".to_string(),
            mio_model::SessionPermission::Guarded => "guarded".to_string(),
            mio_model::SessionPermission::Full => "full".to_string(),
        });
        let isolation = validated_iso.map(ToString::to_string);
        let max_steps = match parsed.max_steps {
            None | Some(Value::Null) => None,
            Some(v) => match v.as_u64() {
                Some(n) if n >= 1 => Some(n.min(u32::MAX as u64) as u32),
                _ => return ToolResult::err("❌ max_steps 须为大于等于 1 的正整数。"),
            },
        };

        let Some(kernel) = (self.upgrade_kernel)() else {
            return ToolResult::err("❌ 运行内核已停止，无法派遣子代理。");
        };
        match kernel
            .dispatch_subagent_async(SubagentDispatchDto {
                parent_session_id: ctx.session_id.clone(),
                title: title.clone(),
                prompt: task.to_string(),
                model_id,
                require_result,
                permission_mode,
                isolation,
                max_steps,
            })
            .await
        {
            Ok(snap) => {
                if require_result {
                    ToolResult::ok(format!(
                        "✅ 已异步派遣子代理「{}」（agent_id={}，child_session_id={}），本轮将并发等待其回执到达后汇总。",
                        snap.title, snap.agent_id, snap.child_session_id
                    ))
                    .with_required_receipt(format!("subagent:{}", snap.agent_id))
                } else {
                    ToolResult::ok(format!(
                        "✅ 已在后台派遣子代理「{}」（agent_id={}，child_session_id={}），可用 agent_list / agent_send / agent_interrupt 管理。",
                        snap.title, snap.agent_id, snap.child_session_id
                    ))
                }
            }
            Err(err) => ToolResult::err(format!("❌ 派遣子代理失败：{err}")),
        }
    }
}

struct AgentListTool {
    db: MioDb,
    subagents: SubagentManager,
}

#[async_trait]
impl Tool for AgentListTool {
    fn name(&self) -> &str {
        "agent_list"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "列出当前会话最近 20 个子代理的 ID、名称与运行状态。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {}
            }),
        }
    }

    async fn invoke(&self, _args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("❌ 缺少会话上下文。");
        }
        let snaps: Vec<_> = self
            .subagents
            .list()
            .into_iter()
            .filter(|s| s.parent_session_id == ctx.session_id)
            .collect();
        if !snaps.is_empty() {
            let total = snaps.len();
            let lines: Vec<String> = snaps
                .into_iter()
                .take(20)
                .map(|s| {
                    let st = match s.status {
                        SubagentStatus::Running => "运行中",
                        SubagentStatus::Completed => "已完成",
                        SubagentStatus::Aborted => "已停止",
                        SubagentStatus::Failed => "失败",
                        SubagentStatus::Lost => "已丢失",
                    };
                    format!("· {}（child={}）「{}」{}", s.agent_id, s.child_session_id, s.title, st)
                })
                .collect();
            return ToolResult::ok(format!("当前会话的子代理（{total} 个）：\n{}", lines.join("\n")));
        }
        let parent = ctx.session_id.clone();
        let children = self
            .db
            .run_blocking(move |d| {
                Ok(d.list_sessions(None, Some(&parent))?
                    .into_iter()
                    .filter(|s| s.session_type == SessionType::Subagent)
                    .collect::<Vec<_>>())
            })
            .await
            .unwrap_or_default();
        if children.is_empty() {
            return ToolResult::ok("当前会话还没有子代理。");
        }
        let lines: Vec<String> = children
            .iter()
            .take(20)
            .map(|c| format!("· {}「{}」空闲", c.id, c.title))
            .collect();
        ToolResult::ok(format!(
            "当前会话的子代理（{} 个）：\n{}",
            children.len(),
            lines.join("\n")
        ))
    }
}

struct AgentSendTool {
    db: MioDb,
    subagents: SubagentManager,
    upgrade_kernel: KernelUpgrader,
}

#[async_trait]
impl Tool for AgentSendTool {
    fn name(&self) -> &str {
        "agent_send"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "向当前会话下的子代理发送后续指令。若子代理空闲则沿用上下文续跑；若运行中则注入插话纠偏指令。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "agent_id": { "type": "string", "description": "目标子代理 ID 或子会话 ID" },
                    "message": { "type": "string", "description": "要发给子代理的消息" },
                    "summary": { "type": "string", "description": "后续指令摘要，最多 60 字；可省略" }
                },
                "required": ["agent_id", "message"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("❌ 缺少会话上下文。");
        }
        let Some(agent_id) = args
            .get("agent_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 agent_id。");
        };
        let Some(message) = args
            .get("message")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 message。");
        };
        let Some((child_id, title)) =
            resolve_owned_subagent(&self.db, &self.subagents, &ctx.session_id, agent_id).await
        else {
            return ToolResult::err("❌ 子代理不存在（id 不对、已删除或不属于当前会话）。");
        };
        let Some(kernel) = (self.upgrade_kernel)() else {
            return ToolResult::err("❌ 生成服务不可用。");
        };
        let summary_opt = args
            .get("summary")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(60).collect::<String>());
        let content = match &summary_opt {
            Some(s) => format!("[摘要：{s}]\n{message}"),
            None => message.to_string(),
        };
        let parts = vec![ChatMessagePart::Text { content }];
        let label = summary_opt.as_deref().unwrap_or(title.as_str());
        if kernel
            .enqueue_steer(&child_id, parts.clone(), message_source::USER)
            .await
        {
            return ToolResult::ok(format!(
                "✅ 已向运行中的子代理「{title}」注入纠偏指令（{label}），将在下一步边界生效。"
            ));
        }
        match kernel
            .send_chat(Some(child_id), &NewChatDto::default(), parts, message_source::USER)
            .await
        {
            Ok(_) => ToolResult::ok(format!("✅ 已把消息发给子代理「{title}」（{label}）。")),
            Err(e) => ToolResult::err(format!("❌ 发送失败：{e}")),
        }
    }
}

struct AgentInterruptTool {
    db: MioDb,
    subagents: SubagentManager,
    upgrade_kernel: KernelUpgrader,
}

#[async_trait]
impl Tool for AgentInterruptTool {
    fn name(&self) -> &str {
        "agent_interrupt"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "停止当前会话下指定子代理的运行；已空闲时不作变更。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "agent_id": { "type": "string", "description": "目标子代理 ID 或子会话 ID" }
                },
                "required": ["agent_id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("❌ 缺少会话上下文。");
        }
        let Some(agent_id) = args
            .get("agent_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 agent_id。");
        };
        let Some((child_id, title)) =
            resolve_owned_subagent(&self.db, &self.subagents, &ctx.session_id, agent_id).await
        else {
            return ToolResult::err("❌ 子代理不存在（id 不对、已删除或不属于当前会话）。");
        };
        let _ = self.subagents.cancel_one(agent_id);
        if let Some(kernel) = (self.upgrade_kernel)() {
            let _ = kernel.stop_session(&child_id).await;
        }
        ToolResult::ok(format!("✅ 已请求停止子代理「{title}」。"))
    }
}

async fn resolve_owned_subagent(
    db: &MioDb,
    subagents: &SubagentManager,
    parent_sid: &str,
    agent_or_child_id: &str,
) -> Option<(String, String)> {
    if let Some(snap) = subagents.get(agent_or_child_id) {
        if snap.parent_session_id == parent_sid {
            return Some((snap.child_session_id, snap.title));
        }
    }
    let sid = agent_or_child_id.to_string();
    let parent = parent_sid.to_string();
    db.run_blocking(move |d| {
        Ok(d.get_session(&sid)?.and_then(|s| {
            (s.session_type == SessionType::Subagent
                && s.parent_session_id.as_deref() == Some(parent.as_str()))
            .then_some((s.id, s.title))
        }))
    })
    .await
    .ok()
    .flatten()
}

// ── session 组：`session_search` ─────────────────────────────────────────────

struct SessionSearchTool {
    db: MioDb,
    trace: SessionTraceStore,
}

#[async_trait]
impl Tool for SessionSearchTool {
    fn name(&self) -> &str {
        "session_search"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按关键词检索历史消息（默认跨全部会话，可指定 session_id）；in_events=true 时检索指定会话的执行事件日志。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "检索关键词" },
                    "session_id": { "type": "string", "description": "限定会话 ID；缺省 = 全部会话（in_events 时缺省用当前会话）" },
                    "limit": { "type": "integer", "description": "命中条数上限（1..30，缺省 10）" },
                    "in_events": { "type": "boolean", "description": "true = 检索事件日志；false = 检索消息正文" }
                },
                "required": ["query"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(query) = args
            .get("query")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少参数 query。");
        };
        let limit = mio_tools::opt_positive_usize(args, "limit")
            .unwrap_or(10)
            .clamp(1, 30);
        let session_arg = args
            .get("session_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        let in_events = args.get("in_events").and_then(Value::as_bool).unwrap_or(false);
        let q_lower = query.to_ascii_lowercase();

        if in_events {
            let sid = session_arg
                .or_else(|| (!ctx.session_id.trim().is_empty()).then_some(ctx.session_id.clone()));
            let Some(sid) = sid else {
                return ToolResult::err("❌ 事件检索需要会话上下文。");
            };
            let q_norm = q_lower.replace('_', "/");
            let events = self.trace.read_tail(&sid, 500);
            let mut matched: Vec<String> = events
                .into_iter()
                .filter(|ev| {
                    let ev_type = ev.event_type.to_ascii_lowercase();
                    let payload_str = ev.payload.to_string().to_ascii_lowercase();
                    ev_type.contains(&q_lower)
                        || ev_type.contains(&q_norm)
                        || ev_type.replace('/', "_").contains(&q_lower)
                        || payload_str.contains(&q_lower)
                })
                .map(|ev| {
                    let preview: String = ev.payload.to_string().chars().take(240).collect();
                    format!("· #{} [{}] {}", ev.seq, ev.event_type, preview)
                })
                .collect();
            if matched.len() > limit {
                matched = matched.split_off(matched.len() - limit);
            }
            if matched.is_empty() {
                return ToolResult::ok(format!("事件日志里没有匹配「{query}」的记录。"));
            }
            return ToolResult::ok(format!(
                "会话事件日志命中 {} 条（保最近）：\n{}",
                matched.len(),
                matched.join("\n")
            ));
        }

        let db = self.db.clone();
        let q_owned = q_lower;
        let hits = db
            .run_blocking(move |d| {
                let sessions = match session_arg {
                    Some(sid) => d.get_session(&sid)?.into_iter().collect(),
                    None => d.list_sessions(None, None)?,
                };
                let mut found = Vec::new();
                for sess in sessions {
                    if found.len() >= limit {
                        break;
                    }
                    let tl = d.get_timeline(&sess.id)?;
                    for msg in tl.messages.into_iter().rev() {
                        if found.len() >= limit {
                            break;
                        }
                        let role_tag = match msg.role {
                            ChatRole::User => "USER",
                            ChatRole::Assistant => "ASSISTANT",
                        };
                        for part in msg.parts {
                            let (ptype, body) = match part {
                                ChatMessagePart::Text { content } => ("text", content),
                                ChatMessagePart::Thinking { content, .. } => ("thinking", content),
                                ChatMessagePart::Tool { name, content, .. } => {
                                    ("tool", format!("{name}: {content}"))
                                }
                                ChatMessagePart::Summary { content, .. } => ("summary", content),
                                _ => continue,
                            };
                            if body.to_ascii_lowercase().contains(&q_owned) {
                                let snippet: String =
                                    body.replace('\n', " ").chars().take(140).collect();
                                found.push(format!(
                                    "· 「{}」sid={} [{role_tag}/{ptype}] {snippet}",
                                    sess.title, sess.id
                                ));
                                break;
                            }
                        }
                    }
                }
                Ok(found)
            })
            .await
            .unwrap_or_default();

        if hits.is_empty() {
            return ToolResult::ok(format!("没有搜到包含「{query}」的消息。"));
        }
        ToolResult::ok(format!("命中 {} 条：\n{}", hits.len(), hits.join("\n")))
    }
}

/// 严格校验 `agent_run.permission_mode`：仅允许 `None`（继承）或 `"plan" | "guarded" | "full"`，
/// 杜绝未知/拼写错误值静默放宽并继承父会话权限。
pub(crate) fn parse_permission_mode_strict(
    raw: Option<&str>,
) -> Result<Option<mio_model::SessionPermission>, String> {
    let Some(raw) = raw else {
        return Ok(None);
    };
    match raw.trim().to_ascii_lowercase().as_str() {
        "plan" => Ok(Some(mio_model::SessionPermission::Plan)),
        "guarded" => Ok(Some(mio_model::SessionPermission::Guarded)),
        "full" => Ok(Some(mio_model::SessionPermission::Full)),
        _ => Err(format!(
            "无效的 permission_mode 参数 '{raw}'（仅支持 \"plan\"、\"guarded\" 或 \"full\"）。"
        )),
    }
}

/// 严格校验 `agent_run.isolation`：仅允许 `None`（继承）或 `"inherit" | "worktree"`，
/// 杜绝拼写错误（如 `"work_tree"`）静默退化为共享工作区。
pub(crate) fn parse_isolation_strict(raw: Option<&str>) -> Result<Option<&'static str>, String> {
    let Some(raw) = raw else {
        return Ok(None);
    };
    match raw.trim().to_ascii_lowercase().as_str() {
        "inherit" => Ok(Some("inherit")),
        "worktree" => Ok(Some("worktree")),
        _ => Err(format!(
            "无效的 isolation 参数 '{raw}'（仅支持 \"inherit\" 或 \"worktree\"）。"
        )),
    }
}

/// 根据 `isolation="worktree"` 为子代理创建独立 Git Worktree 并覆写子会话工作区配置。
pub(crate) async fn prepare_subagent_worktree(
    kernel: &AgentKernel,
    isolation: Option<&str>,
    parent_config: Option<&Value>,
    agent_id: &str,
) -> Result<(Option<mio_tools::WorktreeLease>, Option<Value>), String> {
    let want_wt = parse_isolation_strict(isolation)? == Some("worktree");
    if !want_wt {
        return Ok((None, parent_config.cloned()));
    }
    let ws_id = parent_config
        .and_then(|v| v.get("workspaceId"))
        .and_then(Value::as_str);
    let explicit_cwd = parent_config
        .and_then(|v| v.get("workspaceCwd"))
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty() && s.trim() != "/workspace")
        .map(std::path::PathBuf::from)
        .filter(|p| p.is_dir());
    // ADR-0003 工作区优先原则：子代理 worktree 优先基于会话当前工作区（workspaceCwd / workspaceId）派生
    let source_dir = explicit_cwd.unwrap_or_else(|| kernel.workspaces().resolve_dir(ws_id));

    let mgr = mio_tools::SubagentWorktreeManager::open(kernel.data_dir());
    let aid = agent_id.to_string();
    let lease = tokio::task::spawn_blocking(move || mgr.create_for_subagent(&source_dir, &aid))
        .await
        .map_err(|e| format!("创建 worktree 线程异常：{e}"))??;

    let mut cfg_obj = parent_config
        .and_then(Value::as_object)
        .cloned()
        .unwrap_or_default();
    cfg_obj.insert(
        "workspaceCwd".to_string(),
        Value::String(lease.worktree_dir.to_string_lossy().to_string()),
    );
    // 清除 workenvId 以确保子会话直接落在独立 worktree 目录而非父宿主路径
    cfg_obj.remove("workenvId");
    Ok((Some(lease), Some(Value::Object(cfg_obj))))
}

/// 子代理结束后汇总并按需回收隔离 worktree（无改动自动清理，有改动保留分支并把 diff 拼入回执）。
pub(crate) async fn finalize_subagent_worktree(
    lease: Option<mio_tools::WorktreeLease>,
    summary: Option<String>,
) -> Option<String> {
    let Some(wt) = lease else {
        return summary;
    };
    let footer = tokio::task::spawn_blocking(move || {
        let (ws_sum, cleaned) = mio_tools::SubagentWorktreeManager::finalize_lease(&wt, true);
        mio_tools::SubagentWorktreeManager::format_receipt_footer(&wt, &ws_sum, cleaned)
    })
    .await
    .ok()
    .unwrap_or_default();
    let mut base = summary.unwrap_or_default();
    base.push_str(&footer);
    Some(base)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio_util::sync::CancellationToken;

    #[tokio::test]
    async fn session_search_events_matches_tool_type_and_args_preview() {
        let dir = std::env::temp_dir().join(format!("mio-ssearch-test-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).expect("mkdir");
        let db = MioDb::open_with_paths(dir.join("mio.db"), &dir, &dir, None).expect("db");
        let trace = SessionTraceStore::open(dir.join("session_logs"));
        trace.log.append(
            "sess-ev-1",
            "tool/call",
            json!({ "name": "workenv_write_file", "args": "{\"path\":\"hello_needle.txt\"}" }),
        );
        trace.log.append(
            "sess-ev-1",
            "tool/result",
            json!({ "name": "workenv_write_file", "preview": "写入成功 42 bytes" }),
        );
        let tool = SessionSearchTool { db, trace };
        let ctx = ToolCallContext {
            session_id: "sess-ev-1".into(),
            call_id: "c1".into(),
            workspace_root: dir.clone(),
            workspace_id: Some("default".into()),
            cancel: CancellationToken::new(),
            ..ToolCallContext::default()
        };

        let by_arg = tool
            .invoke(json!({ "query": "hello_needle", "in_events": true }).as_object().unwrap(), &ctx)
            .await;
        assert!(!by_arg.is_error && by_arg.text.contains("hello_needle.txt"), "got: {}", by_arg.text);

        let by_underscore = tool
            .invoke(json!({ "query": "tool_call", "in_events": true }).as_object().unwrap(), &ctx)
            .await;
        assert!(!by_underscore.is_error && by_underscore.text.contains("tool/call"), "got: {}", by_underscore.text);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn agent_run_args_accepts_explicit_nulls_and_rejects_unknown_fields() {
        let ok: AgentRunArgs = serde_json::from_value(json!({
            "task": "audit module",
            "title": null,
            "model_id": null,
            "require_result": null,
            "permission_mode": null,
            "isolation": null,
            "max_steps": null
        }))
        .expect("explicit null on optional fields must deserialize cleanly");
        assert_eq!(ok.task.as_deref(), Some("audit module"));
        assert_eq!(ok.require_result, None);

        let err = serde_json::from_value::<AgentRunArgs>(json!({
            "task": "audit module",
            "timeout": 120
        }))
        .expect_err("unknown field must be rejected");
        assert!(err.to_string().contains("unknown field `timeout`"), "got: {err}");
    }

    #[tokio::test]
    async fn agent_run_rejects_invalid_permission_mode_and_isolation_strictly() {
        let tool = AgentRunTool {
            upgrade_kernel: Arc::new(|| None),
        };
        let ctx = ToolCallContext {
            session_id: "sess-parent-1".into(),
            call_id: "c-1".into(),
            ..ToolCallContext::default()
        };

        // 反例：拼写错误或未知 permission_mode 必须返回 ToolResult::err，绝不静默放宽继承 Full
        for bad_perm in ["readonly", "read_only", "admin", "auto", ""] {
            let res = tool
                .invoke(
                    json!({ "task": "check", "permission_mode": bad_perm })
                        .as_object()
                        .unwrap(),
                    &ctx,
                )
                .await;
            assert!(res.is_error, "bad permission_mode '{bad_perm}' must fail");
            assert!(
                res.text.contains("permission_mode"),
                "expected permission_mode error for '{bad_perm}', got: {}",
                res.text
            );
        }

        // 反例：拼写错误或未知 isolation 必须返回 ToolResult::err，绝不静默降级为 inherit
        for bad_iso in ["work_tree", "docker", "sandbox", ""] {
            let res = tool
                .invoke(
                    json!({ "task": "check", "isolation": bad_iso })
                        .as_object()
                        .unwrap(),
                    &ctx,
                )
                .await;
            assert!(res.is_error, "bad isolation '{bad_iso}' must fail");
            assert!(
                res.text.contains("isolation"),
                "expected isolation error for '{bad_iso}', got: {}",
                res.text
            );
        }

        // 正例：合法值与 None 全部解析成功
        assert_eq!(parse_permission_mode_strict(None).unwrap(), None);
        assert_eq!(
            parse_permission_mode_strict(Some("Plan")).unwrap(),
            Some(mio_model::SessionPermission::Plan)
        );
        assert_eq!(
            parse_permission_mode_strict(Some(" guarded ")).unwrap(),
            Some(mio_model::SessionPermission::Guarded)
        );
        assert_eq!(
            parse_permission_mode_strict(Some("FULL")).unwrap(),
            Some(mio_model::SessionPermission::Full)
        );
        assert_eq!(parse_isolation_strict(None).unwrap(), None);
        assert_eq!(parse_isolation_strict(Some("inherit")).unwrap(), Some("inherit"));
        assert_eq!(parse_isolation_strict(Some(" WORKTREE ")).unwrap(), Some("worktree"));
    }
}
