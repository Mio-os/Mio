use crate::AppState;
use axum::extract::{Query, State};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use mio_model::{
    HostDirectoryCreateDto, HostDirectoryEntry, HostDirectoryListing, HostDirectoryRoot,
    HostDirectoryRoots, StringValueDto,
};
use mio_tools::HostOsFsEnv;
use serde::Deserialize;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Arc;

const MAX_DIR_ENTRIES: usize = 500;
const MAX_DIR_SCAN_ENTRIES: usize = 2000;
const PROJECT_INSTRUCTION_FILES: &[&str] = &["AGENTS.md", "CLAUDE.md", "GEMINI.md"];

/// 宿主机目录浏览与建目录路由（1:1 对齐 JVM `WorkEnvRoutes.kt` `/api/v1/workenvs/fs/*`）：
/// - `GET /api/v1/workenvs/fs/roots?workenvId=...`
/// - `GET /api/v1/workenvs/fs/dirs?workenvId=...&path=...&includeFiles=true|false`
/// - `POST /api/v1/workenvs/fs/mkdir`
/// - `GET /api/v1/workenvs/default/resolve-dir?path=...`
pub fn host_fs_routes() -> Router<Arc<AppState>> {
    Router::new()
        .route("/workenvs/fs/roots", get(browse_roots))
        .route("/workenvs/fs/dirs", get(list_directories))
        .route("/workenvs/fs/mkdir", post(create_directory))
        .route("/workenvs/default/resolve-dir", get(resolve_default_dir))
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RootsQuery {
    #[serde(default)]
    workenv_id: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DirsQuery {
    #[serde(default)]
    workenv_id: String,
    #[serde(default)]
    path: String,
    #[serde(default)]
    include_files: bool,
}

#[derive(Debug, Deserialize)]
struct ResolveDirQuery {
    #[serde(default)]
    path: String,
}

async fn browse_roots(
    State(state): State<Arc<AppState>>,
    Query(query): Query<RootsQuery>,
) -> Response {
    if let Some(host_fs) = state.kernel.platform().host_fs.clone() {
        return match host_fs.browse_roots(&query.workenv_id).await {
            Ok(roots) => Json(roots).into_response(),
            Err(e) => crate::internal_error(e),
        };
    }
    let default_dir = resolve_base_dir(&state, &query.workenv_id);
    let workspaces = state.kernel.workspaces().list();
    let workenv_id = query.workenv_id;
    let os_fs = state.kernel.platform().host_os_fs.clone();
    let fallback_os_name = state.kernel.platform().platform_name.clone();
    match tokio::task::spawn_blocking(move || {
        let _ = fs::create_dir_all(&default_dir);
        build_host_roots(
            &default_dir,
            &workenv_id,
            &workspaces,
            os_fs.as_deref(),
            &fallback_os_name,
        )
    })
    .await
    {
        Ok(roots) => Json(roots).into_response(),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

async fn list_directories(
    State(state): State<Arc<AppState>>,
    Query(query): Query<DirsQuery>,
) -> Response {
    let os_fs = state.kernel.platform().host_os_fs.clone();
    if !query.path.trim().is_empty()
        && parse_safe_host_fs_path(&query.path, os_fs.as_deref()).is_none()
    {
        return Json(HostDirectoryListing {
            current_path: query.path,
            parent_path: None,
            entries: Vec::new(),
            can_create: false,
            error: Some("非法路径：禁止访问网络共享、设备或备用数据流路径".to_string()),
        })
        .into_response();
    }
    if let Some(host_fs) = state.kernel.platform().host_fs.clone() {
        return match host_fs
            .list_directories(&query.workenv_id, &query.path, query.include_files)
            .await
        {
            Ok(listing) => Json(listing).into_response(),
            Err(e) => Json(HostDirectoryListing {
                current_path: query.path,
                parent_path: None,
                entries: Vec::new(),
                can_create: false,
                error: Some(e),
            })
            .into_response(),
        };
    }
    let default_dir = resolve_base_dir(&state, &query.workenv_id);
    let raw_path = query.path;
    let include_files = query.include_files;
    let listing = tokio::task::spawn_blocking(move || {
        let _ = fs::create_dir_all(&default_dir);
        build_directory_listing(&default_dir, &raw_path, include_files, os_fs.as_deref())
    })
    .await
    .unwrap_or_else(|e| HostDirectoryListing {
        current_path: String::new(),
        parent_path: None,
        entries: Vec::new(),
        can_create: false,
        error: Some(format!("读取目录失败：{e}")),
    });
    Json(listing).into_response()
}

async fn create_directory(
    State(state): State<Arc<AppState>>,
    Json(body): Json<HostDirectoryCreateDto>,
) -> Response {
    let os_fs = state.kernel.platform().host_os_fs.clone();
    if is_safe_host_dir_name(&body.name).is_none() {
        return Json(StringValueDto::none()).into_response();
    }
    if !body.parent_path.trim().is_empty()
        && parse_safe_host_fs_path(&body.parent_path, os_fs.as_deref()).is_none()
    {
        return Json(StringValueDto::none()).into_response();
    }
    if let Some(host_fs) = state.kernel.platform().host_fs.clone() {
        return match host_fs
            .create_directory(&body.workenv_id, &body.parent_path, &body.name)
            .await
        {
            Ok(Some(path)) => Json(StringValueDto::some(path)).into_response(),
            _ => Json(StringValueDto::none()).into_response(),
        };
    }
    let default_dir = resolve_base_dir(&state, &body.workenv_id);
    let created = tokio::task::spawn_blocking(move || {
        let _ = fs::create_dir_all(&default_dir);
        create_host_directory(&default_dir, &body.parent_path, &body.name, os_fs.as_deref())
    })
    .await
    .ok()
    .flatten();
    match created {
        Some(path) => Json(StringValueDto::some(path)).into_response(),
        None => Json(StringValueDto::none()).into_response(),
    }
}

async fn resolve_default_dir(
    State(state): State<Arc<AppState>>,
    Query(query): Query<ResolveDirQuery>,
) -> Response {
    let os_fs = state.kernel.platform().host_os_fs.clone();
    let trimmed = query.path.trim();
    let parsed_path = if trimmed.is_empty() {
        None
    } else {
        let Some(safe) = parse_safe_host_fs_path(trimmed, os_fs.as_deref()) else {
            return Json(StringValueDto::none()).into_response();
        };
        Some(safe)
    };
    if let Some(host_fs) = state.kernel.platform().host_fs.clone() {
        return match host_fs.resolve_default_dir(&query.path).await {
            Ok(Some(display)) => Json(StringValueDto::some(display)).into_response(),
            Ok(None) => Json(StringValueDto::none()).into_response(),
            Err(e) => crate::internal_error(e),
        };
    }
    let base = state.kernel.workspaces().default_dir().to_path_buf();
    let target = match parsed_path {
        None => base,
        Some(p) => {
            if p.is_absolute() {
                p
            } else {
                base.join(p)
            }
        }
    };
    match tokio::task::spawn_blocking(move || canonical_or_normalized(&target)).await {
        Ok(display) => Json(StringValueDto::some(display)).into_response(),
        Err(e) => crate::internal_error(e.to_string()),
    }
}

fn resolve_base_dir(state: &AppState, workenv_id: &str) -> PathBuf {
    let trimmed = workenv_id.trim();
    if trimmed.is_empty() {
        state.kernel.workspaces().default_dir().to_path_buf()
    } else if state.kernel.workspaces().get(trimmed).is_some() {
        state.kernel.workspaces().resolve_dir(Some(trimmed))
    } else if let Some(root) = state.kernel.workenvs().root_dir(trimmed) {
        root
    } else {
        state.kernel.workspaces().default_dir().to_path_buf()
    }
}

fn build_host_roots(
    default_dir: &Path,
    workenv_id: &str,
    workspaces: &[mio_model::Workspace],
    os_fs: Option<&dyn HostOsFsEnv>,
    fallback_os_name: &str,
) -> HostDirectoryRoots {
    let os_name = os_fs
        .map(|env| env.os_display_name().to_string())
        .unwrap_or_else(|| {
            if fallback_os_name.trim().is_empty() {
                "Unknown".to_string()
            } else {
                fallback_os_name.to_string()
            }
        });
    let ignore_case = os_fs.is_some_and(HostOsFsEnv::path_eq_ignore_case);
    let default_path = canonical_or_normalized(default_dir);
    let mut roots = Vec::new();

    roots.push(HostDirectoryRoot {
        id: if workenv_id.trim().is_empty() {
            "default".to_string()
        } else {
            "workspace_default".to_string()
        },
        label: if workenv_id.trim().is_empty() {
            "默认工作目录".to_string()
        } else {
            "工作区根目录".to_string()
        },
        path: default_path.clone(),
        is_default: true,
        is_workspace: !workenv_id.trim().is_empty(),
        accessible: true,
    });

    // 用户主目录与 OS 顶级根入口统一由平台插槽 HostOsFsEnv 提供（公共路由零 OS 分支）
    if let Some(env) = os_fs {
        if let Some(home) = env.home_dir() {
            if home.is_dir() {
                let home_display = canonical_or_normalized(&home);
                push_unique_root(
                    &mut roots,
                    HostDirectoryRoot {
                        id: "host_home".to_string(),
                        label: "用户主目录".to_string(),
                        path: home_display,
                        is_default: false,
                        is_workspace: false,
                        accessible: true,
                    },
                    ignore_case,
                );
            }
        }
        for sys_root in env.system_roots() {
            push_unique_root(&mut roots, sys_root, ignore_case);
        }
    }

    // 已建工作区快捷入口
    if workenv_id.trim().is_empty() {
        for ws in workspaces {
            let Some(p) = parse_safe_host_fs_path(&ws.path, os_fs) else {
                continue;
            };
            if p.is_dir() {
                let display = canonical_or_normalized(&p);
                push_unique_root(
                    &mut roots,
                    HostDirectoryRoot {
                        id: format!("workspace_{}", ws.id),
                        label: ws.name.clone(),
                        path: display,
                        is_default: false,
                        is_workspace: true,
                        accessible: true,
                    },
                    ignore_case,
                );
            }
        }
    }

    HostDirectoryRoots {
        os_name,
        default_path,
        roots,
        host_access_granted: true,
        permission_hint: None,
    }
}

struct RawDirCandidate {
    name: String,
    path: PathBuf,
    is_dir: bool,
    size_bytes: i64,
    writable: bool,
}

fn build_directory_listing(
    default_dir: &Path,
    raw_path: &str,
    include_files: bool,
    os_fs: Option<&dyn HostOsFsEnv>,
) -> HostDirectoryListing {
    let trimmed = raw_path.trim();
    let target = if trimmed.is_empty() {
        default_dir.to_path_buf()
    } else {
        let Some(p) = parse_safe_host_fs_path(trimmed, os_fs) else {
            return HostDirectoryListing {
                current_path: trimmed.to_string(),
                parent_path: None,
                entries: Vec::new(),
                can_create: false,
                error: Some("非法路径：禁止访问网络共享、设备或备用数据流路径".to_string()),
            };
        };
        if p.is_absolute() {
            p
        } else {
            default_dir.join(p)
        }
    };

    let canon = match fs::canonicalize(&target) {
        Ok(p) if p.is_dir() => p,
        _ => {
            return HostDirectoryListing {
                current_path: if trimmed.is_empty() {
                    canonical_or_normalized(default_dir)
                } else {
                    trimmed.to_string()
                },
                parent_path: None,
                entries: Vec::new(),
                can_create: false,
                error: Some("目录不存在或无访问权限".to_string()),
            };
        }
    };

    let current_path = normalize_display_path(&canon);
    let parent_path = canon.parent().and_then(|parent| {
        let p_display = normalize_display_path(parent);
        if p_display == current_path || p_display.is_empty() {
            None
        } else {
            Some(p_display)
        }
    });
    let can_create = fs::metadata(&canon)
        .map(|m| !m.permissions().readonly())
        .unwrap_or(false);

    let rd = match fs::read_dir(&canon) {
        Ok(rd) => rd,
        Err(e) => {
            return HostDirectoryListing {
                current_path,
                parent_path,
                entries: Vec::new(),
                can_create,
                error: Some(format!("读取目录失败：{e}")),
            };
        }
    };

    let mut candidates: Vec<RawDirCandidate> = Vec::new();
    for entry in rd.take(MAX_DIR_SCAN_ENTRIES).flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        if name.is_empty() {
            continue;
        }
        let path = entry.path();
        let (is_dir, size_bytes, writable) = match entry.file_type() {
            Ok(ft) if !ft.is_symlink() => {
                let is_dir = ft.is_dir();
                if !is_dir && !(include_files && ft.is_file()) {
                    continue;
                }
                let Ok(meta) = entry.metadata() else {
                    continue;
                };
                (
                    is_dir,
                    if is_dir { 0 } else { meta.len() as i64 },
                    !meta.permissions().readonly(),
                )
            }
            _ => {
                let Ok(meta) = fs::metadata(&path) else {
                    continue;
                };
                let is_dir = meta.is_dir();
                if !is_dir && !(include_files && meta.is_file()) {
                    continue;
                }
                (
                    is_dir,
                    if is_dir { 0 } else { meta.len() as i64 },
                    !meta.permissions().readonly(),
                )
            }
        };
        candidates.push(RawDirCandidate {
            name,
            path,
            is_dir,
            size_bytes,
            writable,
        });
    }

    candidates.sort_by(|a, b| {
        (!a.is_dir)
            .cmp(&(!b.is_dir))
            .then_with(|| a.name.starts_with('.').cmp(&b.name.starts_with('.')))
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });
    if candidates.len() > MAX_DIR_ENTRIES {
        candidates.truncate(MAX_DIR_ENTRIES);
    }

    let collected = candidates
        .into_iter()
        .map(|c| {
            let has_project_instructions = c.is_dir
                && PROJECT_INSTRUCTION_FILES
                    .iter()
                    .any(|f| c.path.join(f).is_file());
            let display = normalize_display_path(&c.path);
            HostDirectoryEntry {
                name: c.name,
                path: display,
                is_directory: c.is_dir,
                size_bytes: c.size_bytes,
                has_project_instructions,
                writable: c.writable,
            }
        })
        .collect();

    HostDirectoryListing {
        current_path,
        parent_path,
        entries: collected,
        can_create,
        error: None,
    }
}

fn create_host_directory(
    default_dir: &Path,
    parent_path: &str,
    name: &str,
    os_fs: Option<&dyn HostOsFsEnv>,
) -> Option<String> {
    let trimmed_name = is_safe_host_dir_name(name)?;

    let parent_trimmed = parent_path.trim();
    let parent = if parent_trimmed.is_empty() {
        default_dir.to_path_buf()
    } else {
        let p = parse_safe_host_fs_path(parent_trimmed, os_fs)?;
        if p.is_absolute() {
            p
        } else {
            default_dir.join(p)
        }
    };
    let canon_parent = fs::canonicalize(&parent).ok()?;
    if !canon_parent.is_dir() {
        return None;
    }
    let new_dir = canon_parent.join(trimmed_name);
    if !new_dir.exists() {
        fs::create_dir(&new_dir).ok()?;
    }
    if !new_dir.is_dir() {
        return None;
    }
    Some(canonical_or_normalized(&new_dir))
}

fn parse_safe_host_fs_path(raw: &str, os_fs: Option<&dyn HostOsFsEnv>) -> Option<PathBuf> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.chars().any(char::is_control) {
        return None;
    }
    let safe = mio_kernel::parse_safe_local_file_path(trimmed)?;
    let safe_str = safe.to_str()?;
    let b = safe_str.as_bytes();
    // 拦截 Windows 盘符相对路径（含 "C:foo" 及 "file:///C:foo" 解包后），仅允许裸盘符 "C:" 或带分隔符 "C:/..." / "C:\..."
    if b.len() > 2
        && b[0].is_ascii_alphabetic()
        && b[1] == b':'
        && !matches!(b[2], b'\\' | b'/')
    {
        return None;
    }
    if b.len() == 2 && b[0].is_ascii_alphabetic() && b[1] == b':' {
        let normalized = os_fs?.normalize_bare_drive(safe_str);
        // 裸盘符只有在平台插槽规范化为绝对盘符根（如 "C:\" / "C:/"）时才放行，无插槽时一律 Fail-Closed
        let nb = normalized.as_bytes();
        if nb.len() >= 3
            && nb[0].is_ascii_alphabetic()
            && nb[1] == b':'
            && matches!(nb[2], b'\\' | b'/')
        {
            return Some(PathBuf::from(normalized));
        }
        return None;
    }
    Some(safe)
}

fn is_safe_host_dir_name(raw_name: &str) -> Option<&str> {
    if raw_name.ends_with('.')
        || raw_name.ends_with(' ')
        || raw_name.chars().any(char::is_control)
    {
        return None;
    }
    let trimmed = raw_name.trim();
    if trimmed.is_empty()
        || trimmed == "."
        || trimmed == ".."
        || trimmed.ends_with('.')
        || trimmed.ends_with(' ')
        || trimmed.contains(['/', '\\', ':', '*', '?', '"', '<', '>', '|'])
        || is_windows_reserved_device_name(trimmed)
    {
        return None;
    }
    Some(trimmed)
}

fn is_windows_reserved_device_name(name: &str) -> bool {
    let base = name
        .trim_end_matches(['.', ' '])
        .split('.')
        .next()
        .unwrap_or("")
        .trim_end_matches(' ');
    let upper = base.to_ascii_uppercase();
    matches!(
        upper.as_str(),
        "CON"
            | "PRN"
            | "AUX"
            | "NUL"
            | "COM1"
            | "COM2"
            | "COM3"
            | "COM4"
            | "COM5"
            | "COM6"
            | "COM7"
            | "COM8"
            | "COM9"
            | "LPT1"
            | "LPT2"
            | "LPT3"
            | "LPT4"
            | "LPT5"
            | "LPT6"
            | "LPT7"
            | "LPT8"
            | "LPT9"
    )
}

fn push_unique_root(
    list: &mut Vec<HostDirectoryRoot>,
    candidate: HostDirectoryRoot,
    ignore_case: bool,
) {
    let exists = list.iter().any(|existing| {
        if ignore_case {
            existing.path.eq_ignore_ascii_case(&candidate.path)
        } else {
            existing.path == candidate.path
        }
    });
    if !exists {
        list.push(candidate);
    }
}

fn canonical_or_normalized(path: &Path) -> String {
    match fs::canonicalize(path) {
        Ok(canon) => normalize_display_path(&canon),
        Err(_) => normalize_display_path(path),
    }
}

fn normalize_display_path(path: &Path) -> String {
    let raw = path.to_string_lossy();
    let stripped = if let Some(unc) = raw.strip_prefix(r"\\?\UNC\") {
        format!(r"\\{unc}")
    } else {
        raw.strip_prefix(r"\\?\").unwrap_or(&raw).to_string()
    };
    let forward = stripped.replace('\\', "/");
    // 保留根路径 `/` 与 Windows 盘符根 `C:/`，其余去掉尾斜杠
    if forward == "/" {
        return forward;
    }
    if forward.len() == 3 && forward.as_bytes()[1] == b':' && forward.as_bytes()[2] == b'/' {
        return forward;
    }
    forward.trim_end_matches('/').to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::auth::ServerAuth;
    use crate::build_router;
    use crate::event_bus::ServerEventBus;
    use axum::body::Body;
    use axum::http::header::{AUTHORIZATION, CONTENT_TYPE};
    use axum::http::{Request, StatusCode};
    use http_body_util::BodyExt;
    use mio_db::MioDb;
    use mio_kernel::AgentKernel;
    use tower::ServiceExt;

    #[tokio::test]
    async fn host_fs_roots_dirs_and_mkdir_match_jvm_contract() {
        let temp_root =
            std::env::temp_dir().join(format!("mio-host-fs-test-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(temp_root.join("alpha_proj")).unwrap();
        fs::write(temp_root.join("alpha_proj").join("AGENTS.md"), "# rules").unwrap();
        fs::create_dir_all(temp_root.join(".hidden_dir")).unwrap();
        fs::write(temp_root.join("readme.txt"), "hello").unwrap();

        let data_dir = temp_root.join("data");
        #[cfg(not(target_os = "android"))]
        let kernel = AgentKernel::with_adapters(
            MioDb::open_in_memory().unwrap(),
            data_dir.clone(),
            mio_platform_desktop::desktop_adapters_with_data_dir(&data_dir),
        );
        #[cfg(target_os = "android")]
        let kernel = AgentKernel::with_data_dir(MioDb::open_in_memory().unwrap(), data_dir);

        let state = Arc::new(AppState {
            node_id: "node-fs-test".to_string(),
            node_name: "FS Test".to_string(),
            auth: ServerAuth::new("fs-tok"),
            kernel,
            event_bus: ServerEventBus::new(),
        });
        let app = build_router(state);

        // 1. GET /workenvs/fs/roots
        let roots_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/workenvs/fs/roots?workenvId=")
                    .header(AUTHORIZATION, "Bearer fs-tok")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(roots_resp.status(), StatusCode::OK);
        let roots: HostDirectoryRoots = serde_json::from_slice(
            &roots_resp.into_body().collect().await.unwrap().to_bytes(),
        )
        .unwrap();
        assert!(!roots.os_name.is_empty());
        assert!(!roots.default_path.is_empty());
        assert!(roots.roots.iter().any(|r| r.is_default));
        #[cfg(target_os = "windows")]
        {
            assert_eq!(roots.os_name, "Windows");
            assert!(
                roots.roots.iter().any(|r| r.id.starts_with("drive_")),
                "Windows desktop adapter must expose drive_* roots, got: {:?}",
                roots.roots
            );
        }
        #[cfg(all(not(target_os = "windows"), not(target_os = "android")))]
        {
            assert!(
                roots
                    .roots
                    .iter()
                    .any(|r| r.id == "host_root" && r.path == "/"),
                "Unix desktop adapter must expose host_root '/', got: {:?}",
                roots.roots
            );
        }

        // 2. GET /workenvs/fs/dirs (includeFiles=false vs true)
        let dir_str = normalize_display_path(&temp_root);
        let encoded = dir_str.replace(':', "%3A").replace('/', "%2F");
        let dirs_only_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri(format!(
                        "/api/v1/workenvs/fs/dirs?workenvId=&path={encoded}&includeFiles=false"
                    ))
                    .header(AUTHORIZATION, "Bearer fs-tok")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(dirs_only_resp.status(), StatusCode::OK);
        let dirs_only: HostDirectoryListing = serde_json::from_slice(
            &dirs_only_resp
                .into_body()
                .collect()
                .await
                .unwrap()
                .to_bytes(),
        )
        .unwrap();
        assert!(dirs_only.error.is_none());
        assert!(dirs_only.entries.iter().all(|e| e.is_directory));
        let alpha = dirs_only
            .entries
            .iter()
            .find(|e| e.name == "alpha_proj")
            .expect("alpha_proj present");
        assert!(alpha.has_project_instructions);
        // 非隐藏目录排在点开头目录前
        let alpha_idx = dirs_only
            .entries
            .iter()
            .position(|e| e.name == "alpha_proj")
            .unwrap();
        let hidden_idx = dirs_only
            .entries
            .iter()
            .position(|e| e.name == ".hidden_dir")
            .unwrap();
        assert!(alpha_idx < hidden_idx);

        let with_files_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri(format!(
                        "/api/v1/workenvs/fs/dirs?workenvId=&path={encoded}&includeFiles=true"
                    ))
                    .header(AUTHORIZATION, "Bearer fs-tok")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        let with_files: HostDirectoryListing = serde_json::from_slice(
            &with_files_resp
                .into_body()
                .collect()
                .await
                .unwrap()
                .to_bytes(),
        )
        .unwrap();
        assert!(with_files
            .entries
            .iter()
            .any(|e| e.name == "readme.txt" && !e.is_directory && e.size_bytes == 5));

        // 3. POST /workenvs/fs/mkdir（合法目录创建 + 路径穿越拦截）
        let mkdir_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/workenvs/fs/mkdir")
                    .header(AUTHORIZATION, "Bearer fs-tok")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        serde_json::to_string(&HostDirectoryCreateDto {
                            workenv_id: String::new(),
                            parent_path: dir_str.clone(),
                            name: "new_workspace".to_string(),
                        })
                        .unwrap(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(mkdir_resp.status(), StatusCode::OK);
        let created_json: serde_json::Value = serde_json::from_slice(
            &mkdir_resp.into_body().collect().await.unwrap().to_bytes(),
        )
        .unwrap();
        assert!(created_json["value"]
            .as_str()
            .unwrap_or_default()
            .ends_with("/new_workspace"));
        assert!(temp_root.join("new_workspace").is_dir());

        let bad_mkdir_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/workenvs/fs/mkdir")
                    .header(AUTHORIZATION, "Bearer fs-tok")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        serde_json::to_string(&HostDirectoryCreateDto {
                            workenv_id: String::new(),
                            parent_path: dir_str.clone(),
                            name: "../escape".to_string(),
                        })
                        .unwrap(),
                    ))
                    .unwrap(),
            )
            .await
            .unwrap();
        let bad_json: serde_json::Value = serde_json::from_slice(
            &bad_mkdir_resp
                .into_body()
                .collect()
                .await
                .unwrap()
                .to_bytes(),
        )
        .unwrap();
        assert!(bad_json["value"].is_null());

        // 4. GET /workenvs/default/resolve-dir（正向目录解析 + Windows 裸盘符/file:///C: 规范化 + file:///C:foo 拦截）
        let resolve_ok_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri(format!("/api/v1/workenvs/default/resolve-dir?path={encoded}"))
                    .header(AUTHORIZATION, "Bearer fs-tok")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resolve_ok_resp.status(), StatusCode::OK);
        let resolve_ok: serde_json::Value = serde_json::from_slice(
            &resolve_ok_resp
                .into_body()
                .collect()
                .await
                .unwrap()
                .to_bytes(),
        )
        .unwrap();
        assert_eq!(
            resolve_ok["value"].as_str(),
            Some(canonical_or_normalized(&temp_root).as_str())
        );

        #[cfg(target_os = "windows")]
        {
            for bare_uri in ["C:", "file:///C:"] {
                let enc_drive = crate::percent_encode_query(bare_uri);
                let drive_resp = app
                    .clone()
                    .oneshot(
                        Request::builder()
                            .uri(format!(
                                "/api/v1/workenvs/default/resolve-dir?path={enc_drive}"
                            ))
                            .header(AUTHORIZATION, "Bearer fs-tok")
                            .body(Body::empty())
                            .unwrap(),
                    )
                    .await
                    .unwrap();
                assert_eq!(drive_resp.status(), StatusCode::OK);
                let drive_json: serde_json::Value = serde_json::from_slice(
                    &drive_resp.into_body().collect().await.unwrap().to_bytes(),
                )
                .unwrap();
                assert_eq!(
                    drive_json["value"].as_str(),
                    Some("C:/"),
                    "Windows desktop adapter must normalize {bare_uri} to C:/"
                );
            }
        }

        for drive_rel in ["C:foo", "file:///C:foo", "file:///c:%66oo"] {
            let enc_rel = crate::percent_encode_query(drive_rel);
            let rel_resp = app
                .clone()
                .oneshot(
                    Request::builder()
                        .uri(format!(
                            "/api/v1/workenvs/default/resolve-dir?path={enc_rel}"
                        ))
                        .header(AUTHORIZATION, "Bearer fs-tok")
                        .body(Body::empty())
                        .unwrap(),
                )
                .await
                .unwrap();
            let rel_json: serde_json::Value = serde_json::from_slice(
                &rel_resp.into_body().collect().await.unwrap().to_bytes(),
            )
            .unwrap();
            assert!(
                rel_json["value"].is_null(),
                "resolve-dir must reject drive-relative path {drive_rel}: {rel_json}"
            );
        }

        let _ = fs::remove_dir_all(&temp_root);
    }

    #[tokio::test]
    async fn host_fs_rejects_unc_ads_and_windows_reserved_device_names() {
        let temp_root =
            std::env::temp_dir().join(format!("mio-host-fs-sec-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&temp_root).unwrap();

        let state = Arc::new(AppState {
            node_id: "node-fs-sec".to_string(),
            node_name: "FS Sec".to_string(),
            auth: ServerAuth::new("fs-sec-tok"),
            kernel: AgentKernel::with_data_dir(
                MioDb::open_in_memory().unwrap(),
                temp_root.join("data"),
            ),
            event_bus: ServerEventBus::new(),
        });
        let app = build_router(state);
        let dir_str = normalize_display_path(&temp_root);

        // 1. UNC / 混合斜杠 / 设备前缀 / NTFS ADS 在 canonicalize 前一律拦截
        for bad_path in [
            r"\\attacker\share\secret",
            "//attacker/share/secret",
            r"\/attacker\share",
            r"/\attacker/share",
            r"\\.\pipe\mio",
            r"\\?\UNC\attacker\share",
            "file://attacker/share/x",
            "file:////attacker/share/x",
            "C:foo",
            "file:///C:foo",
            "file:///c:%66oo",
            "C:",
            "file:///C:",
            &format!("{dir_str}:Zone.Identifier"),
        ] {
            assert!(
                parse_safe_host_fs_path(bad_path, None).is_none(),
                "expected pre-canonicalization reject for {bad_path}"
            );
            let enc = crate::percent_encode_query(bad_path);
            let dirs_resp = app
                .clone()
                .oneshot(
                    Request::builder()
                        .uri(format!("/api/v1/workenvs/fs/dirs?path={enc}"))
                        .header(AUTHORIZATION, "Bearer fs-sec-tok")
                        .body(Body::empty())
                        .unwrap(),
                )
                .await
                .unwrap();
            assert_eq!(dirs_resp.status(), StatusCode::OK);
            let listing: HostDirectoryListing = serde_json::from_slice(
                &dirs_resp.into_body().collect().await.unwrap().to_bytes(),
            )
            .unwrap();
            assert!(listing.error.is_some(), "dirs must reject {bad_path}");
            assert!(listing.entries.is_empty());

            let resolve_resp = app
                .clone()
                .oneshot(
                    Request::builder()
                        .uri(format!("/api/v1/workenvs/default/resolve-dir?path={enc}"))
                        .header(AUTHORIZATION, "Bearer fs-sec-tok")
                        .body(Body::empty())
                        .unwrap(),
                )
                .await
                .unwrap();
            assert_eq!(resolve_resp.status(), StatusCode::OK);
            let resolved: serde_json::Value = serde_json::from_slice(
                &resolve_resp.into_body().collect().await.unwrap().to_bytes(),
            )
            .unwrap();
            assert!(
                resolved["value"].is_null(),
                "resolve-dir must return null for {bad_path}: {resolved}"
            );

            let mk_resp = app
                .clone()
                .oneshot(
                    Request::builder()
                        .method("POST")
                        .uri("/api/v1/workenvs/fs/mkdir")
                        .header(AUTHORIZATION, "Bearer fs-sec-tok")
                        .header(CONTENT_TYPE, "application/json")
                        .body(Body::from(
                            serde_json::to_string(&HostDirectoryCreateDto {
                                workenv_id: String::new(),
                                parent_path: bad_path.to_string(),
                                name: "ok_dir".to_string(),
                            })
                            .unwrap(),
                        ))
                        .unwrap(),
                )
                .await
                .unwrap();
            let mk_json: serde_json::Value = serde_json::from_slice(
                &mk_resp.into_body().collect().await.unwrap().to_bytes(),
            )
            .unwrap();
            assert!(mk_json["value"].is_null(), "mkdir parent must reject {bad_path}");
        }

        // 2. mkdir 拒绝 Windows 保留设备名（大小写/带扩展名）、尾点/尾空格与控制字符
        for bad_name in [
            "CON",
            "con",
            "Con.txt",
            "PRN",
            "AUX.log",
            "NUL",
            "NUL.",
            "nul.tar.gz",
            "COM1",
            "com9.bin",
            "LPT1",
            "lpt9.dat",
            "trailing.",
            "trailing ",
            "bad\nname",
            "bad:ads",
        ] {
            let resp = app
                .clone()
                .oneshot(
                    Request::builder()
                        .method("POST")
                        .uri("/api/v1/workenvs/fs/mkdir")
                        .header(AUTHORIZATION, "Bearer fs-sec-tok")
                        .header(CONTENT_TYPE, "application/json")
                        .body(Body::from(
                            serde_json::to_string(&HostDirectoryCreateDto {
                                workenv_id: String::new(),
                                parent_path: dir_str.clone(),
                                name: bad_name.to_string(),
                            })
                            .unwrap(),
                        ))
                        .unwrap(),
                )
                .await
                .unwrap();
            let json: serde_json::Value =
                serde_json::from_slice(&resp.into_body().collect().await.unwrap().to_bytes())
                    .unwrap();
            assert!(
                json["value"].is_null(),
                "mkdir must reject reserved/invalid name {bad_name:?}: {json}"
            );
        }

        let _ = fs::remove_dir_all(&temp_root);
    }

    #[tokio::test]
    async fn host_fs_headless_minimal_adapters_omit_os_drive_roots_while_preserving_workspace_and_security() {
        let temp_root =
            std::env::temp_dir().join(format!("mio-host-fs-headless-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&temp_root).unwrap();

        let ws_dir = temp_root.join("registered_ws");
        fs::create_dir_all(&ws_dir).unwrap();

        let kernel = AgentKernel::with_adapters(
            MioDb::open_in_memory().unwrap(),
            temp_root.join("data"),
            mio_tools::PlatformAdapters::minimal("Headless"),
        );
        let registered_ws = kernel
            .workspaces()
            .create("HeadlessWs", &ws_dir.to_string_lossy())
            .expect("create registered workspace");
        let state = Arc::new(AppState {
            node_id: "node-fs-headless".to_string(),
            node_name: "FS Headless".to_string(),
            auth: ServerAuth::new("fs-hl-tok"),
            kernel,
            event_bus: ServerEventBus::new(),
        });
        let app = build_router(state);

        let roots_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri("/api/v1/workenvs/fs/roots?workenvId=")
                    .header(AUTHORIZATION, "Bearer fs-hl-tok")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(roots_resp.status(), StatusCode::OK);
        let roots: HostDirectoryRoots = serde_json::from_slice(
            &roots_resp.into_body().collect().await.unwrap().to_bytes(),
        )
        .unwrap();

        assert_eq!(roots.os_name, "Headless");
        assert!(roots.roots.iter().any(|r| r.is_default));
        assert!(
            roots
                .roots
                .iter()
                .any(|r| r.id == format!("workspace_{}", registered_ws.id) && r.is_workspace),
            "headless roots must preserve registered workspaces, got: {:?}",
            roots.roots
        );
        assert!(
            !roots
                .roots
                .iter()
                .any(|r| r.id.starts_with("drive_") || r.id == "host_root" || r.id == "host_home"),
            "headless adapters without HostOsFsEnv must not probe OS drive/home/root entries, got: {:?}",
            roots.roots
        );

        let enc_bare = crate::percent_encode_query("C:");
        let bare_resp = app
            .clone()
            .oneshot(
                Request::builder()
                    .uri(format!("/api/v1/workenvs/default/resolve-dir?path={enc_bare}"))
                    .header(AUTHORIZATION, "Bearer fs-hl-tok")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        let bare_json: serde_json::Value = serde_json::from_slice(
            &bare_resp.into_body().collect().await.unwrap().to_bytes(),
        )
        .unwrap();
        assert!(
            bare_json["value"].is_null(),
            "headless mode without HostOsFsEnv must fail closed on bare drive 'C:'"
        );

        let enc = crate::percent_encode_query(r"\\attacker\share\secret");
        let dirs_resp = app
            .oneshot(
                Request::builder()
                    .uri(format!("/api/v1/workenvs/fs/dirs?path={enc}"))
                    .header(AUTHORIZATION, "Bearer fs-hl-tok")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        let listing: HostDirectoryListing = serde_json::from_slice(
            &dirs_resp.into_body().collect().await.unwrap().to_bytes(),
        )
        .unwrap();
        assert!(listing.error.is_some());

        let _ = fs::remove_dir_all(&temp_root);
    }
}
