use mio_model::{McpTransport, PluginManifest, PluginPermissionTier, PluginRiskReport};
use std::collections::HashSet;

/// 三级高敏权限（完整对齐 JVM `PluginPermission.kt` 全部 HIGH_RISK 键 + 兼容通用别名）。
const TIER3_PERMS: &[&str] = &[
    // JVM canonical HIGH_RISK keys
    "sessions.write",
    "messages.write",
    "assistants.write",
    "tools.invoke",
    "memory.write",
    "knowledge.write",
    "presets.write",
    "media.write",
    "workspace.write",
    "automation.write",
    "skills.write",
    "sessions.fork",
    "settings.write",
    "providers.read",
    "providers.write",
    "mcp.read",
    "mcp.write",
    "backup.manage",
    "storage.clean",
    "debug.read",
    "device.control",
    "agent.hooks",
    "agent.run_task",
    // Generic host aliases
    "shell",
    "exec",
    "fs.write",
    "fs.host",
    "fs.all",
    "system",
    "browser",
    "env",
    "process",
];

/// 二级隐私权限（完整对齐 JVM `PluginPermission.kt` 全部 PRIVACY 键 + 兼容通用别名）。
const TIER2_PERMS: &[&str] = &[
    // JVM canonical PRIVACY keys
    "sessions.read",
    "messages.read",
    "assistants.read",
    "models.read",
    "memory.read",
    "knowledge.read",
    "presets.read",
    "media.read",
    "voice",
    "workspace.read",
    "automation.read",
    "skills.read",
    "settings.read",
    "stats.read",
    "llm.complete",
    // Generic host aliases
    "network",
    "websocket",
    "clipboard",
    "chat.read",
    "notifications",
    "fs.read",
];

/// 校验插件清单字段合法性（防非法 ID、目录穿越 `entry` 及重名工具）。
pub fn validate_manifest(manifest: &PluginManifest) -> Result<(), String> {
    let id = manifest.id.trim();
    if id.is_empty()
        || id.len() > 64
        || id.starts_with('.')
        || !id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.')
        || id.contains("..")
    {
        return Err(format!("插件 ID 不合法：{id}"));
    }
    if manifest.name.trim().is_empty() {
        return Err("插件名称不能为空。".to_string());
    }
    let entry = manifest.entry.trim();
    let needs_js =
        !manifest.tools.is_empty() || !manifest.hooks.is_empty() || manifest.runtime.is_some();
    if needs_js && entry.is_empty() {
        return Err("插件声明了工具/钩子/守护运行时，但缺少 com.mine.mio 入口脚本。".to_string());
    }
    if !entry.is_empty()
        && (entry.starts_with('/') || entry.contains('\\') || entry.contains(".."))
    {
        return Err(format!("插件入口路径不安全：{entry}"));
    }

    let mut seen_tools = HashSet::new();
    for tool in &manifest.tools {
        let tname = tool.name.trim();
        if tname.is_empty() {
            return Err("插件声明的工具名称不能为空。".to_string());
        }
        if !seen_tools.insert(tname.to_string()) {
            return Err(format!("插件内存在重复工具名：{tname}"));
        }
    }
    Ok(())
}

/// 三档安装期风险围栏评估（一级常规 / 二级隐私提醒 / 三级高敏强制二次确认，覆盖权限与 `mcp.json` 服务器）。
pub fn classify_risk(manifest: &PluginManifest) -> PluginRiskReport {
    let mut tier = PluginPermissionTier::Tier1Routine;
    let mut warnings = Vec::new();

    for perm in &manifest.permissions {
        let p = perm.trim().to_ascii_lowercase();
        if TIER3_PERMS
            .iter()
            .any(|k| p == *k || p.starts_with(&format!("{k}:")))
        {
            tier = tier.max(PluginPermissionTier::Tier3HighRisk);
            warnings.push(format!(
                "高敏权限「{perm}」：可能读写敏感凭据、修改数据或执行外部控制，必须二次确认。"
            ));
        } else if TIER2_PERMS
            .iter()
            .any(|k| p == *k || p.starts_with(&format!("{k}:")))
        {
            tier = tier.max(PluginPermissionTier::Tier2Privacy);
            warnings.push(format!(
                "隐私权限「{perm}」：可能读取会话、记忆、知识库或媒体资产。"
            ));
        }
    }

    if !manifest.hooks.is_empty()
        && !manifest
            .permissions
            .iter()
            .any(|p| p.trim().eq_ignore_ascii_case("agent.hooks"))
    {
        tier = tier.max(PluginPermissionTier::Tier3HighRisk);
        warnings.push(
            "插件声明了生命周期钩子（hooks）但未声明 `agent.hooks` 权限：需高敏二次确认，运行期未授权钩子将被拦截。"
                .to_string(),
        );
    }

    for srv in &manifest.mcp_servers {
        match srv.transport {
            McpTransport::Stdio => {
                tier = tier.max(PluginPermissionTier::Tier3HighRisk);
                warnings.push(format!(
                    "本地 MCP 子进程「{}」（{}）：将在宿主机启动外部进程，必须二次确认。",
                    srv.name, srv.command
                ));
            }
            McpTransport::Http | McpTransport::Sse => {
                tier = tier.max(PluginPermissionTier::Tier2Privacy);
                warnings.push(format!(
                    "远端 MCP 服务器「{}」（{}）：将向外部服务端发送上下文与工具参数。",
                    srv.name, srv.url
                ));
            }
        }
    }

    PluginRiskReport {
        requires_second_confirm: tier == PluginPermissionTier::Tier3HighRisk,
        tier,
        warnings,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mio_model::McpServer;
    use serde_json::json;

    fn base_manifest() -> PluginManifest {
        PluginManifest {
            id: "risk.demo".into(),
            name: "Risk Demo".into(),
            version: "1.0.0".into(),
            ..Default::default()
        }
    }

    #[test]
    fn classify_risk_flags_unguarded_hooks_tier3_aliases_and_stdio_mcp() {
        // 1. 声明 hooks 但未声明 agent.hooks：必须升至 Tier3HighRisk 并要求二次确认
        let mut unguarded_hooks = base_manifest();
        unguarded_hooks.hooks = vec![json!({ "event": "turn.before", "handler": "on_turn" })];
        let r_hooks = classify_risk(&unguarded_hooks);
        assert_eq!(r_hooks.tier, PluginPermissionTier::Tier3HighRisk);
        assert!(r_hooks.requires_second_confirm);
        assert!(r_hooks.warnings.iter().any(|w| w.contains("agent.hooks")));

        // 2. 通用宿主高敏别名（含大小写与冒号作用域）必须升至 Tier3HighRisk
        let mut alias_manifest = base_manifest();
        alias_manifest.permissions = vec!["FS.WRITE:/workspace".into(), "shell".into()];
        let r_alias = classify_risk(&alias_manifest);
        assert_eq!(r_alias.tier, PluginPermissionTier::Tier3HighRisk);
        assert!(r_alias.requires_second_confirm);
        assert_eq!(r_alias.warnings.len(), 2);

        // 3. 本地 STDIO MCP 必须升至 Tier3HighRisk
        let mut stdio_manifest = base_manifest();
        stdio_manifest.mcp_servers = vec![McpServer {
            id: "s1".into(),
            name: "Local CLI".into(),
            transport: McpTransport::Stdio,
            url: String::new(),
            command: "npx".into(),
            args: vec![],
            headers_json: String::new(),
            enabled: true,
        }];
        let r_stdio = classify_risk(&stdio_manifest);
        assert_eq!(r_stdio.tier, PluginPermissionTier::Tier3HighRisk);
        assert!(r_stdio.requires_second_confirm);
    }

    #[test]
    fn classify_risk_keeps_routine_and_privacy_plugins_without_second_confirm() {
        // 正例 1：纯一级权限无二次确认
        let mut routine = base_manifest();
        routine.permissions = vec!["http".into(), "runtime".into()];
        let r_routine = classify_risk(&routine);
        assert_eq!(r_routine.tier, PluginPermissionTier::Tier1Routine);
        assert!(!r_routine.requires_second_confirm);
        assert!(r_routine.warnings.is_empty());

        // 正例 2：二级隐私权限 + HTTP MCP 升至 Tier2Privacy，但不需要二次确认
        let mut privacy = base_manifest();
        privacy.permissions = vec!["sessions.read".into(), "fs.read:/docs".into()];
        privacy.mcp_servers = vec![McpServer {
            id: "h1".into(),
            name: "Remote Docs".into(),
            transport: McpTransport::Http,
            url: "https://docs.example.com/mcp".into(),
            command: String::new(),
            args: vec![],
            headers_json: String::new(),
            enabled: true,
        }];
        let r_privacy = classify_risk(&privacy);
        assert_eq!(r_privacy.tier, PluginPermissionTier::Tier2Privacy);
        assert!(!r_privacy.requires_second_confirm);
        assert_eq!(r_privacy.warnings.len(), 3);
    }
}
