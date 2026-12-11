use tauri::{AppHandle, Emitter, Manager, WebviewUrl, WebviewWindowBuilder};

const PET_OVERLAY_LABEL: &str = "pet_overlay";

#[tauri::command]
fn desktop_runtime_info() -> serde_json::Value {
    serde_json::json!({
        "shell": "tauri-2",
        "os": std::env::consts::OS,
        "arch": std::env::consts::ARCH,
    })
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

/// 桌宠悬浮窗 → 主窗快捷发送指令（仍由主窗唯一总插座发往后端）。
#[tauri::command]
fn pet_send_quick_message(app: AppHandle, text: String) -> Result<(), String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return Ok(());
    }
    app.emit("mio-pet-quick-send", trimmed)
        .map_err(|e| e.to_string())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![
            desktop_runtime_info,
            pet_open_overlay,
            pet_close_overlay,
            pet_sync_state,
            pet_send_quick_message,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Mio Desktop");
}
