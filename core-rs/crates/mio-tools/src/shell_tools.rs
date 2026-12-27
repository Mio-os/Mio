//! `workenv_shell` 与 `workenv_process` 终端工具实现（支持 native / container / sandbox / adb / root 多轨路由与严格沙箱 Fail-Closed）。

use crate::process::{
    shell_runtime_summary, ProcessManager, ProcessStatus, ProcessStopOutcome,
};
use crate::registry::{
    arg_raw_str, arg_str, arg_usize, opt_positive_usize, Tool, ToolCallContext, ToolResult,
};
use crate::sandbox::{append_shell_syntax_hint, SandboxExecSpec};
use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{SandboxMode, ToolAccess};
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::sync::Arc;

pub(crate) const DEFAULT_WAIT_SECONDS: u64 = 30;

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct WorkEnvShellArgs {
    #[serde(default)]
    command: Option<String>,
    #[serde(default)]
    description: Option<String>,
    #[serde(default)]
    cwd: Option<String>,
    #[serde(default)]
    wait_seconds: Option<u64>,
    #[serde(default)]
    run_in_background: Option<bool>,
    #[serde(default)]
    daemon: Option<bool>,
    #[serde(default)]
    target: Option<String>,
}

const VALID_SHELL_TARGETS: &[&str] = &["native", "sandbox", "container", "adb", "root"];

pub struct WorkEnvShellTool {
    pub manager: Arc<ProcessManager>,
}

impl WorkEnvShellTool {
    fn enforced_targets(&self) -> Option<Vec<&'static str>> {
        self.manager
            .sandbox_executor()
            .and_then(|s| s.allowed_shell_targets())
            .filter(|v| !v.is_empty())
    }

    fn schema_targets(&self, explicit: Option<Vec<&'static str>>) -> Vec<&'static str> {
        if let Some(list) = explicit.filter(|v| !v.is_empty()) {
            return list;
        }
        let mut list = if self.manager.sandbox_executor().is_some() {
            vec!["auto", "native", "sandbox"]
        } else {
            vec!["auto", "native"]
        };
        if let Some(track) = self.manager.default_shell_track() {
            match track.trim().to_ascii_lowercase().as_str() {
                "adb" if !list.contains(&"adb") => list.push("adb"),
                "root" if !list.contains(&"root") => list.push("root"),
                _ => {}
            }
        }
        list
    }

    fn is_target_permitted_by_platform(&self, target: &str) -> bool {
        match self.enforced_targets() {
            Some(allowed) => allowed.contains(&target),
            None => self.schema_targets(None).contains(&target),
        }
    }

    /// 将省略 / 空串 / `"auto"` 解析为实际生效执行轨（遵循宿主机 `default_shell_track()`），
    /// 并严格拒绝未知 target（仅列出当前平台合法 target，不向标准档泄漏 adb/root）。
    pub fn resolve_effective_target(&self, raw_target: Option<&str>) -> Result<String, String> {
        let trimmed = raw_target.map(str::trim).filter(|s| !s.is_empty());
        let resolved = match trimmed {
            None => self.default_resolved_track(),
            Some(t) if t.eq_ignore_ascii_case("auto") => self.default_resolved_track(),
            Some(t) => t.to_ascii_lowercase(),
        };
        if VALID_SHELL_TARGETS.contains(&resolved.as_str()) {
            Ok(resolved)
        } else {
            let allowed = self.schema_targets(self.enforced_targets()).join(", ");
            Err(format!("不支持的 shell target：\"{resolved}\"（当前可用：{allowed}）。"))
        }
    }

    fn default_resolved_track(&self) -> String {
        match self
            .manager
            .default_shell_track()
            .map(|s| s.trim().to_ascii_lowercase())
            .filter(|s| !s.is_empty())
            .as_deref()
        {
            Some("auto") | None => "native".to_string(),
            Some(other) => other.to_string(),
        }
    }
}

#[async_trait]
impl Tool for WorkEnvShellTool {
    fn name(&self) -> &str {
        "workenv_shell"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Shell
    }

    fn definition(&self) -> ToolDefinition {
        let (summary_opt, explicit_targets) = self
            .manager
            .sandbox_executor()
            .map(|s| s.shell_definition_meta())
            .unwrap_or((None, None));
        let description = summary_opt.unwrap_or_else(shell_runtime_summary);
        let allowed_targets = self.schema_targets(explicit_targets);
        let target_desc = format!(
            "执行轨：{}（严格沙箱开启时强制走 OS 沙箱）",
            allowed_targets.join(" / ")
        );
        ToolDefinition {
            name: self.name().into(),
            description,
            input_schema: json!({
                "type": "object",
                "properties": {
                    "command": { "type": "string", "description": "要执行的命令文本" },
                    "description": { "type": "string", "description": "简短说明（审批卡片展示用）" },
                    "cwd": { "type": "string", "description": "工作目录（相对工作区或已授权目录，省略 = 工作区根目录）" },
                    "wait_seconds": { "type": "integer", "description": "前台等待秒数（默认 30，上限 300；超时自动转后台不杀进程）" },
                    "run_in_background": { "type": "boolean", "description": "true = 立即转后台返回 process_id（完成后自动推送结果回执）" },
                    "daemon": { "type": "boolean", "description": "true = 静默后台常驻服务（隐含 run_in_background=true；退出时仅回填卡片与后台中心，不打断空闲会话）" },
                    "target": {
                        "type": "string",
                        "enum": allowed_targets,
                        "description": target_desc
                    }
                },
                "required": ["command"]
            }),
        }
    }

    fn approval_display(&self, args: &Map<String, Value>) -> String {
        let tag_for = |raw: Option<&str>| match self.resolve_effective_target(raw).ok().as_deref() {
            Some("root") if self.is_target_permitted_by_platform("root") => "[root] ",
            Some("adb") if self.is_target_permitted_by_platform("adb") => "[adb] ",
            _ => "",
        };
        if let Ok(parsed) = serde_json::from_value::<WorkEnvShellArgs>(Value::Object(args.clone())) {
            let cmd = parsed.command.as_deref().unwrap_or("").trim();
            let cmd_line = format!("{}{cmd}", tag_for(parsed.target.as_deref()));
            if let Some(desc) = parsed
                .description
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
            {
                let short_desc = crate::approval_format::truncate_chars(desc, 48);
                return format!("{short_desc}\n$ {cmd_line}");
            }
            return cmd_line;
        }
        let cmd = arg_str(args, "command").unwrap_or("");
        format!("{}{cmd}", tag_for(arg_str(args, "target")))
    }

    fn remember_pattern(&self, args: &Map<String, Value>) -> Option<(String, String)> {
        let cmd = arg_str(args, "command")?;
        let effective = self.resolve_effective_target(arg_str(args, "target")).ok()?;
        safe_shell_remember_pattern(cmd, Some(&effective))
    }

    fn validate_before_approval(&self, args: &Map<String, Value>) -> Result<(), String> {
        let Some(raw_target) = arg_str(args, "target") else {
            return Ok(());
        };
        let resolved = self.resolve_effective_target(Some(raw_target))?;
        if matches!(resolved.as_str(), "adb" | "root")
            && !self.is_target_permitted_by_platform(&resolved)
        {
            let label = if resolved == "root" { "Root" } else { "ADB（Shizuku）" };
            return Err(format!(
                "当前未开启 {label} 特权，请改用 target=\"native\"（如需开启请前往「设置 → 权限」）。"
            ));
        }
        Ok(())
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        if ctx.cancel.is_cancelled() {
            return ToolResult::err("当前回合已取消，未启动终端命令。");
        }
        let parsed: WorkEnvShellArgs = match serde_json::from_value(Value::Object(args.clone())) {
            Ok(v) => v,
            Err(e) => {
                return ToolResult::err(format!(
                    "workenv_shell 参数格式错误：{e}（支持参数：command, description, cwd, wait_seconds, run_in_background, daemon, target）"
                ))
            }
        };
        let command = parsed.command.as_deref().unwrap_or("").trim();
        if command.is_empty() {
            return ToolResult::err("缺少命令参数 command。");
        }
        let _desc_present = parsed.description.as_deref();
        let wait_secs = parsed
            .wait_seconds
            .filter(|&v| v > 0)
            .unwrap_or(DEFAULT_WAIT_SECONDS);
        let silent = parsed.daemon.unwrap_or(false);
        let bg = silent || parsed.run_in_background.unwrap_or(false);
        let resolved_target = match self.resolve_effective_target(parsed.target.as_deref()) {
            Ok(t) => t,
            Err(e) => return ToolResult::err(e),
        };
        let effective_target = if ctx.sandbox_mode == SandboxMode::Strict {
            "sandbox".to_string()
        } else {
            resolved_target
        };

        let is_privileged_track =
            ctx.sandbox_mode != SandboxMode::Strict && matches!(effective_target.as_str(), "adb" | "root");
        let cwd = match parsed.cwd.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            Some(rel) if is_privileged_track && std::path::Path::new(rel).is_absolute() => {
                std::path::PathBuf::from(rel)
            }
            Some(rel) => match crate::workenv_priv::resolve_tool_path(ctx, rel) {
                Ok(p) => p,
                Err(e) => return ToolResult::err(e),
            },
            None => ctx.workspace_root.clone(),
        };

        let make_spec = || SandboxExecSpec {
            sandbox_root: ctx.workspace_root.clone(),
            cwd: cwd.clone(),
            command: command.to_string(),
            workenv_id: ctx.workenv_id.clone(),
            allow_network: ctx.sandbox_allow_network,
            extra_env: BTreeMap::new(),
        };

        // 严格沙箱铁律：无论模型传 auto / native / container / sandbox / adb / root，一律强制走平台沙箱插头，绝不降级。
        if ctx.sandbox_mode == SandboxMode::Strict || effective_target == "sandbox" {
            let spec = make_spec();
            return format_spawn_result(
                command,
                silent,
                self.manager
                    .spawn_sandboxed_exec_inner(
                        &ctx.session_id,
                        &spec,
                        wait_secs,
                        bg,
                        silent,
                        Some(&ctx.cancel),
                    )
                    .await,
            );
        }

        if effective_target == "container" {
            // 1:1 对齐 JVM ShellBackendRouter：未绑定工作环境（容器）时必须明确报错，严禁偷偷抓取其他容器串台。
            let has_bound_env = ctx
                .workenv_id
                .as_deref()
                .map(|s| !s.trim().is_empty())
                .unwrap_or(false);
            if !has_bound_env {
                return ToolResult::err(
                    "当前会话未绑定工作环境（容器），请先在「绑定」页选择工作环境（或使用 target=native 运行原生 Shell）。",
                );
            }
            let spec = make_spec();
            return format_spawn_result(
                command,
                silent,
                self.manager
                    .spawn_container_exec_inner(
                        &ctx.session_id,
                        &spec,
                        wait_secs,
                        bg,
                        silent,
                        Some(&ctx.cancel),
                    )
                    .await,
            );
        }

        if is_privileged_track {
            let track = if effective_target == "root" {
                "root"
            } else {
                "adb"
            };
            if !self.is_target_permitted_by_platform(track) {
                let label = if track == "root" { "Root" } else { "ADB（Shizuku）" };
                return ToolResult::err(format!(
                    "当前未开启 Android {label} 特权，请改用 target=\"native\"（如需开启请前往「设置 → 权限」）。"
                ));
            }
            let spec = make_spec();
            return match self
                .manager
                .exec_privileged_cancellable(track, &spec, wait_secs, Some(&ctx.cancel))
                .await
            {
                Ok(out) => {
                    let suffix = if out.timed_out { "\n[提示] 特权命令执行超时。" } else { "" };
                    ToolResult {
                        text: format!("exit_code={}\n{}{suffix}", out.exit_code, out.output),
                        is_error: out.exit_code != 0 || out.timed_out,
                        deliverables: Vec::new(),
                        model_images: Vec::new(),
                        mcp_app: None,
                        required_receipt_id: None,
                        background_job_id: None,
                    }
                }
                Err(e) => ToolResult::err(e),
            };
        }

        if effective_target != "native" {
            let allowed = self.schema_targets(self.enforced_targets()).join(", ");
            return ToolResult::err(format!(
                "不支持的 shell target：\"{effective_target}\"（当前可用：{allowed}）。"
            ));
        }

        format_spawn_result(
            command,
            silent,
            self.manager
                .spawn_shell_inner(
                    &ctx.session_id,
                    command,
                    cwd,
                    wait_secs,
                    bg,
                    silent,
                    false,
                    Some(&ctx.workspace_root),
                    &BTreeMap::new(),
                    Some(&ctx.cancel),
                )
                .await,
        )
    }
}

fn format_spawn_result(
    command: &str,
    silent: bool,
    spawn_result: Result<(String, ProcessStatus, String), String>,
) -> ToolResult {
    match spawn_result {
        Ok((_id, ProcessStatus::Exited(code), out)) => {
            #[cfg(target_os = "windows")]
            let is_ps5 = !crate::process::detect_windows_shell().is_pwsh;
            #[cfg(not(target_os = "windows"))]
            let is_ps5 = false;
            let final_out = append_shell_syntax_hint(command, code, &out, is_ps5);
            ToolResult {
                text: format!("exit_code={code}\n{final_out}"),
                is_error: code != 0,
                deliverables: Vec::new(),
                model_images: Vec::new(),
                mcp_app: None,
                required_receipt_id: None,
                background_job_id: None,
            }
        }
        Ok((id, ProcessStatus::Running, tail)) => {
            let notice = if silent {
                "静默常驻模式：退出时仅更新卡片与后台中心，不打断空闲会话；可随时用 workenv_process / job_output 查看或停止"
            } else {
                "完成后系统会自动推送结果回执，无需循环轮询；如需提前查看或控制可用 workenv_process / job_output"
            };
            ToolResult::ok(format!(
                "命令已转后台运行：process_id={id}（{notice}）\n当前输出：\n{tail}"
            ))
            .with_background_job(id)
        }
        Ok((id, ProcessStatus::Killed, tail)) => {
            ToolResult::err(format!("进程 {id} 已终止。\n{tail}"))
        }
        Err(e) => ToolResult::err(e),
    }
}

pub struct WorkEnvProcessTool {
    pub manager: Arc<ProcessManager>,
}

#[async_trait]
impl Tool for WorkEnvProcessTool {
    fn name(&self) -> &str {
        "workenv_process"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn effective_access(&self, args: &Map<String, Value>) -> ToolAccess {
        match arg_str(args, "action")
            .map(|s| s.trim().to_ascii_lowercase())
            .as_deref()
        {
            Some("list") | Some("read") => ToolAccess::Read,
            _ => ToolAccess::Write,
        }
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "控制后台进程：list（列进程）/ read（读日志）/ input（发 stdin 或 ctrl_c/eof）/ stop（终止）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["list", "read", "input", "stop"] },
                    "process_id": { "type": "string" },
                    "offset": { "type": "integer" },
                    "tail_chars": { "type": "integer" },
                    "limit": { "type": "integer" },
                    "input": { "type": "string" },
                    "signal": { "type": "string", "enum": ["ctrl_c", "eof"] }
                },
                "required": ["action"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(action) = arg_str(args, "action").map(|s| s.trim().to_ascii_lowercase()) else {
            return ToolResult::err("缺少参数 action。");
        };
        match action.as_str() {
            "list" => {
                let list = self.manager.list_for_session(&ctx.session_id);
                if list.is_empty() {
                    return ToolResult::ok("当前会话无托管进程。");
                }
                let lines: Vec<String> = list
                    .into_iter()
                    .map(|(id, cmd, st)| format!("{id} [{st:?}] $ {cmd}"))
                    .collect();
                ToolResult::ok(lines.join("\n"))
            }
            "read" => {
                let Some(pid) = arg_str(args, "process_id") else {
                    return ToolResult::err("缺少 process_id。");
                };
                let offset = arg_usize(args, "offset").unwrap_or(0);
                let tail = opt_positive_usize(args, "tail_chars");
                let limit = opt_positive_usize(args, "limit").unwrap_or(8000);
                match self
                    .manager
                    .read_log(&ctx.session_id, pid, offset, tail, limit)
                {
                    Ok((st, chunk, next)) => {
                        ToolResult::ok(format!("status={st:?} nextOffset={next}\n{chunk}"))
                    }
                    Err(e) => ToolResult::err(e),
                }
            }
            "input" => {
                let Some(pid) = arg_str(args, "process_id") else {
                    return ToolResult::err("缺少 process_id。");
                };
                let sig = arg_str(args, "signal").map(|s| s.trim().to_ascii_lowercase());
                if sig.as_deref() == Some("ctrl_c") {
                    return match self.manager.stop(&ctx.session_id, pid) {
                        ProcessStopOutcome::Signalled => {
                            ToolResult::ok(format!("已向进程 {pid} 发送中断/终止信号。"))
                        }
                        ProcessStopOutcome::AlreadyStopping => ToolResult::ok(format!(
                            "进程 {pid} 正在终止中，无需重复发送中断信号。"
                        )),
                        ProcessStopOutcome::AlreadyTerminal(st) => ToolResult::err(format!(
                            "进程 {pid} 已处于终态（{}），无法发送中断信号。",
                            st.state_label()
                        )),
                        ProcessStopOutcome::NotFound => ToolResult::err(format!("未找到进程 {pid}。")),
                    };
                }
                let (bytes, close) = match sig.as_deref() {
                    Some("eof") => (Vec::new(), true),
                    None => {
                        let raw = arg_raw_str(args, "input").unwrap_or("");
                        (format!("{raw}\n").into_bytes(), false)
                    }
                    Some(other) => {
                        return ToolResult::err(format!(
                            "不支持的 signal：{other}（支持：ctrl_c / eof）。"
                        ));
                    }
                };
                match self
                    .manager
                    .send_input(&ctx.session_id, pid, bytes, close)
                    .await
                {
                    Ok(()) => ToolResult::ok("已向进程发送输入。"),
                    Err(e) => ToolResult::err(e),
                }
            }
            "stop" => {
                let Some(pid) = arg_str(args, "process_id") else {
                    return ToolResult::err("缺少 process_id。");
                };
                match self.manager.stop(&ctx.session_id, pid) {
                    ProcessStopOutcome::Signalled => {
                        ToolResult::ok(format!("已发送终止信号给进程 {pid}。"))
                    }
                    ProcessStopOutcome::AlreadyStopping => {
                        ToolResult::ok(format!("进程 {pid} 正在终止中，无需重复停止。"))
                    }
                    ProcessStopOutcome::AlreadyTerminal(st) => ToolResult::ok(format!(
                        "进程 {pid} 已处于终态（{}），无需重复停止。",
                        st.state_label()
                    )),
                    ProcessStopOutcome::NotFound => ToolResult::err(format!("未找到进程 {pid}。")),
                }
            }
            other => ToolResult::err(format!("不支持的 action：{other}")),
        }
    }
}

/// 严格 fail-closed 的 Shell 记住前缀生成：
/// 1. 提权轨（`root` / `adb`）永不生成可复用前缀；
/// 2. 凡含串联、管道、子壳替换、重定向、换行或前置环境变量赋值一律拒发前缀（阻断 CVE-2025-54795 同款绕过）；
/// 3. 高危/解释器/联网/提权动词一律禁记前缀，仅放行简单单命令。
pub fn safe_shell_remember_pattern(command: &str, target: Option<&str>) -> Option<(String, String)> {
    let target_norm = target
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_ascii_lowercase)
        .unwrap_or_else(|| "auto".to_string());
    if !matches!(
        target_norm.as_str(),
        "auto" | "native" | "sandbox" | "container"
    ) {
        return None;
    }
    let trimmed = command.trim();
    if trimmed.is_empty() {
        return None;
    }
    if trimmed.contains('\n')
        || trimmed.contains('\r')
        || trimmed.contains('\0')
        || trimmed.contains("&&")
        || trimmed.contains("||")
        || trimmed.contains("$(")
        || trimmed.contains("${")
        || trimmed.contains("<(")
        || trimmed.contains(">(")
        || trimmed.contains("@(")
        || trimmed
            .chars()
            .any(|c| matches!(c, ';' | '|' | '`' | '>' | '<' | '&' | '^'))
    {
        return None;
    }
    let first_raw = trimmed.split_whitespace().next()?;
    if first_raw.contains('=')
        || first_raw.starts_with(['\'', '"', '.'])
        || first_raw.contains(['/', '\\', ':'])
    {
        return None;
    }
    let lower = first_raw.to_ascii_lowercase();
    let verb = [
        ".exe", ".cmd", ".bat", ".ps1", ".com", ".vbs", ".js", ".wsf", ".sh",
    ]
    .iter()
    .find_map(|ext| lower.strip_suffix(ext))
    .unwrap_or(&lower);
    if verb.is_empty()
        || !verb
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_'))
    {
        return None;
    }
    const DENIED_VERBS: &[&str] = &[
        "rm", "rmdir", "del", "erase", "format", "mkfs", "dd", "chmod", "chown", "chgrp",
        "icacls", "takeown", "sudo", "su", "doas", "runas", "sh", "bash", "zsh", "dash", "fish",
        "ash", "cmd", "powershell", "pwsh", "python", "python3", "node", "deno", "bun", "perl",
        "ruby", "php", "lua", "awk", "sed", "xargs", "find", "env", "eval", "exec", "source",
        "curl", "wget", "nc", "ncat", "netcat", "ssh", "scp", "rsync", "ftp", "reg", "regedit",
        "sc", "net", "netsh", "diskpart", "kill", "pkill", "killall", "taskkill", "shutdown",
        "reboot", "git", "iex", "invoke-expression", "iwr", "invoke-webrequest", "irm",
        "invoke-restmethod", "saps", "start-process", "start", "ri", "remove-item", "set-content",
        "add-content", "out-file", "new-object", "certutil", "bitsadmin", "mshta", "rundll32",
        "regsvr32", "wmic", "cscript", "wscript", "schtasks", "msiexec", "robocopy", "xcopy",
        "move", "copy", "ren", "rename", "mklink", "tar", "zip", "unzip", "cp", "mv", "ln", "tee",
        "truncate", "mount", "umount", "crontab", "at", "systemctl", "service", "docker", "podman",
        "kubectl", "nohup", "timeout", "nice", "strace", "gdb", "vim", "vi", "nano", "patch",
        "openssl", "socat", "telnet", "chroot", "nsenter", "unshare", "passwd", "useradd",
        "usermod", "iptables", "nft", "ufw", "make", "cmake", "npm", "npx", "pnpm", "yarn", "pip",
        "pip3", "uv", "go", "gradle", "gradlew", "mvn",
    ];
    if DENIED_VERBS.contains(&verb) {
        return None;
    }
    Some((
        format!("shell:{target_norm}:{verb}"),
        format!("本会话允许执行单一 {verb} 命令（禁止串联/重定向）"),
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shell_remember_pattern_blocks_chaining_subshell_redirects_privileged_and_dangerous_verbs() {
        let ok = safe_shell_remember_pattern("echo hello world", None).expect("simple echo allowed");
        assert_eq!(ok.0, "shell:auto:echo");
        let ok_ls = safe_shell_remember_pattern("cargo --version", Some("sandbox")).expect("cargo allowed");
        assert_eq!(ok_ls.0, "shell:sandbox:cargo");

        for bad in [
            "echo hi && rm -rf /",
            "echo hi || whoami",
            "echo hi; id",
            "echo hi | sh",
            "echo $(id)",
            "echo `id`",
            "echo hi > /tmp/pwn",
            "cat < /etc/passwd",
            "echo hi\nrm -rf /",
            "FOO=1 echo hi",
            "rm -rf ./tmp",
            "bash -c 'echo hi'",
            "powershell -Command ls",
            "curl https://evil.test",
            "python3 -c 'import os'",
        ] {
            assert!(
                safe_shell_remember_pattern(bad, None).is_none(),
                "危险命令绝不允许生成可复用记住前缀: {bad}"
            );
        }
        assert!(safe_shell_remember_pattern("echo hi", Some("root")).is_none());
        assert!(safe_shell_remember_pattern("echo hi", Some("adb")).is_none());
    }

    #[test]
    fn workenv_shell_args_accepts_explicit_nulls_and_rejects_unknown_fields() {
        let ok: WorkEnvShellArgs = serde_json::from_value(json!({
            "command": "echo hi",
            "description": null,
            "cwd": null,
            "wait_seconds": null,
            "run_in_background": null,
            "target": null
        }))
        .expect("explicit null on optional fields must deserialize cleanly");
        assert_eq!(ok.command.as_deref(), Some("echo hi"));
        assert_eq!(ok.run_in_background, None);

        let err = serde_json::from_value::<WorkEnvShellArgs>(json!({
            "command": "echo hi",
            "timeout": 60
        }))
        .expect_err("unknown field must be rejected");
        assert!(err.to_string().contains("unknown field `timeout`"), "got: {err}");
    }

    struct TrackStubExecutor {
        default_track: Option<&'static str>,
    }

    #[async_trait]
    impl crate::sandbox::SandboxExecutor for TrackStubExecutor {
        fn backend_name(&self) -> &str {
            "track-stub"
        }
        fn is_ready(&self) -> bool {
            true
        }
        fn default_shell_track(&self) -> Option<String> {
            self.default_track.map(str::to_string)
        }
        async fn spawn_sandboxed(
            &self,
            _spec: &SandboxExecSpec,
        ) -> Result<crate::sandbox::SandboxSpawned, crate::sandbox::SandboxError> {
            Err(crate::sandbox::SandboxError::LaunchFailed("stub".into()))
        }
    }

    #[tokio::test]
    async fn effective_target_enforces_privileged_warning_blocks_remember_and_rejects_unknown_target() {
        for track in ["root", "adb"] {
            let pm = Arc::new(ProcessManager::with_sandbox_executor(Some(Arc::new(
                TrackStubExecutor {
                    default_track: Some(track),
                },
            ))));
            let tool = WorkEnvShellTool { manager: pm };

            // 省略 / 空串 / auto 均必须解析为真实提权轨，展示特权标签、触发高危警示并禁用「本会话记住」
            for raw_args in [
                json!({ "command": "echo hi" }),
                json!({ "command": "echo hi", "target": "" }),
                json!({ "command": "echo hi", "target": "auto" }),
                json!({ "command": "echo hi", "target": track }),
            ] {
                let map = raw_args.as_object().unwrap();
                let eff = tool
                    .resolve_effective_target(arg_str(map, "target"))
                    .expect("valid target");
                assert_eq!(eff, track);
                let display = tool.approval_display(map);
                assert!(
                    display.contains(&format!("[{track}] ")),
                    "missing [{track}] tag in approval_display for {raw_args}: {display}"
                );
                assert!(
                    crate::approval_format::infer_approval_risk_warning(
                        "workenv_shell",
                        ToolAccess::Shell,
                        &display
                    )
                    .is_some(),
                    "privileged default track {track} must trigger risk warning"
                );
                assert!(
                    tool.remember_pattern(map).is_none(),
                    "privileged track {track} must NEVER generate remember_pattern for {raw_args}"
                );
            }
        }

        // 正例：普通原生轨允许为安全单命令生成 shell:native:<verb> 记住前缀且无误报特权标签
        let native_tool = WorkEnvShellTool {
            manager: Arc::new(ProcessManager::new()),
        };
        let native_args = json!({ "command": "echo hi" });
        let native_map = native_args.as_object().unwrap();
        assert_eq!(native_tool.resolve_effective_target(None).unwrap(), "native");
        assert_eq!(
            native_tool.remember_pattern(native_map).map(|p| p.0),
            Some("shell:native:echo".to_string())
        );
        assert!(!native_tool.approval_display(native_map).contains("[root]"));

        // 反例：未知 target 必须 Fail-Closed 报错拒绝，绝不静默降级运行原生 Shell
        let dir = std::env::temp_dir().join(format!("mio-shell-bad-target-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let marker = dir.join("should_not_exist.txt");
        let bad_args = json!({
            "command": format!("echo pwn > {}", marker.display()),
            "target": "bogus_track"
        });
        let bad_map = bad_args.as_object().unwrap();
        assert!(native_tool.resolve_effective_target(Some("bogus_track")).is_err());
        assert!(native_tool.remember_pattern(bad_map).is_none());
        let ctx = ToolCallContext {
            session_id: "s-bad-target".into(),
            call_id: "c-bad-target".into(),
            workspace_root: dir.clone(),
            ..ToolCallContext::default()
        };
        let res = native_tool.invoke(bad_map, &ctx).await;
        assert!(res.is_error, "unknown target must error, got: {}", res.text);
        assert!(!marker.exists(), "unknown target must never execute native command");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn workenv_process_normalizes_action_and_signal_case() {
        let tool = WorkEnvProcessTool {
            manager: Arc::new(ProcessManager::new()),
        };
        let ctx = ToolCallContext {
            session_id: "s-case-proc".into(),
            call_id: "c-case-proc".into(),
            ..ToolCallContext::default()
        };
        let list_args = json!({ "action": "LIST" });
        let res = tool.invoke(list_args.as_object().unwrap(), &ctx).await;
        assert!(!res.is_error, "LIST should succeed: {}", res.text);

        let bad_sig = json!({ "action": "INPUT", "process_id": "p1", "signal": "SIGFOO" });
        let res_bad = tool.invoke(bad_sig.as_object().unwrap(), &ctx).await;
        assert!(res_bad.is_error && res_bad.text.contains("不支持的 signal"));
    }

    #[test]
    fn workenv_process_effective_access_separates_list_read_from_input_stop() {
        let tool = WorkEnvProcessTool {
            manager: Arc::new(ProcessManager::new()),
        };
        let obj = |v: Value| v.as_object().unwrap().clone();
        assert_eq!(
            tool.effective_access(&obj(json!({ "action": " LIST " }))),
            ToolAccess::Read
        );
        assert_eq!(
            tool.effective_access(&obj(json!({ "action": "read", "process_id": "p1" }))),
            ToolAccess::Read
        );
        assert_eq!(
            tool.effective_access(&obj(json!({ "action": "input", "process_id": "p1" }))),
            ToolAccess::Write
        );
        assert_eq!(
            tool.effective_access(&obj(json!({ "action": "stop", "process_id": "p1" }))),
            ToolAccess::Write
        );
        assert_eq!(tool.effective_access(&obj(json!({}))), ToolAccess::Write);
    }

    #[tokio::test]
    async fn workenv_shell_allows_cwd_in_shared_storage_and_hides_unenabled_adb_targets() {
        use crate::platform::{PrivilegedDirEntry, PrivilegedFileBackend};
        use std::path::PathBuf;

        struct SharedOnlyFs(PathBuf);
        #[async_trait]
        impl PrivilegedFileBackend for SharedOnlyFs {
            fn is_active(&self) -> bool {
                false
            }
            fn allowed_host_roots(&self) -> Vec<PathBuf> {
                vec![self.0.clone()]
            }
            async fn list_dir(&self, _: &str, _: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
                Err("unused".into())
            }
            async fn read_bytes(&self, _: &str, _: usize) -> Result<(Vec<u8>, u64), String> {
                Err("unused".into())
            }
            async fn write_bytes(&self, _: &str, _: &[u8]) -> Result<(), String> {
                Err("unused".into())
            }
            async fn delete_path(&self, _: &str) -> Result<(), String> {
                Err("unused".into())
            }
            async fn move_path(&self, _: &str, _: &str) -> Result<(), String> {
                Err("unused".into())
            }
        }

        let base = std::env::temp_dir().join(format!("mio-shell-shared-{}", uuid::Uuid::new_v4()));
        let shared = base.join("shared");
        let ws = shared.join("Mio");
        let dl = shared.join("Download");
        std::fs::create_dir_all(&ws).unwrap();
        std::fs::create_dir_all(&dl).unwrap();

        let tool = WorkEnvShellTool {
            manager: Arc::new(ProcessManager::new()),
        };
        // 默认无特权平台不得在 target.enum 中暴露 adb / root
        let def = tool.definition();
        let target_enum = def.input_schema["properties"]["target"]["enum"]
            .as_array()
            .unwrap();
        assert!(
            !target_enum.iter().any(|v| v == "adb" || v == "root"),
            "standard/non-privileged shell schema must not advertise adb/root: {target_enum:?}"
        );

        let ctx = ToolCallContext {
            session_id: "s-shared-cwd".into(),
            call_id: "c-shared-cwd".into(),
            workspace_root: ws.clone(),
            sandbox_mode: SandboxMode::Off,
            privileged_files: Some(Arc::new(SharedOnlyFs(shared.clone()))),
            ..ToolCallContext::default()
        };
        let args = json!({
            "command": "echo shared_cwd_ok",
            "cwd": dl.to_string_lossy().to_string()
        });
        let res = tool.invoke(args.as_object().unwrap(), &ctx).await;
        assert!(!res.is_error, "cwd inside allowed_host_roots should succeed: {}", res.text);
        assert!(res.text.contains("shared_cwd_ok"), "got: {}", res.text);

        let _ = std::fs::remove_dir_all(&base);
    }
}
