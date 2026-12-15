//! Android 平台私有适配插头包（`mio-platform-android`）：
//!
//! 统一通过单通道 `AndroidBridgeDispatcher` 回调 Android 宿主 5 大原生插头：
//! 1. `AndroidKeyProtector`：Android Keystore hardware-backed AES-256-GCM 主密钥加解密；
//! 2. `AndroidBrowserBridge`：`platform/android/browser` 多标签 WebView 浏览器后端；
//! 3. `AndroidDeviceBridge`：`platform/android/mobile` 无障碍 / Shizuku / VirtualDisplay 设备操控后端；
//! 4. `AndroidJsSandboxBridge`：`platform/android/plugin-android` Jetpack 独立进程 V8 JS 沙箱；
//! 5. `workenv/capabilities`：PRoot / Root Shell / 移动端能力探测。
//!
//! 非 Android 宿主机同样完整编译本 crate 并运行全套 Mock 单元测试，确保协议零漂移。

mod device_bridge;
mod host_fs_bridge;
mod linux_env_bridge;
mod sandbox_bridge;
mod tools_bridge;

pub use device_bridge::AndroidDeviceBridge;
pub use host_fs_bridge::AndroidHostFsBridge;
pub use linux_env_bridge::AndroidLinuxEnvBridge;
pub use sandbox_bridge::AndroidProotSandboxExecutor;
pub use tools_bridge::{AndroidMediaCodecBridge, AndroidWakeupBridge, AndroidWebGrabBridge};

use async_trait::async_trait;
use base64::Engine;
use mio_db::KeyProtector;
use mio_tools::{
    BrowserBackend, BrowserSessionStatus, BrowserTabInfo, DeviceBackend, JsSandboxBackend,
    PlatformAdapters,
};
use serde::de::DeserializeOwned;
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::path::Path;
use std::sync::Arc;

/// 跨语言单通道桥接分发器：由 `mio-ffi` 的 Android JNI 层或单测 Mock 实现。
///
/// 约定返回 JSON 封包：`{"ok": true, "data": ...}` 或 `{"ok": false, "error": "..."}`。
pub trait AndroidBridgeDispatcher: Send + Sync {
    fn call(&self, domain: &str, op: &str, payload_json: &str) -> Result<String, String>;
}

#[derive(Debug, Deserialize)]
struct BridgeEnvelope {
    ok: bool,
    #[serde(default)]
    data: Value,
    #[serde(default)]
    error: Option<String>,
}

pub(crate) async fn call_bridge<T>(
    dispatcher: &Arc<dyn AndroidBridgeDispatcher>,
    domain: &'static str,
    op: &'static str,
    payload: Value,
) -> Result<T, String>
where
    T: DeserializeOwned + Send + 'static,
{
    let d = Arc::clone(dispatcher);
    let body = payload.to_string();
    tokio::task::spawn_blocking(move || call_bridge_sync(d.as_ref(), domain, op, &body))
        .await
        .map_err(|e| format!("Android bridge join error ({domain}/{op}): {e}"))?
}

pub(crate) fn call_bridge_sync<T: DeserializeOwned>(
    dispatcher: &dyn AndroidBridgeDispatcher,
    domain: &str,
    op: &str,
    payload_json: &str,
) -> Result<T, String> {
    let raw = dispatcher.call(domain, op, payload_json)?;
    let env: BridgeEnvelope = serde_json::from_str(&raw)
        .map_err(|e| format!("Android bridge invalid JSON ({domain}/{op}): {e}"))?;
    if !env.ok {
        return Err(env
            .error
            .unwrap_or_else(|| format!("Android bridge error ({domain}/{op})")));
    }
    serde_json::from_value(env.data)
        .map_err(|e| format!("Android bridge decode data failed ({domain}/{op}): {e}"))
}

// ── Plug 1: Android Keystore KeyProtector ────────────────────────────────────

pub struct AndroidKeyProtector {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidKeyProtector {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }
}

impl KeyProtector for AndroidKeyProtector {
    fn protect(&self, plain: &[u8]) -> Result<Vec<u8>, String> {
        let b64 = base64::engine::general_purpose::STANDARD.encode(plain);
        let out: String = call_bridge_sync(
            self.dispatcher.as_ref(),
            "keystore",
            "protect",
            &json!({ "plainBase64": b64 }).to_string(),
        )?;
        base64::engine::general_purpose::STANDARD
            .decode(out.trim())
            .map_err(|e| format!("Android keystore protect base64 decode failed: {e}"))
    }

    fn unprotect(&self, blob: &[u8]) -> Result<Vec<u8>, String> {
        let b64 = base64::engine::general_purpose::STANDARD.encode(blob);
        let out: String = call_bridge_sync(
            self.dispatcher.as_ref(),
            "keystore",
            "unprotect",
            &json!({ "blobBase64": b64 }).to_string(),
        )?;
        base64::engine::general_purpose::STANDARD
            .decode(out.trim())
            .map_err(|e| format!("Android keystore unprotect base64 decode failed: {e}"))
    }

    fn encrypt_field(&self, plain: &str) -> Option<Result<String, String>> {
        Some(call_bridge_sync::<String>(
            self.dispatcher.as_ref(),
            "keystore",
            "encrypt_field",
            &json!({ "plain": plain }).to_string(),
        ))
    }

    fn decrypt_field(&self, stored: &str) -> Option<Result<String, String>> {
        Some(call_bridge_sync::<String>(
            self.dispatcher.as_ref(),
            "keystore",
            "decrypt_field",
            &json!({ "stored": stored }).to_string(),
        ))
    }
}

// ── Plug 2: Android WebView BrowserBackend ───────────────────────────────────

pub struct AndroidBrowserBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidBrowserBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }
}

#[async_trait]
impl BrowserBackend for AndroidBrowserBridge {
    fn is_available(&self) -> bool {
        call_bridge_sync::<bool>(self.dispatcher.as_ref(), "browser", "available", "{}")
            .unwrap_or(false)
    }

    fn backend_name(&self) -> &str {
        "android-webview"
    }

    async fn session_status(&self) -> Result<BrowserSessionStatus, String> {
        call_bridge(&self.dispatcher, "browser", "status", json!({})).await
    }

    async fn start_session(
        &self,
        url: Option<&str>,
        desktop: Option<bool>,
        reveal: bool,
    ) -> Result<BrowserTabInfo, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "start",
            json!({ "url": url, "desktop": desktop, "reveal": reveal }),
        )
        .await
    }

    async fn close_session(&self) -> Result<String, String> {
        call_bridge(&self.dispatcher, "browser", "close_session", json!({})).await
    }

    async fn open(&self, url: &str) -> Result<BrowserTabInfo, String> {
        self.open_with_options(url, None).await
    }

    async fn open_with_options(
        &self,
        url: &str,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "open",
            json!({ "url": url, "desktop": desktop }),
        )
        .await
    }

    async fn navigate(&self, tab_id: Option<&str>, url: &str) -> Result<BrowserTabInfo, String> {
        self.navigate_with_options(tab_id, url, None).await
    }

    async fn navigate_with_options(
        &self,
        tab_id: Option<&str>,
        url: &str,
        desktop: Option<bool>,
    ) -> Result<BrowserTabInfo, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "navigate",
            json!({ "tabId": tab_id, "url": url, "desktop": desktop }),
        )
        .await
    }

    async fn snapshot(&self, tab_id: Option<&str>) -> Result<String, String> {
        call_bridge(&self.dispatcher, "browser", "snapshot", json!({ "tabId": tab_id })).await
    }

    async fn click(&self, tab_id: Option<&str>, selector: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "click",
            json!({ "tabId": tab_id, "selector": selector }),
        )
        .await
    }

    async fn type_text(
        &self,
        tab_id: Option<&str>,
        selector: &str,
        text: &str,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "type_text",
            json!({ "tabId": tab_id, "selector": selector, "text": text }),
        )
        .await
    }

    async fn scroll(&self, tab_id: Option<&str>, delta_y: i32) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "scroll",
            json!({ "tabId": tab_id, "deltaY": delta_y }),
        )
        .await
    }

    async fn eval_js(&self, tab_id: Option<&str>, script: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "eval_js",
            json!({ "tabId": tab_id, "script": script }),
        )
        .await
    }

    async fn handoff(&self, reason: &str, kind: &str) -> Result<Value, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "handoff",
            json!({ "reason": reason, "kind": kind }),
        )
        .await
    }

    fn supports_native_screenshot_overlay(&self) -> bool {
        true
    }

    async fn screenshot(&self, tab_id: Option<&str>) -> Result<Vec<u8>, String> {
        let (bytes, _) = self.screenshot_captured(tab_id, false, false, None).await?;
        Ok(bytes)
    }

    async fn screenshot_with_options(
        &self,
        tab_id: Option<&str>,
        quality: Option<u8>,
    ) -> Result<(Vec<u8>, &'static str), String> {
        self.screenshot_captured(tab_id, false, false, quality).await
    }

    async fn screenshot_captured(
        &self,
        tab_id: Option<&str>,
        grid: bool,
        numbers: bool,
        quality: Option<u8>,
    ) -> Result<(Vec<u8>, &'static str), String> {
        let val: Value = call_bridge(
            &self.dispatcher,
            "browser",
            "screenshot",
            json!({
                "tabId": tab_id,
                "grid": grid,
                "numbers": numbers,
                "quality": quality,
            }),
        )
        .await?;
        let (b64, hint_ext) = if let Some(s) = val.as_str() {
            (s.to_string(), None)
        } else {
            let b64 = val
                .get("base64")
                .and_then(Value::as_str)
                .ok_or_else(|| "Android browser screenshot missing base64 field".to_string())?
                .to_string();
            let ext = val.get("ext").and_then(Value::as_str).map(str::to_string);
            (b64, ext)
        };
        let bytes = base64::engine::general_purpose::STANDARD
            .decode(b64.trim())
            .map_err(|e| format!("Android browser screenshot base64 decode failed: {e}"))?;
        let ext: &'static str = if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 {
            "jpg"
        } else if bytes.len() >= 8 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
            "png"
        } else if hint_ext
            .as_deref()
            .is_some_and(|e| e.eq_ignore_ascii_case("jpg") || e.eq_ignore_ascii_case("jpeg"))
        {
            "jpg"
        } else {
            "png"
        };
        Ok((bytes, ext))
    }

    async fn list_cookies(
        &self,
        tab_id: Option<&str>,
        domain: Option<&str>,
    ) -> Result<String, String> {
        let v: Value = call_bridge(
            &self.dispatcher,
            "browser",
            "cookies",
            json!({ "tabId": tab_id, "action": "list", "domain": domain }),
        )
        .await?;
        Ok(serde_json::to_string_pretty(&v).unwrap_or_else(|_| v.to_string()))
    }

    async fn clear_cookies(
        &self,
        tab_id: Option<&str>,
        domain: Option<&str>,
    ) -> Result<String, String> {
        let v: Value = call_bridge(
            &self.dispatcher,
            "browser",
            "cookies",
            json!({ "tabId": tab_id, "action": "clear_domain", "domain": domain }),
        )
        .await?;
        Ok(serde_json::to_string_pretty(&v).unwrap_or_else(|_| v.to_string()))
    }

    async fn activate_tab(&self, tab_id: &str) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "browser",
            "activate_tab",
            json!({ "tabId": tab_id }),
        )
        .await
    }

    async fn list_tabs(&self) -> Result<Vec<BrowserTabInfo>, String> {
        call_bridge(&self.dispatcher, "browser", "list_tabs", json!({})).await
    }

    async fn back(&self, tab_id: Option<&str>) -> Result<String, String> {
        call_bridge(&self.dispatcher, "browser", "back", json!({ "tabId": tab_id })).await
    }

    async fn close(&self, tab_id: Option<&str>) -> Result<String, String> {
        call_bridge(&self.dispatcher, "browser", "close", json!({ "tabId": tab_id })).await
    }

    async fn wait(&self, ms: u64) -> Result<String, String> {
        tokio::time::sleep(std::time::Duration::from_millis(ms.min(15_000))).await;
        Ok(format!("已等待 {ms}ms"))
    }
}

// ── Plug 4: Android Jetpack V8 JsSandboxBackend ──────────────────────────────

pub struct AndroidJsSandboxBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidJsSandboxBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }
}

#[async_trait]
impl JsSandboxBackend for AndroidJsSandboxBridge {
    fn engine_name(&self) -> &str {
        "android-jetpack-v8"
    }

    async fn invoke_handler(
        &self,
        plugin_dir: &Path,
        entry_rel: &str,
        handler: &str,
        args: &Map<String, Value>,
        config: &Value,
    ) -> Result<String, String> {
        call_bridge(
            &self.dispatcher,
            "sandbox",
            "invoke",
            json!({
                "pluginDir": plugin_dir.to_string_lossy(),
                "entryRel": entry_rel,
                "handler": handler,
                "args": args,
                "config": config,
            }),
        )
        .await
    }
}

// ── Assembler: build full Android PlatformAdapters + KeyProtector ────────────

pub fn android_key_protector(
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
) -> Arc<dyn KeyProtector> {
    Arc::new(AndroidKeyProtector::new(dispatcher))
}

pub fn android_adapters(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> PlatformAdapters {
    let probed: Vec<String> =
        call_bridge_sync(dispatcher.as_ref(), "workenv", "capabilities", "{}").unwrap_or_default();
    let device_bridge = Arc::new(AndroidDeviceBridge::new(Arc::clone(&dispatcher)));
    let sandbox_exec = Arc::new(AndroidProotSandboxExecutor::new(
        Arc::clone(&dispatcher),
        &probed,
    ));
    let mut extra_capabilities = Vec::new();
    if !device_bridge.capabilities().headless {
        extra_capabilities.push(mio_model::capabilities::MOBILE.to_string());
    }
    for cap in probed {
        // `workenv.proot` 由 `sandbox_exec.live_capabilities()` 实时探测注入，不固化在冷启动静态集合中。
        if cap != mio_model::capabilities::WORKENV_PROOT && !extra_capabilities.contains(&cap) {
            extra_capabilities.push(cap);
        }
    }
    let linux_env: Option<Arc<dyn mio_tools::LinuxEnvBackend>> =
        if AndroidLinuxEnvBridge::is_available(dispatcher.as_ref()) {
            Some(Arc::new(AndroidLinuxEnvBridge::new(Arc::clone(&dispatcher))))
        } else {
            None
        };
    let host_fs_bridge: Option<Arc<AndroidHostFsBridge>> =
        if AndroidHostFsBridge::is_available(dispatcher.as_ref()) {
            Some(Arc::new(AndroidHostFsBridge::new(Arc::clone(&dispatcher))))
        } else {
            None
        };
    let host_fs: Option<Arc<dyn mio_tools::HostFsBackend>> = host_fs_bridge
        .as_ref()
        .map(|b| Arc::clone(b) as Arc<dyn mio_tools::HostFsBackend>);
    let privileged_files: Option<Arc<dyn mio_tools::PrivilegedFileBackend>> = host_fs_bridge
        .map(|b| b as Arc<dyn mio_tools::PrivilegedFileBackend>);
    let media_codec: Option<Arc<dyn mio_tools::HostMediaCodecBackend>> =
        if AndroidMediaCodecBridge::is_available(dispatcher.as_ref()) {
            Some(Arc::new(AndroidMediaCodecBridge::new(Arc::clone(
                &dispatcher,
            ))))
        } else {
            None
        };
    let web_grab: Option<Arc<dyn mio_tools::WebGrabBackend>> =
        if AndroidWebGrabBridge::is_available(dispatcher.as_ref()) {
            Some(Arc::new(AndroidWebGrabBridge::new(Arc::clone(&dispatcher))))
        } else {
            None
        };
    let wakeup_scheduler: Option<Arc<dyn mio_tools::WakeupSchedulerBackend>> =
        if AndroidWakeupBridge::is_available(dispatcher.as_ref()) {
            Some(Arc::new(AndroidWakeupBridge::new(Arc::clone(&dispatcher))))
        } else {
            None
        };
    PlatformAdapters {
        platform_name: "android".to_string(),
        browser: Some(Arc::new(AndroidBrowserBridge::new(Arc::clone(&dispatcher)))),
        device: Some(device_bridge),
        js_sandbox: Some(Arc::new(AndroidJsSandboxBridge::new(dispatcher))),
        sandbox_executor: Some(sandbox_exec),
        linux_env,
        host_fs,
        privileged_files,
        media_codec,
        web_grab,
        wakeup_scheduler,
        extra_tools: Vec::new(),
        extra_capabilities,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct MockAndroidHost;

    impl AndroidBridgeDispatcher for MockAndroidHost {
        fn call(&self, domain: &str, op: &str, payload_json: &str) -> Result<String, String> {
            let v: Value = serde_json::from_str(payload_json).unwrap_or(Value::Null);
            let data = match (domain, op) {
                ("keystore", "protect") => {
                    let b = base64::engine::general_purpose::STANDARD
                        .decode(v["plainBase64"].as_str().unwrap_or(""))
                        .unwrap();
                    let enc: Vec<u8> = b.into_iter().map(|x| x ^ 0x5A).collect();
                    json!(base64::engine::general_purpose::STANDARD.encode(enc))
                }
                ("keystore", "unprotect") => {
                    let b = base64::engine::general_purpose::STANDARD
                        .decode(v["blobBase64"].as_str().unwrap_or(""))
                        .unwrap();
                    let dec: Vec<u8> = b.into_iter().map(|x| x ^ 0x5A).collect();
                    json!(base64::engine::general_purpose::STANDARD.encode(dec))
                }
                ("keystore", "encrypt_field") => {
                    let plain = v["plain"].as_str().unwrap_or("");
                    json!(format!(
                        "enc:v1:{}",
                        base64::engine::general_purpose::STANDARD.encode(plain.as_bytes())
                    ))
                }
                ("keystore", "decrypt_field") => {
                    let stored = v["stored"].as_str().unwrap_or("");
                    let rest = stored.strip_prefix("enc:v1:").unwrap_or("");
                    let bytes = base64::engine::general_purpose::STANDARD
                        .decode(rest)
                        .unwrap_or_default();
                    json!(String::from_utf8(bytes).unwrap_or_default())
                }
                ("browser", "available") => json!(true),
                ("browser", "open") => json!({
                    "tabId": "t1",
                    "title": "Example",
                    "url": v["url"].as_str().unwrap_or(""),
                    "active": true
                }),
                ("device", "capabilities") => json!(mio_tools::DeviceCapabilities::android()),
                ("device", "dump_ui") => json!("<hierarchy><node text=\"OK\"/></hierarchy>"),
                ("sandbox", "invoke") => json!(format!("v8:{}", v["handler"].as_str().unwrap_or(""))),
                ("workenv", "capabilities") => json!(["workenv.proot"]),
                ("workenv", "capability_detail") => json!({
                    "abi": "arm64-v8a",
                    "ripgrep": true,
                    "toybox": true,
                    "detail": "Android PRoot",
                    "proot": true,
                    "rootfsStatus": "Alpine 3.21（按工作环境安装）",
                    "osName": "Android",
                    "shellName": "/system/bin/sh",
                    "supportsContainer": true
                }),
                ("linux_env", "available") => json!(true),
                ("linux_env", "snapshot") => json!({
                    "defaultContainerUrl": "https://example.invalid/rootfs.tar.gz",
                    "statuses": { "env-1": { "type": "not_installed" } },
                    "installFailures": {}
                }),
                ("linux_env", "start_install") => json!(true),
                ("linux_env", "container_path") => json!("/data/user/0/com.mine.mio/files/workenv/envs/env-1/rootfs"),
                ("linux_env", "clear_failure") => json!(true),
                ("workenv", "proot_launch_spec") => {
                    let strict = v["sandboxStrict"].as_bool().unwrap_or(false);
                    if v["workenvId"].as_str() == Some("missing-env") {
                        return Ok(json!({
                            "ok": false,
                            "error": "容器未安装（请到设置 → 工作环境安装 Linux 容器）"
                        })
                        .to_string());
                    }
                    json!({
                        "argv": if strict {
                            vec!["/bin/proot", "--strict-no-sdcard", "-r", "/rootfs", "sh", "-c", "echo ok"]
                        } else {
                            vec!["/bin/proot", "-b", "/sdcard:/sdcard", "-r", "/rootfs", "sh", "-c", "echo ok"]
                        },
                        "env": { "PROOT_LOADER": "/lib/libproot_loader.so" },
                        "workingDirectory": null
                    })
                }
                _ => return Ok(json!({ "ok": false, "error": format!("unknown {domain}/{op}") }).to_string()),
            };
            Ok(json!({ "ok": true, "data": data }).to_string())
        }
    }

    #[tokio::test]
    async fn all_five_android_plugs_roundtrip_via_bridge() {
        let host: Arc<dyn AndroidBridgeDispatcher> = Arc::new(MockAndroidHost);
        let kp = android_key_protector(Arc::clone(&host));
        let wrapped = kp.protect(b"super-secret-master-key").unwrap();
        assert_ne!(wrapped, b"super-secret-master-key");
        assert_eq!(kp.unprotect(&wrapped).unwrap(), b"super-secret-master-key");
        let enc_field = kp.encrypt_field("sk-shared-android").unwrap().unwrap();
        assert!(enc_field.starts_with("enc:v1:"));
        assert_eq!(kp.decrypt_field(&enc_field).unwrap().unwrap(), "sk-shared-android");

        let adapters = android_adapters(host);
        let caps = adapters.resolved_capabilities();
        assert!(caps.contains(&"browser".to_string()));
        assert!(caps.contains(&"device".to_string()));
        assert!(caps.contains(&"mobile".to_string()));
        assert!(caps.contains(&"workenv.proot".to_string()));
        assert!(caps.contains(&"sandbox".to_string()));

        // 验证 Android PRoot 沙箱插头在容器未安装时严格 Fail-Closed
        let sandbox = adapters.sandbox_executor.as_ref().expect("android sandbox executor");
        assert_eq!(sandbox.backend_name(), "android-proot");
        assert!(sandbox.is_ready());
        let missing_spec = mio_tools::SandboxExecSpec {
            sandbox_root: std::env::temp_dir(),
            cwd: std::env::temp_dir(),
            command: "id".to_string(),
            workenv_id: Some("missing-env".to_string()),
            allow_network: true,
            extra_env: Default::default(),
        };
        let missing_err = sandbox
            .spawn_sandboxed(&missing_spec)
            .await
            .err()
            .expect("missing rootfs must fail closed");
        assert!(
            matches!(missing_err, mio_tools::SandboxError::BackendUnavailable { .. }),
            "expected BackendUnavailable, got {missing_err}"
        );

        let tab = adapters.browser.as_ref().unwrap().open("https://mio.dev").await.unwrap();
        assert_eq!(tab.tab_id, "t1");
        assert_eq!(tab.url, "https://mio.dev");

        let xml = adapters.device.as_ref().unwrap().dump_ui(false).await.unwrap();
        assert!(xml.contains("OK"));

        let js = adapters
            .js_sandbox
            .as_ref()
            .unwrap()
            .invoke_handler(Path::new("/tmp/p"), "index.js", "runTool", &Map::new(), &json!({}))
            .await
            .unwrap();
        assert_eq!(js, "v8:runTool");

        let le = adapters
            .linux_env
            .as_ref()
            .expect("android linux_env bridge attached");
        let cap = le.workenv_capability().expect("android workenv capability detail");
        assert!(cap.supports_container);
        assert!(cap.proot);
        assert_eq!(cap.os_name, "Android");
        let snap = le.snapshot(&["env-1".to_string()]).await.unwrap();
        assert_eq!(snap.statuses["env-1"]["type"], "not_installed");
        assert!(le.start_install("env-1", "").await.unwrap());
        assert!(le.container_path("env-1").await.unwrap().ends_with("rootfs"));
    }

    #[test]
    fn proot_ready_and_capabilities_reflect_live_install_without_restart() {
        use std::sync::atomic::{AtomicBool, Ordering};
        struct ToggleHost(AtomicBool);
        impl AndroidBridgeDispatcher for ToggleHost {
            fn call(&self, domain: &str, op: &str, _payload_json: &str) -> Result<String, String> {
                let data = match (domain, op) {
                    ("device", "capabilities") => json!({ "headless": true }),
                    ("workenv", "capabilities") => {
                        if self.0.load(Ordering::Relaxed) {
                            json!(["workenv.proot"])
                        } else {
                            json!([])
                        }
                    }
                    ("workenv", "default_shell_track") => json!("root"),
                    _ => json!(false),
                };
                Ok(json!({ "ok": true, "data": data }).to_string())
            }
        }
        let host = Arc::new(ToggleHost(AtomicBool::new(false)));
        let adapters = android_adapters(host.clone());
        let sandbox = adapters.sandbox_executor.as_ref().unwrap();
        assert!(!sandbox.is_ready());
        assert!(!adapters
            .resolved_capabilities()
            .contains(&"workenv.proot".to_string()));
        assert_eq!(sandbox.default_shell_track().as_deref(), Some("root"));

        host.0.store(true, Ordering::Relaxed);
        assert!(sandbox.is_ready());
        let caps = adapters.resolved_capabilities();
        assert!(caps.contains(&"workenv.proot".to_string()));
        assert!(caps.contains(&"sandbox".to_string()));
    }

    #[test]
    fn json_null_data_envelope_decodes_cleanly_as_option_none() {
        struct NullDataHost;
        impl AndroidBridgeDispatcher for NullDataHost {
            fn call(&self, _domain: &str, _op: &str, _payload: &str) -> Result<String, String> {
                Ok(r#"{"ok":true,"data":null}"#.to_string())
            }
        }
        let res_str: Option<String> =
            call_bridge_sync(&NullDataHost, "linux_env", "uninstall", "{}").unwrap();
        assert!(res_str.is_none());
        let res_val: Option<Value> =
            call_bridge_sync(&NullDataHost, "linux_env", "image_info", "{}").unwrap();
        assert!(res_val.is_none());
    }
}
