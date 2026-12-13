//! Android JNI 入口与反向桥接（仅在 `target_os = "android"` 编译进 `libmio_ffi.so`）。
//!
//! 对应 Kotlin 声明：`com.mine.mio.platform.rustcore.MioRustNative` 与 `AndroidRustHostBridge`。

use crate::{core_protocol_version, EmbeddedConfig, EmbeddedMioServer};
use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jint, jlong, jstring};
use jni::{JNIEnv, JavaVM};
use mio_platform_android::{android_adapters, android_key_protector, AndroidBridgeDispatcher};
use serde_json::json;
use std::path::PathBuf;
use std::sync::Arc;

struct JniBridgeDispatcher {
    vm: JavaVM,
    bridge: GlobalRef,
}

// Safety: `JavaVM` and `GlobalRef` are explicitly Send + Sync in `jni` 0.21;
// each call attaches the calling OS thread before invoking the Java method.
unsafe impl Send for JniBridgeDispatcher {}
unsafe impl Sync for JniBridgeDispatcher {}

impl AndroidBridgeDispatcher for JniBridgeDispatcher {
    fn call(&self, domain: &str, op: &str, payload_json: &str) -> Result<String, String> {
        let mut env = self
            .vm
            .attach_current_thread()
            .map_err(|e| format!("JNI attach_current_thread failed: {e}"))?;
        let j_domain = env
            .new_string(domain)
            .map_err(|e| format!("JNI new_string(domain) failed: {e}"))?;
        let j_op = env
            .new_string(op)
            .map_err(|e| format!("JNI new_string(op) failed: {e}"))?;
        let j_payload = env
            .new_string(payload_json)
            .map_err(|e| format!("JNI new_string(payload) failed: {e}"))?;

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

        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
            return Err(format!("Android bridge threw Java exception in {domain}/{op}"));
        }

        let val = result.map_err(|e| format!("JNI call_method(dispatch) failed: {e}"))?;
        let obj = val
            .l()
            .map_err(|e| format!("JNI dispatch return not object: {e}"))?;
        if obj.is_null() {
            return Err(format!("Android bridge returned null for {domain}/{op}"));
        }
        let jstr = JString::from(obj);
        let text: String = env
            .get_string(&jstr)
            .map_err(|e| format!("JNI get_string failed: {e}"))?
            .into();
        Ok(text)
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
            let handle = Box::into_raw(Box::new(server)) as usize as i64;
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
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_mine_mio_platform_rustcore_MioRustNative_nativeStopServer(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    if handle > 0 {
        let ptr = handle as usize as *mut EmbeddedMioServer;
        if !ptr.is_null() {
            drop(Box::from_raw(ptr));
        }
    }
}
