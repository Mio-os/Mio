//! Android PRoot 严格沙箱执行器插头：
//! - 通过 `AndroidBridgeDispatcher("container", "proot_launch_spec", ...)` 向宿主请求 PRoot 启动规格；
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

#[derive(Debug, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
struct AndroidContainerStatusDto {
    #[serde(default)]
    privilege_tier: String,
    #[serde(default)]
    proot_ready: bool,
    #[serde(default)]
    all_files_granted: bool,
    #[serde(default)]
    shared_storage_root: Option<String>,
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
        let (root_canon, cwd_canon) = if sandbox_strict {
            verify_contained_cwd(&spec.sandbox_root, &spec.cwd)?
        } else {
            self.verify_container_cwd(&spec.sandbox_root, &spec.cwd)?
        };
        let payload = json!({
            "containerId": spec.container_id,
            "sandboxRoot": root_canon.to_string_lossy(),
            "cwd": cwd_canon.to_string_lossy(),
            "command": spec.command,
            "sandboxStrict": sandbox_strict,
            "allowNetwork": spec.allow_network,
        });
        let launch: ProotLaunchSpecDto =
            call_bridge(&self.dispatcher, "container", "proot_launch_spec", payload)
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

    /// 非严格容器模式允许 `cwd` 位于 `sandbox_root` 或宿主实时放行的 `allowed_host_roots`（如 `/storage/emulated/0`）内。
    fn verify_container_cwd(
        &self,
        sandbox_root: &std::path::Path,
        cwd: &std::path::Path,
    ) -> Result<(std::path::PathBuf, std::path::PathBuf), SandboxError> {
        let root_canon = std::fs::canonicalize(sandbox_root).map_err(|e| {
            SandboxError::LaunchFailed(format!(
                "容器工作区根目录不存在或无法访问（{}）：{e}",
                sandbox_root.display()
            ))
        })?;
        if !root_canon.is_dir() {
            return Err(SandboxError::LaunchFailed(format!(
                "容器工作区根目录不是有效目录：{}",
                root_canon.display()
            )));
        }
        let cwd_canon = std::fs::canonicalize(cwd).map_err(|e| {
            SandboxError::LaunchFailed(format!(
                "容器工作目录不存在或无法访问（{}）：{e}",
                cwd.display()
            ))
        })?;
        if !cwd_canon.is_dir() {
            return Err(SandboxError::LaunchFailed(format!(
                "容器工作目录不是有效目录：{}",
                cwd_canon.display()
            )));
        }
        if mio_model::path_eq_os(&cwd_canon, &root_canon)
            || mio_model::path_starts_with_os(&cwd_canon, &root_canon)
        {
            return Ok((root_canon, cwd_canon));
        }
        let allowed_roots: Vec<String> = call_bridge_sync(
            self.dispatcher.as_ref(),
            "host_fs",
            "allowed_host_roots",
            "{}",
        )
        .unwrap_or_default();
        for raw_root in allowed_roots {
            if raw_root.trim().is_empty() {
                continue;
            }
            if let Ok(allowed_canon) = std::fs::canonicalize(raw_root.trim()) {
                if mio_model::path_eq_os(&cwd_canon, &allowed_canon)
                    || mio_model::path_starts_with_os(&cwd_canon, &allowed_canon)
                {
                    return Ok((root_canon, cwd_canon));
                }
            }
        }
        Err(SandboxError::LaunchFailed(format!(
            "容器工作目录超出当前允许访问范围：{}（工作区根：{}）",
            cwd_canon.display(),
            root_canon.display()
        )))
    }

    pub fn probe_ready_live(&self) -> bool {
        let caps: Vec<String> =
            call_bridge_sync(self.dispatcher.as_ref(), "container", "capabilities", "{}")
                .unwrap_or_default();
        caps.iter()
            .any(|c| c == mio_model::capabilities::LINUX_CONTAINER_PROOT)
    }

    fn live_env_status(&self) -> AndroidContainerStatusDto {
        if let Ok(dto) = call_bridge_sync::<AndroidContainerStatusDto>(
            self.dispatcher.as_ref(),
            "container",
            "env_status",
            "{}",
        ) {
            return dto;
        }
        let default_track = call_bridge_sync::<Option<String>>(
            self.dispatcher.as_ref(),
            "container",
            "default_shell_track",
            "{}",
        )
        .ok()
        .flatten()
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| matches!(s.as_str(), "adb" | "root"));
        let privilege_tier = default_track.clone().unwrap_or_else(|| "standard".to_string());
        let shared = call_bridge_sync::<Vec<String>>(
            self.dispatcher.as_ref(),
            "host_fs",
            "allowed_host_roots",
            "{}",
        )
        .unwrap_or_default()
        .into_iter()
        .find(|s| !s.trim().is_empty());
        AndroidContainerStatusDto {
            privilege_tier,
            proot_ready: self.probe_ready_live(),
            all_files_granted: shared.is_some(),
            shared_storage_root: shared,
        }
    }
    fn build_targets_from_status(st: &AndroidContainerStatusDto) -> Vec<&'static str> {
        let tier = st.privilege_tier.trim().to_ascii_lowercase();
        let mut targets = vec!["auto", "native"];
        if st.proot_ready {
            targets.push("sandbox");
            targets.push("container");
        }
        if matches!(tier.as_str(), "adb" | "root") {
            targets.push("adb");
        }
        if tier == "root" {
            targets.push("root");
        }
        targets
    }

    fn build_summary_from_status(st: &AndroidContainerStatusDto) -> String {
        let tier = st.privilege_tier.trim().to_ascii_lowercase();
        let mut env_parts = vec!["Android 原生 Shell (/system/bin/sh)"];
        if st.proot_ready {
            env_parts.push("PRoot Linux 容器 (target=\"container\")");
        }
        match tier.as_str() {
            "root" => env_parts.push("ADB / Root 特权轨 (target=\"adb\"/\"root\")"),
            "adb" => env_parts.push("Shizuku ADB 特权轨 (target=\"adb\")"),
            _ => {}
        }
        let priv_note = if matches!(tier.as_str(), "adb" | "root") {
            ""
        } else {
            "当前为标准权限档（未开启 ADB / Root，请勿调用或向用户索要 ADB/Root）；"
        };
        format!(
            "在工作区执行终端命令（当前可用：{}；{}读写/搜索文件优先用 read_file/grep/glob/edit_file/apply_patch）。",
            env_parts.join(" / "),
            priv_note
        )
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
            Some("手机端尚未安装 PRoot Linux 容器，请先到「设置 → Linux 容器」安装容器后再启用沙箱模式。".to_string())
        }
    }

    fn default_shell_track(&self) -> Option<String> {
        call_bridge_sync::<Option<String>>(
            self.dispatcher.as_ref(),
            "container",
            "default_shell_track",
            "{}",
        )
        .ok()
        .flatten()
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| matches!(s.as_str(), "adb" | "root"))
    }

    fn live_capabilities(&self) -> Vec<String> {
        call_bridge_sync(self.dispatcher.as_ref(), "container", "capabilities", "{}")
            .unwrap_or_default()
    }

    fn allowed_shell_targets(&self) -> Option<Vec<&'static str>> {
        let st = self.live_env_status();
        Some(Self::build_targets_from_status(&st))
    }

    fn shell_summary(&self) -> Option<String> {
        let st = self.live_env_status();
        Some(Self::build_summary_from_status(&st))
    }

    fn shell_definition_meta(&self) -> (Option<String>, Option<Vec<&'static str>>) {
        let st = self.live_env_status();
        (
            Some(Self::build_summary_from_status(&st)),
            Some(Self::build_targets_from_status(&st)),
        )
    }

    fn environment_hint(&self, strict: bool) -> Option<String> {
        if strict {
            return Some(
                "Strict sandbox active: shared storage & ADB/Root tracks disabled".to_string(),
            );
        }
        let st = self.live_env_status();
        let tier = st.privilege_tier.trim().to_ascii_lowercase();
        let storage_str = match (st.all_files_granted, st.shared_storage_root.as_deref()) {
            (true, Some(root)) if !root.trim().is_empty() => {
                format!("Shared storage: {root} (all-files access granted)")
            }
            (true, _) => "Shared storage: granted".to_string(),
            _ => "Shared storage: not granted".to_string(),
        };
        let priv_str = match tier.as_str() {
            "root" => "Privilege: root (ADB & Root enabled)",
            "adb" => "Privilege: adb (Shizuku ADB enabled, Root off)",
            _ => "Privilege: standard (ADB/Shizuku off, Root off; do not ask user for ADB/Root)",
        };
        let proot_str = if st.proot_ready {
            "Container: PRoot ready"
        } else {
            "Container: not installed"
        };
        Some(format!("{storage_str} | {priv_str} | {proot_str}"))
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
            "containerId": spec.container_id,
            "sandboxRoot": spec.sandbox_root.to_string_lossy(),
            "cwd": spec.cwd.to_string_lossy(),
            "command": spec.command,
            "timeoutMs": timeout_secs.saturating_mul(1000),
        });
        let dto: PrivilegedExecOutcomeDto =
            call_bridge(&self.dispatcher, "container", "privileged_exec", payload)
                .await
                .map_err(SandboxError::PrivilegeUnavailable)?;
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

    #[tokio::test]
    async fn android_standard_tier_and_container_cwd_work_end_to_end() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        use std::sync::Mutex;

        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap_or_default()
            .as_nanos();
        let base = std::env::temp_dir().join(format!("mio-sb-bridge-{}-{stamp}", std::process::id()));
        let shared = base.join("shared");
        let ws = shared.join("Mio");
        let dl = shared.join("Download");
        let outside = base.join("outside");
        std::fs::create_dir_all(&ws).unwrap();
        std::fs::create_dir_all(&dl).unwrap();
        std::fs::create_dir_all(&outside).unwrap();

        struct LiveAndroidHost {
            shared: std::path::PathBuf,
            env_status_calls: AtomicUsize,
            proot_launch_cwds: Mutex<Vec<String>>,
        }
        impl AndroidBridgeDispatcher for LiveAndroidHost {
            fn call(&self, domain: &str, op: &str, payload_json: &str) -> Result<String, String> {
                match (domain, op) {
                    ("container", "env_status") => {
                        self.env_status_calls.fetch_add(1, Ordering::SeqCst);
                        Ok(json!({
                            "ok": true,
                            "data": {
                                "privilegeTier": "standard",
                                "prootReady": true,
                                "allFilesGranted": true,
                                "sharedStorageRoot": self.shared.to_string_lossy()
                            }
                        })
                        .to_string())
                    }
                    ("host_fs", "allowed_host_roots") => Ok(json!({
                        "ok": true,
                        "data": [self.shared.to_string_lossy()]
                    })
                    .to_string()),
                    ("container", "proot_launch_spec") => {
                        let v: serde_json::Value = serde_json::from_str(payload_json).unwrap();
                        self.proot_launch_cwds
                            .lock()
                            .unwrap()
                            .push(v["cwd"].as_str().unwrap_or("").to_string());
                        Ok(json!({
                            "ok": false,
                            "error": "stop-after-capture"
                        })
                        .to_string())
                    }
                    ("container", "privileged_exec") => Ok(json!({
                        "ok": false,
                        "error": "当前未开启 Android ADB（Shizuku）特权，请改用 target=native（如需开启请前往「设置 → 权限」）。"
                    })
                    .to_string()),
                    _ => Ok(json!({ "ok": true, "data": [] }).to_string()),
                }
            }
        }

        let host = Arc::new(LiveAndroidHost {
            shared: shared.clone(),
            env_status_calls: AtomicUsize::new(0),
            proot_launch_cwds: Mutex::new(Vec::new()),
        });
        let exec = Arc::new(AndroidProotSandboxExecutor::new(host.clone(), &[]));

        // 1. shell_definition_meta 只触发 1 次 env_status JNI（非 2 次）
        let (summary, targets) = exec.shell_definition_meta();
        assert_eq!(host.env_status_calls.load(Ordering::SeqCst), 1);
        assert_eq!(targets, Some(vec!["auto", "native", "sandbox", "container"]));
        let summary = summary.unwrap();
        assert!(summary.contains("标准权限档") && summary.contains("请勿调用或向用户索要 ADB/Root"));

        // 2. 非严格与严格模式下的 environment_hint 不得矛盾
        let hint_off = exec.environment_hint(false).unwrap();
        assert!(hint_off.contains("all-files access granted") && hint_off.contains("Privilege: standard"));
        let hint_strict = exec.environment_hint(true).unwrap();
        assert!(hint_strict.contains("Strict sandbox active") && !hint_strict.contains("all-files access granted"));

        // 3. Critical #3: 非严格 container 模式允许共享存储 cwd 穿透到 proot_launch_spec；严格沙箱与系统外目录必须拦截
        let dl_spec = SandboxExecSpec {
            sandbox_root: ws.clone(),
            cwd: dl.clone(),
            command: "ls".into(),
            container_id: Some("ctr-1".into()),
            allow_network: true,
            extra_env: BTreeMap::new(),
        };
        let _ = exec.spawn_container(&dl_spec).await;
        assert_eq!(host.proot_launch_cwds.lock().unwrap().len(), 1, "container mode must allow shared-storage cwd");

        let strict_err = exec.spawn_sandboxed(&dl_spec).await.err().expect("strict must reject shared-storage cwd");
        assert!(matches!(strict_err, SandboxError::LaunchFailed(_)));
        assert_eq!(host.proot_launch_cwds.lock().unwrap().len(), 1, "strict rejection must happen before JNI");

        let out_spec = SandboxExecSpec { cwd: outside.clone(), ..dl_spec.clone() };
        let out_err = exec.spawn_container(&out_spec).await.err().expect("outside dir must fail");
        assert!(matches!(out_err, SandboxError::LaunchFailed(_)));

        // 4. exec_privileged 错误归入 PrivilegeUnavailable（绝不误标「沙箱底座」）
        let err = exec.exec_privileged("adb", &dl_spec, 10).await.unwrap_err();
        assert!(matches!(err, SandboxError::PrivilegeUnavailable(_)));
        assert!(!err.to_string().contains("沙箱底座"), "err={err}");

        let _ = std::fs::remove_dir_all(&base);
    }
}
