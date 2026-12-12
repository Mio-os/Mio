//! 模型级思考（推理强度）配置与请求体片段渲染（1:1 对齐 JVM `ThinkingConfig.kt`）。

use crate::{ModelInfo, ModelType, Provider, ProviderType};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

pub const OPENAI_THINKING_TEMPLATE: &str = "{\n  \"reasoning_effort\": $think\n}";
pub const OPENAI_RESPONSES_THINKING_TEMPLATE: &str =
    "{\n  \"reasoning\": {\n    \"effort\": $think\n  }\n}";
pub const GOOGLE_THINKING_TEMPLATE: &str = "{\n  \"generationConfig\": {\n    \"thinkingConfig\": {\n      \"thinkingLevel\": $think,\n      \"includeThoughts\": true\n    }\n  }\n}";
pub const CLAUDE_THINKING_TEMPLATE: &str = "{\n  \"thinking\": {\n    \"type\": \"adaptive\",\n    \"display\": \"summarized\"\n  },\n  \"output_config\": {\n    \"effort\": $think\n  }\n}";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ThinkingLevel {
    pub label: String,
    #[serde(default)]
    pub value: String,
}

impl ThinkingLevel {
    pub fn new(label: impl Into<String>, value: impl Into<String>) -> Self {
        Self {
            label: label.into(),
            value: value.into(),
        }
    }

    /// 档位值 → JSON 字面量文本：空 = `null`（合并侧摘除该键），非空 = 转义后的 JSON 字符串。
    pub fn json_value_text(&self) -> String {
        let v = self.value.trim();
        if v.is_empty() {
            "null".to_string()
        } else {
            serde_json::to_string(v).unwrap_or_else(|_| "null".to_string())
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ThinkingConfig {
    #[serde(default = "default_openai_template")]
    pub template: String,
    #[serde(default = "default_openai_levels")]
    pub levels: Vec<ThinkingLevel>,
    #[serde(default)]
    pub selected_index: usize,
}

fn default_openai_template() -> String {
    OPENAI_THINKING_TEMPLATE.to_string()
}

fn default_openai_levels() -> Vec<ThinkingLevel> {
    vec![
        ThinkingLevel::new("关闭", ""),
        ThinkingLevel::new("低", "low"),
        ThinkingLevel::new("中", "medium"),
        ThinkingLevel::new("高", "high"),
    ]
}

impl Default for ThinkingConfig {
    fn default() -> Self {
        Self {
            template: default_openai_template(),
            levels: default_openai_levels(),
            selected_index: 0,
        }
    }
}

impl ThinkingConfig {
    pub fn default_for(provider_type: ProviderType) -> Self {
        match provider_type {
            ProviderType::OpenAI => Self::default(),
            ProviderType::OpenAIResponses => Self {
                template: OPENAI_RESPONSES_THINKING_TEMPLATE.to_string(),
                levels: vec![
                    ThinkingLevel::new("默认", ""),
                    ThinkingLevel::new("最小", "minimal"),
                    ThinkingLevel::new("低", "low"),
                    ThinkingLevel::new("中", "medium"),
                    ThinkingLevel::new("高", "high"),
                ],
                selected_index: 0,
            },
            ProviderType::Google => Self {
                template: GOOGLE_THINKING_TEMPLATE.to_string(),
                levels: vec![
                    ThinkingLevel::new("默认", ""),
                    ThinkingLevel::new("最小", "minimal"),
                    ThinkingLevel::new("低", "low"),
                    ThinkingLevel::new("中", "medium"),
                    ThinkingLevel::new("高", "high"),
                    ThinkingLevel::new("极高", "xhigh"),
                ],
                selected_index: 0,
            },
            ProviderType::Claude => Self {
                template: CLAUDE_THINKING_TEMPLATE.to_string(),
                levels: vec![
                    ThinkingLevel::new("默认", ""),
                    ThinkingLevel::new("低", "low"),
                    ThinkingLevel::new("中", "medium"),
                    ThinkingLevel::new("高", "high"),
                    ThinkingLevel::new("极高", "xhigh"),
                    ThinkingLevel::new("最大", "max"),
                ],
                selected_index: 0,
            },
        }
    }

    pub fn selected_level(&self) -> Option<&ThinkingLevel> {
        self.levels.get(self.selected_index)
    }

    /// 替换模板内全部 `$[A-Za-z_][A-Za-z0-9_]*` 占位符。
    pub fn render_body(&self) -> String {
        let Some(level) = self.selected_level() else {
            return self.template.clone();
        };
        let replacement = level.json_value_text();
        replace_think_placeholders(&self.template, &replacement)
    }

    /// 构建注入请求体的附加 JSON 对象；越界/非法 JSON/顶层非对象 → `None`。
    pub fn build_extra_body(&self) -> Option<Map<String, Value>> {
        self.selected_level()?;
        let rendered = self.render_body();
        match serde_json::from_str::<Value>(&rendered).ok()? {
            Value::Object(map) => Some(map),
            _ => None,
        }
    }
}

/// 解析模型级思考配置为请求附加片段：仅 `CHAT` 模型消费，未配置时回落协议默认。
pub fn resolve_model_thinking_extra_body(
    model: &ModelInfo,
    provider: &Provider,
) -> Option<Map<String, Value>> {
    if model.model_type != ModelType::Chat {
        return None;
    }
    let cfg = model
        .thinking
        .as_ref()
        .and_then(|v| serde_json::from_value::<ThinkingConfig>(v.clone()).ok())
        .unwrap_or_else(|| ThinkingConfig::default_for(provider.provider_type));
    cfg.build_extra_body()
}

fn replace_think_placeholders(template: &str, replacement: &str) -> String {
    let bytes = template.as_bytes();
    let mut out = String::with_capacity(template.len() + 16);
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'$' && i + 1 < bytes.len() && is_ident_start(bytes[i + 1]) {
            let mut j = i + 2;
            while j < bytes.len() && is_ident_continue(bytes[j]) {
                j += 1;
            }
            out.push_str(replacement);
            i = j;
        } else {
            let ch = template[i..].chars().next().unwrap();
            out.push(ch);
            i += ch.len_utf8();
        }
    }
    out
}

fn is_ident_start(b: u8) -> bool {
    b.is_ascii_alphabetic() || b == b'_'
}

fn is_ident_continue(b: u8) -> bool {
    b.is_ascii_alphanumeric() || b == b'_'
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn openai_default_level_0_renders_null_and_level_2_renders_medium() {
        let mut cfg = ThinkingConfig::default_for(ProviderType::OpenAI);
        assert_eq!(
            cfg.build_extra_body().unwrap().get("reasoning_effort"),
            Some(&Value::Null)
        );
        cfg.selected_index = 2;
        assert_eq!(
            cfg.build_extra_body().unwrap().get("reasoning_effort"),
            Some(&Value::String("medium".to_string()))
        );
    }

    #[test]
    fn google_and_claude_defaults_render_valid_nested_json() {
        let mut g = ThinkingConfig::default_for(ProviderType::Google);
        g.selected_index = 3;
        let g_obj = g.build_extra_body().unwrap();
        assert_eq!(
            g_obj["generationConfig"]["thinkingConfig"]["thinkingLevel"],
            Value::String("medium".to_string())
        );
        assert_eq!(
            g_obj["generationConfig"]["thinkingConfig"]["includeThoughts"],
            Value::Bool(true)
        );

        let mut c = ThinkingConfig::default_for(ProviderType::Claude);
        c.selected_index = 4;
        let c_obj = c.build_extra_body().unwrap();
        assert_eq!(c_obj["thinking"]["type"], Value::String("adaptive".into()));
        assert_eq!(c_obj["output_config"]["effort"], Value::String("xhigh".into()));
    }
}
