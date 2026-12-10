use anyhow::{anyhow, Context, Result};
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use uuid::Uuid;

#[derive(Debug, Clone)]
pub struct LaunchOptions {
    pub data_dir: PathBuf,
    pub db_path: Option<PathBuf>,
    pub host: String,
    pub port: u16,
    pub explicit_token: Option<String>,
    pub explicit_name: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PersistedServerState {
    pub node_id: String,
    pub token: String,
    pub name: String,
}

#[derive(Debug, Clone)]
pub struct ResolvedIdentity {
    pub state: PersistedServerState,
    pub state_file: PathBuf,
    pub generated_now: bool,
}

impl LaunchOptions {
    pub fn parse_from_args<I: IntoIterator<Item = String>>(args: I) -> Result<Self> {
        let mut data_dir = std::env::var("MIO_DATA_DIR")
            .ok()
            .filter(|s| !s.trim().is_empty())
            .map(PathBuf::from)
            .unwrap_or_else(default_data_dir);
        let mut db_path: Option<PathBuf> = None;
        let mut host = std::env::var("MIO_HOST")
            .ok()
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| "127.0.0.1".to_string());
        let mut port: u16 = std::env::var("MIO_PORT")
            .ok()
            .and_then(|s| s.trim().parse().ok())
            .unwrap_or(8765);
        let mut explicit_token = std::env::var("MIO_SERVER_TOKEN")
            .ok()
            .filter(|s| !s.trim().is_empty());
        let mut explicit_name = std::env::var("MIO_NODE_NAME")
            .ok()
            .filter(|s| !s.trim().is_empty());

        let mut iter = args.into_iter();
        while let Some(arg) = iter.next() {
            match arg.as_str() {
                "--data-dir" => {
                    data_dir = PathBuf::from(require_value(&mut iter, "--data-dir")?);
                }
                "--db" => {
                    db_path = Some(PathBuf::from(require_value(&mut iter, "--db")?));
                }
                "--host" => {
                    host = require_value(&mut iter, "--host")?;
                }
                "--expose-lan" => {
                    host = "0.0.0.0".to_string();
                }
                "--port" => {
                    let raw = require_value(&mut iter, "--port")?;
                    port = raw
                        .parse()
                        .with_context(|| format!("Invalid --port value: {raw}"))?;
                }
                "--token" => {
                    explicit_token = Some(require_value(&mut iter, "--token")?);
                }
                "--name" => {
                    explicit_name = Some(require_value(&mut iter, "--name")?);
                }
                "--help" | "-h" => {
                    println!("{USAGE}");
                    std::process::exit(0);
                }
                other => {
                    return Err(anyhow!("Unknown argument: {other}\n{USAGE}"));
                }
            }
        }

        Ok(Self {
            data_dir,
            db_path,
            host,
            port,
            explicit_token,
            explicit_name,
        })
    }

    pub fn resolved_db_path(&self) -> PathBuf {
        if let Some(p) = &self.db_path {
            return p.clone();
        }
        let nested = self.data_dir.join("databases").join("mio.db");
        let direct = self.data_dir.join("mio.db");
        if !nested.exists() && direct.exists() {
            direct
        } else {
            nested
        }
    }

    pub fn resolve_identity(&self) -> Result<ResolvedIdentity> {
        std::fs::create_dir_all(&self.data_dir)?;
        let state_file = self.data_dir.join("server.json");
        let existing = read_state_file(&state_file);
        let generated_now = existing.is_none() && self.explicit_token.is_none();

        let node_id = existing
            .as_ref()
            .map(|s| s.node_id.clone())
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| Uuid::new_v4().to_string());
        let token = self
            .explicit_token
            .clone()
            .or_else(|| existing.as_ref().map(|s| s.token.clone()))
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(generate_token);
        let name = self
            .explicit_name
            .clone()
            .or_else(|| existing.as_ref().map(|s| s.name.clone()))
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(default_node_name);

        let state = PersistedServerState {
            node_id,
            token,
            name,
        };
        if existing.as_ref() != Some(&state) || !state_file.is_file() {
            let text = serde_json::to_string_pretty(&state)?;
            std::fs::write(&state_file, text)?;
        }
        Ok(ResolvedIdentity {
            state,
            state_file,
            generated_now,
        })
    }
}

fn read_state_file(path: &Path) -> Option<PersistedServerState> {
    let raw = std::fs::read_to_string(path).ok()?;
    serde_json::from_str(&raw).ok()
}

fn require_value<I: Iterator<Item = String>>(iter: &mut I, flag: &str) -> Result<String> {
    iter.next()
        .ok_or_else(|| anyhow!("Missing value for {flag}"))
}

fn generate_token() -> String {
    let mut bytes = [0u8; 32];
    rand::rng().fill_bytes(&mut bytes);
    URL_SAFE_NO_PAD.encode(bytes)
}

fn default_data_dir() -> PathBuf {
    std::env::var("USERPROFILE")
        .or_else(|_| std::env::var("HOME"))
        .map(PathBuf::from)
        .unwrap_or_else(|_| PathBuf::from("."))
        .join(".mio-server")
}

fn default_node_name() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .ok()
        .filter(|s| !s.trim().is_empty())
        .map(|h| format!("{h} (Rust)"))
        .unwrap_or_else(|| "Mio Server (Rust)".to_string())
}

pub const USAGE: &str = "Usage: mio-server-rs [options]
  --data-dir <path>      Data directory (default: ~/.mio-server or MIO_DATA_DIR)
  --db <path>            Explicit path to mio.db (default: <data-dir>/databases/mio.db)
  --host <host>          Bind address (default: 127.0.0.1 or MIO_HOST)
  --expose-lan           Bind 0.0.0.0 to accept LAN peer connections
  --port <port>          Bind port (default: 8765 or MIO_PORT)
  --token <token>        Bearer token (default: MIO_SERVER_TOKEN or auto-generated in server.json)
  --name <name>          Display name for this node (or MIO_NODE_NAME)";
