use async_trait::async_trait;
use mio_llm::ToolDefinition;
use mio_model::{PluginManifest, PluginToolSpec, ToolAccess};
use mio_tools::{Tool, ToolCallContext, ToolResult};
use serde_json::{json, Map, Value};
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::time::Duration;
use tokio::io::AsyncWriteExt;
use tokio::process::Command;

const DEFAULT_TIMEOUT_SECS: u64 = 15;

/// 跨进程 Node.js `--permission` JS 插件沙箱：
/// 优先以 `--permission --allow-fs-read=<plugin_dir>` 最小权限隔离拉起独立子进程执行插件 handler，
/// 严防宿主机越权，并带超时硬杀与 `kill_on_drop(true)` 保护。
#[derive(Debug, Clone)]
pub struct NodeJsSandbox {
    node_bin: String,
    timeout: Duration,
}

impl Default for NodeJsSandbox {
    fn default() -> Self {
        Self::new("node")
    }
}

impl NodeJsSandbox {
    pub fn new(node_bin: impl Into<String>) -> Self {
        Self {
            node_bin: node_bin.into(),
            timeout: Duration::from_secs(DEFAULT_TIMEOUT_SECS),
        }
    }

    pub async fn invoke_handler(
        &self,
        plugin_dir: &Path,
        entry_rel: &str,
        handler: &str,
        args: &Map<String, Value>,
        config: &Value,
    ) -> Result<String, String> {
        let entry_path = plugin_dir.join(entry_rel);
        if !entry_path.is_file() {
            return Err(format!("插件入口脚本不存在：{}", entry_path.display()));
        }

        let payload = json!({
            "entry": entry_path.to_string_lossy(),
            "handler": handler,
            "args": Value::Object(args.clone()),
            "config": config,
        })
        .to_string();

        // 强制要求 Node.js 支持 `--permission` 沙箱隔离，严禁静默降级裸跑
        match self.run_node(plugin_dir, &payload).await {
            Ok(out) => Ok(out),
            Err(e) if e.contains("bad option: --permission") => Err(
                "当前宿主机 Node.js 版本不支持 --permission 沙箱隔离，已拒绝无沙箱裸跑；请升级至 Node.js 22+。".to_string()
            ),
            Err(e) => Err(e),
        }
    }

    async fn run_node(&self, plugin_dir: &Path, payload: &str) -> Result<String, String> {
        let mut cmd = Command::new(&self.node_bin);
        cmd.arg("--permission")
            .arg(format!("--allow-fs-read={}", plugin_dir.display()))
            .arg("-e")
            .arg(BOOTSTRAP_RUNNER_JS)
            .current_dir(plugin_dir)
            .env_clear()
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        // 仅保留进程启动必需的最小系统环境变量，防止宿主机 API Key / 凭据泄漏给插件
        for keep in ["PATH", "Path", "SYSTEMROOT", "SystemRoot", "TEMP", "TMP", "HOME", "USERPROFILE", "PATHEXT", "COMSPEC"] {
            if let Ok(val) = std::env::var(keep) {
                cmd.env(keep, val);
            }
        }

        let mut child = cmd
            .spawn()
            .map_err(|e| format!("无法启动 Node.js 插件沙箱（{}）：{e}", self.node_bin))?;

        if let Some(mut stdin) = child.stdin.take() {
            let _ = stdin.write_all(payload.as_bytes()).await;
            let _ = stdin.shutdown().await;
        }

        let output = tokio::time::timeout(self.timeout, child.wait_with_output())
            .await
            .map_err(|_| format!("插件执行超时（>{}s）已强制终止。", self.timeout.as_secs()))?
            .map_err(|e| format!("读取插件沙箱输出失败：{e}"))?;

        if !output.status.success() {
            let stderr = String::from_utf8_lossy(&output.stderr).trim().to_string();
            return Err(if stderr.is_empty() {
                format!("插件沙箱异常退出：{}", output.status)
            } else {
                stderr
            });
        }

        let stdout = String::from_utf8_lossy(&output.stdout);
        let result_json = stdout
            .lines()
            .rev()
            .find_map(|line| line.strip_prefix(SANDBOX_RESULT_SENTINEL))
            .ok_or_else(|| "插件沙箱未返回标准结果哨兵，输出格式异常。".to_string())?;
        let val: Value = serde_json::from_str(result_json)
            .map_err(|e| format!("解析插件沙箱结果失败：{e}"))?;
        if val.get("ok").and_then(Value::as_bool) == Some(true) {
            let text = match val.get("result") {
                Some(Value::String(s)) => s.clone(),
                Some(other) => other.to_string(),
                None => String::new(),
            };
            return Ok(text);
        }
        Err(val
            .get("error")
            .and_then(Value::as_str)
            .unwrap_or("插件执行失败")
            .to_string())
    }
}

const SANDBOX_RESULT_SENTINEL: &str = "__MIO_SANDBOX_RESULT__:";

const BOOTSTRAP_RUNNER_JS: &str = r#"
const fs = require('fs');
(async () => {
  try {
    const raw = fs.readFileSync(0, 'utf8');
    const req = JSON.parse(raw);
    const mod = require(req.entry);
    const hasOwn = mod != null && Object.prototype.hasOwnProperty.call(mod, req.handler);
    const fn = hasOwn ? mod[req.handler] : (typeof mod === 'function' && (!req.handler || req.handler === 'default') ? mod : undefined);
    if (typeof fn !== 'function') {
      throw new Error('Handler not found: ' + req.handler);
    }
    const result = await fn(req.args || {}, { config: req.config || {} });
    process.stdout.write('\n__MIO_SANDBOX_RESULT__:' + JSON.stringify({ ok: true, result }) + '\n');
  } catch (err) {
    process.stdout.write('\n__MIO_SANDBOX_RESULT__:' + JSON.stringify({ ok: false, error: String(err && err.message || err) }) + '\n');
  }
})();
"#;

/// 将插件清单声明的单个工具桥接为 `mio_tools::Tool`，自动进入三档审批门禁与 Node 沙箱。
pub struct PluginToolAdapter {
    pub manifest: PluginManifest,
    pub tool: PluginToolSpec,
    pub plugin_dir: PathBuf,
    pub sandbox: NodeJsSandbox,
    pub config: Value,
}

#[async_trait]
impl Tool for PluginToolAdapter {
    fn name(&self) -> &str {
        &self.tool.name
    }

    fn access(&self) -> ToolAccess {
        ToolAccess::Write
    }

    fn definition(&self) -> ToolDefinition {
        ToolDefinition {
            name: self.tool.name.clone(),
            description: format!("[Plugin:{}] {}", self.manifest.name, self.tool.description),
            input_schema: self.tool.input_schema.clone(),
        }
    }

    async fn invoke(&self, args: &Map<String, Value>, _ctx: &ToolCallContext) -> ToolResult {
        let handler = if self.tool.handler.trim().is_empty() {
            self.tool.name.as_str()
        } else {
            self.tool.handler.as_str()
        };
        match self
            .sandbox
            .invoke_handler(&self.plugin_dir, &self.manifest.entry, handler, args, &self.config)
            .await
        {
            Ok(text) => ToolResult::ok(text),
            Err(e) => ToolResult::err(format!("插件工具执行失败：{e}")),
        }
    }
}
