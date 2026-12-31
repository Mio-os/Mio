//! 长期自主续跑目标状态存储与工具（`goal` 组：`goal_set`、`goal_complete`），
//! 从 `job_goal_tools.rs` 拆出以保持单文件简洁。

use crate::runner::now_epoch_ms;
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{ServerEvent, ToolAccess};
use mio_tools::{Tool, ToolCallContext, ToolRegistry, ToolResult};
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use tokio::sync::broadcast;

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

pub(crate) fn register_goal_tools(registry: &mut ToolRegistry, goals: GoalStore) {
    registry.register(Arc::new(GoalSetTool {
        goals: goals.clone(),
    }));
    registry.register(Arc::new(GoalCompleteTool { goals }));
}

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
