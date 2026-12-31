//! Windows 平台专属原生私有插头（`mio-platform-windows`）：
//! - 纯 Win32 / COM 原生实现（零 `powershell.exe` 冷启），覆盖 Per-Monitor DPI V2 物理像素截屏、
//!   STA `IUIAutomation` 控件树、`SendInput` 键鼠/组合键、窗口与进程管理、无损剪贴板及 DPAPI 密钥封装；
//! - 非 Windows 目标自动编译为空壳，确保 Linux / macOS 交叉编译零报错。

pub mod appcontainer;
pub mod apps;
pub mod background;
pub mod clipboard;
pub mod dpapi;
pub mod dpi;
pub mod input;
pub mod job;
pub mod sandbox;
pub mod screenshot;
pub mod uia;

pub use dpapi::{protect_bytes, unprotect_bytes};
pub use job::ChildJobGuard;
#[cfg(target_os = "windows")]
pub use sandbox::WindowsSandboxExecutor;

#[cfg(target_os = "windows")]
mod backend {
    use crate::{apps, background, clipboard, input, screenshot, uia};
    use async_trait::async_trait;
    use mio_tools::{
        escape_xml_attr, format_device_hits, match_text, text_overlap_score, DeviceAppEntry,
        DeviceBackend, DeviceCapabilities, DeviceFindOutcome, DeviceForegroundApp,
        DeviceScreenshot,
    };
    use std::path::PathBuf;
    use std::time::{Duration, Instant};

    /// Windows 原生桌面操控后端（实现公共 `DeviceBackend` 插槽，零外部子进程）。
    #[derive(Debug, Clone)]
    pub struct WindowsDeviceBackend {
        shot_dir: PathBuf,
    }

    impl WindowsDeviceBackend {
        pub fn new(shot_dir: PathBuf) -> Self {
            Self { shot_dir }
        }

        pub fn with_default_shot_dir() -> Self {
            Self::new(std::env::temp_dir().join("mio-device-screenshots"))
        }

        /// 非抢占后台窗口截屏（`PrintWindow(PW_RENDERFULLCONTENT)`）。
        pub async fn capture_window(&self, hwnd_raw: isize) -> Result<DeviceScreenshot, String> {
            let dir = self.shot_dir.clone();
            tokio::task::spawn_blocking(move || background::capture_window_jpeg(hwnd_raw, &dir))
                .await
                .map_err(|e| format!("后台窗口截屏中断: {e}"))?
        }

        /// 非抢占后台窗口点击与输入（`PostMessageW`，不抢焦点、不挪鼠标）。
        pub async fn post_click_window(&self, hwnd_raw: isize, x: i32, y: i32) -> Result<(), String> {
            tokio::task::spawn_blocking(move || background::post_click_hwnd(hwnd_raw, x, y))
                .await
                .map_err(|e| format!("后台点击中断: {e}"))?
        }

        pub async fn post_text_window(&self, hwnd_raw: isize, text: &str) -> Result<(), String> {
            let payload = text.to_string();
            tokio::task::spawn_blocking(move || background::post_text_hwnd(hwnd_raw, &payload))
                .await
                .map_err(|e| format!("后台输入中断: {e}"))?
        }
    }

    #[async_trait]
    impl DeviceBackend for WindowsDeviceBackend {
        fn capabilities(&self) -> DeviceCapabilities {
            DeviceCapabilities::windows()
        }

        async fn dump_ui(&self, full: bool) -> Result<String, String> {
            let nodes = tokio::task::spawn_blocking(move || uia::scan_foreground(full))
                .await
                .map_err(|e| format!("UIA 任务中断: {e}"))??;
            if nodes.is_empty() {
                return Ok("<window empty=\"true\" />".to_string());
            }
            let mut xml = String::from("<window>\n");
            for n in &nodes {
                let indent = "  ".repeat((n.depth + 1).min(8));
                xml.push_str(&indent);
                xml.push_str("<node type=\"");
                xml.push_str(&escape_xml_attr(&n.desc));
                xml.push('"');
                if !n.text.trim().is_empty() {
                    let clipped: String = n.text.chars().take(120).collect();
                    xml.push_str(" text=\"");
                    xml.push_str(&escape_xml_attr(&clipped));
                    xml.push('"');
                }
                if !n.id.trim().is_empty() {
                    xml.push_str(" id=\"");
                    xml.push_str(&escape_xml_attr(&n.id));
                    xml.push('"');
                }
                xml.push_str(&format!(
                    " bounds=\"[{},{}][{},{}]\"",
                    n.l, n.t, n.r, n.b
                ));
                if n.clickable {
                    xml.push_str(" click=\"1\"");
                }
                if n.editable {
                    xml.push_str(" edit=\"1\"");
                }
                if n.scrollable {
                    xml.push_str(" scroll=\"1\"");
                }
                xml.push_str(" />\n");
            }
            xml.push_str("</window>");
            Ok(xml)
        }

        async fn find_elements(
            &self,
            text: Option<&str>,
            id: Option<&str>,
            desc: Option<&str>,
            exact: bool,
            limit: usize,
        ) -> Result<DeviceFindOutcome, String> {
            let nodes = tokio::task::spawn_blocking(|| uia::scan_foreground(false))
                .await
                .map_err(|e| format!("UIA 任务中断: {e}"))??;
            let hits: Vec<_> = nodes
                .iter()
                .filter(|n| {
                    let ok_text = text.map(|q| match_text(&n.text, q, exact)).unwrap_or(true);
                    let ok_id = id.map(|q| match_text(&n.id, q, exact)).unwrap_or(true);
                    let ok_desc = desc.map(|q| match_text(&n.desc, q, exact)).unwrap_or(true);
                    ok_text && ok_id && ok_desc
                })
                .take(limit)
                .enumerate()
                .map(|(i, n)| n.to_hit(i))
                .collect();

            let near = if hits.is_empty() {
                if let Some(q) = text {
                    let mut scored: Vec<_> = nodes
                        .iter()
                        .filter(|n| !n.text.trim().is_empty())
                        .map(|n| (text_overlap_score(&n.text, q), n))
                        .filter(|(s, _)| *s > 0)
                        .collect();
                    scored.sort_by_key(|a| std::cmp::Reverse(a.0));
                    scored
                        .into_iter()
                        .take(limit)
                        .enumerate()
                        .map(|(i, (_, n))| n.to_hit(i))
                        .collect()
                } else {
                    Vec::new()
                }
            } else {
                Vec::new()
            };

            Ok(DeviceFindOutcome { hits, near })
        }

        async fn click_element(
            &self,
            text: Option<&str>,
            id: Option<&str>,
            desc: Option<&str>,
            exact: bool,
        ) -> Result<String, String> {
            // 优先无劫持 UIA COM Pattern（Invoke / Toggle / SelectionItem）：不挪鼠标、不抢焦点
            let t_owned = text.map(str::to_string);
            let i_owned = id.map(str::to_string);
            let d_owned = desc.map(str::to_string);
            let invoke_res = tokio::task::spawn_blocking(move || {
                uia::invoke_matching_element(
                    t_owned.as_deref(),
                    i_owned.as_deref(),
                    d_owned.as_deref(),
                    exact,
                )
            })
            .await
            .map_err(|e| format!("UIA 触发任务中断: {e}"))??;

            match invoke_res {
                uia::NonHijackInvokeOutcome::Invoked { label, pattern } => {
                    return Ok(format!(
                        "已非抢占触发「{label}」（方式：UIA {pattern}，零鼠标劫持）"
                    ));
                }
                uia::NonHijackInvokeOutcome::FallbackCoords { label, x, y } => {
                    self.tap(x, y, "left", false).await?;
                    return Ok(format!("已点击「{label}」({x}, {y})"));
                }
                uia::NonHijackInvokeOutcome::NotFound => {}
            }

            let found = self.find_elements(text, id, desc, exact, 5).await?;
            let suffix = if found.near.is_empty() {
                "没有相近候选".to_string()
            } else {
                format!("相近候选：\n{}", format_device_hits(&found.near))
            };
            Err(format!(
                "未找到匹配控件。{suffix}\n可先用 device_observe(mode=\"ui_tree\") 或 device_screenshot 查看当前桌面。"
            ))
        }

        async fn screenshot(&self) -> Result<DeviceScreenshot, String> {
            let dir = self.shot_dir.clone();
            tokio::task::spawn_blocking(move || match screenshot::capture_screen_jpeg(&dir) {
                Ok(shot) => Ok(shot),
                Err(screen_err) => {
                    let fg = unsafe {
                        windows::Win32::UI::WindowsAndMessaging::GetForegroundWindow().0 as isize
                    };
                    if fg != 0 {
                        background::capture_window_jpeg(fg, &dir).map_err(|_| screen_err)
                    } else {
                        Err(screen_err)
                    }
                }
            })
            .await
            .map_err(|e| format!("截屏任务中断: {e}"))?
        }

        async fn tap(
            &self,
            x: i32,
            y: i32,
            button: &str,
            double_click: bool,
        ) -> Result<String, String> {
            let btn = button.to_string();
            tokio::task::spawn_blocking(move || input::tap(x, y, &btn, double_click))
                .await
                .map_err(|e| format!("点击任务中断: {e}"))?
        }

        async fn long_press(&self, x: i32, y: i32, duration_ms: u64) -> Result<String, String> {
            tokio::task::spawn_blocking(move || input::long_press(x, y, duration_ms))
                .await
                .map_err(|e| format!("长按任务中断: {e}"))?
        }

        async fn swipe(&self, direction: &str, distance: f64) -> Result<String, String> {
            let dir = direction.to_string();
            tokio::task::spawn_blocking(move || input::swipe(&dir, distance))
                .await
                .map_err(|e| format!("滚动任务中断: {e}"))?
        }

        async fn system_action(&self, action: &str, hotkey: Option<&str>) -> Result<String, String> {
            let act = action.to_string();
            let hk = hotkey.map(str::to_string);
            tokio::task::spawn_blocking(move || input::system_action(&act, hk.as_deref()))
                .await
                .map_err(|e| format!("快捷键任务中断: {e}"))?
        }

        async fn input_text(
            &self,
            text: &str,
            target_text: Option<&str>,
            target_id: Option<&str>,
            target_desc: Option<&str>,
        ) -> Result<String, String> {
            if target_text.is_some() || target_id.is_some() || target_desc.is_some() {
                // 优先无劫持 UIA ValuePattern 直写：不挪鼠标、不碰剪贴板
                let tt = target_text.map(str::to_string);
                let ti = target_id.map(str::to_string);
                let td = target_desc.map(str::to_string);
                let val = text.to_string();
                let direct_ok = tokio::task::spawn_blocking(move || {
                    uia::set_matching_value(tt.as_deref(), ti.as_deref(), td.as_deref(), &val)
                })
                .await
                .unwrap_or(false);
                if direct_ok {
                    return Ok("已输入文本（方式：非抢占 UIA ValuePattern 直写，零键鼠/剪贴板劫持）".to_string());
                }
                let _ = self
                    .click_element(target_text, target_id, target_desc, false)
                    .await?;
                tokio::time::sleep(Duration::from_millis(80)).await;
            }
            let payload = text.to_string();
            tokio::task::spawn_blocking(move || {
                if uia::try_set_focused_value(&payload) {
                    return Ok("已输入文本（方式：UIA ValuePattern 直写）".to_string());
                }
                // 无损剪贴板粘贴兜底：先备份用户原剪贴板，Ctrl+V 粘贴完成后自动恢复（原空则清空）。
                let saved = clipboard::get_text().ok().flatten();
                clipboard::set_text(&payload)?;
                std::thread::sleep(Duration::from_millis(30));
                let paste_res = input::send_ctrl_v();
                std::thread::sleep(Duration::from_millis(80));
                match saved {
                    Some(prev) => {
                        let _ = clipboard::set_text(&prev);
                    }
                    None => {
                        let _ = clipboard::clear();
                    }
                }
                paste_res?;
                Ok("已输入文本（方式：剪贴板粘贴并已恢复原剪贴板）".to_string())
            })
            .await
            .map_err(|e| format!("输入任务中断: {e}"))?
        }

        async fn scroll_to_element(
            &self,
            text: &str,
            id: Option<&str>,
            desc: Option<&str>,
            direction: &str,
            max_swipes: usize,
        ) -> Result<String, String> {
            for step in 0..=max_swipes {
                let found = self.find_elements(Some(text), id, desc, false, 3).await?;
                if let Some(hit) = found.hits.first() {
                    return Ok(format!(
                        "滚动 {step} 次后找到控件：\n{}",
                        format_device_hits(std::slice::from_ref(hit))
                    ));
                }
                if step < max_swipes {
                    self.swipe(direction, 0.5).await?;
                    tokio::time::sleep(Duration::from_millis(250)).await;
                }
            }
            Err(format!(
                "已滚动 {max_swipes} 次仍未找到「{text}」，可换方向或截图确认。"
            ))
        }

        async fn get_current_app(&self) -> Result<DeviceForegroundApp, String> {
            tokio::task::spawn_blocking(apps::get_foreground_app)
                .await
                .map_err(|e| format!("前台窗口查询中断: {e}"))?
        }

        async fn list_apps(
            &self,
            filter: Option<&str>,
            limit: usize,
        ) -> Result<Vec<DeviceAppEntry>, String> {
            let f = filter.map(str::to_string);
            tokio::task::spawn_blocking(move || apps::list_visible_windows(f.as_deref(), limit))
                .await
                .map_err(|e| format!("窗口列表查询中断: {e}"))?
        }

        async fn get_app_info(&self, app_id: &str) -> Result<String, String> {
            let id = app_id.to_string();
            tokio::task::spawn_blocking(move || apps::get_app_info(&id))
                .await
                .map_err(|e| format!("应用详情查询中断: {e}"))?
        }

        async fn launch_app(&self, app_id: &str) -> Result<String, String> {
            let id = app_id.to_string();
            tokio::task::spawn_blocking(move || apps::launch_or_activate_app(&id))
                .await
                .map_err(|e| format!("启动应用中断: {e}"))?
        }

        async fn open_url(&self, url: &str) -> Result<String, String> {
            let u = url.to_string();
            tokio::task::spawn_blocking(move || apps::open_url(&u))
                .await
                .map_err(|e| format!("打开链接中断: {e}"))?
        }

        async fn clipboard_get(&self) -> Result<Option<String>, String> {
            tokio::task::spawn_blocking(clipboard::get_text)
                .await
                .map_err(|e| format!("读取剪贴板中断: {e}"))?
        }

        async fn clipboard_set(&self, text: &str) -> Result<String, String> {
            let t = text.to_string();
            tokio::task::spawn_blocking(move || clipboard::set_text(&t))
                .await
                .map_err(|e| format!("写入剪贴板中断: {e}"))??;
            Ok("已写入剪贴板".to_string())
        }

        async fn wait_for(
            &self,
            element: Option<&str>,
            app_id: Option<&str>,
            duration_ms: Option<u64>,
            timeout_ms: u64,
        ) -> Result<String, String> {
            if element.is_none() && app_id.is_none() {
                let dur = duration_ms.unwrap_or(500).clamp(100, 30_000);
                tokio::time::sleep(Duration::from_millis(dur)).await;
                return Ok(format!("已等待 {dur}ms"));
            }
            let deadline = Instant::now() + Duration::from_millis(timeout_ms);
            while Instant::now() < deadline {
                if let Some(app) = app_id {
                    if let Ok(fg) = self.get_current_app().await {
                        let needle = app.to_lowercase();
                        if fg.app_id.to_lowercase().contains(&needle)
                            || fg.window_title.to_lowercase().contains(&needle)
                        {
                            return Ok(format!("目标应用已切到前台：{}（{}）", fg.window_title, fg.app_id));
                        }
                    }
                }
                if let Some(el) = element {
                    if let Ok(found) = self.find_elements(Some(el), None, None, false, 1).await {
                        if let Some(hit) = found.hits.first() {
                            return Ok(format!(
                                "目标控件已出现：\n{}",
                                format_device_hits(std::slice::from_ref(hit))
                            ));
                        }
                    }
                }
                tokio::time::sleep(Duration::from_millis(250)).await;
            }
            Err(format!("等待超时（{timeout_ms}ms），目标尚未出现。"))
        }
    }
}

#[cfg(target_os = "windows")]
pub use backend::WindowsDeviceBackend;

#[cfg(all(test, target_os = "windows"))]
mod tests {
    use super::*;
    use mio_tools::DeviceBackend;

    #[test]
    fn dpapi_protect_and_unprotect_roundtrip_on_windows() {
        let secret = b"mio-32-byte-aes-master-key-test!";
        let blob = protect_bytes(secret).expect("DPAPI protect should succeed");
        assert_ne!(blob.as_slice(), secret);
        let plain = unprotect_bytes(&blob).expect("DPAPI unprotect should succeed");
        assert_eq!(plain.as_slice(), secret);
    }

    #[tokio::test]
    async fn read_only_windows_queries_and_screenshot_work_non_disruptively() {
        let shot_dir =
            std::env::temp_dir().join(format!("mio-win-shot-test-{}", uuid::Uuid::new_v4()));
        let backend = WindowsDeviceBackend::new(shot_dir.clone());

        // 1. 纯只读：查询前台应用与可见窗口列表（绝不操作桌面）
        let fg = backend.get_current_app().await.expect("get_current_app");
        assert!(!fg.activity_or_process.is_empty());

        let apps = backend.list_apps(None, 20).await.expect("list_apps");
        // Windows 交互桌面至少会有若干窗口或空列表（无交互服务会话也应优雅返回 Ok）
        assert!(apps.len() <= 20);

        // 2. 纯只读：UIA 前台扫描（无交互会话时允许可读报错，交互会话必须产出合法 XML）
        if let Ok(xml) = backend.dump_ui(false).await {
            assert!(xml.starts_with("<window"));
        }

        // 3. 纯只读：GDI 物理像素截屏到临时目录并校验 JPEG 魔数与最大边 ≤ 1280
        if let Ok(shot) = backend.screenshot().await {
            assert!(shot.screen_width > 0 && shot.screen_height > 0);
            assert!(shot.image_width <= 1280 && shot.image_height <= 1280);
            assert!(shot.file_uri.starts_with("file:///"), "uri={}", shot.file_uri);
            let local_path = shot.file_uri.trim_start_matches("file:///");
            let bytes = std::fs::read(local_path).expect("read screenshot jpg");
            assert!(bytes.len() > 100 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF);
        }

        // 4. 非抢占 PrintWindow(PW_RENDERFULLCONTENT) 单窗后台截屏（校验前台 HWND 合法 JPEG 输出）
        let fg_hwnd = unsafe { windows::Win32::UI::WindowsAndMessaging::GetForegroundWindow().0 as isize };
        if fg_hwnd != 0 {
            if let Ok(win_shot) = background::capture_window_jpeg(fg_hwnd, &shot_dir) {
                assert!(win_shot.image_width > 0 && win_shot.image_height > 0);
                assert!(win_shot.file_uri.starts_with("file:///"), "uri={}", win_shot.file_uri);
                let p = win_shot.file_uri.trim_start_matches("file:///");
                let bytes = std::fs::read(p).expect("read PrintWindow jpg");
                assert!(bytes.len() > 100 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF);
            }
        }

        let _ = std::fs::remove_dir_all(&shot_dir);
    }
}
