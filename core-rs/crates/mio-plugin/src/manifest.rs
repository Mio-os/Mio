use mio_model::{PluginManifest, PluginPermissionTier, PluginRiskReport};
use std::collections::HashSet;

const TIER3_PERMS: &[&str] = &[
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

const TIER2_PERMS: &[&str] = &[
    "network",
    "http",
    "websocket",
    "clipboard",
    "chat.read",
    "memory.read",
    "memory.write",
    "notifications",
    "fs.read",
];

/// 校验插件清单字段合法性（防非法 ID、目录穿越 `entry` 及重名工具）。
pub fn validate_manifest(manifest: &PluginManifest) -> Result<(), String> {
    let id = manifest.id.trim();
    if id.is_empty()
        || id.len() > 64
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
    if entry.is_empty() || entry.starts_with('/') || entry.contains('\\') || entry.contains("..") {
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

/// 三档安装期风险围栏评估（一级常规 / 二级隐私提醒 / 三级高敏强制二次确认）。
pub fn classify_risk(manifest: &PluginManifest) -> PluginRiskReport {
    let mut tier = PluginPermissionTier::Tier1Routine;
    let mut warnings = Vec::new();

    for perm in &manifest.permissions {
        let p = perm.trim().to_ascii_lowercase();
        if TIER3_PERMS.iter().any(|k| p == *k || p.starts_with(&format!("{k}:"))) {
            tier = tier.max(PluginPermissionTier::Tier3HighRisk);
            warnings.push(format!("高敏权限「{perm}」：可能读写宿主机文件或执行外部命令，必须二次确认。"));
        } else if TIER2_PERMS.iter().any(|k| p == *k || p.starts_with(&format!("{k}:"))) {
            tier = tier.max(PluginPermissionTier::Tier2Privacy);
            warnings.push(format!("隐私/外联权限「{perm}」：可能访问网络、聊天记录或记忆数据。"));
        }
    }

    PluginRiskReport {
        requires_second_confirm: tier == PluginPermissionTier::Tier3HighRisk,
        tier,
        warnings,
    }
}
