use crate::AppState;
use axum::extract::{Query, State};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use mio_model::{
    HostDirectoryCreateDto, HostDirectoryEntry, HostDirectoryListing, HostDirectoryRoot,
    HostDirectoryRoots, StringValueDto,
};
use serde::Deserialize;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Arc;

const MAX_DIR_ENTRIES: usize = 500;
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
    match tokio::task::spawn_blocking(move || {
        build_host_roots(&default_dir, &workenv_id, &workspaces)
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
        build_directory_listing(&default_dir, &raw_path, include_files)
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
        create_host_directory(&default_dir, &body.parent_path, &body.name)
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
    if let Some(host_fs) = state.kernel.platform().host_fs.clone() {
        return match host_fs.resolve_default_dir(&query.path).await {
            Ok(Some(display)) => Json(StringValueDto::some(display)).into_response(),
            Ok(None) => Json(StringValueDto::none()).into_response(),
            Err(e) => crate::internal_error(e),
        };
    }
    let base = state.kernel.workspaces().default_dir().to_path_buf();
    let trimmed = query.path.trim();
    let target = if trimmed.is_empty() {
        base
    } else {
        let p = normalize_input_path(trimmed);
        if p.is_absolute() {
            p
        } else {
            base.join(p)
        }
    };
    let display = canonical_or_normalized(&target);
    Json(StringValueDto::some(display)).into_response()
}

fn resolve_base_dir(state: &AppState, workenv_id: &str) -> PathBuf {
    let trimmed = workenv_id.trim();
    let dir = if trimmed.is_empty() {
        state.kernel.workspaces().default_dir().to_path_buf()
    } else if state.kernel.workspaces().get(trimmed).is_some() {
        state.kernel.workspaces().resolve_dir(Some(trimmed))
    } else if let Some(root) = state.kernel.workenvs().root_dir(trimmed) {
        root
    } else {
        state.kernel.workspaces().default_dir().to_path_buf()
    };
    let _ = fs::create_dir_all(&dir);
    dir
}

fn build_host_roots(
    default_dir: &Path,
    workenv_id: &str,
    workspaces: &[mio_model::Workspace],
) -> HostDirectoryRoots {
    let os_name = host_os_display_name().to_string();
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

    // 用户主目录快捷入口（Windows / macOS / Linux 通用）
    if let Some(home) = detect_home_dir() {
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
            );
        }
    }

    // Windows 枚举全部可达盘符（C:/、D:/ ...）；Unix 补充系统根 /
    #[cfg(target_os = "windows")]
    {
        for letter in b'A'..=b'Z' {
            let drive = format!("{}:\\", letter as char);
            let p = Path::new(&drive);
            if p.is_dir() && fs::read_dir(p).is_ok() {
                let display = format!("{}:/", letter as char);
                let label = format!("{}:", letter as char);
                push_unique_root(
                    &mut roots,
                    HostDirectoryRoot {
                        id: format!("drive_{label}"),
                        label,
                        path: display,
                        is_default: false,
                        is_workspace: false,
                        accessible: true,
                    },
                );
            }
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        push_unique_root(
            &mut roots,
            HostDirectoryRoot {
                id: "host_root".to_string(),
                label: "根目录 (/)".to_string(),
                path: "/".to_string(),
                is_default: false,
                is_workspace: false,
                accessible: true,
            },
        );
    }

    // 已建工作区快捷入口
    if workenv_id.trim().is_empty() {
        for ws in workspaces {
            let p = Path::new(&ws.path);
            if p.is_dir() {
                let display = canonical_or_normalized(p);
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

fn build_directory_listing(
    default_dir: &Path,
    raw_path: &str,
    include_files: bool,
) -> HostDirectoryListing {
    let trimmed = raw_path.trim();
    let target = if trimmed.is_empty() {
        default_dir.to_path_buf()
    } else {
        let p = normalize_input_path(trimmed);
        if p.is_absolute() {
            p
        } else {
            default_dir.join(p)
        }
    };

    let canon = match fs::canonicalize(&target) {
        Ok(p) if p.is_dir() => p,
        _ if target.is_dir() => target.clone(),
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

    let mut collected: Vec<HostDirectoryEntry> = Vec::new();
    for entry in rd.flatten() {
        let path = entry.path();
        let Ok(meta) = fs::metadata(&path) else {
            continue;
        };
        let is_dir = meta.is_dir();
        if !is_dir && !(include_files && meta.is_file()) {
            continue;
        }
        let name = entry.file_name().to_string_lossy().to_string();
        if name.is_empty() {
            continue;
        }
        let has_project_instructions = is_dir
            && PROJECT_INSTRUCTION_FILES
                .iter()
                .any(|f| path.join(f).is_file());
        let display = canonical_or_normalized(&path);
        collected.push(HostDirectoryEntry {
            name,
            path: display,
            is_directory: is_dir,
            size_bytes: if is_dir { 0 } else { meta.len() as i64 },
            has_project_instructions,
            writable: !meta.permissions().readonly(),
        });
    }

    collected.sort_by(|a, b| {
        (!a.is_directory)
            .cmp(&(!b.is_directory))
            .then_with(|| a.name.starts_with('.').cmp(&b.name.starts_with('.')))
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });
    if collected.len() > MAX_DIR_ENTRIES {
        collected.truncate(MAX_DIR_ENTRIES);
    }

    HostDirectoryListing {
        current_path,
        parent_path,
        entries: collected,
        can_create,
        error: None,
    }
}

fn create_host_directory(default_dir: &Path, parent_path: &str, name: &str) -> Option<String> {
    let trimmed_name = name.trim();
    if trimmed_name.is_empty()
        || trimmed_name == "."
        || trimmed_name == ".."
        || trimmed_name.contains(['/', '\\', '\0'])
    {
        return None;
    }
    #[cfg(target_os = "windows")]
    if trimmed_name.contains([':', '*', '?', '"', '<', '>', '|']) {
        return None;
    }

    let parent_trimmed = parent_path.trim();
    let parent = if parent_trimmed.is_empty() {
        default_dir.to_path_buf()
    } else {
        let p = normalize_input_path(parent_trimmed);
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

fn push_unique_root(list: &mut Vec<HostDirectoryRoot>, candidate: HostDirectoryRoot) {
    let exists = list.iter().any(|existing| {
        #[cfg(target_os = "windows")]
        {
            existing.path.eq_ignore_ascii_case(&candidate.path)
        }
        #[cfg(not(target_os = "windows"))]
        {
            existing.path == candidate.path
        }
    });
    if !exists {
        list.push(candidate);
    }
}

fn detect_home_dir() -> Option<PathBuf> {
    #[cfg(target_os = "windows")]
    {
        std::env::var_os("USERPROFILE")
            .or_else(|| std::env::var_os("HOME"))
            .map(PathBuf::from)
    }
    #[cfg(not(target_os = "windows"))]
    {
        std::env::var_os("HOME").map(PathBuf::from)
    }
}

fn host_os_display_name() -> &'static str {
    match std::env::consts::OS {
        "windows" => "Windows",
        "macos" => "macOS",
        "linux" => "Linux",
        "android" => "Android",
        other => other,
    }
}

fn normalize_input_path(raw: &str) -> PathBuf {
    let trimmed = raw.trim();
    // 兼容 Windows 裸盘符输入（如 "C:" → "C:\"）
    #[cfg(target_os = "windows")]
    if trimmed.len() == 2 && trimmed.as_bytes()[1] == b':' && trimmed.as_bytes()[0].is_ascii_alphabetic() {
        return PathBuf::from(format!("{trimmed}\\"));
    }
    PathBuf::from(trimmed)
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

        let state = Arc::new(AppState {
            node_id: "node-fs-test".to_string(),
            node_name: "FS Test".to_string(),
            auth: ServerAuth::new("fs-tok"),
            kernel: AgentKernel::with_data_dir(
                MioDb::open_in_memory().unwrap(),
                temp_root.join("data"),
            ),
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
        assert!(
            roots.roots.iter().any(|r| r.id.starts_with("drive_")),
            "Windows node must expose drive roots"
        );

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
            .oneshot(
                Request::builder()
                    .method("POST")
                    .uri("/api/v1/workenvs/fs/mkdir")
                    .header(AUTHORIZATION, "Bearer fs-tok")
                    .header(CONTENT_TYPE, "application/json")
                    .body(Body::from(
                        serde_json::to_string(&HostDirectoryCreateDto {
                            workenv_id: String::new(),
                            parent_path: dir_str,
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

        let _ = fs::remove_dir_all(&temp_root);
    }
}
