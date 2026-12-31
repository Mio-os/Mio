mod window_bounds;

use mio_desktop_host::{
    current_portable_root, find_sidecar_binary, read_build_hash, BootstrapContext,
    BootstrapManager, SidecarHostPaths, SidecarManager, SidecarSessionInfo, SidecarStatus,
};
use window_bounds::{PhysicalRect, WindowBoundsManager};
use std::fs::OpenOptions;
use std::io::Write;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;
use tauri::{AppHandle, Emitter, Manager, RunEvent, State, WebviewUrl, WebviewWindowBuilder, WindowEvent};

const PET_OVERLAY_LABEL: &str = "pet_overlay";

#[derive(Default)]
struct AppExitFlag(AtomicBool);

fn diag_log_path(file_name: &str) -> PathBuf {
    if let Some(root) = current_portable_root() {
        let _ = std::fs::create_dir_all(&root);
        return root.join(file_name);
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            return dir.join(file_name);
        }
    }
    std::env::temp_dir().join(file_name)
}

fn append_diag_line(file_name: &str, message: &str) {
    let path = diag_log_path(file_name);
    if let Ok(mut file) = OpenOptions::new().create(true).append(true).open(path) {
        let _ = writeln!(file, "{message}");
    }
}

#[cfg(windows)]
fn show_native_error_box(title: &str, message: &str) {
    #[link(name = "user32")]
    extern "system" {
        fn MessageBoxW(hwnd: *mut core::ffi::c_void, text: *const u16, caption: *const u16, kind: u32) -> i32;
    }
    const MB_OK_ERROR: u32 = 0x0000_0010;
    let text_w: Vec<u16> = message.encode_utf16().chain(std::iter::once(0)).collect();
    let title_w: Vec<u16> = title.encode_utf16().chain(std::iter::once(0)).collect();
    unsafe {
        MessageBoxW(core::ptr::null_mut(), text_w.as_ptr(), title_w.as_ptr(), MB_OK_ERROR);
    }
}

#[cfg(not(windows))]
fn show_native_error_box(_title: &str, message: &str) {
    eprintln!("{message}");
}

fn report_fatal(context: &str) {
    let crash_path = diag_log_path("mio-crash.log");
    append_diag_line("mio-crash.log", context);
    append_diag_line("mio-startup.log", &format!("[FATAL] {context}"));
    show_native_error_box(
        "Mio Desktop 启动失败",
        &format!("{context}\n\n详细日志已写入：\n{}", crash_path.display()),
    );
}

fn portable_webview_data_dir() -> Option<PathBuf> {
    let dir = current_portable_root()?.join("webview2");
    let _ = std::fs::create_dir_all(&dir);
    Some(dir)
}

fn sidecar_host_paths(app: &AppHandle) -> SidecarHostPaths {
    #[cfg(debug_assertions)]
    let dev_manifest_dir = option_env!("CARGO_MANIFEST_DIR").map(PathBuf::from);
    #[cfg(not(debug_assertions))]
    let dev_manifest_dir = None;

    SidecarHostPaths {
        resource_dir: app.path().resource_dir().ok(),
        app_data_dir: app.path().app_data_dir().ok(),
        dev_manifest_dir,
    }
}

fn read_window_rect(window: &tauri::Window) -> Option<PhysicalRect> {
    let pos = window.outer_position().ok()?;
    let size = window.inner_size().ok()?;
    Some(PhysicalRect {
        x: pos.x,
        y: pos.y,
        width: size.width,
        height: size.height,
    })
}

fn read_webview_window_rect(window: &tauri::WebviewWindow) -> Option<PhysicalRect> {
    let pos = window.outer_position().ok()?;
    let size = window.inner_size().ok()?;
    Some(PhysicalRect {
        x: pos.x,
        y: pos.y,
        width: size.width,
        height: size.height,
    })
}

fn read_monitor_work_area(monitor: Option<tauri::Monitor>) -> (Option<PhysicalRect>, f64) {
    match monitor {
        Some(m) => {
            let wa = m.work_area();
            (
                Some(PhysicalRect {
                    x: wa.position.x,
                    y: wa.position.y,
                    width: wa.size.width,
                    height: wa.size.height,
                }),
                m.scale_factor(),
            )
        }
        None => (None, 1.0),
    }
}

/// 统一主窗口最大化 / 还原切换：最大化前锁定真实窗口矩形，还原后显式回写物理坐标与尺寸，
/// 彻底规避 Windows `decorations: false` 下 `unmaximize()` 丢失原尺寸被撑成全屏大小的缺陷。
#[tauri::command]
fn window_toggle_maximize(
    window: tauri::Window,
    bounds_mgr: State<'_, WindowBoundsManager>,
) -> Result<bool, String> {
    require_main_window_label(window.label())?;
    let now = Instant::now();
    let currently_maximized = window.is_maximized().map_err(|e| e.to_string())?;
    if !currently_maximized {
        let current_rect = read_window_rect(&window);
        bounds_mgr.capture_before_maximize(current_rect, now);
        window.maximize().map_err(|e| e.to_string())?;
        return Ok(window.is_maximized().unwrap_or(true));
    }

    let (work_area, scale_factor) =
        read_monitor_work_area(window.current_monitor().ok().flatten());
    let restore_target = bounds_mgr.prepare_restore_target(work_area, scale_factor, now);
    window.unmaximize().map_err(|e| e.to_string())?;
    if let Some(target) = restore_target {
        let _ = window.set_size(tauri::PhysicalSize::new(target.width, target.height));
        let _ = window.set_position(tauri::PhysicalPosition::new(target.x, target.y));
    }
    Ok(window.is_maximized().unwrap_or(false))
}

fn require_main_window_label(label: &str) -> Result<(), String> {
    if label != "main" {
        return Err("forbidden window".to_string());
    }
    Ok(())
}

fn require_known_window_label(label: &str) -> Result<(), String> {
    if label != "main" && label != PET_OVERLAY_LABEL {
        return Err("forbidden window".to_string());
    }
    Ok(())
}

/// 查询本次冷/热启动的原生引导上下文（仅允许主窗口调用）。
#[tauri::command]
fn bootstrap_get_context(
    window: tauri::Window,
    manager: State<'_, BootstrapManager>,
) -> Result<BootstrapContext, String> {
    require_main_window_label(window.label())?;
    manager.context()
}

/// 前端完成冷启动引导后持久化版本/资源指纹与 Tier-2 sentinel（仅允许主窗口调用）。
#[tauri::command]
fn bootstrap_mark_complete(
    window: tauri::Window,
    manager: State<'_, BootstrapManager>,
    asset_fingerprint: String,
    runtime_fingerprint: String,
    schema_version: u32,
) -> Result<(), String> {
    require_main_window_label(window.label())?;
    manager.mark_complete(asset_fingerprint, runtime_fingerprint, schema_version)
}

/// 前端健康挂载后清除 `boot_in_progress` 并归零早崩计数（仅允许主窗口调用）。
#[tauri::command]
fn bootstrap_mark_healthy(
    window: tauri::Window,
    manager: State<'_, BootstrapManager>,
) -> Result<(), String> {
    require_main_window_label(window.label())?;
    manager.mark_healthy()
}

/// 切换是否允许启动时并行预拉起本机 Rust Sidecar（仅允许主窗口调用）；
/// 关闭时顺带回收尚未被前端认领的启动期预拉起进程，避免远端节点用户残留后台内核。
#[tauri::command]
fn bootstrap_set_auto_sidecar(
    window: tauri::Window,
    manager: State<'_, BootstrapManager>,
    sidecar_mgr: State<'_, SidecarManager>,
    enabled: bool,
) -> Result<(), String> {
    require_main_window_label(window.label())?;
    let res = manager.set_auto_start_local_sidecar(enabled);
    if !enabled {
        let _ = sidecar_mgr.stop_if_unclaimed();
    }
    res
}

/// 启动或复用本机 Rust 内核 Sidecar（`mio-server-rs --port 0 --ready-json`），仅允许主窗口调用，在后台阻塞线程池执行以免卡死 IPC 线程。
#[tauri::command]
async fn sidecar_start(
    window: tauri::Window,
    app: AppHandle,
) -> Result<SidecarSessionInfo, String> {
    require_main_window_label(window.label())?;
    if app.state::<AppExitFlag>().0.load(Ordering::SeqCst) {
        return Err("应用正在退出，已拒绝启动 Sidecar".to_string());
    }
    let app_cloned = app.clone();
    let paths = sidecar_host_paths(&app_cloned);
    tauri::async_runtime::spawn_blocking(move || {
        app_cloned.state::<SidecarManager>().start(&paths)
    })
    .await
    .map_err(|e| format!("Sidecar 启动线程异常: {e}"))?
}

/// 优雅关闭本机 Rust 内核 Sidecar 进程（仅允许主窗口调用）。
#[tauri::command]
fn sidecar_stop(
    window: tauri::Window,
    manager: State<'_, SidecarManager>,
) -> Result<(), String> {
    require_main_window_label(window.label())?;
    manager.stop();
    Ok(())
}

/// 查询本机 Sidecar 运行态与可执行文件探测结果（仅允许主窗口调用，防止悬浮窗窃取 Bearer Token）。
#[tauri::command]
fn sidecar_status(
    window: tauri::Window,
    app: AppHandle,
    manager: State<'_, SidecarManager>,
) -> Result<SidecarStatus, String> {
    require_main_window_label(window.label())?;
    let paths = sidecar_host_paths(&app);
    Ok(manager.status(&paths))
}

fn compute_pet_overlay_position(
    monitor_w: u32,
    monitor_h: u32,
    scale_factor: f64,
    win_w: f64,
    win_h: f64,
) -> (f64, f64) {
    let scale = if scale_factor.is_finite() && scale_factor > 0.0 {
        scale_factor
    } else {
        1.0
    };
    let sw = monitor_w as f64 / scale;
    let sh = monitor_h as f64 / scale;
    ((sw - win_w - 36.0).max(24.0), (sh - win_h - 68.0).max(24.0))
}

/// 打开或复用无边框透明置顶 Windows 桌宠小窗（仅允许主窗口调用）。
#[tauri::command]
fn pet_open_overlay(
    window: tauri::Window,
    app: AppHandle,
    size_px: Option<f64>,
) -> Result<(), String> {
    require_main_window_label(window.label())?;
    let pet_size = size_px
        .filter(|v| v.is_finite())
        .unwrap_or(148.0)
        .clamp(96.0, 220.0);
    let win_w = pet_size + 76.0;
    let win_h = pet_size + 96.0;

    if let Some(win) = app.get_webview_window(PET_OVERLAY_LABEL) {
        let _ = win.set_size(tauri::LogicalSize::new(win_w, win_h));
        let _ = win.set_always_on_top(true);
        win.show().map_err(|e| e.to_string())?;
        return Ok(());
    }

    let mut builder = WebviewWindowBuilder::new(
        &app,
        PET_OVERLAY_LABEL,
        WebviewUrl::App("index.html?window=pet_overlay".into()),
    )
    .title("Mio Pet")
    .inner_size(win_w, win_h)
    .transparent(true)
    .decorations(false)
    .always_on_top(true)
    .skip_taskbar(true)
    .resizable(false)
    .shadow(false);

    if let Some(wv2_dir) = portable_webview_data_dir() {
        builder = builder.data_directory(wv2_dir);
    }

    if let Ok(Some(monitor)) = app.primary_monitor() {
        let (x, y) = compute_pet_overlay_position(
            monitor.size().width,
            monitor.size().height,
            monitor.scale_factor(),
            win_w,
            win_h,
        );
        builder = builder.position(x, y);
    }

    let overlay_win = builder.build().map_err(|e| e.to_string())?;
    let app_for_overlay = app.clone();
    overlay_win.on_window_event(move |event| {
        if matches!(event, WindowEvent::Destroyed)
            && !app_for_overlay.state::<AppExitFlag>().0.load(Ordering::SeqCst)
        {
            let _ = app_for_overlay.emit("mio-pet-overlay-closed", serde_json::json!({}));
        }
    });
    Ok(())
}

/// 前后台单宿主交接用：仅临时隐藏桌面悬浮窗（仅允许主窗口调用）。
#[tauri::command]
fn pet_hide_overlay(window: tauri::Window, app: AppHandle) -> Result<(), String> {
    require_main_window_label(window.label())?;
    if let Some(win) = app.get_webview_window(PET_OVERLAY_LABEL) {
        win.hide().map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// 关闭系统桌面桌宠悬浮窗（允许主窗口或悬浮窗自身调用）。
#[tauri::command]
fn pet_close_overlay(window: tauri::Window, app: AppHandle) -> Result<(), String> {
    require_known_window_label(window.label())?;
    if let Some(win) = app.get_webview_window(PET_OVERLAY_LABEL) {
        win.close().map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// 从桌面悬浮窗点击唤醒并聚焦主窗口。
#[tauri::command]
fn pet_focus_main(window: tauri::Window, app: AppHandle) -> Result<(), String> {
    require_known_window_label(window.label())?;
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.unminimize();
        let _ = win.show();
        let _ = win.set_focus();
    }
    Ok(())
}

/// 主窗 → 桌宠悬浮窗单向状态广播（仅允许主窗口调用，Rust 作单真源中介）。
#[tauri::command]
fn pet_sync_state(
    window: tauri::Window,
    app: AppHandle,
    payload: serde_json::Value,
) -> Result<(), String> {
    require_main_window_label(window.label())?;
    app.emit("mio-pet-state", payload).map_err(|e| e.to_string())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let _ = std::fs::remove_file(diag_log_path("mio-startup.log"));
    append_diag_line("mio-startup.log", "[1] run() entered");

    std::panic::set_hook(Box::new(|info| {
        report_fatal(&format!("程序发生未捕获异常（panic）：{info}"));
    }));

    let builder_result = tauri::Builder::default()
        .manage(BootstrapManager::default())
        .manage(SidecarManager::default())
        .manage(AppExitFlag::default())
        .manage(WindowBoundsManager::default())
        .setup(|app| {
            append_diag_line("mio-startup.log", "[3] setup() entered");
            let portable_root = current_portable_root();
            let portable_mode = portable_root.is_some();
            let state_root = if let Some(ref root) = portable_root {
                root.clone()
            } else {
                app.path()
                    .app_data_dir()
                    .map_err(|e| format!("无法获取应用数据目录: {e}"))?
            };
            let portable_wv2_dir = portable_webview_data_dir();
            let webview_udf = if let Some(ref dir) = portable_wv2_dir {
                dir.clone()
            } else {
                app.path()
                    .app_local_data_dir()
                    .or_else(|_| app.path().app_data_dir())
                    .map_err(|e| format!("无法获取 WebView2 数据目录: {e}"))?
            };
            let app_version = app.package_info().version.to_string();
            let exe_dir = std::env::current_exe()
                .ok()
                .and_then(|p| p.parent().map(PathBuf::from));
            let build_hash = read_build_hash(exe_dir.as_deref(), &app_version);

            let bootstrap_ctx = app.state::<BootstrapManager>().prepare_on_boot(
                &state_root,
                &webview_udf,
                &app_version,
                &build_hash,
                portable_mode,
            );
            append_diag_line(
                "mio-startup.log",
                &format!(
                    "[3.5] bootstrap prepared: version={} build={} portable={} cold_reason={:?} pruned={} auto_sidecar={}",
                    bootstrap_ctx.app_version,
                    bootstrap_ctx.build_hash,
                    bootstrap_ctx.portable_mode,
                    bootstrap_ctx.native_cold_reason,
                    bootstrap_ctx.pruned_on_boot,
                    bootstrap_ctx.auto_start_local_sidecar,
                ),
            );

            let startup_sidecar_paths = sidecar_host_paths(app.handle());
            if bootstrap_ctx.auto_start_local_sidecar
                && find_sidecar_binary(&startup_sidecar_paths).is_some()
            {
                let app_cloned = app.handle().clone();
                std::thread::spawn(move || {
                    if app_cloned.state::<AppExitFlag>().0.load(Ordering::SeqCst) {
                        return;
                    }
                    let _ = app_cloned
                        .state::<SidecarManager>()
                        .pre_spawn(&startup_sidecar_paths);
                });
                append_diag_line(
                    "mio-startup.log",
                    "[3.6] parallel sidecar pre-spawn dispatched",
                );
            }

            let win_cfg = app
                .config()
                .app
                .windows
                .first()
                .cloned()
                .ok_or_else(|| "tauri.conf.json 缺少主窗口配置".to_string())?;

            let mut win_builder = WebviewWindowBuilder::from_config(app.handle(), &win_cfg)?;
            if let Some(wv2_dir) = portable_wv2_dir {
                append_diag_line(
                    "mio-startup.log",
                    &format!("[4] portable webview2 dir = {}", wv2_dir.display()),
                );
                win_builder = win_builder.data_directory(wv2_dir);
            }
            let win = win_builder.build()?;
            let app_for_main = app.handle().clone();
            let win_for_events = win.clone();
            win.on_window_event(move |event| {
                match event {
                    WindowEvent::CloseRequested { .. } | WindowEvent::Destroyed => {
                        app_for_main.state::<AppExitFlag>().0.store(true, Ordering::SeqCst);
                        if let Some(overlay) = app_for_main.get_webview_window(PET_OVERLAY_LABEL) {
                            let _ = overlay.close();
                        }
                    }
                    WindowEvent::Resized(_) | WindowEvent::Moved(_) => {
                        let is_max = win_for_events.is_maximized().unwrap_or(false);
                        let is_min = win_for_events.is_minimized().unwrap_or(false);
                        if let Some(rect) = read_webview_window_rect(&win_for_events) {
                            let (work_area, _) = read_monitor_work_area(
                                win_for_events.current_monitor().ok().flatten(),
                            );
                            app_for_main
                                .state::<WindowBoundsManager>()
                                .record_geometry_event(rect, is_max, is_min, work_area, Instant::now());
                        }
                    }
                    _ => {}
                }
            });
            let _ = win.show();
            let _ = win.set_focus();
            if let Some(initial_rect) = read_webview_window_rect(&win) {
                app.state::<WindowBoundsManager>().seed_initial(initial_rect);
            }
            append_diag_line("mio-startup.log", "[5] main window built & shown");
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            window_toggle_maximize,
            bootstrap_get_context,
            bootstrap_mark_complete,
            bootstrap_mark_healthy,
            bootstrap_set_auto_sidecar,
            sidecar_start,
            sidecar_stop,
            sidecar_status,
            pet_open_overlay,
            pet_hide_overlay,
            pet_close_overlay,
            pet_focus_main,
            pet_sync_state,
        ])
        .build(tauri::generate_context!());

    let app = match builder_result {
        Ok(app) => {
            append_diag_line("mio-startup.log", "[2] tauri Builder::build() ok");
            app
        }
        Err(err) => {
            report_fatal(&format!("Tauri 运行时初始化失败：{err:#?}"));
            return;
        }
    };

    app.run(|app_handle, event| {
        if matches!(event, RunEvent::Exit) {
            app_handle.state::<AppExitFlag>().0.store(true, Ordering::SeqCst);
            app_handle.state::<BootstrapManager>().mark_clean_exit();
            app_handle.state::<SidecarManager>().shutdown();
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn main_window_acl_blocks_pet_overlay_and_unknown_windows() {
        assert!(require_main_window_label("main").is_ok());
        assert_eq!(
            require_main_window_label(PET_OVERLAY_LABEL).unwrap_err(),
            "forbidden window"
        );
        assert_eq!(
            require_main_window_label("evil_win").unwrap_err(),
            "forbidden window"
        );
        assert!(require_known_window_label("main").is_ok());
        assert!(require_known_window_label(PET_OVERLAY_LABEL).is_ok());
        assert!(require_known_window_label("evil_win").is_err());
    }

    #[test]
    fn pet_overlay_position_guards_zero_and_non_finite_scale() {
        let (x0, y0) = compute_pet_overlay_position(1920, 1080, 0.0, 224.0, 244.0);
        assert!(x0.is_finite() && y0.is_finite());
        assert_eq!((x0, y0), (1920.0 - 224.0 - 36.0, 1080.0 - 244.0 - 68.0));

        let (xn, yn) = compute_pet_overlay_position(1920, 1080, f64::NAN, 224.0, 244.0);
        assert_eq!((xn, yn), (x0, y0));

        let (xs, ys) = compute_pet_overlay_position(3840, 2160, 2.0, 224.0, 244.0);
        assert_eq!((xs, ys), (x0, y0));
    }
}
