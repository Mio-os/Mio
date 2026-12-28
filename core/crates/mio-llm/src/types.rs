use mio_model::{DialectProfile, NativeWebSearch, Provider, ProviderType, VideoInputFormat};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use std::collections::BTreeMap;
use thiserror::Error;

/// 模型单轮输出块类型，用于 Claude 等严守块序协议的原样回放。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum BlockKind {
    Native,
    Text,
    Tool,
}

/// 协议专有块（如 Claude thinking 签名块 / OpenAI Responses 加密推理块），仅用于原样回传。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct NativeBlock {
    pub protocol: ProviderType,
    pub payload: Map<String, Value>,
}

/// 提供给模型的工具定义。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ToolDefinition {
    pub name: String,
    pub description: String,
    pub input_schema: Value,
}

/// 模型发起的单次工具调用（流尾整批校验通过后才交付执行）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ToolCall {
    pub id: String,
    pub name: String,
    pub arguments: Map<String, Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub thought_signature: Option<String>,
}

/// 提示词消息中携带的图片附件（支持 URL、`data:` URI 或已编码 Base64）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PromptImage {
    pub url: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mime_type: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub base64_data: Option<String>,
}

/// 提示词消息中携带的视频附件（MP4 本地路径或 file:// URI）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PromptVideo {
    pub url: String,
    pub mime: String,
}

/// 送往大模型的扁平化单条提示词消息。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Default)]
#[serde(rename_all = "camelCase")]
pub struct PromptMessage {
    pub role: String,
    #[serde(default)]
    pub texts: Vec<String>,
    #[serde(default)]
    pub images: Vec<PromptImage>,
    #[serde(default)]
    pub videos: Vec<PromptVideo>,
    #[serde(default)]
    pub tool_calls: Vec<ToolCall>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tool_call_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tool_name: Option<String>,
    #[serde(default)]
    pub reasoning: String,
    #[serde(default)]
    pub native_blocks: Vec<NativeBlock>,
    #[serde(default)]
    pub block_order: Vec<BlockKind>,
}

impl PromptMessage {
    pub fn text(role: impl Into<String>, content: impl Into<String>) -> Self {
        Self {
            role: role.into(),
            texts: vec![content.into()],
            ..Self::default()
        }
    }

    pub fn tool_result(
        tool_call_id: impl Into<String>,
        tool_name: impl Into<String>,
        content: impl Into<String>,
    ) -> Self {
        Self {
            role: "tool".to_string(),
            texts: vec![content.into()],
            tool_call_id: Some(tool_call_id.into()),
            tool_name: Some(tool_name.into()),
            ..Self::default()
        }
    }
}

/// 服务商原始上报的 Token 计数；Claude 基本输入不含缓存，需在合并分帧后再计算总输入。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct ReportedTokens {
    pub input: Option<i64>,
    pub output: Option<i64>,
    pub read: Option<i64>,
    pub write: Option<i64>,
    #[serde(default)]
    pub exclusive_input: bool,
}

impl ReportedTokens {
    pub fn total_input(&self) -> Option<i64> {
        self.input.map(|inp| {
            if self.exclusive_input {
                inp + self.read.unwrap_or(0) + self.write.unwrap_or(0)
            } else {
                inp
            }
        })
    }

    pub fn merge(&self, next: ReportedTokens) -> ReportedTokens {
        ReportedTokens {
            input: next.input.or(self.input),
            output: next.output.or(self.output),
            read: next.read.or(self.read),
            write: next.write.or(self.write),
            exclusive_input: self.exclusive_input || next.exclusive_input,
        }
    }

    pub fn to_usage(self) -> TokenUsage {
        TokenUsage {
            prompt_tokens: self.total_input().unwrap_or(0),
            cached_tokens: self.read.unwrap_or(0),
            completion_tokens: self.output.unwrap_or(0),
            reported: Some(self),
        }
    }
}

/// 归一化后的单轮 Token 用量统计。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct TokenUsage {
    pub prompt_tokens: i64,
    pub cached_tokens: i64,
    pub completion_tokens: i64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reported: Option<ReportedTokens>,
}

/// 服务端状态链续传锚点（供 OpenAI Responses `previous_response_id` / Gemini Interactions `previous_interaction_id` 使用）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ServerStateResume {
    pub previous_id: String,
    pub ancestor_hash: String,
}

fn default_stream_true() -> bool {
    true
}

/// 单次模型流式补全请求。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChatStreamRequest {
    pub messages: Vec<PromptMessage>,
    pub model_id: String,
    pub provider: Provider,
    #[serde(default)]
    pub max_tokens: Option<i32>,
    #[serde(default)]
    pub tools: Vec<ToolDefinition>,
    #[serde(default)]
    pub temperature: Option<f32>,
    #[serde(default)]
    pub top_p: Option<f32>,
    /// 附加请求体片段（`null` 表示摘除键，递归清理；骨架键自动剥离）。
    #[serde(default)]
    pub extra_body: Option<Map<String, Value>>,
    /// 请求级额外 HTTP 头。
    #[serde(default)]
    pub extra_headers: BTreeMap<String, String>,
    /// 视频内联输入格式（按模型 `capabilityConfig` 与渠道能力解析）。
    #[serde(default)]
    pub video_input_format: Option<VideoInputFormat>,
    /// 原生联网搜索通道（OpenAI Responses / Gemini / Claude）。
    #[serde(default)]
    pub native_web_search: Option<NativeWebSearch>,
    /// 软着陆禁调标志：保留 `tools` 声明不动以保护 KV-Cache 且兼容 Claude 历史 `tool_use` 校验，
    /// 由各协议分别下发 `tool_choice: none` / `functionCallingConfig.mode = NONE`。
    #[serde(default)]
    pub disable_tool_calls: bool,
    /// 是否请求流式输出（默认 `true`）。
    #[serde(default = "default_stream_true")]
    pub stream: bool,
    /// 已解析的 4 级合并协议方言配置；缺失时运行时按 `DialectProfile::resolve(&provider, "")` 兜底。
    #[serde(default)]
    pub resolved_profile: Option<DialectProfile>,
    /// 可选服务端状态链续传锚点。
    #[serde(default)]
    pub server_state_resume: Option<ServerStateResume>,
}

impl Default for ChatStreamRequest {
    fn default() -> Self {
        Self {
            messages: Vec::new(),
            model_id: String::new(),
            provider: Provider::default(),
            max_tokens: None,
            tools: Vec::new(),
            temperature: None,
            top_p: None,
            extra_body: None,
            extra_headers: BTreeMap::new(),
            video_input_format: None,
            native_web_search: None,
            disable_tool_calls: false,
            stream: true,
            resolved_profile: None,
            server_state_resume: None,
        }
    }
}

impl ChatStreamRequest {
    /// 获取本次请求生效的方言配置：优先使用上层预解析结果，否则按 Provider 兜底解析。
    pub fn effective_profile(&self) -> DialectProfile {
        self.resolved_profile
            .clone()
            .unwrap_or_else(|| DialectProfile::resolve(&self.provider, ""))
    }
}

/// 通用流式补全事件（五协议归一化输出）。
#[derive(Debug, Clone, PartialEq)]
pub enum ChatStreamEvent {
    ThinkingDelta(String),
    TextDelta(String),
    ToolCallStart {
        index: i32,
        id: Option<String>,
        name: String,
    },
    ToolCallArgsDelta {
        index: i32,
        id: Option<String>,
        delta: String,
    },
    ToolCalls(Vec<ToolCall>),
    ContentOrder(Vec<BlockKind>),
    NativeBlockReceived(NativeBlock),
    /// 原生联网搜索进度与引用更新（Claude `web_search` / Gemini `groundingMetadata` / OpenAI Responses `web_search_call`）。
    SearchUpdate(Value),
    Done {
        usage: Option<TokenUsage>,
        paused: bool,
    },
    Failed {
        message: String,
        status_code: Option<u16>,
        retry_after_ms: Option<u64>,
    },
}

impl ChatStreamEvent {
    pub fn done() -> Self {
        Self::Done {
            usage: None,
            paused: false,
        }
    }

    pub fn failed(message: impl Into<String>) -> Self {
        Self::Failed {
            message: message.into(),
            status_code: None,
            retry_after_ms: None,
        }
    }

    /// 是否已经向调用方产出过可见内容或工具调用（用于决定瞬断后能否静默重试）。
    pub fn is_emitted_content(&self) -> bool {
        matches!(
            self,
            Self::ThinkingDelta(_)
                | Self::TextDelta(_)
                | Self::ToolCallStart { .. }
                | Self::ToolCallArgsDelta { .. }
                | Self::ToolCalls(_)
        )
    }
}

/// LLM 网络与协议错误分类（供 `retry` 模块判断是否重试及展示中文提示）。
#[derive(Debug, Clone, Error)]
pub enum LlmError {
    #[error("{message}")]
    HttpStatus {
        status_code: u16,
        message: String,
        retry_after_ms: Option<u64>,
        should_retry: Option<bool>,
        body: Option<String>,
    },
    #[error("Base URL 格式无效：{0}")]
    InvalidUrl(String),
    #[error("请求超时：{0}")]
    Timeout(String),
    #[error("无法连接服务器：{0}")]
    Connect(String),
    #[error("网络断开：{0}")]
    Network(String),
    #[error("请求已取消")]
    Cancelled,
    #[error("不支持的传输模式: {0}")]
    UnsupportedTransport(String),
    #[error("{0}")]
    Protocol(String),
}
