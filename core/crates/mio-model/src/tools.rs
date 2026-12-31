use serde::{Deserialize, Serialize};

/// 会话三档权限（只收不放：PLAN < GUARDED < FULL）。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, PartialOrd, Ord, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum SessionPermission {
    Plan,
    #[default]
    Guarded,
    Full,
}

impl SessionPermission {
    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "PLAN" => Self::Plan,
            "FULL" => Self::Full,
            _ => Self::Guarded,
        }
    }

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Plan => "PLAN",
            Self::Guarded => "GUARDED",
            Self::Full => "FULL",
        }
    }
}

/// 工具访问风险等级。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ToolAccess {
    Read,
    Write,
    Change,
    Shell,
    Native,
    AlwaysAsk,
    #[default]
    Unknown,
}

/// 工具并发执行模式（1:1 对齐 JVM `ToolExecutionMode`）：
/// - `Auto`：仅当 `access == ToolAccess::Read` 时解析为 `Parallel`，其余一律 `Exclusive`（fail-closed）；
/// - `Parallel`：显式允许并发；
/// - `Exclusive`：必须独占串行，作为工具批内的串行屏障。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ToolExecutionMode {
    #[default]
    Auto,
    Parallel,
    Exclusive,
}

impl ToolExecutionMode {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Auto => "AUTO",
            Self::Parallel => "PARALLEL",
            Self::Exclusive => "EXCLUSIVE",
        }
    }

    /// 将 `Auto` 按工具访问等级折叠为生效模式（对齐 JVM `ToolDefinition.effectiveExecutionMode()`）。
    pub fn effective(self, access: ToolAccess) -> Self {
        match self {
            Self::Auto => {
                if access == ToolAccess::Read {
                    Self::Parallel
                } else {
                    Self::Exclusive
                }
            }
            Self::Parallel => Self::Parallel,
            Self::Exclusive => Self::Exclusive,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct SessionPermissionState {
    #[serde(default)]
    pub mode: SessionPermission,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub challenge_id: Option<String>,
    #[serde(default)]
    pub stopping: bool,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TodoStatus {
    #[default]
    Pending,
    InProgress,
    Completed,
    Skipped,
    Failed,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TodoPriority {
    High,
    #[default]
    Medium,
    Low,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct TodoItem {
    pub text: String,
    #[serde(default)]
    pub status: TodoStatus,
    #[serde(default)]
    pub priority: TodoPriority,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ApprovalRememberOptionDto {
    pub pattern: String,
    pub label: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ToolApprovalDto {
    pub id: String,
    pub session_id: String,
    pub tool_name: String,
    pub display_text: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub remember_option: Option<ApprovalRememberOptionDto>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub risk_warning: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct QuestionOptionDto {
    pub label: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PendingQuestionDto {
    pub id: String,
    pub question: String,
    #[serde(default)]
    pub options: Vec<QuestionOptionDto>,
    #[serde(default)]
    pub multi_select: bool,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub header: Option<String>,
    #[serde(default)]
    pub session_id: String,
    #[serde(default)]
    pub root_session_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ApprovalResolveDto {
    pub session_id: String,
    pub allow: bool,
    #[serde(default)]
    pub remember_pattern: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QuestionAnswerDto {
    pub session_id: String,
    pub answer: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PermissionChangeRequestDto {
    pub mode: SessionPermission,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PermissionChallengeDto {
    pub challenge_id: String,
}

/// MCP 服务器传输协议。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum McpTransport {
    #[default]
    Http,
    Sse,
    Stdio,
}

impl McpTransport {
    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "STDIO" => Self::Stdio,
            "SSE" => Self::Sse,
            _ => Self::Http,
        }
    }

    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Http => "HTTP",
            Self::Sse => "SSE",
            Self::Stdio => "STDIO",
        }
    }
}

/// MCP 服务器配置（对齐 Kotlin `McpServer`）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpServer {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub transport: McpTransport,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub command: String,
    #[serde(default)]
    pub args: Vec<String>,
    #[serde(default)]
    pub headers_json: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

fn default_true() -> bool {
    true
}

/// 工作区元数据（指向宿主机真实目录，删记录绝不删磁盘目录）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Workspace {
    pub id: String,
    pub name: String,
    pub path: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateWorkspaceDto {
    pub name: String,
    pub path: String,
}

/// 技能目录摘要（严格对齐 JVM `SkillSummary` 5 字段）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SkillSummary {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub file_count: i32,
    #[serde(default)]
    pub has_skill_md: bool,
    #[serde(default)]
    pub last_modified_millis: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SkillFileEntry {
    pub rel_path: String,
    pub name: String,
    pub is_dir: bool,
    #[serde(default)]
    pub size_bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BundledSkillDto {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub source_label: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SkillPathDto {
    pub rel_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SkillListDto {
    pub summaries: Vec<SkillSummary>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SkillTextWriteDto {
    pub rel_path: String,
    pub content: String,
}

// ── Dynamic Tool Catalog & Platform Capabilities ──────────────────────────────

/// MCP Apps UI 元数据（对齐 JVM `McpAppUiMeta`）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct McpAppUiMeta {
    #[serde(default)]
    pub resource_uri: String,
    #[serde(default)]
    pub visibility: Vec<String>,
    #[serde(default)]
    pub title: String,
}

/// 工具目录条目（严格对齐 JVM `ToolDefinitionDto` 12 字段）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct ToolDefinitionDto {
    pub name: String,
    pub description: String,
    pub input_schema: serde_json::Map<String, serde_json::Value>,
    #[serde(default = "default_local_source")]
    pub source: String,
    #[serde(default)]
    pub group: String,
    #[serde(default = "default_approval_allow")]
    pub approval: String,
    #[serde(default)]
    pub access: ToolAccess,
    #[serde(default = "default_execution_mode_auto")]
    pub execution_mode: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub timeout_ms: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mcp_ui: Option<McpAppUiMeta>,
    #[serde(default)]
    pub requires_interaction_host: bool,
    #[serde(default)]
    pub hidden_from_model_catalog: bool,
}

fn default_local_source() -> String {
    "LOCAL".to_string()
}

fn default_approval_allow() -> String {
    "ALLOW".to_string()
}

fn default_execution_mode_auto() -> String {
    "AUTO".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ToolDescriptionOverrideDto {
    pub tool_name: String,
    pub description: String,
}

// ── Web Search & Web Grab (1:1 aligned with JVM `WebSearch.kt`) ───────────────

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum WebSearchEngine {
    #[default]
    Zhipu,
    Brave,
    Exa,
    Deepseek,
    Searxng,
}

impl WebSearchEngine {
    pub fn label(self) -> &'static str {
        match self {
            Self::Zhipu => "智谱",
            Self::Brave => "Brave",
            Self::Exa => "Exa",
            Self::Deepseek => "DeepSeek",
            Self::Searxng => "SearXNG",
        }
    }
}

/// 联网搜索动态工具名格式校验（1:1 对齐 Kotlin `WebSearchToolNamePattern`：`^[A-Za-z][A-Za-z0-9_-]{0,63}$`）。
pub fn is_valid_web_search_tool_name(name: &str) -> bool {
    let bytes = name.as_bytes();
    if bytes.is_empty() || bytes.len() > 64 {
        return false;
    }
    bytes[0].is_ascii_alphabetic()
        && bytes[1..]
            .iter()
            .all(|b| b.is_ascii_alphanumeric() || *b == b'_' || *b == b'-')
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchConnection {
    #[serde(default)]
    pub engine: WebSearchEngine,
    #[serde(default)]
    pub api_key: String,
    #[serde(default)]
    pub instance_url: String,
    #[serde(default = "default_zhipu_engine")]
    pub zhipu_engine: String,
}

fn default_zhipu_engine() -> String {
    "search_pro".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchService {
    pub id: String,
    pub tool_name: String,
    pub display_name: String,
    pub connection: WebSearchConnection,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

impl WebSearchService {
    /// 生成动态注册时的默认工具描述（1:1 对齐 Kotlin `WebSearchService.toolDescription()`）。
    pub fn tool_description(&self) -> String {
        let summary = if self.description.trim().is_empty() {
            "搜索公开网页，返回标题、链接、摘要和可用的发布日期。"
        } else {
            self.description.trim()
        };
        let label_name = if self.display_name.trim().is_empty() {
            self.tool_name.trim()
        } else {
            self.display_name.trim()
        };
        format!(
            "{label_name}（{}）：{summary}",
            self.connection.engine.label()
        )
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchSettings {
    #[serde(default)]
    pub services: Vec<WebSearchService>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchSaveDto {
    pub service: WebSearchService,
    #[serde(default)]
    pub creating: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchToggleDto {
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchExecuteDto {
    pub connection: WebSearchConnection,
    pub query: String,
    #[serde(default = "default_search_limit")]
    pub limit: usize,
}

fn default_search_limit() -> usize {
    5
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchHit {
    pub title: String,
    pub url: String,
    #[serde(default)]
    pub snippet: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub published_at: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchQueryResult {
    pub query: String,
    #[serde(default)]
    pub results: Vec<WebSearchHit>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}
