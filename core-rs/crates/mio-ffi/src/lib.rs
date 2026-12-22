//! 面向 Tauri 2 同进程直嵌与跨语言（Android JNI / iOS Swift / C-ABI）的原生薄壳。
//!
//! 宿主机只需调用 `EmbeddedMioServer::start(...)`（或 Android JNI `MioRustNative.nativeStartServer`），
//! 即可在同进程内拉起完整 Mio Rust 内核并绑定 `host:port`（默认 `127.0.0.1:0`），同时在 Android 端经
//! `mio-platform-android` 反向回调 Keystore / WebView / Device / PRoot / 宿主媒体与唤醒等平台插头。

#[cfg(target_os = "android")]
mod android_jni;

use anyhow::Result;
use mio_db::{KeyProtector, MioDb};
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::config::LaunchOptions;
use mio_server::event_bus::ServerEventBus;
use mio_server::AppState;
use mio_tools::PlatformAdapters;
use serde::{Deserialize, Serialize};
use std::ffi::{CStr, CString};
use std::net::SocketAddr;
use std::os::raw::c_char;
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::oneshot;

pub fn core_protocol_version() -> u32 {
    mio_model::PROTOCOL_VERSION
}

/// 同进程内嵌启动配置。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EmbeddedConfig {
    pub data_dir: PathBuf,
    /// 可选独立数据库目录（Android 传 `/data/data/<pkg>/databases` 以与 JVM Room 共享同一套 5 库；
    /// 留空则默认 `<data_dir>/databases`）。
    #[serde(default)]
    pub databases_dir: Option<PathBuf>,
    #[serde(default)]
    pub node_name: Option<String>,
    #[serde(default)]
    pub explicit_token: Option<String>,
    /// 绑定地址，默认 `"127.0.0.1"`；局域网模式传 `"0.0.0.0"`。
    #[serde(default)]
    pub host: Option<String>,
    /// `0` 表示自动分配本机空闲端口。
    #[serde(default)]
    pub port: u16,
}

/// 同进程运行的 Mio 内核句柄（Drop 时自动优雅停机，零僵尸线程）。
pub struct EmbeddedMioServer {
    pub base_url: String,
    pub token: String,
    pub node_id: String,
    pub node_name: String,
    pub port: u16,
    kernel: Option<AgentKernel>,
    shutdown_tx: Option<oneshot::Sender<()>>,
    runtime: Option<tokio::runtime::Runtime>,
}

impl EmbeddedMioServer {
    /// 使用当前编译目标的默认平台插头启动内嵌 Mio 服务。
    pub fn start(cfg: EmbeddedConfig) -> Result<Self> {
        #[cfg(not(target_os = "android"))]
        let (protector, adapters) = (
            mio_platform_desktop::default_key_protector(),
            mio_platform_desktop::desktop_adapters_with_data_dir(&cfg.data_dir),
        );
        #[cfg(target_os = "android")]
        let (protector, adapters) = (None, PlatformAdapters::minimal("android"));
        Self::start_with_platform(cfg, protector, adapters)
    }

    /// 注入自定义平台密钥保护器与平台适配插头包并启动完整 Mio 服务端。
    pub fn start_with_platform(
        cfg: EmbeddedConfig,
        key_protector: Option<Arc<dyn KeyProtector>>,
        adapters: PlatformAdapters,
    ) -> Result<Self> {
        let bind_host = cfg
            .host
            .as_deref()
            .map(str::trim)
            .filter(|h| !h.is_empty())
            .unwrap_or("127.0.0.1")
            .to_string();

        let resolved_databases_dir = cfg
            .databases_dir
            .clone()
            .unwrap_or_else(|| cfg.data_dir.join("databases"));
        let explicit_db_path = cfg.databases_dir.as_ref().map(|d| d.join("mio.db"));
        let options = LaunchOptions {
            data_dir: cfg.data_dir,
            db_path: explicit_db_path,
            host: bind_host.clone(),
            port: cfg.port,
            explicit_token: cfg.explicit_token,
            explicit_name: cfg.node_name,
            ready_json: false,
            web_dir: None,
            disable_web: true,
            web_password: None,
            hide_lock_profile: false,
            setup_code: None,
            reset_2fa: false,
            reset_admin: false,
        };
        let identity = options.resolve_identity()?;
        let db_path = options.resolved_db_path();
        if let Err(e) = mio_session::BackupEngine::apply_pending_restore_before_open(
            &options.data_dir,
            &resolved_databases_dir,
        ) {
            tracing::error!(error = %e, "Failed to apply pending backup restore before opening Android DB");
        }
        let blob_root = options.data_dir.join(mio_db::blob_store::DIR_NAME);
        let key_dir = options.data_dir.join("no-backup");
        let db = MioDb::open_with_paths(&db_path, &blob_root, &key_dir, key_protector)?;
        let kernel = AgentKernel::try_with_adapters_and_db_dir(
            db,
            options.data_dir.clone(),
            resolved_databases_dir,
            adapters,
        )
        .map_err(|e| anyhow::anyhow!(e))?;

        // 若 data_dir 曾由独立服务端迁移清空 server.json 明文令牌，嵌入式 FFI 绝不可空令牌裸奔，自动生成内存随机 Bearer 令牌。
        let effective_token = if identity.state.token.trim().is_empty() {
            mio_server::auth_store_tokens::generate_random_b64(32)
        } else {
            identity.state.token.trim().to_string()
        };
        let state = Arc::new(AppState {
            node_id: identity.state.node_id.clone(),
            node_name: identity.state.name.clone(),
            auth: ServerAuth::new(effective_token.clone()),
            kernel: kernel.clone(),
            event_bus: ServerEventBus::new(),
        });

        let (shutdown_tx, shutdown_rx) = oneshot::channel::<()>();
        let addr: SocketAddr = mio_server::config::parse_bind_addr(&bind_host, cfg.port)?;
        let kernel_for_boot = kernel.clone();

        let boot = move || -> Result<(tokio::runtime::Runtime, SocketAddr)> {
            // 仅在全部前置校验通过后才构造内部 Tokio Runtime，避免异步上下文早返 Err 时在调用线程 Drop Runtime 触发 panic。
            let rt = tokio::runtime::Builder::new_multi_thread()
                .worker_threads(4)
                .enable_all()
                .build()?;
            let bound_addr = rt.block_on(async move {
                // 先完成端口绑定再拉起自动化调度器与插件后台，避免绑定失败时泄漏后台任务。
                let listener = tokio::net::TcpListener::bind(addr).await?;
                let bound = listener.local_addr()?;
                kernel_for_boot.spawn_automation_scheduler();
                kernel_for_boot.spawn_startup_housekeeping();
                kernel_for_boot.reconcile_plugins();
                let app = mio_server::build_router_with_web(
                    state,
                    mio_server::web_auth::WebRuntimeConfig {
                        sidecar_mode: true,
                        ..Default::default()
                    },
                );
                tokio::spawn(async move {
                    let _ = axum::serve(
                        listener,
                        app.into_make_service_with_connect_info::<SocketAddr>(),
                    )
                    .with_graceful_shutdown(async move {
                        let _ = shutdown_rx.await;
                    })
                    .await;
                });
                Ok::<SocketAddr, anyhow::Error>(bound)
            })?;
            Ok((rt, bound_addr))
        };
        let (rt, bound_addr) = if tokio::runtime::Handle::try_current().is_ok() {
            std::thread::Builder::new()
                .name("mio-ffi-boot".into())
                .spawn(boot)?
                .join()
                .map_err(|_| anyhow::anyhow!("mio-ffi boot thread panicked"))??
        } else {
            boot()?
        };

        let actual_port = bound_addr.port();
        let base_url = if bound_addr.ip().is_unspecified() {
            if bound_addr.is_ipv6() {
                format!("http://[::1]:{actual_port}")
            } else {
                format!("http://127.0.0.1:{actual_port}")
            }
        } else {
            format!("http://{bound_addr}")
        };
        Ok(Self {
            base_url,
            token: effective_token,
            node_id: identity.state.node_id,
            node_name: identity.state.name,
            port: actual_port,
            kernel: Some(kernel),
            shutdown_tx: Some(shutdown_tx),
            runtime: Some(rt),
        })
    }

    /// 响应宿主机低内存信号，收缩 SQLite 页缓存并驱逐空闲 QuickJS 插件 Isolate。
    pub fn trim_memory(&self, aggressive: bool) {
        if let Some(kernel) = &self.kernel {
            kernel.shrink_memory(aggressive);
        }
    }

    /// 优雅关闭内嵌服务并释放运行时线程。
    pub fn shutdown(mut self) {
        self.stop_inner();
    }

    fn stop_inner(&mut self) {
        // 先停止 Axum 接入新流量，再按序释放插件/子进程/MCP/浏览器与 Tokio 运行时。
        if let Some(tx) = self.shutdown_tx.take() {
            let _ = tx.send(());
        }
        let kernel = self.kernel.take();
        let runtime = self.runtime.take();
        if kernel.is_none() && runtime.is_none() {
            return;
        }
        let teardown = move || {
            if let Some(kernel) = kernel {
                kernel.stop_all_plugins();
                kernel.processes().stop_all();
                if let Some(rt) = runtime.as_ref() {
                    let mcp = kernel.mcp().clone();
                    let browser = kernel.platform().browser.clone();
                    rt.block_on(async move {
                        let _ = tokio::time::timeout(
                            std::time::Duration::from_secs(2),
                            async move {
                                mcp.shutdown().await;
                                if let Some(b) = browser {
                                    let _ = b.close_session().await;
                                }
                            },
                        )
                        .await;
                    });
                }
            }
            if let Some(rt) = runtime {
                rt.shutdown_timeout(std::time::Duration::from_secs(2));
            }
        };
        if tokio::runtime::Handle::try_current().is_ok() {
            if let Ok(handle) = std::thread::Builder::new()
                .name("mio-ffi-shutdown".into())
                .spawn(teardown)
            {
                let _ = handle.join();
            }
        } else {
            teardown();
        }
    }
}

impl Drop for EmbeddedMioServer {
    fn drop(&mut self) {
        self.stop_inner();
    }
}

// ── C-ABI 跨语言 FFI 薄壳（供 iOS Swift / Python / C 直接调用）────────────────

/// 启动内嵌 Mio 内核并返回不透明句柄（失败返回空指针）。
///
/// # Safety
/// `data_dir_utf8` 必须为有效的以 `\0` 结尾的 UTF-8 C 字符串；`node_name_utf8` 可为空指针。
#[no_mangle]
pub unsafe extern "C" fn mio_embedded_start(
    data_dir_utf8: *const c_char,
    node_name_utf8: *const c_char,
    port: u16,
) -> *mut EmbeddedMioServer {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        if data_dir_utf8.is_null() {
            return std::ptr::null_mut();
        }
        let Ok(dir_str) = CStr::from_ptr(data_dir_utf8).to_str() else {
            return std::ptr::null_mut();
        };
        let node_name = if node_name_utf8.is_null() {
            None
        } else {
            CStr::from_ptr(node_name_utf8)
                .to_str()
                .ok()
                .filter(|s| !s.trim().is_empty())
                .map(str::to_string)
        };
        let cfg = EmbeddedConfig {
            data_dir: PathBuf::from(dir_str),
            databases_dir: None,
            node_name,
            explicit_token: None,
            host: None,
            port,
        };
        match EmbeddedMioServer::start(cfg) {
            Ok(server) => Box::into_raw(Box::new(server)),
            Err(_) => std::ptr::null_mut(),
        }
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// 获取内嵌服务的本机 `baseUrl`（调用方使用后必须传给 `mio_string_free` 释放）。
///
/// # Safety
/// `handle` 必须由 `mio_embedded_start` 返回且尚未释放。
#[no_mangle]
pub unsafe extern "C" fn mio_embedded_base_url(handle: *const EmbeddedMioServer) -> *mut c_char {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let Some(srv) = handle.as_ref() else {
            return std::ptr::null_mut();
        };
        CString::new(srv.base_url.as_str())
            .map(CString::into_raw)
            .unwrap_or(std::ptr::null_mut())
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// 获取内嵌服务的 Bearer `token`（调用方使用后必须传给 `mio_string_free` 释放）。
///
/// # Safety
/// `handle` 必须由 `mio_embedded_start` 返回且尚未释放。
#[no_mangle]
pub unsafe extern "C" fn mio_embedded_token(handle: *const EmbeddedMioServer) -> *mut c_char {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let Some(srv) = handle.as_ref() else {
            return std::ptr::null_mut();
        };
        CString::new(srv.token.as_str())
            .map(CString::into_raw)
            .unwrap_or(std::ptr::null_mut())
    }))
    .unwrap_or(std::ptr::null_mut())
}

/// 停止并销毁内嵌 Mio 内核句柄。
///
/// # Safety
/// `handle` 必须由 `mio_embedded_start` 返回且仅可释放一次。
#[no_mangle]
pub unsafe extern "C" fn mio_embedded_stop(handle: *mut EmbeddedMioServer) {
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        if !handle.is_null() {
            drop(Box::from_raw(handle));
        }
    }));
}

/// 释放由 `mio_embedded_*` 返回的 C 字符串。
///
/// # Safety
/// `ptr` 必须由本库返回且仅可释放一次。
#[no_mangle]
pub unsafe extern "C" fn mio_string_free(ptr: *mut c_char) {
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        if !ptr.is_null() {
            drop(CString::from_raw(ptr));
        }
    }));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn embedded_server_starts_serves_http_and_shuts_down_cleanly() {
        let dir = std::env::temp_dir().join(format!("mio_ffi_embed_{}", uuid::Uuid::new_v4()));
        let t0 = std::time::Instant::now();
        let server = EmbeddedMioServer::start(EmbeddedConfig {
            data_dir: dir.clone(),
            databases_dir: None,
            node_name: Some("Embedded Desktop".into()),
            explicit_token: Some("embed-tok-1".into()),
            host: None,
            port: 0,
        })
        .expect("embedded server should start");
        let startup_ms = t0.elapsed().as_millis();
        assert!(server.port > 0);
        assert!(startup_ms < 2000, "unexpectedly slow embedded start: {startup_ms}ms");

        let client = reqwest::Client::new();
        let rt = tokio::runtime::Runtime::new().unwrap();
        rt.block_on(async {
            let health: serde_json::Value = client
                .get(format!("{}/api/v1/health", server.base_url))
                .send()
                .await
                .unwrap()
                .json()
                .await
                .unwrap();
            assert_eq!(health["ok"], true);
            assert_eq!(health["protocolVersion"], 1);

            let info: serde_json::Value = client
                .get(format!("{}/api/v1/info", server.base_url))
                .header("Authorization", format!("Bearer {}", server.token))
                .send()
                .await
                .unwrap()
                .json()
                .await
                .unwrap();
            assert_eq!(info["name"], "Embedded Desktop");
            assert_eq!(info["runtimeMode"], "server");
        });

        server.shutdown();
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn embedded_server_supports_split_android_files_and_databases_dirs() {
        let root = std::env::temp_dir().join(format!("mio_ffi_android_layout_{}", uuid::Uuid::new_v4()));
        let files_dir = root.join("files");
        let databases_dir = root.join("databases");
        let server = EmbeddedMioServer::start(EmbeddedConfig {
            data_dir: files_dir.clone(),
            databases_dir: Some(databases_dir.clone()),
            node_name: Some("Android Shared Layout".into()),
            explicit_token: Some("tok-android-1".into()),
            host: None,
            port: 0,
        })
        .expect("embedded server should start with split Android layout");

        // 三大核心 SQLite 库必须落在独立的 databases/ 下，而非 files/databases/
        assert!(databases_dir.join("mio.db").is_file());
        assert!(databases_dir.join("knowledge.db").is_file());
        assert!(databases_dir.join("memory.db").is_file());
        assert!(!files_dir.join("databases").exists());

        server.shutdown();
        let _ = std::fs::remove_dir_all(&root);
    }

    #[tokio::test]
    async fn embedded_server_starts_and_drops_cleanly_inside_tokio_runtime_without_panic() {
        let dir = std::env::temp_dir().join(format!("mio_ffi_async_drop_{}", uuid::Uuid::new_v4()));
        let server = EmbeddedMioServer::start(EmbeddedConfig {
            data_dir: dir.clone(),
            databases_dir: None,
            node_name: Some("Async Runtime Embed".into()),
            explicit_token: Some("tok-async-drop".into()),
            host: None,
            port: 0,
        })
        .expect("embedded server must start cleanly inside an async Tokio runtime");

        let client = reqwest::Client::new();
        let health: serde_json::Value = client
            .get(format!("{}/api/v1/health", server.base_url))
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert_eq!(health["ok"], true);

        // 反例边界 1：在同一 Tokio 异步运行时内直接 drop（触发 stop_inner + rt.block_on + rt.shutdown_timeout）绝不 panic
        drop(server);
        let _ = std::fs::remove_dir_all(&dir);

        // 反例边界 2：异步运行时内遭遇前置启动错误（如非法 host）必须安全返回 Err，绝不因早构造 Runtime Drop 而 panic
        let bad_dir = std::env::temp_dir().join(format!("mio_ffi_async_bad_{}", uuid::Uuid::new_v4()));
        let err = EmbeddedMioServer::start(EmbeddedConfig {
            data_dir: bad_dir.clone(),
            databases_dir: None,
            node_name: Some("Async Bad Host".into()),
            explicit_token: Some("tok-bad".into()),
            host: Some("not-an-ip".into()),
            port: 0,
        });
        assert!(err.is_err(), "invalid host must return Err cleanly inside async Tokio runtime");
        let _ = std::fs::remove_dir_all(&bad_dir);
    }
}
