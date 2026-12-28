//! 模型级思考（推理强度）配置与请求体片段渲染（1:1 对齐 JVM `ThinkingConfig.kt`）。

use crate::{ModelInfo, ModelType, Provider, ProviderType};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

pub const OPENAI_THINKING_TEMPLATE: &str = "{\n  \"reasoning_effort\": $think\n}";
pub const OPENAI_RESPONSES_THINKING_TEMPLATE: &str =
    "{\n  \"reasoning\": {\n    \"effort\": $think\n  }\n}";
pub const GOOGLE_THINKING_TEMPLATE: &str = "{\n  \"generationConfig\": {\n    \"thinkingConfig\": {\n      \"thinkingLevel\": $think,\n      \"includeThoughts\": true\n    }\n  }\n}";
pub const GEMINI_INTERACTIONS_THINKING_TEMPLATE: &str = "{\n  \"generation_config\": {\n    \"thinking_level\": $think,\n    \"thinking_summaries\": \"auto\"\n  }\n}";
pub const CLAUDE_THINKING_TEMPLATE: &str = "{\n  \"thinking\": {\n    \"type\": \"adaptive\",\n    \"display\": \"summarized\"\n  },\n  \"output_config\": {\n    \"effort\": $think\n  }\n}";

const BUILTIN_DEFAULT_TEMPLATES_NORMALIZED: &[&str] = &[
    r#"{"reasoning_effort":$think}"#,
    r#"{"reasoning":{"effort":$think}}"#,
    r#"{"generationConfig":{"thinkingConfig":{"thinkingLevel":$think,"includeThoughts":true}}}"#,
    r#"{"generationConfig":{"thinkingConfig":{"thinkingLevel":$think}}}"#,
    r#"{"generation_config":{"thinking_level":$think,"thinking_summaries":"auto"}}"#,
    r#"{"thinking":{"type":"adaptive","display":"summarized"},"output_config":{"effort":$think}}"#,
    r#"{"thinking":{"type":"adaptive"},"output_config":{"effort":$think}}"#,
];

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

fn default_google_levels() -> Vec<ThinkingLevel> {
    vec![
        ThinkingLevel::new("默认", ""),
        ThinkingLevel::new("最小", "minimal"),
        ThinkingLevel::new("低", "low"),
        ThinkingLevel::new("中", "medium"),
        ThinkingLevel::new("高", "high"),
        ThinkingLevel::new("极高", "xhigh"),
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
                levels: default_google_levels(),
                selected_index: 0,
            },
            ProviderType::GeminiInteractions => Self {
                template: GEMINI_INTERACTIONS_THINKING_TEMPLATE.to_string(),
                levels: default_google_levels(),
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

    /// 构建注入请求体的附加 JSON 对象；
    /// - 越界 / 非法 JSON / 顶层非对象 → `None`；
    /// - 当前档位为空且模板属于内置默认（含历史旧版默认）→ 自动中性化返回 `None`，避免误注入 `includeThoughts`/`adaptive` 引发 400；
    /// - 用户自定义模板在空档位下仍按原样渲染。
    pub fn build_extra_body(&self) -> Option<Map<String, Value>> {
        let level = self.selected_level()?;
        if level.value.trim().is_empty() && is_builtin_default_template(&self.template) {
            return None;
        }
        let rendered = self.render_body();
        match serde_json::from_str::<Value>(&rendered).ok()? {
            Value::Object(map) => Some(map),
            _ => None,
        }
    }
}

/// 判定模板（归一化 JSON 外空白后）是否属于当前或历史内置默认思考模板。
pub fn is_builtin_default_template(template: &str) -> bool {
    let normalized = normalize_template_whitespace(template);
    BUILTIN_DEFAULT_TEMPLATES_NORMALIZED.contains(&normalized.as_str())
}

fn normalize_template_whitespace(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut in_string = false;
    let mut escaped = false;
    for ch in raw.chars() {
        if in_string {
            out.push(ch);
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == '"' {
                in_string = false;
            }
        } else if !ch.is_whitespace() {
            if ch == '"' {
                in_string = true;
            }
            out.push(ch);
        }
    }
    out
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
    fn openai_default_level_0_neutralizes_to_none_and_level_2_renders_medium() {
        let mut cfg = ThinkingConfig::default_for(ProviderType::OpenAI);
        assert_eq!(cfg.build_extra_body(), None);
        cfg.selected_index = 2;
        assert_eq!(
            cfg.build_extra_body().unwrap().get("reasoning_effort"),
            Some(&Value::String("medium".to_string()))
        );
    }

    #[test]
    fn google_gemini_interactions_and_claude_defaults_render_valid_nested_json() {
        let mut g = ThinkingConfig::default_for(ProviderType::Google);
        assert_eq!(g.levels.last().map(|l| l.value.as_str()), Some("xhigh"));
        assert_eq!(g.build_extra_body(), None);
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
        g.selected_index = 5;
        assert_eq!(
            g.build_extra_body().unwrap()["generationConfig"]["thinkingConfig"]["thinkingLevel"],
            Value::String("xhigh".to_string())
        );

        let mut gi = ThinkingConfig::default_for(ProviderType::GeminiInteractions);
        let gi_pairs: Vec<(&str, &str)> = gi
            .levels
            .iter()
            .map(|l| (l.label.as_str(), l.value.as_str()))
            .collect();
        assert_eq!(
            gi_pairs,
            vec![
                ("默认", ""),
                ("最小", "minimal"),
                ("低", "low"),
                ("中", "medium"),
                ("高", "high"),
                ("极高", "xhigh"),
            ]
        );
        assert_eq!(gi.build_extra_body(), None);
        gi.selected_index = 5;
        let gi_obj = gi.build_extra_body().unwrap();
        assert_eq!(
            gi_obj["generation_config"]["thinking_level"],
            Value::String("xhigh".to_string())
        );
        assert_eq!(
            gi_obj["generation_config"]["thinking_summaries"],
            Value::String("auto".to_string())
        );

        let mut c = ThinkingConfig::default_for(ProviderType::Claude);
        assert_eq!(c.build_extra_body(), None);
        c.selected_index = 4;
        let c_obj = c.build_extra_body().unwrap();
        assert_eq!(c_obj["thinking"]["type"], Value::String("adaptive".into()));
        assert_eq!(c_obj["output_config"]["effort"], Value::String("xhigh".into()));
    }

    #[test]
    fn builtin_and_legacy_defaults_neutralize_on_empty_level_while_custom_templates_preserve() {
        // 正例：所有内置与历史旧版默认模板（含不同空白/CRLF 排布）在空档位下均返回 None
        for tmpl in [
            OPENAI_THINKING_TEMPLATE,
            OPENAI_RESPONSES_THINKING_TEMPLATE,
            GOOGLE_THINKING_TEMPLATE,
            GEMINI_INTERACTIONS_THINKING_TEMPLATE,
            CLAUDE_THINKING_TEMPLATE,
            "{\r\n  \"thinking\": { \"type\": \"adaptive\" },\r\n  \"output_config\": { \"effort\": $think }\r\n}",
            "{\"generationConfig\":{\"thinkingConfig\":{\"thinkingLevel\":$think}}}",
        ] {
            assert!(is_builtin_default_template(tmpl), "expected builtin match for {tmpl}");
            let cfg = ThinkingConfig {
                template: tmpl.to_string(),
                levels: vec![ThinkingLevel::new("默认", "   "), ThinkingLevel::new("高", "high")],
                selected_index: 0,
            };
            assert_eq!(cfg.build_extra_body(), None, "expected None on empty level for {tmpl}");
        }

        // 反例：用户自定义模板在空档位下绝不可被中性化，必须正常渲染
        let custom_tmpl = "{\n  \"custom_effort\": $think,\n  \"enable_trace\": true\n}";
        assert!(!is_builtin_default_template(custom_tmpl));
        let custom_cfg = ThinkingConfig {
            template: custom_tmpl.to_string(),
            levels: vec![ThinkingLevel::new("默认", ""), ThinkingLevel::new("高", "high")],
            selected_index: 0,
        };
        let rendered = custom_cfg.build_extra_body().expect("custom template must still render");
        assert_eq!(rendered.get("custom_effort"), Some(&Value::Null));
        assert_eq!(rendered.get("enable_trace"), Some(&Value::Bool(true)));
    }
}
