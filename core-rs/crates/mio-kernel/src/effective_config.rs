//! 统一会话生效配置与工作区路径解析原语（单一真相源）：
//! - 合并 `global_config` 与 `session_config`（支持 SQLite `session.workspace_cwd` / `workspace_binding_id` 回填），
//!   统一 `null` 语义：会话配置中显式 `null` 视为“未覆写 / 继承全局”；
//! - 统一工作区根目录优先级（严格对齐 ADR-0003）：
//!   `workspaceCwd`（非空、非 `"/workspace"` 且真实存在目录）> `workspaceId` > `workenv.host_path`（真实存在目录）> `fallback_dir`；
//! - 统一 `sandboxMode`（兼容字符串与历史布尔值）与 `sandboxNetwork` 解析。

use mio_db::{DbError, MioDb};
use mio_model::{SandboxMode, SandboxNetworkPolicy};
use mio_tools::{WorkEnvStore, WorkspaceStore};
use serde_json::{json, Map, Value};
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Default)]
pub struct EffectiveSessionConfig {
    raw: Value,
}

impl EffectiveSessionConfig {
    /// 纯内存合并：`global` 为基线，`session_overlay` 非 `null` 字段覆盖其上（`null` 表示继承全局）。
    pub fn merge(global: Value, session_overlay: Option<&Value>) -> Self {
        let mut base = match global {
            Value::Object(map) => map,
            _ => Map::new(),
        };
        if let Some(ov) = session_overlay.and_then(Value::as_object) {
            for (k, v) in ov {
                if !v.is_null() {
                    base.insert(k.clone(), v.clone());
                }
            }
        }
        Self {
            raw: Value::Object(base),
        }
    }

    /// 供已处于 `MioDb::run_blocking` 闭包内的调用方同步加载（零额外线程跳转）。
    pub fn load_sync(db: &MioDb, session_id: &str) -> Result<Self, DbError> {
        let global = db.get_global_config().unwrap_or_else(|_| json!({}));
        let sid = session_id.trim();
        let session_overlay = if sid.is_empty() {
            None
        } else if let Some(sess) = db.get_session(sid)? {
            sess.config
        } else {
            db.get_session_config(sid)?
        };
        Ok(Self::merge(global, session_overlay.as_ref()))
    }

    /// 异步加载指定会话的生效配置（`session_id` 为空时仅加载全局基线）。
    pub async fn load(db: &MioDb, session_id: &str) -> Result<Self, DbError> {
        let db = db.clone();
        let sid = session_id.trim().to_string();
        db.run_blocking(move |d| Self::load_sync(d, &sid)).await
    }

    /// 在已有生效配置上继续叠加非 `null` 覆写字段（如自动化任务 `binding_overrides` 或调试请求覆写）。
    pub fn apply_overlay(&mut self, overlay: &Value) {
        let Some(ov) = overlay.as_object() else {
            return;
        };
        if !self.raw.is_object() {
            self.raw = Value::Object(Map::new());
        }
        if let Some(dst) = self.raw.as_object_mut() {
            for (k, v) in ov {
                if !v.is_null() {
                    dst.insert(k.clone(), v.clone());
                }
            }
        }
    }

    pub fn set_field(&mut self, key: impl Into<String>, value: Value) {
        if value.is_null() {
            return;
        }
        if !self.raw.is_object() {
            self.raw = Value::Object(Map::new());
        }
        if let Some(dst) = self.raw.as_object_mut() {
            dst.insert(key.into(), value);
        }
    }

    pub fn as_value(&self) -> &Value {
        &self.raw
    }

    pub fn into_value(self) -> Value {
        self.raw
    }

    pub fn get(&self, key: &str) -> Option<&Value> {
        self.raw.get(key)
    }

    pub fn str_field(&self, key: &str) -> Option<String> {
        self.raw
            .get(key)
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
    }

    pub fn workspace_id(&self) -> Option<String> {
        self.str_field("workspaceId")
    }

    pub fn workenv_id(&self) -> Option<String> {
        self.str_field("workenvId")
    }

    pub fn workspace_cwd(&self) -> Option<String> {
        self.str_field("workspaceCwd")
    }

    pub fn knowledge_base_id(&self) -> Option<String> {
        self.str_field("knowledgeBaseId")
    }

    pub fn local_tools(&self) -> Vec<String> {
        self.raw
            .get("localTools")
            .and_then(Value::as_array)
            .map(|arr| {
                arr.iter()
                    .filter_map(|v| v.as_str().map(str::trim).filter(|s| !s.is_empty()))
                    .map(ToOwned::to_owned)
                    .collect()
            })
            .unwrap_or_default()
    }

    /// 统一沙箱模式解析：同时兼容规范字符串 `"strict"`/`"off"` 与历史布尔值 `true`/`false`。
    pub fn resolve_sandbox_mode(&self) -> SandboxMode {
        if let Some(raw) = self.str_field("sandboxMode") {
            return SandboxMode::parse_wire(&raw);
        }
        if let Some(flag) = self.raw.get("sandboxMode").and_then(Value::as_bool) {
            return if flag {
                SandboxMode::Strict
            } else {
                SandboxMode::Off
            };
        }
        SandboxMode::Off
    }

    /// 统一沙箱联网策略解析（默认允许联网）。
    pub fn resolve_sandbox_allow_network(&self) -> bool {
        self.str_field("sandboxNetwork")
            .map(|raw| SandboxNetworkPolicy::parse_wire(&raw).allows_network())
            .unwrap_or(true)
    }

    /// 统一工作区根目录解析（严格对齐 ADR-0003 优先级）：
    /// 1. `workspaceCwd`（非空、非 `"/workspace"` 且真实存在目录）；
    /// 2. `workspaceId` 对应工作区目录（存在时优先；若工作区记录存在但目录不存在则继续向下兜底）；
    /// 3. `workenv.host_path`（真实存在目录）；
    /// 4. `fallback_dir`。
    pub fn resolve_workspace_root(
        &self,
        workspaces: &WorkspaceStore,
        workenvs: Option<&WorkEnvStore>,
        fallback_dir: &Path,
    ) -> PathBuf {
        self.resolve_workspace_binding(workspaces, workenvs, fallback_dir)
            .1
    }

    /// 同时返回 `(binding_id, workspace_root)`，供 `permission_env` 与主回合执行器完全同源。
    pub fn resolve_workspace_binding(
        &self,
        workspaces: &WorkspaceStore,
        workenvs: Option<&WorkEnvStore>,
        fallback_dir: &Path,
    ) -> (String, PathBuf) {
        let ws_id = self.workspace_id();
        if let Some(cwd) = self
            .workspace_cwd()
            .filter(|p| p != "/workspace")
            .map(PathBuf::from)
            .filter(|p| p.is_dir())
        {
            return (ws_id.unwrap_or_default(), cwd);
        }
        if let Some(ref wid) = ws_id {
            if let Some(ws) = workspaces.get(wid) {
                let p = PathBuf::from(ws.path.trim());
                if p.is_dir() {
                    return (ws.id, p);
                }
            }
        }
        if let (Some(we_store), Some(we_id)) = (workenvs, self.workenv_id()) {
            if let Some(env) = we_store.get(&we_id) {
                let p = env.host_path.trim();
                if !p.is_empty() {
                    let host_dir = PathBuf::from(p);
                    if host_dir.is_dir() {
                        return (env.id, host_dir);
                    }
                }
            }
        }
        (ws_id.unwrap_or_default(), fallback_dir.to_path_buf())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    use uuid::Uuid;

    #[test]
    fn merge_treats_explicit_null_as_inherit_global_and_supports_legacy_bool_sandbox() {
        let global = json!({
            "presetId": "global-preset",
            "sandboxMode": true,
            "sandboxNetwork": "deny",
            "localTools": ["workenv", "skill"]
        });
        let session = json!({
            "presetId": null,
            "workspaceId": "ws-1",
            "sandboxMode": null
        });
        let eff = EffectiveSessionConfig::merge(global, Some(&session));
        // 正例：显式 null 继承全局值而非抹空
        assert_eq!(eff.str_field("presetId").as_deref(), Some("global-preset"));
        assert_eq!(eff.workspace_id().as_deref(), Some("ws-1"));
        assert_eq!(eff.resolve_sandbox_mode(), SandboxMode::Strict);
        assert!(!eff.resolve_sandbox_allow_network());
        assert_eq!(eff.local_tools(), vec!["workenv", "skill"]);

        // 显式非 null 覆盖全局
        let override_off = EffectiveSessionConfig::merge(
            json!({ "sandboxMode": "strict", "sandboxNetwork": "deny" }),
            Some(&json!({ "sandboxMode": false, "sandboxNetwork": "inherit" })),
        );
        assert_eq!(override_off.resolve_sandbox_mode(), SandboxMode::Off);
        assert!(override_off.resolve_sandbox_allow_network());
    }

    #[test]
    fn resolve_workspace_root_enforces_exact_adr_0003_precedence() {
        let root = std::env::temp_dir().join(format!("mio-eff-cfg-{}", Uuid::new_v4()));
        let default_dir = root.join("default_ws");
        let explicit_cwd = root.join("explicit_cwd");
        let named_ws_dir = root.join("named_ws");
        let fallback_dir = root.join("fallback");
        for d in [&default_dir, &explicit_cwd, &named_ws_dir, &fallback_dir] {
            fs::create_dir_all(d).unwrap();
        }
        let data_dir = root.join("data");
        let ws_store = WorkspaceStore::open(data_dir.join("workspaces.json"), &default_dir)
            .with_data_dir(&data_dir);
        let ws = ws_store
            .create("Project", &named_ws_dir.to_string_lossy())
            .unwrap();
        let we_store = WorkEnvStore::open(&data_dir, default_dir.clone());

        // 1. 合法 workspaceCwd 优先于 workspaceId
        let cfg1 = EffectiveSessionConfig::merge(
            json!({
                "workspaceCwd": explicit_cwd.to_string_lossy(),
                "workspaceId": ws.id,
            }),
            None,
        );
        assert_eq!(
            cfg1.resolve_workspace_root(&ws_store, Some(&we_store), &fallback_dir),
            explicit_cwd
        );

        // 2. 反例："/workspace" 虚拟占位或不存在路径不得劫持 workspaceId
        let cfg2 = EffectiveSessionConfig::merge(
            json!({
                "workspaceCwd": "/workspace",
                "workspaceId": ws.id,
            }),
            None,
        );
        assert_eq!(
            cfg2.resolve_workspace_root(&ws_store, Some(&we_store), &fallback_dir),
            named_ws_dir
        );

        let cfg_missing_cwd = EffectiveSessionConfig::merge(
            json!({
                "workspaceCwd": root.join("does_not_exist").to_string_lossy(),
                "workspaceId": ws.id,
            }),
            None,
        );
        assert_eq!(
            cfg_missing_cwd.resolve_workspace_root(&ws_store, Some(&we_store), &fallback_dir),
            named_ws_dir
        );

        // 3. 无 workspaceCwd / workspaceId 时回落 fallback_dir
        let cfg_empty = EffectiveSessionConfig::merge(json!({}), None);
        assert_eq!(
            cfg_empty.resolve_workspace_root(&ws_store, Some(&we_store), &fallback_dir),
            fallback_dir
        );

        let _ = fs::remove_dir_all(&root);
    }

    #[tokio::test]
    async fn load_merges_db_global_and_session_configs_with_null_inheritance() {
        let db = MioDb::open_in_memory().unwrap();
        db.put_global_config(&json!({
            "presetId": "p-global",
            "localTools": ["workenv", "skill"],
            "sandboxMode": "strict"
        }))
        .unwrap();
        db.put_session_config(
            "s-eff-1",
            &json!({
                "presetId": null,
                "localTools": ["workenv", "browser"]
            }),
        )
        .unwrap();

        let eff = EffectiveSessionConfig::load(&db, "s-eff-1").await.unwrap();
        assert_eq!(eff.str_field("presetId").as_deref(), Some("p-global"));
        assert_eq!(eff.local_tools(), vec!["workenv", "browser"]);
        assert_eq!(eff.resolve_sandbox_mode(), SandboxMode::Strict);
    }
}
