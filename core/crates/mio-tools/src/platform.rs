//! 平台私有适配插座（核心铁律：公共核只定插座，具体实现由各平台启动时注入）。
//!
//! - Windows / macOS / Linux：`mio-platform-desktop` 注入 Chrome/Edge CDP 浏览器与 OS 级沙箱（Low-IL / bwrap / Seatbelt）；
//! - Android：`mio-platform-android` 通过 `mio-ffi` 反向回调 Keystore / WebView / 无障碍 / PRoot / 宿主媒体与目录能力（插件 JS 统一由核心内嵌 QuickJS 执行，无需宿主机 JS 沙箱）；
//! - 无头小鸡服务器：按探测结果决定是否宣告 `browser` 能力，绝不在公共核写 `if windows / if android`。

use crate::device::DeviceBackend;
use crate::registry::Tool;
use crate::sandbox::SandboxExecutor;
use async_trait::async_trait;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use std::path::{Path, PathBuf};
use std::sync::Arc;

/// 浏览器标签页摘要（桌面 CDP 与安卓 WebView 共用同一返回结构）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BrowserTabInfo {
    #[serde(alias = "tab_id")]
    pub tab_id: String,
    pub title: String,
    pub url: String,
    pub active: bool,
}

/// 浏览器实例运行态摘要（`status` 查询不得触发冷启动）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BrowserSessionStatus {
    pub running: bool,
    pub visible: bool,
    pub desktop_mode: bool,
    pub backend: String,
    pub available: bool,
    pub tabs: Vec<BrowserTabInfo>,
}

/// 浏览器截图捕获结果：支持平台后端直接复用其私有缓存落盘路径（如 Android `cacheDir/browser-shots`），
/// 避免公共核在工作区产生垃圾文件或往无权访问的 `/data/local/tmp` 二次落盘。
#[derive(Debug, Clone)]
pub struct BrowserScreenshotCapture {
    pub bytes: Vec<u8>,
    pub ext: &'static str,
    pub cached_path: Option<PathBuf>,
}

/// 统一无头/嵌入式浏览器后端插座（供 `browser_*` 12 件公共工具壳转发）。
#[async_trait]
pub trait BrowserBackend: Send + Sync {
    /// 检测当前宿主机是否可用（如桌面端是否找到 Chrome/Edge）。
    fn is_available(&self) -> bool;

    /// 返回当前实现名称（如 `cdp-desktop` / `android-webview`）。
    fn backend_name(&self) -> &str;

    /// 查询当前浏览器实例运行态（严禁在未启动时拉起进程）。
    async fn session_status(&self) -> Result<BrowserSessionStatus, String> {
        let tabs = self.list_tabs().await?;
        Ok(BrowserSessionStatus {
            running: !tabs.is_empty(),
            visible: false,
            desktop_mode: true,
            backend: self.backend_name().to_string(),
            available: self.is_available(),
            tabs,
        })
    }

    /// 启动或复用浏览器实例：`desktop` 控制桌面/移动版 UA 视口，`reveal` 控制是否弹出可见窗口。
    async fn start_session(
        &self,
        url: Option<&str>,
        _desktop: Option<bool>,
        _reveal: bool,
    ) -> Result<BrowserTabInfo, String> {
        self.open(url.unwrap_or("about:blank")).await
    }

    /// 关闭整个浏览器实例并释放进程资源（保留持久化用户配置与 Cookie）。
    async fn close_session(&self) -> Result<String, String> {
        let tabs = self.list_tabs().await?;
        let mut closed = 0usize;
        let mut failed = Vec::new();
        for t in &tabs {
            match self.close(Some(&t.tab_id)).await {
                Ok(_) => closed += 1,
                Err(e) => failed.push(format!("{}: {e}", t.tab_id)),
            }
        }
        if !failed.is_empty() {
            return Err(format!(
                "关闭浏览器标签页时部分失败（成功 {closed}/{}）：{}",
                tabs.len(),
                failed.join("；")
            ));
        }
        Ok(format!("已关闭全部浏览器标签页（共 {closed} 个）。"))
    }

    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String>;
    async fn open_with_options(
        &self,
        url: &str,
        _desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        self.open(url).await
    }
    /// 新建标签页：`url` 为 `None` 时新建空白标签页（`about:blank`），`Some(u)` 时在新标签页打开目标网址。
    async fn new_tab(
        &self,
        url: Option<&str>,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        self.open_with_options(url.unwrap_or("about:blank"), desktop)
            .await
    }
    async fn navigate(&self, tab_id: Option<&str>, url: &str) -> Result<BrowserTabInfo, String>;
    async fn navigate_with_options(
        &self,
        tab_id: Option<&str>,
        url: &str,
        _desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        self.navigate(tab_id, url).await
    }
    async fn snapshot(&self, tab_id: Option<&str>) -> Result<String, String>;
    async fn click(&self, tab_id: Option<&str>, selector: &str) -> Result<String, String>;
    async fn type_text(
        &self,
        tab_id: Option<&str>,
        selector: &str,
        text: &str,
    ) -> Result<String, String>;
    async fn scroll(&self, tab_id: Option<&str>, delta_y: i32) -> Result<String, String>;
    async fn eval_js(&self, tab_id: Option<&str>, script: &str) -> Result<String, String>;
    /// 带单次超时提示的页面 JS 执行（默认委托 `eval_js`，各平台后端可覆写以透传底层超时控制）。
    async fn eval_js_with_timeout(
        &self,
        tab_id: Option<&str>,
        script: &str,
        _timeout_ms: u64,
    ) -> Result<String, String> {
        self.eval_js(tab_id, script).await
    }
    /// 人工接管（登录/验证码/支付确认）：保留当前页面状态切换可见并置手动控制标志；默认回退弹出可见窗口。
    async fn handoff(&self, reason: &str, kind: &str) -> Result<Value, String> {
        let mut st = self.session_status().await.ok();
        let active_url = st
            .as_ref()
            .and_then(|s| s.tabs.iter().find(|t| t.active).or_else(|| s.tabs.first()))
            .map(|t| t.url.clone())
            .filter(|u| !u.is_empty());
        let mut visible = st.as_ref().is_some_and(|s| s.visible);
        if !visible
            && self
                .start_session(active_url.as_deref(), None, true)
                .await
                .is_ok()
        {
            st = self.session_status().await.ok();
            visible = st.as_ref().is_some_and(|s| s.visible);
        }
        let url_out = active_url.unwrap_or_default();
        let hint = if visible {
            format!("已切换并展示可见浏览器窗口，请由用户手动完成（{kind}）：{reason}")
        } else {
            format!("请由用户手动完成（{kind}）：{reason}（当前后端未弹出可见窗口）")
        };
        Ok(serde_json::json!({
            "status": "handoff_requested",
            "kind": kind,
            "reason": reason,
            "url": url_out,
            "visible": visible,
            "message": hint,
        }))
    }

    /// 后端是否原生绘制截图网格/编号叠层（为 true 时跳过前端 JS 注入叠层，直接传参给 `screenshot_captured`）。
    fn supports_native_screenshot_overlay(&self) -> bool {
        false
    }

    async fn screenshot(&self, tab_id: Option<&str>) -> Result<Vec<u8>, String>;
    async fn screenshot_with_options(
        &self,
        tab_id: Option<&str>,
        _quality: Option<u8>,
    ) -> Result<(Vec<u8>, &'static str), String> {
        let bytes = self.screenshot(tab_id).await?;
        Ok((bytes, "png"))
    }
    async fn screenshot_captured(
        &self,
        tab_id: Option<&str>,
        _grid: bool,
        _numbers: bool,
        quality: Option<u8>,
    ) -> Result<(Vec<u8>, &'static str), String> {
        self.screenshot_with_options(tab_id, quality).await
    }
    /// 带可选缓存落盘路径的截屏接口；默认回落 `screenshot_captured`。
    async fn screenshot_captured_to_file(
        &self,
        tab_id: Option<&str>,
        grid: bool,
        numbers: bool,
        quality: Option<u8>,
    ) -> Result<BrowserScreenshotCapture, String> {
        let (bytes, ext) = self
            .screenshot_captured(tab_id, grid, numbers, quality)
            .await?;
        Ok(BrowserScreenshotCapture {
            bytes,
            ext,
            cached_path: None,
        })
    }
    /// 可选原生隔离世界观察实现（返回 `None` 时工具层走通用 `eval_js` 扫描脚本）。
    async fn native_observe(
        &self,
        _tab_id: Option<&str>,
        _args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        None
    }
    /// 可选原生正文深读实现（避免主世界 `eval_js` 字符上限截断整页 HTML；返回 `None` 时走通用路径）。
    async fn native_read(
        &self,
        _tab_id: Option<&str>,
        _args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        None
    }
    /// 可选原生条件等待实现（返回 `None` 时工具层走通用轮询）。
    async fn native_wait(
        &self,
        _tab_id: Option<&str>,
        _condition: &str,
        _value: Option<&str>,
        _timeout_ms: u64,
    ) -> Option<Result<String, String>> {
        None
    }
    /// 可选原生语义动作执行（隔离世界定位 + 原生输入；返回 `None` 时工具层走通用定位 + click/type/eval）。
    async fn native_act(
        &self,
        _tab_id: Option<&str>,
        _args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        None
    }
    /// 可选原生坐标触控实现（`isTrusted=true` 真输入事件；返回 `None` 时走通用 JS 触控脚本）。
    async fn native_touch(
        &self,
        _tab_id: Option<&str>,
        _args: &Map<String, Value>,
    ) -> Option<Result<String, String>> {
        None
    }
    async fn activate_tab(&self, tab_id: &str) -> Result<String, String> {
        let _ = self.snapshot(Some(tab_id)).await?;
        Ok(format!("已切换并激活标签页 {tab_id}。"))
    }
    async fn list_cookies(
        &self,
        tab_id: Option<&str>,
        _domain: Option<&str>,
    ) -> Result<String, String> {
        self.eval_js(
            tab_id,
            "document.cookie.split(';').map(s => s.trim().split('=')[0]).filter(Boolean).join(', ') || '(无可见 Cookie)'",
        )
        .await
    }
    async fn clear_cookies(
        &self,
        tab_id: Option<&str>,
        _domain: Option<&str>,
    ) -> Result<String, String> {
        self.eval_js(
            tab_id,
            "(() => { document.cookie.split(';').forEach(c => { const k = c.split('=')[0].trim(); if (k) document.cookie = k + '=;expires=Thu, 01 Jan 1970 00:00:00 GMT;path=/'; }); return 'cleared'; })()",
        )
        .await
    }
    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String>;
    async fn back(&self, tab_id: Option<&str>) -> Result<String, String>;
    async fn close(&self, tab_id: Option<&str>) -> Result<String, String>;
    async fn wait(&self, ms: u64) -> Result<String, String>;
}

/// 可选宿主机 Linux/PRoot 容器生命周期管理插座（Android 端注入真实容器桥，桌面与无头服务端保持 `None` 返回 501）。
#[async_trait]
pub trait LinuxContainerBackend: Send + Sync {
    /// 宿主机真实容器环境能力（如 Android PRoot、ripgrep、toybox、supportsContainer）。
    fn container_capability(&self) -> Option<mio_model::ContainerCapability> {
        None
    }

    /// 返回已安装容器自身的 `rootfs/` 根目录；未安装返回 `None`。
    fn container_rootfs_dir(&self, _container_id: &str) -> Option<PathBuf> {
        None
    }

    async fn snapshot(
        &self,
        container_ids: &[String],
    ) -> Result<mio_model::ContainerRuntimeSnapshotDto, String>;
    async fn install(&self, container_id: &str, url: &str) -> Result<Option<String>, String>;
    async fn start_install(&self, container_id: &str, url: &str) -> Result<bool, String>;
    async fn reinstall(&self, container_id: &str, url: &str) -> Result<Option<String>, String>;
    async fn uninstall(&self, container_id: &str) -> Result<Option<String>, String>;
    async fn image_info(&self, container_id: &str) -> Result<Option<Value>, String>;
    async fn container_path(&self, container_id: &str) -> Result<String, String>;
    async fn clear_install_failure(&self, container_id: &str) -> Result<(), String>;
}

/// 可选宿主机目录浏览与默认工作目录插座（Android 注入外部存储/Shizuku/Root 根目录感知；桌面/云端保持 `None` 走原生实现）。
#[async_trait]
pub trait HostFsBackend: Send + Sync {
    /// 宿主机首选默认工作目录（如 Android 授权后的 `/storage/emulated/0/Mio`；无覆盖返回 `None`）。
    fn default_workspace_dir(&self) -> Option<PathBuf> {
        None
    }

    async fn browse_roots(&self, workspace_id: &str) -> Result<mio_model::HostDirectoryRoots, String>;
    async fn list_directories(
        &self,
        workspace_id: &str,
        path: &str,
        include_files: bool,
    ) -> Result<mio_model::HostDirectoryListing, String>;
    async fn create_directory(
        &self,
        workspace_id: &str,
        parent_path: &str,
        name: &str,
    ) -> Result<Option<String>, String>;
    async fn resolve_default_dir(&self, raw_path: &str) -> Result<Option<String>, String>;
}

/// 宿主机文件系统 OS 原语插槽（桌面/云端由 `core/platforms/desktop` 注入；
/// Android 经 `PlatformAdapters.host_fs` 完整接管目录浏览，保持 `None`）。
pub trait HostOsFsEnv: Send + Sync {
    /// 面向前端展示的宿主机 OS 名称（如 `"Windows"` / `"macOS"` / `"Linux"`）。
    fn os_display_name(&self) -> &'static str;
    /// 当前用户主目录（Windows 读 `USERPROFILE` 回落 `HOME`；Unix 读 `HOME`）。
    fn home_dir(&self) -> Option<PathBuf>;
    /// 操作系统级顶级根入口（Windows 枚举可达盘符 `A:/..Z:/`；Unix 返回 `/`）。
    fn system_roots(&self) -> Vec<mio_model::HostDirectoryRoot>;
    /// 宿主机路径裸盘符归一化（Windows `"C:"` → `"C:\\"`；Unix 原样返回）。
    fn normalize_bare_drive(&self, trimmed: &str) -> String {
        trimmed.to_string()
    }
    /// 宿主机根目录去重是否忽略 ASCII 大小写（Windows `true`；Unix `false`）。
    fn path_eq_ignore_case(&self) -> bool {
        false
    }
}

/// 跨 UID 特权文件目录项（供 Android Shizuku/Root 文件桥透明返回）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PrivilegedDirEntry {
    pub name: String,
    pub is_dir: bool,
    #[serde(default)]
    pub size: u64,
}

/// 可选宿主机跨 UID 特权文件通道插座（Android 注入 `AndroidPrivilegedFileBridge`）：
/// 仅在非严格沙箱且 App UID 本地文件 IO 无权访问时按需回退，绝不干扰普通工作区零开销直读直写。
#[async_trait]
pub trait PrivilegedFileBackend: Send + Sync {
    fn is_active(&self) -> bool;
    /// 非严格沙箱下、无需跨 UID 特权即可直接由本进程访问的宿主机附加根目录（如 Android 授予「所有文件访问」后的 `/storage/emulated/0`）。
    fn allowed_host_roots(&self) -> Vec<PathBuf> {
        Vec::new()
    }
    async fn list_dir(&self, path: &str, max_entries: usize) -> Result<Vec<PrivilegedDirEntry>, String>;
    async fn read_bytes(&self, path: &str, max_bytes: usize) -> Result<(Vec<u8>, u64), String>;
    async fn write_bytes(&self, path: &str, bytes: &[u8]) -> Result<(), String>;
    async fn delete_path(&self, path: &str) -> Result<(), String>;
    async fn move_path(&self, src: &str, dst: &str) -> Result<(), String>;
}

/// 宿主机视频探测结果（供视频产物校验与时长/宽高元数据回填）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct VideoInspection {
    pub readable: bool,
    #[serde(default)]
    pub duration_ms: i64,
    #[serde(default)]
    pub width: i32,
    #[serde(default)]
    pub height: i32,
}

/// 可选宿主机多模态编解码插座（Android 注入 `AndroidMediaCodec` + `MediaMetadataRetriever`，
/// 实现 EXIF 旋转纠偏、大图缩放、HEIC→JPEG 转码与 MP4 时长/宽高校验）。
pub trait HostMediaCodecBackend: Send + Sync {
    fn encode_image_for_llm(
        &self,
        path: &Path,
        max_edge: u32,
        max_pixels: u64,
        quality: u8,
    ) -> Option<(String, Vec<u8>)>;

    fn inspect_video(&self, path: &Path) -> Option<VideoInspection>;
}

/// 可选宿主机离屏浏览器抓取与 Google Lens 上传插座（Android 注入 `WebGrabEngine` + `GoogleLensUploader`）。
#[async_trait]
pub trait WebGrabBackend: Send + Sync {
    async fn fetch_page(&self, url: &str, format: &str) -> Result<String, String>;
    async fn google_lens_upload(&self, image_bytes: &[u8]) -> Result<String, String>;
}

/// 可选宿主机系统级定时唤醒调度插座（Android 注入 `AlarmManager` + 持久化 `JobScheduler` 穿透 Doze）。
pub trait WakeupSchedulerBackend: Send + Sync {
    fn schedule_wakeup(&self, next_fire_at_ms: Option<i64>);
}

/// 本机嵌入式内核当前瞬态活跃工作快照（供宿主机前台服务保活单向订阅）。
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct HostWorkloadSnapshot {
    pub active_turns: usize,
    pub active_subagents: usize,
    pub active_background_jobs: usize,
}

/// 可选宿主机活跃工作保活插座（Android 注入 `MioDaemonService` 瞬态保活桥；桌面/无头服务端保持 `None`）。
pub trait HostKeepAliveBackend: Send + Sync {
    fn update_workload(&self, workload: HostWorkloadSnapshot);
}

/// 启动时由发行壳一次性注入的平台适配插头包。
#[derive(Clone, Default)]
pub struct PlatformAdapters {
    pub platform_name: String,
    pub browser: Option<Arc<dyn BrowserBackend>>,
    pub device: Option<Arc<dyn DeviceBackend>>,
    pub sandbox_executor: Option<Arc<dyn SandboxExecutor>>,
    pub linux_container: Option<Arc<dyn LinuxContainerBackend>>,
    pub host_fs: Option<Arc<dyn HostFsBackend>>,
    pub host_os_fs: Option<Arc<dyn HostOsFsEnv>>,
    pub privileged_files: Option<Arc<dyn PrivilegedFileBackend>>,
    pub media_codec: Option<Arc<dyn HostMediaCodecBackend>>,
    pub web_grab: Option<Arc<dyn WebGrabBackend>>,
    pub wakeup_scheduler: Option<Arc<dyn WakeupSchedulerBackend>>,
    pub host_keepalive: Option<Arc<dyn HostKeepAliveBackend>>,
    pub extra_tools: Vec<Arc<dyn Tool>>,
    pub extra_capabilities: Vec<String>,
}

impl PlatformAdapters {
    pub fn minimal(platform_name: impl Into<String>) -> Self {
        Self {
            platform_name: platform_name.into(),
            ..Self::default()
        }
    }

    pub fn resolved_capabilities(&self) -> Vec<String> {
        let mut caps = self.extra_capabilities.clone();
        if let Some(browser) = &self.browser {
            if browser.is_available() && !caps.iter().any(|c| c == mio_model::capabilities::BROWSER)
            {
                caps.push(mio_model::capabilities::BROWSER.to_string());
            }
        }
        if let Some(device) = &self.device {
            if !device.capabilities().headless
                && !caps.iter().any(|c| c == mio_model::capabilities::DEVICE)
            {
                caps.push(mio_model::capabilities::DEVICE.to_string());
            }
        }
        if self.linux_container.is_some()
            && !caps
                .iter()
                .any(|c| c == mio_model::capabilities::LINUX_CONTAINER)
        {
            caps.push(mio_model::capabilities::LINUX_CONTAINER.to_string());
        }
        if let Some(sandbox) = &self.sandbox_executor {
            if sandbox.is_ready() && !caps.iter().any(|c| c == mio_model::capabilities::SANDBOX) {
                caps.push(mio_model::capabilities::SANDBOX.to_string());
            }
            for live_cap in sandbox.live_capabilities() {
                if !caps.iter().any(|c| c == &live_cap) {
                    caps.push(live_cap);
                }
            }
        }
        caps
    }
}
