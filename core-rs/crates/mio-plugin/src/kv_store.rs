//! 按 `pluginId` 严格隔离的持久化 KV 存储（强制 `validate_plugin_id` 防目录穿越、单插件 512 KiB 总限额、原子落盘）。

use crate::store_fs::validate_plugin_id;
use std::collections::BTreeMap;
use std::fs;
use std::path::PathBuf;
use std::sync::Mutex;

pub const MAX_KV_TOTAL_BYTES: usize = 512 * 1024;

/// 按 `pluginId` 严格隔离的持久化 KV 存储（单插件 512 KiB 总限额，原子落盘）。
pub struct PluginKvStore {
    data_root: PathBuf,
    lock: Mutex<()>,
}

impl PluginKvStore {
    pub fn open(data_root: impl Into<PathBuf>) -> Self {
        let data_root = data_root.into();
        let _ = fs::create_dir_all(&data_root);
        Self {
            data_root,
            lock: Mutex::new(()),
        }
    }

    fn kv_path(&self, plugin_id: &str) -> Result<PathBuf, String> {
        validate_plugin_id(plugin_id)?;
        Ok(self.data_root.join(plugin_id).join("kv.json"))
    }

    fn load_map(&self, plugin_id: &str) -> BTreeMap<String, String> {
        let Ok(p) = self.kv_path(plugin_id) else {
            return BTreeMap::new();
        };
        fs::read_to_string(&p)
            .ok()
            .and_then(|raw| serde_json::from_str(&raw).ok())
            .unwrap_or_default()
    }

    fn save_map(&self, plugin_id: &str, map: &BTreeMap<String, String>) -> Result<(), String> {
        let p = self.kv_path(plugin_id)?;
        let encoded = serde_json::to_string(map).map_err(|e| e.to_string())?;
        if encoded.len() > MAX_KV_TOTAL_BYTES {
            return Err(format!(
                "插件 KV 存储超出上限（{} > {} 字节）",
                encoded.len(),
                MAX_KV_TOTAL_BYTES
            ));
        }
        if let Some(parent) = p.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let tmp = p.with_extension("json.tmp");
        fs::write(&tmp, encoded.as_bytes()).map_err(|e| e.to_string())?;
        fs::rename(&tmp, &p).map_err(|e| e.to_string())
    }

    pub fn get(&self, plugin_id: &str, key: &str) -> Option<String> {
        validate_plugin_id(plugin_id).ok()?;
        let _g = self.lock.lock().ok()?;
        self.load_map(plugin_id).get(key).cloned()
    }

    pub fn set(&self, plugin_id: &str, key: &str, value: &str) -> Result<(), String> {
        validate_plugin_id(plugin_id)?;
        let _g = self.lock.lock().map_err(|_| "kv lock poisoned".to_string())?;
        let mut map = self.load_map(plugin_id);
        map.insert(key.to_string(), value.to_string());
        self.save_map(plugin_id, &map)
    }

    pub fn remove(&self, plugin_id: &str, key: &str) -> Result<(), String> {
        validate_plugin_id(plugin_id)?;
        let _g = self.lock.lock().map_err(|_| "kv lock poisoned".to_string())?;
        let mut map = self.load_map(plugin_id);
        map.remove(key);
        self.save_map(plugin_id, &map)
    }

    pub fn keys(&self, plugin_id: &str) -> Vec<String> {
        if validate_plugin_id(plugin_id).is_err() {
            return Vec::new();
        }
        let Ok(_g) = self.lock.lock() else {
            return Vec::new();
        };
        self.load_map(plugin_id).keys().cloned().collect()
    }
}
