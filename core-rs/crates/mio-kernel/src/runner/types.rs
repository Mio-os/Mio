//! 聊天回合执行器数据模型与通用辅助函数（拆离自 `runner/mod.rs` 以保持入口文件精炼）。

use mio_model::{ChatMessagePart, GenerationStats, LiveViewDto, WireTokenUsage};
use serde_json::json;
use std::time::{SystemTime, UNIX_EPOCH};

/// 在飞回复实时缓存（供 `SessionSnapshotDto` 中途接入与断线重连 0ms 对账）。
#[derive(Debug, Default, Clone)]
pub struct ActiveReplyState {
    pub running: bool,
    pub live: Option<LiveViewDto>,
    pub reply_id: Option<String>,
    pub parts: Vec<ChatMessagePart>,
    pub rev: i64,
}

impl ActiveReplyState {
    /// 同步登记新回合开始时的在飞态，确保 `send_chat` 返回后的瞬时 `Snapshot` 不会早退，
    /// 且在 `clear()` 后立刻归零（不再被滞留的后置钩子窗口拉回 `running=true`）。
    pub fn begin_turn(&mut self, run_id: &str, reply_id: &str) {
        self.running = true;
        self.reply_id = Some(reply_id.to_string());
        self.parts.clear();
        self.rev = 0;
        self.live = Some(LiveViewDto {
            reply_id: Some(reply_id.to_string()),
            phase: "ASSEMBLING".to_string(),
            flow_node: None,
            retry: None,
            run_id: Some(run_id.to_string()),
            output: None,
            awaiting_confirmation: false,
            activity: None,
        });
    }

    pub fn clear(&mut self) {
        self.running = false;
        self.live = None;
        self.reply_id = None;
        self.parts.clear();
        self.rev = 0;
    }
}

/// 单次聊天回合执行规格。
#[derive(Debug, Clone)]
pub struct TurnSpec {
    pub session_id: String,
    pub run_id: String,
    pub reply_id: String,
    /// 可选客户端确定性用户消息 ID（协议约定 `user_{requestId}`），用于 0ms 原位合并乐观气泡。
    pub user_message_id: Option<String>,
    pub user_parts: Option<Vec<ChatMessagePart>>,
    pub user_source: String,
    /// 重新生成时指向目标回复槽位 ID（同槽新增版本并切换选中）。
    pub target_slot_id: Option<String>,
    /// 若重新生成指定了截止用户消息 ID，则构建上下文时截断至该消息。
    pub truncate_after_message_id: Option<String>,
    /// 可选步数上限（默认 `None` 无硬上限；达限禁用工具执行软着陆总结）。
    pub max_steps: Option<u32>,
    /// 可选单回合配置覆写（供自动化 `SessionWake` / `Inject` 临时套用 `presetId`/`chatModelId`/`localTools`/`binding_overrides`，不污染持久化会话配置）。
    pub turn_config_override: Option<serde_json::Value>,
    /// 若本回合由特定自动化任务派发，记录精确 `task_id` 以便结束/异常/取消时仅释放该任务自身槽位。
    pub automation_task_id: Option<String>,
}

/// 单个回合执行完后的收口结果。
#[derive(Debug, Clone)]
pub struct TurnOutcome {
    pub state: &'static str,
    pub result_message_id: Option<String>,
    pub failure_code: Option<String>,
}

pub(crate) fn encode_stats_json(
    usage: WireTokenUsage,
    last_usage: WireTokenUsage,
    stats: GenerationStats,
) -> String {
    serde_json::to_string(&json!({
        "usage": usage,
        "lastUsage": last_usage,
        "stats": stats,
    }))
    .unwrap_or_default()
}

pub fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}
