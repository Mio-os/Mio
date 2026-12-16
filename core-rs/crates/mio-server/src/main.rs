use anyhow::Result;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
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

    let identity = options.resolve_identity()?;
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
    #[cfg(not(target_os = "android"))]
    let (db, adapters) = {
        let db =
            MioDb::open_with_protector(&db_path, mio_platform_desktop::default_key_protector())?;
        let adapters = mio_platform_desktop::desktop_adapters_with_data_dir(&options.data_dir);
        (db, adapters)
    };
    #[cfg(target_os = "android")]
    let (db, adapters) = {
        let db = MioDb::open(&db_path)?;
        let adapters = mio_tools::PlatformAdapters::minimal("android");
        (db, adapters)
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

    let state = Arc::new(AppState {
        node_id: identity.state.node_id.clone(),
        node_name: identity.state.name.clone(),
        auth: ServerAuth::new(identity.state.token.clone()),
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
        web_password: options.web_password.clone(),
        hide_lock_profile: options.hide_lock_profile,
    };

    let app = build_router_with_web(state, web_cfg);
    let addr: SocketAddr = format!("{}:{}", options.host, options.port).parse()?;
    let listener = tokio::net::TcpListener::bind(addr).await?;
    let bound_addr = listener.local_addr()?;

    if options.ready_json {
        let ready_line = ReadyAnnouncement::from_bound(bound_addr, &identity).format_ready_line()?;
        let mut stdout = std::io::stdout().lock();
        writeln!(stdout, "{ready_line}")?;
        stdout.flush()?;
    } else {
        println!("Mio Rust Server listening on http://{bound_addr}");
        println!("  Node ID   : {}", identity.state.node_id);
        println!("  Node Name : {}", identity.state.name);
        println!("  Database  : {}", db_path.display());
        println!("  State File: {}", identity.state_file.display());
        if let Some(dir) = &active_web_dir {
            println!("  Web UI    : http://{bound_addr}/ (static dir: {})", dir.display());
            if options.web_password.is_some() {
                println!("  Web Auth  : Custom web password + Bearer token enabled");
            } else {
                println!("  Web Auth  : Lock screen enabled (unlock with server token)");
            }
        }
        if identity.generated_now {
            println!("  Token     : {} (auto-generated)", identity.state.token);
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
