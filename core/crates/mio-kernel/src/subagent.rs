use mio_model::{SubagentSnapshot, SubagentStatus};
use std::collections::{HashMap, HashSet, VecDeque};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio_util::sync::CancellationToken;

pub const MAX_SUBAGENT_DEPTH: i32 = 3;
pub const MAX_CONCURRENT_SUBAGENTS_PER_PARENT: usize = 12;
pub const MAX_CONCURRENT_SUBAGENTS_PER_TREE: usize = 24;

struct ActiveSubagent {
    root_session_id: String,
    child_session_id: String,
    cancel: CancellationToken,
}

type ActiveSubagentMap = HashMap<String, Vec<(String, ActiveSubagent)>>;
type SubagentChangeCb = Arc<dyn Fn() + Send + Sync>;

/// RAII 子代理并发槽位守卫：凡提前返回、`?` 出错或 Panic 未移交给后台监视器（未调用 `disarm()`），
/// `Drop` 时自动将子代理置为 `Failed` 并归还并发槽位，从编译期彻底杜绝槽位泄漏。
pub struct SubagentSlotGuard {
    manager: SubagentManager,
    agent_id: Option<String>,
    failure_reason: String,
}

impl SubagentSlotGuard {
    pub fn set_failure_reason(&mut self, reason: impl Into<String>) {
        self.failure_reason = reason.into();
    }

    pub fn disarm(&mut self) {
        self.agent_id = None;
    }
}

impl Drop for SubagentSlotGuard {
    fn drop(&mut self) {
        if let Some(id) = self.agent_id.take() {
            self.manager.mark_terminal(
                &id,
                SubagentStatus::Failed,
                Some(self.failure_reason.clone()),
            );
        }
    }
}

/// 子代理内存中保留的终态快照上限（活跃 `Running` 永不淘汰；更早终态保留在磁盘，按需经 `get()` 回查）。
pub const MAX_TERMINAL_SNAPSHOTS_IN_MEMORY: usize = 200;

#[derive(Default)]
struct SubagentState {
    snapshots: HashMap<String, SubagentSnapshot>,
    active_by_parent: ActiveSubagentMap,
}

/// 子代理生命周期监督器：
/// 1. 维护父子会话取消树（父停止/取消时一键 BFS 级联中断整棵子代理子树）；
/// 2. 统一单锁维护 `snapshots` 与 `active_by_parent`，彻底消除双锁间隙竞态与空父键内存泄漏；
/// 3. 持久化每条 `SubagentSnapshot`（冷启动自动对账未终态任务为 `LOST`，终态内存受上限约束）。
#[derive(Clone)]
pub struct SubagentManager {
    dir: PathBuf,
    state: Arc<Mutex<SubagentState>>,
    max_terminal_snapshots: usize,
    on_change: Arc<Mutex<Option<SubagentChangeCb>>>,
}

impl SubagentManager {
    pub fn open(root: impl AsRef<Path>) -> Self {
        Self::open_with_cap(root, MAX_TERMINAL_SNAPSHOTS_IN_MEMORY)
    }

    pub fn open_with_cap(root: impl AsRef<Path>, max_terminal_snapshots: usize) -> Self {
        let dir = root.as_ref().join("subagents");
        let _ = fs::create_dir_all(&dir);
        let mut loaded = load_all_snapshots(&dir);
        prune_terminal_snapshots(&mut loaded, max_terminal_snapshots);
        Self {
            dir,
            state: Arc::new(Mutex::new(SubagentState {
                snapshots: loaded,
                active_by_parent: HashMap::new(),
            })),
            max_terminal_snapshots,
            on_change: Arc::new(Mutex::new(None)),
        }
    }

    pub fn set_on_change(&self, cb: SubagentChangeCb) {
        if let Ok(mut guard) = self.on_change.lock() {
            *guard = Some(cb);
        }
    }

    fn notify_change(&self) {
        let cb = self.on_change.lock().ok().and_then(|g| g.clone());
        if let Some(cb) = cb {
            cb();
        }
    }

    /// 返回当前全树所有处于活跃运行态的子代理总数。
    pub fn total_active_count(&self) -> usize {
        self.state
            .lock()
            .ok()
            .map(|st| st.active_by_parent.values().map(Vec::len).sum())
            .unwrap_or(0)
    }

    /// 冷启动对账：把进程异常退出遗留的 `RUNNING` 子代理标记为 `LOST` 并返回列表。
    pub fn reconcile_lost_on_startup(&self) -> Vec<SubagentSnapshot> {
        let now = now_epoch_ms();
        let mut lost = Vec::new();
        let mut state = self.state.lock().expect("subagent state lock poisoned");
        for snap in state.snapshots.values_mut() {
            if snap.status == SubagentStatus::Running {
                snap.status = SubagentStatus::Lost;
                snap.finished_at = Some(now);
                self.persist_snapshot(snap);
                lost.push(snap.clone());
            }
        }
        lost
    }

    pub fn active_count_for_parent(&self, parent_session_id: &str) -> usize {
        self.state
            .lock()
            .ok()
            .and_then(|st| st.active_by_parent.get(parent_session_id).map(Vec::len))
            .unwrap_or(0)
    }

    pub fn active_count_for_tree(&self, root_session_id: &str) -> usize {
        self.state
            .lock()
            .ok()
            .map(|st| {
                st.active_by_parent
                    .values()
                    .flat_map(|v| v.iter())
                    .filter(|(_, a)| a.root_session_id == root_session_id)
                    .count()
            })
            .unwrap_or(0)
    }

    pub fn check_dispatch_capacity(&self, parent_session_id: &str) -> Result<(), String> {
        let active = self.active_count_for_parent(parent_session_id);
        if active >= MAX_CONCURRENT_SUBAGENTS_PER_PARENT {
            return Err(format!(
                "当前父会话活跃子代理已达并发上限（{active}/{MAX_CONCURRENT_SUBAGENTS_PER_PARENT}），请等待已有子代理完成或取消后再派发。"
            ));
        }
        Ok(())
    }

    /// 单锁原子占位：同时校验单父上限（12）与整棵会话树上限（24）并原子写入活跃表与快照表，
    /// 彻底消除双锁间隙竞态与并发派发 TOCTOU。
    #[allow(clippy::too_many_arguments)]
    pub fn try_register_running_guarded(
        &self,
        agent_id: String,
        parent_session_id: String,
        root_session_id: String,
        child_session_id: String,
        title: String,
        require_result: bool,
        cancel: CancellationToken,
    ) -> Result<(SubagentSnapshot, SubagentSlotGuard), String> {
        let snap = SubagentSnapshot {
            agent_id: agent_id.clone(),
            parent_session_id: parent_session_id.clone(),
            child_session_id: child_session_id.clone(),
            title,
            status: SubagentStatus::Running,
            require_result,
            started_at: now_epoch_ms(),
            finished_at: None,
            result_summary: None,
        };
        {
            let mut state = self.state.lock().expect("subagent state lock poisoned");
            let parent_active = state
                .active_by_parent
                .get(&parent_session_id)
                .map_or(0, Vec::len);
            if parent_active >= MAX_CONCURRENT_SUBAGENTS_PER_PARENT {
                return Err(format!(
                    "当前父会话活跃子代理已达并发上限（{parent_active}/{MAX_CONCURRENT_SUBAGENTS_PER_PARENT}），请等待已有子代理完成或取消后再派发。"
                ));
            }
            let tree_active: usize = state
                .active_by_parent
                .values()
                .flat_map(|v| v.iter())
                .filter(|(_, a)| a.root_session_id == root_session_id)
                .count();
            if tree_active >= MAX_CONCURRENT_SUBAGENTS_PER_TREE {
                return Err(format!(
                    "当前会话树活跃子代理已达总并发上限（{tree_active}/{MAX_CONCURRENT_SUBAGENTS_PER_TREE}），请等待已有子代理完成或取消后再派发。"
                ));
            }
            state
                .active_by_parent
                .entry(parent_session_id)
                .or_default()
                .push((
                    agent_id.clone(),
                    ActiveSubagent {
                        root_session_id,
                        child_session_id,
                        cancel,
                    },
                ));
            state.snapshots.insert(agent_id.clone(), snap.clone());
            self.persist_snapshot(&snap);
        }
        self.notify_change();
        let guard = SubagentSlotGuard {
            manager: self.clone(),
            agent_id: Some(agent_id),
            failure_reason: "子代理派发中途异常退出，槽位已由 RAII 守卫自动回滚".to_string(),
        };
        Ok((snap, guard))
    }

    pub fn register_running_guarded(
        &self,
        agent_id: String,
        parent_session_id: String,
        child_session_id: String,
        title: String,
        require_result: bool,
        cancel: CancellationToken,
    ) -> (SubagentSnapshot, SubagentSlotGuard) {
        let snap = self.register_running(
            agent_id.clone(),
            parent_session_id,
            child_session_id,
            title,
            require_result,
            cancel,
        );
        let guard = SubagentSlotGuard {
            manager: self.clone(),
            agent_id: Some(agent_id),
            failure_reason: "子代理派发中途异常退出，槽位已由 RAII 守卫自动回滚".to_string(),
        };
        (snap, guard)
    }

    pub fn register_running(
        &self,
        agent_id: String,
        parent_session_id: String,
        child_session_id: String,
        title: String,
        require_result: bool,
        cancel: CancellationToken,
    ) -> SubagentSnapshot {
        let snap = SubagentSnapshot {
            agent_id: agent_id.clone(),
            parent_session_id: parent_session_id.clone(),
            child_session_id: child_session_id.clone(),
            title,
            status: SubagentStatus::Running,
            require_result,
            started_at: now_epoch_ms(),
            finished_at: None,
            result_summary: None,
        };
        {
            let mut state = self.state.lock().expect("subagent state lock poisoned");
            state.snapshots.insert(agent_id.clone(), snap.clone());
            self.persist_snapshot(&snap);
            state
                .active_by_parent
                .entry(parent_session_id.clone())
                .or_default()
                .push((
                    agent_id,
                    ActiveSubagent {
                        root_session_id: parent_session_id,
                        child_session_id,
                        cancel,
                    },
                ));
        }
        self.notify_change();
        snap
    }

    pub fn mark_terminal(
        &self,
        agent_id: &str,
        status: SubagentStatus,
        result_summary: Option<String>,
    ) {
        {
            let mut state = self.state.lock().expect("subagent state lock poisoned");
            let Some(snap) = state.snapshots.get_mut(agent_id) else {
                return;
            };
            snap.status = status;
            snap.finished_at = Some(now_epoch_ms());
            snap.result_summary = result_summary;
            self.persist_snapshot(snap);
            let parent_id = snap.parent_session_id.clone();
            prune_terminal_snapshots(&mut state.snapshots, self.max_terminal_snapshots);
            if let Some(children) = state.active_by_parent.get_mut(&parent_id) {
                children.retain(|(id, _)| id != agent_id);
                if children.is_empty() {
                    state.active_by_parent.remove(&parent_id);
                }
            }
        }
        self.notify_change();
    }

    /// 取消指定父会话的直接子代理（1 层），返回被通知取消的子会话 ID 列表。
    pub fn cancel_children(&self, parent_session_id: &str) -> Vec<String> {
        let mut state = self.state.lock().expect("subagent state lock poisoned");
        let entries = state
            .active_by_parent
            .remove(parent_session_id)
            .unwrap_or_default();
        let now = now_epoch_ms();
        let mut child_sessions = Vec::with_capacity(entries.len());
        for (agent_id, item) in entries {
            item.cancel.cancel();
            child_sessions.push(item.child_session_id);
            if let Some(snap) = state.snapshots.get_mut(&agent_id) {
                snap.status = SubagentStatus::Aborted;
                snap.finished_at = Some(now);
                snap.result_summary = Some("父会话已停止，级联取消子代理。".into());
                self.persist_snapshot(snap);
            }
        }
        prune_terminal_snapshots(&mut state.snapshots, self.max_terminal_snapshots);
        drop(state);
        if !child_sessions.is_empty() {
            self.notify_change();
        }
        child_sessions
    }

    /// BFS 递归级联取消以 `root_session_id` 为根的整棵子代理子树（覆盖深度 2+ 孙代与更深后代），
    /// 返回所有被取消的后代子会话 ID 列表。
    pub fn cancel_subtree(&self, root_session_id: &str) -> Vec<String> {
        let mut queue = VecDeque::new();
        let mut visited = HashSet::new();
        queue.push_back(root_session_id.to_string());
        visited.insert(root_session_id.to_string());

        let mut state = self.state.lock().expect("subagent state lock poisoned");
        let mut cancelled = Vec::new();
        while let Some(parent_sid) = queue.pop_front() {
            let entries = state
                .active_by_parent
                .remove(&parent_sid)
                .unwrap_or_default();
            for (agent_id, item) in entries {
                if visited.insert(item.child_session_id.clone()) {
                    queue.push_back(item.child_session_id.clone());
                }
                cancelled.push((agent_id, item));
            }
        }
        let now = now_epoch_ms();
        let mut child_sessions = Vec::with_capacity(cancelled.len());
        for (agent_id, item) in cancelled {
            item.cancel.cancel();
            child_sessions.push(item.child_session_id);
            if let Some(snap) = state.snapshots.get_mut(&agent_id) {
                snap.status = SubagentStatus::Aborted;
                snap.finished_at = Some(now);
                snap.result_summary = Some("父会话已停止，级联取消子代理。".into());
                self.persist_snapshot(snap);
            }
        }
        prune_terminal_snapshots(&mut state.snapshots, self.max_terminal_snapshots);
        drop(state);
        if !child_sessions.is_empty() {
            self.notify_change();
        }
        child_sessions
    }

    /// 按 `agent_id` 或 `child_session_id` 取消单个子代理，返回对应子会话 ID。
    pub fn cancel_one(&self, target: &str) -> Option<String> {
        let mut state = self.state.lock().expect("subagent state lock poisoned");
        let mut found: Option<(String, String)> = None;
        let mut empty_parent: Option<String> = None;
        for (parent_key, children) in state.active_by_parent.iter_mut() {
            if let Some(pos) = children
                .iter()
                .position(|(id, item)| id == target || item.child_session_id == target)
            {
                let (matched_id, item) = children.remove(pos);
                item.cancel.cancel();
                found = Some((matched_id, item.child_session_id));
                if children.is_empty() {
                    empty_parent = Some(parent_key.clone());
                }
                break;
            }
        }
        if let Some(k) = empty_parent {
            state.active_by_parent.remove(&k);
        }
        if let Some((matched_id, child_sid)) = found {
            if let Some(snap) = state.snapshots.get_mut(&matched_id) {
                snap.status = SubagentStatus::Aborted;
                snap.finished_at = Some(now_epoch_ms());
                snap.result_summary = Some("用户手动取消。".into());
                self.persist_snapshot(snap);
            }
            prune_terminal_snapshots(&mut state.snapshots, self.max_terminal_snapshots);
            drop(state);
            self.notify_change();
            return Some(child_sid);
        }
        None
    }

    pub fn list(&self) -> Vec<SubagentSnapshot> {
        let mut list: Vec<SubagentSnapshot> = self
            .state
            .lock()
            .expect("subagent state lock poisoned")
            .snapshots
            .values()
            .cloned()
            .collect();
        list.sort_by_key(|a| std::cmp::Reverse(a.started_at));
        list
    }

    pub fn get(&self, agent_id: &str) -> Option<SubagentSnapshot> {
        if let Some(hit) = self
            .state
            .lock()
            .expect("subagent state lock poisoned")
            .snapshots
            .get(agent_id)
            .cloned()
        {
            return Some(hit);
        }
        if is_safe_agent_id(agent_id) {
            let path = self.dir.join(format!("{agent_id}.json"));
            if let Some(snap) = read_snapshot_bounded(&path) {
                return Some(snap);
            }
        }
        None
    }

    /// 删除与指定会话集合关联的子代理内存快照、活跃表项与磁盘 `<agent_id>.json` 文件。
    pub fn delete_for_sessions(&self, session_ids: &std::collections::HashSet<String>) -> usize {
        if session_ids.is_empty() {
            return 0;
        }
        let mut removed_ids = std::collections::HashSet::new();
        let active_changed = {
            let mut state = self.state.lock().expect("subagent state lock poisoned");
            let before_active: usize = state.active_by_parent.values().map(Vec::len).sum();
            state.snapshots.retain(|id, snap| {
                let drop_it = session_ids.contains(&snap.parent_session_id)
                    || session_ids.contains(&snap.child_session_id);
                if drop_it {
                    removed_ids.insert(id.clone());
                }
                !drop_it
            });
            state.active_by_parent.retain(|parent_sid, children| {
                if session_ids.contains(parent_sid) {
                    for (_, item) in children.iter() {
                        item.cancel.cancel();
                    }
                    return false;
                }
                children.retain(|(id, item)| {
                    let drop_it =
                        removed_ids.contains(id) || session_ids.contains(&item.child_session_id);
                    if drop_it {
                        item.cancel.cancel();
                    }
                    !drop_it
                });
                !children.is_empty()
            });
            let after_active: usize = state.active_by_parent.values().map(Vec::len).sum();
            before_active != after_active
        };
        if active_changed {
            self.notify_change();
        }
        if let Ok(rd) = fs::read_dir(&self.dir) {
            for entry in rd.flatten() {
                let path = entry.path();
                if !mio_model::path_has_ext_ignore_ascii_case(&path, "json") {
                    continue;
                }
                let stem = path
                    .file_stem()
                    .and_then(|s| s.to_str())
                    .unwrap_or_default()
                    .to_string();
                let matches_disk = removed_ids.contains(&stem)
                    || read_snapshot_bounded(&path).is_some_and(|snap| {
                        session_ids.contains(&snap.parent_session_id)
                            || session_ids.contains(&snap.child_session_id)
                    });
                if matches_disk {
                    let _ = fs::remove_file(&path);
                    removed_ids.insert(stem);
                }
            }
        }
        removed_ids.len()
    }

    pub fn in_memory_snapshot_count(&self) -> usize {
        self.state
            .lock()
            .expect("subagent state lock poisoned")
            .snapshots
            .len()
    }

    fn persist_snapshot(&self, snap: &SubagentSnapshot) {
        let path = self.dir.join(format!("{}.json", snap.agent_id));
        if let Err(err) = crate::creation_workers::atomic_write_json(&path, snap) {
            tracing::warn!(agent_id = %snap.agent_id, error = %err, "子代理快照原子落盘失败");
        }
    }
}

fn prune_terminal_snapshots(
    map: &mut HashMap<String, SubagentSnapshot>,
    max_terminal: usize,
) {
    let mut terminal: Vec<(String, i64)> = map
        .iter()
        .filter(|(_, s)| s.status != SubagentStatus::Running)
        .map(|(k, s)| (k.clone(), s.finished_at.unwrap_or(s.started_at)))
        .collect();
    if terminal.len() <= max_terminal {
        return;
    }
    terminal.sort_by_key(|(_, ts)| *ts);
    let excess = terminal.len() - max_terminal;
    for (id, _) in terminal.into_iter().take(excess) {
        map.remove(&id);
    }
}

fn is_safe_agent_id(id: &str) -> bool {
    let t = id.trim();
    !t.is_empty()
        && t == id
        && !t.contains('/')
        && !t.contains('\\')
        && !t.contains("..")
        && !t.contains('\0')
}

const MAX_SUBAGENT_SNAPSHOT_BYTES: u64 = 4 * 1024 * 1024;

fn read_snapshot_bounded(path: &Path) -> Option<SubagentSnapshot> {
    use std::io::Read;
    let file = fs::File::open(path).ok()?;
    let mut raw = Vec::new();
    file.take(MAX_SUBAGENT_SNAPSHOT_BYTES + 1)
        .read_to_end(&mut raw)
        .ok()?;
    if raw.len() as u64 > MAX_SUBAGENT_SNAPSHOT_BYTES {
        return None;
    }
    serde_json::from_slice::<SubagentSnapshot>(&raw).ok()
}

fn load_all_snapshots(dir: &Path) -> HashMap<String, SubagentSnapshot> {
    let mut map = HashMap::new();
    let Ok(rd) = fs::read_dir(dir) else {
        return map;
    };
    for entry in rd.flatten() {
        let path = entry.path();
        if !mio_model::path_has_ext_ignore_ascii_case(&path, "json") {
            continue;
        }
        if let Some(snap) = read_snapshot_bounded(&path) {
            map.insert(snap.agent_id.clone(), snap);
        }
    }
    map
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn enforces_max_12_concurrent_subagents_per_parent() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-cap-{}", uuid::Uuid::new_v4()));
        let mgr = SubagentManager::open(&dir);
        for i in 0..MAX_CONCURRENT_SUBAGENTS_PER_PARENT {
            assert!(mgr.check_dispatch_capacity("p1").is_ok());
            mgr.register_running(
                format!("a-{i}"),
                "p1".into(),
                format!("c-{i}"),
                format!("task {i}"),
                false,
                CancellationToken::new(),
            );
        }
        assert!(mgr.check_dispatch_capacity("p1").is_err(), "13th must be rejected");
        assert!(mgr.check_dispatch_capacity("p2").is_ok(), "other parent unaffected");
        mgr.mark_terminal("a-0", SubagentStatus::Completed, None);
        assert!(mgr.check_dispatch_capacity("p1").is_ok(), "slot released after terminal");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn slot_guard_auto_releases_on_early_drop_and_stays_alive_after_disarm() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-raii-{}", uuid::Uuid::new_v4()));
        let mgr = SubagentManager::open(&dir);

        // 1. 未 disarm 提前离开作用域（模拟任意 `?` 提前返回）必须自动归还槽位并置 Failed
        {
            let (_snap, mut guard) = mgr.register_running_guarded(
                "ag-early".into(),
                "p1".into(),
                "c-early".into(),
                "early fail".into(),
                false,
                CancellationToken::new(),
            );
            guard.set_failure_reason("模拟 Actor 发送失败");
            assert_eq!(mgr.active_count_for_parent("p1"), 1);
        }
        assert_eq!(mgr.active_count_for_parent("p1"), 0);
        let failed = mgr.get("ag-early").expect("snapshot");
        assert_eq!(failed.status, SubagentStatus::Failed);
        assert_eq!(failed.result_summary.as_deref(), Some("模拟 Actor 发送失败"));

        // 2. disarm 后离开作用域（模拟成功移交给后台 monitor）必须保持 Running
        {
            let (_snap, mut guard) = mgr.register_running_guarded(
                "ag-ok".into(),
                "p1".into(),
                "c-ok".into(),
                "running ok".into(),
                false,
                CancellationToken::new(),
            );
            guard.disarm();
        }
        assert_eq!(mgr.active_count_for_parent("p1"), 1);
        assert_eq!(mgr.get("ag-ok").unwrap().status, SubagentStatus::Running);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn terminal_snapshots_cap_evicts_oldest_from_ram_but_keeps_running_and_disk_fallback() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-cap-{}", uuid::Uuid::new_v4()));
        let mgr = SubagentManager::open_with_cap(&dir, 2);

        mgr.register_running("ag-live".into(), "p1".into(), "c-live".into(), "live".into(), false, CancellationToken::new());
        for i in 0..4 {
            let id = format!("ag-done-{i}");
            mgr.register_running(id.clone(), "p1".into(), format!("c-{i}"), id.clone(), false, CancellationToken::new());
            std::thread::sleep(std::time::Duration::from_millis(2));
            mgr.mark_terminal(&id, SubagentStatus::Completed, Some(format!("ok-{i}")));
        }
        assert_eq!(mgr.in_memory_snapshot_count(), 3, "内存仅留 1 个 Running + 2 个最新终态");
        assert_eq!(mgr.get("ag-live").unwrap().status, SubagentStatus::Running);
        // 被从内存淘汰的早期终态仍可通过 get() 从磁盘无损回查
        let evicted = mgr.get("ag-done-0").expect("disk fallback must load evicted snapshot");
        assert_eq!(evicted.result_summary.as_deref(), Some("ok-0"));
        // 反例：非法路径穿越 agent_id 必须拒收
        assert!(mgr.get("../evil").is_none());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn cancel_subtree_recursively_cancels_depth_2_and_3_descendants_without_affecting_siblings() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-tree-{}", uuid::Uuid::new_v4()));
        let mgr = SubagentManager::open(&dir);

        let tok_d1 = CancellationToken::new();
        let tok_d2 = CancellationToken::new();
        let tok_d3 = CancellationToken::new();
        let tok_other = CancellationToken::new();

        mgr.register_running("ag-d1".into(), "root".into(), "child-1".into(), "d1".into(), false, tok_d1.clone());
        mgr.register_running("ag-d2".into(), "child-1".into(), "grandchild-2".into(), "d2".into(), false, tok_d2.clone());
        mgr.register_running("ag-d3".into(), "grandchild-2".into(), "greatgrandchild-3".into(), "d3".into(), false, tok_d3.clone());
        mgr.register_running("ag-other".into(), "other-root".into(), "other-child".into(), "other".into(), false, tok_other.clone());

        let cancelled = mgr.cancel_subtree("root");
        assert_eq!(cancelled.len(), 3);
        assert!(cancelled.contains(&"child-1".to_string()));
        assert!(cancelled.contains(&"grandchild-2".to_string()));
        assert!(cancelled.contains(&"greatgrandchild-3".to_string()));
        assert!(tok_d1.is_cancelled());
        assert!(tok_d2.is_cancelled());
        assert!(tok_d3.is_cancelled());
        assert_eq!(mgr.get("ag-d1").unwrap().status, SubagentStatus::Aborted);
        assert_eq!(mgr.get("ag-d2").unwrap().status, SubagentStatus::Aborted);
        assert_eq!(mgr.get("ag-d3").unwrap().status, SubagentStatus::Aborted);

        // 正例边界：无关会话树不受影响
        assert!(!tok_other.is_cancelled());
        assert_eq!(mgr.get("ag-other").unwrap().status, SubagentStatus::Running);
        assert_eq!(mgr.active_count_for_parent("other-root"), 1);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn mark_terminal_and_cancel_one_prune_empty_parent_keys_under_unified_lock() {
        let dir = std::env::temp_dir().join(format!("mio-subagent-keys-{}", uuid::Uuid::new_v4()));
        let mgr = SubagentManager::open(&dir);

        for i in 0..15 {
            let (_snap, mut guard) = mgr
                .try_register_running_guarded(
                    format!("ag-m-{i}"),
                    format!("parent-{i}"),
                    format!("parent-{i}"),
                    format!("child-{i}"),
                    format!("t-{i}"),
                    false,
                    CancellationToken::new(),
                )
                .unwrap();
            guard.disarm();
        }
        assert_eq!(mgr.state.lock().unwrap().active_by_parent.len(), 15);

        for i in 0..10 {
            mgr.mark_terminal(&format!("ag-m-{i}"), SubagentStatus::Completed, None);
        }
        for i in 10..15 {
            assert!(mgr.cancel_one(&format!("ag-m-{i}")).is_some());
        }
        assert_eq!(
            mgr.state.lock().unwrap().active_by_parent.len(),
            0,
            "empty parent keys must be pruned from active_by_parent on terminal/cancel"
        );

        // 并发注册与级联取消交叉执行：统一单锁保证绝无“已取消却残留 Running 快照”间隙
        let mgr_a = mgr.clone();
        let mgr_b = mgr.clone();
        let t1 = std::thread::spawn(move || {
            for i in 0..50 {
                if let Ok((_, mut g)) = mgr_a.try_register_running_guarded(
                    format!("race-ag-{i}"),
                    "race-root".into(),
                    "race-root".into(),
                    format!("race-child-{i}"),
                    "race".into(),
                    false,
                    CancellationToken::new(),
                ) {
                    g.disarm();
                }
            }
        });
        let t2 = std::thread::spawn(move || {
            for _ in 0..50 {
                let _ = mgr_b.cancel_subtree("race-root");
            }
        });
        t1.join().unwrap();
        t2.join().unwrap();
        let _ = mgr.cancel_subtree("race-root");
        assert_eq!(mgr.active_count_for_parent("race-root"), 0);
        for snap in mgr.list() {
            if snap.parent_session_id == "race-root" {
                assert_ne!(
                    snap.status,
                    SubagentStatus::Running,
                    "snapshot {} must not remain Running after active_by_parent is empty",
                    snap.agent_id
                );
            }
        }
        let _ = fs::remove_dir_all(&dir);
    }
}
