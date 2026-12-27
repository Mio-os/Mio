use mio_tools::{ToolAccessPolicy, ToolSourceKind};
use proptest::prelude::*;

fn ident_strategy() -> impl Strategy<Value = String> {
    "[a-zA-Z0-9_\\-]{1,24}"
}

proptest! {
    #[test]
    fn fail_closed_none_never_authorizes_unrevealed_tools(
        group in ident_strategy(),
        tool in ident_strategy(),
        source_idx in 0u8..3u8,
    ) {
        let source = match source_idx {
            0 => ToolSourceKind::Local,
            1 => ToolSourceKind::Plugin,
            _ => ToolSourceKind::Mcp,
        };
        let policy = ToolAccessPolicy::from_optional_fail_closed(None, vec![]);
        prop_assert!(!policy.is_authorized(source, &group, &tool));
        prop_assert!(!policy.is_allowed_with_revealed(source, &group, &tool));
    }

    #[test]
    fn authorization_is_ascii_case_insensitive_for_tool_and_group(
        group in ident_strategy(),
        tool in ident_strategy(),
    ) {
        let by_tool = ToolAccessPolicy::for_session(vec![tool.to_ascii_uppercase()], vec![]);
        prop_assert!(by_tool.is_authorized(ToolSourceKind::Local, &group, &tool.to_ascii_lowercase()));

        let by_group = ToolAccessPolicy::for_session(vec![group.to_ascii_lowercase()], vec![]);
        prop_assert!(by_group.is_authorized(ToolSourceKind::Local, &group.to_ascii_uppercase(), &tool));
    }

    #[test]
    fn plugins_wildcard_never_leaks_to_local_or_mcp_tools(
        group in "[a-z]{3,12}",
        tool in "[a-z]{3,12}",
    ) {
        prop_assume!(!group.eq_ignore_ascii_case("plugins") && !tool.eq_ignore_ascii_case("plugins"));
        let policy = ToolAccessPolicy::for_session(vec!["plugins".to_string()], vec![]);
        prop_assert!(policy.is_authorized(ToolSourceKind::Plugin, &group, &tool));
        prop_assert!(!policy.is_authorized(ToolSourceKind::Local, &group, &tool));
        prop_assert!(!policy.is_authorized(ToolSourceKind::Mcp, &group, &tool));
    }

    #[test]
    fn revealed_tools_allow_execution_only_via_with_revealed(
        group in "[a-z]{3,10}",
        tool in "[a-z]{3,10}",
    ) {
        prop_assume!(
            !tool.eq_ignore_ascii_case("read_tool_output")
                && !tool.eq_ignore_ascii_case("search_tools")
                && !group.eq_ignore_ascii_case("search")
        );
        // 无 search_tools 授权时，旧回合残留的未授权本地/插件/MCP 工具必须一律被拒绝（T2-C5），仅 read_tool_output 经揭示集放行
        let no_search = ToolAccessPolicy::from_optional_fail_closed(Some(vec![]), vec![tool.clone(), "read_tool_output".to_string()]);
        prop_assert!(!no_search.is_authorized(ToolSourceKind::Local, &group, &tool));
        prop_assert!(!no_search.is_allowed_with_revealed(ToolSourceKind::Local, &group, &tool));
        prop_assert!(no_search.is_allowed_with_revealed(ToolSourceKind::Local, "tool_output", "read_tool_output"));
        prop_assert!(!no_search.is_allowed_with_revealed(ToolSourceKind::Plugin, &group, &tool));
        prop_assert!(!no_search.is_allowed_with_revealed(ToolSourceKind::Mcp, &group, &tool));

        // 授权 search_tools 或其所属组 "search" 后，已揭示的工具仅经 is_allowed_with_revealed 放行（is_authorized 仍为 false）
        let with_search = ToolAccessPolicy::from_optional_fail_closed(Some(vec!["search_tools".to_string()]), vec![tool.clone()]);
        prop_assert!(!with_search.is_authorized(ToolSourceKind::Local, &group, &tool));
        prop_assert!(with_search.is_allowed_with_revealed(ToolSourceKind::Local, &group, &tool));
        prop_assert!(with_search.is_allowed_with_revealed(ToolSourceKind::Plugin, &group, &tool));
        prop_assert!(with_search.is_allowed_with_revealed(ToolSourceKind::Mcp, &group, &tool));
        let with_search_group = ToolAccessPolicy::from_optional_fail_closed(Some(vec!["search".to_string()]), vec![tool.clone()]);
        prop_assert!(!with_search_group.is_authorized(ToolSourceKind::Local, &group, &tool));
        prop_assert!(with_search_group.is_allowed_with_revealed(ToolSourceKind::Local, &group, &tool));
    }

    #[test]
    fn from_catalog_source_maps_plugin_mcp_and_local_case_insensitively(
        pad_l in " {0,2}",
        pad_r in " {0,2}",
    ) {
        prop_assert_eq!(ToolSourceKind::from_catalog_source(&format!("{pad_l}plugin{pad_r}")), ToolSourceKind::Plugin);
        prop_assert_eq!(ToolSourceKind::from_catalog_source(&format!("{pad_l}PLUGIN{pad_r}")), ToolSourceKind::Plugin);
        prop_assert_eq!(ToolSourceKind::from_catalog_source(&format!("{pad_l}mcp{pad_r}")), ToolSourceKind::Mcp);
        prop_assert_eq!(ToolSourceKind::from_catalog_source(&format!("{pad_l}MCP{pad_r}")), ToolSourceKind::Mcp);
        prop_assert_eq!(ToolSourceKind::from_catalog_source(&format!("{pad_l}local{pad_r}")), ToolSourceKind::Local);
    }
}
