use serde::{Deserialize, Serialize};

pub const DEFAULT_ASSISTANT_ID: &str = "a1";

pub const BUILTIN_PRESET_ID: &str = "builtin_default";
pub const ZCODE_PRESET_ID: &str = "builtin_zcode";
pub const MEMORY_PRESET_ID: &str = "builtin_memory";

/// 全局未分组显示正则的统一逻辑分组标识（跨 Rust / Kotlin / Desktop 线缆唯一真值）。
pub const UNGROUPED_REGEX_GROUP_ID: &str = "__UNGROUPED__";

pub const BUILTIN_PRESET_IDS: &[&str] = &[
    BUILTIN_PRESET_ID,
    ZCODE_PRESET_ID,
    MEMORY_PRESET_ID,
];

pub fn is_builtin_preset_id(id: &str) -> bool {
    BUILTIN_PRESET_IDS.contains(&id)
}

/// ST 预设（提示词组装管线的唯一显式配方）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct TavernPreset {
    #[serde(default)]
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub squash_system_messages: bool,
    #[serde(default)]
    pub entries: Vec<PresetEntry>,
}

/// 预设单条目（对齐 Kotlin `PresetEntry`）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PresetEntry {
    pub entry_index: i32,
    pub identifier: String,
    #[serde(default)]
    pub name: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default = "default_system_role")]
    pub role: String,
    #[serde(default)]
    pub content: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub injection_position: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub injection_depth: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub injection_order: Option<i32>,
    #[serde(default)]
    pub system_prompt: bool,
    #[serde(default)]
    pub marker: bool,
    #[serde(default)]
    pub forbid_overrides: bool,
    #[serde(default = "default_true")]
    pub mounted: bool,
}

fn default_true() -> bool {
    true
}

fn default_system_role() -> String {
    "system".to_string()
}

/// 纯显示正则作用域。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RegexScope {
    #[default]
    Global,
    Scoped,
}

impl RegexScope {
    pub fn from_code(code: i32) -> Self {
        if code == 1 {
            Self::Scoped
        } else {
            Self::Global
        }
    }

    pub fn code(self) -> i32 {
        match self {
            Self::Global => 0,
            Self::Scoped => 1,
        }
    }
}

/// 纯显示正则生效位置（绝不改发包提示词与落库原文）。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Hash)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RegexPlacement {
    UserInput,
    AiOutput,
    Reasoning,
}

impl RegexPlacement {
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            1 => Some(Self::UserInput),
            2 => Some(Self::AiOutput),
            6 => Some(Self::Reasoning),
            _ => None,
        }
    }

    pub fn code(self) -> i32 {
        match self {
            Self::UserInput => 1,
            Self::AiOutput => 2,
            Self::Reasoning => 6,
        }
    }

    pub fn display_name(self) -> &'static str {
        match self {
            Self::UserInput => "用户输入",
            Self::AiOutput => "AI输出",
            Self::Reasoning => "推理块",
        }
    }
}

/// 正则分组（带脚本计数）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct RegexGroup {
    pub id: String,
    pub name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub owner_assistant_id: Option<String>,
    #[serde(default)]
    pub script_count: i32,
}

/// 纯显示正则脚本（对齐 Kotlin `RegexScript`）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct RegexScript {
    #[serde(default)]
    pub id: String,
    pub name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub owner_assistant_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub group_id: Option<String>,
    #[serde(default)]
    pub scope: RegexScope,
    pub find_regex: String,
    #[serde(default)]
    pub replace_string: String,
    #[serde(default)]
    pub trim_strings: Vec<String>,
    #[serde(default)]
    pub placement: Vec<RegexPlacement>,
    #[serde(default)]
    pub disabled: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub min_depth: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_depth: Option<i32>,
    #[serde(default = "default_sort_order")]
    pub sort_order: i32,
}

fn default_sort_order() -> i32 {
    -1
}
