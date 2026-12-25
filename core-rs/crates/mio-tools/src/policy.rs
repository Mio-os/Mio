//! 会话级工具准入策略与 Batch-1 自动延迟暴露原语（单一真相源）：
//! - 替代原先散落在 `registry.rs`、`runner/ext_tools.rs`、`unified_skills.rs`、`code_mode_tool.rs` 的 4 份平行准入判断；
//! - 统一处理大小写不敏感组名/工具名匹配、插件 `"plugins"` 总开关、以及 `Entry / Core / Deferred` 自动延迟暴露（默认阈值 15）。

use crate::descriptors::ToolExposureTier;
use std::collections::HashSet;

/// 默认自动延迟阈值：会话已授权工具总数 `<= 15` 时首轮全量直出（零额外轮次延迟）；
/// 超过 15 且具备发现入口（`skill` 或 `search_tools`）时，仅首轮直出 `{Entry, Core}` 并把剩余 `Deferred` 收入 `<available_skills>`。
pub const DEFAULT_AUTO_DEFER_THRESHOLD: usize = 15;

/// 工具来源大类（区分本地内置、插件沙箱与远端 MCP，用于 `"plugins"` 总开关等精确语义）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ToolSourceKind {
    Local,
    Plugin,
    Mcp,
}

impl ToolSourceKind {
    pub fn from_catalog_source(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "PLUGIN" => Self::Plugin,
            "MCP" => Self::Mcp,
            _ => Self::Local,
        }
    }
}

/// 统一工具准入策略。
#[derive(Debug, Clone)]
pub struct ToolAccessPolicy {
    /// `None` 表示全量开放目录（如 `definitions_filtered(None, ...)`）；
    /// `Some(list)` 表示仅放行会话 `localTools` 显式授权项。
    allowed_entries: Option<Vec<String>>,
    /// 当前会话经 `ToolRevealRegistry` 按激活先后顺序揭示的工具名。
    revealed_names: Vec<String>,
    /// 自动延迟阈值（默认 `DEFAULT_AUTO_DEFER_THRESHOLD = 15`）。
    auto_defer_threshold: usize,
    /// 是否启用自动延迟折叠（主聊天 Batch-1 装配启用；底层直滤可按需关闭）。
    auto_defer_enabled: bool,
}

impl ToolAccessPolicy {
    /// 全量放行目录（供全量工具检索 / 目录导出）。
    pub fn allow_all() -> Self {
        Self {
            allowed_entries: None,
            revealed_names: Vec::new(),
            auto_defer_threshold: DEFAULT_AUTO_DEFER_THRESHOLD,
            auto_defer_enabled: false,
        }
    }

    /// 针对具体会话的准入策略（默认开启阈值 15 的自动延迟暴露）。
    pub fn for_session(local_tools: Vec<String>, revealed_names: Vec<String>) -> Self {
        Self {
            allowed_entries: Some(local_tools),
            revealed_names,
            auto_defer_threshold: DEFAULT_AUTO_DEFER_THRESHOLD,
            auto_defer_enabled: true,
        }
    }

    /// 针对具体会话的纯授权校验策略（Fail-Closed：`None` 视为无授权空集，用于 `skill` / `code_exec` 门禁）。
    pub fn from_optional_fail_closed(
        local_tools: Option<Vec<String>>,
        revealed_names: Vec<String>,
    ) -> Self {
        Self {
            allowed_entries: Some(local_tools.unwrap_or_default()),
            revealed_names,
            auto_defer_threshold: DEFAULT_AUTO_DEFER_THRESHOLD,
            auto_defer_enabled: false,
        }
    }

    pub fn with_auto_defer(mut self, enabled: bool) -> Self {
        self.auto_defer_enabled = enabled;
        self
    }

    pub fn with_auto_defer_threshold(mut self, threshold: usize) -> Self {
        self.auto_defer_threshold = threshold;
        self
    }

    /// 严格判断某个工具是否被会话 `localTools` 直接授权（不混入 `revealed_names`）：
    /// - 大小写不敏感匹配 `group_id` 或 `tool_name`；
    /// - 对 `ToolSourceKind::Plugin` 统一承认 `"plugins"` 总开关。
    pub fn is_authorized(&self, source: ToolSourceKind, group_id: &str, tool_name: &str) -> bool {
        let Some(ref list) = self.allowed_entries else {
            return true;
        };
        list.iter().any(|entry| {
            let e = entry.trim();
            if e.is_empty() {
                return false;
            }
            e.eq_ignore_ascii_case(group_id)
                || e.eq_ignore_ascii_case(tool_name)
                || (source == ToolSourceKind::Plugin && e.eq_ignore_ascii_case("plugins"))
        })
    }

    /// 判断工具是否已在本会话 `ToolRevealRegistry` 中被合法揭示（大小写不敏感）。
    pub fn is_revealed(&self, tool_name: &str) -> bool {
        self.revealed_names
            .iter()
            .any(|r| r.eq_ignore_ascii_case(tool_name))
    }

    /// 授权集 ∪ 合规揭示集（与 `resolve_tool_visibility` 严格同源，用于 `code_exec` 嵌套调用门与运行时校验）：
    /// 未在 `localTools` 中的本地内置工具，仅当属于 `read_tool_output`（L1 溢出自动揭示）或会话已授权 `search_tools` 时才可经揭示集放行；
    /// 严禁把旧回合遗留在 `ToolRevealRegistry` 中的未授权本地工具放行给已关闭对应组的会话。
    pub fn is_allowed_with_revealed(
        &self,
        source: ToolSourceKind,
        group_id: &str,
        tool_name: &str,
    ) -> bool {
        if self.is_authorized(source, group_id, tool_name) {
            return true;
        }
        if !self.is_revealed(tool_name) {
            return false;
        }
        tool_name.eq_ignore_ascii_case("read_tool_output")
            || self.is_authorized(
                ToolSourceKind::Local,
                crate::registry::tool_groups::SEARCH,
                "search_tools",
            )
            || matches!(source, ToolSourceKind::Plugin | ToolSourceKind::Mcp)
    }

    /// 技能 `allowed-tools` 揭示判定：
    /// 仅允许放行被会话 `localTools` 授权的工具，或由已启用插件/已连接 MCP 自身技能声明的归属工具（`owner_group`）。
    pub fn is_permitted_for_skill_reveal(
        &self,
        source: ToolSourceKind,
        group_id: &str,
        tool_name: &str,
        owner_group: Option<&str>,
    ) -> bool {
        if owner_group.is_some_and(|og| og.eq_ignore_ascii_case(group_id)) {
            return true;
        }
        self.is_authorized(source, group_id, tool_name)
    }

    pub fn revealed_names(&self) -> &[String] {
        &self.revealed_names
    }
}

/// 参与 Batch-1 可见性计算的候选工具项（统一覆盖内置 / 插件 / MCP）。
#[derive(Debug, Clone, Copy)]
pub struct ToolVisibilityCandidate<'a> {
    pub name: &'a str,
    pub group_id: &'a str,
    pub source: ToolSourceKind,
    pub tier: ToolExposureTier,
}

/// 被自动延迟至 `<available_skills>` 的已授权工具摘要。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeferredToolInfo {
    pub name: String,
    pub group_id: String,
    pub source: ToolSourceKind,
}

/// Batch-1 工具可见性解析结果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ToolVisibilityPlan {
    /// 首轮直接注入 `tools[]` 的工具名（前缀固定顺序 + 尾追揭示集，保护 KV-Cache）。
    pub exposed_names: Vec<String>,
    /// 本轮仍处于延迟状态的已授权工具（写入 `<available_skills>` 提示目录）。
    pub deferred: Vec<DeferredToolInfo>,
    /// 本次是否触发了自动延迟折叠。
    pub auto_deferred: bool,
    /// 本会话已授权工具总数。
    pub authorized_count: usize,
}

/// 单一纯函数：计算发往模型的 `tools[]` 可见性计划。
///
/// 规则：
/// 1. 计算 `authorized = { c ∈ candidates | policy.is_authorized(c) }`；
/// 2. 仅当 `auto_defer_enabled && allowed_entries.is_some() && authorized.len() > threshold`
///    且 `authorized` 包含至少一个发现入口（`skill` 或 `search_tools`）时触发自动延迟：
///    - 固定前缀暴露 `{Entry, Core} ∩ authorized`；
///    - 剩余未揭示的 `Deferred ∩ authorized` 收入 `plan.deferred`；
///    - 若 `authorized.len() <= threshold` 或未开启任何发现入口，则直接全量暴露 `authorized`（兼容无 `skill`/`search_tools` 的会话）。
/// 3. 将本会话 `revealed_names` 严格按激活先后尾追至 `exposed_names` 末尾（保护顶层 `tools[]` KV 前缀）：
///    - 已授权工具的揭示一律放行；
///    - 未在 `localTools` 中的工具仅当属于 `read_tool_output`（L1 溢出自动揭示）、`search_tools` 已授权（显式池搜索）、
///      或已启用插件/已连接 MCP 自身技能揭示的外部工具时放行，彻底堵死未授权本地内置组越权泄漏。
pub fn resolve_tool_visibility(
    candidates: &[ToolVisibilityCandidate<'_>],
    policy: &ToolAccessPolicy,
) -> ToolVisibilityPlan {
    let authorized: Vec<&ToolVisibilityCandidate<'_>> = candidates
        .iter()
        .filter(|c| policy.is_authorized(c.source, c.group_id, c.name))
        .collect();
    let authorized_count = authorized.len();

    let has_skill_entry = authorized
        .iter()
        .any(|c| c.name.eq_ignore_ascii_case("skill"));
    let has_search_entry = authorized
        .iter()
        .any(|c| c.name.eq_ignore_ascii_case("search_tools"));
    let has_discovery_entry = has_skill_entry || has_search_entry;

    let auto_deferred = policy.auto_defer_enabled
        && policy.allowed_entries.is_some()
        && authorized_count > policy.auto_defer_threshold
        && has_discovery_entry;

    let mut exposed_names = Vec::with_capacity(authorized_count);
    let mut seen: HashSet<String> = HashSet::with_capacity(authorized_count);
    let mut deferred = Vec::new();

    for c in &authorized {
        if !auto_deferred || matches!(c.tier, ToolExposureTier::Entry | ToolExposureTier::Core) {
            if seen.insert(c.name.to_string()) {
                exposed_names.push(c.name.to_string());
            }
        } else if !policy.is_revealed(c.name) {
            deferred.push(DeferredToolInfo {
                name: c.name.to_string(),
                group_id: c.group_id.to_string(),
                source: c.source,
            });
        }
    }

    if policy.allowed_entries.is_some() && !policy.revealed_names.is_empty() {
        for rev in &policy.revealed_names {
            let Some(cand) = candidates
                .iter()
                .find(|c| c.name.eq_ignore_ascii_case(rev))
            else {
                continue;
            };
            let permitted_reveal = policy.is_authorized(cand.source, cand.group_id, cand.name)
                || cand.name.eq_ignore_ascii_case("read_tool_output")
                || has_search_entry
                || matches!(cand.source, ToolSourceKind::Plugin | ToolSourceKind::Mcp);
            if permitted_reveal && seen.insert(cand.name.to_string()) {
                exposed_names.push(cand.name.to_string());
            }
        }
    }

    ToolVisibilityPlan {
        exposed_names,
        deferred,
        auto_deferred,
        authorized_count,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk_cand<'a>(
        name: &'a str,
        group_id: &'a str,
        source: ToolSourceKind,
        tier: ToolExposureTier,
    ) -> ToolVisibilityCandidate<'a> {
        ToolVisibilityCandidate {
            name,
            group_id,
            source,
            tier,
        }
    }

    #[test]
    fn policy_matches_case_insensitively_and_honors_plugins_toggle() {
        let policy = ToolAccessPolicy::from_optional_fail_closed(
            Some(vec!["WorkEnv".into(), "PLUGINS".into(), "web_search".into()]),
            Vec::new(),
        );
        assert!(policy.is_authorized(ToolSourceKind::Local, "workenv", "workenv_read_file"));
        assert!(policy.is_authorized(ToolSourceKind::Local, "web_search_api", "WEB_SEARCH"));
        assert!(policy.is_authorized(ToolSourceKind::Plugin, "weather-kit", "get_weather"));
        // 反例：未授权内置组与未授权 MCP 服务必被拒绝
        assert!(!policy.is_authorized(ToolSourceKind::Local, "browser", "browser_open"));
        assert!(!policy.is_authorized(ToolSourceKind::Mcp, "github", "mcp_gh_list"));
        // 反例：None Fail-Closed 拒绝全部工具
        let empty = ToolAccessPolicy::from_optional_fail_closed(None, Vec::new());
        assert!(!empty.is_authorized(ToolSourceKind::Local, "workenv", "workenv_read_file"));
        assert!(!empty.is_authorized(ToolSourceKind::Plugin, "weather-kit", "get_weather"));
    }

    #[test]
    fn auto_deferral_respects_threshold_15_entry_requirement_and_kv_tail_append() {
        let mut cands = vec![
            mk_cand("skill", "skill", ToolSourceKind::Local, ToolExposureTier::Entry),
            mk_cand("skill_list", "skill", ToolSourceKind::Local, ToolExposureTier::Entry),
            mk_cand("workenv_read_file", "workenv", ToolSourceKind::Local, ToolExposureTier::Core),
            mk_cand("workenv_write_file", "workenv", ToolSourceKind::Local, ToolExposureTier::Core),
        ];
        let deferred_names: Vec<String> = (0..14).map(|i| format!("browser_op_{i:02}")).collect();
        for n in &deferred_names {
            cands.push(mk_cand(n, "browser", ToolSourceKind::Local, ToolExposureTier::Deferred));
        }
        cands.push(mk_cand("config_delete", "appconfig", ToolSourceKind::Local, ToolExposureTier::Deferred));

        // 1. 正例边界：<= 15 个已授权工具全部直出，不延迟
        let small_policy = ToolAccessPolicy::for_session(
            vec!["skill".into(), "workenv".into(), "browser_op_00".into()],
            Vec::new(),
        );
        let small = resolve_tool_visibility(&cands, &small_policy);
        assert!(!small.auto_deferred);
        assert_eq!(small.authorized_count, 5);
        assert!(small.deferred.is_empty());
        assert!(small.exposed_names.contains(&"browser_op_00".to_string()));

        // 2. 正例：> 15 个已授权工具且含 skill 入口 -> Entry+Core 直出，Deferred 延迟
        let big_policy = ToolAccessPolicy::for_session(
            vec!["skill".into(), "workenv".into(), "browser".into()],
            Vec::new(),
        );
        let big = resolve_tool_visibility(&cands, &big_policy);
        assert!(big.auto_deferred);
        assert_eq!(big.authorized_count, 18);
        assert_eq!(
            big.exposed_names,
            vec!["skill", "skill_list", "workenv_read_file", "workenv_write_file"]
        );
        assert_eq!(big.deferred.len(), 14);
        assert!(!big.deferred.iter().any(|d| d.name == "config_delete"));

        // 3. 揭示后按激活序尾追（不改前缀顺序），且反例：未授权的 config_delete 即使在 revealed 也不得越权暴露
        let revealed_policy = ToolAccessPolicy::for_session(
            vec!["skill".into(), "workenv".into(), "browser".into()],
            vec!["browser_op_07".into(), "config_delete".into(), "browser_op_02".into()],
        );
        let after = resolve_tool_visibility(&cands, &revealed_policy);
        assert!(after.auto_deferred);
        assert_eq!(
            after.exposed_names,
            vec![
                "skill",
                "skill_list",
                "workenv_read_file",
                "workenv_write_file",
                "browser_op_07",
                "browser_op_02",
            ]
        );
        assert!(!after.exposed_names.contains(&"config_delete".to_string()));
        assert_eq!(after.deferred.len(), 12);

        // 4. 向后兼容：> 15 个已授权工具但未开启 skill/search_tools -> 全部直出不失联
        let no_entry_policy = ToolAccessPolicy::for_session(
            vec!["workenv".into(), "browser".into()],
            Vec::new(),
        );
        let compat = resolve_tool_visibility(&cands, &no_entry_policy);
        assert!(!compat.auto_deferred);
        assert_eq!(compat.authorized_count, 16);
        assert_eq!(compat.exposed_names.len(), 16);
        assert!(compat.deferred.is_empty());

        // 5. 反例：is_allowed_with_revealed 与 resolve_tool_visibility 严格同源：
        // 未授权本地工具 config_delete 即使残留在 revealed 中（且未开 search_tools），也必被拒绝；
        // 但 read_tool_output、已开 search_tools 时揭示的工具、以及外部插件/MCP 工具按规放行。
        assert!(!revealed_policy.is_allowed_with_revealed(
            ToolSourceKind::Local,
            "appconfig",
            "config_delete"
        ));
        assert!(revealed_policy.is_allowed_with_revealed(
            ToolSourceKind::Local,
            "browser",
            "browser_op_07"
        ));
        let with_spill = ToolAccessPolicy::for_session(
            vec!["workenv".into()],
            vec!["read_tool_output".into(), "config_delete".into()],
        );
        assert!(with_spill.is_allowed_with_revealed(
            ToolSourceKind::Local,
            "context",
            "read_tool_output"
        ));
        assert!(!with_spill.is_allowed_with_revealed(
            ToolSourceKind::Local,
            "appconfig",
            "config_delete"
        ));
        let with_search = ToolAccessPolicy::for_session(
            vec!["search_tools".into()],
            vec!["config_delete".into()],
        );
        assert!(with_search.is_allowed_with_revealed(
            ToolSourceKind::Local,
            "appconfig",
            "config_delete"
        ));
        // 按组名 "search" 授权 search_tools 时，已揭示的本地工具同样必须放行
        let with_search_group = ToolAccessPolicy::for_session(
            vec!["search".into()],
            vec!["config_delete".into()],
        );
        assert!(with_search_group.is_allowed_with_revealed(
            ToolSourceKind::Local,
            "appconfig",
            "config_delete"
        ));
    }
}
