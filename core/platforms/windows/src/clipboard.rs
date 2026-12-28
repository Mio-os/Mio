//! 原生 Win32 Unicode 剪贴板读写（带短暂占用锁重试与 RAII 自动关闭）。

#[cfg(target_os = "windows")]
mod imp {
    use std::time::Duration;
    use windows::Win32::Foundation::{GlobalFree, HANDLE, HGLOBAL};
    use windows::Win32::System::DataExchange::{
        CloseClipboard, EmptyClipboard, GetClipboardData, IsClipboardFormatAvailable,
        OpenClipboard, SetClipboardData,
    };
    use windows::Win32::System::Memory::{
        GlobalAlloc, GlobalLock, GlobalSize, GlobalUnlock, GMEM_MOVEABLE,
    };

    const CF_UNICODETEXT: u32 = 13;
    const MAX_CLIPBOARD_UTF16_UNITS: usize = 4 * 1024 * 1024; // 8 MiB UTF-16 上限防外部巨型剪贴板 OOM

    struct ClipboardGuard;

    impl ClipboardGuard {
        fn open() -> Result<Self, String> {
            for attempt in 0..6 {
                // SAFETY: 传入 None 表示关联当前任务；打开成功后由 Drop 保证配对 CloseClipboard。
                if unsafe { OpenClipboard(None) }.is_ok() {
                    return Ok(Self);
                }
                if attempt < 5 {
                    std::thread::sleep(Duration::from_millis(15));
                }
            }
            Err("无法打开 Windows 剪贴板（可能正被其他进程占用）".to_string())
        }
    }

    impl Drop for ClipboardGuard {
        fn drop(&mut self) {
            unsafe {
                let _ = CloseClipboard();
            }
        }
    }

    pub fn get_text() -> Result<Option<String>, String> {
        let _guard = ClipboardGuard::open()?;
        unsafe {
            if IsClipboardFormatAvailable(CF_UNICODETEXT).is_err() {
                return Ok(None);
            }
            let handle = GetClipboardData(CF_UNICODETEXT)
                .map_err(|e| format!("读取剪贴板失败: {e}"))?;
            let hglobal = HGLOBAL(handle.0);
            let byte_size = GlobalSize(hglobal);
            let max_u16 = (byte_size / std::mem::size_of::<u16>()).min(MAX_CLIPBOARD_UTF16_UNITS);
            let ptr = GlobalLock(hglobal) as *const u16;
            if ptr.is_null() {
                return Ok(None);
            }
            let slice = if max_u16 == 0 {
                &[]
            } else {
                let raw = std::slice::from_raw_parts(ptr, max_u16);
                let len = raw.iter().position(|&ch| ch == 0).unwrap_or(raw.len());
                &raw[..len]
            };
            let text = String::from_utf16_lossy(slice);
            let _ = GlobalUnlock(hglobal);
            Ok(Some(text))
        }
    }

    pub fn set_text(text: &str) -> Result<(), String> {
        let _guard = ClipboardGuard::open()?;
        let wide: Vec<u16> = text.encode_utf16().chain(std::iter::once(0)).collect();
        let bytes = wide.len() * std::mem::size_of::<u16>();
        unsafe {
            EmptyClipboard().map_err(|e| format!("清空剪贴板失败: {e}"))?;
            let hglobal = GlobalAlloc(GMEM_MOVEABLE, bytes)
                .map_err(|e| format!("分配剪贴板内存失败: {e}"))?;
            let ptr = GlobalLock(hglobal) as *mut u16;
            if ptr.is_null() {
                let _ = GlobalFree(Some(hglobal));
                return Err("锁定剪贴板内存失败".to_string());
            }
            std::ptr::copy_nonoverlapping(wide.as_ptr(), ptr, wide.len());
            let _ = GlobalUnlock(hglobal);
            if let Err(e) = SetClipboardData(CF_UNICODETEXT, Some(HANDLE(hglobal.0))) {
                let _ = GlobalFree(Some(hglobal));
                return Err(format!("写入剪贴板失败: {e}"));
            }
            // SetClipboardData 成功后内存所有权移交操作系统，绝不可 GlobalFree。
            Ok(())
        }
    }

    pub fn clear() -> Result<(), String> {
        let _guard = ClipboardGuard::open()?;
        unsafe {
            EmptyClipboard().map_err(|e| format!("清空剪贴板失败: {e}"))?;
        }
        Ok(())
    }
}

#[cfg(target_os = "windows")]
pub use imp::{clear, get_text, set_text};
