mod sidecar;

use sidecar::{SidecarManager, SidecarSessionInfo, SidecarStatus};
use tauri::{AppHandle, Emitter, Manager, RunEvent, State, WebviewUrl, WebviewWindowBuilder};

const PET_OVERLAY_LABEL: &str = "pet_overlay";

#[tauri::command]
fn desktop_runtime_info() -> serde_json::Value {
    serde_json::json!({
        "shell": "tauri-2",
        "os": std::env::consts::OS,
        "arch": std::env::consts::ARCH,
    })
}

/// 启动或复用本机 Rust 内核 Sidecar（`mio-server-rs --port 0 --ready-json`）。
#[tauri::command]
fn sidecar_start(
    app: AppHandle,
    manager: State<'_, SidecarManager>,
) -> Result<SidecarSessionInfo, String> {
    manager.start(&app)
}

/// 优雅关闭本机 Rust 内核 Sidecar 进程。
#[tauri::command]
fn sidecar_stop(manager: State<'_, SidecarManager>) -> Result<(), String> {
    manager.stop();
    Ok(())
}

/// 查询本机 Sidecar 运行态与可执行文件探测结果。
#[tauri::command]
fn sidecar_status(app: AppHandle, manager: State<'_, SidecarManager>) -> SidecarStatus {
    manager.status(&app)
}

/// 打开或复用无边框透明置顶 Windows 桌宠小窗（紧贴小宠+气泡尺寸，不遮挡其余 95% 桌面）。
#[tauri::command]
fn pet_open_overlay(app: AppHandle, size_px: Option<f64>) -> Result<(), String> {
    let pet_size = size_px.unwrap_or(148.0).clamp(96.0, 220.0);
    let win_w = pet_size + 140.0;
    let win_h = pet_size + 140.0;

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

    if let Ok(Some(monitor)) = app.primary_monitor() {
        let scale = monitor.scale_factor();
        let sw = monitor.size().width as f64 / scale;
        let sh = monitor.size().height as f64 / scale;
        builder = builder.position((sw - win_w - 36.0).max(24.0), (sh - win_h - 68.0).max(24.0));
    }

    builder.build().map_err(|e| e.to_string())?;
    Ok(())
}

/// 关闭系统桌面桌宠悬浮窗。
#[tauri::command]
fn pet_close_overlay(app: AppHandle) -> Result<(), String> {
    if let Some(win) = app.get_webview_window(PET_OVERLAY_LABEL) {
        win.close().map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// 主窗 → 桌宠悬浮窗单向状态广播（Rust 作单真源中介）。
#[tauri::command]
fn pet_sync_state(app: AppHandle, payload: serde_json::Value) -> Result<(), String> {
    app.emit("mio-pet-state", payload).map_err(|e| e.to_string())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let app = tauri::Builder::default()
        .manage(SidecarManager::default())
        .invoke_handler(tauri::generate_handler![
            desktop_runtime_info,
            sidecar_start,
            sidecar_stop,
            sidecar_status,
            pet_open_overlay,
            pet_close_overlay,
            pet_sync_state,
        ])
        .build(tauri::generate_context!())
        .expect("error while building Mio Desktop");

    app.run(|app_handle, event| {
        if matches!(event, RunEvent::Exit) {
            app_handle.state::<SidecarManager>().stop();
        }
    });
}
