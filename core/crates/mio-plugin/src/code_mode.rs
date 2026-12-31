//! 受控 **QuickJS Code Mode** 沙箱执行器（单次临时 Isolate，零持久化状态）：
//! - 严守 64 MiB 堆上限 + 256 KiB 栈上限 + 墙钟/取消字节码级中断守卫；
//! - 零宿主 IO、零网络、零文件系统、零插件桥；仅暴露 `mio.callTool(name, args)`（别名 `callTool`）、`mio.listTools()` 与 `console.log`；
//! - 让模型可在单回合内用几行标准 JS 组合多次工具调用、过滤/聚合大输出，大幅节省上下文 Token 与推理轮数。

use async_trait::async_trait;
use rquickjs::function::Async as JsAsync;
use rquickjs::{AsyncContext, AsyncRuntime, Function, Promise};
use serde_json::{json, Map, Value};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio_util::sync::CancellationToken;

pub const CODE_MODE_MEMORY_LIMIT: usize = 64 * 1024 * 1024;
pub const CODE_MODE_STACK_LIMIT: usize = 512 * 1024;
pub const CODE_MODE_DEFAULT_TIMEOUT_MS: u64 = 15_000;
pub const CODE_MODE_MAX_TIMEOUT_MS: u64 = 60_000;
pub const CODE_MODE_MAX_LOGS: usize = 100;

/// 宿主注入给 Code Mode 沙箱的工具回调（强制经过权限审批与当前工作区沙箱上下文）。
#[async_trait]
pub trait CodeModeToolInvoker: Send + Sync {
    fn list_available_tools(&self) -> Vec<String>;
    async fn call_tool(&self, name: &str, args: Map<String, Value>) -> Result<Value, String>;
}

/// Code Mode 执行结果。
#[derive(Debug, Clone)]
pub struct CodeModeOutput {
    pub value: Value,
    pub logs: Vec<String>,
    pub tool_calls: usize,
}

const CODE_MODE_PREAMBLE: &str = r#"
(function () {
  function __parse(raw) {
    const res = JSON.parse(raw);
    if (!res || !res.ok) {
      throw new Error((res && res.error) || "tool call failed");
    }
    return res.data;
  }
  async function callTool(name, args) {
    const raw = await __mio_cm_call(String(name || ""), JSON.stringify(args == null ? {} : args));
    return __parse(raw);
  }
  function listTools() {
    return JSON.parse(__mio_cm_list());
  }
  globalThis.callTool = callTool;
  globalThis.mio = Object.freeze({
    callTool,
    listTools,
  });
  function __fmtPart(p) {
    if (typeof p === "string") return p;
    try { return JSON.stringify(p); } catch (_) { return String(p); }
  }
  globalThis.console = Object.freeze({
    log: (...parts) => __mio_cm_log(parts.map(__fmtPart).join(" ")),
    warn: (...parts) => __mio_cm_log("[warn] " + parts.map(__fmtPart).join(" ")),
    error: (...parts) => __mio_cm_log("[error] " + parts.map(__fmtPart).join(" ")),
  });
})();
"#;

/// 在一次性洁净 QuickJS Isolate 内执行受控异步 JS 代码段。
pub async fn run_code_mode_script(
    code: &str,
    timeout_ms: u64,
    cancel: CancellationToken,
    invoker: Arc<dyn CodeModeToolInvoker>,
) -> Result<CodeModeOutput, String> {
    let trimmed = code.trim();
    if trimmed.is_empty() {
        return Err("code 参数不能为空。".to_string());
    }
    if cancel.is_cancelled() {
        return Err("Code Mode 执行已被用户取消。".to_string());
    }

    let timeout_ms = timeout_ms.clamp(500, CODE_MODE_MAX_TIMEOUT_MS);
    let runtime = AsyncRuntime::new().map_err(|e| format!("初始化 QuickJS Code Mode 失败：{e}"))?;
    runtime.set_memory_limit(CODE_MODE_MEMORY_LIMIT).await;
    runtime.set_max_stack_size(CODE_MODE_STACK_LIMIT).await;

    let started = Instant::now();
    let deadline_rel_ms = Arc::new(AtomicU64::new(timeout_ms));
    let abort_flag = Arc::new(AtomicBool::new(false));
    struct AbortOnDrop(Arc<AtomicBool>);
    impl Drop for AbortOnDrop {
        fn drop(&mut self) {
            self.0.store(true, Ordering::Relaxed);
        }
    }
    let _abort_on_drop = AbortOnDrop(abort_flag.clone());
    let cb_deadline = deadline_rel_ms.clone();
    let cb_abort = abort_flag.clone();
    runtime
        .set_interrupt_handler(Some(Box::new(move || {
            if cb_abort.load(Ordering::Relaxed) {
                return true;
            }
            let dl = cb_deadline.load(Ordering::Relaxed);
            started.elapsed().as_millis() as u64 >= dl
        })))
        .await;

    let context = AsyncContext::full(&runtime)
        .await
        .map_err(|e| format!("创建 QuickJS Code Mode 上下文失败：{e}"))?;

    let logs = Arc::new(Mutex::new(Vec::<String>::new()));
    let tool_calls = Arc::new(AtomicU64::new(0));

    let invoker_for_call = invoker.clone();
    let calls_counter = tool_calls.clone();
    let invoker_for_list = invoker.clone();
    let logs_for_cb = logs.clone();

    let setup_res: Result<(), String> = context
        .with(|ctx| {
            let globals = ctx.globals();

            let call_fn = Function::new(
                ctx.clone(),
                JsAsync(move |name: String, args_json: String| {
                    let inv = invoker_for_call.clone();
                    let cnt = calls_counter.clone();
                    async move {
                        cnt.fetch_add(1, Ordering::SeqCst);
                        let parsed_args = match serde_json::from_str::<Value>(&args_json) {
                            Ok(Value::Object(m)) => m,
                            Ok(Value::Null) => Map::new(),
                            Ok(_) => {
                                return json!({
                                    "ok": false,
                                    "error": "callTool 第二个参数必须为 JSON 对象"
                                })
                                .to_string();
                            }
                            Err(e) => {
                                return json!({
                                    "ok": false,
                                    "error": format!("callTool 参数 JSON 解析失败：{e}")
                                })
                                .to_string();
                            }
                        };
                        struct AbortHandleGuard(tokio::task::AbortHandle);
                        impl Drop for AbortHandleGuard {
                            fn drop(&mut self) {
                                self.0.abort();
                            }
                        }
                        let handle = tokio::spawn(async move {
                            inv.call_tool(&name, parsed_args).await
                        });
                        let _abort_guard = AbortHandleGuard(handle.abort_handle());
                        match handle.await {
                            Ok(Ok(data)) => json!({ "ok": true, "data": data }).to_string(),
                            Ok(Err(err)) => json!({ "ok": false, "error": err }).to_string(),
                            Err(join_err) => json!({
                                "ok": false,
                                "error": format!("Code Mode 工具任务异常：{join_err}")
                            })
                            .to_string(),
                        }
                    }
                }),
            )
            .map_err(|e| format!("注册 __mio_cm_call 失败：{e}"))?;
            globals
                .set("__mio_cm_call", call_fn)
                .map_err(|e| format!("绑定 __mio_cm_call 失败：{e}"))?;

            let list_fn = Function::new(ctx.clone(), move || {
                serde_json::to_string(&invoker_for_list.list_available_tools())
                    .unwrap_or_else(|_| "[]".to_string())
            })
            .map_err(|e| format!("注册 __mio_cm_list 失败：{e}"))?;
            globals
                .set("__mio_cm_list", list_fn)
                .map_err(|e| format!("绑定 __mio_cm_list 失败：{e}"))?;

            let log_fn = Function::new(ctx.clone(), move |msg: String| {
                if let Ok(mut g) = logs_for_cb.lock() {
                    if g.len() < CODE_MODE_MAX_LOGS {
                        let clipped: String = msg.chars().take(1_000).collect();
                        g.push(clipped);
                    }
                }
            })
            .map_err(|e| format!("注册 __mio_cm_log 失败：{e}"))?;
            globals
                .set("__mio_cm_log", log_fn)
                .map_err(|e| format!("绑定 __mio_cm_log 失败：{e}"))?;

            ctx.eval::<(), _>(CODE_MODE_PREAMBLE)
                .map_err(|e| format!("装载 Code Mode 前导脚本失败：{e}"))?;
            Ok(())
        })
        .await;
    setup_res?;

    let wrapped = format!(
        "(async () => {{\nconst __res = await (async () => {{\n{trimmed}\n}})();\nreturn JSON.stringify(__res === undefined ? null : __res);\n}})()"
    );

    let eval_fut = async {
        context
            .async_with(async |ctx| -> Result<Value, String> {
                let promise: Promise = ctx
                    .eval(wrapped.as_bytes())
                    .map_err(|e| format_cm_error(&ctx, "Code Mode 脚本语法/编译错误", e))?;
                let raw_json: String = promise
                    .into_future()
                    .await
                    .map_err(|e| format_cm_error(&ctx, "Code Mode 执行异常", e))?;
                let val =
                    serde_json::from_str::<Value>(&raw_json).unwrap_or(Value::String(raw_json));
                Ok(val)
            })
            .await
            .map_err(|e| format!("Code Mode 运行时异常：{e:?}"))?
    };

    let outcome = tokio::select! {
        res = eval_fut => res,
        _ = tokio::time::sleep(Duration::from_millis(timeout_ms + 40)) => {
            abort_flag.store(true, Ordering::Relaxed);
            Err(format!("Code Mode 脚本执行超时（>{timeout_ms}ms），已强行中止。"))
        }
        _ = cancel.cancelled() => {
            abort_flag.store(true, Ordering::Relaxed);
            Err("Code Mode 执行已被用户取消。".to_string())
        }
    };

    let value = outcome?;
    let collected_logs = logs.lock().map(|g| g.clone()).unwrap_or_default();
    Ok(CodeModeOutput {
        value,
        logs: collected_logs,
        tool_calls: tool_calls.load(Ordering::SeqCst) as usize,
    })
}

fn format_cm_error(ctx: &rquickjs::Ctx<'_>, prefix: &str, err: rquickjs::Error) -> String {
    if matches!(err, rquickjs::Error::Exception) {
        let exc = ctx.catch();
        if let Some(obj) = exc.as_object() {
            let msg: String = obj.get("message").unwrap_or_default();
            if !msg.is_empty() {
                return format!("{prefix}：{msg}");
            }
        }
        if let Ok(s) = exc.get::<String>() {
            return format!("{prefix}：{s}");
        }
    }
    format!("{prefix}：{err}")
}
