use crate::inbox::PendingInput;
use async_trait::async_trait;
use mio_llm::{PromptMessage, TokenUsage, ToolCall};
use thiserror::Error;
use tokio_util::sync::CancellationToken;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AgentStatus {
    Completed,
    Aborted,
    Failed,
    DoomLoopTripped,
}

#[derive(Debug, Clone)]
pub struct AgentRunResult {
    pub status: AgentStatus,
    pub steps: u32,
}

#[derive(Debug, Clone)]
pub struct AgentSessionInfo {
    pub session_id: String,
    pub run_id: String,
    pub assistant_id: String,
    pub model_wire_id: String,
}

/// 单步模型请求结果。
#[derive(Debug, Clone, Default)]
pub struct AgentStepResult {
    pub text: String,
    pub tool_calls: Vec<ToolCall>,
    pub usage: Option<TokenUsage>,
    /// 若端口拼好了完整 assistant 历史消息（含思考签名/专有块），优先复用。
    pub assistant_message: Option<PromptMessage>,
    /// 溢出恢复等结构性改写后的消息表；非空时触发本回合前缀冻结。
    pub rewritten_messages: Option<Vec<PromptMessage>>,
    /// 某些内置工具（如终止工具）可直接声明本步立即收口。
    pub concludes_turn: bool,
    /// Claude `pause_turn` 续跑标记：本步未发出客户端工具但需把当前助手回复原样回传继续执行。
    pub paused: bool,
}

#[derive(Debug, Clone)]
pub struct ToolOutcome {
    pub call_id: String,
    pub tool_name: String,
    pub text: String,
    pub is_error: bool,
    /// 可选必需回执 ID（如 `agent_run(require_result=true)` 返 `"subagent:<id>"`），
    /// 供 `AgentLoop` 并行扇出后协作等待回执到达而不阻塞单工具调用。
    pub required_receipt_id: Option<String>,
}

#[derive(Debug, Clone, Default)]
pub struct ToolBatchOutput {
    pub outcomes: Vec<ToolOutcome>,
    pub messages: Vec<PromptMessage>,
}

#[derive(Debug, Error)]
pub enum AgentLoopError {
    #[error("请求已取消")]
    Cancelled,
    #[error("步数超过上限 {0}")]
    MaxStepsExceeded(u32),
    #[error("{0}")]
    Failed(String),
}

/// `AgentLoop` 依赖的全部外部能力端口（纯异步 trait，零 UI/存储耦合）。
#[async_trait]
pub trait AgentPorts: Send + Sync {
    /// 组装请求上下文消息列表（`step == 0` 必调，`step > 0` 仅在 `prefix_revision()` 变化时重拼前缀）。
    async fn assemble(&self, step: u32) -> Result<Vec<PromptMessage>, AgentLoopError>;

    /// 单回合 KV 静态前缀指纹：返回 `Some(rev)` 时，步间指纹不变则跳过前缀重拼，保护 KV 缓存命中。
    fn prefix_revision(&self) -> Option<u64> {
        None
    }

    /// 执行一步大模型流式请求。
    async fn request(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
    ) -> Result<AgentStepResult, AgentLoopError>;

    /// 可选步数上限命中时的软着陆收尾请求（禁用工具调用，让模型用纯文字汇报进度与下一步建议）。
    async fn request_final_summary(
        &self,
        step: u32,
        messages: &[PromptMessage],
        cancel: CancellationToken,
    ) -> Result<AgentStepResult, AgentLoopError> {
        self.request(step, messages, cancel).await
    }

    /// 并行或顺序执行本步工具调用，返回回填给下一轮的消息列表。
    async fn execute_tools(
        &self,
        _step: u32,
        _calls: &[ToolCall],
        _cancel: CancellationToken,
    ) -> Result<ToolBatchOutput, AgentLoopError> {
        Ok(ToolBatchOutput::default())
    }

    /// 步边界收到立即插话（steer）时，先收口当前段并尝试将插话写入会话上下文；返回 `false` 表示不支持轮内注入。
    async fn finish_segment(&self, _result: &AgentRunResult) -> Result<(), AgentLoopError> {
        Ok(())
    }

    async fn on_step_inputs(&self, _inputs: &[PendingInput]) -> Result<bool, AgentLoopError> {
        Ok(false)
    }

    /// 步间消息瘦身/预算压缩钩子；返回 `Some(new_messages)` 表示结构已改写并冻结本回合前缀重拼。
    async fn before_next_step(
        &self,
        _step: u32,
        _messages: &[PromptMessage],
    ) -> Result<Option<Vec<PromptMessage>>, AgentLoopError> {
        Ok(None)
    }

    /// 死循环熔断器命中回调：`nudged_only == true` 表示首次注入纠偏提示，`false` 表示熔断收口。
    async fn on_doom_loop(
        &self,
        _step: u32,
        _nudged_only: bool,
        _reason: &str,
    ) -> Result<(), AgentLoopError> {
        Ok(())
    }

    /// 正常收口落库回调。
    async fn finish(&self, _result: &AgentRunResult) -> Result<(), AgentLoopError> {
        Ok(())
    }
}
