use crate::agent_plugin::{normalize_extracted_plugin_dir, read_agent_plugin_from_dir};
use crate::manifest::{classify_risk, validate_manifest};
use mio_model::{
    BrokenPluginDto, DevPluginDto, InstalledPluginDto, McpServer, PluginListResponseDto,
    PluginRuntimeStatusDto, StagedPluginDto, MIO_PLUGIN_NAMESPACE,
};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs;
use std::io::{Cursor, Read};
use std::path::{Component, Path, PathBuf};
use std::sync::{Arc, Mutex};
use uuid::Uuid;
use zip::ZipArchive;

type PluginRuntimeHook = Arc<dyn Fn(&str) + Send + Sync>;

/// 插件持久化仓库：管理 `<root>/<plugin_id>/`、暂存目录、三档安装围栏、启停态与每插件私有配置（1:1 对齐 JVM `OpsAndPluginRoutes.kt`）。
pub struct PluginStore {
    root: PathBuf,
    staging_root: PathBuf,
    data_root: PathBuf,
    state_lock: Mutex<HashMap<String, bool>>,
    ui_state_lock: Mutex<HashMap<String, bool>>,
    runtime_lock: Mutex<HashMap<String, PluginRuntimeStatusDto>>,
    runtime_hook: Mutex<Option<PluginRuntimeHook>>,
    config_lock: Mutex<()>,
}

impl PluginStore {
    pub fn open(root: impl Into<PathBuf>) -> Self {
        let root = root.into();
        let staging_root = root.join(".staging");
        let data_root = root.join(".data");
        let _ = fs::create_dir_all(&root);
        let _ = fs::create_dir_all(&staging_root);
        let _ = fs::create_dir_all(&data_root);

        let enabled_map = load_bool_map(&root.join("enabled.json"));
        let ui_enabled_map = load_bool_map(&root.join("ui_enabled.json"));
        Self {
            root,
            staging_root,
            data_root,
            state_lock: Mutex::new(enabled_map),
            ui_state_lock: Mutex::new(ui_enabled_map),
            runtime_lock: Mutex::new(HashMap::new()),
            runtime_hook: Mutex::new(None),
            config_lock: Mutex::new(()),
        }
    }

    pub fn set_runtime_change_hook(&self, cb: PluginRuntimeHook) {
        if let Ok(mut g) = self.runtime_hook.lock() {
            *g = Some(cb);
        }
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    /// 列出全部已安装插件与损坏插件（对齐 JVM `PluginListResponseDto { plugins, broken }`）。
    pub fn list_response(&self) -> PluginListResponseDto {
        let Ok(rd) = fs::read_dir(&self.root) else {
            return PluginListResponseDto::default();
        };
        let enabled_map = self.state_lock.lock().expect("plugin lock poisoned").clone();
        let ui_enabled_map = self.ui_state_lock.lock().expect("plugin ui lock poisoned").clone();
        let mut plugins = Vec::new();
        let mut broken = Vec::new();

        for entry in rd.flatten() {
            let dir = entry.path();
            let name = entry.file_name().to_string_lossy().to_string();
            if !dir.is_dir() || name.starts_with('.') {
                continue;
            }
            match read_agent_plugin_from_dir(&dir) {
                Ok((manifest, manifest_json)) => {
                    let risk = classify_risk(&manifest);
                    let enabled = *enabled_map.get(&manifest.id).unwrap_or(&true);
                    let ui_enabled = *ui_enabled_map.get(&manifest.id).unwrap_or(&true);
                    let script = if manifest.entry.trim().is_empty() {
                        String::new()
                    } else {
                        fs::read_to_string(dir.join(&manifest.entry)).unwrap_or_default()
                    };
                    let skill_names = scan_plugin_skills(&dir);
                    plugins.push(InstalledPluginDto {
                        manifest_json,
                        script,
                        enabled,
                        dir_path: dir.to_string_lossy().to_string(),
                        skill_names,
                        ui_enabled,
                        manifest: Some(manifest),
                        risk: Some(risk),
                    });
                }
                Err(reason) => {
                    broken.push(BrokenPluginDto {
                        id: name,
                        dir_path: dir.to_string_lossy().to_string(),
                        reason,
                    });
                }
            }
        }
        plugins.sort_by(|a, b| {
            let ida = a.manifest.as_ref().map(|m| m.id.as_str()).unwrap_or("");
            let idb = b.manifest.as_ref().map(|m| m.id.as_str()).unwrap_or("");
            ida.cmp(idb)
        });
        broken.sort_by(|a, b| a.id.cmp(&b.id));
        PluginListResponseDto { plugins, broken }
    }

    pub fn list(&self) -> Vec<InstalledPluginDto> {
        self.list_response().plugins
    }

    pub fn record_runtime_activity(
        &self,
        plugin_id: &str,
        state: &str,
        detail: impl Into<String>,
        now_ms: i64,
    ) {
        let mut guard = self
            .runtime_lock
            .lock()
            .expect("plugin runtime lock poisoned");
        guard.insert(
            plugin_id.to_string(),
            PluginRuntimeStatusDto {
                plugin_id: plugin_id.to_string(),
                state: state.to_string(),
                detail: detail.into(),
                last_activity_at: now_ms,
            },
        );
        drop(guard);
        let cb = self.runtime_hook.lock().ok().and_then(|g| g.clone());
        if let Some(cb) = cb {
            cb(plugin_id);
        }
    }

    pub fn runtime_statuses(&self) -> BTreeMap<String, PluginRuntimeStatusDto> {
        let tracked = self
            .runtime_lock
            .lock()
            .expect("plugin runtime lock poisoned")
            .clone();
        let mut map = BTreeMap::new();
        for p in self.list() {
            let pid = p
                .manifest
                .as_ref()
                .map(|m| m.id.clone())
                .unwrap_or_default();
            if pid.is_empty() {
                continue;
            }
            let status = if !p.enabled {
                PluginRuntimeStatusDto {
                    plugin_id: pid.clone(),
                    state: "DISABLED".to_string(),
                    detail: String::new(),
                    last_activity_at: tracked.get(&pid).map(|t| t.last_activity_at).unwrap_or(0),
                }
            } else {
                tracked
                    .get(&pid)
                    .cloned()
                    .unwrap_or_else(|| PluginRuntimeStatusDto {
                        plugin_id: pid.clone(),
                        state: "IDLE".to_string(),
                        detail: String::new(),
                        last_activity_at: 0,
                    })
            };
            map.insert(pid, status);
        }
        map
    }

    pub fn scan_dev_plugins(&self) -> Vec<DevPluginDto> {
        self.scan_dev_plugins_in(&[])
    }

    /// 扫描工作区 `plugins/` 子目录下的本地开发插件（符合 Agent Plugins 1.0.0 `plugin.json` 规范）。
    pub fn scan_dev_plugins_in(&self, env_roots: &[(String, PathBuf)]) -> Vec<DevPluginDto> {
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        for (env_name, root) in env_roots {
            let plugins_dir = root.join("plugins");
            let Ok(rd) = fs::read_dir(&plugins_dir) else {
                continue;
            };
            for entry in rd.flatten() {
                let dir = entry.path();
                let name = entry.file_name().to_string_lossy().to_string();
                if !dir.is_dir() || name.starts_with('.') {
                    continue;
                }
                let canon = fs::canonicalize(&dir).unwrap_or(dir);
                if !seen.insert(canon.clone()) {
                    continue;
                }
                if let Ok((manifest, manifest_json)) = read_agent_plugin_from_dir(&canon) {
                    if validate_manifest(&manifest).is_ok() {
                        let skill_names = scan_plugin_skills(&canon);
                        out.push(DevPluginDto {
                            manifest_json,
                            dir_path: canon.to_string_lossy().to_string(),
                            env_name: env_name.clone(),
                            skill_names,
                        });
                    }
                }
            }
        }
        out.sort_by(|a, b| a.dir_path.cmp(&b.dir_path));
        out
    }

    /// 汇总全部已启用 Agent Plugin 通过 `mcp.json` 声明的 MCP 服务器（自动并入内核 MCP 运行时）。
    pub fn enabled_plugin_mcp_servers(&self) -> Vec<McpServer> {
        let mut out = Vec::new();
        for p in self.list() {
            if !p.enabled {
                continue;
            }
            if let Some(m) = p.manifest {
                out.extend(m.mcp_servers);
            }
        }
        out
    }

    /// 汇总全部已启用 Agent Plugin 自带 `skills/<name>/` 目录，返回 `(plugin_id, skill_name, skill_dir)`。
    pub fn enabled_plugin_skill_dirs(&self) -> Vec<(String, String, PathBuf)> {
        let mut out = Vec::new();
        for p in self.list() {
            if !p.enabled {
                continue;
            }
            let Some(m) = p.manifest else {
                continue;
            };
            let skills_root = Path::new(&p.dir_path).join("skills");
            for skill_name in p.skill_names {
                let sdir = skills_root.join(&skill_name);
                if sdir.is_dir() {
                    out.push((m.id.clone(), skill_name, sdir));
                }
            }
        }
        out
    }

    /// 预检解包 ZIP 插件至暂存目录（严防 Zip-Slip、符号链接与 Zip-Bomb，解析清单并返回三档风险报告供前端确认）。
    pub fn stage_zip(&self, zip_bytes: &[u8]) -> Result<StagedPluginDto, String> {
        const MAX_PLUGIN_ZIP_BYTES: usize = 32 * 1024 * 1024;
        const MAX_PLUGIN_ENTRIES: usize = 1000;
        const MAX_PLUGIN_SINGLE_FILE_BYTES: u64 = 16 * 1024 * 1024;
        const MAX_PLUGIN_TOTAL_UNCOMPRESSED_BYTES: u64 = 64 * 1024 * 1024;

        if zip_bytes.len() > MAX_PLUGIN_ZIP_BYTES {
            return Err(format!(
                "插件 ZIP 包体积超限（上限 {} MiB）",
                MAX_PLUGIN_ZIP_BYTES / (1024 * 1024)
            ));
        }
        let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
            .map_err(|e| format!("无效的插件 ZIP 包：{e}"))?;
        if archive.len() > MAX_PLUGIN_ENTRIES {
            return Err(format!(
                "插件 ZIP 条目数超限（{} > 上限 {MAX_PLUGIN_ENTRIES}）",
                archive.len()
            ));
        }
        let stage_dir = self.staging_root.join(Uuid::new_v4().to_string());
        fs::create_dir_all(&stage_dir).map_err(|e| e.to_string())?;

        let extract_res = (|| -> Result<(), String> {
            let mut total_uncompressed: u64 = 0;
            for i in 0..archive.len() {
                let file = archive.by_index(i).map_err(|e| e.to_string())?;
                let rel = file
                    .name()
                    .map_err(|e| format!("读取插件 ZIP 条目名称失败：{e}"))?
                    .into_owned();
                if file.is_symlink()
                    || file
                        .unix_mode()
                        .is_some_and(|m| (m & 0o170000) == 0o120000)
                {
                    return Err(format!("安全拦截：插件 ZIP 禁止包含符号链接条目 '{rel}'"));
                }
                let dest = safe_join(&stage_dir, &rel)?;
                if file.is_dir() {
                    fs::create_dir_all(&dest).map_err(|e| e.to_string())?;
                } else {
                    if file.size() > MAX_PLUGIN_SINGLE_FILE_BYTES {
                        return Err(format!(
                            "插件 ZIP 单文件 '{rel}' 超出大小上限（{} MiB）",
                            MAX_PLUGIN_SINGLE_FILE_BYTES / (1024 * 1024)
                        ));
                    }
                    if let Some(parent) = dest.parent() {
                        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                    }
                    let remaining = MAX_PLUGIN_TOTAL_UNCOMPRESSED_BYTES
                        .saturating_sub(total_uncompressed);
                    let limit = remaining.min(MAX_PLUGIN_SINGLE_FILE_BYTES);
                    let mut buf = Vec::new();
                    let read_n = file
                        .take(limit.saturating_add(1))
                        .read_to_end(&mut buf)
                        .map_err(|e| e.to_string())? as u64;
                    if read_n > limit {
                        return Err(format!(
                            "安全拦截：插件 ZIP 解压体积超限（疑似 Zip-Bomb，条目 '{rel}'）"
                        ));
                    }
                    total_uncompressed = total_uncompressed.saturating_add(read_n);
                    fs::write(&dest, &buf).map_err(|e| e.to_string())?;
                }
            }
            Ok(())
        })();
        if let Err(e) = extract_res.and_then(|()| normalize_extracted_plugin_dir(&stage_dir)) {
            let _ = fs::remove_dir_all(&stage_dir);
            return Err(e);
        }

        let (manifest, manifest_json) = match read_agent_plugin_from_dir(&stage_dir) {
            Ok(v) => v,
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
        let skill_names = scan_plugin_skills(&stage_dir);
        Ok(StagedPluginDto {
            manifest_json,
            staging_path: stage_dir.to_string_lossy().to_string(),
            keep_source: false,
            skill_names,
            manifest: Some(manifest),
            risk: Some(risk),
        })
    }

    pub fn cancel_staged(&self, staging_path: &Path) {
        if let (Ok(canon_root), Ok(canon_target)) = (
            fs::canonicalize(&self.staging_root),
            fs::canonicalize(staging_path),
        ) {
            if canon_target.starts_with(&canon_root) && canon_target != canon_root {
                let _ = fs::remove_dir_all(canon_target);
            }
        }
    }

    /// 执行安装：强制检查三档围栏（三级高敏权限必须显式 `confirm_high_risk == Some(true)`）+ 路径边界校验 + 工具名冲突校验。
    pub fn install_from_staging(
        &self,
        staging_path: &Path,
        confirm_high_risk: Option<bool>,
        existing_tool_names: &HashSet<String>,
        remove_source: bool,
    ) -> Result<InstalledPluginDto, String> {
        let canon_target = fs::canonicalize(staging_path)
            .map_err(|e| format!("暂存插件目录不可访问：{e}"))?;
        if remove_source {
            let canon_stage = fs::canonicalize(&self.staging_root)
                .map_err(|e| format!("暂存根目录不可访问：{e}"))?;
            if !canon_target.starts_with(&canon_stage) || canon_target == canon_stage {
                return Err("非法暂存路径：仅允许从插件暂存区安装。".to_string());
            }
        }
        let (manifest, manifest_json) = read_agent_plugin_from_dir(&canon_target)?;
        validate_manifest(&manifest)?;
        validate_plugin_id(&manifest.id)?;
        let risk = classify_risk(&manifest);

        if risk.requires_second_confirm && confirm_high_risk != Some(true) {
            return Err(format!(
                "插件「{}」申请了三级高敏权限（{}），必须显式二次确认（confirmHighRisk=true）后方可安装。",
                manifest.name,
                risk.warnings.join("；")
            ));
        }

        let target_dir = self.root.join(&manifest.id);
        // 升级覆盖同名插件时排除其自身既有工具名（对齐 JVM `PluginManager.kt`）
        let own_existing_tools: HashSet<String> = read_agent_plugin_from_dir(&target_dir)
            .ok()
            .map(|(old_m, _)| old_m.tools.into_iter().map(|t| t.name).collect())
            .unwrap_or_default();

        for tool in &manifest.tools {
            if existing_tool_names.contains(&tool.name) && !own_existing_tools.contains(&tool.name) {
                return Err(format!("工具名冲突：内置或其他插件已注册「{}」。", tool.name));
            }
        }

        // 先拷贝到同目录临时 .installing 目录，成功后再替换目标，杜绝源目标相同或拷贝半途失败时删毁插件
        let install_tmp = self.staging_root.join(format!(".install_{}", Uuid::new_v4()));
        if let Err(e) = copy_dir_recursive(&canon_target, &install_tmp) {
            let _ = fs::remove_dir_all(&install_tmp);
            return Err(e);
        }
        if target_dir.exists() {
            if let Err(e) = fs::remove_dir_all(&target_dir) {
                let _ = fs::remove_dir_all(&install_tmp);
                return Err(e.to_string());
            }
        }
        if let Err(e) = fs::rename(&install_tmp, &target_dir).or_else(|_| {
            copy_dir_recursive(&install_tmp, &target_dir)?;
            let _ = fs::remove_dir_all(&install_tmp);
            Ok::<(), String>(())
        }) {
            let _ = fs::remove_dir_all(&install_tmp);
            return Err(e);
        }
        if remove_source {
            // 仅允许清理 staging_root 下的暂存目录，严防任意宿主机路径被删
            self.cancel_staged(&canon_target);
        }

        {
            let mut guard = self.state_lock.lock().expect("plugin lock poisoned");
            guard.insert(manifest.id.clone(), true);
            save_bool_map(&self.root.join("enabled.json"), &guard);
        }
        let ui_enabled = {
            let uig = self.ui_state_lock.lock().expect("plugin ui lock poisoned");
            *uig.get(&manifest.id).unwrap_or(&true)
        };
        let script = if manifest.entry.trim().is_empty() {
            String::new()
        } else {
            fs::read_to_string(target_dir.join(&manifest.entry)).unwrap_or_default()
        };
        let skill_names = scan_plugin_skills(&target_dir);

        Ok(InstalledPluginDto {
            manifest_json,
            script,
            enabled: true,
            dir_path: target_dir.to_string_lossy().to_string(),
            skill_names,
            ui_enabled,
            manifest: Some(manifest),
            risk: Some(risk),
        })
    }

    pub fn set_enabled(&self, id: &str, enabled: bool) -> bool {
        if validate_plugin_id(id).is_err() || !self.root.join(id).is_dir() {
            return false;
        }
        let mut guard = self.state_lock.lock().expect("plugin lock poisoned");
        guard.insert(id.to_string(), enabled);
        save_bool_map(&self.root.join("enabled.json"), &guard);
        true
    }

    pub fn set_ui_enabled(&self, id: &str, enabled: bool) -> bool {
        if validate_plugin_id(id).is_err() || !self.root.join(id).is_dir() {
            return false;
        }
        let mut guard = self.ui_state_lock.lock().expect("plugin ui lock poisoned");
        guard.insert(id.to_string(), enabled);
        save_bool_map(&self.root.join("ui_enabled.json"), &guard);
        true
    }

    pub fn uninstall(&self, id: &str) -> Result<bool, String> {
        validate_plugin_id(id)?;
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
        save_bool_map(&self.root.join("enabled.json"), &guard);
        let mut uig = self.ui_state_lock.lock().expect("plugin ui lock poisoned");
        uig.remove(id);
        save_bool_map(&self.root.join("ui_enabled.json"), &uig);
        if let Ok(mut rt) = self.runtime_lock.lock() {
            rt.remove(id);
        }
        Ok(existed)
    }

    fn raw_config_values(&self, id: &str) -> HashMap<String, String> {
        let path = self.data_root.join(id).join("config.json");
        fs::read_to_string(path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default()
    }

    /// 读取插件生效配置（先铺入 `com.mine.mio/extension.json` 中 `settings[].default`，再覆盖用户持久化值）。
    pub fn config_values(&self, id: &str) -> HashMap<String, String> {
        if validate_plugin_id(id).is_err() {
            return HashMap::new();
        }
        let mut out = HashMap::new();
        if let Ok((manifest, _)) = read_agent_plugin_from_dir(&self.root.join(id)) {
            for item in manifest.settings {
                let Some(key) = item.get("key").and_then(|v| v.as_str()).map(str::trim) else {
                    continue;
                };
                if key.is_empty() {
                    continue;
                }
                if let Some(def_val) = item.get("default") {
                    let def_str = match def_val {
                        serde_json::Value::String(s) => s.clone(),
                        serde_json::Value::Null => continue,
                        other => other.to_string(),
                    };
                    out.insert(key.to_string(), def_str);
                }
            }
        }
        for (k, v) in self.raw_config_values(id) {
            out.insert(k, v);
        }
        out
    }

    pub fn set_config_value(&self, id: &str, key: &str, value: String) -> Result<(), String> {
        validate_plugin_id(id)?;
        if !self.root.join(id).is_dir() {
            return Err(format!("插件 '{id}' 不存在。"));
        }
        let _guard = self.config_lock.lock().expect("plugin config lock poisoned");
        let dir = self.data_root.join(id);
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let mut map = self.raw_config_values(id);
        map.insert(key.to_string(), value);
        let json = serde_json::to_string_pretty(&map).map_err(|e| e.to_string())?;
        fs::write(dir.join("config.json"), json).map_err(|e| e.to_string())
    }

    pub fn read_ui_asset(&self, id: &str, rel_path: &str) -> Result<(Vec<u8>, &'static str), String> {
        validate_plugin_id(id)?;
        let plugin_dir = self.root.join(id);
        if !plugin_dir.is_dir() {
            return Err(format!("插件 '{id}' 不存在。"));
        }
        let clean = rel_path.trim().trim_start_matches('/');
        let rel = if clean.is_empty() { "ui/index.html" } else { clean };
        let ns_dir = plugin_dir.join(MIO_PLUGIN_NAMESPACE);
        let candidates = [
            safe_join(&ns_dir, rel)?,
            safe_join(&ns_dir.join("ui"), rel)?,
            safe_join(&plugin_dir, rel)?,
            safe_join(&plugin_dir.join("ui"), rel)?,
        ];
        let Some(target) = candidates.into_iter().find(|p| p.is_file()) else {
            return Err(format!("插件静态资源不存在：{rel}"));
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

fn scan_plugin_skills(dir: &Path) -> Vec<String> {
    let skills_dir = dir.join("skills");
    let Ok(rd) = fs::read_dir(&skills_dir) else {
        return Vec::new();
    };
    let mut names = Vec::new();
    for entry in rd.flatten() {
        if entry.file_type().map(|t| t.is_dir()).unwrap_or(false) {
            names.push(entry.file_name().to_string_lossy().to_string());
        }
    }
    names.sort();
    names
}

fn load_bool_map(path: &Path) -> HashMap<String, bool> {
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_bool_map(path: &Path, map: &HashMap<String, bool>) {
    if let Ok(text) = serde_json::to_string_pretty(map) {
        let _ = fs::write(path, text);
    }
}

fn validate_plugin_id(id: &str) -> Result<(), String> {
    let t = id.trim();
    if t.is_empty()
        || t == "."
        || t == ".."
        || t.starts_with('.')
        || t.contains('/')
        || t.contains('\\')
        || t.contains("..")
        || t.contains(':')
        || t.contains('\0')
    {
        return Err("非法插件 ID".to_string());
    }
    Ok(())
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
