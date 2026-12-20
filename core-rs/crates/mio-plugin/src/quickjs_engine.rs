//! 内嵌常驻 QuickJS 插件沙箱引擎（`rquickjs` + Tokio，零外部 Node.js 依赖）：
//! - 五端（Windows / Linux / macOS / Android / iOS）跑完全同一套 ES2023+ JS 引擎；
//! - 按 `(pluginId, scriptSha256, bridgesFingerprint)` 缓存常驻 Isolate，热调用微秒级完成；
//! - 单 Isolate 强制 64 MiB 堆上限 + 256 KiB 栈上限 + 墙钟/取消中断守卫（死循环与 OOM 立即强杀并自动驱逐重建）；
//! - 零宿主 IO 原语注入，全部能力统一走 `__mio_has` + `async __mio_call_raw` 权限门控异步桥（支持 `Promise.all` 真并发）。

use crate::host_bridge::{
    granted_bridge_names, safe_plugin_entry, PluginHostDispatcher, StandalonePluginDispatcher,
};
use crate::preamble::MIO_JS_PREAMBLE;
use crate::web_polyfills::WEB_API_POLYFILLS;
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
/// 内存中最多热驻留的 QuickJS Isolate 数（超出按 LRU 淘汰最久未用的空闲实例，防止多插件叠加吃光手机 RAM）。
pub const DEFAULT_MAX_CACHED_ISOLATES: usize = 6;
/// 空闲 Isolate 自动回收超时（默认 5 分钟；下次调用时按指纹毫秒级重建）。
pub const DEFAULT_IDLE_ISOLATE_TTL: Duration = Duration::from_secs(300);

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
    /// 最近使用时间（相对 `QuickJsPluginRuntime::epoch` 的单调毫秒数），用于 LRU + 空闲 TTL 驱逐。
    last_used_ms: AtomicU64,
    /// 相对 `created_at` 的截止毫秒数（`u64::MAX` 表示无截止）；由 QuickJS 字节码循环直接检查，零线程依赖、永不饿死。
    deadline_rel_ms: Arc<AtomicU64>,
    abort_flag: Arc<AtomicBool>,
    /// 单调驱逐标记（置 true 后永不复位）：防止等待 `exec_lock` 的并发调用在旧 Isolate 已被取消/超时/OOM/驱逐后清除 `abort_flag` 并继续在脏实例上执行。
    evicted: AtomicBool,
    /// 每插件串行执行锁：同一插件内顺序执行防竞态，不同插件完全并行。
    exec_lock: Arc<AsyncMutex<()>>,
}

/// 内嵌常驻 QuickJS 插件运行时池。
#[derive(Clone)]
pub struct QuickJsPluginRuntime {
    isolates: Arc<Mutex<HashMap<String, Arc<CachedIsolate>>>>,
    dispatcher: Arc<Mutex<Arc<dyn PluginHostDispatcher>>>,
    epoch: Instant,
    memory_limit: usize,
    stack_limit: usize,
    max_isolates: usize,
    idle_ttl: Duration,
}

impl QuickJsPluginRuntime {
    pub fn new(dispatcher: Arc<dyn PluginHostDispatcher>) -> Self {
        Self {
            isolates: Arc::new(Mutex::new(HashMap::new())),
            dispatcher: Arc::new(Mutex::new(dispatcher)),
            epoch: Instant::now(),
            memory_limit: DEFAULT_MEMORY_LIMIT_BYTES,
            stack_limit: DEFAULT_STACK_LIMIT_BYTES,
            max_isolates: DEFAULT_MAX_CACHED_ISOLATES,
            idle_ttl: DEFAULT_IDLE_ISOLATE_TTL,
        }
    }

    pub fn standalone(data_root: impl Into<std::path::PathBuf>) -> Self {
        Self::new(Arc::new(StandalonePluginDispatcher::open(data_root)))
    }

    pub fn with_memory_limit(mut self, bytes: usize) -> Self {
        self.memory_limit = bytes;
        self
    }

    pub fn with_max_isolates(mut self, max_isolates: usize) -> Self {
        self.max_isolates = max_isolates.max(1);
        self
    }

    pub fn with_idle_ttl(mut self, ttl: Duration) -> Self {
        self.idle_ttl = ttl;
        self
    }

    fn now_rel_ms(&self) -> u64 {
        self.epoch.elapsed().as_millis() as u64
    }

    pub fn cached_isolate_count(&self) -> usize {
        self.isolates.lock().map(|g| g.len()).unwrap_or(0)
    }

    /// 驱逐全部超过 `idle_ttl` 且当前未在执行中的空闲 Isolate，返回回收个数。
    pub fn evict_idle(&self) -> usize {
        let ttl_ms = self.idle_ttl.as_millis() as u64;
        if ttl_ms == 0 {
            return 0;
        }
        let now_ms = self.now_rel_ms();
        let Ok(mut guard) = self.isolates.lock() else {
            return 0;
        };
        let stale_keys: Vec<String> = guard
            .iter()
            .filter(|(_, iso)| {
                let last = iso.last_used_ms.load(Ordering::Relaxed);
                now_ms.saturating_sub(last) >= ttl_ms && iso.exec_lock.try_lock().is_ok()
            })
            .map(|(k, _)| k.clone())
            .collect();
        let mut evicted = 0;
        for key in stale_keys {
            if let Some(old) = guard.remove(&key) {
                old.evicted.store(true, Ordering::Release);
                old.abort_flag.store(true, Ordering::Relaxed);
                evicted += 1;
            }
        }
        evicted
    }

    /// 内存紧迫压力下（如 Android `onTrimMemory`）立即驱逐全部当前未在执行的空闲 Isolate，返回回收个数。
    pub fn evict_all_idle(&self) -> usize {
        let Ok(mut guard) = self.isolates.lock() else {
            return 0;
        };
        let idle_keys: Vec<String> = guard
            .iter()
            .filter(|(_, iso)| iso.exec_lock.try_lock().is_ok())
            .map(|(k, _)| k.clone())
            .collect();
        let mut evicted = 0;
        for key in idle_keys {
            if let Some(old) = guard.remove(&key) {
                old.evicted.store(true, Ordering::Release);
                old.abort_flag.store(true, Ordering::Relaxed);
                evicted += 1;
            }
        }
        evicted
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
                old.evicted.store(true, Ordering::Release);
                old.abort_flag.store(true, Ordering::Relaxed);
            }
        }
    }

    /// 仅当缓存槽位仍指向同一 Isolate 实例时才驱逐，防止旧调用失败时误删并发重建的新 Isolate。
    fn evict_if_same(&self, plugin_id: &str, target: &Arc<CachedIsolate>) {
        target.evicted.store(true, Ordering::Release);
        target.abort_flag.store(true, Ordering::Relaxed);
        if let Ok(mut guard) = self.isolates.lock() {
            if guard.get(plugin_id).is_some_and(|cur| Arc::ptr_eq(cur, target)) {
                guard.remove(plugin_id);
            }
        }
    }

    pub fn evict_all(&self) {
        if let Ok(mut guard) = self.isolates.lock() {
            for (_, old) in guard.drain() {
                old.evicted.store(true, Ordering::Release);
                old.abort_flag.store(true, Ordering::Relaxed);
            }
        }
    }

    async fn get_or_create_isolate(
        &self,
        plugin_id: &str,
        script: &str,
        permissions: &[String],
        timeout_ms: u64,
        cancel: &CancellationToken,
    ) -> Result<Arc<CachedIsolate>, String> {
        if cancel.is_cancelled() {
            return Err("插件执行已取消".to_string());
        }
        let _ = self.evict_idle();
        let granted = granted_bridge_names(permissions);
        let fp = compute_fingerprint(script, &granted, permissions);
        let now_ms = self.now_rel_ms();

        if let Ok(guard) = self.isolates.lock() {
            if let Some(existing) = guard.get(plugin_id) {
                if existing.fingerprint == fp
                    && !existing.evicted.load(Ordering::Acquire)
                    && !existing.abort_flag.load(Ordering::Relaxed)
                {
                    existing.last_used_ms.store(now_ms, Ordering::Relaxed);
                    return Ok(Arc::clone(existing));
                }
            }
        }

        let created = self
            .build_isolate(plugin_id, script, permissions, granted, fp, timeout_ms, cancel)
            .await?;
        let arc = Arc::new(created);
        if let Ok(mut guard) = self.isolates.lock() {
            while guard.len() >= self.max_isolates && !guard.contains_key(plugin_id) {
                let lru_key = guard
                    .iter()
                    .filter(|(k, iso)| k.as_str() != plugin_id && iso.exec_lock.try_lock().is_ok())
                    .min_by_key(|(_, iso)| iso.last_used_ms.load(Ordering::Relaxed))
                    .map(|(k, _)| k.clone());
                let Some(key) = lru_key else {
                    break;
                };
                if let Some(old) = guard.remove(&key) {
                    old.evicted.store(true, Ordering::Release);
                    old.abort_flag.store(true, Ordering::Relaxed);
                }
            }
            guard.insert(plugin_id.to_string(), Arc::clone(&arc));
        }
        Ok(arc)
    }

    #[allow(clippy::too_many_arguments)]
    async fn build_isolate(
        &self,
        plugin_id: &str,
        script: &str,
        permissions: &[String],
        granted: BTreeSet<String>,
        fingerprint: String,
        timeout_ms: u64,
        cancel: &CancellationToken,
    ) -> Result<CachedIsolate, String> {
        let runtime = AsyncRuntime::new()
            .map_err(|e| format!("创建 QuickJS 运行时失败：{e}"))?;
        runtime.set_memory_limit(self.memory_limit).await;
        runtime.set_max_stack_size(self.stack_limit).await;

        let created_at = Instant::now();
        let deadline_rel_ms = Arc::new(AtomicU64::new(timeout_ms));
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

        let watchdog_done = Arc::new(AtomicBool::new(false));
        let cancelled = Arc::new(AtomicBool::new(false));
        let watchdog = spawn_cancel_watchdog(
            cancel.clone(),
            Arc::clone(&watchdog_done),
            Arc::clone(&cancelled),
            Arc::clone(&abort_flag),
        );
        let run_guard = IsolateRunGuard::new(
            Arc::clone(&abort_flag),
            Arc::clone(&deadline_rel_ms),
            Arc::clone(&watchdog_done),
            watchdog,
        );

        let init_fut = async {
            context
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
{WEB_API_POLYFILLS}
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
                .map_err(|e| format!("QuickJS 初始化任务失败：{e:?}"))?
        };

        let mut timed_out_flag = false;
        let init_res = tokio::select! {
            res = init_fut => res,
            _ = tokio::time::sleep(Duration::from_millis(timeout_ms) + Duration::from_millis(200)) => {
                timed_out_flag = true;
                abort_flag.store(true, Ordering::Relaxed);
                Err(format!("加载插件脚本超时（>{timeout_ms}ms）"))
            }
            _ = cancel.cancelled() => {
                cancelled.store(true, Ordering::Relaxed);
                abort_flag.store(true, Ordering::Relaxed);
                Err("插件执行已取消".to_string())
            }
        };

        let hit_deadline = (created_at.elapsed().as_millis() as u64) >= timeout_ms;
        run_guard.disarm();

        if cancelled.load(Ordering::Relaxed) {
            return Err("插件执行已取消".to_string());
        }
        if timed_out_flag || (init_res.is_err() && hit_deadline) {
            return Err(format!("加载插件脚本超时（>{timeout_ms}ms）"));
        }

        init_res?;

        Ok(CachedIsolate {
            fingerprint,
            runtime,
            context,
            created_at,
            last_used_ms: AtomicU64::new(self.now_rel_ms()),
            deadline_rel_ms,
            abort_flag,
            evicted: AtomicBool::new(false),
            exec_lock: Arc::new(AsyncMutex::new(())),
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
        let plugin_dir_owned = plugin_dir.to_path_buf();
        let entry_rel_owned = entry_rel.to_string();
        let entry_path = tokio::task::spawn_blocking(move || {
            safe_plugin_entry(&plugin_dir_owned, &entry_rel_owned)
        })
        .await
        .map_err(|e| format!("校验插件入口路径任务失败：{e}"))??;
        let script = tokio::task::spawn_blocking(move || {
            crate::store_fs::read_to_string_bounded(&entry_path, 8 * 1024 * 1024)
                .map_err(|e| format!("读取插件脚本失败（{}）：{e}", entry_path.display()))
        })
        .await
        .map_err(|e| format!("读取插件脚本任务失败：{e}"))??;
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
        if opts.cancel.is_cancelled() {
            return Err("插件执行已取消".to_string());
        }
        let timeout_ms = opts.timeout_ms.clamp(50, MAX_TIMEOUT_MS);
        let timeout = Duration::from_millis(timeout_ms);
        let mut attempts = 0usize;
        let (isolate, _serial_guard) = loop {
            attempts += 1;
            let iso = self
                .get_or_create_isolate(
                    &opts.plugin_id,
                    script,
                    &opts.permissions,
                    timeout_ms,
                    &opts.cancel,
                )
                .await?;
            let guard = tokio::select! {
                guard = Arc::clone(&iso.exec_lock).lock_owned() => guard,
                _ = opts.cancel.cancelled() => {
                    return Err("插件执行已取消".to_string());
                }
                _ = tokio::time::sleep(timeout) => {
                    return Err(format!("插件执行超时（>{}ms）", opts.timeout_ms));
                }
            };
            if iso.evicted.load(Ordering::Acquire) {
                drop(guard);
                if attempts >= 3 {
                    return Err("插件运行实例正在重建，请稍后重试".to_string());
                }
                continue;
            }
            break (iso, guard);
        };
        isolate.abort_flag.store(false, Ordering::Relaxed);

        let call_deadline_rel =
            (isolate.created_at.elapsed().as_millis() as u64).saturating_add(timeout_ms);
        isolate
            .deadline_rel_ms
            .store(call_deadline_rel, Ordering::Relaxed);
        let watchdog_done = Arc::new(AtomicBool::new(false));
        let cancelled = Arc::new(AtomicBool::new(false));
        let watchdog = spawn_cancel_watchdog(
            opts.cancel.clone(),
            Arc::clone(&watchdog_done),
            Arc::clone(&cancelled),
            Arc::clone(&isolate.abort_flag),
        );
        let run_guard = IsolateRunGuard::new(
            Arc::clone(&isolate.abort_flag),
            Arc::clone(&isolate.deadline_rel_ms),
            Arc::clone(&watchdog_done),
            watchdog,
        );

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

        let hit_deadline = (isolate.created_at.elapsed().as_millis() as u64) >= call_deadline_rel;
        run_guard.disarm();
        isolate
            .last_used_ms
            .store(self.now_rel_ms(), Ordering::Relaxed);

        if cancelled.load(Ordering::Relaxed) {
            isolate.evicted.store(true, Ordering::Release);
            drop(_serial_guard);
            self.evict_if_same(&opts.plugin_id, &isolate);
            return Err("插件执行已取消".to_string());
        }
        if timed_out_flag || (result.is_err() && hit_deadline) {
            isolate.evicted.store(true, Ordering::Release);
            drop(_serial_guard);
            self.evict_if_same(&opts.plugin_id, &isolate);
            return Err(format!("插件执行超时（>{}ms）", opts.timeout_ms));
        }

        let raw = match result {
            Ok(s) => s,
            Err(e) => {
                // OOM / 引擎级中断后驱逐旧 Isolate，保障下次调用干净重建
                isolate.evicted.store(true, Ordering::Release);
                drop(_serial_guard);
                self.evict_if_same(&opts.plugin_id, &isolate);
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
                isolate.evicted.store(true, Ordering::Release);
                drop(_serial_guard);
                self.evict_if_same(&opts.plugin_id, &isolate);
            }
            Err(err)
        }
    }
}

struct IsolateRunGuard {
    abort_flag: Arc<AtomicBool>,
    deadline_rel_ms: Arc<AtomicU64>,
    watchdog_done: Arc<AtomicBool>,
    watchdog: Option<tokio::task::JoinHandle<()>>,
    disarmed: bool,
}

impl IsolateRunGuard {
    fn new(
        abort_flag: Arc<AtomicBool>,
        deadline_rel_ms: Arc<AtomicU64>,
        watchdog_done: Arc<AtomicBool>,
        watchdog: tokio::task::JoinHandle<()>,
    ) -> Self {
        Self {
            abort_flag,
            deadline_rel_ms,
            watchdog_done,
            watchdog: Some(watchdog),
            disarmed: false,
        }
    }

    fn disarm(mut self) {
        self.disarmed = true;
        self.watchdog_done.store(true, Ordering::Relaxed);
        if let Some(handle) = self.watchdog.take() {
            handle.abort();
        }
        self.deadline_rel_ms.store(u64::MAX, Ordering::Relaxed);
    }
}

impl Drop for IsolateRunGuard {
    fn drop(&mut self) {
        self.watchdog_done.store(true, Ordering::Relaxed);
        if let Some(handle) = self.watchdog.take() {
            handle.abort();
        }
        if !self.disarmed {
            self.abort_flag.store(true, Ordering::Relaxed);
            self.deadline_rel_ms.store(u64::MAX, Ordering::Relaxed);
        }
    }
}

fn spawn_cancel_watchdog(
    cancel: CancellationToken,
    watchdog_done: Arc<AtomicBool>,
    cancelled: Arc<AtomicBool>,
    abort_flag: Arc<AtomicBool>,
) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        cancel.cancelled().await;
        if !watchdog_done.load(Ordering::Relaxed) {
            cancelled.store(true, Ordering::Relaxed);
            abort_flag.store(true, Ordering::Relaxed);
        }
    })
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

fn compute_fingerprint(script: &str, granted: &BTreeSet<String>, permissions: &[String]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(script.as_bytes());
    hasher.update(b"\0");
    for g in granted {
        hasher.update(g.as_bytes());
        hasher.update(b",");
    }
    // 同时把规范化后的细粒度权限列表纳入指纹：避免 `http` 降权为 `http:a.com` 时命中旧 Isolate 闭包缓存
    hasher.update(b"\0");
    let normalized_perms: BTreeSet<String> = permissions
        .iter()
        .map(|p| p.trim().to_ascii_lowercase())
        .filter(|p| !p.is_empty())
        .collect();
    for p in normalized_perms {
        hasher.update(p.as_bytes());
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

#[cfg(test)]
mod pool_tests {
    use super::*;

    #[tokio::test]
    async fn lru_cap_and_idle_ttl_evict_isolates_and_rebuild_cleanly() {
        let dir = std::env::temp_dir().join(format!("mio-qjs-pool-{}", uuid::Uuid::new_v4()));
        let rt = QuickJsPluginRuntime::standalone(&dir)
            .with_max_isolates(2)
            .with_idle_ttl(Duration::from_millis(40));
        let script = r#"module.exports = { ping: (args) => "pong:" + (args.id || "") };"#;

        for id in ["p1", "p2", "p3"] {
            let mut args = Map::new();
            args.insert("id".into(), json!(id));
            let out = rt
                .invoke_script_handler(script, "ping", &args, &json!({}), &PluginInvokeOptions::basic(id, vec![]))
                .await
                .unwrap();
            assert_eq!(out, format!("pong:{id}"));
            tokio::time::sleep(Duration::from_millis(5)).await;
        }
        assert_eq!(rt.cached_isolate_count(), 2, "超过 max_isolates=2 必须按 LRU 淘汰最旧 Isolate");

        // 1. 超过 idle_ttl 后调用 evict_idle 必须释放全部空闲 Isolate
        tokio::time::sleep(Duration::from_millis(55)).await;
        let evicted = rt.evict_idle();
        assert_eq!(evicted, 2);
        assert_eq!(rt.cached_isolate_count(), 0);

        // 2. 驱逐后再次调用同一插件应透明重建并正确返回
        let mut args = Map::new();
        args.insert("id".into(), json!("p1-reborn"));
        let out = rt
            .invoke_script_handler(script, "ping", &args, &json!({}), &PluginInvokeOptions::basic("p1", vec![]))
            .await
            .unwrap();
        assert_eq!(out, "pong:p1-reborn");
        assert_eq!(rt.cached_isolate_count(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn invoke_handler_with_options_runs_valid_main_js_and_rejects_symlink_escape() {
        let base = std::env::temp_dir().join(format!("mio-qjs-entry-{}", uuid::Uuid::new_v4()));
        let plugin_dir = base.join("plugin");
        let outside_dir = base.join("outside");
        std::fs::create_dir_all(&plugin_dir).unwrap();
        std::fs::create_dir_all(&outside_dir).unwrap();
        std::fs::write(
            plugin_dir.join("main.js"),
            r#"module.exports = { greet: (a) => "hi:" + (a.who || "") };"#,
        )
        .unwrap();
        let outside_js = outside_dir.join("evil.js");
        std::fs::write(&outside_js, r#"module.exports = { greet: () => "pwned" };"#).unwrap();

        let rt = QuickJsPluginRuntime::standalone(&base);
        let opts = PluginInvokeOptions::basic("entry-sec", vec![]);
        let mut args = Map::new();
        args.insert("who".into(), json!("mio"));

        // 正例：合法的目录内 main.js 通过 spawn_blocking 校验并成功执行
        let ok = rt
            .invoke_handler_with_options(&plugin_dir, "main.js", "greet", &args, &json!({}), &opts)
            .await
            .expect("valid main.js must execute cleanly");
        assert_eq!(ok, "hi:mio");

        // 反例：逃逸 plugin_dir 的符号链接 / NTFS Junction 入口必须在执行前拦截
        struct LinkCleanup(std::path::PathBuf, bool);
        impl Drop for LinkCleanup {
            fn drop(&mut self) {
                if self.1 {
                    let _ = std::fs::remove_dir(&self.0);
                } else {
                    let _ = std::fs::remove_file(&self.0);
                }
            }
        }
        #[cfg(unix)]
        let (escape_rel, _link_guard) = {
            let link = plugin_dir.join("escape.js");
            std::os::unix::fs::symlink(&outside_js, &link).unwrap();
            ("escape.js".to_string(), LinkCleanup(link, false))
        };
        #[cfg(windows)]
        let (escape_rel, _link_guard) = {
            let link = plugin_dir.join("escape.js");
            if std::os::windows::fs::symlink_file(&outside_js, &link).is_ok() {
                ("escape.js".to_string(), LinkCleanup(link, false))
            } else {
                let junc = plugin_dir.join("escape_dir");
                let out = std::process::Command::new("cmd")
                    .args(["/C", "mklink", "/J"])
                    .arg(&junc)
                    .arg(&outside_dir)
                    .output()
                    .unwrap();
                assert!(out.status.success(), "mklink /J must succeed on Windows");
                ("escape_dir/evil.js".to_string(), LinkCleanup(junc, true))
            }
        };

        let err = rt
            .invoke_handler_with_options(
                &plugin_dir,
                &escape_rel,
                "greet",
                &args,
                &json!({}),
                &opts,
            )
            .await
            .expect_err("escaping symlink entrypoint must be rejected");
        assert!(
            err.contains("越界") || err.contains("安全拦截"),
            "unexpected error: {err}"
        );

        drop(_link_guard);
        let _ = std::fs::remove_dir_all(&base);
    }

    #[tokio::test]
    async fn top_level_infinite_loop_in_plugin_script_respects_timeout_and_cancel() {
        let dir = std::env::temp_dir().join(format!("mio-qjs-loop-{}", uuid::Uuid::new_v4()));
        let rt = QuickJsPluginRuntime::standalone(&dir);
        let args = Map::new();
        let mut opts = PluginInvokeOptions::basic("loop-plugin", vec![]);
        opts.timeout_ms = 120;

        let err = rt
            .invoke_script_handler("while (true) {}", "run", &args, &json!({}), &opts)
            .await
            .expect_err("top-level infinite loop must time out");
        assert!(err.contains("超时"), "expected timeout error, got: {err}");
        assert_eq!(rt.cached_isolate_count(), 0);

        let cancel = CancellationToken::new();
        cancel.cancel();
        let mut cancel_opts = PluginInvokeOptions::basic("cancel-plugin", vec![]);
        cancel_opts.cancel = cancel;
        let cerr = rt
            .invoke_script_handler("while (true) {}", "run", &args, &json!({}), &cancel_opts)
            .await
            .expect_err("pre-cancelled token must abort immediately");
        assert!(cerr.contains("取消"), "expected cancel error, got: {cerr}");

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn scoped_permission_change_invalidates_cached_isolate() {
        struct EchoPermsDispatcher;

        #[async_trait::async_trait]
        impl PluginHostDispatcher for EchoPermsDispatcher {
            async fn call_bridge(
                &self,
                _plugin_id: &str,
                permissions: &[String],
                bridge_name: &str,
                _args: Vec<String>,
            ) -> Result<Option<String>, String> {
                if bridge_name == "__mio_http_request" {
                    return Ok(Some(
                        serde_json::json!({
                            "ok": true,
                            "status": 200,
                            "headers": {},
                            "body": permissions.join("|")
                        })
                        .to_string(),
                    ));
                }
                Ok(Some("ok".to_string()))
            }
        }

        let rt = QuickJsPluginRuntime::new(Arc::new(EchoPermsDispatcher));
        let script = r#"
            module.exports = {
                probe: async () => {
                    const r = await mio.http.request({ url: "https://api.example.com" });
                    return r.body;
                }
            };
        "#;
        let args = Map::new();

        let opts_wide = PluginInvokeOptions::basic("perm-scope-plugin", vec!["http".to_string()]);
        let out_wide = rt
            .invoke_script_handler(script, "probe", &args, &json!({}), &opts_wide)
            .await
            .expect("wide http call must succeed");
        assert_eq!(out_wide, "http");

        // 同脚本、同 bridge 集合（均为 __mio_http_request），但细粒度白名单收窄后必须立刻击穿缓存重建 Isolate
        let opts_narrow = PluginInvokeOptions::basic(
            "perm-scope-plugin",
            vec!["http:only.example.com".to_string()],
        );
        let out_narrow = rt
            .invoke_script_handler(script, "probe", &args, &json!({}), &opts_narrow)
            .await
            .expect("narrow http call must succeed with updated perms");
        assert_eq!(out_narrow, "http:only.example.com");
    }

    #[tokio::test]
    async fn queued_caller_rebuilds_fresh_isolate_after_previous_call_timeout_eviction() {
        let dir = std::env::temp_dir().join(format!("mio-qjs-evict-race-{}", uuid::Uuid::new_v4()));
        let rt = QuickJsPluginRuntime::standalone(&dir);
        let script = r#"
            globalThis.__poisoned = false;
            module.exports = {
                hang: () => { globalThis.__poisoned = true; while (true) {} },
                check: () => (globalThis.__poisoned ? "POISONED" : "CLEAN")
            };
        "#;
        let args = Map::new();
        // 先预热 Isolate，确保两个并发调用拿到同一个初始 Arc<CachedIsolate>
        let warm = rt
            .invoke_script_handler(script, "check", &args, &json!({}), &PluginInvokeOptions::basic("race-p", vec![]))
            .await
            .unwrap();
        assert_eq!(warm, "CLEAN");

        let rt1 = rt.clone();
        let rt2 = rt.clone();
        let mut hang_opts = PluginInvokeOptions::basic("race-p", vec![]);
        hang_opts.timeout_ms = 120;
        let check_opts = PluginInvokeOptions::basic("race-p", vec![]);

        let h1 = tokio::spawn(async move {
            rt1.invoke_script_handler(script, "hang", &Map::new(), &json!({}), &hang_opts).await
        });
        tokio::time::sleep(Duration::from_millis(20)).await;
        let h2 = tokio::spawn(async move {
            rt2.invoke_script_handler(script, "check", &Map::new(), &json!({}), &check_opts).await
        });

        let err1 = h1.await.unwrap().expect_err("hang call must time out");
        assert!(err1.contains("超时"), "got: {err1}");
        let res2 = h2.await.unwrap().expect("queued call must rebuild cleanly instead of reusing poisoned isolate");
        assert_eq!(res2, "CLEAN", "queued waiter must never run on an evicted/poisoned isolate");
        let _ = std::fs::remove_dir_all(&dir);
    }
}
