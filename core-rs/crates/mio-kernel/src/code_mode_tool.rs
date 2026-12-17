//! 受控 **QuickJS Code Mode (`code_exec`)** 内置工具：
//! - 模型可在单回合内用几行标准 async JS 通过 `await mio.callTool(name, args)` 组合多个已授权工具（内置 + 插件 + MCP）；
//! - 严格安全不变量：
//!   1. 禁止递归调用 `code_exec`；
//!   2. 单次脚本最多调用 `MAX_CODE_MODE_TOOL_CALLS`（20）次工具；
//!   3. 每次嵌套 `callTool` 均完整经过 `InteractionHub::check_and_approve` 三档权限审批（Plan 拒绝写入、Guarded 审批、Full 放行）；
//!   4. 每次嵌套 `callTool` 严格继承父回合 `ToolCallContext`（含 `workspace_root`、`sandbox_mode`、`sandbox_allow_network`），绝不绕过 AppContainer/Landlock/PRoot 沙箱；
//!   5. 洁净一次性 64 MiB QuickJS Isolate + 墙钟中断守卫，无直接宿主 IO/网络能力。

use crate::mcp_runtime::McpRuntimeManager;
use crate::plugin_bridge::{
    effective_plugin_tool_access, find_plugin_tool, invoke_plugin_with_tracking,
    plugin_tool_catalog,
};
use async_trait::async_trait;
use mio_db::MioDb;
use mio_llm::ToolDefinition;
use mio_model::ToolAccess;
use mio_plugin::{
    run_code_mode_script, CodeModeToolInvoker, PluginStore, QuickJsPluginRuntime,
    CODE_MODE_DEFAULT_TIMEOUT_MS, CODE_MODE_MAX_TIMEOUT_MS,
};
use mio_tools::{InteractionHub, Tool, ToolCallContext, ToolRegistry, ToolResult, ToolRevealRegistry};
use serde_json::{json, Map, Value};
use std::path::Path;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, OnceLock, Weak};

pub const MAX_CODE_MODE_TOOL_CALLS: usize = 20;
const MAX_OUTPUT_CHARS: usize = 64 * 1024;

#[allow(clippy::too_many_arguments)]
pub fn register_code_mode_tool(
    registry: &mut ToolRegistry,
    db: MioDb,
    interactions: Arc<InteractionHub>,
    plugins: Arc<PluginStore>,
    quickjs: QuickJsPluginRuntime,
    mcp_runtime: McpRuntimeManager,
    tool_reveal: ToolRevealRegistry,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
) {
    registry.register(Arc::new(CodeExecTool {
        db,
        interactions,
        plugins,
        quickjs,
        mcp_runtime,
        tool_reveal,
        reg_weak,
    }));
}

struct CodeExecTool {
    db: MioDb,
    interactions: Arc<InteractionHub>,
    plugins: Arc<PluginStore>,
    quickjs: QuickJsPluginRuntime,
    mcp_runtime: McpRuntimeManager,
    tool_reveal: ToolRevealRegistry,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
}

#[async_trait]
impl Tool for CodeExecTool {
    fn name(&self) -> &str {
        "code_exec"
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Change
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.name().into(),
            description: "QuickJS Code Mode：在受控内存沙箱（64 MiB / 无直接网络或磁盘 IO）内运行一段简短 async JS，通过 `await mio.callTool(name, args)` 单回合编排多个已授权工具并聚合返回精简结果（每次调用仍完整遵守会话权限与 OS 沙箱）。".into(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "code": {
                        "type": "string",
                        "description": "async 函数体 JS 代码，可使用 `await mio.callTool(name, args)`、`mio.listTools()`、`console.log(...)` 并 `return` 最终结果"
                    },
                    "timeout_ms": {
                        "type": "integer",
                        "minimum": 500,
                        "maximum": 60000,
                        "description": "可选超时毫秒数（默认 15000，上限 60000）"
                    }
                },
                "required": ["code"]
            }),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, ctx: &ToolCallContext) -> ToolResult {
        let Some(code) = args
            .get("code")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        else {
            return ToolResult::err("❌ 缺少必填参数 code。");
        };
        let timeout_ms = mio_tools::opt_positive_u64(args, "timeout_ms")
            .unwrap_or(CODE_MODE_DEFAULT_TIMEOUT_MS)
            .clamp(500, CODE_MODE_MAX_TIMEOUT_MS);

        let allowed_tools: Option<Vec<String>> = if ctx.session_id.trim().is_empty() {
            None
        } else {
            let sid = ctx.session_id.clone();
            let db = self.db.clone();
            db.run_blocking(move |d| {
                let global = d.get_global_config()?;
                let sess = d.get_session_config(&sid)?.unwrap_or(Value::Null);
                let mut merged = global;
                if let (Some(dst), Some(src)) = (merged.as_object_mut(), sess.as_object()) {
                    for (k, v) in src {
                        if !v.is_null() {
                            dst.insert(k.clone(), v.clone());
                        }
                    }
                }
                let list = merged
                    .get("localTools")
                    .and_then(Value::as_array)
                    .map(|arr| {
                        arr.iter()
                            .filter_map(Value::as_str)
                            .map(ToOwned::to_owned)
                            .collect::<Vec<_>>()
                    });
                Ok(list)
            })
            .await
            .ok()
            .flatten()
        };

        let revealed_tools = if ctx.session_id.trim().is_empty() {
            Vec::new()
        } else {
            self.tool_reveal.revealed(&ctx.session_id)
        };

        let invoker = Arc::new(KernelCodeModeInvoker {
            db: self.db.clone(),
            interactions: self.interactions.clone(),
            plugins: self.plugins.clone(),
            quickjs: self.quickjs.clone(),
            mcp_runtime: self.mcp_runtime.clone(),
            reg_weak: self.reg_weak.clone(),
            parent_ctx: ctx.clone(),
            allowed_tools,
            revealed_tools,
            call_count: AtomicUsize::new(0),
        });

        match run_code_mode_script(code, timeout_ms, ctx.cancel.clone(), invoker).await {
            Ok(out) => {
                let mut text = serde_json::to_string_pretty(&json!({
                    "result": out.value,
                    "logs": out.logs,
                    "toolCalls": out.tool_calls,
                }))
                .unwrap_or_else(|_| "{}".to_string());
                if text.chars().count() > MAX_OUTPUT_CHARS {
                    text = text.chars().take(MAX_OUTPUT_CHARS).collect::<String>();
                    text.push_str("\n... [code_exec 输出已截断至 64 KiB]");
                }
                ToolResult::ok(text)
            }
            Err(err) => ToolResult::err(format!("❌ {err}")),
        }
    }
}

struct KernelCodeModeInvoker {
    db: MioDb,
    interactions: Arc<InteractionHub>,
    plugins: Arc<PluginStore>,
    quickjs: QuickJsPluginRuntime,
    mcp_runtime: McpRuntimeManager,
    reg_weak: Arc<OnceLock<Weak<ToolRegistry>>>,
    parent_ctx: ToolCallContext,
    allowed_tools: Option<Vec<String>>,
    revealed_tools: Vec<String>,
    call_count: AtomicUsize,
}

impl KernelCodeModeInvoker {
    fn is_tool_allowed(&self, group: &str, name: &str, always_on: bool) -> bool {
        if always_on {
            return true;
        }
        // Fail-Closed：无会话授权配置时仅放行 always_on；有会话配置时放行 localTools 授权项或经合法渠道揭示的本会话工具。
        let Some(ref list) = self.allowed_tools else {
            return false;
        };
        if self.revealed_tools.iter().any(|r| r == name) {
            return true;
        }
        list.iter().any(|g| {
            g.eq_ignore_ascii_case(group)
                || g == name
                || (group == "plugins" && g == "plugins")
        })
    }
}

#[async_trait]
impl CodeModeToolInvoker for KernelCodeModeInvoker {
    fn list_available_tools(&self) -> Vec<String> {
        let mut names = Vec::new();
        if let Some(reg) = self.reg_weak.get().and_then(Weak::upgrade) {
            for n in reg.names() {
                if n != "code_exec" {
                    if let Some(t) = reg.get(&n) {
                        let meta = t.catalog_meta();
                        if self.is_tool_allowed(&meta.group_id, &n, meta.always_on) {
                            names.push(n);
                        }
                    }
                }
            }
        }
        for p in plugin_tool_catalog(&self.plugins) {
            if self.is_tool_allowed(&p.group, &p.name, false)
                || self.is_tool_allowed("plugins", &p.name, false)
            {
                names.push(p.name);
            }
        }
        for m in self.mcp_runtime.snapshot().cached_tools {
            if self.is_tool_allowed(&m.group, &m.name, false) {
                names.push(m.name);
            }
        }
        names.sort();
        names.dedup();
        names
    }

    async fn call_tool(&self, name: &str, args: Map<String, Value>) -> Result<Value, String> {
        let tool_name = name.trim();
        if tool_name.is_empty() {
            return Err("工具名不能为空。".to_string());
        }
        if tool_name.eq_ignore_ascii_case("code_exec") {
            return Err("安全拦截：禁止在 code_exec 内递归调用 code_exec。".to_string());
        }
        let n = self.call_count.fetch_add(1, Ordering::SeqCst) + 1;
        if n > MAX_CODE_MODE_TOOL_CALLS {
            return Err(format!(
                "安全拦截：单次 code_exec 最多允许调用 {MAX_CODE_MODE_TOOL_CALLS} 次工具。"
            ));
        }

        // 1. 内置工具
        if let Some(reg) = self.reg_weak.get().and_then(Weak::upgrade) {
            if let Some(tool) = reg.get(tool_name) {
                let meta = tool.catalog_meta();
                if !self.is_tool_allowed(&meta.group_id, tool_name, meta.always_on) {
                    return Err(format!(
                        "安全拦截：工具 '{tool_name}'（组 '{}'）未在当前会话启用，禁止经 code_exec 越权调用。",
                        meta.group_id
                    ));
                }
                mio_tools::validate_known_args(tool.as_ref(), &args)?;
                let access = tool.access();
                self.check_permission(tool_name, access, &args).await?;
                let mut child_ctx = self.parent_ctx.clone();
                child_ctx.call_id = format!("{}_cm_{n}", self.parent_ctx.call_id);
                let res = tool.invoke(&args, &child_ctx).await;
                return tool_result_to_js_value(res);
            }
        }

        // 2. 已启用插件工具
        if let Some((plugin, spec)) = find_plugin_tool(&self.plugins, tool_name) {
            let Some(ref manifest) = plugin.manifest else {
                return Err(format!("插件工具 '{tool_name}' 缺少清单。"));
            };
            if !self.is_tool_allowed(&manifest.id, tool_name, false)
                && !self.is_tool_allowed("plugins", tool_name, false)
            {
                return Err(format!(
                    "安全拦截：插件工具 '{tool_name}' 未在当前会话启用，禁止经 code_exec 越权调用。"
                ));
            }
            let access = effective_plugin_tool_access(spec.access.as_deref());
            self.check_permission(tool_name, access, &args).await?;
            let handler = if spec.handler.trim().is_empty() {
                spec.name.as_str()
            } else {
                spec.handler.as_str()
            };
            let cfg = serde_json::to_value(self.plugins.config_values(&manifest.id))
                .unwrap_or(Value::Object(Map::new()));
            let out = invoke_plugin_with_tracking(
                &self.plugins,
                &self.quickjs,
                &manifest.id,
                &manifest.permissions,
                Path::new(&plugin.dir_path),
                &manifest.entry,
                handler,
                &args,
                &cfg,
                spec.timeout_ms.map(|ms| ms as u64),
                self.parent_ctx.cancel.clone(),
            )
            .await?;
            return Ok(serde_json::from_str::<Value>(&out).unwrap_or(Value::String(out)));
        }

        // 3. 已缓存 MCP 工具
        if let Some(dto) = self
            .mcp_runtime
            .snapshot()
            .cached_tools
            .into_iter()
            .find(|t| t.name == tool_name)
        {
            if !self.is_tool_allowed(&dto.group, tool_name, false) {
                return Err(format!(
                    "安全拦截：MCP 工具 '{tool_name}' 未在当前会话启用，禁止经 code_exec 越权调用。"
                ));
            }
            self.check_permission(tool_name, ToolAccess::Unknown, &args)
                .await?;
            let sid = dto.group.clone();
            let sid_lookup = sid.clone();
            let server = self
                .db
                .run_blocking(move |d| d.get_mcp_server(&sid_lookup))
                .await
                .ok()
                .flatten()
                .or_else(|| {
                    self.plugins
                        .enabled_plugin_mcp_servers()
                        .into_iter()
                        .find(|s| s.id == sid)
                })
                .or_else(|| self.mcp_runtime.cached_server(&sid))
                .ok_or_else(|| format!("MCP 服务 '{sid}' 不存在或未连接。"))?;
            let res = self
                .mcp_runtime
                .call_tool_with_ui(
                    &server,
                    tool_name,
                    &args,
                    dto.mcp_ui.as_ref(),
                    Some(self.parent_ctx.cancel.clone()),
                )
                .await?;
            return tool_result_to_js_value(res);
        }

        Err(format!("未找到工具：{tool_name}"))
    }
}

impl KernelCodeModeInvoker {
    async fn check_permission(
        &self,
        tool_name: &str,
        access: ToolAccess,
        args: &Map<String, Value>,
    ) -> Result<(), String> {
        if self.parent_ctx.session_id.trim().is_empty() {
            return Err("安全拦截：缺少有效 session_id，拒绝在 code_exec 中执行工具。".to_string());
        }
        let display = format!(
            "[code_exec] {}",
            mio_tools::format_compact_approval_display(tool_name, args)
        );
        self.interactions
            .check_and_approve(
                &self.parent_ctx.session_id,
                tool_name,
                access,
                display,
                None,
                self.parent_ctx.cancel.clone(),
            )
            .await
    }
}

fn tool_result_to_js_value(res: ToolResult) -> Result<Value, String> {
    if res.is_error {
        Err(res.text)
    } else {
        Ok(serde_json::from_str::<Value>(&res.text).unwrap_or(Value::String(res.text)))
    }
}
