//! Per-Monitor DPI Awareness V2 初始化与屏幕物理坐标系查询。

#[cfg(target_os = "windows")]
mod imp {
    use std::sync::Once;
    use windows::Win32::UI::HiDpi::{
        SetProcessDpiAwarenessContext, DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2,
    };
    use windows::Win32::UI::WindowsAndMessaging::{
        GetSystemMetrics, SetProcessDPIAware, SM_CXSCREEN, SM_CXVIRTUALSCREEN, SM_CYSCREEN,
        SM_CYVIRTUALSCREEN, SM_XVIRTUALSCREEN, SM_YVIRTUALSCREEN,
    };

    static DPI_INIT: Once = Once::new();

    /// 进程级幂等开启 Per-Monitor DPI V2，确保截屏、UIA 控件矩形与点击坐标完全处于同一物理像素系。
    pub fn ensure_dpi_aware() {
        DPI_INIT.call_once(|| unsafe {
            if SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2).is_err() {
                let _ = SetProcessDPIAware();
            }
        });
    }

    /// 主显示器物理宽高（截屏使用）。
    pub fn primary_screen_size() -> Result<(i32, i32), String> {
        ensure_dpi_aware();
        unsafe {
            let w = GetSystemMetrics(SM_CXSCREEN);
            let h = GetSystemMetrics(SM_CYSCREEN);
            if w <= 0 || h <= 0 {
                return Err("无法获取 Windows 主屏物理分辨率（可能处于无交互会话）".to_string());
            }
            Ok((w, h))
        }
    }

    /// 虚拟桌面总边界 `(left, top, right, bottom)`（多屏点击坐标边界校验用）。
    pub fn virtual_screen_bounds() -> (i32, i32, i32, i32) {
        ensure_dpi_aware();
        unsafe {
            let left = GetSystemMetrics(SM_XVIRTUALSCREEN);
            let top = GetSystemMetrics(SM_YVIRTUALSCREEN);
            let w = GetSystemMetrics(SM_CXVIRTUALSCREEN).max(GetSystemMetrics(SM_CXSCREEN));
            let h = GetSystemMetrics(SM_CYVIRTUALSCREEN).max(GetSystemMetrics(SM_CYSCREEN));
            (left, top, left + w, top + h)
        }
    }
}

#[cfg(target_os = "windows")]
pub use imp::{ensure_dpi_aware, primary_screen_size, virtual_screen_bounds};
