//! Shadow-Git 回合级工作区代码快照（`ShadowGitCheckpointManager`）：
//! - 在 `<data_dir>/checkpoints/repos/<workspace_id>.git` 维护独立的裸影子仓库，
//!   全程通过 `GIT_DIR` + `GIT_WORK_TREE` + 临时 `GIT_INDEX_FILE` 操作，**绝对不触碰、不改名、不污染用户目录自带的 `.git/`**；
//! - 元数据索引落在独立 SQLite `<data_dir>/checkpoints/index.db`（带正式 `PRAGMA user_version` 迁移），零破坏性清库；
//! - 任何回滚（`restore`）前强制先拍摄一张 `pre_restore` 安全快照，确保回滚操作本身可随时撤销。

use mio_model::{RestoreCheckpointResponseDto, WorkspaceCheckpointDto};
use rusqlite::{params, Connection};
use std::collections::HashSet;
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use uuid::Uuid;

const MAX_SHADOW_STDOUT_BYTES: usize = 16 * 1024 * 1024;
const MAX_SHADOW_STDERR_BYTES: usize = 1024 * 1024;

pub const CHECKPOINTS_SCHEMA_VERSION: i32 = 1;
const SHADOW_GIT_TIMEOUT: Duration = Duration::from_secs(60);
/// 单文件体积硬上限（5 MiB）：超过此体积的二进制/大文件自动写入影子排除表，绝不拖慢或撑爆快照库。
pub const MAX_CHECKPOINT_FILE_BYTES: u64 = 5 * 1024 * 1024;
/// 单工作区最多保留的快照数：超出自动淘汰最旧记录并回收影子引用。
pub const MAX_CHECKPOINTS_PER_WORKSPACE: usize = 30;

const SHADOW_EXCLUDE_RULES: &str = "\
# Mio Shadow-Git automatic exclusions (never touch user repo, heavy build caches, or large binaries)
.git/
.git
target/
node_modules/
.gradle/
build/
.mio-sandbox-tmp/
.DS_Store
*.mp4
*.mov
*.mkv
*.avi
*.wav
*.flac
*.mp3
*.zip
*.7z
*.tar
*.gz
*.rar
*.apk
*.ipa
*.dmg
*.iso
*.exe
*.dll
*.so
*.dylib
*.bin
*.gguf
*.safetensors
*.onnx
*.pt
*.pth
*.psd
";

/// 判断工具调用是否会修改工作区文件（统一委托 `descriptors::is_workspace_mutating_tool` 单一真相源）。
pub fn is_workspace_mutating_tool(tool_name: &str) -> bool {
    crate::descriptors::is_workspace_mutating_tool(tool_name)
}

#[derive(Debug, Clone)]
pub struct CaptureCheckpointRequest {
    pub session_id: String,
    pub workspace_id: String,
    pub workspace_root: PathBuf,
    pub run_id: Option<String>,
    pub step: u32,
    pub trigger_tool: String,
    pub label: String,
}

#[derive(Clone)]
pub struct ShadowGitCheckpointManager {
    root_dir: PathBuf,
    repos_dir: PathBuf,
    db_path: PathBuf,
    lock: Arc<Mutex<()>>,
}

impl ShadowGitCheckpointManager {
    pub fn open(data_dir: impl AsRef<Path>) -> Result<Self, String> {
        let root_dir = data_dir.as_ref().join("checkpoints");
        let repos_dir = root_dir.join("repos");
        fs::create_dir_all(&repos_dir).map_err(|e| format!("创建 checkpoints 目录失败：{e}"))?;
        let db_path = root_dir.join("index.db");
        let conn = open_and_migrate(&db_path)?;
        drop(conn);
        Ok(Self {
            root_dir,
            repos_dir,
            db_path,
            lock: Arc::new(Mutex::new(())),
        })
    }

    pub fn is_git_available() -> bool {
        let mut cmd = git_command();
        cmd.arg("--version");
        cmd.output().map(|o| o.status.success()).unwrap_or(false)
    }

    fn shadow_repo_dir(&self, workspace_id: &str) -> PathBuf {
        let safe: String = workspace_id
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() || matches!(c, '-' | '_') {
                    c
                } else {
                    '_'
                }
            })
            .collect();
        let name = if safe.is_empty() {
            "default".to_string()
        } else {
            safe
        };
        self.repos_dir.join(format!("{name}.git"))
    }

    fn ensure_shadow_repo(&self, workspace_id: &str) -> Result<PathBuf, String> {
        let repo_dir = self.shadow_repo_dir(workspace_id);
        if !repo_dir.join("HEAD").is_file() {
            fs::create_dir_all(&repo_dir).map_err(|e| format!("创建影子仓库目录失败：{e}"))?;
            let out = git_command()
                .arg("init")
                .arg("--bare")
                .arg(&repo_dir)
                .output()
                .map_err(|e| format!("无法执行 git init --bare（宿主机可能未安装 git）：{e}"))?;
            if !out.status.success() {
                return Err(format!(
                    "初始化影子 Git 仓库失败：{}",
                    String::from_utf8_lossy(&out.stderr).trim()
                ));
            }
        }
        let info_dir = repo_dir.join("info");
        fs::create_dir_all(&info_dir).map_err(|e| format!("创建影子 info 目录失败：{e}"))?;
        let exclude_file = info_dir.join("exclude");
        let needs_write = fs::read_to_string(&exclude_file)
            .map(|s| s != SHADOW_EXCLUDE_RULES)
            .unwrap_or(true);
        if needs_write {
            fs::write(&exclude_file, SHADOW_EXCLUDE_RULES)
                .map_err(|e| format!("写入影子 exclude 规则失败：{e}"))?;
        }
        Ok(repo_dir)
    }

    /// 拍摄一次当前工作区的 Shadow-Git 不可变快照并写入 SQLite 索引。
    pub fn capture(&self, req: &CaptureCheckpointRequest) -> Result<WorkspaceCheckpointDto, String> {
        if !req.workspace_root.is_dir() {
            return Err(format!(
                "工作区目录不存在：{}",
                req.workspace_root.display()
            ));
        }
        let _guard = self.lock.lock().expect("shadow git lock poisoned");
        let repo_dir = self.ensure_shadow_repo(&req.workspace_id)?;
        refresh_dynamic_oversize_excludes(&repo_dir, &req.workspace_root);
        let temp_idx = TempIndexGuard::new(&self.root_dir);

        // 1. 将当前工作区文件（遵循影子 info/exclude，完全忽略 .git/）写入临时索引
        run_shadow_git(
            &repo_dir,
            &req.workspace_root,
            &temp_idx.path,
            &["add", "-A", "--", "."],
        )?;
        let tree_hash = run_shadow_git(
            &repo_dir,
            &req.workspace_root,
            &temp_idx.path,
            &["write-tree"],
        )?
        .trim()
        .to_string();

        let files_raw = run_shadow_git_bytes(
            &repo_dir,
            &req.workspace_root,
            &temp_idx.path,
            &["ls-tree", "-r", "-z", "--name-only", &tree_hash],
        )?;
        let file_count = split_nul_paths(&files_raw).len();

        let conn = open_and_migrate(&self.db_path)?;
        let parent_commit: Option<String> = conn
            .query_row(
                "SELECT commit_hash FROM workspace_checkpoints WHERE workspace_id = ?1 ORDER BY created_at DESC, rowid DESC LIMIT 1",
                params![req.workspace_id],
                |r| r.get(0),
            )
            .ok();

        let mut commit_args: Vec<&str> = vec!["commit-tree", &tree_hash];
        if let Some(ref p) = parent_commit {
            if !p.trim().is_empty() {
                commit_args.push("-p");
                commit_args.push(p.as_str());
            }
        }
        let msg = if req.label.trim().is_empty() {
            format!("checkpoint:{}", req.trigger_tool)
        } else {
            req.label.clone()
        };
        commit_args.push("-m");
        commit_args.push(&msg);

        let commit_hash = run_shadow_git(
            &repo_dir,
            &req.workspace_root,
            &temp_idx.path,
            &commit_args,
        )?
        .trim()
        .to_string();

        let cp_id = Uuid::new_v4().to_string();
        let ref_name = format!("refs/mio/checkpoints/{cp_id}");
        let _ = run_shadow_git(
            &repo_dir,
            &req.workspace_root,
            &temp_idx.path,
            &["update-ref", &ref_name, &commit_hash],
        );

        let now = now_epoch_ms();
        let dto = WorkspaceCheckpointDto {
            id: cp_id,
            session_id: req.session_id.clone(),
            workspace_id: req.workspace_id.clone(),
            workspace_root: req.workspace_root.to_string_lossy().to_string(),
            run_id: req.run_id.clone(),
            step: req.step,
            trigger_tool: req.trigger_tool.clone(),
            label: msg,
            commit_hash,
            tree_hash,
            file_count,
            created_at: now,
        };

        conn.execute(
            "INSERT INTO workspace_checkpoints (
                id, session_id, workspace_id, workspace_root, run_id, step,
                trigger_tool, label, commit_hash, tree_hash, file_count, created_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
            params![
                dto.id,
                dto.session_id,
                dto.workspace_id,
                dto.workspace_root,
                dto.run_id,
                dto.step as i64,
                dto.trigger_tool,
                dto.label,
                dto.commit_hash,
                dto.tree_hash,
                dto.file_count as i64,
                dto.created_at,
            ],
        )
        .map_err(|e| format!("写入快照索引失败：{e}"))?;

        if req.trigger_tool != "pre_restore" {
            prune_excess_checkpoints(&conn, &repo_dir, &req.workspace_id, MAX_CHECKPOINTS_PER_WORKSPACE);
        }

        Ok(dto)
    }

    pub fn list_for_session(
        &self,
        session_id: &str,
        limit: usize,
    ) -> Result<Vec<WorkspaceCheckpointDto>, String> {
        let conn = open_and_migrate(&self.db_path)?;
        let cap = limit.clamp(1, 200) as i64;
        let mut stmt = conn
            .prepare(
                "SELECT id, session_id, workspace_id, workspace_root, run_id, step,
                        trigger_tool, label, commit_hash, tree_hash, file_count, created_at
                 FROM workspace_checkpoints
                 WHERE session_id = ?1
                 ORDER BY created_at DESC, rowid DESC
                 LIMIT ?2",
            )
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map(params![session_id, cap], row_to_dto)
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r.map_err(|e| e.to_string())?);
        }
        Ok(out)
    }

    pub fn delete_for_sessions(&self, session_ids: &[String]) -> usize {
        if session_ids.is_empty() {
            return 0;
        }
        let _guard = self.lock.lock().expect("shadow git lock poisoned");
        let Ok(conn) = open_and_migrate(&self.db_path) else {
            return 0;
        };
        let mut removed = 0usize;
        let mut refs_to_drop: Vec<(String, String)> = Vec::new();
        for sid in session_ids {
            if let Ok(mut stmt) = conn.prepare(
                "SELECT id, workspace_id FROM workspace_checkpoints WHERE session_id = ?1",
            ) {
                if let Ok(rows) = stmt.query_map(params![sid], |r| {
                    Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
                }) {
                    refs_to_drop.extend(rows.flatten());
                }
            }
            if let Ok(n) = conn.execute(
                "DELETE FROM workspace_checkpoints WHERE session_id = ?1",
                params![sid],
            ) {
                removed = removed.saturating_add(n);
            }
        }
        for (cp_id, ws_id) in refs_to_drop {
            let repo_dir = self.shadow_repo_dir(&ws_id);
            if repo_dir.join("HEAD").is_file() {
                let ref_name = format!("refs/mio/checkpoints/{cp_id}");
                let _ = git_command()
                    .arg("--git-dir")
                    .arg(&repo_dir)
                    .args(["update-ref", "-d", &ref_name])
                    .output();
            }
        }
        removed
    }

    pub fn get(
        &self,
        session_id: &str,
        checkpoint_id: &str,
    ) -> Result<Option<WorkspaceCheckpointDto>, String> {
        let conn = open_and_migrate(&self.db_path)?;
        let mut stmt = conn
            .prepare(
                "SELECT id, session_id, workspace_id, workspace_root, run_id, step,
                        trigger_tool, label, commit_hash, tree_hash, file_count, created_at
                 FROM workspace_checkpoints
                 WHERE session_id = ?1 AND id = ?2
                 LIMIT 1",
            )
            .map_err(|e| e.to_string())?;
        match stmt.query_row(params![session_id, checkpoint_id], row_to_dto) {
            Ok(dto) => Ok(Some(dto)),
            Err(rusqlite::Error::QueryReturnedNoRows) => Ok(None),
            Err(e) => Err(e.to_string()),
        }
    }

    /// 安全回滚工作区至目标快照：先自动拍摄 `pre_restore` 安全点，再按树精确还原文件，严禁触碰 `.git/`。
    pub fn restore(
        &self,
        session_id: &str,
        checkpoint_id: &str,
    ) -> Result<RestoreCheckpointResponseDto, String> {
        let target = self
            .get(session_id, checkpoint_id)?
            .ok_or_else(|| format!("快照 '{checkpoint_id}' 不存在"))?;
        let workspace_root = PathBuf::from(&target.workspace_root);
        if !workspace_root.is_dir() {
            return Err(format!("快照关联工作区不存在：{}", workspace_root.display()));
        }

        // 1. 回滚前先强制保留当前状态作为 pre_restore 安全点
        let short_id: String = target.id.chars().take(8).collect();
        let safety = self.capture(&CaptureCheckpointRequest {
            session_id: session_id.to_string(),
            workspace_id: target.workspace_id.clone(),
            workspace_root: workspace_root.clone(),
            run_id: None,
            step: 0,
            trigger_tool: "pre_restore".to_string(),
            label: format!("回滚至 {short_id} 前的自动安全快照"),
        })?;

        let _guard = self.lock.lock().expect("shadow git lock poisoned");
        let repo_dir = self.ensure_shadow_repo(&target.workspace_id)?;
        refresh_dynamic_oversize_excludes(&repo_dir, &workspace_root);
        let temp_idx = TempIndexGuard::new(&self.root_dir);

        // 2. 列出目标树包含的全部安全相对路径
        let target_raw = run_shadow_git_bytes(
            &repo_dir,
            &workspace_root,
            &temp_idx.path,
            &["ls-tree", "-r", "-z", "--name-only", &target.tree_hash],
        )?;
        let target_paths: HashSet<String> = split_nul_paths(&target_raw).into_iter().collect();

        // 3. 列出当前工作区非忽略文件，删除快照之后新增的多余文件（绝不碰 .git/ 及被忽略目录）
        run_shadow_git(
            &repo_dir,
            &workspace_root,
            &temp_idx.path,
            &["add", "-A", "--", "."],
        )?;
        let current_raw = run_shadow_git_bytes(
            &repo_dir,
            &workspace_root,
            &temp_idx.path,
            &["ls-files", "-z"],
        )?;
        let current_paths = split_nul_paths(&current_raw);

        let canon_root = fs::canonicalize(&workspace_root).ok();
        let mut removed_files = 0usize;
        for rel in current_paths {
            if !target_paths.contains(&rel) && is_safe_shadow_rel_path(&rel) {
                let full = workspace_root.join(&rel);
                let parent_contained = match (&canon_root, full.parent().and_then(|p| fs::canonicalize(p).ok())) {
                    (Some(cr), Some(cp)) => cp.starts_with(cr),
                    _ => false,
                };
                if !parent_contained {
                    continue;
                }
                let is_removable = fs::symlink_metadata(&full)
                    .map(|m| m.is_file() || m.file_type().is_symlink())
                    .unwrap_or(false);
                if is_removable && fs::remove_file(&full).is_ok() {
                    removed_files += 1;
                    prune_empty_parents(&workspace_root, full.parent());
                }
            }
        }

        // 4. 从目标树重建临时索引并强制检出工作区文件
        run_shadow_git(
            &repo_dir,
            &workspace_root,
            &temp_idx.path,
            &["read-tree", "--reset", &target.tree_hash],
        )?;
        if !target_paths.is_empty() {
            run_shadow_git(
                &repo_dir,
                &workspace_root,
                &temp_idx.path,
                &["checkout-index", "-a", "-f"],
            )?;
        }

        Ok(RestoreCheckpointResponseDto {
            restored_checkpoint_id: target.id,
            safety_checkpoint_id: safety.id,
            restored_files: target_paths.len(),
            removed_files,
        })
    }
}

fn open_and_migrate(db_path: &Path) -> Result<Connection, String> {
    let conn = Connection::open(db_path).map_err(|e| format!("打开快照库失败：{e}"))?;
    conn.execute_batch(
        "PRAGMA foreign_keys = ON;
         PRAGMA journal_mode = WAL;
         PRAGMA synchronous = NORMAL;
         PRAGMA busy_timeout = 5000;",
    )
    .map_err(|e| format!("配置快照库 PRAGMA 失败：{e}"))?;
    let current_ver: i32 = conn
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .unwrap_or(0);
    if current_ver < 1 {
        conn.execute_batch(
            "BEGIN IMMEDIATE;
             CREATE TABLE IF NOT EXISTS workspace_checkpoints (
                 id TEXT NOT NULL PRIMARY KEY,
                 session_id TEXT NOT NULL,
                 workspace_id TEXT NOT NULL,
                 workspace_root TEXT NOT NULL,
                 run_id TEXT,
                 step INTEGER NOT NULL DEFAULT 0,
                 trigger_tool TEXT NOT NULL,
                 label TEXT NOT NULL,
                 commit_hash TEXT NOT NULL,
                 tree_hash TEXT NOT NULL,
                 file_count INTEGER NOT NULL DEFAULT 0,
                 created_at INTEGER NOT NULL
             );
             CREATE INDEX IF NOT EXISTS idx_checkpoints_session
                 ON workspace_checkpoints (session_id, created_at DESC);
             CREATE INDEX IF NOT EXISTS idx_checkpoints_workspace
                 ON workspace_checkpoints (workspace_id, created_at DESC);
             PRAGMA user_version = 1;
             COMMIT;",
        )
        .map_err(|e| format!("迁移快照库至 v1 失败：{e}"))?;
    }
    Ok(conn)
}

fn row_to_dto(r: &rusqlite::Row<'_>) -> rusqlite::Result<WorkspaceCheckpointDto> {
    Ok(WorkspaceCheckpointDto {
        id: r.get(0)?,
        session_id: r.get(1)?,
        workspace_id: r.get(2)?,
        workspace_root: r.get(3)?,
        run_id: r.get(4)?,
        step: r.get::<_, i64>(5)?.max(0) as u32,
        trigger_tool: r.get(6)?,
        label: r.get(7)?,
        commit_hash: r.get(8)?,
        tree_hash: r.get(9)?,
        file_count: r.get::<_, i64>(10)?.max(0) as usize,
        created_at: r.get(11)?,
    })
}

fn git_command() -> Command {
    let mut cmd = Command::new("git");
    cmd.stdin(Stdio::null())
        .env("GIT_TERMINAL_PROMPT", "0")
        .env("GCM_INTERACTIVE", "never");
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000);
    }
    cmd
}

fn run_shadow_git(
    repo_dir: &Path,
    work_tree: &Path,
    index_file: &Path,
    args: &[&str],
) -> Result<String, String> {
    let bytes = run_shadow_git_bytes(repo_dir, work_tree, index_file, args)?;
    Ok(String::from_utf8_lossy(&bytes).to_string())
}

fn run_shadow_git_bytes(
    repo_dir: &Path,
    work_tree: &Path,
    index_file: &Path,
    args: &[&str],
) -> Result<Vec<u8>, String> {
    let sub = args.first().copied().unwrap_or("");
    let mut child = git_command()
        .arg("-c")
        .arg("core.quotepath=false")
        .arg("-c")
        .arg("core.autocrlf=false")
        .args(args)
        .env("GIT_DIR", repo_dir)
        .env("GIT_WORK_TREE", work_tree)
        .env("GIT_INDEX_FILE", index_file)
        .env("GIT_AUTHOR_NAME", "Mio Checkpoint")
        .env("GIT_AUTHOR_EMAIL", "checkpoint@mio.local")
        .env("GIT_COMMITTER_NAME", "Mio Checkpoint")
        .env("GIT_COMMITTER_EMAIL", "checkpoint@mio.local")
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("执行影子 git {sub:?} 失败：{e}"))?;
    let stdout_pipe = child.stdout.take();
    let stderr_pipe = child.stderr.take();
    let out_handle = std::thread::spawn(move || {
        stdout_pipe
            .map(|r| crate::worktree::read_pipe_bounded_and_drain(r, MAX_SHADOW_STDOUT_BYTES))
            .unwrap_or_default()
    });
    let err_handle = std::thread::spawn(move || {
        stderr_pipe
            .map(|r| crate::worktree::read_pipe_bounded_and_drain(r, MAX_SHADOW_STDERR_BYTES))
            .unwrap_or_default()
    });
    let deadline = Instant::now() + SHADOW_GIT_TIMEOUT;
    let status = loop {
        match child.try_wait() {
            Ok(Some(st)) => break st,
            Ok(None) => {
                if Instant::now() >= deadline {
                    let _ = child.kill();
                    let _ = child.wait();
                    let _ = out_handle.join();
                    let _ = err_handle.join();
                    return Err(format!(
                        "影子 git {sub:?} 执行超时（>{}s）已中止",
                        SHADOW_GIT_TIMEOUT.as_secs()
                    ));
                }
                std::thread::sleep(Duration::from_millis(20));
            }
            Err(e) => {
                let _ = child.kill();
                let _ = child.wait();
                let _ = out_handle.join();
                let _ = err_handle.join();
                return Err(format!("等待影子 git {sub:?} 失败：{e}"));
            }
        }
    };
    let stdout = out_handle.join().unwrap_or_default();
    let stderr = err_handle.join().unwrap_or_default();
    if !status.success() {
        return Err(format!(
            "影子 git {sub:?} 返回失败（exit={:?}）：{}",
            status.code(),
            String::from_utf8_lossy(&stderr).trim()
        ));
    }
    Ok(stdout)
}

fn split_nul_paths(bytes: &[u8]) -> Vec<String> {
    bytes
        .split(|&b| b == 0)
        .filter(|s| !s.is_empty())
        .map(|s| String::from_utf8_lossy(s).to_string())
        .collect()
}

fn is_safe_shadow_rel_path(rel: &str) -> bool {
    let p = Path::new(rel);
    if p.is_absolute() {
        return false;
    }
    for comp in p.components() {
        match comp {
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => return false,
            Component::Normal(os)
                if os.to_str().is_some_and(mio_model::is_git_dir_name) =>
            {
                return false
            }
            _ => {}
        }
    }
    true
}

fn prune_empty_parents(root: &Path, mut current: Option<&Path>) {
    while let Some(dir) = current {
        if mio_model::path_eq_os(dir, root) || !mio_model::path_starts_with_os(dir, root) {
            break;
        }
        let is_empty = fs::read_dir(dir)
            .map(|mut rd| rd.next().is_none())
            .unwrap_or(false);
        if is_empty {
            let _ = fs::remove_dir(dir);
            current = dir.parent();
        } else {
            break;
        }
    }
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// 扫描工作区中超过 `MAX_CHECKPOINT_FILE_BYTES`（5 MiB）的大文件，追加到影子 `info/exclude`，避免大文件拖垮快照。
fn refresh_dynamic_oversize_excludes(repo_dir: &Path, workspace_root: &Path) {
    let mut oversized = Vec::new();
    collect_oversize_files(workspace_root, workspace_root, 0, &mut oversized);
    let mut rules = String::from(SHADOW_EXCLUDE_RULES);
    if !oversized.is_empty() {
        rules.push_str("# Dynamic oversized file exclusions (>5 MiB)\n");
        for rel in oversized {
            rules.push('/');
            rules.push_str(&rel);
            rules.push('\n');
        }
    }
    let exclude_file = repo_dir.join("info").join("exclude");
    let _ = fs::write(&exclude_file, rules);
}

fn collect_oversize_files(root: &Path, dir: &Path, depth: usize, out: &mut Vec<String>) {
    if depth > 6 || out.len() >= 256 {
        return;
    }
    let Ok(rd) = fs::read_dir(dir) else {
        return;
    };
    for entry in rd.flatten() {
        let name = entry.file_name();
        let name_s = name.to_string_lossy();
        if matches!(
            name_s.as_ref(),
            ".git" | "target" | "node_modules" | ".gradle" | "build" | ".mio-sandbox-tmp"
        ) {
            continue;
        }
        let path = entry.path();
        let Ok(meta) = fs::symlink_metadata(&path) else {
            continue;
        };
        if meta.file_type().is_symlink() {
            continue;
        }
        if meta.is_dir() {
            collect_oversize_files(root, &path, depth + 1, out);
        } else if meta.len() > MAX_CHECKPOINT_FILE_BYTES {
            if let Ok(rel) = path.strip_prefix(root) {
                out.push(rel.to_string_lossy().replace('\\', "/"));
            }
        }
    }
}

/// 自动淘汰超出上限的最旧快照并清理影子 ref（定期触发轻量化 `git gc --auto`）。
fn prune_excess_checkpoints(conn: &Connection, repo_dir: &Path, workspace_id: &str, keep: usize) {
    let Ok(mut stmt) = conn.prepare(
        "SELECT id FROM workspace_checkpoints
         WHERE workspace_id = ?1
         ORDER BY created_at DESC, rowid DESC
         LIMIT -1 OFFSET ?2",
    ) else {
        return;
    };
    let old_ids: Vec<String> = stmt
        .query_map(params![workspace_id, keep as i64], |r| r.get(0))
        .ok()
        .map(|rows| rows.flatten().collect())
        .unwrap_or_default();
    if old_ids.is_empty() {
        return;
    }
    for id in &old_ids {
        let _ = conn.execute("DELETE FROM workspace_checkpoints WHERE id = ?1", params![id]);
        let ref_name = format!("refs/mio/checkpoints/{id}");
        let _ = git_command()
            .arg("--git-dir")
            .arg(repo_dir)
            .args(["update-ref", "-d", &ref_name])
            .output();
    }
    let _ = git_command()
        .arg("--git-dir")
        .arg(repo_dir)
        .args(["gc", "--auto", "--quiet"])
        .output();
}

struct TempIndexGuard {
    path: PathBuf,
}

impl TempIndexGuard {
    fn new(root_dir: &Path) -> Self {
        Self {
            path: root_dir.join(format!("tmp-index-{}", Uuid::new_v4())),
        }
    }
}

impl Drop for TempIndexGuard {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.path);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shadow_git_captures_and_restores_without_touching_user_git_repo() {
        if !ShadowGitCheckpointManager::is_git_available() {
            return;
        }
        let root = std::env::temp_dir().join(format!("mio_shadow_git_{}", Uuid::new_v4()));
        let data_dir = root.join("data");
        let ws = root.join("workspace");
        fs::create_dir_all(&ws).unwrap();

        // 在工作区里先建一个真实用户 Git 仓库和初始提交
        let run_user_git = |args: &[&str]| {
            let o = git_command()
                .current_dir(&ws)
                .args(args)
                .env("GIT_AUTHOR_NAME", "User")
                .env("GIT_AUTHOR_EMAIL", "u@example.com")
                .env("GIT_COMMITTER_NAME", "User")
                .env("GIT_COMMITTER_EMAIL", "u@example.com")
                .output()
                .unwrap();
            assert!(
                o.status.success(),
                "user git {:?} failed: {}",
                args,
                String::from_utf8_lossy(&o.stderr)
            );
            String::from_utf8_lossy(&o.stdout).trim().to_string()
        };
        run_user_git(&["init"]);
        fs::write(ws.join("main.rs"), "fn main() { println!(\"v1\"); }\n").unwrap();
        fs::write(ws.join("keep.txt"), "original keep").unwrap();
        run_user_git(&["add", "."]);
        run_user_git(&["commit", "-m", "user initial commit"]);
        let head_before = run_user_git(&["rev-parse", "HEAD"]);

        let mgr = ShadowGitCheckpointManager::open(&data_dir).unwrap();
        // 1. 拍摄变更前快照
        let cp1 = mgr
            .capture(&CaptureCheckpointRequest {
                session_id: "s-1".into(),
                workspace_id: "ws-1".into(),
                workspace_root: ws.clone(),
                run_id: Some("run-1".into()),
                step: 1,
                trigger_tool: "workenv_edit_file".into(),
                label: "before edit".into(),
            })
            .unwrap();
        assert_eq!(cp1.file_count, 2);

        // 2. 模拟 AI 改坏代码：修改 main.rs、删掉 keep.txt、新增 extra/junk.txt
        fs::write(ws.join("main.rs"), "BROKEN SYNTAX").unwrap();
        fs::remove_file(ws.join("keep.txt")).unwrap();
        fs::create_dir_all(ws.join("extra")).unwrap();
        fs::write(ws.join("extra/junk.txt"), "should vanish").unwrap();

        // 3. 回滚至 cp1
        let restored = mgr.restore("s-1", &cp1.id).unwrap();
        assert_eq!(restored.restored_checkpoint_id, cp1.id);
        assert_eq!(restored.restored_files, 2);
        assert_eq!(restored.removed_files, 1);

        // 验证工作区精准恢复、多余文件清除、用户 .git 历史零污染
        assert_eq!(
            fs::read_to_string(ws.join("main.rs")).unwrap(),
            "fn main() { println!(\"v1\"); }\n"
        );
        assert_eq!(fs::read_to_string(ws.join("keep.txt")).unwrap(), "original keep");
        assert!(!ws.join("extra/junk.txt").exists());
        assert_eq!(run_user_git(&["rev-parse", "HEAD"]), head_before);
        assert_eq!(run_user_git(&["rev-list", "--count", "HEAD"]), "1");

        // 4. 验证 pre_restore 安全快照也能反向撤销回滚
        let list = mgr.list_for_session("s-1", 10).unwrap();
        assert_eq!(list.len(), 2);
        assert_eq!(list[0].id, restored.safety_checkpoint_id);
        assert_eq!(list[0].trigger_tool, "pre_restore");

        // 5. 验证 >5 MiB 大文件与常见二进制扩展名被自动跳过，且不拖垮快照
        fs::write(ws.join("huge.dat"), vec![b'A'; (MAX_CHECKPOINT_FILE_BYTES as usize) + 1024]).unwrap();
        fs::write(ws.join("movie.mp4"), b"fake-mp4-bytes").unwrap();
        let cp_after_big = mgr
            .capture(&CaptureCheckpointRequest {
                session_id: "s-1".into(),
                workspace_id: "ws-1".into(),
                workspace_root: ws.clone(),
                run_id: None,
                step: 2,
                trigger_tool: "workenv_write_file".into(),
                label: "skip huge".into(),
            })
            .unwrap();
        assert_eq!(
            cp_after_big.file_count, 2,
            "oversized >5MiB file and .mp4 must be excluded from shadow snapshot"
        );

        let undo = mgr.restore("s-1", &restored.safety_checkpoint_id).unwrap();
        assert_eq!(undo.restored_checkpoint_id, restored.safety_checkpoint_id);
        assert_eq!(fs::read_to_string(ws.join("main.rs")).unwrap(), "BROKEN SYNTAX");
        assert!(ws.join("extra/junk.txt").exists());
        // 被排除的 huge.dat 与 movie.mp4 绝不会被误删
        assert!(ws.join("huge.dat").exists());
        assert!(ws.join("movie.mp4").exists());

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn restore_with_non_ascii_checkpoint_id_does_not_panic() {
        if !ShadowGitCheckpointManager::is_git_available() {
            return;
        }
        let root = std::env::temp_dir().join(format!("mio_shadow_utf8_{}", Uuid::new_v4()));
        let data_dir = root.join("data");
        let ws = root.join("workspace");
        fs::create_dir_all(&ws).unwrap();
        fs::write(ws.join("note.txt"), "v1").unwrap();

        let mgr = ShadowGitCheckpointManager::open(&data_dir).unwrap();
        let cp = mgr
            .capture(&CaptureCheckpointRequest {
                session_id: "s-utf8".into(),
                workspace_id: "ws-utf8".into(),
                workspace_root: ws.clone(),
                run_id: None,
                step: 1,
                trigger_tool: "write_file".into(),
                label: "init".into(),
            })
            .unwrap();

        // 将快照 ID 改为含多字节中文字符的 ID（长度 > 8 字节且第 8 字节落在中文字符内部）
        let non_ascii_id = "快照中文标识-123456";
        let conn = open_and_migrate(&mgr.db_path).unwrap();
        conn.execute(
            "UPDATE workspace_checkpoints SET id = ?1 WHERE id = ?2",
            params![non_ascii_id, cp.id],
        )
        .unwrap();
        drop(conn);

        fs::write(ws.join("note.txt"), "v2").unwrap();
        let restored = mgr.restore("s-utf8", non_ascii_id).unwrap();
        assert_eq!(restored.restored_checkpoint_id, non_ascii_id);
        assert_eq!(fs::read_to_string(ws.join("note.txt")).unwrap(), "v1");

        let safety = mgr
            .get("s-utf8", &restored.safety_checkpoint_id)
            .unwrap()
            .expect("safety checkpoint must exist");
        assert!(
            safety.label.contains("快照中文标识-1"),
            "safety label should safely take 8 chars, got: {}",
            safety.label
        );
        let _ = fs::remove_dir_all(&root);
    }
}
