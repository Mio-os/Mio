use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeMap;

// ── MCP Prompts, Resources & Skills over MCP (SEP-2640) 扩展 DTO ──────────────

/// MCP 官方 Skills 扩展能力 ID（SEP-2640）。
pub const MCP_SKILLS_EXTENSION_ID: &str = "io.modelcontextprotocol/skills";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpSkillFileEntryDto {
    pub path: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sha256: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub size: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mime_type: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct McpSkillEntryDto {
    pub uri: String,
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub frontmatter: Value,
    #[serde(default)]
    pub files: Vec<McpSkillFileEntryDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct McpSkillListResultDto {
    #[serde(default)]
    pub skills: Vec<McpSkillEntryDto>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub next_cursor: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpListSkillsRequestDto {
    pub server: crate::McpServer,
    #[serde(default)]
    pub cursor: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpGetSkillRequestDto {
    pub server: crate::McpServer,
    pub uri: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpReadDirectoryRequestDto {
    pub server: crate::McpServer,
    pub uri: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpDirectoryEntryDto {
    pub uri: String,
    pub name: String,
    #[serde(default)]
    pub is_directory: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub size: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mime_type: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpReadSkillFileRequestDto {
    pub server: crate::McpServer,
    pub uri: String,
    #[serde(default)]
    pub expected_sha256: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpReadSkillFileResponseDto {
    pub uri: String,
    pub text: String,
    pub sha256: String,
    pub verified: bool,
}

/// 统一渐进式技能目录项（覆盖内置 25 组 `builtin` + 本地 `local` + Agent Plugin `plugin` + 远端 SEP-2640 `mcp`）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UnifiedSkillItemDto {
    pub uri: String,
    pub source: String,
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub group_or_server: Option<String>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub tool_names: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpPromptArgumentDto {
    pub name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default)]
    pub required: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpPromptDto {
    pub name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default)]
    pub arguments: Vec<McpPromptArgumentDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpGetPromptRequestDto {
    pub server: crate::McpServer,
    pub name: String,
    #[serde(default)]
    pub arguments: BTreeMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpPromptMessageDto {
    pub role: String,
    pub content: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpGetPromptResultDto {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default)]
    pub messages: Vec<McpPromptMessageDto>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct McpResourceEntryDto {
    pub uri: String,
    pub name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mime_type: Option<String>,
}

// ── Shadow-Git 回合级工作区代码快照 DTO ────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceCheckpointDto {
    pub id: String,
    pub session_id: String,
    pub workspace_id: String,
    pub workspace_root: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub run_id: Option<String>,
    pub step: u32,
    pub trigger_tool: String,
    pub label: String,
    pub commit_hash: String,
    pub tree_hash: String,
    pub file_count: usize,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct RestoreCheckpointResponseDto {
    pub restored_checkpoint_id: String,
    pub safety_checkpoint_id: String,
    pub restored_files: usize,
    pub removed_files: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ProjectSkillStatusDto {
    pub name: String,
    pub rel_path: String,
    pub dir_rel_path: String,
    pub description: String,
    pub trusted: bool,
    pub tampered: bool,
    pub sha256: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub trusted_sha256: Option<String>,
    #[serde(default)]
    pub allowed_tools: Vec<String>,
    #[serde(default)]
    pub auxiliary_files: Vec<String>,
    pub size_bytes: u64,
    pub content_preview: String,
    pub content_truncated: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn project_skill_status_dto_serializes_camel_case() {
        let dto = ProjectSkillStatusDto {
            name: "demo".into(),
            rel_path: ".agents/skills/demo/SKILL.md".into(),
            dir_rel_path: ".agents/skills/demo".into(),
            description: "Demo skill".into(),
            trusted: false,
            tampered: true,
            sha256: "abc".into(),
            trusted_sha256: None,
            allowed_tools: vec!["memory_read".into()],
            auxiliary_files: vec!["references/api.md".into()],
            size_bytes: 42,
            content_preview: "preview".into(),
            content_truncated: true,
        };
        let v = serde_json::to_value(&dto).unwrap();
        assert_eq!(v["relPath"], ".agents/skills/demo/SKILL.md");
        assert_eq!(v["dirRelPath"], ".agents/skills/demo");
        assert_eq!(v["allowedTools"], serde_json::json!(["memory_read"]));
        assert_eq!(v["auxiliaryFiles"], serde_json::json!(["references/api.md"]));
        assert_eq!(v["sizeBytes"], 42);
        assert_eq!(v["contentPreview"], "preview");
        assert_eq!(v["contentTruncated"], true);
        assert!(v.get("trustedSha256").is_none());
        let rt: ProjectSkillStatusDto = serde_json::from_value(v).unwrap();
        assert_eq!(rt, dto);
    }
}
