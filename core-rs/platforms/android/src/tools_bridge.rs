//! Android 平台工具扩展插头：`HostMediaCodecBackend`、`WebGrabBackend`、`WakeupSchedulerBackend`。

use crate::{call_bridge, call_bridge_sync, AndroidBridgeDispatcher};
use async_trait::async_trait;
use base64::Engine;
use mio_tools::{HostMediaCodecBackend, VideoInspection, WakeupSchedulerBackend, WebGrabBackend};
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
        call_bridge(
            &self.dispatcher,
            "webgrab",
            "fetch_page",
            json!({ "url": url, "format": format }),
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
