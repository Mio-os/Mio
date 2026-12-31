use async_trait::async_trait;
use mio_model::SandboxMode;
use mio_tools::{
    register_browser_tools, BrowserBackend, BrowserScreenshotCapture, BrowserTabInfo,
    PrivilegedDirEntry, PrivilegedFileBackend, Tool, ToolCallContext, ToolRegistry,
    WorkspaceApplyPatchTool, WorkspaceGlobTool, WorkspaceGrepTool,
};
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

// ── Mock Browser Backend ──────────────────────────────────────────────────────

struct ContractBrowser {
    nav_err: Option<String>,
    open_calls: AtomicUsize,
    native_act_calls: AtomicUsize,
    native_touch_calls: AtomicUsize,
    native_observe_calls: AtomicUsize,
    native_read_calls: AtomicUsize,
    native_wait_last_timeout: Mutex<Option<u64>>,
    cached_shot: Option<PathBuf>,
    enable_native_hooks: bool,
}

impl ContractBrowser {
    fn new(cached_shot: Option<PathBuf>, enable_native_hooks: bool) -> Self {
        Self {
            nav_err: None,
            open_calls: AtomicUsize::new(0),
            native_act_calls: AtomicUsize::new(0),
            native_touch_calls: AtomicUsize::new(0),
            native_observe_calls: AtomicUsize::new(0),
            native_read_calls: AtomicUsize::new(0),
            native_wait_last_timeout: Mutex::new(None),
            cached_shot,
            enable_native_hooks,
        }
    }
}

#[async_trait]
impl BrowserBackend for ContractBrowser {
    fn is_available(&self) -> bool {
        true
    }
    fn backend_name(&self) -> &str {
        "contract-mock"
    }
    fn supports_native_screenshot_overlay(&self) -> bool {
        self.cached_shot.is_some()
    }
    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        self.open_calls.fetch_add(1, Ordering::SeqCst);
        Ok(BrowserTabInfo {
            tab_id: "tab-new".into(),
            title: "Opened".into(),
            url: url.into(),
            active: true,
        })
    }
    async fn navigate(&self, _tab_id: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        if let Some(ref e) = self.nav_err {
            return Err(e.clone());
        }
        Ok(BrowserTabInfo {
            tab_id: "tab-1".into(),
            title: "Navigated".into(),
            url: url.into(),
            active: true,
        })
    }
    async fn snapshot(&self, _: Option<&str>) -> Result<String, String> {
        Ok("snap".into())
    }
    async fn click(&self, _: Option<&str>, _: &str) -> Result<String, String> {
        Ok("clicked".into())
    }
    async fn type_text(&self, _: Option<&str>, _: &str, _: &str) -> Result<String, String> {
        Ok("typed".into())
    }
    async fn scroll(&self, _: Option<&str>, _: i32) -> Result<String, String> {
        Ok("scrolled".into())
    }
    async fn eval_js(&self, _: Option<&str>, _: &str) -> Result<String, String> {
        Ok("null".into())
    }
    async fn screenshot(&self, _: Option<&str>) -> Result<Vec<u8>, String> {
        Ok(vec![0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2])
    }
    async fn screenshot_captured_to_file(
        &self,
        _: Option<&str>,
        _: bool,
        _: bool,
        _: Option<u8>,
    ) -> Result<BrowserScreenshotCapture, String> {
        Ok(BrowserScreenshotCapture {
            bytes: vec![0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2],
            ext: "png",
            cached_path: self.cached_shot.clone(),
        })
    }
    async fn native_observe(
        &self,
        _: Option<&str>,
        _: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        if !self.enable_native_hooks {
            return None;
        }
        self.native_observe_calls.fetch_add(1, Ordering::SeqCst);
        Some(Ok(r#"{"status":"ready","elements":[{"target":"doc1:1"}]}"#.into()))
    }
    async fn native_read(
        &self,
        _: Option<&str>,
        _: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        if !self.enable_native_hooks {
            return None;
        }
        self.native_read_calls.fetch_add(1, Ordering::SeqCst);
        Some(Ok(r#"{"status":"ready","content":"native full body"}"#.into()))
    }
    async fn native_wait(
        &self,
        _: Option<&str>,
        _: &str,
        _: Option<&str>,
        timeout_ms: u64,
    ) -> Option<Result<String, String>> {
        if !self.enable_native_hooks {
            return None;
        }
        *self.native_wait_last_timeout.lock().unwrap() = Some(timeout_ms);
        Some(Ok(r#"{"status":"condition_met"}"#.into()))
    }
    async fn native_act(
        &self,
        _: Option<&str>,
        _: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        if !self.enable_native_hooks {
            return None;
        }
        self.native_act_calls.fetch_add(1, Ordering::SeqCst);
        Some(Ok(r#"{"status":"navigation_observed","navigated":true}"#.into()))
    }
    async fn native_touch(
        &self,
        _: Option<&str>,
        _: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        if !self.enable_native_hooks {
            return None;
        }
        self.native_touch_calls.fetch_add(1, Ordering::SeqCst);
        Some(Ok(r#"{"status":"dispatched","action":"tap"}"#.into()))
    }
    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        Ok(vec![])
    }
    async fn back(&self, _: Option<&str>) -> Result<String, String> {
        Ok("back".into())
    }
    async fn close(&self, _: Option<&str>) -> Result<String, String> {
        Ok("closed".into())
    }
    async fn wait(&self, _: u64) -> Result<String, String> {
        Ok("waited".into())
    }
}

// ── Mock Privileged File Backend ──────────────────────────────────────────────

struct InMemPrivFs {
    files: Mutex<BTreeMap<String, Vec<u8>>>,
    fail_write_path: Option<String>,
}

impl InMemPrivFs {
    fn new(entries: &[(&str, &str)], fail_write_path: Option<&str>) -> Self {
        let mut map = BTreeMap::new();
        for (k, v) in entries {
            map.insert((*k).replace('\\', "/"), v.as_bytes().to_vec());
        }
        Self {
            files: Mutex::new(map),
            fail_write_path: fail_write_path.map(|s| s.replace('\\', "/")),
        }
    }

    fn read_str(&self, path: &str) -> Option<String> {
        let norm = path.replace('\\', "/");
        self.files
            .lock()
            .unwrap()
            .get(&norm)
            .map(|b| String::from_utf8_lossy(b).into_owned())
    }
}

#[async_trait]
impl PrivilegedFileBackend for InMemPrivFs {
    fn is_active(&self) -> bool {
        true
    }
    async fn list_dir(&self, path: &str, _: usize) -> Result<Vec<PrivilegedDirEntry>, String> {
        let prefix = format!("{}/", path.replace('\\', "/").trim_end_matches('/'));
        let guard = self.files.lock().unwrap();
        let mut seen = BTreeMap::<String, PrivilegedDirEntry>::new();
        for (k, v) in guard.iter() {
            let Some(rest) = k.strip_prefix(&prefix) else {
                continue;
            };
            if let Some((dir, _)) = rest.split_once('/') {
                seen.entry(dir.to_string()).or_insert(PrivilegedDirEntry {
                    name: dir.to_string(),
                    is_dir: true,
                    size: 0,
                });
            } else if !rest.is_empty() {
                seen.insert(
                    rest.to_string(),
                    PrivilegedDirEntry {
                        name: rest.to_string(),
                        is_dir: false,
                        size: v.len() as u64,
                    },
                );
            }
        }
        if seen.is_empty() {
            return Err(format!("not a directory: {path}"));
        }
        Ok(seen.into_values().collect())
    }
    async fn read_bytes(&self, path: &str, _: usize) -> Result<(Vec<u8>, u64), String> {
        let norm = path.replace('\\', "/");
        let guard = self.files.lock().unwrap();
        let Some(bytes) = guard.get(&norm) else {
            return Err(format!("file not found: {norm}"));
        };
        Ok((bytes.clone(), bytes.len() as u64))
    }
    async fn write_bytes(&self, path: &str, bytes: &[u8]) -> Result<(), String> {
        let norm = path.replace('\\', "/");
        if self.fail_write_path.as_deref() == Some(norm.as_str()) {
            return Err(format!("simulated write error on {norm}"));
        }
        self.files.lock().unwrap().insert(norm, bytes.to_vec());
        Ok(())
    }
    async fn delete_path(&self, path: &str) -> Result<(), String> {
        let norm = path.replace('\\', "/");
        self.files.lock().unwrap().remove(&norm);
        Ok(())
    }
    async fn move_path(&self, src: &str, dst: &str) -> Result<(), String> {
        let s = src.replace('\\', "/");
        let d = dst.replace('\\', "/");
        let mut guard = self.files.lock().unwrap();
        let data = guard.remove(&s).ok_or_else(|| format!("missing {s}"))?;
        guard.insert(d, data);
        Ok(())
    }
}

fn temp_ws(prefix: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("mio-contract-{prefix}-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

// ── Browser Screenshot & Native Routing Tests ─────────────────────────────────

#[tokio::test]
async fn browser_screenshot_never_emits_deliverable_with_or_without_save_path() {
    let ws = temp_ws("shot");
    let cached = ws.parent().unwrap().join(format!("mio-cached-{}.png", uuid::Uuid::new_v4()));
    std::fs::write(&cached, b"\x89PNG\r\n\x1a\n12").unwrap();

    let backend = Arc::new(ContractBrowser::new(Some(cached.clone()), true));
    let mut reg = ToolRegistry::new();
    register_browser_tools(&mut reg, backend);
    let shot_tool = reg.get("browser_screenshot").unwrap();
    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        ..ToolCallContext::default()
    };

    // 1. 不传 save_path：复用 cached_path、不污染工作区、绝不生成 deliverable
    let res_ephemeral = shot_tool.invoke(&Map::new(), &ctx).await;
    assert!(!res_ephemeral.is_error, "{}", res_ephemeral.text);
    assert!(
        res_ephemeral.deliverables.is_empty(),
        "browser_screenshot must NOT emit deliverable without save_path"
    );
    assert_eq!(res_ephemeral.model_images, vec![cached.to_string_lossy().to_string()]);
    assert!(
        !ws.join(".mio-screenshots").exists(),
        "workspace must not be polluted with .mio-screenshots"
    );

    // 2. 显式传 save_path：只保存文件 + model_images，同样绝不生成外部 deliverable 卡片
    let mut save_args = Map::new();
    save_args.insert("save_path".into(), json!("shots/page.png"));
    let res_saved = shot_tool.invoke(&save_args, &ctx).await;
    assert!(!res_saved.is_error, "{}", res_saved.text);
    assert!(
        res_saved.deliverables.is_empty(),
        "browser_screenshot must NOT emit deliverable even when save_path is provided"
    );
    assert_eq!(res_saved.model_images.len(), 1);
    assert!(ws.join("shots/page.png").is_file());

    // 3. 反例：严格沙箱拒绝路径逃逸 save_path
    let strict_ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Strict,
        ..ToolCallContext::default()
    };
    let mut escape_args = Map::new();
    escape_args.insert("save_path".into(), json!("../../escape.png"));
    let blocked = shot_tool.invoke(&escape_args, &strict_ctx).await;
    assert!(blocked.is_error, "escape save_path must be rejected");

    let _ = std::fs::remove_file(&cached);
    let _ = std::fs::remove_dir_all(&ws);
}

#[tokio::test]
async fn browser_open_preserves_real_errors_and_tools_delegate_native_hooks() {
    let mut b = ContractBrowser::new(None, true);
    b.nav_err = Some("打开网页失败（load_failed，url=https://bad.test）：ERR_NAME_NOT_RESOLVED".into());
    let backend = Arc::new(b);
    let mut reg = ToolRegistry::new();
    register_browser_tools(&mut reg, backend.clone());
    let ctx = ToolCallContext::default();

    // 反例：load_failed 绝不被静默吞错转去新开标签页
    let mut open_args = Map::new();
    open_args.insert("url".into(), json!("https://bad.test"));
    let open_res = reg.get("browser_open").unwrap().invoke(&open_args, &ctx).await;
    assert!(open_res.is_error, "load_failed must surface as error");
    assert!(open_res.text.contains("ERR_NAME_NOT_RESOLVED"));
    assert_eq!(backend.open_calls.load(Ordering::SeqCst), 0);

    // 正例：native_observe / native_read / native_wait / native_act / native_touch 全走原生钩子
    let obs = reg.get("browser_observe").unwrap().invoke(&Map::new(), &ctx).await;
    assert!(!obs.is_error && obs.text.contains("doc1:1"));
    let read = reg.get("browser_read").unwrap().invoke(&Map::new(), &ctx).await;
    assert!(!read.is_error && read.text.contains("native full body"));

    let mut wait_args = Map::new();
    wait_args.insert("condition".into(), json!("text_appear"));
    wait_args.insert("value".into(), json!("Ready"));
    wait_args.insert("timeout_ms".into(), json!(0)); // 脏入参 0 应走默认 5000ms，而非夹成 50ms
    let wait = reg.get("browser_wait").unwrap().invoke(&wait_args, &ctx).await;
    assert!(!wait.is_error);
    assert_eq!(*backend.native_wait_last_timeout.lock().unwrap(), Some(5000));

    let mut act_args = Map::new();
    act_args.insert("action".into(), json!("click"));
    act_args.insert("target".into(), json!("doc1:1"));
    let act = reg.get("browser_act").unwrap().invoke(&act_args, &ctx).await;
    assert!(!act.is_error && act.text.contains("navigation_observed"));
    assert_eq!(backend.native_act_calls.load(Ordering::SeqCst), 1);

    let mut touch_args = Map::new();
    touch_args.insert("action".into(), json!("tap"));
    touch_args.insert("x".into(), json!(500));
    touch_args.insert("y".into(), json!(500));
    let touch = reg.get("browser_touch").unwrap().invoke(&touch_args, &ctx).await;
    assert!(!touch.is_error && touch.text.contains("dispatched"));
    assert_eq!(backend.native_touch_calls.load(Ordering::SeqCst), 1);
}

// ── Workspace Grep / Glob Contract Tests ──────────────────────────────────────

#[tokio::test]
async fn workspace_grep_surfaces_missing_path_error_and_supports_hidden_ignore_case_multiline_and_priv() {
    let ws = temp_ws("grep");
    std::fs::write(ws.join(".env"), "API_SECRET=hunter2\n").unwrap();
    std::fs::write(ws.join("main.rs"), "fn alpha() {\n    let x = 1;\n}\n").unwrap();
    std::fs::write(ws.join("notes.md"), "alpha in markdown\n").unwrap();

    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        ..ToolCallContext::default()
    };

    // 反例 1：不存在的目录必须显式报错，绝不谎报「未找到匹配内容。」
    let mut bad_dir = Map::new();
    bad_dir.insert("pattern".into(), json!("alpha"));
    bad_dir.insert("path".into(), json!("nonexistent_subdir"));
    let err_res = WorkspaceGrepTool.invoke(&bad_dir, &ctx).await;
    assert!(err_res.is_error, "missing path must error, got: {}", err_res.text);

    // 反例 2：非法 type 参数必红灯拦截
    let mut bad_type = Map::new();
    bad_type.insert("pattern".into(), json!("alpha"));
    bad_type.insert("type".into(), json!("bogus_lang"));
    assert!(WorkspaceGrepTool.invoke(&bad_type, &ctx).await.is_error);

    // 反例 3：默认 hidden=false 不搜隐藏文件；正例：hidden=true 或直接指定单文件 .env 必命中
    let mut hidden_off = Map::new();
    hidden_off.insert("pattern".into(), json!("hunter2"));
    assert!(WorkspaceGrepTool.invoke(&hidden_off, &ctx).await.text.contains("未找到匹配内容"));

    let mut hidden_on = hidden_off.clone();
    hidden_on.insert("hidden".into(), json!(true));
    assert!(WorkspaceGrepTool.invoke(&hidden_on, &ctx).await.text.contains(".env"));

    let mut direct_hidden = hidden_off.clone();
    direct_hidden.insert("path".into(), json!(".env"));
    assert!(WorkspaceGrepTool.invoke(&direct_hidden, &ctx).await.text.contains("hunter2"));

    // 正例：JVM 规范参数 ignore_case + type + multiline + context + head_limit=0
    let mut jvm_aligned = Map::new();
    jvm_aligned.insert("pattern".into(), json!("ALPHA\\(\\) \\{\\n\\s+let x"));
    jvm_aligned.insert("ignore_case".into(), json!(true));
    jvm_aligned.insert("multiline".into(), json!(true));
    jvm_aligned.insert("type".into(), json!("rs"));
    jvm_aligned.insert("head_limit".into(), json!(0));
    let hit = WorkspaceGrepTool.invoke(&jvm_aligned, &ctx).await;
    assert!(!hit.is_error, "{}", hit.text);
    assert!(hit.text.contains("main.rs") && !hit.text.contains("notes.md"));

    // 正例/反例：特权回退在 SandboxMode::Off 生效，在 SandboxMode::Strict 必拒
    let priv_dir = if cfg!(windows) {
        r"Z:\mio_priv_grep_virtual"
    } else {
        "/data/local/tmp/mio_priv_grep"
    };
    let priv_file = format!("{priv_dir}/cfg.ini");
    let priv_fs = Arc::new(InMemPrivFs::new(
        &[(&priv_file, "mode=super_secret\n")],
        None,
    ));
    let priv_ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(priv_fs.clone()),
        ..ToolCallContext::default()
    };
    let mut priv_args = Map::new();
    priv_args.insert("pattern".into(), json!("super_secret"));
    priv_args.insert("path".into(), json!(priv_dir));
    let priv_hit = WorkspaceGrepTool.invoke(&priv_args, &priv_ctx).await;
    assert!(!priv_hit.is_error, "{}", priv_hit.text);
    assert!(priv_hit.text.contains("cfg.ini") && priv_hit.text.contains("特权文件通道"));

    let mut glob_args = Map::new();
    glob_args.insert("pattern".into(), json!("*.ini"));
    glob_args.insert("path".into(), json!(priv_dir));
    let priv_glob_hit = WorkspaceGlobTool.invoke(&glob_args, &priv_ctx).await;
    assert!(!priv_glob_hit.is_error && priv_glob_hit.text.contains("cfg.ini"));

    let strict_ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Strict,
        privileged_files: Some(priv_fs),
        ..ToolCallContext::default()
    };
    assert!(WorkspaceGrepTool.invoke(&priv_args, &strict_ctx).await.is_error);

    let _ = std::fs::remove_dir_all(&ws);
}

// ── Workspace Apply Patch Contract Tests ──────────────────────────────────────

#[tokio::test]
async fn workspace_apply_patch_supports_codex_format_priv_fallback_and_atomic_rollback() {
    let ws = temp_ws("patch");
    std::fs::write(ws.join("a.txt"), "hello   \nworld\n").unwrap();
    let ctx = ToolCallContext {
        workspace_root: ws.clone(),
        ..ToolCallContext::default()
    };

    // 1. 正例：Codex `*** Begin Patch` + 尾随空白容错 + Move + Add
    let codex_patch = "\
*** Begin Patch
*** Update File: a.txt
*** Move to: b.txt
@@
-hello
+hi
 world
*** Add File: c.txt
+created
*** End Patch";
    let mut args = Map::new();
    args.insert("patch".into(), json!(codex_patch));
    let ok = WorkspaceApplyPatchTool.invoke(&args, &ctx).await;
    assert!(!ok.is_error, "{}", ok.text);
    assert!(!ws.join("a.txt").exists());
    assert_eq!(std::fs::read_to_string(ws.join("b.txt")).unwrap(), "hi\nworld\n");
    assert_eq!(std::fs::read_to_string(ws.join("c.txt")).unwrap(), "created\n");

    // 2. 正例：非严格沙箱 + 特权文件桥可原子修补跨目录绝对路径（如 Android /data/local/tmp/app.conf）
    let priv_base = if cfg!(windows) {
        r"Z:\mio_patch_dir_virtual"
    } else {
        "/data/local/tmp/mio_patch_dir"
    };
    let app_conf = format!("{priv_base}/app.conf");
    let priv_fs = Arc::new(InMemPrivFs::new(&[(&app_conf, "port=8080\n")], None));
    let priv_ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(priv_fs.clone()),
        ..ToolCallContext::default()
    };
    let priv_diff = format!(
        "--- {app_conf}\n+++ {app_conf}\n@@ -1,1 +1,1 @@\n-port=8080\n+port=9090\n"
    );
    let mut p_args = Map::new();
    p_args.insert("patch".into(), json!(priv_diff));
    let p_ok = WorkspaceApplyPatchTool.invoke(&p_args, &priv_ctx).await;
    assert!(!p_ok.is_error, "{}", p_ok.text);
    assert_eq!(priv_fs.read_str(&app_conf).as_deref(), Some("port=9090\n"));

    // 3. 反例：第二文件特权写失败时，第一文件必须完整回滚
    let f1 = format!("{priv_base}/f1.conf");
    let f2 = format!("{priv_base}/f2.conf");
    let priv_fail = Arc::new(InMemPrivFs::new(
        &[(&f1, "v=1\n"), (&f2, "v=1\n")],
        Some(&f2),
    ));
    let fail_ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Off,
        privileged_files: Some(priv_fail.clone()),
        ..ToolCallContext::default()
    };
    let two_file_diff = format!(
        "--- {f1}\n+++ {f1}\n@@ -1,1 +1,1 @@\n-v=1\n+v=2\n--- {f2}\n+++ {f2}\n@@ -1,1 +1,1 @@\n-v=1\n+v=2\n"
    );
    let mut f_args = Map::new();
    f_args.insert("patch".into(), json!(two_file_diff));
    let f_err = WorkspaceApplyPatchTool.invoke(&f_args, &fail_ctx).await;
    assert!(f_err.is_error, "second file write failure must fail batch");
    assert_eq!(
        priv_fail.read_str(&f1).as_deref(),
        Some("v=1\n"),
        "first file must roll back cleanly on second file failure"
    );

    // 4. 反例：严格沙箱严禁走特权桥改写绝对路径
    let strict_ctx = ToolCallContext {
        workspace_root: ws.clone(),
        sandbox_mode: SandboxMode::Strict,
        privileged_files: Some(priv_fs),
        ..ToolCallContext::default()
    };
    let strict_err = WorkspaceApplyPatchTool.invoke(&p_args, &strict_ctx).await;
    assert!(strict_err.is_error, "strict sandbox must block privileged patch");

    let _ = std::fs::remove_dir_all(&ws);
}
