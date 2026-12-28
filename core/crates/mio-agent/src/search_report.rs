//! 原生联网搜索报告规范化与多帧合并（从 `stream_applier.rs` 抽离，双核 1:1 线协议对齐）。

use serde_json::{Map, Value};

pub(crate) fn canonicalize_search_report(val: &mut Value) {
    let Some(obj) = val.as_object_mut() else {
        return;
    };
    if !obj.contains_key("channel") {
        let provider = obj
            .get("provider")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        let channel = match provider.as_str() {
            "claude" | "anthropic" => "CLAUDE",
            "gemini" | "google" => "GEMINI",
            _ => "OPENAI",
        };
        obj.insert("channel".to_string(), Value::String(channel.to_string()));
    }
    if !obj.contains_key("used") {
        obj.insert("used".to_string(), Value::Bool(true));
    }
    let status = obj
        .get("status")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    if !status.is_empty() || !obj.contains_key("running") {
        let running = status == "searching" || status == "running";
        obj.insert("running".to_string(), Value::Bool(running));
    }
    // 同步 sources → canonical citations，确保 Kotlin `NativeSearchReport` 与桌面端均可零损耗解析。
    if let Some(sources) = obj.get("sources").and_then(|v| v.as_array()).cloned() {
        let citations: Vec<Value> = sources
            .iter()
            .filter_map(|item| {
                let url = item.get("url").and_then(|v| v.as_str()).unwrap_or("").trim();
                let title = item
                    .get("title")
                    .and_then(|v| v.as_str())
                    .unwrap_or(url)
                    .trim();
                if url.is_empty() && title.is_empty() {
                    return None;
                }
                let mut m = Map::new();
                m.insert("url".to_string(), Value::String(url.to_string()));
                m.insert(
                    "title".to_string(),
                    Value::String(if title.is_empty() { url } else { title }.to_string()),
                );
                if let Some(q) = item.get("quote").and_then(|v| v.as_str()) {
                    m.insert("quote".to_string(), Value::String(q.to_string()));
                }
                Some(Value::Object(m))
            })
            .collect();
        obj.insert("citations".to_string(), Value::Array(citations));
    } else if !obj.contains_key("citations") {
        obj.insert("citations".to_string(), Value::Array(Vec::new()));
    }
}

pub(crate) fn merge_search_reports(dst: &mut Value, src: &Value) {
    let (Some(d), Some(s)) = (dst.as_object_mut(), src.as_object()) else {
        return;
    };
    if let Some(st) = s.get("status").and_then(|v| v.as_str()) {
        d.insert("status".to_string(), Value::String(st.to_string()));
    }
    if let Some(in_q) = s.get("queries").and_then(|v| v.as_array()) {
        let entry = d
            .entry("queries".to_string())
            .or_insert_with(|| Value::Array(Vec::new()));
        if let Some(arr) = entry.as_array_mut() {
            for q in in_q {
                if !arr.contains(q) {
                    arr.push(q.clone());
                }
            }
        }
    }
    if let Some(in_src) = s.get("sources").and_then(|v| v.as_array()) {
        let entry = d
            .entry("sources".to_string())
            .or_insert_with(|| Value::Array(Vec::new()));
        if let Some(arr) = entry.as_array_mut() {
            for item in in_src {
                let url = item.get("url").and_then(|v| v.as_str()).unwrap_or("");
                let dup = !url.is_empty()
                    && arr
                        .iter()
                        .any(|e| e.get("url").and_then(|v| v.as_str()) == Some(url));
                if !dup {
                    arr.push(item.clone());
                }
            }
        }
    }
}
