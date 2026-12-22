use anyhow::Result;
use mio_db::{ApiKeyCipher, MioDb};
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::auth_store::AuthStore;
use mio_server::config::{LaunchOptions, ReadyAnnouncement};
use mio_server::event_bus::ServerEventBus;
use mio_server::web_auth::WebRuntimeConfig;
use mio_server::web_static::StaticWebDir;
use mio_server::{build_router_with_web, AppState};
use std::io::Write;
use std::net::SocketAddr;
use std::sync::Arc;
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() -> Result<()> {
    let options = LaunchOptions::parse_from_args(std::env::args().skip(1))?;
    let env_filter = EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info"));
    if options.ready_json {
        // Sidecar 模式：日志全走 stderr，stdout 保持绝对纯净仅输出单行 `MIO_READY <json>` 握手。
        tracing_subscriber::fmt()
            .with_env_filter(env_filter)
            .with_writer(std::io::stderr)
            .init();
    } else {
        tracing_subscriber::fmt().with_env_filter(env_filter).init();
    }

    #[cfg(not(target_os = "android"))]
    let key_protector = mio_platform_desktop::default_key_protector();
    #[cfg(target_os = "android")]
    let key_protector: Option<Arc<dyn mio_db::KeyProtector>> = None;

    // 应急解救命令优先于 resolve_identity() 执行，避免 --data-dir 拼错时凭空创建新目录与空库。
    if options.reset_2fa || options.reset_admin {
        if options.reset_2fa && options.reset_admin {
            anyhow::bail!("不能同时传入 --reset-2fa 与 --reset-admin，请单独执行其一");
        }
        let auth_db_path = options.data_dir.join("auth.db");
        if !auth_db_path.is_file() {
            anyhow::bail!(
                "未找到认证数据库 {}，请核对 --data-dir 路径是否正确",
                auth_db_path.display()
            );
        }
        let cipher = ApiKeyCipher::open(options.data_dir.join("no-backup"), key_protector);
        let store = AuthStore::open(&auth_db_path, cipher)?;
        if options.reset_2fa {
            let had_admin = store.cli_reset_2fa()?;
            if had_admin {
                println!("已停用管理员 TOTP 二步验证并清空旧应急恢复码，现在可仅用用户名与密码登录。");
            } else {
                println!("当前 auth.db 尚未初始化管理员账号，无需重置二步验证。");
            }
            return Ok(());
        }
        let preset_code = store.cli_reset_admin(options.setup_code.as_deref())?;
        println!("已重置管理员账号并强制下线全部已登录网页设备（既有 API 设备令牌已保留）。");
        if let Some(code) = preset_code {
            println!("  已预置一次性初始化引导码 (Setup Code): {code}");
        } else {
            println!("  请重新启动 mio-server-rs，启动终端将自动打印新的一次性初始化引导码 (Setup Code)。");
        }
        return Ok(());
    }

    // 先解析并绑定监听端口，再落盘修改 server.json / auth.db 或启动后台任务，防止端口冲突首启吞掉一次性引导码/初始 PAT
    let addr: SocketAddr = mio_server::config::parse_bind_addr(&options.host, options.port)?;
    let listener = tokio::net::TcpListener::bind(addr).await?;
    let bound_addr = listener.local_addr()?;

    let mut identity = options.resolve_identity()?;
    let db_path = options.resolved_db_path();
    let databases_dir = db_path
        .parent()
        .map(std::path::Path::to_path_buf)
        .unwrap_or_else(|| options.data_dir.join("databases"));

    if let Err(e) =
        mio_session::BackupEngine::apply_pending_restore_before_open(&options.data_dir, &databases_dir)
    {
        tracing::error!(error = %e, "Failed to apply pending backup restore before opening DB");
    }

    // 统一先打开 MioDb（显式锁定 `<data_dir>/no-backup` 密钥库与 `<data_dir>/part_blobs`），
    // 再将同一个共享的 `ApiKeyCipher` 句柄传入 `<data_dir>/auth.db`，彻底杜绝双 Cipher 实例并发覆写主密钥文件。
    let blob_root = options.data_dir.join(mio_db::blob_store::DIR_NAME);
    let key_dir = options.data_dir.join("no-backup");
    #[cfg(not(target_os = "android"))]
    let (db, adapters) = {
        let db = MioDb::open_with_paths(&db_path, &blob_root, &key_dir, key_protector)?;
        let adapters = mio_platform_desktop::desktop_adapters_with_data_dir(&options.data_dir);
        (db, adapters)
    };
    #[cfg(target_os = "android")]
    let (db, adapters) = {
        let db = MioDb::open_with_paths(&db_path, &blob_root, &key_dir, None)?;
        let adapters = mio_tools::PlatformAdapters::minimal("android");
        (db, adapters)
    };
    let auth_store: Option<Arc<AuthStore>> = if options.ready_json {
        None
    } else {
        let store = Arc::new(AuthStore::open(
            &options.data_dir.join("auth.db"),
            db.cipher().clone(),
        )?);
        Some(store)
    };
    let kernel = AgentKernel::try_with_adapters_and_db_dir(
        db,
        options.data_dir.clone(),
        databases_dir,
        adapters,
    )
    .map_err(|e| anyhow::anyhow!(e))?;
    kernel.spawn_automation_scheduler();
    kernel.spawn_startup_housekeeping();
    kernel.reconcile_plugins();
    let kernel_for_shutdown = kernel.clone();

    // 独立模式令牌迁移与首次初始化引导：
    // 1. 若旧版 `server.json` 存有明文 token，自动迁入 `auth.db`（仅存 SHA-256 哈希）并清空磁盘明文；
    // 2. 若全新部署且未显式传入 `--token`，自动生成首把 `mio_pat_...` 并在终端打印一次；
    // 3. 若尚无管理员账号且未传 `--web-password`，生成一次性 OOBE Setup Code 供首登防抢注。
    let mut initial_pat_once: Option<String> = None;
    let mut setup_code_once: Option<String> = None;
    let mut setup_code_preset_active = false;
    let mut legacy_token_migrated = false;

    if let Some(ref store) = auth_store {
        if let Some(ref pwd) = options.web_password {
            if let Err(err) = store.seed_admin_if_missing("admin", pwd) {
                tracing::error!(error = %err, "使用 --web-password 初始化默认管理员账号失败");
                return Err(err);
            }
        }
        if options.explicit_token.is_none() {
            if !identity.state.token.is_empty() && !identity.state.token_migrated {
                store.seed_raw_api_token_if_missing("初始连接令牌（旧版迁移）", &identity.state.token)?;
                legacy_token_migrated = true;
                store.mark_initial_pat_bootstrapped()?;
                identity.mark_token_migrated()?;
            } else if !store.is_initial_pat_bootstrapped() && !store.has_admin() {
                let created = store
                    .create_api_token("初始设备令牌", None)
                    .map_err(|e| anyhow::anyhow!("{e}"))?;
                store.mark_initial_pat_bootstrapped()?;
                initial_pat_once = Some(created.token);
            }
        }
        if !store.has_admin() {
            setup_code_once = store.ensure_setup_code(options.setup_code.as_deref())?;
            setup_code_preset_active = setup_code_once.is_none() && store.is_setup_code_preset();
        }
    }

    let runtime_bearer = if options.ready_json {
        identity.state.token.clone()
    } else {
        options.explicit_token.clone().unwrap_or_default()
    };

    let state = Arc::new(AppState {
        node_id: identity.state.node_id.clone(),
        node_name: identity.state.name.clone(),
        auth: ServerAuth::new(runtime_bearer),
        kernel,
        event_bus: ServerEventBus::new(),
    });

    let resolved_web_dir = options.resolved_web_dir();
    if let Some(ref dir) = resolved_web_dir {
        if StaticWebDir::new(dir).is_none() {
            tracing::warn!(
                path = %dir.display(),
                "Configured --web-dir does not exist or lacks index.html; running in headless API mode"
            );
        }
    }
    let active_web_dir = resolved_web_dir
        .as_deref()
        .and_then(StaticWebDir::new)
        .map(|w| w.root().to_path_buf());

    let web_cfg = WebRuntimeConfig {
        web_dir: active_web_dir.clone(),
        web_password: if options.ready_json {
            None
        } else {
            options.web_password.clone()
        },
        hide_lock_profile: options.hide_lock_profile,
        sidecar_mode: options.ready_json,
        auth_store,
    };

    let app = build_router_with_web(state, web_cfg);

    if options.ready_json {
        let ready_line = ReadyAnnouncement::from_bound(bound_addr, &identity).format_ready_line()?;
        let mut stdout = std::io::stdout().lock();
        writeln!(stdout, "{ready_line}")?;
        stdout.flush()?;
    } else {
        println!("Mio Rust Server listening on http://{bound_addr}");
        println!("  Node ID    : {}", identity.state.node_id);
        println!("  Node Name  : {}", identity.state.name);
        println!("  Database   : {}", db_path.display());
        println!("  Auth DB    : {}", options.data_dir.join("auth.db").display());
        println!("  State File : {}", identity.state_file.display());
        if let Some(dir) = &active_web_dir {
            println!("  Web UI     : http://{bound_addr}/ (static dir: {})", dir.display());
        }
        if let Some(code) = &setup_code_once {
            println!("  Setup Code : {code}  (首次网页创建管理员账号必填，用完即销毁)");
        } else if setup_code_preset_active {
            println!("  Setup Code : (已沿用 --setup-code 预置引导码，请使用预置引导码完成首次创建)");
        }
        if let Some(pat) = &initial_pat_once {
            println!("  Init Token : {pat}  (仅此一次打印，库内只存哈希，供 Android/PC 连接)");
        } else if legacy_token_migrated {
            println!("  Auth Token : 已自动将旧版 server.json 令牌迁入 auth.db 哈希库并清除磁盘明文");
        }
    }

    axum::serve(
        listener,
        app.into_make_service_with_connect_info::<SocketAddr>(),
    )
    .with_graceful_shutdown(shutdown_signal())
    .await?;
    kernel_for_shutdown.stop_all_plugins();
    Ok(())
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("Received Ctrl-C, shutting down mio-server-rs...");
}
