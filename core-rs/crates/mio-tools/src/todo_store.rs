//! 会话待办清单磁盘原子持久化（对齐 JVM `TodoListStore.kt`）：
//! - 落盘路径：`<data_dir>/todos/<safe_session_id>.json`；
//! - 采用临时文件 + 原子 rename 写入，避免中途崩溃损坏 JSON；
//! - 删除会话时同步回收磁盘待办文件。

use mio_model::TodoItem;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Clone, Debug)]
pub(crate) struct TodoDiskStore {
    root: PathBuf,
}

impl TodoDiskStore {
    pub fn open(data_dir: &Path) -> Self {
        Self {
            root: data_dir.join("todos"),
        }
    }

    fn path_for(&self, session_id: &str) -> PathBuf {
        let safe: String = session_id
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
        self.root.join(format!("{name}.json"))
    }

    pub fn load(&self, session_id: &str) -> Option<Vec<TodoItem>> {
        let path = self.path_for(session_id);
        let raw = fs::read_to_string(&path).ok()?;
        serde_json::from_str::<Vec<TodoItem>>(&raw).ok()
    }

    pub fn save(&self, session_id: &str, items: &[TodoItem]) {
        if session_id.trim().is_empty() {
            return;
        }
        if items.is_empty() {
            self.delete(session_id);
            return;
        }
        if fs::create_dir_all(&self.root).is_err() {
            return;
        }
        let target = self.path_for(session_id);
        let tmp = self
            .root
            .join(format!(".todo_{}.tmp", uuid::Uuid::new_v4().simple()));
        if let Ok(body) = serde_json::to_string_pretty(items) {
            if fs::write(&tmp, body).is_ok() && fs::rename(&tmp, &target).is_err() {
                let _ = fs::copy(&tmp, &target);
                let _ = fs::remove_file(&tmp);
            }
        }
    }

    pub fn delete(&self, session_id: &str) {
        if session_id.trim().is_empty() {
            return;
        }
        let _ = fs::remove_file(self.path_for(session_id));
    }
}
