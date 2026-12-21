use crate::agent_plugin::{normalize_extracted_plugin_dir, read_agent_plugin_from_dir};
use crate::manifest::{classify_risk, validate_manifest};
use crate::store_fs::{
    copy_dir_recursive, has_forbidden_plugin_data_segment, is_safe_local_fs_path, load_bool_map,
    plugin_ui_asset_mime, resolve_safe_ui_asset_target, safe_join, save_bool_map,
    scan_plugin_skills, validate_plugin_id,
};
use mio_model::{
    BrokenPluginDto, DevPluginDto, InstalledPluginDto, McpServer, PluginListResponseDto,
    PluginRuntimeStatusDto, StagedPluginDto, MIO_PLUGIN_NAMESPACE,
};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs;
use std::io::{Cursor, Read};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use uuid::Uuid;
use zip::ZipArchive;

type PluginRuntimeHook = Arc<dyn Fn(&str) + Send + Sync>;

/// `read_ui_asset` 在插件或插件 UI 面板被禁用时的固定错误前缀（供路由层稳定映射 403，避免误伤文件名包含“已禁用”的 404 资源）。
pub const PLUGIN_UI_DISABLED_PREFIX: &str = "PLUGIN_UI_DISABLED:";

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
                        match crate::host_bridge::safe_plugin_entry(&dir, &manifest.entry) {
                            Ok(p) => read_plugin_script_bounded(&p).unwrap_or_default(),
                            Err(e) => {
                                tracing::warn!(plugin_id = %manifest.id, error = %e, "插件入口脚本路径被拒绝");
                                String::new()
                            }
                        }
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
        if !is_safe_local_fs_path(staging_path) {
            return;
        }
        if let (Ok(canon_root), Ok(canon_target)) = (
            fs::canonicalize(&self.staging_root),
            fs::canonicalize(staging_path),
        ) {
            if mio_model::path_starts_with_os(&canon_target, &canon_root)
                && !mio_model::path_eq_os(&canon_target, &canon_root)
            {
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
        if !is_safe_local_fs_path(staging_path) {
            return Err(
                "非法暂存路径：禁止网络共享、设备路径或 NTFS 备用数据流。".to_string(),
            );
        }
        let canon_target = fs::canonicalize(staging_path)
            .map_err(|e| format!("暂存插件目录不可访问：{e}"))?;
        if remove_source {
            let canon_stage = fs::canonicalize(&self.staging_root)
                .map_err(|e| format!("暂存根目录不可访问：{e}"))?;
            if !mio_model::path_starts_with_os(&canon_target, &canon_stage)
                || mio_model::path_eq_os(&canon_target, &canon_stage)
            {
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

        // 先拷贝到同目录隐藏临时 `.install_*` 目录，再把旧版本挪至 `.backup_*` 后原子换位，
        // 杜绝源目标相同或落盘失败时删毁既有已装插件。
        let install_tmp = self.root.join(format!(".install_{}", Uuid::new_v4()));
        let backup_dir = self.root.join(format!(".backup_{}", Uuid::new_v4()));
        if let Err(e) = copy_dir_recursive(&canon_target, &install_tmp) {
            let _ = fs::remove_dir_all(&install_tmp);
            return Err(e);
        }
        let had_prev = fs::symlink_metadata(&target_dir).is_ok();
        if had_prev {
            if let Err(e) = fs::rename(&target_dir, &backup_dir) {
                let _ = fs::remove_dir_all(&install_tmp);
                return Err(format!("备份旧版插件目录失败：{e}"));
            }
        }
        if let Err(e) = fs::rename(&install_tmp, &target_dir).or_else(|_| {
            copy_dir_recursive(&install_tmp, &target_dir)?;
            let _ = fs::remove_dir_all(&install_tmp);
            Ok::<(), String>(())
        }) {
            let _ = fs::remove_dir_all(&install_tmp);
            if had_prev {
                let _ = fs::rename(&backup_dir, &target_dir);
            }
            return Err(e);
        }
        if had_prev {
            if let Ok(m) = fs::symlink_metadata(&backup_dir) {
                if m.file_type().is_symlink() {
                    let _ = fs::remove_file(&backup_dir).or_else(|_| fs::remove_dir(&backup_dir));
                } else {
                    let _ = fs::remove_dir_all(&backup_dir);
                }
            }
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
            match crate::host_bridge::safe_plugin_entry(&target_dir, &manifest.entry) {
                Ok(p) => read_plugin_script_bounded(&p).unwrap_or_default(),
                Err(e) => {
                    tracing::warn!(plugin_id = %manifest.id, error = %e, "安装后读取插件入口脚本路径被拒绝");
                    String::new()
                }
            }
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
        let removed = match fs::symlink_metadata(&dir) {
            Ok(m) if m.file_type().is_symlink() => {
                fs::remove_file(&dir)
                    .or_else(|_| fs::remove_dir(&dir))
                    .map_err(|e| e.to_string())?;
                true
            }
            Ok(m) if m.file_type().is_dir() => {
                fs::remove_dir_all(&dir).map_err(|e| e.to_string())?;
                true
            }
            _ => false,
        };
        let data_dir = self.data_root.join(id);
        if let Ok(m) = fs::symlink_metadata(&data_dir) {
            if m.file_type().is_symlink() {
                let _ = fs::remove_file(&data_dir).or_else(|_| fs::remove_dir(&data_dir));
            } else if m.file_type().is_dir() {
                let _ = fs::remove_dir_all(&data_dir);
            }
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
        Ok(removed)
    }

    fn raw_config_values(&self, id: &str) -> HashMap<String, String> {
        let path = self.data_root.join(id).join("config.json");
        crate::store_fs::read_to_string_bounded(&path, crate::store_fs::MAX_PLUGIN_TEXT_FILE_BYTES)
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
        crate::store_fs::atomic_write_bytes(&dir.join("config.json"), json.as_bytes())
    }

    pub fn read_ui_asset(&self, id: &str, rel_path: &str) -> Result<(Vec<u8>, &'static str), String> {
        validate_plugin_id(id)?;
        let plugin_dir = self.root.join(id);
        if !plugin_dir.is_dir() {
            return Err(format!("插件 '{id}' 不存在。"));
        }
        let canon_plugins_root =
            fs::canonicalize(&self.root).map_err(|_| "插件根目录不可访问。".to_string())?;
        let canon_root = fs::canonicalize(&plugin_dir)
            .map_err(|_| format!("插件 '{id}' 目录不可访问。"))?;
        if canon_root.parent() != Some(canon_plugins_root.as_path())
            || canon_root.file_name() != Some(std::ffi::OsStr::new(id))
        {
            return Err(format!("插件 '{id}' 不存在。"));
        }
        let enabled = *self
            .state_lock
            .lock()
            .expect("plugin lock poisoned")
            .get(id)
            .unwrap_or(&true);
        let ui_enabled = *self
            .ui_state_lock
            .lock()
            .expect("plugin ui lock poisoned")
            .get(id)
            .unwrap_or(&true);
        if !enabled || !ui_enabled {
            return Err(format!(
                "{PLUGIN_UI_DISABLED_PREFIX}插件 '{id}' 或其 UI 面板已禁用。"
            ));
        }
        let (manifest, _) = read_agent_plugin_from_dir(&canon_root)
            .map_err(|_| format!("插件 '{id}' 清单不可用。"))?;
        if manifest.ui.as_ref().is_none_or(serde_json::Value::is_null) {
            return Err(format!(
                "{PLUGIN_UI_DISABLED_PREFIX}插件 '{id}' 未声明 UI 页面。"
            ));
        }
        let clean = rel_path.trim().trim_start_matches('/');
        let rel = if clean.is_empty() { "ui/index.html" } else { clean };
        if has_forbidden_plugin_data_segment(rel) {
            return Err(format!("安全拦截：禁止访问插件私有数据目录：{rel}"));
        }
        let ns_dir = canon_root.join(MIO_PLUGIN_NAMESPACE);
        let candidates = [
            safe_join(&ns_dir, rel)?,
            safe_join(&ns_dir.join("ui"), rel)?,
            safe_join(&canon_root, rel)?,
            safe_join(&canon_root.join("ui"), rel)?,
        ];
        let target = resolve_safe_ui_asset_target(&canon_root, &candidates, rel)?;
        const MAX_PLUGIN_UI_ASSET_BYTES: usize = 16 * 1024 * 1024;
        use std::io::Read;
        let file = fs::File::open(&target).map_err(|e| e.to_string())?;
        let mut bytes = Vec::new();
        file.take((MAX_PLUGIN_UI_ASSET_BYTES as u64) + 1)
            .read_to_end(&mut bytes)
            .map_err(|e| e.to_string())?;
        if bytes.len() > MAX_PLUGIN_UI_ASSET_BYTES {
            return Err("插件 UI 资源超过 16 MiB 安全上限。".to_string());
        }
        let mime = plugin_ui_asset_mime(&target);
        Ok((bytes, mime))
    }
}

const MAX_PLUGIN_ENTRY_SCRIPT_BYTES: u64 = 8 * 1024 * 1024;

fn read_plugin_script_bounded(path: &Path) -> Option<String> {
    use std::io::Read;
    let file = fs::File::open(path).ok()?;
    let meta = file.metadata().ok()?;
    if !meta.is_file() || meta.len() > MAX_PLUGIN_ENTRY_SCRIPT_BYTES {
        return None;
    }
    let mut bytes = Vec::with_capacity((meta.len() as usize).min(MAX_PLUGIN_ENTRY_SCRIPT_BYTES as usize));
    file.take(MAX_PLUGIN_ENTRY_SCRIPT_BYTES + 1)
        .read_to_end(&mut bytes)
        .ok()?;
    if (bytes.len() as u64) > MAX_PLUGIN_ENTRY_SCRIPT_BYTES {
        return None;
    }
    String::from_utf8(bytes).ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    enum TestLink {
        File(PathBuf),
        Dir(PathBuf),
    }

    impl Drop for TestLink {
        fn drop(&mut self) {
            match self {
                TestLink::File(p) => {
                    let _ = fs::remove_file(p);
                }
                TestLink::Dir(p) => {
                    let _ = fs::remove_dir(p);
                }
            }
        }
    }

    /// 创建真实指向外部目录或文件的符号链接（Windows 无开发者模式权限时回退为 NTFS Directory Junction，确保真逃逸路径必测）。
    fn create_escape_link(link_dir_parent: &Path, outside_dir: &Path, outside_file: &Path) -> (TestLink, String) {
        #[cfg(unix)]
        {
            let link = link_dir_parent.join("escape_secret.txt");
            std::os::unix::fs::symlink(outside_file, &link).expect("create unix symlink");
            (TestLink::File(link), "ui/escape_secret.txt".to_string())
        }
        #[cfg(windows)]
        {
            let link = link_dir_parent.join("escape_secret.txt");
            if std::os::windows::fs::symlink_file(outside_file, &link).is_ok() {
                return (TestLink::File(link), "ui/escape_secret.txt".to_string());
            }
            let junc = link_dir_parent.join("escape_dir");
            let status = std::process::Command::new("cmd")
                .args(["/C", "mklink", "/J"])
                .arg(&junc)
                .arg(outside_dir)
                .status()
                .expect("spawn mklink /J");
            assert!(status.success(), "mklink /J must succeed on Windows");
            (TestLink::Dir(junc), "ui/escape_dir/secret.txt".to_string())
        }
    }

    #[test]
    fn read_ui_asset_enforces_enabled_blocks_dot_data_and_symlink_escape() {
        let base = std::env::temp_dir().join(format!("mio_plugin_store_sec_{}", Uuid::new_v4()));
        let plugins_root = base.join("plugins");
        let outside_dir = base.join("outside");
        fs::create_dir_all(&outside_dir).unwrap();
        let outside_secret = outside_dir.join("secret.txt");
        fs::write(&outside_secret, "TOP_SECRET_HOST_FILE").unwrap();

        let store = PluginStore::open(&plugins_root);
        let pdir = plugins_root.join("sec-demo");
        let ns_dir = pdir.join(MIO_PLUGIN_NAMESPACE);
        let ui_dir = pdir.join("ui");
        let data_dir = pdir.join(".data");
        fs::create_dir_all(&ns_dir).unwrap();
        fs::create_dir_all(&ui_dir).unwrap();
        fs::create_dir_all(&data_dir).unwrap();
        fs::write(
            pdir.join("plugin.json"),
            serde_json::json!({
                "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
                "name": "Sec Demo",
                "version": "1.0.0"
            })
            .to_string(),
        )
        .unwrap();
        fs::write(
            ns_dir.join("extension.json"),
            serde_json::json!({
                "id": "sec-demo",
                "entry": "main.js",
                "ui": { "entry": "ui/index.html" }
            })
            .to_string(),
        )
        .unwrap();
        fs::write(ui_dir.join("index.html"), "<h1>Safe Plugin UI</h1>").unwrap();
        fs::write(data_dir.join("config.json"), r#"{"token":"secret"}"#).unwrap();

        // 正例：启用态读取合法 UI 资源成功
        let (bytes, mime) = store.read_ui_asset("sec-demo", "ui/index.html").unwrap();
        assert_eq!(mime, "text/html; charset=utf-8");
        assert!(String::from_utf8_lossy(&bytes).contains("Safe Plugin UI"));

        // 反例 1：拒绝 .data 私有数据目录（含大小写变体、反斜杠、Windows 尾点/尾空格与 NTFS ADS）
        for bad in [
            ".data/config.json",
            ".DATA/config.json",
            ".data./config.json",
            ".data /config.json",
            " .data. /config.json",
            r".data\config.json",
            "ui/.data/config.json",
            "ui/index.html:Zone.Identifier",
            "ui/index.html.",
        ] {
            let err = store
                .read_ui_asset("sec-demo", bad)
                .expect_err(&format!("must reject {bad}"));
            assert!(
                err.contains("私有数据") || err.contains("安全拦截") || err.contains("非法"),
                "got: {err}"
            );
            assert!(
                safe_join(&pdir, bad).is_err(),
                "safe_join must reject {bad}"
            );
        }

        // 反例 2：拒绝指向插件根目录外的符号链接 / NTFS Junction 逃逸
        let (_link_guard, escape_rel) = create_escape_link(&ui_dir, &outside_dir, &outside_secret);
        let err = store
            .read_ui_asset("sec-demo", &escape_rel)
            .expect_err("must reject symlink/junction escape");
        assert!(err.contains("越界") || err.contains("安全拦截"), "got: {err}");
        drop(_link_guard);

        // 反例 3：UI 禁用或插件整体禁用时必须拒绝读取，且大小写/尾部点/空格变体绝不能绕过禁用闸门
        assert!(store.set_ui_enabled("sec-demo", false));
        let err_ui = store
            .read_ui_asset("sec-demo", "ui/index.html")
            .expect_err("ui_enabled=false must reject read_ui_asset");
        assert!(err_ui.starts_with(PLUGIN_UI_DISABLED_PREFIX), "got: {err_ui}");

        for bypass_id in ["SEC-DEMO", "sec-demo.", "sec-demo ", " sec-demo"] {
            assert!(
                store.read_ui_asset(bypass_id, "ui/index.html").is_err(),
                "variant plugin id '{bypass_id}' must never bypass disabled gate"
            );
        }

        assert!(store.set_ui_enabled("sec-demo", true));
        assert!(store.set_enabled("sec-demo", false));
        let err_dis = store
            .read_ui_asset("sec-demo", "ui/index.html")
            .expect_err("enabled=false must reject read_ui_asset");
        assert!(err_dis.starts_with(PLUGIN_UI_DISABLED_PREFIX), "got: {err_dis}");
        for bypass_id in ["SEC-DEMO", "sec-demo.", "sec-demo "] {
            assert!(
                store.read_ui_asset(bypass_id, "ui/index.html").is_err(),
                "variant plugin id '{bypass_id}' must never bypass enabled=false"
            );
        }

        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn copy_dir_recursive_copies_regular_tree_and_rejects_symlinks() {
        let base = std::env::temp_dir().join(format!("mio_plugin_copy_sec_{}", Uuid::new_v4()));
        let src = base.join("src");
        let dst_ok = base.join("dst_ok");
        let dst_bad = base.join("dst_bad");
        let outside_dir = base.join("outside");
        fs::create_dir_all(src.join("ui")).unwrap();
        fs::create_dir_all(&outside_dir).unwrap();
        fs::write(src.join("ui/index.html"), "<p>ok</p>").unwrap();
        let outside_secret = outside_dir.join("secret.txt");
        fs::write(&outside_secret, "HOST_SECRET").unwrap();

        // 正例：普通文件树完整拷贝
        copy_dir_recursive(&src, &dst_ok).unwrap();
        assert_eq!(
            fs::read_to_string(dst_ok.join("ui/index.html")).unwrap(),
            "<p>ok</p>"
        );

        // 反例：包含符号链接 / 越界目录链接时必须立即拒绝拷贝
        let (_link_guard, _) = create_escape_link(&src.join("ui"), &outside_dir, &outside_secret);
        let err = copy_dir_recursive(&src, &dst_bad)
            .expect_err("copy_dir_recursive must reject symlinks/junctions");
        assert!(
            err.contains("符号链接") || err.contains("越界") || err.contains("安全拦截"),
            "got: {err}"
        );
        drop(_link_guard);
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn headless_plugin_ui_asset_and_unc_staging_paths_are_rejected() {
        let base = std::env::temp_dir().join(format!("mio_plugin_headless_{}", Uuid::new_v4()));
        let plugins_root = base.join("plugins");
        let store = PluginStore::open(&plugins_root);

        // 1. 无头插件（未声明 ui）严禁通过 read_ui_asset 读取 plugin.json / main.js / mcp.json
        let headless_dir = plugins_root.join("headless-demo");
        let ns_dir = headless_dir.join(MIO_PLUGIN_NAMESPACE);
        fs::create_dir_all(&ns_dir).unwrap();
        fs::write(
            headless_dir.join("plugin.json"),
            serde_json::json!({
                "$schema": mio_model::AGENT_PLUGINS_SCHEMA_V1,
                "name": "Headless Demo",
                "version": "1.0.0"
            })
            .to_string(),
        )
        .unwrap();
        fs::write(
            ns_dir.join("extension.json"),
            serde_json::json!({
                "id": "headless-demo",
                "entry": "main.js"
            })
            .to_string(),
        )
        .unwrap();
        fs::write(ns_dir.join("main.js"), "module.exports = {};").unwrap();
        fs::write(headless_dir.join("mcp.json"), r#"{"mcpServers":{}}"#).unwrap();

        for secret_rel in ["plugin.json", "main.js", "com.mine.mio/main.js", "mcp.json", "ui/index.html"] {
            let err = store
                .read_ui_asset("headless-demo", secret_rel)
                .expect_err(&format!("headless plugin must block read_ui_asset for {secret_rel}"));
            assert!(
                err.starts_with(PLUGIN_UI_DISABLED_PREFIX),
                "expected PLUGIN_UI_DISABLED prefix for {secret_rel}, got: {err}"
            );
        }

        // 2. install_from_staging 与 cancel_staged 在 canonicalize 前直接拒绝 UNC/设备/ADS 路径
        for bad_stage in [
            r"\\attacker\share\stage",
            "//attacker/share/stage",
            r"\/attacker\share\stage",
            r"\\.\pipe\stage",
            r"\\?\UNC\attacker\share\stage",
            r"C:\tmp\stage:ads",
        ] {
            let p = Path::new(bad_stage);
            assert!(!is_safe_local_fs_path(p));
            let err = store
                .install_from_staging(p, Some(true), &HashSet::new(), true)
                .expect_err(&format!("install_from_staging must reject {bad_stage}"));
            assert!(err.contains("非法暂存路径"), "got: {err}");
            store.cancel_staged(p);
        }

        // 3. 保留插件根元数据文件与 Windows 保留设备名 ID 一律拒绝，且 uninstall 绝不删除根下普通文件
        fs::write(plugins_root.join("regular_note.txt"), "keep-me").unwrap();
        for reserved_id in [
            "state.json",
            "STATE.JSON",
            "enabled.json",
            "ui_enabled.json",
            "foo.installing",
            "CON",
            "con.txt",
            "NUL",
            "COM1",
            "LPT9.log",
        ] {
            assert!(
                validate_plugin_id(reserved_id).is_err(),
                "validate_plugin_id must reject reserved id: {reserved_id}"
            );
            assert!(
                store.uninstall(reserved_id).is_err(),
                "uninstall must reject reserved id: {reserved_id}"
            );
        }
        assert!(!store.uninstall("regular_note.txt").unwrap());
        assert!(
            plugins_root.join("regular_note.txt").is_file(),
            "uninstall must never delete a regular file directly under plugins_root"
        );

        let _ = fs::remove_dir_all(&base);
    }
}
