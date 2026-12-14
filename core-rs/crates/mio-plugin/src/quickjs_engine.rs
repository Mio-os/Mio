//! 内嵌常驻 QuickJS 插件沙箱引擎（`rquickjs` + Tokio，零外部 Node.js 依赖）：
//! - 五端（Windows / Linux / macOS / Android / iOS）跑完全同一套 ES2023+ JS 引擎；
//! - 按 `(pluginId, scriptSha256, bridgesFingerprint)` 缓存常驻 Isolate，热调用微秒级完成；
//! - 单 Isolate 强制 64 MiB 堆上限 + 256 KiB 栈上限 + 墙钟/取消中断守卫（死循环与 OOM 立即强杀并自动驱逐重建）；
//! - 零宿主 IO 原语注入，全部能力统一走 `__mio_has` + `async __mio_call_raw` 权限门控异步桥（支持 `Promise.all` 真并发）。

use crate::host_bridge::{
    granted_bridge_names, safe_plugin_entry, PluginHostDispatcher, StandalonePluginDispatcher,
};
use crate::preamble::MIO_JS_PREAMBLE;
use async_trait::async_trait;
use mio_tools::JsSandboxBackend;
use rquickjs::function::Async as JsAsync;
use rquickjs::{AsyncContext, AsyncRuntime, Function, Promise};
use serde_json::{json, Map, Value};
use sha2::{Digest, Sha256};
use std::collections::{BTreeSet, HashMap};
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::Mutex as AsyncMutex;
use tokio_util::sync::CancellationToken;

pub const DEFAULT_MEMORY_LIMIT_BYTES: usize = 64 * 1024 * 1024;
pub const DEFAULT_STACK_LIMIT_BYTES: usize = 256 * 1024;
pub const DEFAULT_TIMEOUT_MS: u64 = 35_000;
pub const MAX_TIMEOUT_MS: u64 = 300_000;

/// 单次插件函数调用选项。
#[derive(Clone)]
pub struct PluginInvokeOptions {
    pub plugin_id: String,
    pub permissions: Vec<String>,
    pub timeout_ms: u64,
    pub cancel: CancellationToken,
}

impl PluginInvokeOptions {
    pub fn basic(plugin_id: impl Into<String>, permissions: Vec<String>) -> Self {
        Self {
            plugin_id: plugin_id.into(),
            permissions,
            timeout_ms: DEFAULT_TIMEOUT_MS,
            cancel: CancellationToken::new(),
        }
    }
}

struct CachedIsolate {
    fingerprint: String,
    #[allow(dead_code)]
    runtime: AsyncRuntime,
    context: AsyncContext,
    created_at: Instant,
    /// 相对 `created_at` 的截止毫秒数（`u64::MAX` 表示无截止）；由 QuickJS 字节码循环直接检查，零线程依赖、永不饿死。
    deadline_rel_ms: Arc<AtomicU64>,
    abort_flag: Arc<AtomicBool>,
    /// 每插件串行执行锁：同一插件内顺序执行防竞态，不同插件完全并行。
    exec_lock: AsyncMutex<()>,
}

/// 内嵌常驻 QuickJS 插件运行时池。
#[derive(Clone)]
pub struct QuickJsPluginRuntime {
    isolates: Arc<Mutex<HashMap<String, Arc<CachedIsolate>>>>,
    dispatcher: Arc<Mutex<Arc<dyn PluginHostDispatcher>>>,
    memory_limit: usize,
    stack_limit: usize,
}

impl QuickJsPluginRuntime {
    pub fn new(dispatcher: Arc<dyn PluginHostDispatcher>) -> Self {
        Self {
            isolates: Arc::new(Mutex::new(HashMap::new())),
            dispatcher: Arc::new(Mutex::new(dispatcher)),
            memory_limit: DEFAULT_MEMORY_LIMIT_BYTES,
            stack_limit: DEFAULT_STACK_LIMIT_BYTES,
        }
    }

    pub fn standalone(data_root: impl Into<std::path::PathBuf>) -> Self {
        Self::new(Arc::new(StandalonePluginDispatcher::open(data_root)))
    }

    pub fn with_memory_limit(mut self, bytes: usize) -> Self {
        self.memory_limit = bytes;
        self
    }

    /// 启动后可热替换完整宿主分发器（例如 `AgentKernel` 完成自举后注入全量领域桥）。
    pub fn set_dispatcher(&self, dispatcher: Arc<dyn PluginHostDispatcher>) {
        if let Ok(mut g) = self.dispatcher.lock() {
            *g = dispatcher;
        }
        self.evict_all();
    }

    fn current_dispatcher(&self) -> Arc<dyn PluginHostDispatcher> {
        self.dispatcher
            .lock()
            .expect("quickjs dispatcher lock poisoned")
            .clone()
    }

    /// 驱逐指定插件的常驻 Isolate（停用、卸载、改配置或异常恢复时调用）。
    pub fn evict(&self, plugin_id: &str) {
        if let Ok(mut guard) = self.isolates.lock() {
            if let Some(old) = guard.remove(plugin_id) {
                old.abort_flag.store(true, Ordering::Relaxed);
            }
        }
    }

    pub fn evict_all(&self) {
        if let Ok(mut guard) = self.isolates.lock() {
            for (_, old) in guard.drain() {
                old.abort_flag.store(true, Ordering::Relaxed);
            }
        }
    }

    async fn get_or_create_isolate(
        &self,
        plugin_id: &str,
        script: &str,
        permissions: &[String],
    ) -> Result<Arc<CachedIsolate>, String> {
        let granted = granted_bridge_names(permissions);
        let fp = compute_fingerprint(script, &granted);

        if let Ok(guard) = self.isolates.lock() {
            if let Some(existing) = guard.get(plugin_id) {
                if existing.fingerprint == fp && !existing.abort_flag.load(Ordering::Relaxed) {
                    return Ok(Arc::clone(existing));
                }
            }
        }

        let created = self
            .build_isolate(plugin_id, script, permissions, granted, fp)
            .await?;
        let arc = Arc::new(created);
        if let Ok(mut guard) = self.isolates.lock() {
            guard.insert(plugin_id.to_string(), Arc::clone(&arc));
        }
        Ok(arc)
    }

    async fn build_isolate(
        &self,
        plugin_id: &str,
        script: &str,
        permissions: &[String],
        granted: BTreeSet<String>,
        fingerprint: String,
    ) -> Result<CachedIsolate, String> {
        let runtime = AsyncRuntime::new()
            .map_err(|e| format!("创建 QuickJS 运行时失败：{e}"))?;
        runtime.set_memory_limit(self.memory_limit).await;
        runtime.set_max_stack_size(self.stack_limit).await;

        let created_at = Instant::now();
        let deadline_rel_ms = Arc::new(AtomicU64::new(u64::MAX));
        let abort_flag = Arc::new(AtomicBool::new(false));
        let flag_for_cb = Arc::clone(&abort_flag);
        let deadline_for_cb = Arc::clone(&deadline_rel_ms);
        runtime
            .set_interrupt_handler(Some(Box::new(move || {
                if flag_for_cb.load(Ordering::Relaxed) {
                    return true;
                }
                let limit = deadline_for_cb.load(Ordering::Relaxed);
                limit != u64::MAX && (created_at.elapsed().as_millis() as u64) >= limit
            })))
            .await;

        let context = AsyncContext::full(&runtime)
            .await
            .map_err(|e| format!("初始化 QuickJS 上下文失败：{e}"))?;

        let dispatcher = self.current_dispatcher();
        let pid_owned = plugin_id.to_string();
        let perms_owned = permissions.to_vec();
        let granted_for_has = granted.clone();
        let granted_for_call = granted;
        let script_owned = script.to_string();

        let init_res: Result<(), String> = context
            .async_with(async |ctx| -> Result<(), String> {
                let globals = ctx.globals();

                let has_fn = Function::new(ctx.clone(), move |name: String| -> bool {
                    granted_for_has.contains(&name)
                })
                .map_err(|e| format!("注册 __mio_has 失败：{e}"))?;
                globals
                    .set("__mio_has", has_fn)
                    .map_err(|e| format!("挂载 __mio_has 失败：{e}"))?;

                let call_fn = Function::new(
                    ctx.clone(),
                    JsAsync(move |bridge_name: String, args_json: String| {
                        let disp = Arc::clone(&dispatcher);
                        let pid = pid_owned.clone();
                        let perms = perms_owned.clone();
                        let allowed = granted_for_call.clone();
                        async move {
                            if !allowed.contains(&bridge_name) {
                                return json!({
                                    "ok": false,
                                    "e": format!("插件 '{pid}' 未获授权调用桥接方法 {bridge_name}")
                                })
                                .to_string();
                            }
                            let args: Vec<String> =
                                serde_json::from_str(&args_json).unwrap_or_default();
                            match disp.call_bridge(&pid, &perms, &bridge_name, args).await {
                                Ok(val) => json!({ "ok": true, "v": val }).to_string(),
                                Err(err) => json!({ "ok": false, "e": err }).to_string(),
                            }
                        }
                    }),
                )
                .map_err(|e| format!("注册 __mio_call_raw 失败：{e}"))?;
                globals
                    .set("__mio_call_raw", call_fn)
                    .map_err(|e| format!("挂载 __mio_call_raw 失败：{e}"))?;

                let bootstrap = format!(
                    r#"
const __mio_call = async (name, args) => {{
  const raw = await __mio_call_raw(String(name ?? ""), JSON.stringify(args || []));
  const env = JSON.parse(raw);
  if (!env.ok) throw new Error(env.e || "host bridge error");
  return env.v;
}};
globalThis.__mio_call = __mio_call;
{MIO_JS_PREAMBLE}
var module = {{ exports: {{}} }};
var exports = module.exports;
globalThis.module = module;
globalThis.exports = exports;
const __mio_builtin_globals = new Set(Object.getOwnPropertyNames(globalThis));
globalThis.__mio_builtin_globals = __mio_builtin_globals;
"#
                );
                ctx.eval::<(), _>(bootstrap)
                    .map_err(|e| format_js_error(&ctx, "初始化 mio 宿主桥失败", e))?;

                ctx.eval::<(), _>(script_owned)
                    .map_err(|e| format_js_error(&ctx, "加载插件脚本失败", e))?;

                Ok(())
            })
            .await
            .map_err(|e| format!("QuickJS 初始化任务失败：{e:?}"))?;

        init_res?;

        Ok(CachedIsolate {
            fingerprint,
            runtime,
            context,
            created_at,
            deadline_rel_ms,
            abort_flag,
            exec_lock: AsyncMutex::new(()),
        })
    }

    /// 在常驻 QuickJS 沙箱中执行指定插件文件内的异步/同步导出函数。
    pub async fn invoke_handler_with_options(
        &self,
        plugin_dir: &Path,
        entry_rel: &str,
        handler: &str,
        args: &Map<String, Value>,
        config: &Value,
        opts: &PluginInvokeOptions,
    ) -> Result<String, String> {
        let entry_path = safe_plugin_entry(plugin_dir, entry_rel)?;
        let script = std::fs::read_to_string(&entry_path)
            .map_err(|e| format!("读取插件脚本失败（{}）：{e}", entry_path.display()))?;
        self.invoke_script_handler(&script, handler, args, config, opts)
            .await
    }

    /// 直接对内存脚本文本执行指定函数（零磁盘 IO，方便单测与内联钩子）。
    pub async fn invoke_script_handler(
        &self,
        script: &str,
        handler: &str,
        args: &Map<String, Value>,
        config: &Value,
        opts: &PluginInvokeOptions,
    ) -> Result<String, String> {
        if is_forbidden_handler_name(handler) {
            return Err(format!("禁止调用原型链或内置保留函数名：{handler}"));
        }
        let isolate = self
            .get_or_create_isolate(&opts.plugin_id, script, &opts.permissions)
            .await?;

        let _serial_guard = isolate.exec_lock.lock().await;
        isolate.abort_flag.store(false, Ordering::Relaxed);

        let timeout_ms = opts.timeout_ms.clamp(50, MAX_TIMEOUT_MS);
        let timeout = Duration::from_millis(timeout_ms);
        let call_deadline_rel = (isolate.created_at.elapsed().as_millis() as u64).saturating_add(timeout_ms);
        isolate
            .deadline_rel_ms
            .store(call_deadline_rel, Ordering::Relaxed);
        let flag_for_cancel = Arc::clone(&isolate.abort_flag);
        let cancel_for_watchdog = opts.cancel.clone();
        let watchdog_done = Arc::new(AtomicBool::new(false));
        let watchdog_done_c = Arc::clone(&watchdog_done);
        let cancelled = Arc::new(AtomicBool::new(false));
        let cancelled_c = Arc::clone(&cancelled);

        let watchdog = tokio::spawn(async move {
            cancel_for_watchdog.cancelled().await;
            if !watchdog_done_c.load(Ordering::Relaxed) {
                cancelled_c.store(true, Ordering::Relaxed);
                flag_for_cancel.store(true, Ordering::Relaxed);
            }
        });

        let handler_json = serde_json::to_string(handler).map_err(|e| e.to_string())?;
        let args_json =
            serde_json::to_string(&Value::Object(args.clone())).map_err(|e| e.to_string())?;
        let cfg_json = serde_json::to_string(config).map_err(|e| e.to_string())?;

        // 同时兼容 CommonJS `module.exports[handler]` 与顶层函数声明 `globalThis[handler]`，
        // 但严格校验 `hasOwnProperty` 且排除加载前的内置全局符号，彻底封死原型链（如 `toString` / `constructor`）调用。
        let invoke_js = format!(
            r#"(async () => {{
  try {{
    const __name = {handler_json};
    const __hasOwn = Object.prototype.hasOwnProperty;
    const __mod = (globalThis.module && globalThis.module.exports) || null;
    let __fn = undefined;
    if (typeof __mod === "function") {{
      __fn = __mod;
    }} else if (__mod && typeof __mod === "object" && __hasOwn.call(__mod, __name)) {{
      __fn = __mod[__name];
    }}
    if (typeof __fn !== "function"
        && __hasOwn.call(globalThis, __name)
        && (!globalThis.__mio_builtin_globals || !globalThis.__mio_builtin_globals.has(__name))) {{
      __fn = globalThis[__name];
    }}
    if (typeof __fn !== "function") {{
      return JSON.stringify({{ ok: false, error: "插件缺少导出函数：" + __name }});
    }}
    const __args = {args_json};
    const __cfg = {cfg_json};
    const __res = await __fn(__args, {{ config: __cfg }});
    const __text = (__res === undefined || __res === null)
      ? ""
      : (typeof __res === "string" ? __res : JSON.stringify(__res));
    return JSON.stringify({{ ok: true, out: __text }});
  }} catch (__err) {{
    const __msg = (__err && (__err.message || String(__err))) || "JS execution error";
    return JSON.stringify({{ ok: false, error: String(__msg) }});
  }}
}})()"#
        );

        let eval_fut = async {
            isolate
                .context
                .async_with(async |ctx| -> Result<String, String> {
                    let promise: Promise = ctx
                        .eval(invoke_js)
                        .map_err(|e| format_js_error(&ctx, "构造插件调用失败", e))?;
                    let raw: String = promise
                        .into_future::<String>()
                        .await
                        .map_err(|e| format_js_error(&ctx, "插件执行异常", e))?;
                    Ok(raw)
                })
                .await
                .map_err(|e| format!("QuickJS 异步任务中断：{e:?}"))?
        };

        let mut timed_out_flag = false;
        let result = tokio::select! {
            res = eval_fut => res,
            _ = tokio::time::sleep(timeout + Duration::from_millis(200)) => {
                timed_out_flag = true;
                isolate.abort_flag.store(true, Ordering::Relaxed);
                Err(format!("插件执行超时（>{}ms）", opts.timeout_ms))
            }
            _ = opts.cancel.cancelled() => {
                cancelled.store(true, Ordering::Relaxed);
                isolate.abort_flag.store(true, Ordering::Relaxed);
                Err("插件执行已取消".to_string())
            }
        };

        watchdog_done.store(true, Ordering::Relaxed);
        watchdog.abort();
        let hit_deadline = (isolate.created_at.elapsed().as_millis() as u64) >= call_deadline_rel;
        isolate.deadline_rel_ms.store(u64::MAX, Ordering::Relaxed);

        if cancelled.load(Ordering::Relaxed) {
            drop(_serial_guard);
            self.evict(&opts.plugin_id);
            return Err("插件执行已取消".to_string());
        }
        if timed_out_flag || (result.is_err() && hit_deadline) {
            drop(_serial_guard);
            self.evict(&opts.plugin_id);
            return Err(format!("插件执行超时（>{}ms）", opts.timeout_ms));
        }

        let raw = match result {
            Ok(s) => s,
            Err(e) => {
                // OOM / 引擎级中断后驱逐旧 Isolate，保障下次调用干净重建
                drop(_serial_guard);
                self.evict(&opts.plugin_id);
                return Err(e);
            }
        };

        let parsed: Value = serde_json::from_str(&raw)
            .map_err(|e| format!("插件返回封包解析失败：{e}（raw={raw}）"))?;
        if parsed.get("ok").and_then(Value::as_bool) == Some(true) {
            Ok(parsed
                .get("out")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string())
        } else {
            let err = parsed
                .get("error")
                .and_then(Value::as_str)
                .unwrap_or("插件执行失败")
                .to_string();
            if err.to_ascii_lowercase().contains("out of memory")
                || err.to_ascii_lowercase().contains("interrupted")
            {
                drop(_serial_guard);
                self.evict(&opts.plugin_id);
            }
            Err(err)
        }
    }
}

#[async_trait]
impl JsSandboxBackend for QuickJsPluginRuntime {
    fn engine_name(&self) -> &str {
        "quickjs-embedded"
    }

    async fn invoke_handler(
        &self,
        plugin_dir: &Path,
        entry_rel: &str,
        handler: &str,
        args: &Map<String, Value>,
        config: &Value,
    ) -> Result<String, String> {
        let plugin_id = plugin_dir
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("plugin")
            .to_string();
        let perms = read_manifest_permissions(plugin_dir);
        let opts = PluginInvokeOptions::basic(plugin_id, perms);
        self.invoke_handler_with_options(plugin_dir, entry_rel, handler, args, config, &opts)
            .await
    }
}

fn read_manifest_permissions(plugin_dir: &Path) -> Vec<String> {
    let raw = std::fs::read_to_string(plugin_dir.join("manifest.json")).ok();
    raw.and_then(|s| serde_json::from_str::<Value>(&s).ok())
        .and_then(|v| {
            v.get("permissions").and_then(Value::as_array).map(|arr| {
                arr.iter()
                    .filter_map(|x| x.as_str().map(ToOwned::to_owned))
                    .collect()
            })
        })
        .unwrap_or_default()
}

fn is_forbidden_handler_name(name: &str) -> bool {
    let trimmed = name.trim();
    trimmed.is_empty()
        || matches!(
            trimmed,
            "__proto__"
                | "constructor"
                | "prototype"
                | "toString"
                | "valueOf"
                | "hasOwnProperty"
                | "isPrototypeOf"
                | "propertyIsEnumerable"
                | "toLocaleString"
                | "eval"
                | "Function"
                | "globalThis"
                | "mio"
                | "__mio_call"
                | "__mio_call_raw"
                | "__mio_has"
                | "__mio_builtin_globals"
        )
}

fn compute_fingerprint(script: &str, granted: &BTreeSet<String>) -> String {
    let mut hasher = Sha256::new();
    hasher.update(script.as_bytes());
    hasher.update(b"\0");
    for g in granted {
        hasher.update(g.as_bytes());
        hasher.update(b",");
    }
    format!("{:x}", hasher.finalize())
}

fn format_js_error(ctx: &rquickjs::Ctx<'_>, prefix: &str, err: rquickjs::Error) -> String {
    if matches!(err, rquickjs::Error::Exception) {
        let exc = ctx.catch();
        if let Some(obj) = exc.as_object() {
            let msg: String = obj.get("message").unwrap_or_default();
            let stack: String = obj.get("stack").unwrap_or_default();
            if !msg.is_empty() {
                return if stack.is_empty() {
                    format!("{prefix}：{msg}")
                } else {
                    format!("{prefix}：{msg} ({})", stack.lines().next().unwrap_or(""))
                };
            }
        }
        if let Ok(s) = exc.get::<String>() {
            return format!("{prefix}：{s}");
        }
    }
    format!("{prefix}：{err}")
}
