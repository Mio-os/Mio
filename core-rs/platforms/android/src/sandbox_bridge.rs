//! Android PRoot 严格沙箱执行器插头：
//! - 通过 `AndroidBridgeDispatcher("workenv", "proot_launch_spec", ...)` 向宿主请求 PRoot 启动规格；
//! - 严格模式（`sandboxStrict: true`）强制禁止挂载 `/storage/emulated/0` 与所有外部手机存储，仅锁死容器/沙箱工作目录；
//! - 若手机未下载/安装 PRoot 镜像，直接返回 `SandboxError::BackendUnavailable`（Fail-Closed，绝不降级 Android 原生 Shell）。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use mio_tools::{
    verify_contained_cwd, PrivilegedExecOutcome, SandboxError, SandboxExecSpec, SandboxExecutor,
    SandboxSpawned, SENSITIVE_ENV_VARS,
};
use serde::Deserialize;
use serde_json::json;
use std::collections::BTreeMap;
use std::process::Stdio;
use std::sync::Arc;
use tokio::process::Command;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ProotLaunchSpecDto {
    argv: Vec<String>,
    #[serde(default)]
    env: BTreeMap<String, String>,
    #[serde(default)]
    working_directory: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct PrivilegedExecOutcomeDto {
    exit_code: i32,
    #[serde(default)]
    output: String,
    #[serde(default)]
    timed_out: bool,
}

/// 过滤不可信 `extra_env`：阻断敏感凭据、`LD_*`/`DYLD_*`/`PROOT_*`/`ANDROID_*` 劫持变量、
/// Shell 注入及沙箱关键路径变量（`BASH_ENV`/`ENV`/`IFS`/`PATH`/`HOME`/`TEMP`/`TMP`/`TMPDIR`/`MIO_SANDBOX*`/`BOOTCLASSPATH`/`CLASSPATH`）与含 `\0`/`=` 的非法键值。
pub(crate) fn is_allowed_android_extra_env(key: &str, value: &str) -> bool {
    if key.is_empty() || key.contains('\0') || key.contains('=') || value.contains('\0') {
        return false;
    }
    if SENSITIVE_ENV_VARS
        .iter()
        .any(|s| s.eq_ignore_ascii_case(key))
    {
        return false;
    }
    let upper = key.to_ascii_uppercase();
    if upper.starts_with("LD_")
        || upper.starts_with("DYLD_")
        || upper.starts_with("PROOT_")
        || upper.starts_with("ANDROID_")
    {
        return false;
    }
    !matches!(
        upper.as_str(),
        "BASH_ENV"
            | "ENV"
            | "IFS"
            | "PATH"
            | "HOME"
            | "TEMP"
            | "TMP"
            | "TMPDIR"
            | "MIO_SANDBOX"
            | "MIO_SANDBOX_ROOT"
            | "BOOTCLASSPATH"
            | "CLASSPATH"
    )
}

pub struct AndroidProotSandboxExecutor {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidProotSandboxExecutor {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>, _probed_caps: &[String]) -> Self {
        Self { dispatcher }
    }

    async fn spawn_proot(
        &self,
        spec: &SandboxExecSpec,
        sandbox_strict: bool,
    ) -> Result<SandboxSpawned, SandboxError> {
        let (root_canon, cwd_canon) = verify_contained_cwd(&spec.sandbox_root, &spec.cwd)?;
        let payload = json!({
            "workenvId": spec.workenv_id,
            "sandboxRoot": root_canon.to_string_lossy(),
            "cwd": cwd_canon.to_string_lossy(),
            "command": spec.command,
            "sandboxStrict": sandbox_strict,
            "allowNetwork": spec.allow_network,
        });
        let launch: ProotLaunchSpecDto =
            call_bridge(&self.dispatcher, "workenv", "proot_launch_spec", payload)
                .await
                .map_err(|reason| SandboxError::BackendUnavailable {
                    backend: self.backend_name().to_string(),
                    reason,
                })?;

        let Some((program, rest_args)) = launch.argv.split_first() else {
            return Err(SandboxError::LaunchFailed(
                "Android PRoot 启动规格缺少可执行程序路径。".to_string(),
            ));
        };

        let mut cmd = Command::new(program);
        cmd.args(rest_args)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        #[cfg(unix)]
        {
            cmd.process_group(0);
        }
        if let Some(wd) = launch
            .working_directory
            .as_deref()
            .filter(|s| !s.trim().is_empty())
        {
            cmd.current_dir(wd);
        }
        for key in SENSITIVE_ENV_VARS {
            cmd.env_remove(key);
        }
        for (k, v) in launch.env {
            cmd.env(k, v);
        }
        for (k, v) in &spec.extra_env {
            if is_allowed_android_extra_env(k, v) {
                cmd.env(k, v);
            }
        }
        cmd.env("MIO_SANDBOX_ROOT", &root_canon);
        cmd.env(
            "MIO_SANDBOX",
            if sandbox_strict {
                "android_proot_strict"
            } else {
                "android_proot"
            },
        );

        let child = cmd
            .spawn()
            .map_err(|e| SandboxError::LaunchFailed(format!("启动 Android PRoot 进程失败：{e}")))?;
        Ok(SandboxSpawned::from_tokio_child(child, None))
    }

    pub fn probe_ready_live(&self) -> bool {
        let caps: Vec<String> =
            call_bridge_sync(self.dispatcher.as_ref(), "workenv", "capabilities", "{}")
                .unwrap_or_default();
        caps.iter()
            .any(|c| c == mio_model::capabilities::WORKENV_PROOT)
    }
}

#[async_trait]
impl SandboxExecutor for AndroidProotSandboxExecutor {
    fn backend_name(&self) -> &str {
        "android-proot"
    }

    fn is_ready(&self) -> bool {
        self.probe_ready_live()
    }

    fn unavailable_reason(&self) -> Option<String> {
        if self.is_ready() {
            None
        } else {
            Some("手机端尚未安装 PRoot Linux 容器，请先到「设置 → 工作环境」安装容器后再启用沙箱模式。".to_string())
        }
    }

    fn default_shell_track(&self) -> Option<String> {
        call_bridge_sync::<Option<String>>(
            self.dispatcher.as_ref(),
            "workenv",
            "default_shell_track",
            "{}",
        )
        .ok()
        .flatten()
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| matches!(s.as_str(), "adb" | "root"))
    }

    fn live_capabilities(&self) -> Vec<String> {
        call_bridge_sync(self.dispatcher.as_ref(), "workenv", "capabilities", "{}")
            .unwrap_or_default()
    }

    fn shell_summary(&self) -> Option<String> {
        Some("在工作区执行终端命令（当前环境：Android Shell / PRoot 容器 / 可选 Shizuku ADB 与 Root 特权轨；开启严格沙箱模式时强制锁定 PRoot 容器且禁止访问手机外部存储；读写/搜索文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch）。".to_string())
    }

    async fn spawn_sandboxed(&self, spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        self.spawn_proot(spec, true).await
    }

    async fn spawn_container(&self, spec: &SandboxExecSpec) -> Result<SandboxSpawned, SandboxError> {
        self.spawn_proot(spec, false).await
    }

    async fn exec_privileged(
        &self,
        target: &str,
        spec: &SandboxExecSpec,
        timeout_secs: u64,
    ) -> Result<PrivilegedExecOutcome, SandboxError> {
        let payload = json!({
            "target": target,
            "workenvId": spec.workenv_id,
            "sandboxRoot": spec.sandbox_root.to_string_lossy(),
            "cwd": spec.cwd.to_string_lossy(),
            "command": spec.command,
            "timeoutMs": timeout_secs.saturating_mul(1000),
        });
        let dto: PrivilegedExecOutcomeDto =
            call_bridge(&self.dispatcher, "workenv", "privileged_exec", payload)
                .await
                .map_err(|reason| SandboxError::BackendUnavailable {
                    backend: format!("android-{target}"),
                    reason,
                })?;
        Ok(PrivilegedExecOutcome {
            exit_code: dto.exit_code,
            output: dto.output,
            timed_out: dto.timed_out,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn android_extra_env_blocks_linker_proot_and_malformed_vars() {
        for (k, v) in [
            ("LD_PRELOAD", "/data/local/tmp/evil.so"),
            ("LD_LIBRARY_PATH", "/tmp"),
            ("ld_audit", "evil.so"),
            ("DYLD_INSERT_LIBRARIES", "/tmp/evil.dylib"),
            ("PROOT_LOADER", "/tmp/evil_loader"),
            ("PROOT_NO_SECCOMP", "1"),
            ("proot_tmp_dir", "/tmp"),
            ("BASH_ENV", "/tmp/evil.sh"),
            ("ENV", "/tmp/evil.sh"),
            ("IFS", "/"),
            ("PATH", "/tmp/evil-bin"),
            ("HOME", "/data/local/tmp"),
            ("TMPDIR", "/tmp/evil"),
            ("MIO_SANDBOX", "off"),
            ("MIO_SANDBOX_ROOT", "/"),
            ("ANDROID_ROOT", "/tmp/fake"),
            ("BOOTCLASSPATH", "/tmp/evil.dex"),
            ("OPENAI_API_KEY", "sk-secret"),
            ("MIO_SERVER_TOKEN", "tok"),
            ("", "x"),
            ("FOO=BAR", "1"),
            ("FOO\0BAR", "1"),
            ("SAFE_KEY", "val\0evil"),
        ] {
            assert!(
                !is_allowed_android_extra_env(k, v),
                "must block extra_env {k:?}={v:?}"
            );
        }
        assert!(is_allowed_android_extra_env("APP_ENV", "production"));
        assert!(is_allowed_android_extra_env("CUSTOM_OPT", "a=b"));
    }
}
