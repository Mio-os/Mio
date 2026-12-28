//! Android JNI 入口与反向桥接（仅在 `target_os = "android"` 编译进 `libmio_ffi.so`）。
//!
//! 对应 Kotlin 声明：`com.mine.mio.platform.rustcore.MioRustNative` 与 `AndroidRustHostBridge`。

use crate::{core_protocol_version, EmbeddedConfig, EmbeddedMioServer};
use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::{JNIEnv, JavaVM};
use mio_platform_android::{android_adapters, android_key_protector, AndroidBridgeDispatcher};
use serde_json::json;
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

// 使用单调正整数句柄表替代裸指针强转 i64：
// Android 11+ ARM64 Scudo 堆分配器会设置顶字节标记（TBI，如 0xb400...），直接强转有符号 i64 为负数，
// 会触发 Kotlin `handle <= 0L` 误判失败并泄漏已启动的服务；句柄表彻底免疫 TBI/MTE/PAC 且防重复释放。
static NEXT_SERVER_HANDLE: AtomicI64 = AtomicI64::new(1);
static ACTIVE_SERVERS: OnceLock<Mutex<HashMap<i64, EmbeddedMioServer>>> = OnceLock::new();

fn server_registry() -> &'static Mutex<HashMap<i64, EmbeddedMioServer>> {
    ACTIVE_SERVERS.get_or_init(|| Mutex::new(HashMap::new()))
}

struct JniBridgeDispatcher {
    vm: JavaVM,
    bridge: GlobalRef,
}

// Safety: `JavaVM` and `GlobalRef` are explicitly Send + Sync in `jni` 0.21;
// each call attaches the calling OS thread before invoking the Java method.
unsafe impl Send for JniBridgeDispatcher {}
unsafe impl Sync for JniBridgeDispatcher {}

const START_SERVER_PANIC_JSON: &str =
    r#"{"ok":false,"error":"Rust nativeStartServer panicked"}"#;

fn clear_pending_exception(env: &mut JNIEnv<'_>) -> bool {
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
        true
    } else {
        false
    }
}

impl AndroidBridgeDispatcher for JniBridgeDispatcher {
    fn call(&self, domain: &str, op: &str, payload_json: &str) -> Result<String, String> {
        let mut env = self
            .vm
            .attach_current_thread()
            .map_err(|e| format!("JNI attach_current_thread failed: {e}"))?;
        // 每次回调包裹独立局部引用帧并在每条错误分支清理挂起 Java 异常，避免耗尽 ART 局部引用表或污染后续 JNI 调用。
        let frame_res =
            env.with_local_frame(16, |env| -> jni::errors::Result<Result<String, String>> {
                let j_domain = match env.new_string(domain) {
                    Ok(s) => s,
                    Err(e) => {
                        clear_pending_exception(env);
                        return Ok(Err(format!("JNI new_string(domain) failed: {e}")));
                    }
                };
                let j_op = match env.new_string(op) {
                    Ok(s) => s,
                    Err(e) => {
                        clear_pending_exception(env);
                        return Ok(Err(format!("JNI new_string(op) failed: {e}")));
                    }
                };
                let j_payload = match env.new_string(payload_json) {
                    Ok(s) => s,
                    Err(e) => {
                        clear_pending_exception(env);
                        return Ok(Err(format!("JNI new_string(payload) failed: {e}")));
                    }
                };

                let result = env.call_method(
                    self.bridge.as_obj(),
                    "dispatch",
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
                    &[
                        JValue::Object(&j_domain),
                        JValue::Object(&j_op),
                        JValue::Object(&j_payload),
                    ],
                );

                if clear_pending_exception(env) {
                    return Ok(Err(format!(
                        "Android bridge threw Java exception in {domain}/{op}"
                    )));
                }

                let val = match result {
                    Ok(v) => v,
                    Err(e) => {
                        clear_pending_exception(env);
                        return Ok(Err(format!("JNI call_method(dispatch) failed: {e}")));
                    }
                };
                let obj = match val.l() {
                    Ok(o) => o,
                    Err(e) => {
                        clear_pending_exception(env);
                        return Ok(Err(format!("JNI dispatch return not object: {e}")));
                    }
                };
                if obj.is_null() {
                    return Ok(Err(format!(
                        "Android bridge returned null for {domain}/{op}"
                    )));
                }
                let jstr = JString::from(obj);
                let text: String = match env.get_string(&jstr) {
                    Ok(s) => s.into(),
                    Err(e) => {
                        clear_pending_exception(env);
                        return Ok(Err(format!("JNI get_string failed: {e}")));
                    }
                };
                Ok(Ok(text))
            });
        match frame_res {
            Ok(inner) => inner,
            Err(e) => {
                clear_pending_exception(&mut env);
                Err(format!("JNI with_local_frame failed ({domain}/{op}): {e}"))
            }
        }
    }
}

fn read_opt_jstring(env: &mut JNIEnv<'_>, s: JString<'_>) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(&s)
        .ok()
        .map(String::from)
        .filter(|v| !v.trim().is_empty())
}

fn return_json(env: &mut JNIEnv<'_>, value: serde_json::Value) -> jstring {
    env.new_string(value.to_string())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_mine_mio_platform_rustcore_MioRustNative_nativeProtocolVersion(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    core_protocol_version() as jint
}

#[allow(clippy::too_many_arguments)]
#[no_mangle]
pub extern "system" fn Java_com_mine_mio_platform_rustcore_MioRustNative_nativeStartServer(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data_dir: JString<'_>,
    databases_dir: JString<'_>,
    node_name: JString<'_>,
    explicit_token: JString<'_>,
    host: JString<'_>,
    port: jint,
    bridge_obj: JObject<'_>,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let Some(dir_str) = read_opt_jstring(&mut env, data_dir) else {
            return return_json(&mut env, json!({ "ok": false, "error": "dataDir 不能为空" }));
        };
        let db_dir_opt = read_opt_jstring(&mut env, databases_dir).map(PathBuf::from);
        let name_opt = read_opt_jstring(&mut env, node_name);
        let token_opt = read_opt_jstring(&mut env, explicit_token);
        let host_opt = read_opt_jstring(&mut env, host);
        let bind_port = u16::try_from(port.max(0)).unwrap_or(0);

        let cfg = EmbeddedConfig {
            data_dir: PathBuf::from(dir_str),
            databases_dir: db_dir_opt,
            node_name: name_opt,
            explicit_token: token_opt,
            host: host_opt,
            port: bind_port,
        };

        let start_res = if !bridge_obj.is_null() {
            match env.get_java_vm().and_then(|vm| {
                env.new_global_ref(bridge_obj)
                    .map(|bridge| (vm, bridge))
            }) {
                Ok((vm, bridge)) => {
                    let dispatcher: Arc<dyn AndroidBridgeDispatcher> =
                        Arc::new(JniBridgeDispatcher { vm, bridge });
                    let protector = Some(android_key_protector(Arc::clone(&dispatcher)));
                    let adapters = android_adapters(dispatcher);
                    EmbeddedMioServer::start_with_platform(cfg, protector, adapters)
                }
                Err(e) => Err(anyhow::anyhow!("初始化 Android JNI 回调桥失败：{e}")),
            }
        } else {
            EmbeddedMioServer::start(cfg)
        };

        match start_res {
            Ok(server) => {
                let base_url = server.base_url.clone();
                let token = server.token.clone();
                let actual_port = server.port;
                let node_id = server.node_id.clone();
                let resolved_name = server.node_name.clone();
                let handle = NEXT_SERVER_HANDLE.fetch_add(1, Ordering::Relaxed);
                if let Ok(mut guard) = server_registry().lock() {
                    guard.insert(handle, server);
                } else {
                    server.shutdown();
                    return return_json(
                        &mut env,
                        json!({ "ok": false, "error": "Rust 句柄注册表锁异常" }),
                    );
                }
                return_json(
                    &mut env,
                    json!({
                        "ok": true,
                        "handle": handle,
                        "baseUrl": base_url,
                        "token": token,
                        "port": actual_port,
                        "nodeId": node_id,
                        "nodeName": resolved_name,
                    }),
                )
            }
            Err(err) => return_json(&mut env, json!({ "ok": false, "error": err.to_string() })),
        }
    }));
    match result {
        Ok(ptr) => ptr,
        Err(_) => std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            if env.exception_check().unwrap_or(false) {
                let _ = env.exception_clear();
            }
            env.new_string(START_SERVER_PANIC_JSON)
                .map(|s| s.into_raw())
                .unwrap_or(std::ptr::null_mut())
        }))
        .unwrap_or(std::ptr::null_mut()),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_mine_mio_platform_rustcore_MioRustNative_nativeStopServer(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        if handle > 0 {
            let removed = server_registry()
                .lock()
                .ok()
                .and_then(|mut guard| guard.remove(&handle));
            if let Some(server) = removed {
                server.shutdown();
            }
        }
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_mine_mio_platform_rustcore_MioRustNative_nativeTrimMemory(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    aggressive: jboolean,
) {
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        if handle > 0 {
            if let Ok(guard) = server_registry().lock() {
                if let Some(server) = guard.get(&handle) {
                    server.trim_memory(aggressive != 0);
                }
            }
        }
    }));
}
