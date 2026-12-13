//! 真实桌面 Chrome/Edge CDP 端到端集成测试（非 Mock）：
//! 1. 验证未启动时 `browser_session(status)` 秒返 `running=false`（绝不误拉浏览器）；
//! 2. 验证真实拉起本机 Chrome/Edge 并使用持久化 `<data_dir>/browser_profile`；
//! 3. 验证打开本地页面、DOM 读取、`fill`/`click`/`eval`、PNG 真截图、`desktop=false` 移动端视口切换；
//! 4. 验证 `browser_session(close)` 真关进程并重启后保留持久 Cookie；
//! 5. 验证浏览器提前退出时秒级失败并带退出码（彻底杜绝 107 秒盲等假死）。

use axum::response::Html;
use axum::routing::get;
use axum::Router;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_platform_desktop::cdp_process::{spawn_chrome_cdp, CdpLaunchConfig};
use mio_tools::{ToolCallContext, ToolResult};
use serde_json::{json, Map, Value};
use std::path::PathBuf;
use std::time::{Duration, Instant};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;

fn test_scratch_dir(prefix: &str) -> PathBuf {
    let base = option_env!("CARGO_TARGET_TMPDIR")
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir);
    let dir = base.join(format!("{prefix}-{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).expect("create scratch dir");
    dir
}

async fn call_tool(
    kernel: &AgentKernel,
    name: &str,
    val: Value,
    ctx: &ToolCallContext,
) -> ToolResult {
    let args: Map<String, Value> = val.as_object().cloned().unwrap_or_default();
    kernel
        .tools()
        .get(name)
        .unwrap_or_else(|| panic!("tool {name} not registered"))
        .invoke(&args, ctx)
        .await
}

#[tokio::test]
async fn cdp_spawn_fails_fast_when_child_exits_immediately() {
    let dir = test_scratch_dir("mio-cdp-fastfail");
    let profile_dir = dir.join("browser_profile");
    let http = reqwest::Client::builder()
        .no_proxy()
        .connect_timeout(Duration::from_millis(300))
        .timeout(Duration::from_secs(3))
        .build()
        .unwrap();

    #[cfg(target_os = "windows")]
    let dummy_bin = PathBuf::from(r"C:\Windows\System32\whoami.exe");
    #[cfg(not(target_os = "windows"))]
    let dummy_bin = PathBuf::from("/bin/true");

    if !dummy_bin.is_file() {
        let _ = std::fs::remove_dir_all(&dir);
        return;
    }

    let started = Instant::now();
    let err = spawn_chrome_cdp(
        &CdpLaunchConfig {
            binary: dummy_bin,
            profile_dir,
            visible: false,
        },
        &http,
    )
    .await
    .err()
    .expect("non-chrome binary must fail immediately");

    let elapsed = started.elapsed();
    assert!(
        elapsed < Duration::from_secs(4),
        "expected fast failure (<4s), took {:?}: {err}",
        elapsed
    );
    assert!(
        err.contains("提前退出") || err.contains("退出码"),
        "expected exit diagnostic in error, got: {err}"
    );
    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn real_chrome_cdp_full_lifecycle_and_cookie_persistence() {
    let Some(chrome_bin) = mio_platform_desktop::detect_chrome_binary() else {
        eprintln!("[skip] 未检测到本机 Chrome/Edge，跳过真浏览器 E2E。");
        return;
    };
    eprintln!("[real_chrome_cdp_e2e] Using browser: {}", chrome_bin.display());

    // 1. 启动本地 HTML 测试页服务器（完全离线、零外网抖动）
    let page_html = r##"<!doctype html>
<html>
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Mio Real Chrome Test</title></head>
<body>
  <h1>Hello from Real Chrome</h1>
  <input id="q" placeholder="type here" />
  <button id="go" onclick="document.getElementById('result').textContent = 'CLICKED:' + document.getElementById('q').value + ':TRUSTED=' + event.isTrusted;">Run</button>
  <a href="#more" onclick="document.getElementById('result').textContent = 'LINK_TRUSTED:' + event.isTrusted; return false;">Learn more about Mio</a>
  <div id="result">INIT</div>
</body>
</html>"##;
    let router = Router::new().route("/demo", get(move || async move { Html(page_html) }));
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        axum::serve(listener, router).await.unwrap();
    });
    let demo_url = format!("http://{addr}/demo");

    // 2. 用节点自有 data_dir 构建 desktop_adapters_with_data_dir
    let data_dir = test_scratch_dir("mio-real-chrome");
    let adapters = mio_platform_desktop::desktop_adapters_with_data_dir(&data_dir);
    let kernel =
        AgentKernel::with_adapters(MioDb::open_in_memory().unwrap(), data_dir.clone(), adapters);
    let ctx = ToolCallContext {
        session_id: "s-real-chrome".into(),
        call_id: "c-real-chrome".into(),
        workspace_root: data_dir.clone(),
        workspace_id: None,
        cancel: CancellationToken::new(),
        knowledge_base_id: None,
    };

    // 3. 未启动时查 status：必须 0ms 级别返回 running=false，绝不冷启动 Chrome
    let t0 = Instant::now();
    let status_before = call_tool(&kernel, "browser_session", json!({ "action": "status" }), &ctx).await;
    assert!(!status_before.is_error, "status err: {}", status_before.text);
    assert!(
        t0.elapsed() < Duration::from_secs(1),
        "status should not launch chrome, took {:?}",
        t0.elapsed()
    );
    let st_json: Value = serde_json::from_str(&status_before.text).unwrap();
    assert_eq!(st_json["running"], false);
    assert_eq!(st_json["status"], "stopped");

    // 4. 真实启动无头 Chrome 并直达本地测试页
    let t_start = Instant::now();
    let started = call_tool(
        &kernel,
        "browser_session",
        json!({ "action": "start", "url": demo_url }),
        &ctx,
    )
    .await;
    assert!(
        !started.is_error,
        "real chrome start failed in {:?}: {}",
        t_start.elapsed(),
        started.text
    );
    eprintln!("[real_chrome_cdp_e2e] Real Chrome started in {:?}", t_start.elapsed());
    assert!(
        t_start.elapsed() < Duration::from_secs(12),
        "chrome startup too slow: {:?}",
        t_start.elapsed()
    );
    assert!(
        data_dir.join("browser_profile").is_dir(),
        "expected persistent browser_profile under data_dir"
    );
    let start_json: Value = serde_json::from_str(&started.text).unwrap();
    assert_eq!(start_json["status"], "started");
    assert_eq!(start_json["tab"]["title"], "Mio Real Chrome Test");

    // 5. 启动后再查 status：必须 running=true 且有标签页
    let status_after = call_tool(&kernel, "browser_session", json!({ "action": "status" }), &ctx).await;
    assert!(!status_after.is_error);
    let st_running: Value = serde_json::from_str(&status_after.text).unwrap();
    assert_eq!(st_running["running"], true);
    assert!(!st_running["tabs"].as_array().unwrap().is_empty());

    // 6. browser_read 读取真实 DOM
    let read_res = call_tool(&kernel, "browser_read", json!({ "format": "markdown" }), &ctx).await;
    assert!(!read_res.is_error, "browser_read err: {}", read_res.text);
    assert!(
        read_res.text.contains("Hello from Real Chrome"),
        "unexpected browser_read output: {}",
        read_res.text
    );

    // 7. browser_act(fill + click) + browser_eval 验证真实 JS 交互
    let fill_res = call_tool(
        &kernel,
        "browser_act",
        json!({ "action": "fill", "target": "#q", "value": "mio-cdp-ok" }),
        &ctx,
    )
    .await;
    assert!(!fill_res.is_error, "fill err: {}", fill_res.text);

    let click_res = call_tool(
        &kernel,
        "browser_act",
        json!({ "action": "click", "target": "#go" }),
        &ctx,
    )
    .await;
    assert!(!click_res.is_error, "click err: {}", click_res.text);

    let eval_res = call_tool(
        &kernel,
        "browser_eval",
        json!({ "expression": "document.getElementById('result').textContent" }),
        &ctx,
    )
    .await;
    assert!(!eval_res.is_error, "eval err: {}", eval_res.text);
    assert_eq!(eval_res.text.trim(), "CLICKED:mio-cdp-ok:TRUSTED=true");

    // 7b. 验证 Playwright 风格语义定位器（placeholder / role / text 大小写不敏感子串 + 未命中候选提示）
    let fill_ph = call_tool(
        &kernel,
        "browser_act",
        json!({
            "action": "fill",
            "locator": { "by": "placeholder", "value": "TYPE HERE" },
            "value": "semantic-ok"
        }),
        &ctx,
    )
    .await;
    assert!(!fill_ph.is_error, "placeholder fill err: {}", fill_ph.text);

    let click_role = call_tool(
        &kernel,
        "browser_act",
        json!({
            "action": "click",
            "locator": { "by": "role", "role": "button", "value": "run" }
        }),
        &ctx,
    )
    .await;
    assert!(!click_role.is_error, "role click err: {}", click_role.text);
    let eval_role = call_tool(
        &kernel,
        "browser_eval",
        json!({ "expression": "document.getElementById('result').textContent" }),
        &ctx,
    )
    .await;
    assert_eq!(eval_role.text.trim(), "CLICKED:semantic-ok:TRUSTED=true");

    let click_text = call_tool(
        &kernel,
        "browser_act",
        json!({
            "action": "click",
            "locator": { "by": "text", "value": "learn more" }
        }),
        &ctx,
    )
    .await;
    assert!(!click_text.is_error, "text click err: {}", click_text.text);
    let eval_link = call_tool(
        &kernel,
        "browser_eval",
        json!({ "expression": "document.getElementById('result').textContent" }),
        &ctx,
    )
    .await;
    assert_eq!(eval_link.text.trim(), "LINK_TRUSTED:true");

    let miss_text = call_tool(
        &kernel,
        "browser_act",
        json!({
            "action": "click",
            "locator": { "by": "text", "value": "nonexistent button" }
        }),
        &ctx,
    )
    .await;
    assert!(miss_text.is_error, "expected miss error");
    assert!(
        miss_text.text.contains("Learn more about Mio") && miss_text.text.contains("Run"),
        "expected clickable candidates in miss error, got: {}",
        miss_text.text
    );

    // 8. browser_screenshot 验证真实 PNG 截图落盘
    let shot_res = call_tool(
        &kernel,
        "browser_screenshot",
        json!({ "save_path": "real_shot.png" }),
        &ctx,
    )
    .await;
    assert!(!shot_res.is_error, "screenshot err: {}", shot_res.text);
    let png_bytes = std::fs::read(data_dir.join("real_shot.png")).expect("read saved png");
    assert!(png_bytes.starts_with(b"\x89PNG\r\n\x1a\n"));
    assert!(png_bytes.len() > 1000, "png too small: {}", png_bytes.len());

    // 9. desktop=false 切移动端视口与 UA
    let mobile_open = call_tool(
        &kernel,
        "browser_open",
        json!({ "url": demo_url, "desktop": false }),
        &ctx,
    )
    .await;
    assert!(!mobile_open.is_error, "mobile open err: {}", mobile_open.text);
    let ua_and_width = call_tool(
        &kernel,
        "browser_eval",
        json!({ "expression": "window.innerWidth + '|' + navigator.userAgent" }),
        &ctx,
    )
    .await;
    assert!(!ua_and_width.is_error);
    assert!(
        ua_and_width.text.starts_with("390|") && ua_and_width.text.contains("Mobile"),
        "expected mobile viewport/UA, got: {}",
        ua_and_width.text
    );

    // 10. 写入持久 Cookie → close 彻底关进程 → 重启验证 Cookie 留存
    let set_cookie = call_tool(
        &kernel,
        "browser_eval",
        json!({ "expression": "document.cookie = 'mio_persist=yes; max-age=3600; path=/'; document.cookie" }),
        &ctx,
    )
    .await;
    assert!(!set_cookie.is_error);

    let close_res = call_tool(&kernel, "browser_session", json!({ "action": "close" }), &ctx).await;
    assert!(!close_res.is_error, "close err: {}", close_res.text);

    let status_closed = call_tool(&kernel, "browser_session", json!({ "action": "status" }), &ctx).await;
    let st_closed: Value = serde_json::from_str(&status_closed.text).unwrap();
    assert_eq!(st_closed["running"], false);

    // 重启并验证持久化 profile 保留了 Cookie
    let restarted = call_tool(
        &kernel,
        "browser_session",
        json!({ "action": "start", "url": demo_url }),
        &ctx,
    )
    .await;
    assert!(!restarted.is_error, "restart err: {}", restarted.text);

    let cookies_after = call_tool(&kernel, "browser_cookies", json!({ "action": "list" }), &ctx).await;
    assert!(!cookies_after.is_error);
    assert!(
        cookies_after.text.contains("mio_persist"),
        "expected persistent cookie after restart, got: {}",
        cookies_after.text
    );

    // 最终关闭并清理临时目录
    let final_close = call_tool(&kernel, "browser_session", json!({ "action": "close" }), &ctx).await;
    assert!(!final_close.is_error);
    let _ = std::fs::remove_dir_all(&data_dir);
}

#[tokio::test]
async fn reclaims_stale_orphan_chrome_holding_profile_lock() {
    let Some(chrome_bin) = mio_platform_desktop::detect_chrome_binary() else {
        eprintln!("[skip] 未检测到本机 Chrome/Edge，跳过孤儿锁自愈 E2E。");
        return;
    };
    let dir = test_scratch_dir("mio-cdp-orphan-lock");
    let profile_dir = dir.join("browser_profile");
    std::fs::create_dir_all(&profile_dir).unwrap();

    // 故意用外部裸进程拉起一个不写 .mio-cdp.pid 的无头 Chrome，模拟旧版强制结束后的孤儿僵尸进程锁死 lockfile
    let mut orphan = std::process::Command::new(&chrome_bin)
        .args([
            "--headless=new",
            "--remote-debugging-port=0",
            &format!("--user-data-dir={}", profile_dir.display()),
            "--no-first-run",
            "--no-default-browser-check",
            "--no-sandbox",
            "--disable-gpu-sandbox",
            "about:blank",
        ])
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .spawn()
        .expect("spawn orphan chrome");

    // 等待孤儿 Chrome 锁定 lockfile
    let lock_deadline = Instant::now() + Duration::from_secs(5);
    while Instant::now() < lock_deadline
        && !mio_platform_desktop::cdp_guard::is_profile_locked(&profile_dir)
    {
        tokio::time::sleep(Duration::from_millis(80)).await;
    }

    let http = reqwest::Client::builder()
        .no_proxy()
        .connect_timeout(Duration::from_millis(500))
        .timeout(Duration::from_secs(10))
        .build()
        .unwrap();
    let cfg = CdpLaunchConfig {
        binary: chrome_bin,
        profile_dir: profile_dir.clone(),
        visible: false,
    };

    // spawn_chrome_cdp 必须自动识别并回收孤儿 Chrome，成功启动而不报退出码 21
    let mut handle = spawn_chrome_cdp(&cfg, &http)
        .await
        .expect("spawn_chrome_cdp must auto-reclaim stale orphan profile lock");
    assert!(handle.debug_base_url.starts_with("http://127.0.0.1:"));
    handle.shutdown().await;
    let _ = orphan.kill();
    let _ = orphan.wait();
    let _ = std::fs::remove_dir_all(&dir);
}
