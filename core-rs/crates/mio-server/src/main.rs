use anyhow::Result;
use mio_db::MioDb;
use mio_kernel::AgentKernel;
use mio_server::auth::ServerAuth;
use mio_server::config::LaunchOptions;
use mio_server::event_bus::ServerEventBus;
use mio_server::{build_router, AppState};
use std::net::SocketAddr;
use std::sync::Arc;
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() -> Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(
            EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")),
        )
        .init();

    let options = LaunchOptions::parse_from_args(std::env::args().skip(1))?;
    let identity = options.resolve_identity()?;
    let db_path = options.resolved_db_path();
    let db = MioDb::open(&db_path)?;
    let adapters = mio_platform_desktop::desktop_adapters();
    let kernel = AgentKernel::with_adapters(db, options.data_dir.clone(), adapters);
    kernel.spawn_automation_scheduler();

    let state = Arc::new(AppState {
        node_id: identity.state.node_id.clone(),
        node_name: identity.state.name.clone(),
        auth: ServerAuth::new(identity.state.token.clone()),
        kernel,
        event_bus: ServerEventBus::new(),
    });

    let app = build_router(state);
    let addr: SocketAddr = format!("{}:{}", options.host, options.port).parse()?;
    let listener = tokio::net::TcpListener::bind(addr).await?;

    println!("Mio Rust Server listening on http://{addr}");
    println!("  Node ID   : {}", identity.state.node_id);
    println!("  Node Name : {}", identity.state.name);
    println!("  Database  : {}", db_path.display());
    println!("  State File: {}", identity.state_file.display());
    if identity.generated_now {
        println!("  Token     : {} (auto-generated)", identity.state.token);
    }

    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await?;
    Ok(())
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("Received Ctrl-C, shutting down mio-server-rs...");
}
