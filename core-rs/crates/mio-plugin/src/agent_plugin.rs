//! 严格开放标准 **Agent Plugins 1.0.0** 解析器（零旧版 `manifest.json` 兼容）。
//!
//! 规范目录布局（`https://agent-plugins.org/schemas/1.0.0/plugin.schema.json`）：
//! ```text
//! my-plugin/
//! ├── plugin.json            # 必填：{"$schema": ".../1.0.0/plugin.schema.json", "name", "version"?, "description"?}
//! ├── skills/                # 可选：标准 Agent Skills（<skill-name>/SKILL.md）
//! ├── mcp.json               # 可选：{"mcpServers": { "<name>": { "url"|"command", "args", "headers", "transport" } }}
//! └── com.mine.mio/          # 可选：Mio 反向域名客户端扩展（QuickJS 工具/钩子/守护/设置/轻 UI）
//!     ├── extension.json     # 可选扩展清单（id?, entry?, permissions, settings, tools, hooks, runtime, commands, ui）
//!     ├── main.js            # QuickJS 入口脚本
//!     └── ui/                # 可选嵌入式轻 UI 静态资源
//! ```

use mio_model::{
    McpServer, McpTransport, PluginManifest, PluginToolSpec, AGENT_PLUGINS_SCHEMA_V1,
    MIO_PLUGIN_NAMESPACE,
};
use serde::Deserialize;
use serde_json::{Map, Value};
use std::collections::BTreeMap;
use std::fs;
use std::path::Path;

#[derive(Debug, Deserialize)]
struct StandardPluginJson {
    #[serde(rename = "$schema", default)]
    schema: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    version: Option<String>,
    #[serde(default)]
    description: Option<String>,
    #[serde(flatten)]
    extra: Map<String, Value>,
}

#[derive(Debug, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct MioExtensionJson {
    #[serde(default)]
    id: Option<String>,
    #[serde(default)]
    display_name: Option<String>,
    #[serde(default)]
    entry: Option<String>,
    #[serde(default)]
    permissions: Vec<String>,
    #[serde(default)]
    tools: Vec<PluginToolSpec>,
    #[serde(default)]
    hooks: Vec<Value>,
    #[serde(default)]
    settings: Vec<Value>,
    #[serde(default)]
    runtime: Option<Value>,
    #[serde(default)]
    commands: Vec<Value>,
    #[serde(default)]
    ui: Option<Value>,
    #[serde(flatten)]
    extra: Map<String, Value>,
}

#[derive(Debug, Deserialize)]
struct StandardMcpJson {
    #[serde(rename = "mcpServers", default)]
    mcp_servers: BTreeMap<String, StandardMcpServerEntry>,
}

#[derive(Debug, Deserialize)]
struct StandardMcpServerEntry {
    #[serde(default)]
    transport: Option<String>,
    #[serde(default)]
    url: String,
    #[serde(default)]
    command: String,
    #[serde(default)]
    args: Vec<String>,
    #[serde(default)]
    headers: BTreeMap<String, String>,
}

/// 若 ZIP 仅包含单一顶层包装目录（例如 GitHub 归档 `my-plugin-main/plugin.json`），
/// 自动将其内部文件平铺提级到 `stage_dir`，保证 `stage_dir/plugin.json` 位于根目录。
pub fn normalize_extracted_plugin_dir(stage_dir: &Path) -> Result<(), String> {
    if stage_dir.join("plugin.json").is_file() {
        return Ok(());
    }
    let entries: Vec<_> = fs::read_dir(stage_dir)
        .map_err(|e| format!("读取暂存目录失败：{e}"))?
        .flatten()
        .filter(|e| {
            let name = e.file_name().to_string_lossy().to_string();
            name != "__MACOSX" && !name.starts_with('.')
        })
        .collect();
    if entries.len() != 1 || !entries[0].path().is_dir() {
        return Ok(());
    }
    let wrapper = entries[0].path();
    if !wrapper.join("plugin.json").is_file() {
        return Ok(());
    }
    let inner_entries: Vec<_> = fs::read_dir(&wrapper)
        .map_err(|e| format!("读取插件子目录失败：{e}"))?
        .flatten()
        .collect();
    for item in inner_entries {
        let dst = stage_dir.join(item.file_name());
        fs::rename(item.path(), &dst).map_err(|e| format!("平铺插件顶层目录失败：{e}"))?;
    }
    let _ = fs::remove_dir_all(&wrapper);
    Ok(())
}

/// 按 **Agent Plugins 1.0.0** 规范读取并归一化插件目录（拒绝旧版 `manifest.json`）。
pub fn read_agent_plugin_from_dir(dir: &Path) -> Result<(PluginManifest, String), String> {
    let plugin_json_path = dir.join("plugin.json");
    if !plugin_json_path.is_file() {
        if dir.join("manifest.json").is_file() {
            return Err(
                "插件包使用了已废除的旧版 manifest.json 格式；请升级为开放标准 Agent Plugins 1.0.0（plugin.json + 可选 skills/、mcp.json、com.mine.mio/extension.json）。"
                    .to_string(),
            );
        }
        return Err(
            "插件包不符合 Agent Plugins 1.0.0 规范：根目录缺少 plugin.json。".to_string(),
        );
    }

    let raw_plugin = crate::store_fs::read_to_string_bounded(
        &plugin_json_path,
        crate::store_fs::MAX_PLUGIN_TEXT_FILE_BYTES,
    )
    .map_err(|e| format!("读取 plugin.json 失败：{e}"))?;
    let std_doc: StandardPluginJson = serde_json::from_str(&raw_plugin)
        .map_err(|e| format!("plugin.json 解析失败：{e}"))?;

    let schema = std_doc.schema.trim();
    if !schema.contains("agent-plugins.org/schemas/1.0.0/") {
        return Err(format!(
            "plugin.json 的 \"$schema\" 必须声明 Agent Plugins 1.0.0（例如 {AGENT_PLUGINS_SCHEMA_V1}），当前为：{schema:?}"
        ));
    }

    let std_name = std_doc.name.trim().to_string();
    if std_name.is_empty() {
        return Err("plugin.json 缺少必填字段 name。".to_string());
    }

    let mio_dir = dir.join(MIO_PLUGIN_NAMESPACE);
    let ext_json_path = mio_dir.join("extension.json");
    let has_mio_dir = mio_dir.is_dir();
    let ext = if ext_json_path.is_file() {
        let raw_ext = crate::store_fs::read_to_string_bounded(
            &ext_json_path,
            crate::store_fs::MAX_PLUGIN_TEXT_FILE_BYTES,
        )
        .map_err(|e| format!("读取 {MIO_PLUGIN_NAMESPACE}/extension.json 失败：{e}"))?;
        Some(
            serde_json::from_str::<MioExtensionJson>(&raw_ext)
                .map_err(|e| format!("{MIO_PLUGIN_NAMESPACE}/extension.json 解析失败：{e}"))?,
        )
    } else {
        None
    };

    let has_mio_extension = has_mio_dir || ext.is_some();
    let ext = ext.unwrap_or_default();

    let canonical_id = ext
        .id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| slugify_plugin_id(&std_name));

    let display_name = ext
        .display_name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
        .unwrap_or_else(|| std_name.clone());

    let entry = resolve_mio_entry(dir, &mio_dir, has_mio_extension, &ext)?;
    let mcp_servers = parse_mcp_json(dir, &canonical_id, &display_name)?;

    let mut extra = std_doc.extra;
    extra.insert("packageName".to_string(), Value::String(std_name));
    for (k, v) in ext.extra {
        extra.insert(k, v);
    }

    let manifest = PluginManifest {
        schema: Some(schema.to_string()),
        id: canonical_id,
        name: display_name,
        version: std_doc
            .version
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "1.0.0".to_string()),
        description: std_doc.description.unwrap_or_default(),
        entry,
        has_mio_extension,
        mcp_servers,
        permissions: ext.permissions,
        tools: ext.tools,
        hooks: ext.hooks,
        settings: ext.settings,
        runtime: ext.runtime,
        commands: ext.commands,
        ui: ext.ui,
        extra,
    };

    let normalized_json = serde_json::to_string(&manifest)
        .map_err(|e| format!("序列化归一化插件清单失败：{e}"))?;
    Ok((manifest, normalized_json))
}

/// 读取已安装插件 `com.mine.mio/extension.json` 声明的权限列表。
pub fn read_extension_permissions(plugin_dir: &Path) -> Vec<String> {
    let ext_path = plugin_dir.join(MIO_PLUGIN_NAMESPACE).join("extension.json");
    crate::store_fs::read_to_string_bounded(&ext_path, crate::store_fs::MAX_PLUGIN_TEXT_FILE_BYTES)
        .ok()
        .and_then(|s| serde_json::from_str::<Value>(&s).ok())
        .and_then(|v| {
            v.get("permissions").and_then(Value::as_array).map(|arr| {
                arr.iter()
                    .filter_map(|x| x.as_str().map(ToOwned::to_owned))
                    .collect()
            })
        })
        .unwrap_or_default()
}

fn resolve_mio_entry(
    _dir: &Path,
    mio_dir: &Path,
    has_mio_extension: bool,
    ext: &MioExtensionJson,
) -> Result<String, String> {
    if !has_mio_extension {
        return Ok(String::new());
    }
    let needs_script = !ext.tools.is_empty() || !ext.hooks.is_empty() || ext.runtime.is_some();
    let raw_entry = ext
        .entry
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());

    let rel_inside_ns = match raw_entry {
        Some(e) => {
            if e.starts_with('/') || e.contains('\\') || e.contains("..") {
                return Err(format!("插件入口路径不安全：{e}"));
            }
            // 允许写 `main.js` 或已带前缀 `com.mine.mio/main.js`
            e.strip_prefix(&format!("{MIO_PLUGIN_NAMESPACE}/"))
                .unwrap_or(e)
                .to_string()
        }
        None => {
            if mio_dir.join("main.js").is_file() || needs_script {
                "main.js".to_string()
            } else {
                return Ok(String::new());
            }
        }
    };

    if needs_script && !mio_dir.join(&rel_inside_ns).is_file() {
        return Err(format!(
            "插件声明了工具/钩子/守护运行时，但缺少入口脚本：{MIO_PLUGIN_NAMESPACE}/{rel_inside_ns}"
        ));
    }
    Ok(format!("{MIO_PLUGIN_NAMESPACE}/{rel_inside_ns}"))
}

fn parse_mcp_json(
    dir: &Path,
    plugin_id: &str,
    plugin_name: &str,
) -> Result<Vec<McpServer>, String> {
    let path = dir.join("mcp.json");
    if !path.is_file() {
        return Ok(Vec::new());
    }
    let raw = crate::store_fs::read_to_string_bounded(
        &path,
        crate::store_fs::MAX_PLUGIN_TEXT_FILE_BYTES,
    )
    .map_err(|e| format!("读取 mcp.json 失败：{e}"))?;
    let parsed: StandardMcpJson =
        serde_json::from_str(&raw).map_err(|e| format!("mcp.json 解析失败：{e}"))?;
    let mut out = Vec::new();
    for (srv_key, cfg) in parsed.mcp_servers {
        let key = srv_key.trim();
        if key.is_empty() {
            continue;
        }
        let transport = if !cfg.command.trim().is_empty() {
            McpTransport::Stdio
        } else {
            match cfg
                .transport
                .as_deref()
                .map(str::trim)
                .map(str::to_ascii_lowercase)
                .as_deref()
            {
                Some("sse") => McpTransport::Sse,
                Some("stdio") => McpTransport::Stdio,
                _ => McpTransport::Http,
            }
        };
        if transport == McpTransport::Stdio && cfg.command.trim().is_empty() {
            return Err(format!("mcp.json 中的 Stdio 服务器「{key}」缺少 command。"));
        }
        if transport != McpTransport::Stdio && cfg.url.trim().is_empty() {
            return Err(format!("mcp.json 中的远端服务器「{key}」缺少 url。"));
        }
        let headers_json = if cfg.headers.is_empty() {
            "{}".to_string()
        } else {
            serde_json::to_string(&cfg.headers).unwrap_or_else(|_| "{}".to_string())
        };
        out.push(McpServer {
            id: format!("plugin::{plugin_id}::{key}"),
            name: format!("{plugin_name} / {key}"),
            transport,
            url: cfg.url.trim().to_string(),
            command: cfg.command.trim().to_string(),
            args: cfg.args,
            headers_json,
            enabled: true,
        });
    }
    Ok(out)
}

fn slugify_plugin_id(name: &str) -> String {
    let mut out = String::with_capacity(name.len());
    let mut prev_sep = false;
    for ch in name.trim().chars() {
        if ch.is_ascii_alphanumeric() || ch == '_' || ch == '.' {
            out.push(ch.to_ascii_lowercase());
            prev_sep = false;
        } else if (ch == '-' || ch == ' ' || ch == '/') && !out.is_empty() && !prev_sep {
            out.push('-');
            prev_sep = true;
        }
    }
    out.trim_matches(|c| c == '-' || c == '.').to_string()
}
