//! Windows / macOS / Linux 桌面与服务端平台私有插头包。
//!
//! 职责边界：
//! - 向公共真核 `mio-kernel` 注入本平台专属适配器（Node `--permission` JS 沙箱、本机 Chrome/Edge CDP 浏览器等）；
//! - 公共核绝不反向依赖本 Crate，确保 Android / iOS 等其它宿主可无痛替换为各自的平台插头。

pub mod cdp_browser;

pub use cdp_browser::{detect_chrome_binary, CdpBrowserBackend};

use async_trait::async_trait;
use mio_plugin::NodeJsSandbox;
use mio_tools::{BrowserBackend, JsSandboxBackend, PlatformAdapters};
use serde_json::{Map, Value};
use std::path::Path;
use std::sync::Arc;

/// 桌面端 Node `--permission` JS 沙箱插座实现。
#[derive(Default)]
pub struct DesktopNodeJsSandbox {
    inner: NodeJsSandbox,
}

#[async_trait]
impl JsSandboxBackend for DesktopNodeJsSandbox {
    fn engine_name(&self) -> &str {
        "node-permission"
    }

    async fn invoke_handler(
        &self,
        plugin_dir: &Path,
        entry_rel: &str,
        handler: &str,
        args: &Map<String, Value>,
        config: &Value,
    ) -> Result<String, String> {
        self.inner
            .invoke_handler(plugin_dir, entry_rel, handler, args, config)
            .await
    }
}

/// 组装桌面/Linux 平台默认插头包（在 `mio-server` 与 `mio-ffi` 启动时注入 `AgentKernel`）。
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
        js_sandbox: Some(Arc::new(DesktopNodeJsSandbox::default())),
        extra_tools: Vec::new(),
        extra_capabilities: Vec::new(),
    }
}

/// 组装挂载指定 CDP 调试地址的桌面插头（适合外部托管 Chrome 或自动化测试）。
pub fn desktop_adapters_with_cdp_url(debug_base_url: impl Into<String>) -> PlatformAdapters {
    PlatformAdapters {
        platform_name: format!("desktop-{}", std::env::consts::OS),
        browser: Some(Arc::new(CdpBrowserBackend::with_debug_url(debug_base_url))),
        js_sandbox: Some(Arc::new(DesktopNodeJsSandbox::default())),
        extra_tools: Vec::new(),
        extra_capabilities: Vec::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn desktop_adapters_provides_node_js_sandbox() {
        let adapters = desktop_adapters();
        assert!(adapters.platform_name.starts_with("desktop-"));
        assert_eq!(
            adapters.js_sandbox.as_ref().unwrap().engine_name(),
            "node-permission"
        );
    }
}
