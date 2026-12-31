//! 编译期离线单源提供商目录加载器（`docs/specs/provider_catalog.json` via `include_str!`）。
//!
//! 关键工程约束：
//! 1. 零运行时联网拉取：全部协议元数据、方言预设、模板、官方视频渠道、联网搜索规则、
//!    建议性模型能力与非对称嵌入规则均由编译期 `include_str!` + `OnceLock` 加载；
//! 2. 所有内部反序列化结构体保持模块私有（不标 `pub`），避免污染 `mio-model` 线协议 DTO 覆盖表；
//! 3. 建议性能力查询严格执行「精确匹配 -> 边界安全最长前缀 -> Day-0 未知模型安全兜底」，永不 panic。

use crate::{
    builtin_dialect_preset, validate_strict_dialect_patch_json, ProtocolDialectPatch, Provider,
    ProviderKind, ProviderType, BUILTIN_DIALECT_PRESET_IDS,
};
use serde::Deserialize;
use std::collections::{BTreeMap, BTreeSet};
use std::sync::OnceLock;

const EMBEDDED_PROVIDER_CATALOG_JSON: &str =
    include_str!("../../../../docs/specs/provider_catalog.json");

static CATALOG: OnceLock<ProviderCatalog> = OnceLock::new();

/// `(label, default_base_url, default_path, default_preset_id)`
pub type ProtocolMetaTuple = (&'static str, &'static str, &'static str, &'static str);

/// `(id, label, name, provider_type, base_url, path, preset_id)`
pub type ProviderTemplateTuple = (
    &'static str,
    &'static str,
    &'static str,
    ProviderType,
    &'static str,
    &'static str,
    &'static str,
);

/// `(matched_pattern, gemini_generation, claude_thinking_class, supports_in_memory_cache_retention, recommended_preset_id)`
pub type AdvisoryCapabilityTuple = (
    Option<&'static str>,
    Option<&'static str>,
    Option<&'static str>,
    bool,
    &'static str,
);

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ProviderCatalog {
    schema_version: u32,
    protocol_meta: BTreeMap<String, ProtocolMetaEntry>,
    dialect_presets: Vec<DialectPresetEntry>,
    provider_templates: Vec<ProviderTemplateEntry>,
    bootstrap_seeds: Vec<BootstrapSeedEntry>,
    official_video_channels: OfficialVideoChannels,
    video_model_rules: VideoModelRules,
    native_search_rules: NativeSearchRules,
    model_capabilities: Vec<ModelCapabilityEntry>,
    embedding_asymmetric_rules: EmbeddingAsymmetricRules,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ProtocolMetaEntry {
    label: String,
    default_base_url: String,
    default_path: String,
    default_preset_id: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DialectPresetEntry {
    id: String,
    label: String,
    description: String,
    protocol: ProviderType,
    patch: ProtocolDialectPatch,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ProviderTemplateEntry {
    id: String,
    label: String,
    name: String,
    #[serde(rename = "type")]
    provider_type: ProviderType,
    base_url: String,
    #[serde(default)]
    path: String,
    icon_name: String,
    preset_id: String,
    #[serde(default)]
    video_channel: Option<String>,
    #[serde(default)]
    bootstrap_seed: bool,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct BootstrapSeedEntry {
    id: String,
    name: String,
    #[serde(rename = "type")]
    provider_type: ProviderType,
    template_id: String,
    enabled: bool,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct OfficialVideoChannels {
    dashscope: VideoChannelEntry,
    ark: VideoChannelEntry,
    openai_excluded_hosts: Vec<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct VideoChannelEntry {
    title: String,
    base_url: String,
    chat_completions_path: String,
    hosts: Vec<String>,
    #[serde(default)]
    workspace_host_suffixes: Vec<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct VideoModelRules {
    dashscope: VideoModelRule,
    ark: VideoModelRule,
    gemini: VideoModelRule,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct VideoModelRule {
    exact: Vec<String>,
    prefixes: Vec<String>,
    #[serde(default)]
    exclude_contains: Vec<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct NativeSearchRules {
    openai_responses: OpenAiSearchRules,
    gemini: GeminiSearchRules,
    claude: ClaudeSearchRules,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct OpenAiSearchRules {
    exact: Vec<String>,
    exclude_exact: Vec<String>,
    codename_prefixes: Vec<String>,
    codenames: Vec<String>,
    versioned_prefix: String,
    exact_versions: Vec<String>,
    minor_version_prefixes: Vec<String>,
    tier_suffixes: Vec<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct GeminiSearchRules {
    strip_prefix: String,
    fixed_families: Vec<GeminiFamilyRule>,
    minor_versioned_families: Vec<GeminiFamilyRule>,
    search_allows_tools_prefixes: Vec<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct GeminiFamilyRule {
    #[serde(alias = "majorPrefix")]
    prefix: String,
    variants: Vec<String>,
    allow_optional_preview_suffix: bool,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ClaudeSearchRules {
    exact: Vec<String>,
    family_prefix: String,
    families: Vec<String>,
    major_versions: Vec<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ModelCapabilityEntry {
    match_kind: String,
    pattern: String,
    protocols: Vec<ProviderType>,
    gemini_generation: Option<String>,
    claude_thinking_class: Option<String>,
    supports_in_memory_cache_retention: bool,
    recommended_preset_id: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct EmbeddingAsymmetricRules {
    host_contains: Vec<String>,
    model_prefixes: Vec<String>,
    model_contains: Vec<String>,
}

fn provider_catalog() -> &'static ProviderCatalog {
    CATALOG.get_or_init(|| {
        serde_json::from_str::<ProviderCatalog>(EMBEDDED_PROVIDER_CATALOG_JSON)
            .expect("embedded docs/specs/provider_catalog.json must be valid JSON")
    })
}

fn protocol_meta_entry(provider_type: ProviderType) -> &'static ProtocolMetaEntry {
    provider_catalog()
        .protocol_meta
        .get(provider_type.as_db_str())
        .expect("embedded provider_catalog.json must define all 5 ProviderType entries")
}

pub fn provider_catalog_schema_version() -> u32 {
    provider_catalog().schema_version
}

pub fn protocol_label(provider_type: ProviderType) -> &'static str {
    &protocol_meta_entry(provider_type).label
}

pub fn protocol_default_base_url(provider_type: ProviderType) -> &'static str {
    &protocol_meta_entry(provider_type).default_base_url
}

pub fn protocol_default_path(provider_type: ProviderType) -> &'static str {
    &protocol_meta_entry(provider_type).default_path
}

pub fn protocol_default_preset_id(provider_type: ProviderType) -> &'static str {
    &protocol_meta_entry(provider_type).default_preset_id
}

pub fn protocol_meta(provider_type: ProviderType) -> ProtocolMetaTuple {
    let e = protocol_meta_entry(provider_type);
    (&e.label, &e.default_base_url, &e.default_path, &e.default_preset_id)
}

pub fn dialect_preset_ids() -> Vec<&'static str> {
    provider_catalog().dialect_presets.iter().map(|p| p.id.as_str()).collect()
}

pub fn dialect_preset_patch(preset_id: &str) -> Option<ProtocolDialectPatch> {
    provider_catalog().dialect_presets.iter().find(|p| p.id == preset_id).map(|p| p.patch.clone())
}

pub fn dialect_preset_info(preset_id: &str) -> Option<(&'static str, &'static str, ProviderType)> {
    provider_catalog()
        .dialect_presets
        .iter()
        .find(|p| p.id == preset_id)
        .map(|p| (p.label.as_str(), p.description.as_str(), p.protocol))
}

pub fn provider_templates() -> Vec<ProviderTemplateTuple> {
    provider_catalog()
        .provider_templates
        .iter()
        .map(|t| (t.id.as_str(), t.label.as_str(), t.name.as_str(), t.provider_type, t.base_url.as_str(), t.path.as_str(), t.preset_id.as_str()))
        .collect()
}

pub fn find_provider_template_base_url(template_id: &str) -> Option<&'static str> {
    provider_catalog().provider_templates.iter().find(|t| t.id == template_id).map(|t| t.base_url.as_str())
}

pub fn provider_template_icon(template_id: &str) -> Option<&'static str> {
    provider_catalog().provider_templates.iter().find(|t| t.id == template_id).map(|t| t.icon_name.as_str())
}

pub fn bootstrap_seed_providers() -> Vec<Provider> {
    let cat = provider_catalog();
    cat.bootstrap_seeds
        .iter()
        .filter_map(|seed| {
            let tpl = cat.provider_templates.iter().find(|t| t.id == seed.template_id)?;
            Some(Provider {
                id: seed.id.clone(),
                name: seed.name.clone(),
                provider_type: seed.provider_type,
                base_url: tpl.base_url.clone(),
                api_key: String::new(),
                path: protocol_default_path(seed.provider_type).to_string(),
                enabled: seed.enabled,
                kind: ProviderKind::Model,
                thinking_passback: true,
                protocol_config: String::new(),
            })
        })
        .collect()
}

pub fn is_dashscope_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    provider_catalog().official_video_channels.dashscope.hosts.contains(&lower)
}

pub fn is_dashscope_workspace_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    provider_catalog()
        .official_video_channels
        .dashscope
        .workspace_host_suffixes
        .iter()
        .any(|suffix| {
            lower.strip_suffix(suffix.as_str()).is_some_and(|prefix| {
                prefix.bytes().next().is_some_and(|b| b.is_ascii_lowercase() || b.is_ascii_digit())
                    && prefix.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
            })
        })
}

pub fn is_ark_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    provider_catalog().official_video_channels.ark.hosts.contains(&lower)
}

pub fn is_openai_video_excluded_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    provider_catalog().official_video_channels.openai_excluded_hosts.contains(&lower)
}

fn video_channel_entry(channel: &str) -> Option<&'static VideoChannelEntry> {
    let ovc = &provider_catalog().official_video_channels;
    match channel.to_ascii_lowercase().as_str() {
        "dashscope" => Some(&ovc.dashscope),
        "ark" => Some(&ovc.ark),
        _ => None,
    }
}

pub fn official_video_channel_path(channel: &str) -> Option<&'static str> {
    video_channel_entry(channel).map(|e| e.chat_completions_path.as_str())
}

pub fn official_video_channel_base_url(channel: &str) -> Option<&'static str> {
    video_channel_entry(channel).map(|e| e.base_url.as_str())
}

pub fn official_video_channel_title(channel: &str) -> Option<&'static str> {
    video_channel_entry(channel).map(|e| e.title.as_str())
}

pub fn matches_video_model(channel: &str, model_wire_id: &str) -> bool {
    let cat = provider_catalog();
    let key = channel.to_ascii_lowercase();
    let rule = match key.as_str() {
        "dashscope" => &cat.video_model_rules.dashscope,
        "ark" => &cat.video_model_rules.ark,
        "gemini" => &cat.video_model_rules.gemini,
        _ => return false,
    };
    let trimmed = model_wire_id.trim().to_ascii_lowercase();
    let lower = if key == "gemini" {
        trimmed.strip_prefix(cat.native_search_rules.gemini.strip_prefix.as_str()).unwrap_or(&trimmed)
    } else {
        trimmed.as_str()
    };
    if lower.is_empty() || rule.exclude_contains.iter().any(|n| lower.contains(n.as_str())) {
        return false;
    }
    rule.exact.iter().any(|e| e == lower) || rule.prefixes.iter().any(|p| lower.starts_with(p.as_str()))
}

pub fn matches_native_search_model(provider_type: ProviderType, model_wire_id: &str) -> bool {
    let rules = &provider_catalog().native_search_rules;
    let clean_id = model_wire_id.strip_prefix(rules.gemini.strip_prefix.as_str()).unwrap_or(model_wire_id);
    match provider_type {
        ProviderType::OpenAIResponses => {
            !rules.openai_responses.exclude_exact.iter().any(|ex| ex == clean_id)
                && matches_openai_search_model(clean_id, &rules.openai_responses)
        }
        ProviderType::Google | ProviderType::GeminiInteractions => {
            matches_gemini_search_model(clean_id, &rules.gemini)
        }
        ProviderType::Claude => matches_claude_search_model(clean_id, &rules.claude),
        ProviderType::OpenAI => false,
    }
}

pub fn gemini_search_allows_tools(model_wire_id: &str) -> bool {
    let rules = &provider_catalog().native_search_rules.gemini;
    let lower = model_wire_id.strip_prefix(rules.strip_prefix.as_str()).unwrap_or(model_wire_id).to_ascii_lowercase();
    rules.search_allows_tools_prefixes.iter().any(|p| lower.starts_with(p.as_str()))
}

pub fn lookup_advisory_model_capability(
    protocol: ProviderType,
    model_wire_id: &str,
) -> AdvisoryCapabilityTuple {
    let cat = provider_catalog();
    let default_preset = protocol_default_preset_id(protocol);
    let norm = normalize_model_id(model_wire_id, &cat.native_search_rules.gemini.strip_prefix);
    if norm.is_empty() {
        return (None, None, None, false, default_preset);
    }
    let exact = cat
        .model_capabilities
        .iter()
        .find(|e| e.match_kind == "exact" && e.protocols.contains(&protocol) && e.pattern == norm);
    let matched = exact.or_else(|| {
        cat.model_capabilities
            .iter()
            .filter(|e| {
                e.match_kind == "prefix"
                    && e.protocols.contains(&protocol)
                    && matches_boundary_prefix(&norm, &e.pattern)
            })
            .max_by_key(|e| e.pattern.len())
    });
    match matched {
        Some(entry) => (
            Some(entry.pattern.as_str()),
            entry.gemini_generation.as_deref(),
            entry.claude_thinking_class.as_deref(),
            entry.supports_in_memory_cache_retention,
            entry.recommended_preset_id.as_deref().unwrap_or(default_preset),
        ),
        None => (None, None, None, false, default_preset),
    }
}

pub fn advisory_gemini_generation(model_wire_id: &str) -> Option<&'static str> {
    lookup_advisory_model_capability(ProviderType::Google, model_wire_id).1
}

pub fn advisory_is_gemini_3_or_newer(model_wire_id: &str) -> bool {
    advisory_gemini_generation(model_wire_id) == Some("3+")
}

pub fn advisory_claude_thinking_class(model_wire_id: &str) -> Option<&'static str> {
    lookup_advisory_model_capability(ProviderType::Claude, model_wire_id).2
}

pub fn advisory_supports_in_memory_cache_retention(protocol: ProviderType, model_wire_id: &str) -> bool {
    lookup_advisory_model_capability(protocol, model_wire_id).3
}

pub fn advisory_recommended_preset_id(protocol: ProviderType, model_wire_id: &str) -> &'static str {
    lookup_advisory_model_capability(protocol, model_wire_id).4
}

pub fn needs_asymmetric_embedding_input_type(base_url: &str, model_wire_id: &str) -> bool {
    let rules = &provider_catalog().embedding_asymmetric_rules;
    let url_l = base_url.to_ascii_lowercase();
    let model_l = model_wire_id.to_ascii_lowercase();
    rules.host_contains.iter().any(|h| url_l.contains(h.as_str()))
        || rules.model_prefixes.iter().any(|p| model_l.starts_with(p.as_str()))
        || rules.model_contains.iter().any(|c| model_l.contains(c.as_str()))
}

pub fn validate_embedded_provider_catalog() -> Result<(), String> {
    let cat: ProviderCatalog = serde_json::from_str(EMBEDDED_PROVIDER_CATALOG_JSON)
        .map_err(|e| format!("provider_catalog.json 解析失败: {e}"))?;
    if cat.schema_version != 1 {
        return Err(format!("schemaVersion 必须为 1，实际为 {}", cat.schema_version));
    }
    let preset_ids: BTreeSet<&str> = cat.dialect_presets.iter().map(|p| p.id.as_str()).collect();
    let expected_presets: BTreeSet<&str> = BUILTIN_DIALECT_PRESET_IDS.iter().copied().collect();
    if preset_ids != expected_presets {
        return Err(format!("dialectPresets 与 BUILTIN_DIALECT_PRESET_IDS 不一致: {preset_ids:?}"));
    }
    for preset in &cat.dialect_presets {
        let json = serde_json::to_string(&preset.patch)
            .map_err(|e| format!("preset {} 序列化失败: {e}", preset.id))?;
        let strict = validate_strict_dialect_patch_json(&json)
            .map_err(|e| format!("preset {} 严格校验失败: {e}", preset.id))?;
        let builtin = builtin_dialect_preset(&preset.id)
            .ok_or_else(|| format!("dialect_codec 缺少 builtin preset: {}", preset.id))?;
        if strict != builtin {
            return Err(format!("preset {} 与 dialect_codec::builtin_dialect_preset 不一致", preset.id));
        }
    }
    for ptype in [
        ProviderType::OpenAI, ProviderType::OpenAIResponses, ProviderType::Google,
        ProviderType::GeminiInteractions, ProviderType::Claude,
    ] {
        let meta = cat.protocol_meta.get(ptype.as_db_str()).ok_or_else(|| format!("protocolMeta 缺少 {ptype:?}"))?;
        if meta.default_base_url != ptype.default_base_url() || meta.default_path != ptype.default_path() {
            return Err(format!("protocolMeta.{ptype:?} 与 ProviderType 默认地址/路径不一致"));
        }
        if !preset_ids.contains(meta.default_preset_id.as_str()) {
            return Err(format!("protocolMeta.{ptype:?} 引用未知 preset: {}", meta.default_preset_id));
        }
    }
    validate_templates_and_seeds(&cat, &preset_ids)
}

fn validate_templates_and_seeds(cat: &ProviderCatalog, preset_ids: &BTreeSet<&str>) -> Result<(), String> {
    let mut tpl_by_id: BTreeMap<&str, &ProviderTemplateEntry> = BTreeMap::new();
    let mut flagged_seeds: BTreeSet<&str> = BTreeSet::new();
    for tpl in &cat.provider_templates {
        if tpl.icon_name.trim().is_empty() || !preset_ids.contains(tpl.preset_id.as_str()) {
            return Err(format!("template {} 缺少 iconName 或引用未知 presetId", tpl.id));
        }
        if let Some(ch) = tpl.video_channel.as_deref().filter(|&c| c != "dashscope" && c != "ark") {
            return Err(format!("template {} 包含未知 videoChannel: {ch}", tpl.id));
        }
        if tpl.bootstrap_seed {
            flagged_seeds.insert(tpl.id.as_str());
        }
        if tpl_by_id.insert(tpl.id.as_str(), tpl).is_some() {
            return Err(format!("providerTemplates 存在重复 id: {}", tpl.id));
        }
    }
    if cat.bootstrap_seeds.is_empty() {
        return Err("bootstrapSeeds 不能为空".to_string());
    }
    let mut seen_seed_ids: BTreeSet<&str> = BTreeSet::new();
    let mut seeded_tpl_ids: BTreeSet<&str> = BTreeSet::new();
    for seed in &cat.bootstrap_seeds {
        if seed.id.trim().is_empty() || !seen_seed_ids.insert(seed.id.as_str()) {
            return Err(format!("bootstrapSeeds 存在空白或重复 id: {}", seed.id));
        }
        if seed.name.trim().is_empty() {
            return Err(format!("bootstrapSeed {} 缺少 name", seed.id));
        }
        let tpl = tpl_by_id
            .get(seed.template_id.as_str())
            .ok_or_else(|| format!("bootstrapSeed {} 引用未知 templateId: {}", seed.id, seed.template_id))?;
        if !tpl.bootstrap_seed || tpl.provider_type != seed.provider_type {
            return Err(format!("bootstrapSeed {} 与模板 {} 的 bootstrapSeed/type 不一致", seed.id, tpl.id));
        }
        seeded_tpl_ids.insert(seed.template_id.as_str());
    }
    if flagged_seeds != seeded_tpl_ids {
        return Err(format!("providerTemplates.bootstrapSeed ({flagged_seeds:?}) 与 bootstrapSeeds ({seeded_tpl_ids:?}) 不一致"));
    }
    Ok(())
}

fn is_ascii_digits(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit())
}

fn is_ascii_digit_bytes(b: &[u8]) -> bool {
    !b.is_empty() && b.iter().all(u8::is_ascii_digit)
}

fn normalize_model_id(raw: &str, strip_prefix: &str) -> String {
    let lower = raw.trim().to_ascii_lowercase();
    lower.strip_prefix(strip_prefix).unwrap_or(&lower).to_string()
}

fn matches_boundary_prefix(model: &str, prefix: &str) -> bool {
    let Some(rest) = model.strip_prefix(prefix) else {
        return false;
    };
    rest.is_empty() || matches!(rest.as_bytes()[0], b'-' | b'.' | b'_' | b'/' | b':')
}

pub(crate) fn strip_iso_date_suffix(s: &str) -> &str {
    let b = s.as_bytes();
    if b.len() > 11
        && b[b.len() - 11] == b'-'
        && &b[b.len() - 10..b.len() - 8] == b"20"
        && is_ascii_digit_bytes(&b[b.len() - 8..b.len() - 6])
        && b[b.len() - 6] == b'-'
        && is_ascii_digit_bytes(&b[b.len() - 5..b.len() - 3])
        && b[b.len() - 3] == b'-'
        && is_ascii_digit_bytes(&b[b.len() - 2..])
    {
        return &s[..b.len() - 11];
    }
    s
}

pub(crate) fn strip_claude_version_suffix(s: &str) -> &str {
    if let Some(base) = s.strip_suffix("-latest") {
        return base;
    }
    let b = s.as_bytes();
    if b.len() > 9
        && b[b.len() - 9] == b'-'
        && &b[b.len() - 8..b.len() - 6] == b"20"
        && is_ascii_digit_bytes(&b[b.len() - 6..])
    {
        return &s[..b.len() - 9];
    }
    s
}

pub(crate) fn strip_gemini_preview_date_suffix(s: &str) -> &str {
    let b = s.as_bytes();
    if b.len() > 14
        && &b[b.len() - 14..b.len() - 5] == b"-preview-"
        && is_ascii_digit_bytes(&b[b.len() - 5..b.len() - 3])
        && b[b.len() - 3] == b'-'
        && is_ascii_digit_bytes(&b[b.len() - 2..])
    {
        return &s[..b.len() - 14];
    }
    s
}

fn matches_openai_search_model(id: &str, rules: &OpenAiSearchRules) -> bool {
    let base = strip_iso_date_suffix(id);
    if rules.exact.iter().any(|e| e == base) {
        return true;
    }
    let Some(rest) = base.strip_prefix(rules.versioned_prefix.as_str()) else {
        return false;
    };
    if rules.codename_prefixes.iter().any(|p| {
        base.strip_prefix(p.as_str()).is_some_and(|code| rules.codenames.iter().any(|c| c == code))
    }) {
        return true;
    }
    let ver = rules
        .tier_suffixes
        .iter()
        .find_map(|suffix| rest.strip_suffix(suffix.as_str()))
        .unwrap_or(rest);
    rules.exact_versions.iter().any(|v| v == ver)
        || rules
            .minor_version_prefixes
            .iter()
            .any(|p| ver.strip_prefix(p.as_str()).is_some_and(is_ascii_digits))
}

fn extract_gemini_minor_tail(after_major: &str) -> Option<&str> {
    if let Some(t) = after_major.strip_prefix('-') {
        return Some(t);
    }
    let (minor, tail) = after_major.strip_prefix('.')?.split_once('-')?;
    is_ascii_digits(minor).then_some(tail)
}

fn matches_gemini_variant(raw: &str, fam: &GeminiFamilyRule) -> bool {
    let variant = if fam.allow_optional_preview_suffix {
        raw.strip_suffix("-preview").unwrap_or(raw)
    } else {
        raw
    };
    fam.variants.iter().any(|v| v == variant)
}

fn matches_gemini_search_model(id: &str, rules: &GeminiSearchRules) -> bool {
    let base = strip_gemini_preview_date_suffix(id);
    let fixed_hit = rules.fixed_families.iter().any(|fam| {
        base.strip_prefix(fam.prefix.as_str()).is_some_and(|raw| matches_gemini_variant(raw, fam))
    });
    if fixed_hit {
        return true;
    }
    rules.minor_versioned_families.iter().any(|fam| {
        base.strip_prefix(fam.prefix.as_str())
            .and_then(extract_gemini_minor_tail)
            .is_some_and(|tail| matches_gemini_variant(tail, fam))
    })
}

fn matches_claude_search_model(id: &str, rules: &ClaudeSearchRules) -> bool {
    let base = strip_claude_version_suffix(id);
    if rules.exact.iter().any(|e| e == base) {
        return true;
    }
    let Some(rest) = base.strip_prefix(rules.family_prefix.as_str()) else {
        return false;
    };
    let Some(ver) = rules.families.iter().find_map(|fam| rest.strip_prefix(fam.as_str())) else {
        return false;
    };
    rules.major_versions.iter().any(|major| {
        ver == major.as_str()
            || ver
                .strip_prefix(major.as_str())
                .and_then(|after| after.strip_prefix('-'))
                .is_some_and(is_ascii_digits)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn embedded_provider_catalog_validates_100_percent_against_dialect_codec_and_provider_rs() {
        validate_embedded_provider_catalog().expect("embedded catalog must validate cleanly");
        assert_eq!(provider_catalog_schema_version(), 1);
        assert_eq!(dialect_preset_ids().len(), BUILTIN_DIALECT_PRESET_IDS.len());
        assert!(provider_templates().len() >= 9);

        for ptype in [
            ProviderType::OpenAI,
            ProviderType::OpenAIResponses,
            ProviderType::Google,
            ProviderType::GeminiInteractions,
            ProviderType::Claude,
        ] {
            let (label, base_url, path, preset_id) = protocol_meta(ptype);
            assert!(!label.is_empty());
            assert_eq!(label, protocol_label(ptype));
            assert_eq!(base_url, protocol_default_base_url(ptype));
            assert_eq!(path, protocol_default_path(ptype));
            assert_eq!(preset_id, protocol_default_preset_id(ptype));
            assert_eq!(base_url, ptype.default_base_url());
            assert_eq!(path, ptype.default_path());
            assert_eq!(dialect_preset_patch(preset_id), builtin_dialect_preset(preset_id));
            assert!(dialect_preset_info(preset_id).is_some());
        }

        let seeds = bootstrap_seed_providers();
        assert_eq!(seeds.len(), 4);
        assert_eq!(seeds[0].id, "p2");
        assert_eq!(seeds[1].id, "p1");
        assert_eq!(seeds[2].id, "p3");
        assert!(!seeds[2].enabled);
        assert_eq!(seeds[3].id, "p4");
        assert_eq!(seeds[3].base_url, "https://api.deepseek.com");
        assert_eq!(find_provider_template_base_url("deepseek"), Some("https://api.deepseek.com"));
        assert_eq!(provider_template_icon("deepseek"), Some("deepseek"));
        assert!(dialect_preset_patch("nonexistent_preset_2099").is_none());
    }

    #[test]
    fn advisory_model_capability_exact_longest_prefix_and_day0_unknown_degradation() {
        let nano = lookup_advisory_model_capability(ProviderType::OpenAIResponses, "gpt-5-nano");
        assert_eq!(nano, (Some("gpt-5-nano"), None, None, true, "openai_responses_default"));

        assert!(advisory_supports_in_memory_cache_retention(
            ProviderType::OpenAIResponses,
            "gpt-5-2026-01-01"
        ));
        assert!(!advisory_supports_in_memory_cache_retention(
            ProviderType::OpenAIResponses,
            "gpt-5.5-2026-06-01"
        ));
        assert_eq!(advisory_recommended_preset_id(ProviderType::OpenAI, "gpt-5.5"), "openai_chat_modern");
        assert_eq!(advisory_recommended_preset_id(ProviderType::OpenAI, "deepseek-reasoner"), "deepseek_chat");

        assert_eq!(advisory_gemini_generation("models/gemini-2.5-flash"), Some("2.5"));
        assert_eq!(advisory_gemini_generation("gemini-3.8-flash"), Some("3+"));
        assert_eq!(advisory_gemini_generation("gemini-4-carbon"), Some("3+"));
        assert_eq!(advisory_gemini_generation("gemini-30-pro"), None);
        assert!(advisory_is_gemini_3_or_newer("gemini-3.8-flash"));
        assert!(advisory_is_gemini_3_or_newer("models/gemini-3-pro"));
        assert!(advisory_is_gemini_3_or_newer("gemini-4-carbon"));
        assert!(!advisory_is_gemini_3_or_newer("gemini-2.5-flash"));
        assert!(!advisory_is_gemini_3_or_newer("gemini-30-pro"));
        assert!(!advisory_is_gemini_3_or_newer("gemini-5-pro"));

        assert_eq!(advisory_claude_thinking_class("claude-3-7-sonnet-20250219"), Some("legacy_budget_only"));
        assert_eq!(advisory_claude_thinking_class("claude-sonnet-4-5-20260101"), Some("legacy_budget_only"));
        assert_eq!(advisory_claude_thinking_class("claude-opus-4-5"), Some("legacy_budget_only"));
        assert_eq!(advisory_claude_thinking_class("claude-sonnet-4-6"), Some("adaptive_and_budget"));
        assert_eq!(advisory_claude_thinking_class("claude-sonnet-4-7"), Some("adaptive_only"));
        assert_eq!(advisory_claude_thinking_class("claude-opus-4-7"), Some("adaptive_only"));
        assert_eq!(advisory_claude_thinking_class("claude-5-opus"), Some("adaptive_only"));
        assert_eq!(advisory_claude_thinking_class("claude-opus-5-20270101"), Some("adaptive_only"));

        // Day-0 unknown future models degrade gracefully without panicking
        assert_eq!(
            lookup_advisory_model_capability(ProviderType::Claude, "claude-6-opus"),
            (None, None, None, false, "claude_2023_06")
        );
        assert_eq!(
            lookup_advisory_model_capability(ProviderType::OpenAIResponses, "gpt-7-turbo"),
            (None, None, None, false, "openai_responses_default")
        );
        assert_eq!(
            lookup_advisory_model_capability(ProviderType::GeminiInteractions, "gemini-5-pro"),
            (None, None, None, false, "gemini_interactions_ga")
        );
        assert_eq!(
            lookup_advisory_model_capability(ProviderType::OpenAI, "   "),
            (None, None, None, false, "openai_chat_default")
        );
        assert_eq!(
            lookup_advisory_model_capability(ProviderType::Claude, "未知中文模型-2029"),
            (None, None, None, false, "claude_2023_06")
        );
    }

    #[test]
    fn official_hosts_video_models_native_search_and_embedding_asymmetric_rules() {
        assert!(is_dashscope_host("dashscope.aliyuncs.com"));
        assert!(is_dashscope_host("DASHScope-Intl.aliyuncs.com"));
        assert!(is_dashscope_workspace_host("ws-1.cn-beijing.maas.aliyuncs.com"));
        assert!(!is_dashscope_workspace_host("-bad.cn-beijing.maas.aliyuncs.com"));
        assert!(!is_dashscope_workspace_host("evil.cn-beijing.maas.aliyuncs.com.example"));
        assert!(is_ark_host("ark.cn-beijing.volces.com"));
        assert!(!is_ark_host("ark.cn-beijing.volces.com.example"));
        assert!(is_openai_video_excluded_host("api.openai.com"));
        assert!(!is_openai_video_excluded_host("gateway.example.com"));
        assert_eq!(official_video_channel_path("dashscope"), Some("/compatible-mode/v1/chat/completions"));
        assert_eq!(official_video_channel_base_url("ark"), Some("https://ark.cn-beijing.volces.com/api/v3"));
        assert_eq!(official_video_channel_title("dashscope"), Some("阿里云"));

        assert!(matches_video_model("dashscope", "qwen3.8-max"));
        assert!(matches_video_model("dashscope", "qwen3-vl-plus"));
        assert!(!matches_video_model("dashscope", "ep-custom"));
        assert!(matches_video_model("ark", "doubao-seed-2-1-pro-260915"));
        assert!(!matches_video_model("ark", "ep-custom"));
        assert!(matches_video_model("gemini", "gemini-2.5-flash"));
        assert!(matches_video_model("gemini", "models/gemini-3.8-flash"));
        assert!(!matches_video_model("gemini", "gemini-3-pro-image-preview"));
        assert!(!matches_video_model("gemini", "gemini-30-pro"));
        assert!(!matches_video_model("unknown", "gemini-2.5-flash"));

        assert!(matches_native_search_model(ProviderType::OpenAIResponses, "gpt-5"));
        assert!(matches_native_search_model(ProviderType::OpenAIResponses, "gpt-4.1-mini-2025-04-14"));
        assert!(matches_native_search_model(ProviderType::OpenAIResponses, "gpt-6.1-luna-2026-06-01"));
        assert!(!matches_native_search_model(ProviderType::OpenAIResponses, "gpt-5-nano"));
        assert!(!matches_native_search_model(ProviderType::OpenAIResponses, "gpt-500"));
        assert!(matches_native_search_model(ProviderType::Google, "models/gemini-2.5-flash-preview-04-17"));
        assert!(matches_native_search_model(ProviderType::GeminiInteractions, "gemini-4-carbon"));
        assert!(!matches_native_search_model(ProviderType::Google, "gemini-30-pro"));
        assert!(!matches_native_search_model(ProviderType::Google, "gemini-3-pro-image-preview"));
        assert!(matches_native_search_model(ProviderType::Claude, "claude-sonnet-4-5-20260101"));
        assert!(!matches_native_search_model(ProviderType::Claude, "claude-sonnet-40"));
        assert!(!matches_native_search_model(ProviderType::OpenAI, "gpt-5"));
        assert!(!matches_native_search_model(ProviderType::Google, "自定义模型-preview-03-25"));
        assert!(!matches_native_search_model(ProviderType::Claude, "模型-20241022"));
        assert!(!gemini_search_allows_tools("gemini-2.5-flash"));
        assert!(gemini_search_allows_tools("models/gemini-3.0-pro"));
        assert!(gemini_search_allows_tools("gemini-4-hydrogen"));

        assert!(needs_asymmetric_embedding_input_type("https://integrate.api.nvidia.com/v1", "baai/bge-m3"));
        assert!(needs_asymmetric_embedding_input_type("https://proxy.example.com/v1", "nvidia/llama-3.2-nv-embedqa-1b-v2"));
        assert!(needs_asymmetric_embedding_input_type("https://proxy.example.com/v1", "custom-nv-embed-v2"));
        assert!(needs_asymmetric_embedding_input_type("https://proxy.example.com/v1", "Nemotron-Embed-70B"));
        assert!(!needs_asymmetric_embedding_input_type("https://api.openai.com/v1", "text-embedding-3-large"));
        assert!(!needs_asymmetric_embedding_input_type("https://dashscope.aliyuncs.com/compatible-mode/v1", "text-embedding-v3"));
    }
}
