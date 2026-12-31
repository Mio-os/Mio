use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

// ── Knowledge Base & RAG (aligned with core:model/Knowledge*.kt) ──────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeBase {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub embedding_model_id: String,
    #[serde(default)]
    pub rerank_model_id: String,
    #[serde(default = "default_top_k")]
    pub top_k: i32,
    #[serde(default = "default_threshold")]
    pub threshold: f32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub dimensions: Option<i32>,
    #[serde(default)]
    pub created_at: i64,
}

fn default_top_k() -> i32 {
    5
}

fn default_threshold() -> f32 {
    0.5
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum KnowledgeDocumentStatus {
    #[default]
    Pending,
    Indexing,
    Ready,
    Failed,
}

impl KnowledgeDocumentStatus {
    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Pending => "PENDING",
            Self::Indexing => "INDEXING",
            Self::Ready => "READY",
            Self::Failed => "FAILED",
        }
    }

    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "INDEXING" => Self::Indexing,
            "READY" => Self::Ready,
            "FAILED" => Self::Failed,
            _ => Self::Pending,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeDocument {
    pub id: String,
    pub kb_id: String,
    pub name: String,
    #[serde(default)]
    pub char_count: i32,
    #[serde(default)]
    pub chunk_count: i32,
    #[serde(default)]
    pub status: KnowledgeDocumentStatus,
    #[serde(default)]
    pub fail_reason: String,
    #[serde(default)]
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeSearchHit {
    pub chunk_id: String,
    pub doc_name: String,
    pub text: String,
    pub score: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct RerankHit {
    pub index: usize,
    pub relevance_score: f32,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Default)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeSearchResult {
    #[serde(default)]
    pub hits: Vec<KnowledgeSearchHit>,
    #[serde(default)]
    pub embedded_count: i32,
    #[serde(default)]
    pub candidate_count: i32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub best_score: Option<f32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeDocSourceDto {
    pub name: String,
    pub text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeUploadDto {
    pub file_name: String,
    #[serde(default = "default_text_mime")]
    pub mime: String,
    pub base64: String,
}

fn default_text_mime() -> String {
    "text/plain".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct KnowledgeSearchQueryDto {
    pub query: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IntValueDto {
    pub value: i32,
}

// ── Two-tier Memory (GLOBAL + WORKSPACE, aligned with core:model/Memory.kt) ───

pub const MEMORY_FILE_MAX_BYTES: usize = 48 * 1024;

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Hash, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum MemoryScopeType {
    Workspace,
    #[default]
    Global,
}

impl MemoryScopeType {
    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Workspace => "WORKSPACE",
            Self::Global => "GLOBAL",
        }
    }

    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "WORKSPACE" => Self::Workspace,
            _ => Self::Global,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Hash, Default)]
#[serde(rename_all = "camelCase")]
pub struct MemoryScope {
    #[serde(rename = "type")]
    pub scope_type: MemoryScopeType,
    #[serde(default)]
    pub id: String,
}

impl MemoryScope {
    pub fn global() -> Self {
        Self {
            scope_type: MemoryScopeType::Global,
            id: String::new(),
        }
    }

    pub fn workspace(workspace_id: impl Into<String>) -> Self {
        Self {
            scope_type: MemoryScopeType::Workspace,
            id: workspace_id.into(),
        }
    }

    pub fn normalized(&self) -> Self {
        match self.scope_type {
            MemoryScopeType::Global => Self::global(),
            MemoryScopeType::Workspace => Self::workspace(self.id.trim()),
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Hash, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum MemoryCategory {
    Profile,
    #[default]
    Comprehensive,
}

impl MemoryCategory {
    pub fn as_db_str(self) -> &'static str {
        match self {
            Self::Profile => "PROFILE",
            Self::Comprehensive => "COMPREHENSIVE",
        }
    }

    pub fn parse_db(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "PROFILE" => Self::Profile,
            _ => Self::Comprehensive,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct MemoryFile {
    pub category: MemoryCategory,
    pub name: String,
    pub content: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub aliases: Vec<String>,
    #[serde(default)]
    pub body: String,
    pub updated_at: i64,
    #[serde(default)]
    pub pinned: bool,
    #[serde(default)]
    pub sort_order: i32,
    #[serde(default)]
    pub version: String,
}

impl MemoryFile {
    /// 与 Kotlin `MemoryFile.versionOf` 100% 一致：SHA-256(content) 前 12 位小写 hex。
    pub fn version_of(content: &str) -> String {
        let digest = Sha256::digest(content.as_bytes());
        let mut hex = String::with_capacity(12);
        for b in &digest[..6] {
            use std::fmt::Write;
            let _ = write!(&mut hex, "{b:02x}");
        }
        hex
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(tag = "type")]
pub enum MemoryWriteResult {
    #[serde(rename = "success", rename_all = "camelCase")]
    Success { file: Option<MemoryFile> },
    #[serde(rename = "conflict", rename_all = "camelCase")]
    Conflict { current: Option<MemoryFile> },
    #[serde(rename = "rejected", rename_all = "camelCase")]
    Rejected { reason: String },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryWriteDto {
    pub scope: MemoryScope,
    pub category: MemoryCategory,
    pub name: String,
    pub content: String,
    #[serde(default)]
    pub if_version: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryReplaceDto {
    pub scope: MemoryScope,
    pub category: MemoryCategory,
    pub name: String,
    pub old_str: String,
    pub new_str: String,
    #[serde(default)]
    pub if_version: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryAppendDto {
    pub scope: MemoryScope,
    pub category: MemoryCategory,
    pub name: String,
    pub line: String,
    #[serde(default)]
    pub if_version: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryFieldsDto {
    pub scope: MemoryScope,
    pub category: MemoryCategory,
    pub name: String,
    pub new_name: String,
    pub description: String,
    #[serde(default)]
    pub aliases: Vec<String>,
    pub body: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryDeleteDto {
    pub scope: MemoryScope,
    pub category: MemoryCategory,
    pub name: String,
    #[serde(default)]
    pub if_version: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryPinDto {
    pub scope: MemoryScope,
    pub category: MemoryCategory,
    pub name: String,
    pub pinned: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryReorderDto {
    pub scope: MemoryScope,
    pub category: MemoryCategory,
    pub ordered_names: Vec<String>,
}

// ── Session JSONL Trace & Prompt Snapshot ─────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SessionEvent {
    pub seq: i64,
    pub ts: i64,
    pub session_id: String,
    #[serde(rename = "type")]
    pub event_type: String,
    #[serde(default)]
    pub payload: serde_json::Value,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PromptSnapshot {
    pub hash: String,
    pub bytes: usize,
    pub gzip: bool,
}
