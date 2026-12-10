#[tauri::command]
fn desktop_runtime_info() -> serde_json::Value {
    serde_json::json!({
        "shell": "tauri-2",
        "os": std::env::consts::OS,
        "arch": std::env::consts::ARCH,
    })
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![desktop_runtime_info])
        .run(tauri::generate_context!())
        .expect("error while running Mio Desktop");
}
