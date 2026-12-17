//! 内循环（Inner Loop）模型身份直调工具桥：
//! 仅供显式开启 `MIO_ENABLE_TOOL_HARNESS=1` 的隔离测试/调试实例调用，
//! 直接复用真实 `ToolRegistry`、`validate_known_args`、`ToolCallContext`、
//! 只读并发/写串行屏障与 `ToolOutputSpillStore`，让模型以毫秒级直接压测全量工具。

use crate::runner::now_epoch_ms;
use crate::AgentKernel;
use futures_util::future::join_all;
use mio_model::{SandboxMode, SandboxNetworkPolicy, ToolAccess, ToolExecutionMode};
use mio_tools::{ToolCallContext, ToolResult};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Semaphore;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

const MAX_PARALLEL_READS: usize = 6;
const DEFAULT_CALL_TIMEOUT_SECS: u64 = 120;
const MAX_CALL_TIMEOUT_SECS: u64 = 330;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DebugToolSchemaDto {
    pub name: String,
    pub group: String,
    pub access: String,
    pub always_on: bool,
    pub description: String,
    pub input_schema: Value,
    pub extra_allowed_arg_keys: Vec<String>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct DebugToolCallItem {
    pub name: String,
    #[serde(default)]
    pub arguments: Map<String, Value>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct DebugToolExecRequest {
    #[serde(default)]
    pub session_id: Option<String>,
    #[serde(default)]
    pub workspace_id: Option<String>,
    #[serde(default)]
    pub workenv_id: Option<String>,
    #[serde(default)]
    pub workspace_root: Option<String>,
    #[serde(default)]
    pub sandbox_mode: Option<String>,
    #[serde(default)]
    pub sandbox_allow_network: Option<bool>,
    #[serde(default)]
    pub knowledge_base_id: Option<String>,
    #[serde(default)]
    pub timeout_secs: Option<u64>,
    pub calls: Vec<DebugToolCallItem>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DebugToolCallOutcome {
    pub index: usize,
    pub call_id: String,
    pub name: String,
    pub access: String,
    pub is_error: bool,
    pub duration_ms: i64,
    pub text: String,
    pub deliverables: Vec<(String, String)>,
    pub model_images_count: usize,
    pub has_mcp_app: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DebugToolExecResponse {
    pub ok: bool,
    pub session_id: String,
    pub workspace_root: String,
    pub total_duration_ms: i64,
    pub results: Vec<DebugToolCallOutcome>,
}

fn access_label(access: ToolAccess) -> &'static str {
    match access {
        ToolAccess::Read => "READ",
        ToolAccess::Write => "WRITE",
        ToolAccess::Change => "CHANGE",
        ToolAccess::Shell => "SHELL",
        ToolAccess::Native => "NATIVE",
        ToolAccess::AlwaysAsk => "ALWAYS_ASK",
        ToolAccess::Unknown => "UNKNOWN",
    }
}

fn is_harness_parallel_safe(kernel: &AgentKernel, name: &str) -> bool {
    kernel.tools.get(name).is_some_and(|t| {
        t.access() == ToolAccess::Read
            && t.effective_execution_mode() == ToolExecutionMode::Parallel
    })
}

impl AgentKernel {
    /// 返回当前节点已注册的全部真实工具 Schema（与喂给大模型的定义一致）。
    pub fn debug_list_tools(&self, group_filter: Option<&str>) -> Vec<DebugToolSchemaDto> {
        let overrides = self.tool_descriptions.all();
        let needle = group_filter.map(str::trim).filter(|s| !s.is_empty());
        let mut out = Vec::new();
        for def in self.tools.definitions() {
            let Some(tool) = self.tools.get(&def.name) else {
                continue;
            };
            let meta = tool.catalog_meta();
            if let Some(g) = needle {
                if !meta.group_id.eq_ignore_ascii_case(g) && !def.name.eq_ignore_ascii_case(g) {
                    continue;
                }
            }
            let description = overrides
                .get(&def.name)
                .filter(|s| !s.trim().is_empty())
                .cloned()
                .unwrap_or(def.description);
            out.push(DebugToolSchemaDto {
                name: def.name,
                group: meta.group_id,
                access: access_label(tool.access()).to_string(),
                always_on: meta.always_on,
                description,
                input_schema: def.input_schema,
                extra_allowed_arg_keys: tool
                    .extra_allowed_arg_keys()
                    .iter()
                    .map(|k| (*k).to_string())
                    .collect(),
            });
        }
        out
    }

    /// 以模型身份直接批量调用本节点真实 `ToolRegistry` 工具（复用真实参数闸门、并发只读/串行写与大输出溢出）。
    pub async fn debug_exec_tools(
        &self,
        req: DebugToolExecRequest,
    ) -> Result<DebugToolExecResponse, String> {
        if req.calls.is_empty() {
            return Err("calls 不能为空，至少需要 1 个工具调用".to_string());
        }
        if req.calls.len() > 32 {
            return Err("单次批量 calls 最多允许 32 个工具调用".to_string());
        }
        let timeout_secs = match req.timeout_secs {
            Some(0) => {
                return Err(
                    "timeoutSecs 不能为 0；省略或传 null 使用默认超时（120s）".to_string(),
                );
            }
            Some(v) => v.min(MAX_CALL_TIMEOUT_SECS),
            None => DEFAULT_CALL_TIMEOUT_SECS,
        };

        let resolved = self.resolve_debug_exec_context(&req).await?;
        let batch_started = now_epoch_ms();
        let sem = Arc::new(Semaphore::new(MAX_PARALLEL_READS));
        let mut results = Vec::with_capacity(req.calls.len());
        let mut idx = 0usize;

        while idx < req.calls.len() {
            let run_start = idx;
            while idx < req.calls.len() && is_harness_parallel_safe(self, &req.calls[idx].name) {
                idx += 1;
            }
            if idx - run_start >= 2 {
                let futs = (run_start..idx).map(|i| {
                    let sem_c = Arc::clone(&sem);
                    let item = req.calls[i].clone();
                    let ctx_base = resolved.clone();
                    async move {
                        let _permit = sem_c.acquire_owned().await.ok();
                        self.exec_single_debug_tool(i, item, &ctx_base, timeout_secs)
                            .await
                    }
                });
                results.extend(join_all(futs).await);
            } else {
                if idx == run_start {
                    idx += 1;
                }
                for (i, item) in req.calls.iter().enumerate().take(idx).skip(run_start) {
                    let out = self
                        .exec_single_debug_tool(i, item.clone(), &resolved, timeout_secs)
                        .await;
                    results.push(out);
                }
            }
        }

        let total_duration_ms = (now_epoch_ms() - batch_started).max(0);
        Ok(DebugToolExecResponse {
            ok: true,
            session_id: resolved.session_id,
            workspace_root: resolved.workspace_root.display().to_string(),
            total_duration_ms,
            results,
        })
    }

    async fn resolve_debug_exec_context(
        &self,
        req: &DebugToolExecRequest,
    ) -> Result<ResolvedHarnessCtx, String> {
        let db = self.db.clone();
        let explicit_sid = req
            .session_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);

        let (session_id, effective_cfg) = db
            .run_blocking(move |d| {
                let selection = d.get_selection().unwrap_or_default();
                let sid = explicit_sid
                    .or_else(|| {
                        (!selection.session_id.trim().is_empty())
                            .then_some(selection.session_id.clone())
                    })
                    .unwrap_or_else(|| "debug-harness".to_string());
                let mut cfg = d.get_global_config().unwrap_or_else(|_| Value::Object(Map::new()));
                if let Ok(Some(sess)) = d.get_session(&sid) {
                    if let (Some(base), Some(ov)) = (
                        cfg.as_object_mut(),
                        sess.config.as_ref().and_then(Value::as_object),
                    ) {
                        for (k, v) in ov {
                            base.insert(k.clone(), v.clone());
                        }
                    }
                }
                Ok((sid, cfg))
            })
            .await
            .map_err(|e| format!("读取工具调试上下文失败：{e}"))?;

        let cfg_str = |k: &str| -> Option<String> {
            effective_cfg
                .get(k)
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
        };

        let workspace_id = req
            .workspace_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
            .or_else(|| cfg_str("workspaceId"));
        let workenv_id = req
            .workenv_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
            .or_else(|| cfg_str("workenvId"));
        let knowledge_base_id = req
            .knowledge_base_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
            .or_else(|| cfg_str("knowledgeBaseId"));

        let workspace_root = if let Some(raw) = req
            .workspace_root
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            PathBuf::from(raw)
        } else if let Some(ref wid) = workspace_id {
            self.workspaces
                .get(wid)
                .map(|w| PathBuf::from(w.path))
                .or_else(|| cfg_str("workspaceCwd").map(PathBuf::from))
                .unwrap_or_else(|| self.data_dir.join("harness_workspace"))
        } else if let Some(cwd) = cfg_str("workspaceCwd") {
            PathBuf::from(cwd)
        } else {
            self.data_dir.join("harness_workspace")
        };
        if let Err(err) = std::fs::create_dir_all(&workspace_root) {
            tracing::warn!(error = %err, path = %workspace_root.display(), "debug harness create workspace_root failed");
        }

        let sandbox_mode = req
            .sandbox_mode
            .as_deref()
            .map(SandboxMode::parse_wire)
            .or_else(|| cfg_str("sandboxMode").map(|s| SandboxMode::parse_wire(&s)))
            .unwrap_or(SandboxMode::Off);
        let sandbox_allow_network = req
            .sandbox_allow_network
            .or_else(|| {
                cfg_str("sandboxNetwork")
                    .map(|s| SandboxNetworkPolicy::parse_wire(&s).allows_network())
            })
            .unwrap_or(true);

        Ok(ResolvedHarnessCtx {
            session_id,
            workspace_root,
            workspace_id,
            workenv_id,
            sandbox_mode,
            sandbox_allow_network,
            knowledge_base_id,
        })
    }

    async fn exec_single_debug_tool(
        &self,
        index: usize,
        item: DebugToolCallItem,
        base: &ResolvedHarnessCtx,
        timeout_secs: u64,
    ) -> DebugToolCallOutcome {
        let call_id = format!("harness-{}", Uuid::new_v4().simple());
        let started = now_epoch_ms();
        let name = item.name.trim().to_string();
        let Some(tool) = self.tools.get(&name) else {
            return DebugToolCallOutcome {
                index,
                call_id,
                name: name.clone(),
                access: "UNKNOWN".to_string(),
                is_error: true,
                duration_ms: (now_epoch_ms() - started).max(0),
                text: format!("未知工具 '{name}'（未在当前节点 ToolRegistry 注册）"),
                deliverables: Vec::new(),
                model_images_count: 0,
                has_mcp_app: false,
            };
        };

        let access = access_label(tool.access()).to_string();
        let mut res = if let Err(arg_err) =
            mio_tools::validate_known_args(tool.as_ref(), &item.arguments)
        {
            ToolResult::err(arg_err)
        } else {
            let cancel = CancellationToken::new();
            let ctx = ToolCallContext {
                session_id: base.session_id.clone(),
                call_id: call_id.clone(),
                workspace_root: base.workspace_root.clone(),
                workspace_id: base.workspace_id.clone(),
                workenv_id: base.workenv_id.clone(),
                sandbox_mode: base.sandbox_mode,
                sandbox_allow_network: base.sandbox_allow_network,
                cancel: cancel.clone(),
                knowledge_base_id: base.knowledge_base_id.clone(),
                privileged_files: self.tools.privileged_files(),
            };
            match tokio::time::timeout(
                Duration::from_secs(timeout_secs),
                tool.invoke(&item.arguments, &ctx),
            )
            .await
            {
                Ok(r) => r,
                Err(_) => {
                    cancel.cancel();
                    ToolResult::err(format!("工具 '{name}' 执行超过 {timeout_secs}s 已超时取消"))
                }
            }
        };

        if name != "read_tool_output" {
            if let Some((spill_id, notice)) =
                self.tool_spills.maybe_spill(&base.session_id, &name, &res.text)
            {
                res.text = notice;
                if spill_id.is_some() {
                    self.tool_reveal
                        .reveal(&base.session_id, &["read_tool_output".to_string()]);
                }
            }
        }

        DebugToolCallOutcome {
            index,
            call_id,
            name,
            access,
            is_error: res.is_error,
            duration_ms: (now_epoch_ms() - started).max(0),
            text: res.text,
            deliverables: res.deliverables,
            model_images_count: res.model_images.len(),
            has_mcp_app: res.mcp_app.is_some(),
        }
    }
}

#[derive(Clone)]
struct ResolvedHarnessCtx {
    session_id: String,
    workspace_root: PathBuf,
    workspace_id: Option<String>,
    workenv_id: Option<String>,
    sandbox_mode: SandboxMode,
    sandbox_allow_network: bool,
    knowledge_base_id: Option<String>,
}
