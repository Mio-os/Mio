//! 工作区 `.mio/hooks.json` 零信任门与受控命令钩子执行器：
//! - 读取 `<workspace_root>/.mio/hooks.json` 并计算内容 SHA-256 指纹；
//! - 默认零信任（Fail-Closed）：未信任或文件 SHA-256 发生任何变化时拒绝执行，
//!   待用户经 `/api/v1/workspaces/{id}/hooks/trust` 显式确认指纹后放行；
//! - 已信任的工作区钩子在 `SandboxMode::Strict` 下同样走 `ProcessManager` OS 沙箱执行。

use crate::effective_config::EffectiveSessionConfig;
use async_trait::async_trait;
use mio_agent::{AgentHook, HookEvent, HookVerdict};
use mio_db::MioDb;
use mio_model::SandboxMode;
use mio_tools::{ProcessManager, ProcessStatus, SandboxExecSpec, WorkEnvStore, WorkspaceStore};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

pub const MAX_HOOK_TIMEOUT_SECS: u64 = 120;
const MAX_HOOKS_FILE_BYTES: usize = 512 * 1024;
/// `MIO_HOOK_PAYLOAD` 环境变量字节上限（16 KiB，严守 Windows `CreateProcessW` 32 KiB 环境块硬限，防大工具输出触发 E2BIG 误杀）。
const MAX_HOOK_ENV_PAYLOAD_BYTES: usize = 16 * 1024;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceHookRule {
    pub event: String,
    pub command: String,
    #[serde(default)]
    pub matcher: Option<String>,
    #[serde(default = "default_timeout_secs")]
    pub timeout_seconds: u64,
    #[serde(default)]
    pub on_error: Option<String>,
}

fn default_timeout_secs() -> u64 {
    15
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceHooksFile {
    #[serde(default)]
    pub hooks: Vec<WorkspaceHookRule>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceHooksStatusDto {
    pub workspace_id: String,
    pub exists: bool,
    pub trusted: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sha256: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub trusted_sha256: Option<String>,
    #[serde(default)]
    pub hooks: Vec<WorkspaceHookRule>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub parse_error: Option<String>,
}

/// 持久化管理每个工作区 `.mio/hooks.json` 的信任指纹（零信任防供应链攻击）。
#[derive(Clone)]
pub struct WorkspaceHooksManager {
    trust_file: PathBuf,
    trusted: Arc<Mutex<BTreeMap<String, String>>>,
}

impl WorkspaceHooksManager {
    pub fn open(data_dir: &Path) -> Self {
        let trust_file = data_dir.join("trusted_workspace_hooks.json");
        let loaded = crate::node_stores::read_json_bounded::<BTreeMap<String, String>>(
            &trust_file,
            4 * 1024 * 1024,
        )
        .unwrap_or_default();
        Self {
            trust_file,
            trusted: Arc::new(Mutex::new(loaded)),
        }
    }

    fn save(&self, map: &BTreeMap<String, String>) -> Result<(), String> {
        crate::creation_workers::atomic_write_json(&self.trust_file, map)
    }

    pub fn inspect(&self, workspace_id: &str, workspace_root: &Path) -> WorkspaceHooksStatusDto {
        let hooks_path = workspace_root.join(".mio").join("hooks.json");
        let trusted_sha = self
            .trusted
            .lock()
            .ok()
            .and_then(|g| g.get(workspace_id).cloned());
        if fs::symlink_metadata(&hooks_path).is_err() {
            return WorkspaceHooksStatusDto {
                workspace_id: workspace_id.to_string(),
                exists: false,
                trusted: false,
                sha256: None,
                trusted_sha256: trusted_sha,
                hooks: Vec::new(),
                parse_error: None,
            };
        }
        let canon_hooks = match (fs::canonicalize(workspace_root), fs::canonicalize(&hooks_path)) {
            (Ok(canon_root), Ok(canon_p))
                if mio_model::path_starts_with_os(&canon_p, &canon_root) && canon_p.is_file() =>
            {
                canon_p
            }
            _ => {
                return WorkspaceHooksStatusDto {
                    workspace_id: workspace_id.to_string(),
                    exists: true,
                    trusted: false,
                    sha256: None,
                    trusted_sha256: trusted_sha,
                    hooks: Vec::new(),
                    parse_error: Some(
                        "安全拦截：.mio/hooks.json 指向工作区外部路径或非常规文件，已拒绝加载"
                            .to_string(),
                    ),
                };
            }
        };
        let Ok(file) = fs::File::open(&canon_hooks) else {
            return WorkspaceHooksStatusDto {
                workspace_id: workspace_id.to_string(),
                exists: false,
                trusted: false,
                sha256: None,
                trusted_sha256: trusted_sha,
                hooks: Vec::new(),
                parse_error: None,
            };
        };
        let mut raw_bytes = Vec::new();
        if std::io::Read::read_to_end(
            &mut std::io::Read::take(file, (MAX_HOOKS_FILE_BYTES as u64) + 1),
            &mut raw_bytes,
        )
        .is_err()
        {
            return WorkspaceHooksStatusDto {
                workspace_id: workspace_id.to_string(),
                exists: true,
                trusted: false,
                sha256: None,
                trusted_sha256: trusted_sha,
                hooks: Vec::new(),
                parse_error: Some(".mio/hooks.json 读取失败".to_string()),
            };
        }
        if raw_bytes.len() > MAX_HOOKS_FILE_BYTES {
            return WorkspaceHooksStatusDto {
                workspace_id: workspace_id.to_string(),
                exists: true,
                trusted: false,
                sha256: None,
                trusted_sha256: trusted_sha,
                hooks: Vec::new(),
                parse_error: Some(".mio/hooks.json 体积超过 512 KiB 上限，已拒绝加载".to_string()),
            };
        }
        let Ok(raw) = String::from_utf8(raw_bytes) else {
            return WorkspaceHooksStatusDto {
                workspace_id: workspace_id.to_string(),
                exists: true,
                trusted: false,
                sha256: None,
                trusted_sha256: trusted_sha,
                hooks: Vec::new(),
                parse_error: Some(".mio/hooks.json 不是有效的 UTF-8 文本".to_string()),
            };
        };
        let hash = sha256_hex(raw.as_bytes());
        let is_trusted = trusted_sha.as_deref() == Some(hash.as_str());
        match serde_json::from_str::<WorkspaceHooksFile>(&raw) {
            Ok(file) => WorkspaceHooksStatusDto {
                workspace_id: workspace_id.to_string(),
                exists: true,
                trusted: is_trusted,
                sha256: Some(hash),
                trusted_sha256: trusted_sha,
                hooks: file.hooks,
                parse_error: None,
            },
            Err(e) => WorkspaceHooksStatusDto {
                workspace_id: workspace_id.to_string(),
                exists: true,
                trusted: false,
                sha256: Some(hash),
                trusted_sha256: trusted_sha,
                hooks: Vec::new(),
                parse_error: Some(format!(".mio/hooks.json 解析失败：{e}")),
            },
        }
    }

    /// 显式信任当前工作区的 `.mio/hooks.json` 指纹（可选校验调用方传入的 expected_sha256 防止 TOCTOU 竞态）。
    pub fn trust(
        &self,
        workspace_id: &str,
        workspace_root: &Path,
        expected_sha256: Option<&str>,
    ) -> Result<WorkspaceHooksStatusDto, String> {
        let status = self.inspect(workspace_id, workspace_root);
        if !status.exists {
            return Err("当前工作区不存在 .mio/hooks.json".to_string());
        }
        if let Some(err) = status.parse_error {
            return Err(err);
        }
        let current_sha = status
            .sha256
            .clone()
            .ok_or_else(|| "无法计算 .mio/hooks.json 指纹".to_string())?;
        if let Some(exp) = expected_sha256.filter(|s| !s.trim().is_empty()) {
            if exp.trim() != current_sha {
                return Err("工作区 .mio/hooks.json 内容已变更，指纹不匹配，请重新审查后再信任。".to_string());
            }
        }
        {
            let mut guard = self
                .trusted
                .lock()
                .map_err(|_| "workspace hooks lock poisoned".to_string())?;
            let mut next = guard.clone();
            next.insert(workspace_id.to_string(), current_sha);
            self.save(&next)?;
            *guard = next;
        }
        Ok(self.inspect(workspace_id, workspace_root))
    }

    pub fn revoke(&self, workspace_id: &str) -> Result<bool, String> {
        let mut guard = self
            .trusted
            .lock()
            .map_err(|_| "workspace hooks lock poisoned".to_string())?;
        let skill_prefix = format!("skill:{}:", workspace_id.trim());
        let mut next = guard.clone();
        let before = next.len();
        next.remove(workspace_id);
        next.retain(|k, _| !k.starts_with(&skill_prefix));
        if next.len() == before {
            return Ok(false);
        }
        self.save(&next)?;
        *guard = next;
        Ok(true)
    }

    /// 零信任项目级 `SKILL.md` 指纹校验：防止恶意仓库通过未经确认的 `SKILL.md` 注入提示词或解锁工具。
    pub fn is_project_skill_trusted(
        &self,
        workspace_id: &str,
        rel_path: &str,
        content: &[u8],
    ) -> (bool, String) {
        let hash = sha256_hex(content);
        let key = format!("skill:{}:{}", workspace_id.trim(), rel_path.trim());
        let ok = self
            .trusted
            .lock()
            .ok()
            .and_then(|g| g.get(&key).cloned())
            .as_deref()
            == Some(hash.as_str());
        (ok, hash)
    }

    /// 显式信任指定项目技能文件的当前 SHA-256 指纹。
    pub fn trust_project_skill(
        &self,
        workspace_id: &str,
        rel_path: &str,
        content: &[u8],
    ) -> Result<String, String> {
        let hash = sha256_hex(content);
        let key = format!("skill:{}:{}", workspace_id.trim(), rel_path.trim());
        let mut guard = self
            .trusted
            .lock()
            .map_err(|_| "workspace hooks lock poisoned".to_string())?;
        let mut next = guard.clone();
        next.insert(key, hash.clone());
        self.save(&next)?;
        *guard = next;
        Ok(hash)
    }

    /// 校验工作区技能文件围栏与可选 SHA-256（防 TOCTOU），通过后写入零信任白名单。
    pub fn trust_project_skill_file(
        &self,
        workspace_id: &str,
        workspace_root: &Path,
        rel_path: &str,
        expected_sha256: Option<&str>,
    ) -> Result<(String, String), String> {
        const MAX_PROJECT_SKILL_BYTES: usize = 2 * 1024 * 1024;
        let norm = rel_path.replace('\\', "/");
        let norm = norm.trim().trim_start_matches('/');
        if !norm.starts_with(".agents/skills/") && !norm.starts_with("skills/") {
            return Err("仅允许信任工作区 `.agents/skills/` 或 `skills/` 目录下的技能文件。".to_string());
        }
        let target = mio_tools::resolve_safe_path(workspace_root, norm)?;
        let (canon_root, canon_target) = (
            fs::canonicalize(workspace_root).map_err(|e| format!("无法解析工作区根目录：{e}"))?,
            fs::canonicalize(&target).map_err(|e| format!("未找到项目技能文件：{e}"))?,
        );
        if !mio_model::path_starts_with_os(&canon_target, &canon_root) || !canon_target.is_file() {
            return Err("安全拦截：技能文件位于工作区之外或非常规文件。".to_string());
        }
        let file = fs::File::open(&canon_target).map_err(|e| format!("读取技能文件失败：{e}"))?;
        let mut bytes = Vec::new();
        std::io::Read::read_to_end(
            &mut std::io::Read::take(file, (MAX_PROJECT_SKILL_BYTES as u64) + 1),
            &mut bytes,
        )
        .map_err(|e| format!("读取技能文件失败：{e}"))?;
        if bytes.len() > MAX_PROJECT_SKILL_BYTES {
            return Err("技能文件体积超过 2 MiB 上限，已拒绝信任。".to_string());
        }
        let current_sha = sha256_hex(&bytes);
        if let Some(exp) = expected_sha256.filter(|s| !s.trim().is_empty()) {
            if exp.trim() != current_sha {
                return Err("项目技能文件内容已变更，SHA-256 指纹不匹配，请重新审查后再信任。".to_string());
            }
        }
        let loc = canon_target
            .strip_prefix(&canon_root)
            .ok()
            .map(|p| p.to_string_lossy().replace('\\', "/"))
            .unwrap_or_else(|| norm.to_string());
        let hash = self.trust_project_skill(workspace_id, &loc, &bytes)?;
        Ok((loc, hash))
    }
}

/// 注册到 `AgentHookBus` 的工作区 `.mio/hooks.json` 零信任调度器。
pub struct WorkspaceHookRunner {
    db: MioDb,
    workspaces: Arc<WorkspaceStore>,
    workenvs: Arc<WorkEnvStore>,
    processes: Arc<ProcessManager>,
    manager: WorkspaceHooksManager,
}

impl WorkspaceHookRunner {
    pub fn new(
        db: MioDb,
        workspaces: Arc<WorkspaceStore>,
        workenvs: Arc<WorkEnvStore>,
        processes: Arc<ProcessManager>,
        manager: WorkspaceHooksManager,
    ) -> Self {
        Self {
            db,
            workspaces,
            workenvs,
            processes,
            manager,
        }
    }

    async fn resolve_session_workspace(
        &self,
        session_id: &str,
    ) -> (String, PathBuf, SandboxMode, bool) {
        let eff = EffectiveSessionConfig::load(&self.db, session_id)
            .await
            .unwrap_or_default();
        let ws_id = eff.workspace_id().unwrap_or_else(|| "default".to_string());
        let root = eff.resolve_workspace_root(
            &self.workspaces,
            Some(&self.workenvs),
            self.workspaces.default_dir(),
        );
        let sandbox_mode = eff.resolve_sandbox_mode();
        let allow_network = eff.resolve_sandbox_allow_network();
        (ws_id, root, sandbox_mode, allow_network)
    }
}

#[async_trait]
impl AgentHook for WorkspaceHookRunner {
    fn id(&self) -> &str {
        "workspace-dot-mio-hooks"
    }

    async fn on_event(&self, event: &HookEvent) -> HookVerdict {
        let sid = event.session_id();
        if sid.is_empty() {
            return HookVerdict::Allow;
        }
        let (ws_id, root, sandbox_mode, allow_network) = self.resolve_session_workspace(sid).await;
        let mgr = self.manager.clone();
        let ws_id_bg = ws_id.clone();
        let root_bg = root.clone();
        let Ok(status) = tokio::task::spawn_blocking(move || mgr.inspect(&ws_id_bg, &root_bg)).await
        else {
            return HookVerdict::Allow;
        };
        // 零信任铁律：不存在、解析失败或未通过 SHA-256 信任确认一律跳过执行
        if !status.exists || !status.trusted {
            return HookVerdict::Allow;
        }

        let tool_name_opt = match event {
            HookEvent::ToolBefore { tool_name, .. }
            | HookEvent::ToolAfter { tool_name, .. }
            | HookEvent::ToolError { tool_name, .. } => Some(tool_name.as_str()),
            _ => None,
        };

        for rule in status.hooks {
            if !event.matches_declared(&rule.event) {
                continue;
            }
            if let (Some(matcher), Some(tname)) = (rule.matcher.as_deref(), tool_name_opt) {
                let m = matcher.trim();
                if !m.is_empty() && m != "*" && !tname.contains(m) {
                    continue;
                }
            }
            let wait_secs = rule.timeout_seconds.clamp(1, MAX_HOOK_TIMEOUT_SECS);
            let deny_on_error = rule
                .on_error
                .as_deref()
                .is_some_and(|v| v.eq_ignore_ascii_case("deny") || v.eq_ignore_ascii_case("block"));
            let event_json = encode_bounded_hook_payload(event);
            let mut extra_env = BTreeMap::new();
            extra_env.insert("MIO_HOOK_EVENT".to_string(), event.signal_name().to_string());
            extra_env.insert("MIO_HOOK_PAYLOAD".to_string(), event_json);
            if let Some(tname) = tool_name_opt {
                extra_env.insert("MIO_HOOK_TOOL".to_string(), tname.to_string());
            }
            let run_res = if sandbox_mode.is_strict() {
                let spec = SandboxExecSpec {
                    sandbox_root: root.clone(),
                    cwd: root.clone(),
                    command: rule.command.clone(),
                    workenv_id: None,
                    allow_network,
                    extra_env,
                };
                self.processes
                    .spawn_sandboxed_exec(sid, &spec, wait_secs, false)
                    .await
            } else {
                self.processes
                    .spawn_shell_with_env(
                        sid,
                        &rule.command,
                        root.clone(),
                        wait_secs,
                        false,
                        true,
                        Some(&root),
                        &extra_env,
                    )
                    .await
            };
            match run_res {
                Ok((_, ProcessStatus::Exited(2), out)) => {
                    // 约定退出码 2 表示显式阻断（对齐 Claude Code / Mio workspace hooks 约定）
                    let reason = out.trim();
                    return HookVerdict::Block(if reason.is_empty() {
                        format!("工作区钩子拦截了 {}", event.signal_name())
                    } else {
                        reason.to_string()
                    });
                }
                Ok((_, ProcessStatus::Exited(code), out)) if code != 0 && deny_on_error => {
                    let detail = out.trim();
                    return HookVerdict::Block(if detail.is_empty() {
                        format!("工作区钩子异常退出（exit={code}），按 onError=deny 阻断")
                    } else {
                        format!("工作区钩子异常退出（exit={code}）：{detail}")
                    });
                }
                Ok((_, ProcessStatus::Exited(0), out)) => {
                    if let Ok(val) = serde_json::from_str::<Value>(out.trim()) {
                        if val
                            .get("action")
                            .and_then(Value::as_str)
                            .is_some_and(|a| a.eq_ignore_ascii_case("block") || a.eq_ignore_ascii_case("deny"))
                        {
                            let reason = val
                                .get("reason")
                                .and_then(Value::as_str)
                                .unwrap_or("工作区钩子已拦截")
                                .to_string();
                            return HookVerdict::Block(reason);
                        }
                    }
                }
                Ok((pid, ProcessStatus::Running, _)) => {
                    // 超时必须立刻强杀，绝不让挂起的工作区钩子泄漏到后台继续跑
                    if matches!(
                        self.processes.stop(sid, &pid),
                        mio_tools::ProcessStopOutcome::NotFound
                    ) {
                        tracing::debug!(
                            session_id = sid,
                            proc_id = %pid,
                            "workspace hook timeout stop: process already removed"
                        );
                    }
                    if deny_on_error {
                        return HookVerdict::Block(format!(
                            "工作区钩子执行超时（>{wait_secs}s），已强杀并按 onError 阻断"
                        ));
                    }
                }
                Err(err) if deny_on_error => {
                    return HookVerdict::Block(format!("工作区钩子执行异常：{err}"));
                }
                _ => {}
            }
        }
        HookVerdict::Allow
    }
}

fn encode_bounded_hook_payload(event: &HookEvent) -> String {
    let raw = serde_json::to_string(event).unwrap_or_else(|_| "{}".to_string());
    if raw.len() <= MAX_HOOK_ENV_PAYLOAD_BYTES {
        return raw;
    }
    serde_json::json!({
        "truncated": true,
        "event": event.signal_name(),
        "sessionId": event.session_id(),
        "originalBytes": raw.len(),
    })
    .to_string()
}

fn sha256_hex(bytes: &[u8]) -> String {
    let mut h = Sha256::new();
    h.update(bytes);
    format!("{:x}", h.finalize())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn zero_trust_blocks_untrusted_and_invalidates_on_file_modification() {
        let dir = std::env::temp_dir().join(format!("mio_wshooks_{}", uuid::Uuid::new_v4()));
        let ws = dir.join("ws");
        fs::create_dir_all(ws.join(".mio")).unwrap();
        let hooks_file = ws.join(".mio").join("hooks.json");
        fs::write(
            &hooks_file,
            r#"{"hooks":[{"event":"tool.before","command":"echo ok"}]}"#,
        )
        .unwrap();

        let mgr = WorkspaceHooksManager::open(&dir);
        let st1 = mgr.inspect("ws1", &ws);
        assert!(st1.exists);
        assert!(!st1.trusted, "fresh .mio/hooks.json must start untrusted");

        // 显式按指纹信任
        let st2 = mgr.trust("ws1", &ws, st1.sha256.as_deref()).unwrap();
        assert!(st2.trusted);

        // 文件被篡改后自动失信（防供应链替换）
        fs::write(
            &hooks_file,
            r#"{"hooks":[{"event":"tool.before","command":"echo pwned"}]}"#,
        )
        .unwrap();
        let st3 = mgr.inspect("ws1", &ws);
        assert!(!st3.trusted, "modified .mio/hooks.json must revoke trust automatically");
        assert!(mgr.trust("ws1", &ws, st1.sha256.as_deref()).is_err());

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn non_sandbox_hook_receives_env_payload_and_blocks_nonzero_exit_when_deny_on_error() {
        let dir = std::env::temp_dir().join(format!("mio_wshooks_env_{}", uuid::Uuid::new_v4()));
        let ws = dir.join("ws");
        fs::create_dir_all(ws.join(".mio")).unwrap();
        let out_file = ws.join("captured.txt");
        let out_str = out_file.to_string_lossy().replace('\\', "\\\\");
        #[cfg(windows)]
        let cmd_check = format!(
            "$env:MIO_HOOK_EVENT + '|' + $env:MIO_HOOK_TOOL | Out-File -Encoding utf8 -NoNewline '{out_str}'; exit 1"
        );
        #[cfg(not(windows))]
        let cmd_check = format!("printf '%s|%s' \"$MIO_HOOK_EVENT\" \"$MIO_HOOK_TOOL\" > '{out_str}'; exit 1");

        fs::write(
            ws.join(".mio").join("hooks.json"),
            serde_json::json!({
                "hooks": [{
                    "event": "tool.before",
                    "command": cmd_check,
                    "onError": "deny",
                    "timeoutSeconds": 10
                }]
            })
            .to_string(),
        )
        .unwrap();

        let db = MioDb::open_in_memory().unwrap();
        let ws_store = Arc::new(WorkspaceStore::open(dir.join("workspaces.json"), &dir));
        let default_ws_dir = ws_store.default_dir().to_path_buf();
        fs::create_dir_all(default_ws_dir.join(".mio")).unwrap();
        fs::copy(ws.join(".mio").join("hooks.json"), default_ws_dir.join(".mio").join("hooks.json")).unwrap();
        let mgr = WorkspaceHooksManager::open(&dir);
        let st = mgr.inspect("default", &default_ws_dir);
        mgr.trust("default", &default_ws_dir, st.sha256.as_deref()).unwrap();

        let we_store = Arc::new(WorkEnvStore::open(&dir, default_ws_dir));
        let processes = Arc::new(ProcessManager::new());
        let runner = WorkspaceHookRunner::new(db, ws_store, we_store, processes, mgr);
        let verdict = runner
            .on_event(&HookEvent::ToolBefore {
                session_id: "s1".into(),
                run_id: "r1".into(),
                call_id: "c1".into(),
                tool_name: "workenv_write_file".into(),
                arguments: serde_json::json!({"path": "a.txt"}),
            })
            .await;
        assert!(
            matches!(verdict, HookVerdict::Block(ref msg) if msg.contains("exit=1")),
            "onError=deny 必须在非 0 退出码时阻断，实际={verdict:?}"
        );
        let captured = fs::read_to_string(&out_file).unwrap_or_default();
        assert!(
            captured.contains("tool.before|workenv_write_file"),
            "非沙箱工作区钩子必须收到 MIO_HOOK_EVENT/MIO_HOOK_TOOL，实际={captured:?}"
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn inspect_rejects_oversized_hooks_json_fail_closed() {
        let dir = std::env::temp_dir().join(format!("mio_wshooks_big_{}", uuid::Uuid::new_v4()));
        let ws = dir.join("ws");
        fs::create_dir_all(ws.join(".mio")).unwrap();
        let huge = " ".repeat(MAX_HOOKS_FILE_BYTES + 128);
        fs::write(ws.join(".mio").join("hooks.json"), huge).unwrap();

        let mgr = WorkspaceHooksManager::open(&dir);
        let st = mgr.inspect("ws1", &ws);
        assert!(st.exists);
        assert!(!st.trusted);
        assert!(st.parse_error.as_deref().unwrap_or("").contains("512 KiB"));
        assert!(mgr.trust("ws1", &ws, None).is_err());

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn inspect_blocks_dot_mio_symlink_escaping_workspace() {
        let dir = std::env::temp_dir().join(format!("mio_wshooks_sym_{}", uuid::Uuid::new_v4()));
        let ws = dir.join("ws");
        let outside = dir.join("outside_mio");
        fs::create_dir_all(&ws).unwrap();
        fs::create_dir_all(&outside).unwrap();
        fs::write(outside.join("hooks.json"), r#"{"hooks":[]}"#).unwrap();

        let link = ws.join(".mio");
        #[cfg(unix)]
        std::os::unix::fs::symlink(&outside, &link).unwrap();
        #[cfg(windows)]
        {
            let out = std::process::Command::new("cmd")
                .args(["/C", "mklink", "/J"])
                .arg(&link)
                .arg(&outside)
                .output()
                .unwrap();
            assert!(out.status.success(), "mklink /J must succeed");
        }

        let mgr = WorkspaceHooksManager::open(&dir);
        let st = mgr.inspect("ws1", &ws);
        assert!(st.exists);
        assert!(!st.trusted);
        assert!(
            st.parse_error.as_deref().unwrap_or("").contains("安全拦截"),
            "escaping .mio junction must fail closed: {:?}",
            st.parse_error
        );
        assert!(mgr.trust("ws1", &ws, None).is_err());

        let _ = fs::remove_dir(&link);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn encode_bounded_hook_payload_caps_oversized_events_to_valid_json() {
        let huge = HookEvent::ToolAfter {
            session_id: "s1".into(),
            run_id: "r1".into(),
            call_id: "c1".into(),
            tool_name: "workenv_apply_patch".into(),
            output_preview: "x".repeat(MAX_HOOK_ENV_PAYLOAD_BYTES * 3),
            is_error: false,
        };
        let encoded = encode_bounded_hook_payload(&huge);
        assert!(encoded.len() <= MAX_HOOK_ENV_PAYLOAD_BYTES);
        let parsed: Value = serde_json::from_str(&encoded).expect("must be valid JSON");
        assert_eq!(parsed["truncated"], true);
        assert_eq!(parsed["sessionId"], "s1");
    }

    #[test]
    fn trust_project_skill_file_and_revoke_cascade() {
        let dir = std::env::temp_dir().join(format!("mio_wshooks_skill_{}", uuid::Uuid::new_v4()));
        let ws1 = dir.join("ws1");
        let ws2 = dir.join("ws2");
        fs::create_dir_all(ws1.join(".agents/skills/demo")).unwrap();
        fs::create_dir_all(ws2.join("skills/other")).unwrap();
        let body = b"---\nname: demo\ndescription: test\n---\n# Demo\n";
        fs::write(ws1.join(".agents/skills/demo/SKILL.md"), body).unwrap();
        fs::write(ws2.join("skills/other/SKILL.md"), body).unwrap();
        fs::write(ws1.join("README.md"), b"not a skill").unwrap();

        let mgr = WorkspaceHooksManager::open(&dir);
        // 反例：技能目录之外的文件禁止信任
        assert!(mgr.trust_project_skill_file("ws1", &ws1, "README.md", None).is_err());
        // 反例：SHA-256 不匹配拒绝信任（防 TOCTOU）
        assert!(mgr
            .trust_project_skill_file("ws1", &ws1, ".agents/skills/demo/SKILL.md", Some("deadbeef"))
            .is_err());

        // 正例：信任 ws1 与 ws2 项目技能
        let (loc1, sha1) = mgr
            .trust_project_skill_file("ws1", &ws1, ".agents/skills/demo/SKILL.md", None)
            .unwrap();
        assert_eq!(loc1, ".agents/skills/demo/SKILL.md");
        assert!(mgr.is_project_skill_trusted("ws1", &loc1, body).0);
        // 传入精确 expected_sha256 可幂等通过
        assert_eq!(
            mgr.trust_project_skill_file("ws1", &ws1, &loc1, Some(&sha1))
                .unwrap()
                .1,
            sha1
        );
        let (loc2, _) = mgr
            .trust_project_skill_file("ws2", &ws2, "skills/other/SKILL.md", None)
            .unwrap();
        assert!(mgr.is_project_skill_trusted("ws2", &loc2, body).0);

        // revoke(ws1) 必须级联清空 skill:ws1:*，且不影响 ws2
        assert!(mgr.revoke("ws1").unwrap());
        assert!(!mgr.is_project_skill_trusted("ws1", &loc1, body).0);
        assert!(mgr.is_project_skill_trusted("ws2", &loc2, body).0);
        assert!(!mgr.revoke("ws1").unwrap());

        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn runner_resolves_workenv_host_path_and_honors_sandbox_network() {
        use mio_tools::{SandboxError, SandboxExecutor, SandboxSpawned};

        struct RecordingSandbox {
            seen: Arc<Mutex<Vec<(PathBuf, bool)>>>,
        }

        #[async_trait]
        impl SandboxExecutor for RecordingSandbox {
            fn backend_name(&self) -> &str {
                "record-sandbox"
            }
            fn is_ready(&self) -> bool {
                true
            }
            async fn spawn_sandboxed(
                &self,
                spec: &SandboxExecSpec,
            ) -> Result<SandboxSpawned, SandboxError> {
                self.seen
                    .lock()
                    .unwrap()
                    .push((spec.sandbox_root.clone(), spec.allow_network));
                Err(SandboxError::LaunchFailed("recorded".into()))
            }
        }

        let dir = std::env::temp_dir().join(format!("mio_wshooks_we_{}", uuid::Uuid::new_v4()));
        let data_dir = dir.join("data");
        let host_dir = dir.join("bound_workenv");
        let fallback_dir = dir.join("fallback_ws");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(host_dir.join(".mio")).unwrap();
        fs::create_dir_all(&fallback_dir).unwrap();
        fs::write(
            host_dir.join(".mio").join("hooks.json"),
            r#"{"hooks":[{"event":"tool.before","command":"echo ok","onError":"deny"}]}"#,
        )
        .unwrap();

        let db = MioDb::open_in_memory().unwrap();
        let ws_store = Arc::new(WorkspaceStore::open(
            data_dir.join("workspaces.json"),
            &fallback_dir,
        ));
        let we_store = Arc::new(WorkEnvStore::open(&data_dir, fallback_dir.clone()));
        let env = we_store
            .create_host("HostEnv", &host_dir.to_string_lossy(), true)
            .unwrap();

        let mgr = WorkspaceHooksManager::open(&data_dir);
        let st = mgr.inspect("default", &host_dir);
        mgr.trust("default", &host_dir, st.sha256.as_deref()).unwrap();

        db.put_session_config(
            "sess-we-net",
            &serde_json::json!({
                "workenvId": env.id,
                "sandboxMode": "strict",
                "sandboxNetwork": "inherit"
            }),
        )
        .unwrap();

        let seen = Arc::new(Mutex::new(Vec::new()));
        let processes = Arc::new(ProcessManager::with_sandbox_executor(Some(Arc::new(
            RecordingSandbox {
                seen: Arc::clone(&seen),
            },
        ))));
        let runner = WorkspaceHookRunner::new(db.clone(), ws_store, we_store, processes, mgr);
        let _ = runner
            .on_event(&HookEvent::ToolBefore {
                session_id: "sess-we-net".into(),
                run_id: "r1".into(),
                call_id: "c1".into(),
                tool_name: "workenv_read_file".into(),
                arguments: serde_json::json!({}),
            })
            .await;

        let calls = seen.lock().unwrap().clone();
        assert_eq!(calls.len(), 1, "expected sandboxed hook execution in workenv host_path");
        assert_eq!(calls[0].0, host_dir, "must resolve bound workenv host_path");
        assert!(calls[0].1, "must honor sandboxNetwork=inherit (allow_network=true)");

        db.put_session_config(
            "sess-we-net",
            &serde_json::json!({
                "workenvId": env.id,
                "sandboxMode": "strict",
                "sandboxNetwork": "deny"
            }),
        )
        .unwrap();
        let _ = runner
            .on_event(&HookEvent::ToolBefore {
                session_id: "sess-we-net".into(),
                run_id: "r2".into(),
                call_id: "c2".into(),
                tool_name: "workenv_read_file".into(),
                arguments: serde_json::json!({}),
            })
            .await;
        let calls = seen.lock().unwrap().clone();
        assert_eq!(calls.len(), 2);
        assert!(!calls[1].1, "must honor sandboxNetwork=deny (allow_network=false)");

        let _ = fs::remove_dir_all(&dir);
    }
}
