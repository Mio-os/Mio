//! Windows / macOS / Linux 桌面与服务端平台私有插头包。
//!
//! 职责边界：
//! - 向公共真核 `mio-kernel` 注入本平台专属适配器（本机 Chrome/Edge CDP 浏览器、OS 级执行沙箱、Windows UIA/DPAPI 等）；
//! - 公共核绝不反向依赖本 Crate，确保 Android / iOS 等其它宿主可无痛替换为各自的平台插头。

pub mod cdp_browser;
pub mod cdp_cursor;
pub mod cdp_guard;
pub mod cdp_ops;
pub mod cdp_process;
pub mod host_os_fs;
pub mod unix_sandbox;

pub use cdp_browser::CdpBrowserBackend;
pub use cdp_process::detect_chrome_binary;
pub use host_os_fs::DesktopHostOsFsEnv;
pub use unix_sandbox::{
    build_bwrap_args, build_seatbelt_profile, LinuxBwrapSandboxExecutor,
    MacOsSeatbeltSandboxExecutor,
};

use mio_tools::{BrowserBackend, DeviceBackend, PlatformAdapters, SandboxExecutor};
use std::path::Path;
use std::sync::Arc;

fn default_device_backend(data_dir: Option<&Path>) -> Option<Arc<dyn DeviceBackend>> {
    #[cfg(target_os = "windows")]
    {
        let backend = match data_dir {
            Some(dir) => {
                mio_platform_windows::WindowsDeviceBackend::new(dir.join("device_screenshots"))
            }
            None => mio_platform_windows::WindowsDeviceBackend::with_default_shot_dir(),
        };
        Some(Arc::new(backend))
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = data_dir;
        None
    }
}

/// 返回本平台 OS 级执行沙箱插头（Windows = AppContainer 优先 + 孤儿 Profile 回收；Linux = `bwrap`；macOS = Seatbelt）。
pub fn default_sandbox_executor_with_data_dir(data_dir: Option<&Path>) -> Option<Arc<dyn SandboxExecutor>> {
    #[cfg(target_os = "windows")]
    {
        let exec = match data_dir {
            Some(dir) => mio_platform_windows::WindowsSandboxExecutor::with_data_dir(dir.to_path_buf()),
            None => mio_platform_windows::WindowsSandboxExecutor::new(),
        };
        Some(Arc::new(exec))
    }
    #[cfg(target_os = "macos")]
    {
        let _ = data_dir;
        Some(Arc::new(MacOsSeatbeltSandboxExecutor::detect()))
    }
    #[cfg(all(not(target_os = "windows"), not(target_os = "macos")))]
    {
        let _ = data_dir;
        Some(Arc::new(LinuxBwrapSandboxExecutor::detect()))
    }
}

pub fn default_sandbox_executor() -> Option<Arc<dyn SandboxExecutor>> {
    default_sandbox_executor_with_data_dir(None)
}

/// 返回本平台主密钥保护器：Windows 自动使用原生 DPAPI（`CryptProtectData`），其他平台返回 `None`（回退 0600 文件）。
pub fn default_key_protector() -> Option<Arc<dyn mio_db::KeyProtector>> {
    #[cfg(target_os = "windows")]
    {
        struct WindowsDpapiProtector;
        impl mio_db::KeyProtector for WindowsDpapiProtector {
            fn protect(&self, plain: &[u8]) -> Result<Vec<u8>, String> {
                mio_platform_windows::protect_bytes(plain)
            }
            fn unprotect(&self, protected: &[u8]) -> Result<Vec<u8>, String> {
                mio_platform_windows::unprotect_bytes(protected)
            }
        }
        Some(Arc::new(WindowsDpapiProtector))
    }
    #[cfg(not(target_os = "windows"))]
    {
        None
    }
}

/// 组装桌面/Linux 平台默认插头包，并将 CDP 浏览器持久配置目录落盘在 `<data_dir>/browser_profile`。
pub fn desktop_adapters_with_data_dir(data_dir: &Path) -> PlatformAdapters {
    let cdp = Arc::new(CdpBrowserBackend::auto_detect_with_profile_dir(
        data_dir.join("browser_profile"),
    ));
    let browser: Option<Arc<dyn BrowserBackend>> = if cdp.is_available() {
        Some(cdp)
    } else {
        None
    };
    PlatformAdapters {
        platform_name: format!("desktop-{}", std::env::consts::OS),
        browser,
        device: default_device_backend(Some(data_dir)),
        sandbox_executor: default_sandbox_executor_with_data_dir(Some(data_dir)),
        linux_container: None,
        host_fs: None,
        host_os_fs: Some(Arc::new(DesktopHostOsFsEnv)),
        ..PlatformAdapters::default()
    }
}

/// 组装桌面/Linux 平台默认插头包（无显式 `data_dir` 时的兼容入口）。
pub fn desktop_adapters() -> PlatformAdapters {
    let cdp = Arc::new(CdpBrowserBackend::auto_detect());
    let browser: Option<Arc<dyn BrowserBackend>> = if cdp.is_available() {
        Some(cdp)
    } else {
        None
    };
    PlatformAdapters {
        platform_name: format!("desktop-{}", std::env::consts::OS),
        browser,
        device: default_device_backend(None),
        sandbox_executor: default_sandbox_executor(),
        linux_container: None,
        host_fs: None,
        host_os_fs: Some(Arc::new(DesktopHostOsFsEnv)),
        ..PlatformAdapters::default()
    }
}

/// 组装挂载指定 CDP 调试地址的桌面插头（适合外部托管 Chrome 或自动化测试）。
pub fn desktop_adapters_with_cdp_url(debug_base_url: impl Into<String>) -> PlatformAdapters {
    PlatformAdapters {
        platform_name: format!("desktop-{}", std::env::consts::OS),
        browser: Some(Arc::new(CdpBrowserBackend::with_debug_url(debug_base_url))),
        device: default_device_backend(None),
        sandbox_executor: default_sandbox_executor(),
        linux_container: None,
        host_fs: None,
        host_os_fs: Some(Arc::new(DesktopHostOsFsEnv)),
        ..PlatformAdapters::default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn desktop_adapters_provides_platform_name_and_os_sandbox() {
        let adapters = desktop_adapters();
        assert!(adapters.platform_name.starts_with("desktop-"));
        assert!(adapters.sandbox_executor.is_some());
        assert!(adapters.host_os_fs.is_some());
    }
}
