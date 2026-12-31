//! Android 平台私有适配插头包（`mio-platform-android`）：
//!
//! 统一通过单通道 `AndroidBridgeDispatcher` 回调 Android 宿主原生插头：
//! 1. `AndroidKeyProtector`：Android Keystore hardware-backed AES-256-GCM 主密钥加解密；
//! 2. `AndroidBrowserBridge`：`platform/android/browser` 多标签 WebView 浏览器后端；
//! 3. `AndroidDeviceBridge`：`platform/android/mobile` 无障碍 / Shizuku / VirtualDisplay 设备操控后端；
//! 4. `container` / `host_fs` / `media` / `webgrab` / `system`：PRoot / Root Shell / 媒体编解码与唤醒能力。
//!
//! 插件 JS 运行时统一由核心内嵌 QuickJS 承担，无需宿主机 JS 沙箱桥。
//!
//! 非 Android 宿主机同样完整编译本 crate 并运行全套 Mock 单元测试，确保协议零漂移。

mod browser_bridge;
mod container_bridge;
mod device_bridge;
mod host_fs_bridge;
mod sandbox_bridge;
mod tools_bridge;

pub use browser_bridge::AndroidBrowserBridge;
pub use container_bridge::AndroidContainerBridge;
pub use device_bridge::AndroidDeviceBridge;
pub use host_fs_bridge::AndroidHostFsBridge;
pub use sandbox_bridge::AndroidProotSandboxExecutor;
pub use tools_bridge::{
    AndroidKeepAliveBridge, AndroidMediaCodecBridge, AndroidWakeupBridge, AndroidWebGrabBridge,
};

use base64::Engine;
use mio_db::KeyProtector;
use mio_tools::{DeviceBackend, PlatformAdapters};
use serde::de::DeserializeOwned;
use serde::Deserialize;
use serde_json::{json, Value};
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

// ── Assembler: build full Android PlatformAdapters + KeyProtector ────────────

pub fn android_key_protector(
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
) -> Arc<dyn KeyProtector> {
    Arc::new(AndroidKeyProtector::new(dispatcher))
}

pub fn android_adapters(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> PlatformAdapters {
    let probed: Vec<String> =
        call_bridge_sync(dispatcher.as_ref(), "container", "capabilities", "{}").unwrap_or_default();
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
        // `linux_container.proot` 由 `sandbox_exec.live_capabilities()` 实时探测注入，不固化在冷启动静态集合中。
        if cap != mio_model::capabilities::LINUX_CONTAINER_PROOT
            && !extra_capabilities.contains(&cap)
        {
            extra_capabilities.push(cap);
        }
    }
    let linux_container: Option<Arc<dyn mio_tools::LinuxContainerBackend>> =
        if AndroidContainerBridge::is_available(dispatcher.as_ref()) {
            Some(Arc::new(AndroidContainerBridge::new(Arc::clone(
                &dispatcher,
            ))))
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
    let host_keepalive: Option<Arc<dyn mio_tools::HostKeepAliveBackend>> =
        if AndroidKeepAliveBridge::is_available(dispatcher.as_ref()) {
            Some(Arc::new(AndroidKeepAliveBridge::new(Arc::clone(
                &dispatcher,
            ))))
        } else {
            None
        };
    PlatformAdapters {
        platform_name: "android".to_string(),
        browser: Some(Arc::new(AndroidBrowserBridge::new(Arc::clone(&dispatcher)))),
        device: Some(device_bridge),
        sandbox_executor: Some(sandbox_exec),
        linux_container,
        host_fs,
        host_os_fs: None,
        privileged_files,
        media_codec,
        web_grab,
        wakeup_scheduler,
        host_keepalive,
        extra_tools: Vec::new(),
        extra_capabilities,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Map;
    use std::path::Path;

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
                ("browser", "new_tab") => json!({
                    "tabId": "t2",
                    "title": "",
                    "url": v["url"].as_str().unwrap_or("about:blank"),
                    "active": true
                }),
                ("browser", "observe") => json!(r#"{"status":"ready","elements":[{"target":"doc1:1"}]}"#),
                ("browser", "read") => json!(r#"{"status":"ready","content":"full android body"}"#),
                ("browser", "wait") => json!(r#"{"status":"condition_met"}"#),
                ("browser", "act") => json!(format!(r#"{{"status":"dispatched","action":"{}"}}"#, v["action"].as_str().unwrap_or(""))),
                ("browser", "touch") => json!(r#"{"status":"dispatched","action":"tap"}"#),
                ("browser", "screenshot") => json!({
                    "base64": base64::engine::general_purpose::STANDARD.encode(b"\x89PNG\r\n\x1a\n12"),
                    "ext": "png",
                    "path": "/data/user/0/com.mine.mio/cache/browser-shots/shot_1.png"
                }),
                ("device", "capabilities") => json!(mio_tools::DeviceCapabilities::android()),
                ("device", "dump_ui") => json!("<hierarchy><node text=\"OK\"/></hierarchy>"),
                ("container", "capabilities") => json!(["linux_container.proot"]),
                ("container", "capability_detail") => json!({
                    "abi": "arm64-v8a",
                    "ripgrep": true,
                    "toybox": true,
                    "detail": "Android PRoot",
                    "proot": true,
                    "rootfsStatus": "Alpine 3.21（按容器安装）",
                    "osName": "Android",
                    "shellName": "/system/bin/sh",
                    "supportsContainer": true
                }),
                ("container", "available") => json!(true),
                ("container", "snapshot") => json!({
                    "defaultContainerUrl": "https://example.invalid/rootfs.tar.gz",
                    "statuses": { "ctr-1": { "type": "not_installed" } },
                    "installFailures": {}
                }),
                ("container", "start_install") => json!(true),
                ("container", "container_path") => json!("/data/user/0/com.mine.mio/files/containers/ctr-1/rootfs"),
                ("container", "clear_failure") => json!(true),
                ("container", "proot_launch_spec") => {
                    let strict = v["sandboxStrict"].as_bool().unwrap_or(false);
                    if v["containerId"].as_str() == Some("missing-ctr") {
                        return Ok(json!({
                            "ok": false,
                            "error": "容器未安装（请到设置 → Linux 容器安装）"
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
        assert!(caps.contains(&"linux_container.proot".to_string()));
        assert!(caps.contains(&"sandbox".to_string()));

        // 验证 Android PRoot 沙箱插头在容器未安装时严格 Fail-Closed
        let sandbox = adapters.sandbox_executor.as_ref().expect("android sandbox executor");
        assert_eq!(sandbox.backend_name(), "android-proot");
        assert!(sandbox.is_ready());
        let missing_spec = mio_tools::SandboxExecSpec {
            sandbox_root: std::env::temp_dir(),
            cwd: std::env::temp_dir(),
            command: "id".to_string(),
            container_id: Some("missing-ctr".to_string()),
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

        let blank_tab = adapters.browser.as_ref().unwrap().new_tab(None, None).await.unwrap();
        assert_eq!(blank_tab.tab_id, "t2");
        assert_eq!(blank_tab.url, "about:blank");
        assert!(blank_tab.active);

        let url_tab = adapters
            .browser
            .as_ref()
            .unwrap()
            .new_tab(Some("https://mio.dev/docs"), Some(true))
            .await
            .unwrap();
        assert_eq!(url_tab.tab_id, "t2");
        assert_eq!(url_tab.url, "https://mio.dev/docs");

        let browser = adapters.browser.as_ref().unwrap();
        let obs = browser.native_observe(None, &Map::new()).await.unwrap().unwrap();
        assert!(obs.contains("doc1:1"));
        let read = browser.native_read(None, &Map::new()).await.unwrap().unwrap();
        assert!(read.contains("full android body"));
        let waited = browser.native_wait(None, "text_appear", Some("OK"), 3000).await.unwrap().unwrap();
        assert!(waited.contains("condition_met"));
        let mut act_args = Map::new();
        act_args.insert("action".into(), json!("click"));
        let acted = browser.native_act(None, &act_args).await.unwrap().unwrap();
        assert!(acted.contains("click"));
        let touched = browser.native_touch(None, &Map::new()).await.unwrap().unwrap();
        assert!(touched.contains("tap"));
        let shot = browser.screenshot_captured_to_file(None, true, false, Some(80)).await.unwrap();
        assert_eq!(shot.ext, "png");
        assert_eq!(
            shot.cached_path.as_deref(),
            Some(Path::new("/data/user/0/com.mine.mio/cache/browser-shots/shot_1.png"))
        );

        let xml = adapters.device.as_ref().unwrap().dump_ui(false).await.unwrap();
        assert!(xml.contains("OK"));

        let lc = adapters
            .linux_container
            .as_ref()
            .expect("android linux_container bridge attached");
        let cap = lc.container_capability().expect("android container capability detail");
        assert!(cap.supports_container);
        assert!(cap.proot);
        assert_eq!(cap.os_name, "Android");
        let snap = lc.snapshot(&["ctr-1".to_string()]).await.unwrap();
        assert_eq!(snap.statuses["ctr-1"]["type"], "not_installed");
        assert!(lc.start_install("ctr-1", "").await.unwrap());
        assert!(lc.container_path("ctr-1").await.unwrap().ends_with("rootfs"));
    }

    #[test]
    fn proot_ready_and_capabilities_reflect_live_install_without_restart() {
        use std::sync::atomic::{AtomicBool, Ordering};
        struct ToggleHost(AtomicBool);
        impl AndroidBridgeDispatcher for ToggleHost {
            fn call(&self, domain: &str, op: &str, _payload_json: &str) -> Result<String, String> {
                let data = match (domain, op) {
                    ("device", "capabilities") => json!({ "headless": true }),
                    ("container", "available") => json!(true),
                    ("container", "capabilities") => {
                        if self.0.load(Ordering::Relaxed) {
                            json!(["linux_container.proot"])
                        } else {
                            json!([])
                        }
                    }
                    ("container", "default_shell_track") => json!("root"),
                    _ => json!(false),
                };
                Ok(json!({ "ok": true, "data": data }).to_string())
            }
        }
        let host = Arc::new(ToggleHost(AtomicBool::new(false)));
        let adapters = android_adapters(host.clone());
        let sandbox = adapters.sandbox_executor.as_ref().unwrap();
        assert!(!sandbox.is_ready());
        let pre_caps = adapters.resolved_capabilities();
        assert!(
            pre_caps.contains(&"linux_container".to_string()),
            "Android node must advertise `linux_container` even before any rootfs is installed"
        );
        assert!(!pre_caps.contains(&"linux_container.proot".to_string()));
        assert!(!pre_caps.contains(&"sandbox".to_string()));
        assert_eq!(sandbox.default_shell_track().as_deref(), Some("root"));

        host.0.store(true, Ordering::Relaxed);
        assert!(sandbox.is_ready());
        let caps = adapters.resolved_capabilities();
        assert!(caps.contains(&"linux_container".to_string()));
        assert!(caps.contains(&"linux_container.proot".to_string()));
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
            call_bridge_sync(&NullDataHost, "container", "uninstall", "{}").unwrap();
        assert!(res_str.is_none());
        let res_val: Option<Value> =
            call_bridge_sync(&NullDataHost, "container", "image_info", "{}").unwrap();
        assert!(res_val.is_none());
    }
}
