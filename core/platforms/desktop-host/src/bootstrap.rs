use serde::{Deserialize, Serialize};
use std::fs::File;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

const BOOTSTRAP_STATE_FILE: &str = "bootstrap-state.json";
const TIER2_SENTINEL_FILE: &str = "mio_tier2_cache.sentinel";
const CRASH_LOOP_PRUNE_THRESHOLD: u32 = 2;
const STAMP_STALE_GRACE_SECS: u64 = 2;

static ATOMIC_TMP_SEQ: AtomicU64 = AtomicU64::new(0);

/// 仅允许清理的 Tier-2 WebView2 编译/渲染缓存子目录（绝不触碰 Tier-1 用户数据与 Local Storage / IndexedDB / Cookies）。
const TIER2_WEBVIEW_CACHE_SUBDIRS: &[&[&str]] = &[
    &["EBWebView", "ShaderCache"],
    &["EBWebView", "GPUPersistentCache"],
    &["EBWebView", "Default", "Cache"],
    &["EBWebView", "Default", "Code Cache"],
    &["EBWebView", "Default", "GPUCache"],
    &["EBWebView", "Default", "DawnGraphiteCache"],
    &["EBWebView", "Default", "DawnWebGPUCache"],
    &["EBWebView", "Default", "GrShaderCache"],
];

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BootstrapContext {
    pub app_version: String,
    pub build_hash: String,
    pub native_cold_reason: Option<String>,
    pub portable_mode: bool,
    pub pruned_on_boot: bool,
    pub auto_start_local_sidecar: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct BootstrapStateFile {
    #[serde(default)]
    app_version: Option<String>,
    #[serde(default)]
    build_hash: Option<String>,
    #[serde(default)]
    asset_fingerprint: Option<String>,
    #[serde(default)]
    runtime_fingerprint: Option<String>,
    #[serde(default)]
    schema_version: u32,
    #[serde(default)]
    completed_at_ms: Option<u64>,
    #[serde(default)]
    boot_in_progress: bool,
    #[serde(default)]
    boot_pid: Option<u32>,
    #[serde(default)]
    consecutive_early_crashes: u32,
    #[serde(default = "default_auto_start_local_sidecar")]
    auto_start_local_sidecar: bool,
}

impl Default for BootstrapStateFile {
    fn default() -> Self {
        Self {
            app_version: None,
            build_hash: None,
            asset_fingerprint: None,
            runtime_fingerprint: None,
            schema_version: 0,
            completed_at_ms: None,
            boot_in_progress: false,
            boot_pid: None,
            consecutive_early_crashes: 0,
            auto_start_local_sidecar: default_auto_start_local_sidecar(),
        }
    }
}

fn default_auto_start_local_sidecar() -> bool {
    true
}

struct PreparedBootstrap {
    state_path: PathBuf,
    webview_udf: PathBuf,
    app_version: String,
    build_hash: String,
    state: BootstrapStateFile,
    context: BootstrapContext,
}

#[derive(Default)]
pub struct BootstrapManager {
    inner: Mutex<Option<PreparedBootstrap>>,
}

enum LoadOutcome {
    Loaded(BootstrapStateFile),
    Missing,
    Corrupt,
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn load_state_file(path: &Path) -> LoadOutcome {
    match std::fs::read_to_string(path) {
        Ok(raw) => match serde_json::from_str::<BootstrapStateFile>(raw.trim_start_matches('\u{feff}'))
        {
            Ok(state) => LoadOutcome::Loaded(state),
            Err(_) => LoadOutcome::Corrupt,
        },
        Err(err) if err.kind() == std::io::ErrorKind::NotFound => LoadOutcome::Missing,
        Err(_) => LoadOutcome::Corrupt,
    }
}

fn next_atomic_temp_path(path: &Path) -> PathBuf {
    let seq = ATOMIC_TMP_SEQ.fetch_add(1, Ordering::Relaxed);
    let pid = std::process::id();
    let mut tmp_name = path
        .file_name()
        .map(|n| n.to_os_string())
        .unwrap_or_default();
    tmp_name.push(format!(".tmp.{pid}.{seq}"));
    path.with_file_name(tmp_name)
}

#[cfg(windows)]
fn is_process_alive(pid: u32) -> bool {
    if pid == 0 {
        return false;
    }
    #[link(name = "kernel32")]
    extern "system" {
        fn OpenProcess(
            desired_access: u32,
            inherit_handle: i32,
            process_id: u32,
        ) -> *mut core::ffi::c_void;
        fn GetExitCodeProcess(handle: *mut core::ffi::c_void, exit_code: *mut u32) -> i32;
        fn CloseHandle(handle: *mut core::ffi::c_void) -> i32;
    }
    const PROCESS_QUERY_LIMITED_INFORMATION: u32 = 0x1000;
    const STILL_ACTIVE: u32 = 259;
    unsafe {
        let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
        if handle.is_null() {
            return false;
        }
        let mut exit_code: u32 = 0;
        let ok = GetExitCodeProcess(handle, &mut exit_code);
        let _ = CloseHandle(handle);
        ok != 0 && exit_code == STILL_ACTIVE
    }
}

#[cfg(unix)]
fn is_process_alive(pid: u32) -> bool {
    if pid == 0 || pid > i32::MAX as u32 {
        return false;
    }
    extern "C" {
        fn kill(pid: i32, sig: i32) -> i32;
    }
    unsafe { kill(pid as i32, 0) == 0 }
}

#[cfg(not(any(windows, unix)))]
fn is_process_alive(_pid: u32) -> bool {
    false
}

fn atomic_write_bytes(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)
            .map_err(|e| format!("创建目录 {} 失败: {e}", parent.display()))?;
    }
    if path.file_name().is_none() {
        return Err(format!("无效目标文件路径: {}", path.display()));
    }
    let tmp_path = next_atomic_temp_path(path);

    {
        let mut file = File::create(&tmp_path)
            .map_err(|e| format!("创建临时文件 {} 失败: {e}", tmp_path.display()))?;
        file.write_all(bytes)
            .map_err(|e| format!("写入临时文件 {} 失败: {e}", tmp_path.display()))?;
        let _ = file.sync_all();
    }

    match std::fs::rename(&tmp_path, path) {
        Ok(()) => Ok(()),
        Err(rename_err) => match std::fs::write(path, bytes) {
            Ok(()) => {
                let _ = std::fs::remove_file(&tmp_path);
                Ok(())
            }
            Err(write_err) => {
                let _ = std::fs::remove_file(&tmp_path);
                Err(format!(
                    "持久化 {} 失败（rename: {rename_err}; fallback write: {write_err}）",
                    path.display()
                ))
            }
        },
    }
}

fn persist_state_file(path: &Path, state: &BootstrapStateFile) -> Result<(), String> {
    let bytes = serde_json::to_vec_pretty(state)
        .map_err(|e| format!("序列化 bootstrap-state.json 失败: {e}"))?;
    atomic_write_bytes(path, &bytes)
}

fn remove_dir_best_effort(path: &Path) {
    let Ok(meta) = std::fs::symlink_metadata(path) else {
        return;
    };
    if meta.file_type().is_symlink() {
        if std::fs::remove_file(path).is_err() {
            let _ = std::fs::remove_dir(path);
        }
        return;
    }
    if meta.is_file() {
        let _ = std::fs::remove_file(path);
        return;
    }
    if meta.is_dir() {
        if let Ok(entries) = std::fs::read_dir(path) {
            for entry in entries.flatten() {
                remove_dir_best_effort(&entry.path());
            }
        }
        let _ = std::fs::remove_dir(path);
    }
}

fn is_symlink_path(path: &Path) -> bool {
    std::fs::symlink_metadata(path)
        .map(|m| m.file_type().is_symlink())
        .unwrap_or(false)
}

fn has_symlink_in_ancestor_chain(base: &Path, rel: &[&str]) -> bool {
    if is_symlink_path(base) {
        return true;
    }
    let mut cur = base.to_path_buf();
    for part in &rel[..rel.len().saturating_sub(1)] {
        cur = cur.join(part);
        if is_symlink_path(&cur) {
            return true;
        }
    }
    false
}

fn prune_tier2_webview_caches(webview_udf: &Path) {
    if is_symlink_path(webview_udf) {
        return;
    }
    for rel in TIER2_WEBVIEW_CACHE_SUBDIRS {
        if has_symlink_in_ancestor_chain(webview_udf, rel) {
            continue;
        }
        let target = rel
            .iter()
            .fold(webview_udf.to_path_buf(), |acc, part| acc.join(part));
        remove_dir_best_effort(&target);
    }
    let sentinel = webview_udf.join(TIER2_SENTINEL_FILE);
    if !is_symlink_path(&sentinel) {
        let _ = std::fs::remove_file(&sentinel);
    }
}

impl BootstrapManager {
    pub fn prepare_on_boot(
        &self,
        state_root: &Path,
        webview_udf: &Path,
        app_version: &str,
        build_hash: &str,
        portable_mode: bool,
    ) -> BootstrapContext {
        self.prepare_on_boot_with_pid(
            state_root,
            webview_udf,
            app_version,
            build_hash,
            portable_mode,
            std::process::id(),
            is_process_alive,
        )
    }

    #[allow(clippy::too_many_arguments)]
    fn prepare_on_boot_with_pid<F>(
        &self,
        state_root: &Path,
        webview_udf: &Path,
        app_version: &str,
        build_hash: &str,
        portable_mode: bool,
        current_pid: u32,
        check_alive: F,
    ) -> BootstrapContext
    where
        F: Fn(u32) -> bool,
    {
        let state_path = state_root.join(BOOTSTRAP_STATE_FILE);
        let (mut state, file_missing, corrupt_state) = match load_state_file(&state_path) {
            LoadOutcome::Loaded(s) => (s, false, false),
            LoadOutcome::Missing => (BootstrapStateFile::default(), true, false),
            LoadOutcome::Corrupt => (BootstrapStateFile::default(), false, true),
        };

        let another_instance_booting = state.boot_in_progress
            && state
                .boot_pid
                .is_some_and(|pid| pid != current_pid && check_alive(pid));

        if state.boot_in_progress && !another_instance_booting {
            state.consecutive_early_crashes = state.consecutive_early_crashes.saturating_add(1);
        }

        let mut pruned_on_boot = false;
        if !another_instance_booting
            && state.consecutive_early_crashes >= CRASH_LOOP_PRUNE_THRESHOLD
        {
            prune_tier2_webview_caches(webview_udf);
            state.consecutive_early_crashes = 0;
            state.completed_at_ms = None;
            pruned_on_boot = true;
        }

        let sentinel_exists = webview_udf.join(TIER2_SENTINEL_FILE).is_file();
        let native_cold_reason = if pruned_on_boot {
            Some("crash_loop_pruned".to_string())
        } else if corrupt_state {
            Some("corrupt_state".to_string())
        } else if file_missing || state.completed_at_ms.is_none() {
            Some("first_install".to_string())
        } else if state.app_version.as_deref() != Some(app_version)
            || state.build_hash.as_deref() != Some(build_hash)
        {
            Some("version_changed".to_string())
        } else if !sentinel_exists {
            Some("missing_tier2_cache".to_string())
        } else {
            None
        };

        if !another_instance_booting {
            state.boot_in_progress = true;
            state.boot_pid = Some(current_pid);
            let _ = persist_state_file(&state_path, &state);
        }

        let context = BootstrapContext {
            app_version: app_version.to_string(),
            build_hash: build_hash.to_string(),
            native_cold_reason,
            portable_mode,
            pruned_on_boot,
            auto_start_local_sidecar: state.auto_start_local_sidecar,
        };

        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        *guard = Some(PreparedBootstrap {
            state_path,
            webview_udf: webview_udf.to_path_buf(),
            app_version: app_version.to_string(),
            build_hash: build_hash.to_string(),
            state,
            context: context.clone(),
        });

        context
    }

    pub fn context(&self) -> Result<BootstrapContext, String> {
        let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard
            .as_ref()
            .map(|p| p.context.clone())
            .ok_or_else(|| "bootstrap 状态尚未初始化".to_string())
    }

    pub fn mark_complete(
        &self,
        asset_fingerprint: String,
        runtime_fingerprint: String,
        schema_version: u32,
    ) -> Result<(), String> {
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let prepared = guard
            .as_mut()
            .ok_or_else(|| "bootstrap 状态尚未初始化".to_string())?;

        let completed_at_ms = now_epoch_ms();
        let sentinel_path = prepared.webview_udf.join(TIER2_SENTINEL_FILE);
        let sentinel_payload = serde_json::json!({
            "appVersion": prepared.app_version,
            "buildHash": prepared.build_hash,
            "completedAtMs": completed_at_ms,
        });
        let sentinel_bytes = serde_json::to_vec(&sentinel_payload)
            .map_err(|e| format!("序列化 Tier-2 sentinel 失败: {e}"))?;
        atomic_write_bytes(&sentinel_path, &sentinel_bytes)?;

        prepared.state.app_version = Some(prepared.app_version.clone());
        prepared.state.build_hash = Some(prepared.build_hash.clone());
        prepared.state.asset_fingerprint = Some(asset_fingerprint);
        prepared.state.runtime_fingerprint = Some(runtime_fingerprint);
        prepared.state.schema_version = schema_version;
        prepared.state.completed_at_ms = Some(completed_at_ms);

        persist_state_file(&prepared.state_path, &prepared.state)
    }

    pub fn mark_healthy(&self) -> Result<(), String> {
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let prepared = guard
            .as_mut()
            .ok_or_else(|| "bootstrap 状态尚未初始化".to_string())?;

        prepared.state.boot_in_progress = false;
        prepared.state.boot_pid = None;
        prepared.state.consecutive_early_crashes = 0;
        persist_state_file(&prepared.state_path, &prepared.state)
    }

    pub fn mark_clean_exit(&self) {
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let Some(prepared) = guard.as_mut() else {
            return;
        };

        prepared.state.boot_in_progress = false;
        prepared.state.boot_pid = None;
        let _ = persist_state_file(&prepared.state_path, &prepared.state);
    }

    pub fn set_auto_start_local_sidecar(&self, enabled: bool) -> Result<(), String> {
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let prepared = guard
            .as_mut()
            .ok_or_else(|| "bootstrap 状态尚未初始化".to_string())?;

        prepared.state.auto_start_local_sidecar = enabled;
        prepared.context.auto_start_local_sidecar = enabled;
        persist_state_file(&prepared.state_path, &prepared.state)
    }
}

fn file_mtime_secs(path: &Path) -> Option<u64> {
    std::fs::metadata(path)
        .ok()?
        .modified()
        .ok()?
        .duration_since(UNIX_EPOCH)
        .ok()
        .map(|d| d.as_secs())
}

fn read_build_hash_with_mtimes(
    exe_dir: Option<&Path>,
    exe_path: Option<&Path>,
    app_version: &str,
    stamp_mtime_secs: Option<u64>,
    exe_mtime_secs: Option<u64>,
) -> String {
    let stamp_is_stale = matches!(
        (stamp_mtime_secs, exe_mtime_secs),
        (Some(stamp_ts), Some(exe_ts)) if exe_ts > stamp_ts.saturating_add(STAMP_STALE_GRACE_SECS)
    );

    if !stamp_is_stale {
        if let Some(dir) = exe_dir {
            let stamp_path = dir.join("build-stamp.json");
            if let Ok(raw) = std::fs::read_to_string(stamp_path) {
                if let Ok(val) =
                    serde_json::from_str::<serde_json::Value>(raw.trim_start_matches('\u{feff}'))
                {
                    if let Some(sha) = val.get("mioExeSha256").and_then(|v| v.as_str()) {
                        let trimmed = sha.trim();
                        if !trimmed.is_empty() {
                            return trimmed.chars().take(12).collect();
                        }
                    }
                }
            }
        }
    }

    if let Some(exe) = exe_path {
        if let Ok(meta) = std::fs::metadata(exe) {
            if let Some(secs) = exe_mtime_secs.or_else(|| {
                meta.modified()
                    .ok()
                    .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                    .map(|d| d.as_secs())
            }) {
                return format!("{app_version}-{}-{secs}", meta.len());
            }
        }
    }

    app_version.to_string()
}

pub fn read_build_hash(exe_dir: Option<&Path>, app_version: &str) -> String {
    let current_exe = std::env::current_exe().ok();
    let stamp_mtime = exe_dir.and_then(|d| file_mtime_secs(&d.join("build-stamp.json")));
    // 仅当 exe 与 exe_dir 同目录时才比较 mtime，避免单测使用外部临时目录时被测试二进制时间戳干扰
    let same_dir_exe = match (exe_dir, current_exe.as_deref()) {
        (Some(dir), Some(exe)) if exe.parent() == Some(dir) => Some(exe),
        (None, Some(exe)) => Some(exe),
        _ => None,
    };
    let exe_mtime = same_dir_exe.and_then(file_mtime_secs);
    read_build_hash_with_mtimes(
        exe_dir,
        current_exe.as_deref(),
        app_version,
        stamp_mtime,
        exe_mtime,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicU64, Ordering};

    static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

    struct TempTestDir {
        root: PathBuf,
    }

    impl TempTestDir {
        fn new(label: &str) -> Self {
            let n = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
            let pid = std::process::id();
            let root = std::env::temp_dir().join(format!("mio-bootstrap-test-{label}-{pid}-{n}"));
            let _ = std::fs::remove_dir_all(&root);
            std::fs::create_dir_all(&root).expect("create temp test dir");
            Self { root }
        }

        fn state_root(&self) -> PathBuf {
            self.root.join("data")
        }

        fn webview_udf(&self) -> PathBuf {
            self.root.join("data").join("webview2")
        }
    }

    impl Drop for TempTestDir {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.root);
        }
    }

    fn write_file(path: &Path, content: &[u8]) {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent).expect("create parent dirs");
        }
        std::fs::write(path, content).expect("write test file");
    }

    fn read_state_file(state_root: &Path) -> BootstrapStateFile {
        let raw = std::fs::read_to_string(state_root.join(BOOTSTRAP_STATE_FILE))
            .expect("read bootstrap-state.json");
        serde_json::from_str(raw.trim_start_matches('\u{feff}')).expect("parse bootstrap-state.json")
    }

    fn create_dir_link(link: &Path, target: &Path) {
        if let Some(p) = link.parent() {
            std::fs::create_dir_all(p).expect("mkdir parent");
        }
        #[cfg(unix)]
        {
            std::os::unix::fs::symlink(target, link).expect("unix symlink");
        }
        #[cfg(windows)]
        {
            if std::os::windows::fs::symlink_dir(target, link).is_err() {
                let status = std::process::Command::new("cmd")
                    .args(["/C", "mklink", "/J"])
                    .arg(link)
                    .arg(target)
                    .status()
                    .expect("mklink /J");
                assert!(status.success(), "mklink /J failed");
            }
        }
    }

    #[test]
    fn first_launch_marks_cold_and_writes_state_without_pruning() {
        let tmp = TempTestDir::new("first-launch");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();

        let mgr = BootstrapManager::default();
        let ctx = mgr.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "abc123def456", true);

        assert_eq!(ctx.app_version, "0.1.0");
        assert_eq!(ctx.build_hash, "abc123def456");
        assert_eq!(ctx.native_cold_reason.as_deref(), Some("first_install"));
        assert!(ctx.portable_mode);
        assert!(!ctx.pruned_on_boot);
        assert!(ctx.auto_start_local_sidecar);

        let persisted = read_state_file(&state_root);
        assert!(persisted.boot_in_progress);
        assert_eq!(persisted.consecutive_early_crashes, 0);
        assert!(persisted.auto_start_local_sidecar);

        let json = serde_json::to_value(&ctx).expect("serialize BootstrapContext");
        assert_eq!(json["appVersion"], "0.1.0");
        assert_eq!(json["buildHash"], "abc123def456");
        assert_eq!(json["nativeColdReason"], "first_install");
        assert_eq!(json["portableMode"], true);
        assert_eq!(json["prunedOnBoot"], false);
        assert_eq!(json["autoStartLocalSidecar"], true);
    }

    #[test]
    fn second_early_crash_prunes_only_tier2_webview_caches_preserving_tier1() {
        let tmp = TempTestDir::new("crash-loop");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();

        let tier1_files = [
            state_root.join("mio-core").join("mio.db"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("Local Storage")
                .join("leveldb"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("IndexedDB")
                .join("db"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("Cookies"),
        ];
        for f in &tier1_files {
            write_file(f, b"tier1-keep");
        }

        let tier2_files = [
            webview_udf.join("EBWebView").join("ShaderCache").join("a"),
            webview_udf
                .join("EBWebView")
                .join("GPUPersistentCache")
                .join("b"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("Cache")
                .join("c"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("Code Cache")
                .join("js")
                .join("d"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("GPUCache")
                .join("e"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("DawnGraphiteCache")
                .join("f"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("DawnWebGPUCache")
                .join("g"),
            webview_udf
                .join("EBWebView")
                .join("Default")
                .join("GrShaderCache")
                .join("h"),
            webview_udf.join(TIER2_SENTINEL_FILE),
        ];
        for f in &tier2_files {
            write_file(f, b"tier2-cache");
        }

        let boot0 = BootstrapManager::default();
        let _ = boot0.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", true);
        boot0
            .mark_complete("asset-1".into(), "rt-1".into(), 1)
            .expect("mark_complete");
        boot0.mark_healthy().expect("mark_healthy");

        let boot1 = BootstrapManager::default();
        let ctx1 = boot1.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", true);
        assert!(!ctx1.pruned_on_boot);
        assert_eq!(ctx1.native_cold_reason, None);

        let boot2 = BootstrapManager::default();
        let ctx2 = boot2.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", true);
        assert!(!ctx2.pruned_on_boot);
        assert_eq!(read_state_file(&state_root).consecutive_early_crashes, 1);

        let boot3 = BootstrapManager::default();
        let ctx3 = boot3.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", true);
        assert!(ctx3.pruned_on_boot);
        assert_eq!(ctx3.native_cold_reason.as_deref(), Some("crash_loop_pruned"));

        let persisted = read_state_file(&state_root);
        assert_eq!(persisted.consecutive_early_crashes, 0);
        assert_eq!(persisted.completed_at_ms, None);
        assert!(persisted.boot_in_progress);

        for f in &tier2_files {
            assert!(!f.exists(), "Tier-2 path should be deleted: {}", f.display());
        }
        for rel in TIER2_WEBVIEW_CACHE_SUBDIRS {
            let dir = rel
                .iter()
                .fold(webview_udf.clone(), |acc, part| acc.join(part));
            assert!(!dir.exists(), "Tier-2 dir should be deleted: {}", dir.display());
        }

        for f in &tier1_files {
            assert!(f.is_file(), "Tier-1 file must be preserved: {}", f.display());
            assert_eq!(std::fs::read(f).expect("read tier1"), b"tier1-keep");
        }
        assert!(state_root.join(BOOTSTRAP_STATE_FILE).is_file());
    }

    #[test]
    fn crash_loop_prune_does_not_follow_tier2_cache_symlink_to_external_victim() {
        let tmp = TempTestDir::new("symlink-guard");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();
        let victim_dir = tmp.root.join("external_victim");
        let victim_file = victim_dir.join("victim.txt");
        let tier1_db = state_root.join("mio-core").join("mio.db");

        write_file(&victim_file, b"must-survive");
        write_file(&tier1_db, b"tier1-db");

        let cache_link = webview_udf.join("EBWebView").join("Default").join("Cache");
        create_dir_link(&cache_link, &victim_dir);
        assert!(cache_link.exists());

        let b0 = BootstrapManager::default();
        let _ = b0.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);
        b0.mark_complete("a".into(), "r".into(), 1).expect("complete");
        b0.mark_healthy().expect("healthy");

        let b1 = BootstrapManager::default();
        let _ = b1.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);
        let b2 = BootstrapManager::default();
        let _ = b2.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);
        let b3 = BootstrapManager::default();
        let ctx3 = b3.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);

        assert!(ctx3.pruned_on_boot, "second early crash must trigger Tier-2 prune");
        assert!(
            std::fs::symlink_metadata(&cache_link).is_err(),
            "cache symlink itself must be unlinked"
        );
        assert!(victim_file.is_file(), "external victim file MUST survive");
        assert_eq!(std::fs::read(&victim_file).unwrap(), b"must-survive");
        assert!(tier1_db.is_file(), "Tier-1 mio.db MUST survive");
    }

    #[test]
    fn clean_exit_within_10s_does_not_count_as_early_crash() {
        let tmp = TempTestDir::new("clean-exit");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();

        for _ in 0..3 {
            let mgr = BootstrapManager::default();
            let ctx = mgr.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", true);
            assert!(!ctx.pruned_on_boot);
            mgr.mark_clean_exit();
        }

        let persisted = read_state_file(&state_root);
        assert_eq!(persisted.consecutive_early_crashes, 0);
        assert!(!persisted.boot_in_progress);
    }

    #[test]
    fn corrupt_bootstrap_state_json_recovers_safely() {
        let tmp = TempTestDir::new("corrupt-json");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();

        let tier1_db = state_root.join("mio-core").join("mio.db");
        write_file(&tier1_db, b"precious-db");
        write_file(&state_root.join(BOOTSTRAP_STATE_FILE), b"{bad json");

        let mgr = BootstrapManager::default();
        let ctx = mgr.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", false);

        assert_eq!(ctx.native_cold_reason.as_deref(), Some("corrupt_state"));
        assert!(!ctx.pruned_on_boot);
        assert!(ctx.auto_start_local_sidecar);
        assert!(tier1_db.is_file());
        assert_eq!(std::fs::read(&tier1_db).expect("read db"), b"precious-db");

        let persisted = read_state_file(&state_root);
        assert!(persisted.boot_in_progress);
    }

    #[test]
    fn missing_tier2_sentinel_triggers_cold_bootstrap() {
        let tmp = TempTestDir::new("missing-sentinel");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();

        let boot1 = BootstrapManager::default();
        let ctx1 = boot1.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", true);
        assert_eq!(ctx1.native_cold_reason.as_deref(), Some("first_install"));
        boot1
            .mark_complete("asset-fp".into(), "rt-fp".into(), 2)
            .expect("mark_complete");
        boot1.mark_healthy().expect("mark_healthy");

        let sentinel = webview_udf.join(TIER2_SENTINEL_FILE);
        assert!(sentinel.is_file());
        std::fs::remove_file(&sentinel).expect("delete sentinel");

        let boot2 = BootstrapManager::default();
        let ctx2 = boot2.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "build-1", true);
        assert_eq!(
            ctx2.native_cold_reason.as_deref(),
            Some("missing_tier2_cache")
        );
        assert!(!ctx2.pruned_on_boot);
    }

    #[test]
    fn version_or_build_hash_change_triggers_cold_and_auto_sidecar_persists() {
        let tmp = TempTestDir::new("version-change");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();

        let boot1 = BootstrapManager::default();
        let _ = boot1.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "hash-a", true);
        boot1
            .mark_complete("asset-1".into(), "rt-1".into(), 1)
            .expect("mark_complete");
        boot1.mark_healthy().expect("mark_healthy");
        boot1
            .set_auto_start_local_sidecar(false)
            .expect("disable auto sidecar");
        assert!(!boot1.context().expect("ctx").auto_start_local_sidecar);

        let boot2 = BootstrapManager::default();
        let ctx2 = boot2.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "hash-a", true);
        assert_eq!(ctx2.native_cold_reason, None);
        assert!(!ctx2.auto_start_local_sidecar);
        boot2.mark_healthy().expect("mark_healthy");

        let boot3 = BootstrapManager::default();
        let ctx3 = boot3.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "hash-b", true);
        assert_eq!(ctx3.native_cold_reason.as_deref(), Some("version_changed"));
        assert!(!ctx3.auto_start_local_sidecar);
    }

    #[test]
    fn read_build_hash_uses_build_stamp_prefix_even_with_utf8_bom() {
        let tmp = TempTestDir::new("build-hash");
        let stamp_path = tmp.root.join("build-stamp.json");
        let with_bom = "\u{feff}{\"mioExeSha256\":\"ABCDEF1234567890FEDCBA\"}";
        write_file(&stamp_path, with_bom.as_bytes());

        assert_eq!(read_build_hash(Some(&tmp.root), "0.1.0"), "ABCDEF123456");

        let empty_dir = TempTestDir::new("build-hash-fallback");
        let fallback = read_build_hash(Some(&empty_dir.root), "0.1.0");
        assert!(fallback == "0.1.0" || fallback.starts_with("0.1.0-"));
    }

    #[test]
    fn live_other_instance_does_not_count_as_early_crash_or_prune_tier2() {
        let tmp = TempTestDir::new("multi-instance");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();
        let cache_file = webview_udf.join("EBWebView").join("ShaderCache").join("live");
        write_file(&cache_file, b"in-use-cache");

        let boot1 = BootstrapManager::default();
        let _ = boot1.prepare_on_boot_with_pid(
            &state_root,
            &webview_udf,
            "0.1.0",
            "hash-1",
            true,
            4242,
            |_| false,
        );
        boot1
            .mark_complete("asset-1".into(), "rt-1".into(), 1)
            .expect("mark_complete");

        for _ in 0..3 {
            let boot2 = BootstrapManager::default();
            let ctx = boot2.prepare_on_boot_with_pid(
                &state_root,
                &webview_udf,
                "0.1.0",
                "hash-1",
                true,
                5353,
                |pid| pid == 4242,
            );
            assert!(!ctx.pruned_on_boot);
            assert_eq!(read_state_file(&state_root).consecutive_early_crashes, 0);
            assert!(cache_file.is_file());
        }
    }

    #[test]
    fn stale_build_stamp_older_than_exe_falls_back_to_exe_metadata() {
        let tmp = TempTestDir::new("stale-stamp");
        let stamp_path = tmp.root.join("build-stamp.json");
        let exe_path = tmp.root.join("Mio.exe");
        write_file(&stamp_path, br#"{"mioExeSha256":"STALE1234567890"}"#);
        write_file(&exe_path, b"fresh-binary-payload");

        let hash = read_build_hash_with_mtimes(
            Some(&tmp.root),
            Some(&exe_path),
            "0.1.0",
            Some(1_000),
            Some(1_060),
        );
        assert_ne!(hash, "STALE1234567");
        assert!(hash.starts_with("0.1.0-"));

        let fresh_hash = read_build_hash_with_mtimes(
            Some(&tmp.root),
            Some(&exe_path),
            "0.1.0",
            Some(1_060),
            Some(1_060),
        );
        assert_eq!(fresh_hash, "STALE1234567");
    }

    #[test]
    fn unique_atomic_temp_paths_never_collide() {
        let target = PathBuf::from("bootstrap-state.json");
        let t1 = next_atomic_temp_path(&target);
        let t2 = next_atomic_temp_path(&target);
        assert_ne!(t1, t2);
        assert!(t1.to_string_lossy().contains(".tmp."));
    }

    #[test]
    fn crash_loop_prune_does_not_traverse_intermediate_directory_symlink_to_external_victim() {
        let tmp = TempTestDir::new("intermediate-symlink-guard");
        let state_root = tmp.state_root();
        let webview_udf = tmp.webview_udf();
        let victim_dir = tmp.root.join("external_profile");
        let victim_cache_file = victim_dir.join("Cache").join("precious.txt");
        write_file(&victim_cache_file, b"must-not-delete");

        // 中间目录 EBWebView/Default 为指向外部目录的符号链接/NTFS 联接点
        let default_link = webview_udf.join("EBWebView").join("Default");
        create_dir_link(&default_link, &victim_dir);
        assert!(default_link.join("Cache").join("precious.txt").is_file());

        let b0 = BootstrapManager::default();
        let _ = b0.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);
        b0.mark_complete("a".into(), "r".into(), 1).expect("complete");
        b0.mark_healthy().expect("healthy");

        let b1 = BootstrapManager::default();
        let _ = b1.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);
        let b2 = BootstrapManager::default();
        let _ = b2.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);
        let b3 = BootstrapManager::default();
        let ctx3 = b3.prepare_on_boot(&state_root, &webview_udf, "0.1.0", "h1", true);

        assert!(ctx3.pruned_on_boot);
        assert!(
            victim_cache_file.is_file(),
            "intermediate symlink ancestor must block traversal into external victim"
        );
        assert_eq!(std::fs::read(&victim_cache_file).unwrap(), b"must-not-delete");
    }

    #[test]
    fn is_process_alive_rejects_zero_and_overflow_pid() {
        assert!(!is_process_alive(0));
        assert!(!is_process_alive(u32::MAX));
    }
}
