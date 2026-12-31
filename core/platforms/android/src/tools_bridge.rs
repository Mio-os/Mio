//! Android 平台工具扩展插头：`HostMediaCodecBackend`、`WebGrabBackend`、`WakeupSchedulerBackend`。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use base64::Engine;
use mio_tools::{
    HostKeepAliveBackend, HostMediaCodecBackend, HostWorkloadSnapshot, VideoInspection,
    WakeupSchedulerBackend, WebGrabBackend,
};
use serde::Deserialize;
use serde_json::json;
use std::path::Path;
use std::sync::Arc;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct EncodedImageWire {
    mime: String,
    base64: String,
}

/// 经 Android `AndroidMediaCodec`（EXIF 纠偏 / 缩放 / HEIC→JPEG）与 `MediaMetadataRetriever` 探测视频元数据。
pub struct AndroidMediaCodecBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidMediaCodecBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }

    pub fn is_available(dispatcher: &dyn AndroidBridgeDispatcher) -> bool {
        call_bridge_sync::<bool>(dispatcher, "media", "available", "{}").unwrap_or(false)
    }
}

impl HostMediaCodecBackend for AndroidMediaCodecBridge {
    fn encode_image_for_llm(
        &self,
        path: &Path,
        max_edge: u32,
        max_pixels: u64,
        quality: u8,
    ) -> Option<(String, Vec<u8>)> {
        let payload = json!({
            "path": path.to_string_lossy(),
            "maxEdge": max_edge,
            "maxPixels": max_pixels,
            "quality": quality,
        })
        .to_string();
        let res: Option<EncodedImageWire> =
            call_bridge_sync(self.dispatcher.as_ref(), "media", "encode_image", &payload).ok()?;
        let wire = res?;
        let bytes = base64::engine::general_purpose::STANDARD
            .decode(wire.base64.trim())
            .ok()?;
        Some((wire.mime, bytes))
    }

    fn inspect_video(&self, path: &Path) -> Option<VideoInspection> {
        let payload = json!({ "path": path.to_string_lossy() }).to_string();
        call_bridge_sync::<Option<VideoInspection>>(
            self.dispatcher.as_ref(),
            "media",
            "inspect_video",
            &payload,
        )
        .ok()
        .flatten()
    }
}

/// 经 Android 离屏 WebView `WebGrabEngine` + `GoogleLensUploader` 抓取 SPA 页面与上传本地图片识图。
pub struct AndroidWebGrabBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidWebGrabBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }

    pub fn is_available(dispatcher: &dyn AndroidBridgeDispatcher) -> bool {
        call_bridge_sync::<bool>(dispatcher, "webgrab", "available", "{}").unwrap_or(false)
    }
}

#[async_trait]
impl WebGrabBackend for AndroidWebGrabBridge {
    async fn fetch_page(&self, url: &str, format: &str) -> Result<String, String> {
        let validated = mio_tools::validate_http_url(url, "url")?;
        call_bridge(
            &self.dispatcher,
            "webgrab",
            "fetch_page",
            json!({ "url": validated, "format": format }),
        )
        .await
    }

    async fn google_lens_upload(&self, image_bytes: &[u8]) -> Result<String, String> {
        let b64 = base64::engine::general_purpose::STANDARD.encode(image_bytes);
        call_bridge(
            &self.dispatcher,
            "webgrab",
            "google_lens_upload",
            json!({ "imageBase64": b64 }),
        )
        .await
    }
}

/// 经 Android `AutomationWakeupScheduler`（`AlarmManager` + 持久化 `JobScheduler`）调度 Doze 穿透唤醒。
pub struct AndroidWakeupBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidWakeupBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }

    pub fn is_available(dispatcher: &dyn AndroidBridgeDispatcher) -> bool {
        call_bridge_sync::<bool>(dispatcher, "system", "wakeup_available", "{}").unwrap_or(false)
    }
}

impl WakeupSchedulerBackend for AndroidWakeupBridge {
    fn schedule_wakeup(&self, next_fire_at_ms: Option<i64>) {
        let payload = json!({ "nextFireAtMs": next_fire_at_ms }).to_string();
        let _ = call_bridge_sync::<bool>(
            self.dispatcher.as_ref(),
            "system",
            "schedule_wakeup",
            &payload,
        );
    }
}

/// 经 Android `MioDaemonService` 实时同步本机瞬态活跃 AI 回合、子代理与后台作业计数。
pub struct AndroidKeepAliveBridge {
    dispatcher: Arc<dyn AndroidBridgeDispatcher>,
}

impl AndroidKeepAliveBridge {
    pub fn new(dispatcher: Arc<dyn AndroidBridgeDispatcher>) -> Self {
        Self { dispatcher }
    }

    pub fn is_available(dispatcher: &dyn AndroidBridgeDispatcher) -> bool {
        call_bridge_sync::<bool>(dispatcher, "system", "keepalive_available", "{}")
            .unwrap_or(false)
    }
}

impl HostKeepAliveBackend for AndroidKeepAliveBridge {
    fn update_workload(&self, workload: HostWorkloadSnapshot) {
        let payload = json!({
            "activeTurns": workload.active_turns,
            "activeSubagents": workload.active_subagents,
            "activeBackgroundJobs": workload.active_background_jobs,
        })
        .to_string();
        let _ = call_bridge_sync::<bool>(
            self.dispatcher.as_ref(),
            "system",
            "update_workload",
            &payload,
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};

    struct CountingDispatcher(AtomicUsize);
    impl AndroidBridgeDispatcher for CountingDispatcher {
        fn call(&self, _domain: &str, _op: &str, _payload_json: &str) -> Result<String, String> {
            self.0.fetch_add(1, Ordering::SeqCst);
            Ok(json!({ "ok": true, "data": "ok" }).to_string())
        }
    }

    #[tokio::test]
    async fn webgrab_bridge_rejects_non_http_urls_before_jni() {
        let host = Arc::new(CountingDispatcher(AtomicUsize::new(0)));
        let bridge = AndroidWebGrabBridge::new(host.clone());
        for bad in [
            "",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "content://com.android.contacts/data",
            "https://example.com/\0bad",
        ] {
            assert!(bridge.fetch_page(bad, "markdown").await.is_err());
        }
        assert_eq!(host.0.load(Ordering::SeqCst), 0);
        assert!(bridge
            .fetch_page("https://example.com/docs", "markdown")
            .await
            .is_ok());
        assert_eq!(host.0.load(Ordering::SeqCst), 1);
    }

    #[test]
    fn keepalive_bridge_probes_availability_and_sends_exact_workload_json() {
        use std::sync::Mutex;

        struct RecordingHost {
            available: bool,
            calls: Mutex<Vec<(String, String, serde_json::Value)>>,
        }
        impl AndroidBridgeDispatcher for RecordingHost {
            fn call(&self, domain: &str, op: &str, payload_json: &str) -> Result<String, String> {
                let parsed =
                    serde_json::from_str::<serde_json::Value>(payload_json).unwrap_or_default();
                self.calls
                    .lock()
                    .unwrap()
                    .push((domain.into(), op.into(), parsed));
                let data = match (domain, op) {
                    ("device", "capabilities") => json!({ "headless": true }),
                    ("container", "capabilities") => json!([]),
                    ("system", "keepalive_available") => json!(self.available),
                    ("system", "update_workload") => json!(true),
                    _ => json!(false),
                };
                Ok(json!({ "ok": true, "data": data }).to_string())
            }
        }

        let off_host = Arc::new(RecordingHost {
            available: false,
            calls: Mutex::new(Vec::new()),
        });
        assert!(!AndroidKeepAliveBridge::is_available(off_host.as_ref()));
        assert!(crate::android_adapters(off_host).host_keepalive.is_none());

        let on_host = Arc::new(RecordingHost {
            available: true,
            calls: Mutex::new(Vec::new()),
        });
        let adapters = crate::android_adapters(on_host.clone());
        let ka = adapters
            .host_keepalive
            .as_ref()
            .expect("host_keepalive must be injected when keepalive_available is true");
        ka.update_workload(HostWorkloadSnapshot {
            active_turns: 2,
            active_subagents: 3,
            active_background_jobs: 1,
        });

        let recorded = on_host.calls.lock().unwrap();
        let update_call = recorded
            .iter()
            .find(|(d, o, _)| d == "system" && o == "update_workload")
            .expect("expected system/update_workload call");
        assert_eq!(
            update_call.2,
            json!({
                "activeTurns": 2,
                "activeSubagents": 3,
                "activeBackgroundJobs": 1,
            })
        );
    }
}
