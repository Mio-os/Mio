use anyhow::{anyhow, Context, Result};
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use mio_model::PROTOCOL_VERSION;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use std::net::SocketAddr;
use std::path::{Path, PathBuf};
use uuid::Uuid;

/// 解析服务绑定地址：兼容裸 IPv6（如 `::1`、`::`）、方括号 IPv6（`[::1]`）与 IPv4。
pub fn parse_bind_addr(host: &str, port: u16) -> std::result::Result<SocketAddr, std::net::AddrParseError> {
    let trimmed = host.trim();
    let stripped = trimmed.trim_matches(|c| c == '[' || c == ']');
    if let Ok(ip) = stripped.parse::<std::net::IpAddr>() {
        return Ok(SocketAddr::new(ip, port));
    }
    format!("{trimmed}:{port}").parse()
}

/// Tauri Sidecar 握手行前缀：端口就绪后单行刷新到 stdout，供宿主毫秒级解析真实端口。
pub const READY_LINE_PREFIX: &str = "MIO_READY ";

#[derive(Debug, Clone)]
pub struct LaunchOptions {
    pub data_dir: PathBuf,
    pub db_path: Option<PathBuf>,
    pub host: String,
    pub port: u16,
    pub explicit_token: Option<String>,
    pub explicit_name: Option<String>,
    pub ready_json: bool,
    pub web_dir: Option<PathBuf>,
    pub disable_web: bool,
    pub web_password: Option<String>,
    pub setup_code: Option<String>,
    pub hide_lock_profile: bool,
    pub reset_2fa: bool,
    pub reset_admin: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ReadyAnnouncement {
    pub base_url: String,
    pub host: String,
    pub port: u16,
    pub node_id: String,
    pub name: String,
    pub protocol_version: u32,
    pub state_file: String,
}

impl ReadyAnnouncement {
    pub fn from_bound(bound: SocketAddr, identity: &ResolvedIdentity) -> Self {
        let host = bound.ip().to_string();
        let port = bound.port();
        Self {
            base_url: format!("http://{bound}"),
            host,
            port,
            node_id: identity.state.node_id.clone(),
            name: identity.state.name.clone(),
            protocol_version: PROTOCOL_VERSION,
            state_file: identity.state_file.display().to_string(),
        }
    }

    pub fn format_ready_line(&self) -> Result<String> {
        Ok(format!("{READY_LINE_PREFIX}{}", serde_json::to_string(self)?))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct PersistedServerState {
    pub node_id: String,
    #[serde(default)]
    pub token: String,
    pub name: String,
    #[serde(default)]
    pub token_migrated: bool,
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
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        let mut explicit_name = std::env::var("MIO_NODE_NAME")
            .ok()
            .filter(|s| !s.trim().is_empty());
        let mut ready_json = false;
        let mut web_dir = std::env::var("MIO_WEB_DIR")
            .ok()
            .filter(|s| !s.trim().is_empty())
            .map(PathBuf::from);
        let mut disable_web = false;
        let mut web_password = std::env::var("MIO_WEB_PASSWORD")
            .ok()
            .filter(|s| !s.trim().is_empty());
        let mut setup_code = std::env::var("MIO_SETUP_CODE")
            .ok()
            .filter(|s| !s.trim().is_empty());
        let mut hide_lock_profile = mio_model::parse_env_bool("MIO_HIDE_LOCK_PROFILE");
        let mut reset_2fa = false;
        let mut reset_admin = false;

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
                    let raw = require_value(&mut iter, "--token")?;
                    let trimmed = raw.trim().to_string();
                    if trimmed.is_empty() {
                        return Err(anyhow!("--token cannot be empty"));
                    }
                    explicit_token = Some(trimmed);
                }
                "--name" => {
                    explicit_name = Some(require_value(&mut iter, "--name")?);
                }
                "--ready-json" => {
                    ready_json = true;
                }
                "--web-dir" => {
                    web_dir = Some(PathBuf::from(require_value(&mut iter, "--web-dir")?));
                }
                "--no-web" => {
                    disable_web = true;
                }
                "--web-password" => {
                    web_password = Some(require_value(&mut iter, "--web-password")?);
                }
                "--setup-code" => {
                    setup_code = Some(require_value(&mut iter, "--setup-code")?);
                }
                "--hide-lock-profile" => {
                    hide_lock_profile = true;
                }
                "--reset-2fa" => {
                    reset_2fa = true;
                }
                "--reset-admin" => {
                    reset_admin = true;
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
            ready_json,
            web_dir,
            disable_web,
            web_password,
            setup_code,
            hide_lock_profile,
            reset_2fa,
            reset_admin,
        })
    }

    /// 解析生效的外置 Web UI 目录：
    /// 1. Sidecar 模式（`--ready-json`）或 `--no-web` 强制关闭外置 Web；
    /// 2. 显式 `--web-dir` / `MIO_WEB_DIR` 优先；
    /// 3. 否则自动探测可执行文件同级 `web/index.html`，存在则自动启用。
    pub fn resolved_web_dir(&self) -> Option<PathBuf> {
        if self.disable_web || self.ready_json {
            return None;
        }
        if let Some(dir) = &self.web_dir {
            return Some(dir.clone());
        }
        let exe_web = std::env::current_exe()
            .ok()
            .and_then(|p| p.parent().map(|d| d.join("web")));
        if let Some(candidate) = exe_web {
            if candidate.join("index.html").is_file() {
                return Some(candidate);
            }
        }
        None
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
        let migrated = existing.as_ref().is_some_and(|s| s.token_migrated);
        let name = self
            .explicit_name
            .clone()
            .or_else(|| existing.as_ref().map(|s| s.name.clone()))
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(default_node_name);

        // 安全红线：显式 `--token` 与 Sidecar `--ready-json` 的临时凭证绝不写入磁盘 `server.json`，仅留存内存态。
        let (runtime_token, persisted_token, persisted_migrated) = if let Some(explicit) = self.explicit_token.clone() {
            let disk_tok = existing.as_ref().map(|s| s.token.clone()).unwrap_or_default();
            let disk_mig = existing.as_ref().map(|s| s.token_migrated).unwrap_or(true);
            (explicit, disk_tok, disk_mig)
        } else if self.ready_json {
            let disk_tok = existing.as_ref().map(|s| s.token.clone()).unwrap_or_default();
            let disk_mig = existing.as_ref().map(|s| s.token_migrated).unwrap_or(true);
            (generate_token(), disk_tok, disk_mig)
        } else if migrated {
            (String::new(), String::new(), true)
        } else if let Some(tok) = existing
            .as_ref()
            .map(|s| s.token.clone())
            .filter(|s| !s.trim().is_empty())
        {
            // 旧版 server.json 仍存在明文 token：留待启动阶段迁入 auth.db 哈希表后清空
            (tok.clone(), tok, false)
        } else {
            // 全新独立部署：绝不往 server.json 落明文 token，由 auth.db 签发并只打印一次初始 PAT
            (String::new(), String::new(), true)
        };

        let disk_state = PersistedServerState {
            node_id: node_id.clone(),
            token: persisted_token,
            name: name.clone(),
            token_migrated: persisted_migrated,
        };
        if existing.as_ref() != Some(&disk_state) || !state_file.is_file() {
            let text = serde_json::to_string_pretty(&disk_state)?;
            write_private_state_file(&state_file, text.as_bytes())?;
        } else {
            harden_private_file_permissions(&state_file);
        }
        let state = PersistedServerState {
            node_id,
            token: runtime_token,
            name,
            token_migrated: persisted_migrated,
        };
        Ok(ResolvedIdentity {
            state,
            state_file,
            generated_now,
        })
    }
}

impl ResolvedIdentity {
    pub fn mark_token_migrated(&mut self) -> Result<()> {
        if self.state.token_migrated && self.state.token.is_empty() {
            return Ok(());
        }
        self.state.token.clear();
        self.state.token_migrated = true;
        let text = serde_json::to_string_pretty(&self.state)?;
        write_private_state_file(&self.state_file, text.as_bytes())
    }
}

const MAX_STATE_FILE_BYTES: u64 = 1024 * 1024;

fn write_private_state_file(path: &Path, bytes: &[u8]) -> Result<()> {
    use std::io::Write;
    let parent = path
        .parent()
        .ok_or_else(|| anyhow!("Invalid server state path"))?;
    let name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("server.json");
    let tmp = parent.join(format!("{name}.{}.tmp", uuid::Uuid::new_v4()));
    let write_res = (|| -> std::io::Result<()> {
        let mut opts = std::fs::OpenOptions::new();
        opts.write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }
        let mut f = opts.open(&tmp)?;
        f.write_all(bytes)?;
        f.sync_all()
    })();
    if let Err(err) = write_res {
        let _ = std::fs::remove_file(&tmp);
        return Err(err.into());
    }
    if let Err(err) = std::fs::rename(&tmp, path) {
        let _ = std::fs::remove_file(&tmp);
        return Err(err.into());
    }
    harden_private_file_permissions(path);
    Ok(())
}

fn harden_private_file_permissions(path: &Path) {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o600));
    }
    #[cfg(not(unix))]
    {
        let _ = path;
    }
}

fn read_state_file(path: &Path) -> Option<PersistedServerState> {
    use std::io::Read;
    let file = std::fs::File::open(path).ok()?;
    let mut raw = Vec::new();
    file.take(MAX_STATE_FILE_BYTES + 1)
        .read_to_end(&mut raw)
        .ok()?;
    if raw.len() as u64 > MAX_STATE_FILE_BYTES {
        return None;
    }
    serde_json::from_slice(&raw).ok()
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
  --port <port>          Bind port (0 = ephemeral OS port; default: 8765 or MIO_PORT)
  --token <token>        Explicit API bearer token (default: MIO_SERVER_TOKEN; standalone uses hashed PATs in auth.db)
  --name <name>          Display name for this node (or MIO_NODE_NAME)
  --web-dir <path>       Serve external static Web UI directory at `/` (or MIO_WEB_DIR; auto-detects ./web)
  --no-web               Disable static Web UI auto-detection
  --web-password <pwd>   [Legacy] Bootstrap admin password if no admin exists yet (or MIO_WEB_PASSWORD)
  --setup-code <code>    Explicit one-time OOBE setup code for first admin creation (or MIO_SETUP_CODE)
  --hide-lock-profile    Hide user avatar, nickname & wallpaper on unauthenticated Web lock screen
  --reset-2fa            Rescue CLI: disable TOTP 2FA and clear recovery codes in auth.db, then exit
  --reset-admin          Rescue CLI: clear admin account & revoke web sessions to re-run OOBE, then exit
  --ready-json           Sidecar mode: route logs to stderr and flush one `MIO_READY <json>` line to stdout";

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_sidecar_flags_and_format_ready_line() {
        let opts = LaunchOptions::parse_from_args(vec![
            "--host".to_string(),
            "127.0.0.1".to_string(),
            "--port".to_string(),
            "0".to_string(),
            "--token".to_string(),
            "secret-tok".to_string(),
            "--ready-json".to_string(),
        ])
        .unwrap();
        assert_eq!(opts.host, "127.0.0.1");
        assert_eq!(opts.port, 0);
        assert_eq!(opts.explicit_token.as_deref(), Some("secret-tok"));
        assert!(opts.ready_json);

        let identity = ResolvedIdentity {
            state: PersistedServerState {
                node_id: "node-1".to_string(),
                token: "secret-tok".to_string(),
                name: "Win Desktop".to_string(),
                token_migrated: false,
            },
            state_file: PathBuf::from("server.json"),
            generated_now: false,
        };
        let bound: SocketAddr = "127.0.0.1:54321".parse().unwrap();
        let line = ReadyAnnouncement::from_bound(bound, &identity)
            .format_ready_line()
            .unwrap();
        assert!(line.starts_with(READY_LINE_PREFIX));
        assert!(!line.contains("secret-tok"), "token must not leak to stdout");
        let parsed: ReadyAnnouncement =
            serde_json::from_str(line.strip_prefix(READY_LINE_PREFIX).unwrap()).unwrap();
        assert_eq!(parsed.base_url, "http://127.0.0.1:54321");
        assert_eq!(parsed.port, 54321);
        assert_eq!(parsed.node_id, "node-1");
        assert_eq!(parsed.protocol_version, PROTOCOL_VERSION);

        // Security regression: empty or whitespace --token MUST be rejected instead of dropping into OpenLocal
        assert!(LaunchOptions::parse_from_args(vec!["--token".to_string(), "".to_string()]).is_err());
        assert!(LaunchOptions::parse_from_args(vec!["--token".to_string(), "   ".to_string()]).is_err());

        // IPv6 host binding regression: bare ::1 / :: and bracketed [::1] must parse cleanly
        assert_eq!(
            parse_bind_addr("::1", 8765).unwrap(),
            "[::1]:8765".parse::<SocketAddr>().unwrap()
        );
        assert_eq!(
            parse_bind_addr("[::1]", 8765).unwrap(),
            "[::1]:8765".parse::<SocketAddr>().unwrap()
        );
        assert_eq!(
            parse_bind_addr("::", 8765).unwrap(),
            "[::]:8765".parse::<SocketAddr>().unwrap()
        );
        assert_eq!(
            parse_bind_addr("127.0.0.1", 8765).unwrap(),
            "127.0.0.1:8765".parse::<SocketAddr>().unwrap()
        );
    }
}
