//! 工具审批摘要与高危警示判定（单一真相源）：
//! - `format_compact_approval_display`：将未定制展示的工具参数收口为简明一行摘要，严禁把几千字原始 JSON 直接塞进审批弹窗；
//! - `infer_approval_risk_warning`：仅对真正高危/删除/特权操作发出简短警示，普通命令与常规写入返回 `None`（对齐 JVM `ToolPolicyRegistry`）。

use mio_model::ToolAccess;
use serde_json::{Map, Value};

const MAX_DISPLAY_CHARS: usize = 160;
const MAX_CODE_PREVIEW_CHARS: usize = 80;

const PRIORITY_KEYS: &[&str] = &[
    "command",
    "path",
    "file_path",
    "source",
    "url",
    "task",
    "prompt",
    "title",
    "name",
    "action",
    "query",
];

/// 按字符数安全截断 UTF-8 字符串，超长时附 `…`。
pub fn truncate_chars(text: &str, max_chars: usize) -> String {
    let trimmed = text.trim();
    if trimmed.chars().count() <= max_chars {
        return trimmed.to_string();
    }
    let keep = max_chars.saturating_sub(1);
    let mut out: String = trimmed.chars().take(keep).collect();
    let end = out.trim_end().len();
    out.truncate(end);
    out.push('…');
    out
}

/// 将任意工具参数压缩为适合审批卡片展示的简短摘要。
pub fn format_compact_approval_display(tool_name: &str, args: &Map<String, Value>) -> String {
    if let Some(patch) = args
        .get("patch")
        .or_else(|| args.get("patch_text"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        return summarize_patch_files(patch);
    }

    if let Some(code) = args
        .get("code")
        .or_else(|| args.get("script"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let lines: Vec<&str> = code.lines().map(str::trim).filter(|l| !l.is_empty()).collect();
        let head = truncate_chars(lines.first().copied().unwrap_or(tool_name), MAX_CODE_PREVIEW_CHARS);
        return if lines.len() > 1 {
            format!("{head}（共 {} 行）", lines.len())
        } else {
            head
        };
    }

    if let (Some(src), Some(dst)) = (
        args.get("source").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()),
        args.get("destination").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()),
    ) {
        return truncate_chars(&format!("{src} -> {dst}"), MAX_DISPLAY_CHARS);
    }

    for key in PRIORITY_KEYS {
        if let Some(val) = args
            .get(*key)
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            return truncate_chars(val, MAX_DISPLAY_CHARS);
        }
    }

    if args.is_empty() {
        return tool_name.to_string();
    }
    let keys: Vec<&str> = args.keys().take(4).map(String::as_str).collect();
    let suffix = if args.len() > 4 { ", …" } else { "" };
    format!("{tool_name}（{}{suffix}）", keys.join(", "))
}

pub fn summarize_patch_files(patch: &str) -> String {
    let mut files: Vec<String> = Vec::new();
    for raw_line in patch.lines() {
        let line = raw_line.trim();
        let candidate = line
            .strip_prefix("*** Add File: ")
            .or_else(|| line.strip_prefix("*** Update File: "))
            .or_else(|| line.strip_prefix("*** Delete File: "))
            .or_else(|| line.strip_prefix("+++ b/"))
            .or_else(|| line.strip_prefix("+++ "));
        if let Some(path) = candidate.map(str::trim).filter(|p| !p.is_empty() && *p != "/dev/null") {
            let owned = path.to_string();
            if !files.contains(&owned) {
                files.push(owned);
            }
        }
    }
    if files.is_empty() {
        return "应用工作区补丁".to_string();
    }
    let shown: Vec<&str> = files.iter().take(3).map(String::as_str).collect();
    if files.len() > 3 {
        format!("应用补丁：{} 等 {} 个文件", shown.join(", "), files.len())
    } else {
        format!("应用补丁：{}", shown.join(", "))
    }
}

/// 仅对真正高危/特权/删除操作输出精简警示文案；常规 Shell 与一般变更返回 `None`。
pub fn infer_approval_risk_warning(
    tool_name: &str,
    access: ToolAccess,
    display_text: &str,
) -> Option<String> {
    if access == ToolAccess::AlwaysAsk {
        return Some("高敏操作，需逐次确认".to_string());
    }
    if tool_name == "workenv_delete_file" {
        return Some("将删除目标文件或目录，请确认路径".to_string());
    }
    if tool_name == "workenv_shell" {
        let lower = display_text.to_ascii_lowercase();
        if lower.contains("[root]")
            || lower.contains("[adb]")
            || lower.contains("sudo ")
            || lower.contains("su -c")
            || lower.contains("runas ")
        {
            return Some("含特权命令，请仔细核对".to_string());
        }
        if is_destructive_shell_text(&lower) {
            return Some("含破坏性命令，执行后可能无法撤销".to_string());
        }
    }
    None
}

fn is_destructive_shell_text(lower: &str) -> bool {
    const HIGH_RISK_SUBSTRS: &[&str] = &[
        "rm -rf",
        "rm -fr",
        "rm -r ",
        "rmdir /s",
        "del /s",
        "del /f",
        "mkfs",
        "dd if=",
        "diskpart",
        "reg delete",
        "shutdown",
        "reboot",
        "git reset --hard",
        "git push --force",
        "git push -f",
    ];
    if HIGH_RISK_SUBSTRS.iter().any(|pat| lower.contains(pat)) {
        return true;
    }
    if lower.contains("remove-item") && lower.contains("-recurse") {
        return true;
    }
    lower
        .split(['\n', ';', '|', '&'])
        .any(|seg| {
            let trimmed = seg.trim().trim_start_matches("$ ").trim();
            trimmed.starts_with("format ")
        })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn compact_display_extracts_human_summary_instead_of_dumping_raw_json() {
        let mut args = Map::new();
        args.insert("prompt".into(), json!("a".repeat(400)));
        args.insert("role".into(), json!("researcher"));
        let out = format_compact_approval_display("agent_run", &args);
        assert!(out.chars().count() <= MAX_DISPLAY_CHARS);
        assert!(out.ends_with('…'));
        assert!(!out.contains("{\"prompt\""));
    }

    #[test]
    fn compact_display_summarizes_patch_and_code_scripts() {
        let mut patch_args = Map::new();
        patch_args.insert(
            "patch".into(),
            json!("*** Begin Patch\n*** Update File: src/a.rs\n@@\n-1\n+2\n*** Add File: src/b.rs\n+hi\n*** End Patch"),
        );
        assert_eq!(
            format_compact_approval_display("workenv_apply_patch", &patch_args),
            "应用补丁：src/a.rs, src/b.rs"
        );

        let mut code_args = Map::new();
        code_args.insert("code".into(), json!("const x = 1;\nconst y = 2;\nreturn x + y;"));
        assert_eq!(
            format_compact_approval_display("code_exec", &code_args),
            "const x = 1;（共 3 行）"
        );
    }

    #[test]
    fn risk_warning_is_none_for_routine_commands_and_present_for_high_risk_ops() {
        assert_eq!(
            infer_approval_risk_warning("workenv_shell", ToolAccess::Shell, "git status"),
            None
        );
        assert_eq!(
            infer_approval_risk_warning("agent_run", ToolAccess::Change, "调研模块"),
            None
        );
        assert!(infer_approval_risk_warning("workenv_shell", ToolAccess::Shell, "rm -rf build").is_some());
        assert!(infer_approval_risk_warning("workenv_shell", ToolAccess::Shell, "[root] ls /data").is_some());
        assert!(infer_approval_risk_warning("workenv_delete_file", ToolAccess::Change, "删除：a.txt").is_some());
        assert!(infer_approval_risk_warning("custom_op", ToolAccess::AlwaysAsk, "op").is_some());
    }
}
