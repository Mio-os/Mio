//! 定时唤醒公共工具组（1:1 对齐 JVM `ScheduleTools.kt`）：
//! `schedule_create`、`schedule_list`、`schedule_update`、`schedule_delete`（基于 `AutomationStore` SESSION_WAKE 轨）。

use crate::automation::{AutomationStore, CronExpr};
use crate::runner::now_epoch_ms;
use async_trait::async_trait;
use chrono::{DateTime, Local, NaiveDateTime, TimeZone};
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::{
    AutomationAction, AutomationKind, AutomationPosition, AutomationTask, AutomationTrigger,
    ExecutionKind, ToolAccess,
};
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde_json::{json, Map, Value};
use std::collections::BTreeSet;
use std::sync::Arc;
use uuid::Uuid;

pub fn register_schedule_tools(
    registry: &mut ToolRegistry,
    db: MioDb,
    automations: AutomationStore,
) {
    registry.register(Arc::new(ScheduleCreateTool {
        db: db.clone(),
        automations: automations.clone(),
    }));
    registry.register(Arc::new(ScheduleListTool {
        automations: automations.clone(),
    }));
    registry.register(Arc::new(ScheduleUpdateTool {
        db,
        automations: automations.clone(),
    }));
    registry.register(Arc::new(ScheduleDeleteTool { automations }));
}

fn schedule_timing_schema_props() -> Value {
    json!({
        "title": { "type": "string", "description": "任务名称（最多 60 字）" },
        "prompt": { "type": "string", "description": "到期时向当前会话注入的提示消息" },
        "preset_id": { "type": "string", "description": "可选：绑定的专用任务预设 ID" },
        "after_seconds": { "type": "integer", "minimum": 1, "description": "一次性延迟秒数（五档时机之一）" },
        "at": { "type": "string", "description": "一次性绝对时间（ISO-8601 或 YYYY-MM-DD HH:MM，五档时机之一）" },
        "daily": { "type": "string", "description": "每日定时 HH:MM（五档时机之一）" },
        "weekly": {
            "type": "object",
            "description": "每周定时（五档时机之一）",
            "properties": {
                "time": { "type": "string", "description": "HH:MM" },
                "weekdays": { "type": "array", "items": { "type": "integer" }, "description": "周几列表（1=周一..7=周日）" }
            }
        },
        "cron": { "type": "string", "description": "5 段 Unix Cron 表达式（分 时 日 月 周，五档时机之一）" },
        "max_runs": { "type": "integer", "minimum": 1, "description": "最大触发次数上限" },
        "cancel_on_job_id": { "type": "string", "description": "可选：关联后台作业完成时自动取消（仅一次性任务）" }
    })
}

fn parse_schedule_trigger(
    args: &Map<String, Value>,
) -> Result<(AutomationTrigger, bool, String), String> {
    let mut found: Vec<(AutomationTrigger, bool, String)> = Vec::new();
    if let Some(raw_secs) = args.get("after_seconds").filter(|v| !v.is_null()) {
        let Some(secs) = raw_secs.as_i64() else {
            return Err("after_seconds 必须是 ≥ 1 的整数。".to_string());
        };
        if secs < 1 {
            return Err("after_seconds 必须 ≥ 1。".to_string());
        }
        found.push((
            AutomationTrigger::After {
                delay_seconds: secs,
            },
            false,
            format!("{secs} 秒后"),
        ));
    }
    if let Some(at_raw) = args
        .get("at")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let ts =
            parse_at_timestamp_ms(at_raw).ok_or_else(|| format!("无法解析 at 时间：{at_raw}"))?;
        if ts <= now_epoch_ms() {
            return Err("触发时间必须晚于现在。".to_string());
        }
        found.push((
            AutomationTrigger::At { instant: ts },
            false,
            at_raw.to_string(),
        ));
    }
    if let Some(daily) = args
        .get("daily")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        found.push((
            AutomationTrigger::Daily {
                time: daily.to_string(),
                zone: String::new(),
            },
            true,
            format!("每天 {daily}"),
        ));
    }
    if let Some(weekly) = args.get("weekly").and_then(Value::as_object) {
        let time = weekly
            .get("time")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .ok_or_else(|| "weekly 需要 time 字段（HH:MM）。".to_string())?;
        let weekdays: BTreeSet<u32> = weekly
            .get("weekdays")
            .and_then(Value::as_array)
            .map(|a| {
                a.iter()
                    .filter_map(|v| v.as_u64().and_then(|n| u32::try_from(n).ok()))
                    .collect()
            })
            .unwrap_or_default();
        if weekdays.is_empty() {
            return Err("weekly 需要至少一个 weekday（1..7）。".to_string());
        }
        found.push((
            AutomationTrigger::Weekly {
                time: time.to_string(),
                zone: String::new(),
                weekdays,
            },
            true,
            format!("每周 {time}"),
        ));
    }
    if let Some(cron) = args
        .get("cron")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        CronExpr::parse(cron)?;
        found.push((
            AutomationTrigger::Cron {
                expression: cron.to_string(),
                zone: String::new(),
            },
            true,
            format!("cron({cron})"),
        ));
    }
    if found.len() != 1 {
        return Err(
            "时机参数非法：五档（after_seconds/at/daily/weekly/cron）必须恰好给一种。".to_string(),
        );
    }
    Ok(found.remove(0))
}

fn parse_positive_i32(val: &Value) -> Option<i32> {
    val.as_i64()
        .and_then(|n| i32::try_from(n).ok())
        .filter(|&n| n >= 1)
}

fn parse_at_timestamp_ms(raw: &str) -> Option<i64> {
    if let Ok(ms) = raw.parse::<i64>() {
        return Some(ms);
    }
    if let Ok(dt) = DateTime::parse_from_rfc3339(raw) {
        return Some(dt.timestamp_millis());
    }
    for fmt in [
        "%Y-%m-%d %H:%M:%S",
        "%Y-%m-%d %H:%M",
        "%Y-%m-%dT%H:%M:%S",
        "%Y-%m-%dT%H:%M",
    ] {
        if let Ok(naive) = NaiveDateTime::parse_from_str(raw, fmt) {
            if let Some(local) = Local.from_local_datetime(&naive).single() {
                return Some(local.timestamp_millis());
            }
        }
    }
    None
}

struct ScheduleCreateTool {
    db: MioDb,
    automations: AutomationStore,
}

#[async_trait]
impl Tool for ScheduleCreateTool {
    fn name(&self) -> &str {
        "schedule_create"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "为当前会话创建定时唤醒任务：支持 prompt 或 preset_id（至少填一个）；after_seconds/at/daily/weekly/cron 必选其一。".into(),
            input_schema: json!({
                "type": "object",
                "properties": schedule_timing_schema_props()
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("定时唤醒缺少会话上下文。");
        }
        let prompt = args
            .get("prompt")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("")
            .to_string();
        let preset_id = args
            .get("preset_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("")
            .to_string();
        if prompt.is_empty() && preset_id.is_empty() {
            return ToolResult::err("请至少提供 prompt 或 preset_id 之一。");
        }
        if !preset_id.is_empty() {
            let pid = preset_id.clone();
            let exists = self
                .db
                .run_blocking(move |d| Ok(d.get_preset(&pid)?.is_some()))
                .await
                .unwrap_or(false);
            if !exists {
                return ToolResult::err("请选择有效的任务预设 preset_id。");
            }
        }
        let (trigger, is_recurring, desc) = match parse_schedule_trigger(args) {
            Ok(v) => v,
            Err(e) => return ToolResult::err(e),
        };
        let max_runs = match args.get("max_runs").filter(|v| !v.is_null()) {
            None => None,
            Some(v) => match parse_positive_i32(v) {
                Some(n) => Some(n),
                None => return ToolResult::err("max_runs 必须是 1..=2147483647 范围内的整数。"),
            },
        };
        let cancel_on_job_id = args
            .get("cancel_on_job_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);
        if cancel_on_job_id.is_some() && is_recurring {
            return ToolResult::err(
                "cancel_on_job_id 仅适用于一次性定时任务（after_seconds / at）。",
            );
        }
        let title: String = args
            .get("title")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
            .unwrap_or_else(|| {
                let first: String = prompt.lines().next().unwrap_or("").chars().take(24).collect();
                if first.is_empty() {
                    "定时唤醒".to_string()
                } else {
                    first
                }
            })
            .chars()
            .take(60)
            .collect();

        let now = now_epoch_ms();
        let task = AutomationTask {
            id: format!("sched-{}", &Uuid::new_v4().to_string()[..8]),
            title,
            kind: AutomationKind::User,
            enabled: !is_recurring,
            triggers: vec![trigger],
            anchor_type: "SESSION".to_string(),
            anchor_id: ctx.session_id.clone(),
            execution: ExecutionKind::SessionWake,
            model_id: String::new(),
            preset_id,
            tool_groups: Vec::new(),
            recurring: is_recurring,
            max_runs,
            created_at: now,
            updated_at: now,
            next_fire_at: None,
            last_run_at: None,
            run_count: 0,
            consecutive_misses: 0,
            action: AutomationAction::default(),
            position: AutomationPosition::default(),
            return_result: false,
            preset_binding_required: false,
            binding_overrides: json!({ "fields": {} }),
            resolved_config: None,
            scope_available: true,
            recipe: None,
            prompt,
            cancel_on_job_id,
        };
        match self.automations.upsert(task) {
            Ok(saved) => ToolResult::ok(format!(
                "✅ 已创建定时唤醒 {} · {}（{}）",
                saved.id,
                if saved.enabled {
                    "已启用"
                } else {
                    "已停用（周期任务默认停用）"
                },
                desc
            )),
            Err(e) => ToolResult::err(format!("写入定时唤醒失败：{e}")),
        }
    }
}

struct ScheduleListTool {
    automations: AutomationStore,
}

#[async_trait]
impl Tool for ScheduleListTool {
    fn name(&self) -> &str {
        "schedule_list"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Read
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "列出当前会话定时任务的 ID、名称及下次时间或停用状态。".into(),
            input_schema: json!({ "type": "object", "properties": {} }),
        }
    }

    async fn invoke(&self, _args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.session_id.trim().is_empty() {
            return ToolResult::err("定时唤醒缺少会话上下文。");
        }
        let mut list: Vec<AutomationTask> = self
            .automations
            .list()
            .into_iter()
            .filter(|t| t.anchor_id == ctx.session_id && t.execution == ExecutionKind::SessionWake)
            .collect();
        if list.is_empty() {
            return ToolResult::ok("⏰ 当前会话没有定时唤醒。");
        }
        list.sort_by_key(|t| (!t.enabled, t.next_fire_at.unwrap_or(i64::MAX)));
        let lines: Vec<String> = list
            .iter()
            .map(|t| {
                let st = if t.enabled {
                    format!("下次 {}", t.next_fire_at.unwrap_or(0))
                } else {
                    "已停用".to_string()
                };
                format!("- {} · {} · {}", t.id, st, t.title)
            })
            .collect();
        ToolResult::ok(format!(
            "⏰ 当前会话定时唤醒（{} 条）\n{}",
            list.len(),
            lines.join("\n")
        ))
    }
}

struct ScheduleUpdateTool {
    db: MioDb,
    automations: AutomationStore,
}

#[async_trait]
impl Tool for ScheduleUpdateTool {
    fn name(&self) -> &str {
        "schedule_update"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        let mut props = schedule_timing_schema_props();
        if let Some(m) = props.as_object_mut() {
            m.insert(
                "id".into(),
                json!({ "type": "string", "description": "当前会话定时任务 ID" }),
            );
            m.insert(
                "enabled".into(),
                json!({ "type": "boolean", "description": "true 启用，false 停用" }),
            );
        }
        ToolDefinition {
            name: self.name().into(),
            description: "修改当前会话定时任务的预设、名称、启用状态或触发时间，未传字段保持不变。".into(),
            input_schema: json!({
                "type": "object",
                "properties": props,
                "required": ["id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(id) = args
            .get("id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("缺少参数 id。");
        };
        let Some(mut task) = self.automations.get(id) else {
            return ToolResult::err(format!("未找到定时唤醒 {id}。"));
        };
        if task.anchor_type != "SESSION"
            || task.anchor_id != ctx.session_id
            || task.execution != ExecutionKind::SessionWake
        {
            return ToolResult::err(format!("未找到属于当前会话的定时唤醒 {id}。"));
        }
        let was_recurring = task.recurring;
        let has_timing = ["after_seconds", "at", "daily", "weekly", "cron"]
            .iter()
            .any(|k| args.get(*k).is_some_and(|v| !v.is_null()));
        if has_timing {
            match parse_schedule_trigger(args) {
                Ok((trigger, recurring, _)) => {
                    task.triggers = vec![trigger];
                    task.recurring = recurring;
                }
                Err(e) => return ToolResult::err(e),
            }
        }
        if let Some(t) = args
            .get("title")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            task.title = t.chars().take(60).collect();
        }
        if let Some(p) = args.get("prompt").and_then(Value::as_str) {
            task.prompt = p.trim().to_string();
        }
        if let Some(pid) = args.get("preset_id").and_then(Value::as_str) {
            let pid = pid.trim().to_string();
            if !pid.is_empty() {
                let lookup = pid.clone();
                let ok = self
                    .db
                    .run_blocking(move |d| Ok(d.get_preset(&lookup)?.is_some()))
                    .await
                    .unwrap_or(false);
                if !ok {
                    return ToolResult::err("请选择有效的任务预设 preset_id。");
                }
            }
            task.preset_id = pid;
        }
        if task.prompt.trim().is_empty() && task.preset_id.trim().is_empty() {
            return ToolResult::err("prompt 与 preset_id 不能同时为空。");
        }
        if let Some(val) = args.get("cancel_on_job_id") {
            if val.is_null() {
                task.cancel_on_job_id = None;
            } else if let Some(s) = val.as_str() {
                let trimmed = s.trim();
                if trimmed.is_empty() {
                    task.cancel_on_job_id = None;
                } else if task.recurring {
                    return ToolResult::err(
                        "cancel_on_job_id 仅适用于一次性定时任务（after_seconds / at）。",
                    );
                } else {
                    task.cancel_on_job_id = Some(trimmed.to_string());
                }
            } else {
                return ToolResult::err("cancel_on_job_id 必须是字符串或 null。");
            }
        } else if task.recurring {
            task.cancel_on_job_id = None;
        }
        if let Some(en) = args.get("enabled").and_then(Value::as_bool) {
            task.enabled = en;
        } else if !was_recurring && task.recurring {
            // 一次性任务转为周期任务且未显式指定 enabled 时默认停用（与 schedule_create 策略一致）
            task.enabled = false;
        }
        if let Some(v) = args.get("max_runs").filter(|v| !v.is_null()) {
            let Some(mr) = parse_positive_i32(v) else {
                return ToolResult::err("max_runs 必须是 1..=2147483647 范围内的整数。");
            };
            task.max_runs = Some(mr);
        }
        match self.automations.upsert(task) {
            Ok(updated) => ToolResult::ok(format!(
                "✅ 已更新定时唤醒 {} · {}",
                updated.id,
                if updated.enabled { "已启用" } else { "已停用" }
            )),
            Err(e) => ToolResult::err(format!("修改失败：{e}")),
        }
    }
}

struct ScheduleDeleteTool {
    automations: AutomationStore,
}

#[async_trait]
impl Tool for ScheduleDeleteTool {
    fn name(&self) -> &str {
        "schedule_delete"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "按 ID 删除当前会话的定时任务。".into(),
            input_schema: json!({
                "type": "object",
                "properties": { "id": { "type": "string" } },
                "required": ["id"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(id) = args
            .get("id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("缺少参数 id。");
        };
        let Some(target) = self.automations.get(id) else {
            return ToolResult::err(format!("未找到定时唤醒 {id}。"));
        };
        if target.anchor_type != "SESSION"
            || target.anchor_id != ctx.session_id
            || target.execution != ExecutionKind::SessionWake
        {
            return ToolResult::err(format!("未找到属于当前会话的定时唤醒 {id}。"));
        }
        match self.automations.delete(id) {
            Ok(_) => ToolResult::ok(format!("✅ 已删除定时唤醒 {id}。")),
            Err(e) => ToolResult::err(format!("删除失败：{e}")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_ctx(session_id: &str) -> ToolCallContext {
        ToolCallContext {
            session_id: session_id.into(),
            call_id: "c1".into(),
            workspace_root: std::path::PathBuf::from("."),
            workspace_id: None,
            container_id: None,
            sandbox_mode: mio_model::SandboxMode::Off,
            sandbox_allow_network: true,
            cancel: tokio_util::sync::CancellationToken::new(),
            knowledge_base_id: None,
            privileged_files: None,
        }
    }

    #[tokio::test]
    async fn schedule_tools_reject_overflow_max_runs_and_empty_prompt_preset_on_update() {
        let db = MioDb::open_in_memory().unwrap();
        let store = AutomationStore::open(db.clone());
        let create = ScheduleCreateTool {
            db: db.clone(),
            automations: store.clone(),
        };
        let update = ScheduleUpdateTool {
            db,
            automations: store.clone(),
        };
        let ctx = test_ctx("s-sched");

        // 反例 1：max_runs 超出 i32::MAX（旧代码 `as i32` 会截断成负数或小正数）
        let mut bad_create = Map::new();
        bad_create.insert("prompt".into(), json!("提醒我"));
        bad_create.insert("after_seconds".into(), json!(60));
        bad_create.insert("max_runs".into(), json!(i64::from(i32::MAX) + 10));
        let res = create.invoke(&bad_create, &ctx).await;
        assert!(res.is_error, "overflowing max_runs must be rejected");

        // 反例 2：after_seconds 非法类型或 0
        let mut bad_delay = Map::new();
        bad_delay.insert("prompt".into(), json!("提醒我"));
        bad_delay.insert("after_seconds".into(), json!(0));
        assert!(create.invoke(&bad_delay, &ctx).await.is_error);

        // 正例创建
        let mut ok_create = Map::new();
        ok_create.insert("prompt".into(), json!("喝水"));
        ok_create.insert("after_seconds".into(), json!(60));
        ok_create.insert("max_runs".into(), json!(2));
        let created = create.invoke(&ok_create, &ctx).await;
        assert!(!created.is_error, "valid create failed: {}", created.text);
        let task_id = store.list()[0].id.clone();

        // 反例 3：schedule_update 把 prompt 清空且无 preset_id 必须拒绝
        let mut bad_upd = Map::new();
        bad_upd.insert("id".into(), json!(task_id.clone()));
        bad_upd.insert("prompt".into(), json!("   "));
        let upd_res = update.invoke(&bad_upd, &ctx).await;
        assert!(
            upd_res.is_error && upd_res.text.contains("不能同时为空"),
            "clearing prompt without preset_id must be rejected: {}",
            upd_res.text
        );

        // 反例 4：schedule_update 传入溢出 max_runs 必须拒绝
        let mut bad_upd_mr = Map::new();
        bad_upd_mr.insert("id".into(), json!(task_id.clone()));
        bad_upd_mr.insert("max_runs".into(), json!(5_000_000_000i64));
        assert!(update.invoke(&bad_upd_mr, &ctx).await.is_error);

        // 正例 5：schedule_update 可设置与清空 cancel_on_job_id
        let mut set_job = Map::new();
        set_job.insert("id".into(), json!(task_id.clone()));
        set_job.insert("cancel_on_job_id".into(), json!("job-42"));
        assert!(!update.invoke(&set_job, &ctx).await.is_error);
        assert_eq!(
            store.get(&task_id).unwrap().cancel_on_job_id.as_deref(),
            Some("job-42")
        );

        let mut clear_job = Map::new();
        clear_job.insert("id".into(), json!(task_id.clone()));
        clear_job.insert("cancel_on_job_id".into(), Value::Null);
        assert!(!update.invoke(&clear_job, &ctx).await.is_error);
        assert!(store.get(&task_id).unwrap().cancel_on_job_id.is_none());

        // 重新绑定 cancel_on_job_id 后将一次性任务改为周期任务：自动停用并清理 cancel_on_job_id
        assert!(!update.invoke(&set_job, &ctx).await.is_error);
        assert!(store.get(&task_id).unwrap().enabled);
        let mut to_recurring = Map::new();
        to_recurring.insert("id".into(), json!(task_id.clone()));
        to_recurring.insert("daily".into(), json!("09:30"));
        let rec_res = update.invoke(&to_recurring, &ctx).await;
        assert!(!rec_res.is_error, "to_recurring failed: {}", rec_res.text);
        let after = store.get(&task_id).unwrap();
        assert!(after.recurring);
        assert!(!after.enabled, "converting one-shot to recurring must default enabled=false");
        assert!(after.cancel_on_job_id.is_none());

        // 反例 6：周期任务不可绑定非空 cancel_on_job_id
        let mut bad_rec_job = Map::new();
        bad_rec_job.insert("id".into(), json!(task_id));
        bad_rec_job.insert("cancel_on_job_id".into(), json!("job-99"));
        assert!(update.invoke(&bad_rec_job, &ctx).await.is_error);
    }
}
