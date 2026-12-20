//! 子代理并行 Git Worktree 隔离管理器（`SubagentWorktreeManager`，对齐 Claude Code `isolation: "worktree"`）：
//! - 当父会话调用 `agent_run(..., isolation="worktree")` 时，为该子代理在 `<data_dir>/worktrees/<short_id>`
//!   创建独立 Git 工作树与独立分支 `mio/subagent/<short_id>`，多个并行子代理互不踩脚、不污染主分支；
//! - 子代理结束后自动统计变更（`git status --short` + `git diff --stat HEAD`）：
//!   - 若无任何修改：自动清理 worktree 与临时分支，零垃圾残留；
//!   - 若产出修改：保留 worktree 目录与分支名并在回执摘要中清晰汇报，供父代理或用户安全审查/合并。

use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

const GIT_CMD_TIMEOUT: Duration = Duration::from_secs(30);

#[derive(Debug, Clone)]
pub struct WorktreeLease {
    pub repo_root: PathBuf,
    pub worktree_dir: PathBuf,
    pub branch_name: String,
}

/// RAII 作用域守卫：凡创建了子代理隔离 worktree，未显式 `.disarm()` 前任意 panic/早退/取消均自动回收，
/// 杜绝孤儿工作树目录与临时分支泄漏。
pub struct WorktreeGuard {
    lease: Option<WorktreeLease>,
    keep_if_dirty: bool,
}

impl WorktreeGuard {
    pub fn new(lease: WorktreeLease, keep_if_dirty: bool) -> Self {
        Self {
            lease: Some(lease),
            keep_if_dirty,
        }
    }

    pub fn lease(&self) -> Option<&WorktreeLease> {
        self.lease.as_ref()
    }

    pub fn disarm(&mut self) -> Option<WorktreeLease> {
        self.lease.take()
    }
}

impl Drop for WorktreeGuard {
    fn drop(&mut self) {
        if let Some(lease) = self.lease.take() {
            let keep_if_dirty = self.keep_if_dirty;
            if let Ok(handle) = tokio::runtime::Handle::try_current() {
                handle.spawn_blocking(move || {
                    let _ = SubagentWorktreeManager::finalize_lease(&lease, keep_if_dirty);
                });
            } else {
                let _ = SubagentWorktreeManager::finalize_lease(&lease, keep_if_dirty);
            }
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct WorktreeSummary {
    pub has_changes: bool,
    pub status_short: String,
    pub diff_stat: String,
}

#[derive(Debug, Clone)]
pub struct SubagentWorktreeManager {
    root_dir: PathBuf,
}

impl SubagentWorktreeManager {
    pub fn open(data_dir: impl AsRef<Path>) -> Self {
        let root_dir = data_dir.as_ref().join("worktrees");
        let _ = fs::create_dir_all(&root_dir);
        Self { root_dir }
    }

    pub fn create_for_subagent(
        &self,
        source_workspace: &Path,
        agent_id: &str,
    ) -> Result<WorktreeLease, String> {
        if !source_workspace.is_dir() {
            return Err(format!(
                "工作区目录不存在，无法创建隔离 worktree：{}",
                source_workspace.display()
            ));
        }
        let repo_root_raw = run_git(source_workspace, &["rev-parse", "--show-toplevel"])
            .map_err(|_| {
                format!(
                    "当前工作区不是 Git 仓库（{}），无法启用 isolation=\"worktree\"。",
                    source_workspace.display()
                )
            })?;
        let repo_root = PathBuf::from(repo_root_raw.trim());
        run_git(&repo_root, &["rev-parse", "--verify", "HEAD"]).map_err(|_| {
            "当前 Git 仓库尚无任何提交（HEAD 不存在），请先做一次 commit 再启用 worktree 隔离。"
                .to_string()
        })?;

        let short: String = agent_id
            .chars()
            .filter(|c| c.is_ascii_alphanumeric())
            .take(12)
            .collect();
        let base_slug = if short.is_empty() {
            uuid::Uuid::new_v4()
                .simple()
                .to_string()
                .chars()
                .take(12)
                .collect()
        } else {
            short
        };

        fs::create_dir_all(&self.root_dir)
            .map_err(|e| format!("创建 worktrees 目录失败：{e}"))?;
        // 先修剪已失效的陈旧 worktree 元数据，但绝不删除尚存的目录或既有分支，避免同前缀并发子代理互踩丢改动
        let _ = run_git(&repo_root, &["worktree", "prune"]);
        let mut slug = base_slug.clone();
        for _ in 0..8 {
            let candidate_dir = self.root_dir.join(&slug);
            let candidate_branch = format!("mio/subagent/{slug}");
            let branch_ref = format!("refs/heads/{candidate_branch}");
            let branch_exists = run_git(&repo_root, &["show-ref", "--verify", "--quiet", &branch_ref]).is_ok();
            if !candidate_dir.exists() && !branch_exists {
                break;
            }
            let suffix: String = uuid::Uuid::new_v4()
                .simple()
                .to_string()
                .chars()
                .take(6)
                .collect();
            slug = format!("{base_slug}-{suffix}");
        }
        let worktree_dir = self.root_dir.join(&slug);
        let branch_name = format!("mio/subagent/{slug}");
        let wt_str = worktree_dir.to_string_lossy().to_string();
        run_git(
            &repo_root,
            &["worktree", "add", "-b", &branch_name, &wt_str, "HEAD"],
        )?;

        Ok(WorktreeLease {
            repo_root,
            worktree_dir,
            branch_name,
        })
    }

    pub fn summarize_changes(lease: &WorktreeLease) -> WorktreeSummary {
        let status_short = run_git(&lease.worktree_dir, &["status", "--short"])
            .unwrap_or_default()
            .trim()
            .to_string();
        let diff_stat = run_git(&lease.worktree_dir, &["diff", "--stat", "HEAD"])
            .unwrap_or_default()
            .trim()
            .to_string();
        let commits_ahead = run_git(
            &lease.repo_root,
            &["rev-list", "--count", &format!("HEAD..{}", lease.branch_name)],
        )
        .ok()
        .and_then(|s| s.trim().parse::<usize>().ok())
        .unwrap_or(0);
        let has_changes = !status_short.is_empty() || !diff_stat.is_empty() || commits_ahead > 0;
        WorktreeSummary {
            has_changes,
            status_short,
            diff_stat,
        }
    }

    /// 结束并按需清理隔离工作树：返回 `(summary, cleaned_up)`。
    /// 若 `keep_if_dirty == true` 且存在未合入修改，则保留工作树与分支防数据丢失。
    pub fn finalize_lease(
        lease: &WorktreeLease,
        keep_if_dirty: bool,
    ) -> (WorktreeSummary, bool) {
        let summary = Self::summarize_changes(lease);
        if keep_if_dirty && summary.has_changes {
            return (summary, false);
        }
        let wt_str = lease.worktree_dir.to_string_lossy().to_string();
        let mut removed = false;
        for _ in 0..3 {
            if run_git(&lease.repo_root, &["worktree", "remove", "--force", &wt_str]).is_ok() {
                removed = true;
                break;
            }
            std::thread::sleep(std::time::Duration::from_millis(80));
        }
        if !removed && lease.worktree_dir.exists() {
            let _ = fs::remove_dir_all(&lease.worktree_dir);
            let _ = run_git(&lease.repo_root, &["worktree", "prune"]);
            removed = !lease.worktree_dir.exists();
        }
        let _ = run_git(&lease.repo_root, &["branch", "-D", &lease.branch_name]);
        (summary, removed)
    }

    /// 格式化附加到子代理回执末尾的 worktree 变更报告。
    pub fn format_receipt_footer(
        lease: &WorktreeLease,
        summary: &WorktreeSummary,
        cleaned_up: bool,
    ) -> String {
        if !summary.has_changes {
            let clean_note = if cleaned_up {
                "无文件改动，已自动回收临时 worktree 与分支"
            } else {
                "无文件改动"
            };
            return format!("\n\n[Worktree 隔离] {clean_note}（{}）。", lease.branch_name);
        }
        let mut out = format!(
            "\n\n[Worktree 隔离] 已保留独立分支 `{}`（目录：`{}`）：",
            lease.branch_name,
            lease.worktree_dir.display()
        );
        if !summary.status_short.is_empty() {
            out.push_str("\n状态：\n");
            out.push_str(&summary.status_short);
        }
        if !summary.diff_stat.is_empty() {
            out.push_str("\n变更统计：\n");
            out.push_str(&summary.diff_stat);
        }
        out
    }
}

fn git_cmd() -> Command {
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

fn run_git(cwd: &Path, args: &[&str]) -> Result<String, String> {
    let sub = args.first().copied().unwrap_or("");
    let mut child = git_cmd()
        .current_dir(cwd)
        .args(args)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("无法执行 git {sub}：{e}"))?;
    let stdout_pipe = child.stdout.take();
    let stderr_pipe = child.stderr.take();
    let out_handle = std::thread::spawn(move || {
        stdout_pipe
            .map(|r| read_pipe_bounded_and_drain(r, MAX_GIT_PIPE_BYTES))
            .unwrap_or_default()
    });
    let err_handle = std::thread::spawn(move || {
        stderr_pipe
            .map(|r| read_pipe_bounded_and_drain(r, MAX_GIT_PIPE_BYTES))
            .unwrap_or_default()
    });
    let deadline = Instant::now() + GIT_CMD_TIMEOUT;
    let status = loop {
        match child.try_wait() {
            Ok(Some(st)) => break st,
            Ok(None) => {
                if Instant::now() >= deadline {
                    let _ = child.kill();
                    let _ = child.wait();
                    let _ = out_handle.join();
                    let _ = err_handle.join();
                    return Err(format!("git {sub} 执行超时（>{}s）已中止", GIT_CMD_TIMEOUT.as_secs()));
                }
                std::thread::sleep(Duration::from_millis(20));
            }
            Err(e) => {
                let _ = child.kill();
                let _ = child.wait();
                let _ = out_handle.join();
                let _ = err_handle.join();
                return Err(format!("等待 git {sub} 失败：{e}"));
            }
        }
    };
    let stdout = out_handle.join().unwrap_or_default();
    let stderr = err_handle.join().unwrap_or_default();
    if !status.success() {
        return Err(format!(
            "git {sub} 失败：{}",
            String::from_utf8_lossy(&stderr).trim()
        ));
    }
    Ok(String::from_utf8_lossy(&stdout).to_string())
}

const MAX_GIT_PIPE_BYTES: usize = 2 * 1024 * 1024;

pub(crate) fn read_pipe_bounded_and_drain<R: Read>(mut reader: R, cap: usize) -> Vec<u8> {
    let mut out = Vec::new();
    let mut buf = [0u8; 8192];
    loop {
        match reader.read(&mut buf) {
            Ok(0) | Err(_) => break,
            Ok(n) => {
                if out.len() < cap {
                    let take = (cap - out.len()).min(n);
                    out.extend_from_slice(&buf[..take]);
                }
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn subagent_worktree_isolates_edits_and_auto_cleans_when_clean() {
        if !crate::ShadowGitCheckpointManager::is_git_available() {
            return;
        }
        let root = std::env::temp_dir().join(format!("mio_wt_test_{}", uuid::Uuid::new_v4()));
        let data_dir = root.join("data");
        let repo = root.join("repo");
        fs::create_dir_all(&repo).unwrap();

        let git_ok = |args: &[&str]| {
            let o = git_cmd()
                .current_dir(&repo)
                .args(args)
                .env("GIT_AUTHOR_NAME", "Tester")
                .env("GIT_AUTHOR_EMAIL", "t@example.com")
                .env("GIT_COMMITTER_NAME", "Tester")
                .env("GIT_COMMITTER_EMAIL", "t@example.com")
                .output()
                .unwrap();
            assert!(o.status.success(), "{:?} failed", args);
        };
        git_ok(&["init"]);
        fs::write(repo.join("lib.rs"), "pub fn v() -> i32 { 1 }\n").unwrap();
        git_ok(&["add", "."]);
        git_ok(&["commit", "-m", "init"]);

        let mgr = SubagentWorktreeManager::open(&data_dir);

        // 1. 干净子代理：无改动，结束时自动回收 worktree 与分支
        let lease1 = mgr.create_for_subagent(&repo, "agent-clean-1").unwrap();
        assert!(lease1.worktree_dir.join("lib.rs").is_file());
        let (sum1, cleaned1) = SubagentWorktreeManager::finalize_lease(&lease1, true);
        assert!(!sum1.has_changes);
        assert!(cleaned1);
        assert!(!lease1.worktree_dir.exists());

        // 2. 改代码的子代理：只改隔离目录，主仓库原封不动，结束时保留分支与改动汇报
        let lease2 = mgr.create_for_subagent(&repo, "agent-dirty-2").unwrap();
        fs::write(lease2.worktree_dir.join("lib.rs"), "pub fn v() -> i32 { 42 }\n").unwrap();
        fs::write(lease2.worktree_dir.join("new_feature.rs"), "// subagent\n").unwrap();
        assert_eq!(
            fs::read_to_string(repo.join("lib.rs")).unwrap(),
            "pub fn v() -> i32 { 1 }\n",
            "parent repo must remain completely untouched"
        );
        let (sum2, cleaned2) = SubagentWorktreeManager::finalize_lease(&lease2, true);
        assert!(sum2.has_changes);
        assert!(!cleaned2, "dirty worktree must be kept for review");
        assert!(sum2.status_short.contains("new_feature.rs"));

        // 3. 同前 12 位前缀的并发/后续子代理绝不能覆盖或删除已有脏 worktree 与分支
        let lease3 = mgr.create_for_subagent(&repo, "agent-dirty-2-sibling").unwrap();
        assert_ne!(lease3.worktree_dir, lease2.worktree_dir);
        assert_ne!(lease3.branch_name, lease2.branch_name);
        assert!(
            lease2.worktree_dir.join("new_feature.rs").is_file(),
            "existing dirty worktree must remain intact when sibling shares 12-char prefix"
        );
        let (_, cleaned3) = SubagentWorktreeManager::finalize_lease(&lease3, true);
        assert!(cleaned3);

        // 强制清理测试收尾
        let (_, forced_cleaned) = SubagentWorktreeManager::finalize_lease(&lease2, false);
        assert!(forced_cleaned);
        let _ = fs::remove_dir_all(&root);
    }
}
