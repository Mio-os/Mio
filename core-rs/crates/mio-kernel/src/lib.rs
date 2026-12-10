use mio_db::MioDb;
use std::collections::HashMap;
use std::sync::Arc;
use tokio::sync::{mpsc, Mutex};
use uuid::Uuid;

/// 会话级独立 Actor 入口指令（替代 JVM 版全局 `synchronized(lock)`，为 M1–M3 步级断点续跑留口）。
#[derive(Debug)]
pub enum SessionCommand {
    Ping {
        reply: tokio::sync::oneshot::Sender<String>,
    },
    Shutdown,
}

/// 无头运行内核门面：托管数据库与按会话隔离的异步 Actor 通道。
#[derive(Clone)]
pub struct AgentKernel {
    db: MioDb,
    sessions: Arc<Mutex<HashMap<String, mpsc::Sender<SessionCommand>>>>,
}

impl AgentKernel {
    pub fn new(db: MioDb) -> Self {
        Self {
            db,
            sessions: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub fn db(&self) -> &MioDb {
        &self.db
    }

    /// 为指定会话获取或懒创建独立 Actor 通道。
    pub async fn ensure_session_actor(&self, session_id: &str) -> mpsc::Sender<SessionCommand> {
        let mut map = self.sessions.lock().await;
        if let Some(tx) = map.get(session_id) {
            if !tx.is_closed() {
                return tx.clone();
            }
        }
        let (tx, mut rx) = mpsc::channel::<SessionCommand>(32);
        let sid = session_id.to_string();
        tokio::spawn(async move {
            while let Some(cmd) = rx.recv().await {
                match cmd {
                    SessionCommand::Ping { reply } => {
                        let _ = reply.send(format!("actor:{sid}:alive"));
                    }
                    SessionCommand::Shutdown => break,
                }
            }
        });
        map.insert(session_id.to_string(), tx.clone());
        tx
    }

    pub fn next_run_id() -> String {
        Uuid::new_v4().to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn session_actor_isolates_and_responds() {
        let kernel = AgentKernel::new(MioDb::open_in_memory().unwrap());
        let tx = kernel.ensure_session_actor("s-1").await;
        let (reply_tx, reply_rx) = tokio::sync::oneshot::channel();
        tx.send(SessionCommand::Ping { reply: reply_tx })
            .await
            .unwrap();
        assert_eq!(reply_rx.await.unwrap(), "actor:s-1:alive");
        let _ = tx.send(SessionCommand::Shutdown).await;
    }
}
