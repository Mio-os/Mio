//! 原生 Win32 前台窗口查询、可见窗口枚举、进程信息、应用激活/启动与 URL 打开。

#[cfg(target_os = "windows")]
mod imp {
    use crate::dpi::ensure_dpi_aware;
    use mio_tools::{DeviceAppEntry, DeviceForegroundApp};
    use std::path::Path;
    use windows::core::{PCWSTR, PWSTR};
    use windows::Win32::Foundation::{CloseHandle, HWND, LPARAM};
    use windows::Win32::System::Threading::{
        OpenProcess, QueryFullProcessImageNameW, PROCESS_NAME_WIN32,
        PROCESS_QUERY_LIMITED_INFORMATION,
    };
    use windows::Win32::UI::Shell::ShellExecuteW;
    use windows::Win32::UI::WindowsAndMessaging::{
        EnumWindows, GetForegroundWindow, GetWindowTextLengthW, GetWindowTextW,
        GetWindowThreadProcessId, IsHungAppWindow, IsWindowVisible, SetForegroundWindow,
        ShowWindow, SW_RESTORE, SW_SHOWNORMAL,
    };

    #[derive(Debug, Clone)]
    struct WindowInfo {
        hwnd: isize,
        pid: u32,
        title: String,
        process_name: String,
        exe_path: String,
        responding: bool,
    }

    fn read_window_title(hwnd: HWND) -> String {
        unsafe {
            let len = GetWindowTextLengthW(hwnd);
            if len <= 0 {
                return String::new();
            }
            let mut buf = vec![0u16; (len as usize) + 2];
            let copied = GetWindowTextW(hwnd, &mut buf);
            if copied <= 0 {
                return String::new();
            }
            String::from_utf16_lossy(&buf[..copied as usize])
        }
    }

    fn query_process_image(pid: u32) -> (String, String) {
        if pid == 0 {
            return (String::new(), "-".to_string());
        }
        unsafe {
            let Ok(handle) = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) else {
                return (format!("pid:{pid}"), "-".to_string());
            };
            let mut buf = vec![0u16; 1024];
            let mut len = buf.len() as u32;
            let ok = QueryFullProcessImageNameW(
                handle,
                PROCESS_NAME_WIN32,
                PWSTR(buf.as_mut_ptr()),
                &mut len,
            )
            .is_ok();
            let _ = CloseHandle(handle);
            if !ok || len == 0 {
                return (format!("pid:{pid}"), "-".to_string());
            }
            let full = String::from_utf16_lossy(&buf[..len as usize]);
            let stem = Path::new(&full)
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or(&full)
                .to_string();
            (stem, full)
        }
    }

    fn enum_visible_windows() -> Vec<WindowInfo> {
        ensure_dpi_aware();
        unsafe extern "system" fn enum_proc(hwnd: HWND, lparam: LPARAM) -> windows::core::BOOL {
            let list = &mut *(lparam.0 as *mut Vec<WindowInfo>);
            if !IsWindowVisible(hwnd).as_bool() {
                return true.into();
            }
            let title = read_window_title(hwnd);
            if title.trim().is_empty() {
                return true.into();
            }
            let mut pid: u32 = 0;
            GetWindowThreadProcessId(hwnd, Some(&mut pid));
            if pid == 0 {
                return true.into();
            }
            let (process_name, exe_path) = query_process_image(pid);
            let responding = !IsHungAppWindow(hwnd).as_bool();
            list.push(WindowInfo {
                hwnd: hwnd.0 as isize,
                pid,
                title,
                process_name,
                exe_path,
                responding,
            });
            true.into()
        }

        let mut list: Vec<WindowInfo> = Vec::new();
        unsafe {
            let _ = EnumWindows(Some(enum_proc), LPARAM((&mut list as *mut Vec<WindowInfo>) as isize));
        }
        list
    }

    pub fn get_foreground_app() -> Result<DeviceForegroundApp, String> {
        ensure_dpi_aware();
        unsafe {
            let hwnd = GetForegroundWindow();
            if hwnd.is_invalid() {
                return Ok(DeviceForegroundApp {
                    app_id: String::new(),
                    activity_or_process: "-".to_string(),
                    window_title: String::new(),
                });
            }
            let title = read_window_title(hwnd);
            let mut pid: u32 = 0;
            GetWindowThreadProcessId(hwnd, Some(&mut pid));
            let (app_id, path) = query_process_image(pid);
            Ok(DeviceForegroundApp {
                app_id,
                activity_or_process: path,
                window_title: title,
            })
        }
    }

    pub fn list_visible_windows(
        filter: Option<&str>,
        limit: usize,
    ) -> Result<Vec<DeviceAppEntry>, String> {
        let needle = filter.map(|s| s.trim().to_lowercase());
        let out = enum_visible_windows()
            .into_iter()
            .filter(|w| match &needle {
                Some(n) if !n.is_empty() => {
                    w.title.to_lowercase().contains(n) || w.process_name.to_lowercase().contains(n)
                }
                _ => true,
            })
            .take(limit)
            .map(|w| DeviceAppEntry {
                label: w.title,
                id: w.process_name,
            })
            .collect();
        Ok(out)
    }

    pub fn get_app_info(app_id: &str) -> Result<String, String> {
        let needle = app_id.trim().to_lowercase();
        let windows = enum_visible_windows();
        let found = windows
            .iter()
            .find(|w| w.process_name.to_lowercase() == needle)
            .or_else(|| {
                windows.iter().find(|w| {
                    w.process_name.to_lowercase().contains(&needle)
                        || w.title.to_lowercase().contains(&needle)
                })
            });
        match found {
            Some(w) => Ok(format!(
                "name={}\npid={}\ntitle={}\npath={}\nresponding={}",
                w.process_name, w.pid, w.title, w.exe_path, w.responding
            )),
            None => Ok(format!("未找到运行中的进程或可见窗口：{app_id}")),
        }
    }

    pub fn launch_or_activate_app(app_id: &str) -> Result<String, String> {
        let target = app_id.trim();
        if target.is_empty() {
            return Err("应用标识不能为空".to_string());
        }
        let needle = target.to_lowercase();
        let windows = enum_visible_windows();
        if let Some(existing) = windows
            .iter()
            .find(|w| w.process_name.to_lowercase() == needle)
            .or_else(|| {
                windows
                    .iter()
                    .find(|w| w.title.to_lowercase().contains(&needle))
            })
        {
            let hwnd = HWND(existing.hwnd as *mut _);
            unsafe {
                let _ = ShowWindow(hwnd, SW_RESTORE);
                let _ = SetForegroundWindow(hwnd);
            }
            return Ok(format!(
                "已激活已有窗口：{}（{}）",
                existing.title, existing.process_name
            ));
        }

        shell_execute_open(target)?;
        Ok(format!("已启动应用：{target}"))
    }

    pub fn open_url(url: &str) -> Result<String, String> {
        let validated = super::validate_open_url(url)?;
        shell_execute_open(&validated)?;
        Ok(format!("已用默认应用打开：{validated}"))
    }

    fn shell_execute_open(target: &str) -> Result<(), String> {
        let verb: Vec<u16> = "open\0".encode_utf16().collect();
        let file: Vec<u16> = target.encode_utf16().chain(std::iter::once(0)).collect();
        let res = unsafe {
            ShellExecuteW(
                None,
                PCWSTR(verb.as_ptr()),
                PCWSTR(file.as_ptr()),
                None,
                None,
                SW_SHOWNORMAL,
            )
        };
        if (res.0 as isize) <= 32 {
            return Err(format!(
                "ShellExecuteW 打开「{target}」失败（code={}）",
                res.0 as isize
            ));
        }
        Ok(())
    }
}

/// Windows 后端 `open_url` 入口校验（复用于 `mio_tools::validate_http_url`，失败关闭拒绝非 http(s)/控制字符/引号注入）。
pub fn validate_open_url(url: &str) -> Result<String, String> {
    mio_tools::validate_http_url(url, "url")
}

#[cfg(target_os = "windows")]
pub use imp::{
    get_app_info, get_foreground_app, launch_or_activate_app, list_visible_windows, open_url,
};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validate_open_url_and_windows_open_url_reject_dangerous_schemes_and_injections() {
        let bad_cases = [
            "",
            "   ",
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///C:/Windows/win.ini",
            "file:///etc/passwd",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "content://com.android.contacts/data",
            "http://",
            "https://",
            "http:///v1",
            "http:example.com",
            "https://example.com/a b",
            "https://example.com/\0evil",
            "https://example.com/\x07",
            "https://example.com/\"--gpu-launcher=calc",
            "https://example.com\\evil",
        ];
        for bad in bad_cases {
            assert!(
                validate_open_url(bad).is_err(),
                "validate_open_url must reject {bad:?}"
            );
            #[cfg(target_os = "windows")]
            assert!(
                open_url(bad).is_err(),
                "Windows open_url must reject {bad:?} before ShellExecuteW"
            );
        }

        // 正例：合法边界仅走纯校验函数，不启动真实浏览器窗口
        assert_eq!(
            validate_open_url("https://example.com/path?q=1").unwrap(),
            "https://example.com/path?q=1"
        );
        assert_eq!(
            validate_open_url("  http://127.0.0.1:8080/test  ").unwrap(),
            "http://127.0.0.1:8080/test"
        );
    }
}
