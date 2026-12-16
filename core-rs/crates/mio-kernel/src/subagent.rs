use mio_model::{SubagentSnapshot, SubagentStatus};
use std::collections::HashMap;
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

/// 子代理生命周期监督器：
/// 1. 维护父子会话取消树（父停止/取消时一键级联中断所有存活子代理）；
/// 2. 持久化每条 `SubagentSnapshot`（冷启动自动对账未终态任务为 `LOST`，终态内存受上限约束）。
#[derive(Clone)]
pub struct SubagentManager {
    dir: PathBuf,
    snapshots: Arc<Mutex<HashMap<String, SubagentSnapshot>>>,
    active_by_parent: Arc<Mutex<ActiveSubagentMap>>,
    max_terminal_snapshots: usize,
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
            snapshots: Arc::new(Mutex::new(loaded)),
            active_by_parent: Arc::new(Mutex::new(HashMap::new())),
            max_terminal_snapshots,
        }
    }

    /// 冷启动对账：把进程异常退出遗留的 `RUNNING` 子代理标记为 `LOST` 并返回列表。
    pub fn reconcile_lost_on_startup(&self) -> Vec<SubagentSnapshot> {
        let now = now_epoch_ms();
        let mut lost = Vec::new();
        let mut guard = self.snapshots.lock().expect("subagent lock poisoned");
        for snap in guard.values_mut() {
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
        self.active_by_parent
            .lock()
            .ok()
            .and_then(|m| m.get(parent_session_id).map(Vec::len))
            .unwrap_or(0)
    }

    pub fn active_count_for_tree(&self, root_session_id: &str) -> usize {
        self.active_by_parent
            .lock()
            .ok()
            .map(|m| {
                m.values()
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

    /// 单锁原子占位：同时校验单父上限（12）与整棵会话树上限（24）并立即插入活跃表，彻底消除并发派发 TOCTOU 竞态。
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
        {
            let mut active = self
                .active_by_parent
                .lock()
                .expect("subagent active lock poisoned");
            let parent_active = active.get(&parent_session_id).map_or(0, Vec::len);
            if parent_active >= MAX_CONCURRENT_SUBAGENTS_PER_PARENT {
                return Err(format!(
                    "当前父会话活跃子代理已达并发上限（{parent_active}/{MAX_CONCURRENT_SUBAGENTS_PER_PARENT}），请等待已有子代理完成或取消后再派发。"
                ));
            }
            let tree_active: usize = active
                .values()
                .flat_map(|v| v.iter())
                .filter(|(_, a)| a.root_session_id == root_session_id)
                .count();
            if tree_active >= MAX_CONCURRENT_SUBAGENTS_PER_TREE {
                return Err(format!(
                    "当前会话树活跃子代理已达总并发上限（{tree_active}/{MAX_CONCURRENT_SUBAGENTS_PER_TREE}），请等待已有子代理完成或取消后再派发。"
                ));
            }
            active.entry(parent_session_id.clone()).or_default().push((
                agent_id.clone(),
                ActiveSubagent {
                    root_session_id,
                    child_session_id: child_session_id.clone(),
                    cancel,
                },
            ));
        }
        let snap = SubagentSnapshot {
            agent_id: agent_id.clone(),
            parent_session_id,
            child_session_id,
            title,
            status: SubagentStatus::Running,
            require_result,
            started_at: now_epoch_ms(),
            finished_at: None,
            result_summary: None,
        };
        {
            let mut guard = self.snapshots.lock().expect("subagent lock poisoned");
            guard.insert(agent_id.clone(), snap.clone());
            self.persist_snapshot(&snap);
        }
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
            let mut guard = self.snapshots.lock().expect("subagent lock poisoned");
            guard.insert(agent_id.clone(), snap.clone());
            self.persist_snapshot(&snap);
        }
        {
            let mut active = self
                .active_by_parent
                .lock()
                .expect("subagent active lock poisoned");
            active.entry(parent_session_id.clone()).or_default().push((
                agent_id,
                ActiveSubagent {
                    root_session_id: parent_session_id,
                    child_session_id,
                    cancel,
                },
            ));
        }
        snap
    }

    pub fn mark_terminal(
        &self,
        agent_id: &str,
        status: SubagentStatus,
        result_summary: Option<String>,
    ) {
        let parent_id = {
            let mut guard = self.snapshots.lock().expect("subagent lock poisoned");
            let Some(snap) = guard.get_mut(agent_id) else {
                return;
            };
            snap.status = status;
            snap.finished_at = Some(now_epoch_ms());
            snap.result_summary = result_summary;
            self.persist_snapshot(snap);
            let parent = snap.parent_session_id.clone();
            prune_terminal_snapshots(&mut guard, self.max_terminal_snapshots);
            parent
        };
        if let Ok(mut active) = self.active_by_parent.lock() {
            if let Some(children) = active.get_mut(&parent_id) {
                children.retain(|(id, _)| id != agent_id);
            }
        }
    }

    /// 父会话停止/取消时级联中断全部存活子代理，返回被通知取消的子会话 ID 列表。
    pub fn cancel_children(&self, parent_session_id: &str) -> Vec<String> {
        let entries = {
            let mut active = self
                .active_by_parent
                .lock()
                .expect("subagent active lock poisoned");
            active.remove(parent_session_id).unwrap_or_default()
        };
        let mut child_sessions = Vec::with_capacity(entries.len());
        for (agent_id, item) in entries {
            item.cancel.cancel();
            child_sessions.push(item.child_session_id);
            self.mark_terminal(&agent_id, SubagentStatus::Aborted, Some("父会话已停止，级联取消子代理。".into()));
        }
        child_sessions
    }

    /// 按 `agent_id` 或 `child_session_id` 取消单个子代理，返回对应子会话 ID。
    pub fn cancel_one(&self, target: &str) -> Option<String> {
        let mut found: Option<(String, String)> = None;
        if let Ok(mut active) = self.active_by_parent.lock() {
            for children in active.values_mut() {
                if let Some(pos) = children
                    .iter()
                    .position(|(id, item)| id == target || item.child_session_id == target)
                {
                    let (matched_id, item) = children.remove(pos);
                    item.cancel.cancel();
                    found = Some((matched_id, item.child_session_id));
                    break;
                }
            }
        }
        if let Some((matched_id, child_sid)) = found {
            self.mark_terminal(&matched_id, SubagentStatus::Aborted, Some("用户手动取消。".into()));
            return Some(child_sid);
        }
        None
    }

    pub fn list(&self) -> Vec<SubagentSnapshot> {
        let mut list: Vec<SubagentSnapshot> = self
            .snapshots
            .lock()
            .expect("subagent lock poisoned")
            .values()
            .cloned()
            .collect();
        list.sort_by_key(|a| std::cmp::Reverse(a.started_at));
        list
    }

    pub fn get(&self, agent_id: &str) -> Option<SubagentSnapshot> {
        if let Some(hit) = self
            .snapshots
            .lock()
            .expect("subagent lock poisoned")
            .get(agent_id)
            .cloned()
        {
            return Some(hit);
        }
        if is_safe_agent_id(agent_id) {
            let path = self.dir.join(format!("{agent_id}.json"));
            if let Ok(raw) = fs::read_to_string(path) {
                if let Ok(snap) = serde_json::from_str::<SubagentSnapshot>(&raw) {
                    return Some(snap);
                }
            }
        }
        None
    }

    /// 删除与指定会话集合关联的子代理内存快照与磁盘 `<agent_id>.json` 文件。
    pub fn delete_for_sessions(&self, session_ids: &std::collections::HashSet<String>) -> usize {
        if session_ids.is_empty() {
            return 0;
        }
        let mut removed_ids = std::collections::HashSet::new();
        {
            let mut guard = self.snapshots.lock().expect("subagent lock poisoned");
            guard.retain(|id, snap| {
                let drop_it = session_ids.contains(&snap.parent_session_id)
                    || session_ids.contains(&snap.child_session_id);
                if drop_it {
                    removed_ids.insert(id.clone());
                }
                !drop_it
            });
        }
        if let Ok(rd) = fs::read_dir(&self.dir) {
            for entry in rd.flatten() {
                let path = entry.path();
                if path.extension().and_then(|s| s.to_str()) != Some("json") {
                    continue;
                }
                let stem = path
                    .file_stem()
                    .and_then(|s| s.to_str())
                    .unwrap_or_default()
                    .to_string();
                let matches_disk = removed_ids.contains(&stem)
                    || fs::read_to_string(&path)
                        .ok()
                        .and_then(|raw| serde_json::from_str::<SubagentSnapshot>(&raw).ok())
                        .is_some_and(|snap| {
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
        self.snapshots
            .lock()
            .expect("subagent lock poisoned")
            .len()
    }

    fn persist_snapshot(&self, snap: &SubagentSnapshot) {
        let _ = fs::create_dir_all(&self.dir);
        let path = self.dir.join(format!("{}.json", snap.agent_id));
        if let Ok(text) = serde_json::to_string_pretty(snap) {
            let _ = fs::write(path, text);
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

fn load_all_snapshots(dir: &Path) -> HashMap<String, SubagentSnapshot> {
    let mut map = HashMap::new();
    let Ok(rd) = fs::read_dir(dir) else {
        return map;
    };
    for entry in rd.flatten() {
        let path = entry.path();
        if path.extension().and_then(|s| s.to_str()) != Some("json") {
            continue;
        }
        if let Ok(raw) = fs::read_to_string(&path) {
            if let Ok(snap) = serde_json::from_str::<SubagentSnapshot>(&raw) {
                map.insert(snap.agent_id.clone(), snap);
            }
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
}
