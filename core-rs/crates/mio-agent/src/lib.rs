use async_trait::async_trait;
use serde::{Deserialize, Serialize};
use thiserror::Error;

/// 对应现役 Kotlin `core:agent` 的回合身份。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AgentSessionInfo {
    pub session_id: String,
    pub assistant_id: String,
    pub model_wire_id: String,
    pub run_id: Option<String>,
}

/// 对应 `AgentStatus`：回合终局状态。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum AgentStatus {
    Completed,
    Aborted,
    Failed,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AgentRunResult {
    pub status: AgentStatus,
    pub steps: u32,
    pub message_id: Option<String>,
}

#[derive(Debug, Error)]
pub enum AgentError {
    #[error("agent loop not implemented yet in milestone M0")]
    NotImplemented,
    #[error("agent aborted")]
    Aborted,
    #[error("agent port error: {0}")]
    Port(String),
}

/// 对应现役 `AgentPorts`：主循环对外部世界的唯一 Trait 插座。
/// M1 将接入流式模型调用、工具执行、轮内插话（Steer）与钩子。
#[async_trait]
pub trait AgentPorts: Send + Sync {
    async fn finish(&self, result: &AgentRunResult) -> Result<(), AgentError>;
}
