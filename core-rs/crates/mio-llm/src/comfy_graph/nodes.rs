//! ComfyUI 标准内置节点目录（1:1 对齐 JVM `ComfyNodes.kt`）。

use serde_json::{Map, Value};
use std::collections::HashMap;
use std::sync::LazyLock;

#[derive(Debug, Clone)]
pub struct NodeSpec {
    pub id: String,
    pub sockets: HashMap<String, String>,
    pub outputs: Vec<String>,
    pub defaults: Map<String, Value>,
    pub widget_order: Vec<String>,
}

fn spec(id: &str, ports: &str, out: &str, defaults_json: &str, order: &str) -> NodeSpec {
    let defaults = serde_json::from_str::<Value>(defaults_json)
        .ok()
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default();
    let sockets = ports
        .split_whitespace()
        .filter_map(|p| {
            let (k, v) = p.split_once(':')?;
            Some((k.to_string(), v.to_string()))
        })
        .collect();
    let outputs = out.split_whitespace().map(ToOwned::to_owned).collect();
    let widget_order = if order.trim().is_empty() {
        defaults.keys().cloned().collect()
    } else {
        order.split_whitespace().map(ToOwned::to_owned).collect()
    };
    NodeSpec {
        id: id.to_string(),
        sockets,
        outputs,
        defaults,
        widget_order,
    }
}

pub static COMFY_NODES: LazyLock<HashMap<String, NodeSpec>> = LazyLock::new(|| {
    let list = vec![
        spec("CheckpointLoaderSimple", "", "MODEL CLIP VAE", r#"{"ckpt_name":""}"#, ""),
        spec("CLIPTextEncode", "clip:CLIP", "CONDITIONING", r#"{"text":""}"#, ""),
        spec("EmptyLatentImage", "", "LATENT", r#"{"width":512,"height":512,"batch_size":1}"#, ""),
        spec(
            "KSampler",
            "model:MODEL positive:CONDITIONING negative:CONDITIONING latent_image:LATENT",
            "LATENT",
            r#"{"seed":1,"steps":20,"cfg":7,"sampler_name":"euler","scheduler":"normal","denoise":1.0}"#,
            "seed - steps cfg sampler_name scheduler denoise",
        ),
        spec("VAEDecode", "samples:LATENT vae:VAE", "IMAGE", "{}", ""),
        spec("SaveImage", "images:IMAGE", "", r#"{"filename_prefix":"Mio"}"#, ""),
        spec("LoadImage", "", "IMAGE MASK", r#"{"image":""}"#, "image -"),
        spec("VAEEncode", "pixels:IMAGE vae:VAE", "LATENT", "{}", ""),
        spec("UNETLoader", "", "MODEL", r#"{"unet_name":"","weight_dtype":"default"}"#, ""),
        spec("CLIPLoader", "", "CLIP", r#"{"clip_name":"","type":"wan","device":"default"}"#, ""),
        spec("VAELoader", "", "VAE", r#"{"vae_name":""}"#, ""),
        spec("ModelSamplingSD3", "model:MODEL", "MODEL", r#"{"shift":8.0}"#, ""),
        spec(
            "EmptyHunyuanLatentVideo",
            "",
            "LATENT",
            r#"{"width":512,"height":512,"length":33,"batch_size":1}"#,
            "",
        ),
        spec("CLIPVisionLoader", "", "CLIP_VISION", r#"{"clip_name":""}"#, ""),
        spec(
            "CLIPVisionEncode",
            "clip_vision:CLIP_VISION image:IMAGE",
            "CLIP_VISION_OUTPUT",
            r#"{"crop":"center"}"#,
            "",
        ),
        spec(
            "WanImageToVideo",
            "positive:CONDITIONING negative:CONDITIONING vae:VAE clip_vision_output:CLIP_VISION_OUTPUT start_image:IMAGE",
            "CONDITIONING CONDITIONING LATENT",
            r#"{"width":832,"height":480,"length":33,"batch_size":1}"#,
            "",
        ),
        spec(
            "CreateVideo",
            "images:IMAGE audio:AUDIO",
            "VIDEO",
            r#"{"fps":16}"#,
            "fps bit_depth color_space chroma_subsampling codec",
        ),
        spec(
            "SaveVideo",
            "video:VIDEO",
            "VIDEO",
            r#"{"filename_prefix":"video/Mio","format":"mp4","format.codec":"h264"}"#,
            "filename_prefix format format.codec format.codec.encoding format.codec.encoding.crf",
        ),
    ];
    list.into_iter().map(|s| (s.id.clone(), s)).collect()
});

pub fn json_text(obj: &Map<String, Value>, key: &str) -> Option<String> {
    match obj.get(key)? {
        Value::String(s) => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        Value::Bool(b) => Some(b.to_string()),
        _ => None,
    }
}

pub fn connection_val(id: &str, slot: i64) -> Value {
    Value::Array(vec![Value::String(id.to_string()), Value::Number(slot.into())])
}

pub fn link_source(val: &Value) -> Option<(String, i64)> {
    let arr = val.as_array()?;
    if arr.len() != 2 {
        return None;
    }
    let slot = arr[1].as_i64()?;
    let id = match &arr[0] {
        Value::String(s) => s.clone(),
        Value::Number(n) => n.to_string(),
        _ => return None,
    };
    Some((id, slot))
}
