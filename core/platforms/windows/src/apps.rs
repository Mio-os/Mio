//! 原生 Win32 前台窗口查询、可见窗口枚举、进程信息、应用激活/启动与 URL 打开。

use std::path::{Component, Path, PathBuf};

/// 允许启动的应用目标（仅支持安全应用名/`.exe` 名或规范化的本地盘符 `.exe` 绝对路径）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LaunchAppTarget {
    AppName(String),
    LocalExePath(PathBuf),
}

const DANGEROUS_LAUNCH_EXTENSIONS: &[&str] = &[
    "bat", "cmd", "ps1", "psm1", "psd1", "vbs", "vbe", "js", "jse", "hta", "scr", "msi", "msp",
    "lnk", "com", "pif", "cpl", "reg", "wsf", "wsh", "url", "inf", "scf",
];

fn has_dangerous_extension(raw: &str) -> bool {
    let lower = raw.to_ascii_lowercase();
    let trimmed = lower.trim_end_matches(['.', ' ']);
    if let Some((_, ext)) = trimmed.rsplit_once('.') {
        if DANGEROUS_LAUNCH_EXTENSIONS.contains(&ext) {
            return true;
        }
    }
    false
}

/// 严格校验 `device_apps(action="launch")` 目标：
/// - 拒绝 URI Scheme（除 `X:\` 盘符外的冒号）、UNC/设备前缀（`\\`/`//`/`\/`/`/\`）、引号、控制字符与脚本/安装器/快捷方式扩展名；
/// - 仅允许纯安全应用名/`.exe` 文件名（后续通过 App Paths / PATH / Start Menu 解析）或本地盘符 `.exe` 绝对路径。
pub fn validate_launch_app_target(raw: &str) -> Result<LaunchAppTarget, String> {
    if raw.chars().any(char::is_control) {
        return Err("应用标识不允许包含控制字符".to_string());
    }
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("应用标识不能为空".to_string());
    }
    if trimmed.len() > 512 {
        return Err("应用标识长度超过上限".to_string());
    }
    if trimmed.chars().any(|c| {
        matches!(
            c,
            '"' | '\'' | '`' | ';' | '|' | '&' | '<' | '>' | '^' | '%' | '?' | '*'
        )
    }) {
        return Err("应用标识包含不允许的引号或 Shell 元字符".to_string());
    }
    if trimmed.starts_with(r"\\")
        || trimmed.starts_with("//")
        || trimmed.starts_with(r"\/")
        || trimmed.starts_with(r"/\")
        || trimmed.starts_with('\\')
        || trimmed.starts_with('/')
    {
        return Err("应用标识不允许使用 UNC、设备或根相对路径前缀".to_string());
    }
    if has_dangerous_extension(trimmed) {
        return Err("安全策略禁止通过应用启动接口执行脚本、安装包或快捷方式文件".to_string());
    }

    let bytes = trimmed.as_bytes();
    let is_drive_abs = bytes.len() >= 3
        && bytes[0].is_ascii_alphabetic()
        && bytes[1] == b':'
        && (bytes[2] == b'\\' || bytes[2] == b'/');

    if is_drive_abs {
        if trimmed[2..].contains(':') {
            return Err("本地应用路径不允许包含多余冒号或备用数据流".to_string());
        }
        let path = Path::new(trimmed);
        if path
            .components()
            .any(|c| matches!(c, Component::ParentDir))
        {
            return Err("本地应用路径不允许包含 .. 路径穿越".to_string());
        }
        let file_name = path
            .file_name()
            .and_then(|s| s.to_str())
            .ok_or_else(|| "本地应用路径缺少文件名".to_string())?;
        if file_name.ends_with('.') || file_name.ends_with(' ') {
            return Err("本地应用文件名不允许以句点或空格结尾".to_string());
        }
        let ext_ok = path
            .extension()
            .and_then(|e| e.to_str())
            .is_some_and(|e| e.eq_ignore_ascii_case("exe"));
        if !ext_ok {
            return Err("显式本地应用路径仅允许 .exe 可执行文件".to_string());
        }
        return Ok(LaunchAppTarget::LocalExePath(PathBuf::from(trimmed)));
    }

    if trimmed.contains(':') {
        return Err("应用标识不允许包含 URI Scheme 或冒号".to_string());
    }
    if trimmed.contains('\\') || trimmed.contains('/') {
        return Err("应用名称不允许包含路径分隔符或相对路径".to_string());
    }
    if trimmed == "." || trimmed == ".." || trimmed.contains("..") || trimmed.ends_with('.') {
        return Err("应用名称格式非法".to_string());
    }
    if let Some((stem, ext)) = trimmed.rsplit_once('.') {
        if !ext.eq_ignore_ascii_case("exe") {
            return Err(format!("应用名称仅允许纯应用名或 .exe 扩展名，拒绝 .{ext}"));
        }
        if stem.trim().is_empty() || stem.ends_with('.') || stem.ends_with(' ') {
            return Err("应用 .exe 文件名主干非法".to_string());
        }
    }

    Ok(LaunchAppTarget::AppName(trimmed.to_string()))
}

#[cfg(target_os = "windows")]
mod imp {
    use super::LaunchAppTarget;
    use crate::dpi::ensure_dpi_aware;
    use mio_tools::{DeviceAppEntry, DeviceForegroundApp};
    use std::ffi::c_void;
    use std::path::{Component, Path, PathBuf, Prefix};
    use windows::core::{Interface, PCWSTR, PWSTR};
    use windows::Win32::Foundation::{CloseHandle, HWND, LPARAM, MAX_PATH};
    use windows::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CoUninitialize, IPersistFile, CLSCTX_INPROC_SERVER,
        COINIT_APARTMENTTHREADED, STGM,
    };
    use windows::Win32::System::Registry::{
        RegGetValueW, HKEY, HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE, RRF_RT_REG_EXPAND_SZ,
        RRF_RT_REG_SZ,
    };
    use windows::Win32::System::Threading::{
        CreateProcessW, OpenProcess, QueryFullProcessImageNameW, PROCESS_CREATION_FLAGS,
        PROCESS_INFORMATION, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, STARTUPINFOW,
    };
    use windows::Win32::UI::Shell::{IShellLinkW, ShellExecuteW, ShellLink};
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

    fn to_wide_null(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    /// 规范化并复核候选 `.exe` 路径：先拒绝 UNC/设备前缀再调用 `canonicalize`（杜绝外发 SMB 探测），
    /// 随后复核必须为普通本地盘符 `.exe` 文件且绝非符号链接跳转后的 UNC 路径。
    pub(crate) fn canonicalize_local_exe(path: &Path) -> Result<PathBuf, String> {
        let raw_in = path.to_string_lossy();
        if raw_in.starts_with(r"\\")
            || raw_in.starts_with("//")
            || raw_in.starts_with(r"\/")
            || raw_in.starts_with(r"/\")
        {
            return Err("安全策略禁止访问 UNC 或设备路径可执行文件".to_string());
        }
        if let Some(Component::Prefix(prefix)) = path.components().next() {
            if matches!(
                prefix.kind(),
                Prefix::UNC(_, _) | Prefix::VerbatimUNC(_, _) | Prefix::DeviceNS(_)
            ) {
                return Err("安全策略禁止解析 UNC 或设备命名空间可执行文件".to_string());
            }
        }
        let canon = std::fs::canonicalize(path)
            .map_err(|e| format!("无法解析本地可执行文件（{}）：{e}", path.display()))?;
        if !canon.is_file() {
            return Err(format!("目标不是有效文件：{}", canon.display()));
        }
        let raw_s = canon.to_string_lossy();
        if raw_s.starts_with(r"\\?\UNC\") || raw_s.starts_with(r"\\UNC\") {
            return Err("安全策略禁止通过符号链接跳转到 UNC 网络可执行文件".to_string());
        }
        let clean = raw_s.strip_prefix(r"\\?\").unwrap_or(&raw_s);
        let bytes = clean.as_bytes();
        let is_drive = bytes.len() >= 3
            && bytes[0].is_ascii_alphabetic()
            && bytes[1] == b':'
            && bytes[2] == b'\\';
        if !is_drive {
            return Err(format!("仅允许启动本地盘符可执行文件：{clean}"));
        }
        let clean_path = PathBuf::from(clean);
        let ext_ok = clean_path
            .extension()
            .and_then(|e| e.to_str())
            .is_some_and(|e| e.eq_ignore_ascii_case("exe"));
        if !ext_ok {
            return Err(format!("解析后的目标不是 .exe 可执行文件：{clean}"));
        }
        Ok(clean_path)
    }

    fn lookup_app_paths_registry(exe_name: &str) -> Option<PathBuf> {
        let subkey = format!(
            r"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\{exe_name}"
        );
        let subkey_w = to_wide_null(&subkey);
        for root in [HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE] {
            if let Some(val) = query_reg_default_string(root, &subkey_w) {
                let candidate = val.trim().trim_matches('"');
                if !candidate.is_empty() {
                    if let Ok(resolved) = canonicalize_local_exe(Path::new(candidate)) {
                        return Some(resolved);
                    }
                }
            }
        }
        None
    }

    fn query_reg_default_string(root: HKEY, subkey_w: &[u16]) -> Option<String> {
        unsafe {
            let mut size_bytes: u32 = 0;
            let flags = RRF_RT_REG_SZ | RRF_RT_REG_EXPAND_SZ;
            let status = RegGetValueW(
                root,
                PCWSTR(subkey_w.as_ptr()),
                PCWSTR::null(),
                flags,
                None,
                None,
                Some(&mut size_bytes),
            );
            if status.is_err() || !(2..=65_536).contains(&size_bytes) {
                return None;
            }
            let mut buf = vec![0u16; (size_bytes as usize).div_ceil(2) + 1];
            let mut actual_bytes = (buf.len() * 2) as u32;
            let status2 = RegGetValueW(
                root,
                PCWSTR(subkey_w.as_ptr()),
                PCWSTR::null(),
                flags,
                None,
                Some(buf.as_mut_ptr().cast::<c_void>()),
                Some(&mut actual_bytes),
            );
            if status2.is_err() {
                return None;
            }
            let len = buf.iter().position(|&c| c == 0).unwrap_or(buf.len());
            Some(String::from_utf16_lossy(&buf[..len]))
        }
    }

    fn lookup_in_path_env(exe_name: &str) -> Option<PathBuf> {
        if let Ok(path_var) = std::env::var("PATH") {
            for dir in std::env::split_paths(&path_var) {
                if let Ok(resolved) = canonicalize_local_exe(&dir.join(exe_name)) {
                    return Some(resolved);
                }
            }
        }
        if let Ok(sys_root) = std::env::var("SystemRoot") {
            let root = PathBuf::from(sys_root);
            for dir in [root.join("System32"), root] {
                if let Ok(resolved) = canonicalize_local_exe(&dir.join(exe_name)) {
                    return Some(resolved);
                }
            }
        }
        None
    }

    fn resolve_lnk_target_exe(lnk_path: &Path) -> Option<PathBuf> {
        unsafe {
            let init_hr = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
            let need_uninit = init_hr.is_ok();
            let result = (|| -> Option<PathBuf> {
                let link: IShellLinkW =
                    CoCreateInstance(&ShellLink, None, CLSCTX_INPROC_SERVER).ok()?;
                let persist: IPersistFile = link.cast().ok()?;
                let lnk_w = to_wide_null(&lnk_path.to_string_lossy());
                persist.Load(PCWSTR(lnk_w.as_ptr()), STGM(0)).ok()?;
                let mut target_buf = vec![0u16; MAX_PATH as usize * 2];
                link.GetPath(&mut target_buf, std::ptr::null_mut(), 0).ok()?;
                let len = target_buf
                    .iter()
                    .position(|&c| c == 0)
                    .unwrap_or(target_buf.len());
                let target_str = String::from_utf16_lossy(&target_buf[..len]);
                let trimmed = target_str.trim();
                if trimmed.is_empty() {
                    return None;
                }
                canonicalize_local_exe(Path::new(trimmed)).ok()
            })();
            if need_uninit {
                CoUninitialize();
            }
            result
        }
    }

    fn lookup_in_start_menu(stem_lower: &str) -> Option<PathBuf> {
        let mut roots = Vec::new();
        if let Ok(appdata) = std::env::var("APPDATA") {
            roots.push(PathBuf::from(appdata).join(r"Microsoft\Windows\Start Menu\Programs"));
        }
        if let Ok(progdata) = std::env::var("ProgramData") {
            roots.push(PathBuf::from(progdata).join(r"Microsoft\Windows\Start Menu\Programs"));
        }
        let mut stack: Vec<(PathBuf, usize)> = roots.into_iter().map(|r| (r, 0)).collect();
        let mut visited = 0usize;
        while let Some((dir, depth)) = stack.pop() {
            if depth > 4 || visited >= 500 {
                continue;
            }
            let Ok(entries) = std::fs::read_dir(&dir) else {
                continue;
            };
            for entry in entries.flatten() {
                visited += 1;
                if visited > 500 {
                    break;
                }
                let path = entry.path();
                let Ok(ft) = entry.file_type() else {
                    continue;
                };
                if ft.is_symlink() {
                    continue;
                }
                if ft.is_dir() {
                    stack.push((path, depth + 1));
                } else if ft.is_file()
                    && path
                        .extension()
                        .and_then(|e| e.to_str())
                        .is_some_and(|e| e.eq_ignore_ascii_case("lnk"))
                {
                    let matches_stem = path
                        .file_stem()
                        .and_then(|s| s.to_str())
                        .is_some_and(|s| s.eq_ignore_ascii_case(stem_lower));
                    if matches_stem {
                        if let Some(exe) = resolve_lnk_target_exe(&path) {
                            return Some(exe);
                        }
                    }
                }
            }
        }
        None
    }

    pub(crate) fn resolve_launch_app_exe(target: &LaunchAppTarget) -> Result<PathBuf, String> {
        match target {
            LaunchAppTarget::LocalExePath(p) => canonicalize_local_exe(p),
            LaunchAppTarget::AppName(name) => {
                let lower = name.to_ascii_lowercase();
                let (exe_name, stem) = if let Some(s) = lower.strip_suffix(".exe") {
                    (name.clone(), s.to_string())
                } else {
                    (format!("{name}.exe"), lower)
                };
                if let Some(found) = lookup_app_paths_registry(&exe_name) {
                    return Ok(found);
                }
                if let Some(found) = lookup_in_path_env(&exe_name) {
                    return Ok(found);
                }
                if let Some(found) = lookup_in_start_menu(&stem) {
                    return Ok(found);
                }
                Err(format!(
                    "未在 App Paths、PATH 或开始菜单中找到安全的本地 .exe 应用：{name}"
                ))
            }
        }
    }

    fn launch_exe_via_create_process(exe_path: &Path) -> Result<(), String> {
        let exe_w = to_wide_null(&exe_path.to_string_lossy());
        let cwd_w = exe_path
            .parent()
            .map(|p| to_wide_null(&p.to_string_lossy()));
        let si = STARTUPINFOW {
            cb: std::mem::size_of::<STARTUPINFOW>() as u32,
            ..Default::default()
        };
        let mut pi = PROCESS_INFORMATION::default();
        unsafe {
            CreateProcessW(
                PCWSTR(exe_w.as_ptr()),
                None,
                None,
                None,
                false,
                PROCESS_CREATION_FLAGS(0),
                None,
                cwd_w
                    .as_ref()
                    .map_or(PCWSTR::null(), |w| PCWSTR(w.as_ptr())),
                &si,
                &mut pi,
            )
            .map_err(|e| format!("CreateProcessW 启动「{}」失败：{e}", exe_path.display()))?;
            if !pi.hThread.is_invalid() && !pi.hThread.0.is_null() {
                let _ = CloseHandle(pi.hThread);
            }
            if !pi.hProcess.is_invalid() && !pi.hProcess.0.is_null() {
                let _ = CloseHandle(pi.hProcess);
            }
        }
        Ok(())
    }

    pub fn launch_or_activate_app(app_id: &str) -> Result<String, String> {
        let validated = super::validate_launch_app_target(app_id)?;
        let needle = match &validated {
            LaunchAppTarget::AppName(name) => name
                .to_lowercase()
                .strip_suffix(".exe")
                .unwrap_or(&name.to_lowercase())
                .to_string(),
            LaunchAppTarget::LocalExePath(path) => path
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("")
                .to_lowercase(),
        };
        let windows = enum_visible_windows();
        if !needle.is_empty() {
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
        }

        let exe = resolve_launch_app_exe(&validated)?;
        launch_exe_via_create_process(&exe)?;
        Ok(format!("已启动应用：{}", exe.display()))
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

    #[test]
    fn validate_launch_app_target_rejects_unc_uri_scripts_and_accepts_safe_apps() {
        let bad_cases = [
            "",
            "   ",
            r"\\attacker\share\x.exe",
            "//attacker/share/x.exe",
            r"\/attacker\share\x.exe",
            r"/\attacker\share\x.exe",
            r"\\?\C:\Windows\System32\notepad.exe",
            r"\\.\pipe\evil",
            "ms-msdt:/id PCWDiagnostic /skip force",
            "file:///C:/Windows/System32/calc.exe",
            "https://evil.example/payload.exe",
            "javascript:alert(1)",
            "shell:AppsFolder\\evil",
            r"C:\Windows\System32\notepad.exe:ads",
            "evil.bat",
            "evil.cmd",
            "evil.ps1",
            "evil.vbs",
            "evil.vbe",
            "evil.js",
            "evil.jse",
            "evil.hta",
            "evil.scr",
            "evil.msi",
            "evil.lnk",
            r"C:\Temp\evil.ps1",
            r"C:\Temp\evil.bat",
            r"C:\Temp\evil.lnk",
            r"C:\Temp\evil.dll",
            "notepad.exe\" --evil",
            "notepad'calc",
            "notepad\0.exe",
            "notepad\ncalc",
            r"..\Windows\System32\notepad.exe",
            r"C:\Windows\..\System32\notepad.exe",
            "notepad.exe.",
            "C:notepad.exe",
        ];
        for bad in bad_cases {
            assert!(
                validate_launch_app_target(bad).is_err(),
                "validate_launch_app_target must reject {bad:?}"
            );
            #[cfg(target_os = "windows")]
            assert!(
                launch_or_activate_app(bad).is_err(),
                "launch_or_activate_app must reject {bad:?} before launching"
            );
        }

        // 正例：安全应用名、.exe 与规范本地 .exe 路径
        assert_eq!(
            validate_launch_app_target("notepad.exe").unwrap(),
            LaunchAppTarget::AppName("notepad.exe".to_string())
        );
        assert_eq!(
            validate_launch_app_target("notepad").unwrap(),
            LaunchAppTarget::AppName("notepad".to_string())
        );
        assert_eq!(
            validate_launch_app_target(r"C:\Windows\System32\notepad.exe").unwrap(),
            LaunchAppTarget::LocalExePath(PathBuf::from(r"C:\Windows\System32\notepad.exe"))
        );

        #[cfg(target_os = "windows")]
        {
            for bad_unc in [
                r"\\127.0.0.1\c$\Windows\System32\notepad.exe",
                "//127.0.0.1/c$/Windows/System32/notepad.exe",
                r"\/127.0.0.1\c$\Windows\System32\notepad.exe",
                r"/\127.0.0.1\c$\Windows\System32\notepad.exe",
                r"\\?\UNC\server\share\x.exe",
                r"\\.\pipe\evil.exe",
            ] {
                assert!(
                    imp::canonicalize_local_exe(Path::new(bad_unc)).is_err(),
                    "canonicalize_local_exe must reject UNC/device path before canonicalize: {bad_unc:?}"
                );
            }

            let target = validate_launch_app_target("notepad.exe").unwrap();
            let resolved = imp::resolve_launch_app_exe(&target)
                .expect("notepad.exe must resolve to a canonical local exe on Windows");
            assert!(resolved.is_file());
            assert!(
                resolved
                    .extension()
                    .and_then(|e| e.to_str())
                    .is_some_and(|e| e.eq_ignore_ascii_case("exe")),
                "resolved={}",
                resolved.display()
            );
        }
    }
}
