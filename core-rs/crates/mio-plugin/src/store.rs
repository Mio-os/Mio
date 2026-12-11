use crate::manifest::{classify_risk, validate_manifest};
use mio_model::{InstalledPluginDto, PluginManifest, StagedPluginDto};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::io::{Cursor, Read};
use std::path::{Component, Path, PathBuf};
use std::sync::Mutex;
use uuid::Uuid;
use zip::ZipArchive;

/// 插件持久化仓库：管理 `<root>/<plugin_id>/`、暂存目录、三档安装围栏、启停态与每插件私有配置。
pub struct PluginStore {
    root: PathBuf,
    staging_root: PathBuf,
    data_root: PathBuf,
    state_lock: Mutex<HashMap<String, bool>>,
}

impl PluginStore {
    pub fn open(root: impl Into<PathBuf>) -> Self {
        let root = root.into();
        let staging_root = root.join(".staging");
        let data_root = root.join(".data");
        let _ = fs::create_dir_all(&root);
        let _ = fs::create_dir_all(&staging_root);
        let _ = fs::create_dir_all(&data_root);

        let enabled_map = load_enabled_map(&root.join("enabled.json"));
        Self {
            root,
            staging_root,
            data_root,
            state_lock: Mutex::new(enabled_map),
        }
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    /// 列出所有已安装插件及其三档风险报告与启用态。
    pub fn list(&self) -> Vec<InstalledPluginDto> {
        let Ok(rd) = fs::read_dir(&self.root) else {
            return Vec::new();
        };
        let enabled_map = self.state_lock.lock().expect("plugin lock poisoned").clone();
        let mut out = Vec::new();
        for entry in rd.flatten() {
            let dir = entry.path();
            let name = entry.file_name().to_string_lossy().to_string();
            if !dir.is_dir() || name.starts_with('.') {
                continue;
            }
            if let Ok(manifest) = read_manifest_from_dir(&dir) {
                let risk = classify_risk(&manifest);
                let enabled = *enabled_map.get(&manifest.id).unwrap_or(&true);
                out.push(InstalledPluginDto {
                    manifest,
                    enabled,
                    dir_path: dir.to_string_lossy().to_string(),
                    risk,
                });
            }
        }
        out.sort_by(|a, b| a.manifest.id.cmp(&b.manifest.id));
        out
    }

    /// 预检解包 ZIP 插件至暂存目录（严防 Zip-Slip，解析清单并返回三档风险报告供前端确认）。
    pub fn stage_zip(&self, zip_bytes: &[u8]) -> Result<StagedPluginDto, String> {
        let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
            .map_err(|e| format!("无效的插件 ZIP 包：{e}"))?;
        let stage_dir = self.staging_root.join(Uuid::new_v4().to_string());
        fs::create_dir_all(&stage_dir).map_err(|e| e.to_string())?;

        for i in 0..archive.len() {
            let mut file = archive.by_index(i).map_err(|e| e.to_string())?;
            let rel = file.name().to_string();
            let dest = safe_join(&stage_dir, &rel)?;
            if file.is_dir() {
                fs::create_dir_all(&dest).map_err(|e| e.to_string())?;
            } else {
                if let Some(parent) = dest.parent() {
                    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                let mut buf = Vec::new();
                file.read_to_end(&mut buf).map_err(|e| e.to_string())?;
                fs::write(&dest, &buf).map_err(|e| e.to_string())?;
            }
        }

        let manifest = match read_manifest_from_dir(&stage_dir) {
            Ok(m) => m,
            Err(e) => {
                let _ = fs::remove_dir_all(&stage_dir);
                return Err(e);
            }
        };
        if let Err(e) = validate_manifest(&manifest) {
            let _ = fs::remove_dir_all(&stage_dir);
            return Err(e);
        }
        let risk = classify_risk(&manifest);
        Ok(StagedPluginDto {
            manifest,
            staging_path: stage_dir.to_string_lossy().to_string(),
            risk,
        })
    }

    /// 执行安装：强制检查三档围栏（三级高敏未显式确认必拒）+ 工具名冲突校验。
    pub fn install_from_staging(
        &self,
        staging_path: &Path,
        confirm_high_risk: bool,
        existing_tool_names: &HashSet<String>,
        remove_source: bool,
    ) -> Result<InstalledPluginDto, String> {
        let manifest = read_manifest_from_dir(staging_path)?;
        validate_manifest(&manifest)?;
        let risk = classify_risk(&manifest);

        if risk.requires_second_confirm && !confirm_high_risk {
            return Err(format!(
                "插件「{}」申请了三级高敏权限（{}），必须显式二次确认（confirmHighRisk=true）后方可安装。",
                manifest.name,
                risk.warnings.join("；")
            ));
        }

        for tool in &manifest.tools {
            if existing_tool_names.contains(&tool.name) {
                return Err(format!("工具名冲突：内置或其他插件已注册「{}」。", tool.name));
            }
        }

        let target_dir = self.root.join(&manifest.id);
        if target_dir.exists() {
            fs::remove_dir_all(&target_dir).map_err(|e| e.to_string())?;
        }
        copy_dir_recursive(staging_path, &target_dir)?;
        if remove_source {
            let _ = fs::remove_dir_all(staging_path);
        }

        {
            let mut guard = self.state_lock.lock().expect("plugin lock poisoned");
            guard.insert(manifest.id.clone(), true);
            save_enabled_map(&self.root.join("enabled.json"), &guard);
        }

        Ok(InstalledPluginDto {
            manifest,
            enabled: true,
            dir_path: target_dir.to_string_lossy().to_string(),
            risk,
        })
    }

    pub fn set_enabled(&self, id: &str, enabled: bool) -> bool {
        if !self.root.join(id).is_dir() {
            return false;
        }
        let mut guard = self.state_lock.lock().expect("plugin lock poisoned");
        guard.insert(id.to_string(), enabled);
        save_enabled_map(&self.root.join("enabled.json"), &guard);
        true
    }

    pub fn uninstall(&self, id: &str) -> Result<bool, String> {
        if id.trim().is_empty() || id.contains('/') || id.contains('\\') || id.contains("..") {
            return Err("非法插件 ID".to_string());
        }
        let dir = self.root.join(id);
        let existed = dir.exists();
        if existed {
            fs::remove_dir_all(&dir).map_err(|e| e.to_string())?;
        }
        let data_dir = self.data_root.join(id);
        if data_dir.exists() {
            let _ = fs::remove_dir_all(&data_dir);
        }
        let mut guard = self.state_lock.lock().expect("plugin lock poisoned");
        guard.remove(id);
        save_enabled_map(&self.root.join("enabled.json"), &guard);
        Ok(existed)
    }

    pub fn config_values(&self, id: &str) -> HashMap<String, String> {
        let path = self.data_root.join(id).join("config.json");
        fs::read_to_string(path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default()
    }

    pub fn set_config_value(&self, id: &str, key: &str, value: String) -> Result<(), String> {
        let dir = self.data_root.join(id);
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let mut map = self.config_values(id);
        map.insert(key.to_string(), value);
        let json = serde_json::to_string_pretty(&map).map_err(|e| e.to_string())?;
        fs::write(dir.join("config.json"), json).map_err(|e| e.to_string())
    }

    /// 安全读取插件独立 UI 静态资源（禁止目录穿越，自动识别 HTML/JS/CSS/SVG/PNG/JSON MIME）。
    pub fn read_ui_asset(&self, id: &str, rel_path: &str) -> Result<(Vec<u8>, &'static str), String> {
        let plugin_dir = self.root.join(id);
        if !plugin_dir.is_dir() {
            return Err(format!("插件 '{id}' 不存在。"));
        }
        let clean = rel_path.trim().trim_start_matches('/');
        let rel = if clean.is_empty() { "ui/index.html" } else { clean };
        let candidate = safe_join(&plugin_dir, rel)?;
        let target = if candidate.is_file() {
            candidate
        } else {
            let under_ui = safe_join(&plugin_dir.join("ui"), rel)?;
            if under_ui.is_file() {
                under_ui
            } else {
                return Err(format!("插件静态资源不存在：{rel}"));
            }
        };
        let bytes = fs::read(&target).map_err(|e| e.to_string())?;
        let mime = match target
            .extension()
            .and_then(|e| e.to_str())
            .unwrap_or("")
            .to_ascii_lowercase()
            .as_str()
        {
            "html" | "htm" => "text/html; charset=utf-8",
            "js" | "mjs" => "application/javascript; charset=utf-8",
            "css" => "text/css; charset=utf-8",
            "json" => "application/json; charset=utf-8",
            "svg" => "image/svg+xml",
            "png" => "image/png",
            "jpg" | "jpeg" => "image/jpeg",
            "webp" => "image/webp",
            _ => "application/octet-stream",
        };
        Ok((bytes, mime))
    }
}

fn read_manifest_from_dir(dir: &Path) -> Result<PluginManifest, String> {
    let raw = fs::read_to_string(dir.join("manifest.json"))
        .map_err(|_| "插件包缺少 manifest.json。".to_string())?;
    serde_json::from_str(&raw).map_err(|e| format!("manifest.json 解析失败：{e}"))
}

fn load_enabled_map(path: &Path) -> HashMap<String, bool> {
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_enabled_map(path: &Path, map: &HashMap<String, bool>) {
    if let Ok(text) = serde_json::to_string_pretty(map) {
        let _ = fs::write(path, text);
    }
}

fn safe_join(root: &Path, rel: &str) -> Result<PathBuf, String> {
    let p = Path::new(rel);
    if p.is_absolute() {
        return Err(format!("插件包包含非法绝对路径：{rel}"));
    }
    let mut out = root.to_path_buf();
    for comp in p.components() {
        match comp {
            Component::Normal(seg) => out.push(seg),
            Component::CurDir => {}
            _ => return Err(format!("插件包包含非法目录穿越：{rel}")),
        }
    }
    Ok(out)
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<(), String> {
    fs::create_dir_all(dst).map_err(|e| e.to_string())?;
    let rd = fs::read_dir(src).map_err(|e| e.to_string())?;
    for entry in rd.flatten() {
        let from = entry.path();
        let to = dst.join(entry.file_name());
        if from.is_dir() {
            copy_dir_recursive(&from, &to)?;
        } else {
            fs::copy(&from, &to).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}
