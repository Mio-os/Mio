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

/// 技能目录摘要（对齐 `SkillSummary`）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SkillSummary {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub path: String,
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

/// 工具目录条目（供 `/api/v1/tools/catalog` 动态向各端 UI 自报家门）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ToolCatalogEntryDto {
    pub name: String,
    pub display_name: String,
    pub description: String,
    pub group_id: String,
    pub group_title: String,
    pub access: ToolAccess,
    #[serde(default)]
    pub always_on: bool,
    #[serde(default = "default_builtin_source")]
    pub source: String,
}

fn default_builtin_source() -> String {
    "builtin".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ToolDescriptionOverrideDto {
    pub tool_name: String,
    pub description: String,
}

// ── Web Search & Web Grab ─────────────────────────────────────────────────────

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum WebSearchEngine {
    #[default]
    Tavily,
    Brave,
    Google,
    Searxng,
    Exa,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchServiceConfig {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub engine: WebSearchEngine,
    #[serde(default)]
    pub base_url: String,
    #[serde(default)]
    pub api_key: String,
    /// Google Custom Search 所需的 `cx` 搜索引擎 ID（其余引擎留空）。
    #[serde(default)]
    pub search_engine_id: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchSettingsDto {
    #[serde(default)]
    pub services: Vec<WebSearchServiceConfig>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchSaveDto {
    pub service: WebSearchServiceConfig,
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
    #[serde(default)]
    pub service_id: Option<String>,
    pub query: String,
    #[serde(default = "default_search_limit")]
    pub limit: usize,
}

fn default_search_limit() -> usize {
    5
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchHitDto {
    pub title: String,
    pub url: String,
    #[serde(default)]
    pub snippet: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WebSearchResultDto {
    pub engine: String,
    pub query: String,
    #[serde(default)]
    pub hits: Vec<WebSearchHitDto>,
}
