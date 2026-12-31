use mio_llm::{PromptImage, PromptMessage, PromptVideo};
use mio_model::{ChatMessagePart, PendingMessageDto, RunSource};
use std::collections::{HashSet, VecDeque};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use tokio::sync::Notify;
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

/// 会话收件箱条目档位：
/// - `Steer`：立即插话，在当前回合的下一个步边界注入；
/// - `Turn`：排队消息，本轮完整收口后作为新用户消息自动起下一轮；
/// - `Receipt`：子代理/后台任务回执。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PendingKind {
    Steer,
    Turn,
    Receipt,
}

impl PendingKind {
    pub fn as_wire_str(self) -> &'static str {
        match self {
            Self::Steer => "STEER",
            Self::Turn => "TURN",
            Self::Receipt => "RECEIPT",
        }
    }
}

#[derive(Debug, Clone)]
pub struct PendingInput {
    pub id: String,
    pub kind: PendingKind,
    pub source: String,
    pub preview: String,
    pub message: PromptMessage,
    pub parts: Vec<ChatMessagePart>,
}

impl PendingInput {
    pub fn to_dto(&self) -> PendingMessageDto {
        PendingMessageDto {
            id: self.id.clone(),
            preview: self.preview.clone(),
            kind: self.kind.as_wire_str().to_string(),
            source: RunSource::parse_wire(&self.source).as_wire_str().to_string(),
            parts: Some(self.parts.clone()),
            texts: self.message.texts.clone(),
        }
    }
}

/// 单会话待处理队列物理上限（防堆爆，对齐 `docs/specs/agent-limits.md`）。
pub const MAX_INBOX_ITEMS: usize = 64;

/// 队列实际变更时的非阻塞观察回调（在持锁状态内以变更后快照线性化触发，严禁重入 `SessionInbox` 或执行阻塞操作）。
type InboxChangeCallback = Arc<dyn Fn(Vec<PendingMessageDto>) + Send + Sync>;

/// 会话级共享收件箱（跨 run 存活，由 `SessionActor` 与在飞 `AgentLoop` 共享）。
#[derive(Clone, Default)]
pub struct SessionInbox {
    inner: Arc<Mutex<VecDeque<PendingInput>>>,
    notify: Arc<Notify>,
    on_change: Option<InboxChangeCallback>,
    allowed_attachment_roots: Arc<Vec<PathBuf>>,
}

impl std::fmt::Debug for SessionInbox {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("SessionInbox")
            .field("inner", &self.inner)
            .field("has_on_change", &self.on_change.is_some())
            .finish()
    }
}

impl SessionInbox {
    pub fn new() -> Self {
        Self::default()
    }

    /// 构造带变更回调的共享收件箱：凡实际修改队列结构的操作，均在 `MutexGuard` 持锁区内
    /// 以变更后的精确快照线性化触发回调，确保 SSE `pending_queue` 严格保序且不错漏 `AgentLoop` 侧消费。
    pub fn with_on_change<F>(on_change: F) -> Self
    where
        F: Fn(Vec<PendingMessageDto>) + Send + Sync + 'static,
    {
        Self {
            inner: Arc::new(Mutex::new(VecDeque::new())),
            notify: Arc::new(Notify::new()),
            on_change: Some(Arc::new(on_change)),
            allowed_attachment_roots: Arc::new(Vec::new()),
        }
    }

    /// 配置允许读取聊天文档附件摘要的受控根目录白名单（为空时 Fail-Closed，绝不读盘）。
    pub fn with_allowed_attachment_roots(mut self, roots: Vec<PathBuf>) -> Self {
        self.allowed_attachment_roots = Arc::new(roots);
        self
    }

    fn emit_change_locked(&self, q: &VecDeque<PendingInput>) {
        if let Some(cb) = &self.on_change {
            let snapshot: Vec<PendingMessageDto> = q.iter().map(PendingInput::to_dto).collect();
            cb(snapshot);
        }
    }

    /// 尝试投递一条立即插话（队列满 64 条时显式拒绝）。
    pub fn try_offer_steer(
        &self,
        parts: Vec<ChatMessagePart>,
        source: impl Into<String>,
    ) -> Result<PendingInput, String> {
        self.try_offer(PendingKind::Steer, parts, source.into(), None)
    }

    /// 尝试投递一条排队消息（队列满 64 条时显式拒绝）。
    pub fn try_offer_turn(
        &self,
        parts: Vec<ChatMessagePart>,
        source: impl Into<String>,
    ) -> Result<PendingInput, String> {
        self.try_offer(PendingKind::Turn, parts, source.into(), None)
    }

    /// 投递一条立即插话（当前回合步边界生效；超 64 条上限时淘汰最旧非回执项）。
    pub fn offer_steer(
        &self,
        parts: Vec<ChatMessagePart>,
        source: impl Into<String>,
    ) -> PendingInput {
        self.offer(PendingKind::Steer, parts, source.into(), None)
    }

    /// 投递一条排队消息（本轮结束后作为新回合送出；超 64 条上限时淘汰最旧非回执项）。
    pub fn offer_turn(
        &self,
        parts: Vec<ChatMessagePart>,
        source: impl Into<String>,
    ) -> PendingInput {
        self.offer(PendingKind::Turn, parts, source.into(), None)
    }

    /// 投递一条带指定 ID 的回执（如子代理完成回执）。
    pub fn offer_receipt(
        &self,
        receipt_id: String,
        parts: Vec<ChatMessagePart>,
        source: impl Into<String>,
    ) -> PendingInput {
        self.offer(PendingKind::Receipt, parts, source.into(), Some(receipt_id))
    }

    fn try_offer(
        &self,
        kind: PendingKind,
        parts: Vec<ChatMessagePart>,
        source: String,
        explicit_id: Option<String>,
    ) -> Result<PendingInput, String> {
        // 先快速判满，避免队列已满时白做附件读盘；同时绝不在持有 inbox 锁期间读盘阻塞其他协程。
        {
            let q = self.inner.lock().expect("session inbox lock poisoned");
            if q.len() >= MAX_INBOX_ITEMS {
                return Err(format!(
                    "当前会话待处理队列已满（上限 {MAX_INBOX_ITEMS} 条），请等待或撤回部分排队消息后再发送。"
                ));
            }
        }
        let preview = ChatMessagePart::preview_text(&parts);
        let message = build_prompt_message(&parts, &self.allowed_attachment_roots);
        let item = PendingInput {
            id: explicit_id.unwrap_or_else(|| Uuid::new_v4().to_string()),
            kind,
            source,
            preview,
            message,
            parts,
        };
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if q.len() >= MAX_INBOX_ITEMS {
            return Err(format!(
                "当前会话待处理队列已满（上限 {MAX_INBOX_ITEMS} 条），请等待或撤回部分排队消息后再发送。"
            ));
        }
        q.push_back(item.clone());
        self.emit_change_locked(&q);
        drop(q);
        self.notify.notify_waiters();
        Ok(item)
    }

    fn offer(
        &self,
        kind: PendingKind,
        parts: Vec<ChatMessagePart>,
        source: String,
        explicit_id: Option<String>,
    ) -> PendingInput {
        let preview = ChatMessagePart::preview_text(&parts);
        let message = build_prompt_message(&parts, &self.allowed_attachment_roots);
        let item = PendingInput {
            id: explicit_id.unwrap_or_else(|| Uuid::new_v4().to_string()),
            kind,
            source,
            preview,
            message,
            parts,
        };
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        while q.len() >= MAX_INBOX_ITEMS {
            if let Some(pos) = q.iter().position(|i| i.kind != PendingKind::Receipt) {
                q.remove(pos);
            } else {
                q.pop_front();
            }
        }
        q.push_back(item.clone());
        self.emit_change_locked(&q);
        drop(q);
        self.notify.notify_waiters();
        item
    }

    /// 把排队项升级为立即插话（下一步生效）。
    pub fn promote(&self, id: &str) -> bool {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if let Some(item) = q.iter_mut().find(|i| i.id == id && i.kind == PendingKind::Turn) {
            item.kind = PendingKind::Steer;
            self.emit_change_locked(&q);
            drop(q);
            self.notify.notify_waiters();
            return true;
        }
        false
    }

    /// 撤回一条尚未取走的排队/插话条目。
    pub fn remove(&self, id: &str) -> bool {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if let Some(pos) = q.iter().position(|i| i.id == id) {
            q.remove(pos);
            self.emit_change_locked(&q);
            return true;
        }
        false
    }

    /// 取出并删除指定条目（供 UI「撤回编辑」使用）。
    pub fn take_by_id(&self, id: &str) -> Option<PendingInput> {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        let pos = q.iter().position(|i| i.id == id)?;
        let item = q.remove(pos);
        if item.is_some() {
            self.emit_change_locked(&q);
        }
        item
    }

    /// 两段式领取（读半段）：读取全部待注入的 `Steer`（不移除，待落库成功后由 `confirm_steers` 确认）。
    pub fn peek_steers(&self) -> Vec<PendingInput> {
        let q = self.inner.lock().expect("session inbox lock poisoned");
        q.iter()
            .filter(|i| i.kind == PendingKind::Steer)
            .cloned()
            .collect()
    }

    /// 两段式领取（确认半段）：按 ID 精确移除已成功落库的 `Steer`。
    pub fn confirm_steers(&self, items: &[PendingInput]) {
        if items.is_empty() {
            return;
        }
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        let before = q.len();
        q.retain(|entry| !items.iter().any(|c| c.id == entry.id));
        if q.len() < before {
            self.emit_change_locked(&q);
        }
    }

    /// 回合结束后取出下一条待发输入（`Steer` → `Turn` → `Receipt`，保持 FIFO）。
    pub fn take_next_turn(&self) -> Option<PendingInput> {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        let pos = q
            .iter()
            .position(|i| i.kind == PendingKind::Steer)
            .or_else(|| q.iter().position(|i| i.kind == PendingKind::Turn))
            .or_else(|| q.iter().position(|i| i.kind == PendingKind::Receipt))?;
        let item = q.remove(pos);
        if item.is_some() {
            self.emit_change_locked(&q);
        }
        item
    }

    pub fn has_steer(&self) -> bool {
        let q = self.inner.lock().expect("session inbox lock poisoned");
        q.iter().any(|i| i.kind == PendingKind::Steer)
    }

    /// 原子认领队列中匹配 `wanted` ID 集合的全部 `Receipt` 条目（保序移除并返回）。
    pub fn claim_receipts(&self, wanted: &HashSet<String>) -> Vec<PendingInput> {
        if wanted.is_empty() {
            return Vec::new();
        }
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        let mut claimed = Vec::new();
        let mut keep = VecDeque::with_capacity(q.len());
        while let Some(item) = q.pop_front() {
            if item.kind == PendingKind::Receipt && wanted.contains(&item.id) {
                claimed.push(item);
            } else {
                keep.push_back(item);
            }
        }
        *q = keep;
        if !claimed.is_empty() {
            self.emit_change_locked(&q);
        }
        claimed
    }

    /// 原子认领队列中不属于 `excluded` 集合的全部自发后台回执（如后台 Shell/视频/ComfyUI 完成通知），
    /// 供运行中的 `AgentLoop` 在步边界即时感知结果，避免轮询死等。
    pub fn claim_unsolicited_receipts(&self, excluded: &HashSet<String>) -> Vec<PendingInput> {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        let mut claimed = Vec::new();
        let mut keep = VecDeque::with_capacity(q.len());
        while let Some(item) = q.pop_front() {
            if item.kind == PendingKind::Receipt && !excluded.contains(&item.id) {
                claimed.push(item);
            } else {
                keep.push_back(item);
            }
        }
        *q = keep;
        if !claimed.is_empty() {
            self.emit_change_locked(&q);
        }
        claimed
    }

    pub fn has_any_receipt(&self, wanted: &HashSet<String>) -> bool {
        if wanted.is_empty() {
            return false;
        }
        let q = self.inner.lock().expect("session inbox lock poisoned");
        q.iter()
            .any(|i| i.kind == PendingKind::Receipt && wanted.contains(&i.id))
    }

    /// 协作等待目标回执或用户即时插话到达（严格在检查状态前注册 `notified()` 杜绝丢失唤醒，支持 `CancellationToken` 秒级中断）。
    pub async fn wait_for_receipt_or_steer(
        &self,
        wanted: &HashSet<String>,
        cancel: &CancellationToken,
    ) -> bool {
        loop {
            let notified = self.notify.notified();
            if cancel.is_cancelled() {
                return false;
            }
            if self.has_steer() || self.has_any_receipt(wanted) {
                return true;
            }
            tokio::select! {
                biased;
                _ = cancel.cancelled() => return false,
                _ = notified => {}
            }
        }
    }

    pub fn snapshot_dtos(&self) -> Vec<PendingMessageDto> {
        let q = self.inner.lock().expect("session inbox lock poisoned");
        q.iter().map(PendingInput::to_dto).collect()
    }
}

fn build_prompt_message(parts: &[ChatMessagePart], allowed_roots: &[PathBuf]) -> PromptMessage {
    let mut texts = Vec::new();
    let mut images = Vec::new();
    let mut videos = Vec::new();
    for p in parts {
        match p {
            ChatMessagePart::Text { content } if !content.is_empty() => {
                texts.push(content.clone());
            }
            ChatMessagePart::Image { url } if !url.trim().is_empty() => {
                images.push(PromptImage {
                    url: url.clone(),
                    mime_type: None,
                    base64_data: None,
                });
            }
            ChatMessagePart::Document { url, file_name } => {
                let lower = file_name.to_ascii_lowercase();
                if lower.ends_with(".mp4")
                    || lower.ends_with(".webm")
                    || lower.ends_with(".mov")
                    || url.to_ascii_lowercase().ends_with(".mp4")
                {
                    videos.push(PromptVideo {
                        url: url.clone(),
                        mime: if lower.ends_with(".webm") {
                            "video/webm".to_string()
                        } else if lower.ends_with(".mov") {
                            "video/quicktime".to_string()
                        } else {
                            "video/mp4".to_string()
                        },
                    });
                } else {
                    texts.push(read_attached_doc_snippet(url, file_name, allowed_roots));
                }
            }
            _ => {}
        }
    }
    if texts.is_empty() && images.is_empty() && videos.is_empty() {
        texts.push(String::new());
    }
    PromptMessage {
        role: "user".to_string(),
        texts,
        images,
        videos,
        ..PromptMessage::default()
    }
}

fn read_attached_doc_snippet(url: &str, file_name: &str, allowed_roots: &[PathBuf]) -> String {
    const MAX_CHARS: usize = 12_000;
    const MAX_READ_BYTES: usize = 128 * 1024;
    if let Some((_, snippet, truncated)) = mio_llm::util::read_authorized_local_document_snippet(
        url,
        allowed_roots,
        MAX_READ_BYTES,
        MAX_CHARS,
    ) {
        let trunc = if truncated { "\n...(文档已截断)" } else { "" };
        return format!("<attached_document name=\"{file_name}\">\n{snippet}{trunc}\n</attached_document>");
    }
    format!("<attached_document name=\"{file_name}\" uri=\"{url}\" />")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn text_part(s: &str) -> Vec<ChatMessagePart> {
        vec![ChatMessagePart::Text {
            content: s.to_string(),
        }]
    }

    type SnapshotEntry = (String, String, String);

    #[test]
    fn on_change_emits_exact_post_mutation_snapshots_for_every_mutating_op() {
        let log: Arc<Mutex<Vec<Vec<SnapshotEntry>>>> = Arc::new(Mutex::new(Vec::new()));
        let log_cb = log.clone();
        let inbox = SessionInbox::with_on_change(move |items| {
            let entry = items
                .into_iter()
                .map(|d| (d.id, d.kind, d.preview))
                .collect();
            log_cb.lock().expect("log lock").push(entry);
        });

        let t1 = inbox.try_offer_turn(text_part("turn-1"), "user").unwrap();
        let s1 = inbox.try_offer_steer(text_part("steer-1"), "user").unwrap();
        let r1 = inbox.offer_receipt("rc-1".into(), text_part("receipt-1"), "external");
        assert!(inbox.promote(&t1.id));
        let peeked = inbox.peek_steers();
        assert_eq!(peeked.len(), 2);
        // peek_steers 只读，不得触发回调
        assert_eq!(log.lock().unwrap().len(), 4);

        // confirm_steers 精确移除已确认项并触发回调
        inbox.confirm_steers(std::slice::from_ref(&s1));
        // claim_receipts 认领匹配回执并触发回调
        let wanted: HashSet<String> = [r1.id.clone()].into_iter().collect();
        let claimed = inbox.claim_receipts(&wanted);
        assert_eq!(claimed.len(), 1);

        let t2 = inbox.offer_turn(text_part("turn-2"), "user");
        let t3 = inbox.offer_turn(text_part("turn-3"), "user");
        let taken = inbox.take_by_id(&t2.id).expect("take_by_id should find t2");
        assert_eq!(taken.id, t2.id);
        assert!(inbox.remove(&t3.id));

        // 仅剩已升档的 t1（STEER），take_next_turn 取出后队列变空
        let next = inbox.take_next_turn().expect("take_next_turn should yield t1");
        assert_eq!(next.id, t1.id);

        let events = log.lock().unwrap();
        assert_eq!(events.len(), 11, "11 次真实变更应精确对应 11 次回调");
        assert_eq!(events[0], vec![(t1.id.clone(), "TURN".into(), "turn-1".into())]);
        assert_eq!(
            events[1],
            vec![
                (t1.id.clone(), "TURN".into(), "turn-1".into()),
                (s1.id.clone(), "STEER".into(), "steer-1".into()),
            ]
        );
        assert_eq!(events[2].len(), 3);
        // promote 后 t1 变为 STEER
        assert_eq!(events[3][0], (t1.id.clone(), "STEER".into(), "turn-1".into()));
        // confirm_steers([s1]) 后剩余 t1 与 r1
        assert_eq!(
            events[4],
            vec![
                (t1.id.clone(), "STEER".into(), "turn-1".into()),
                (r1.id.clone(), "RECEIPT".into(), "receipt-1".into()),
            ]
        );
        // claim_receipts([r1]) 后仅剩 t1
        assert_eq!(events[5], vec![(t1.id.clone(), "STEER".into(), "turn-1".into())]);
        // offer_turn(t2), offer_turn(t3), take_by_id(t2), remove(t3)
        assert_eq!(events[6].len(), 2);
        assert_eq!(events[7].len(), 3);
        assert_eq!(
            events[8],
            vec![
                (t1.id.clone(), "STEER".into(), "turn-1".into()),
                (t3.id.clone(), "TURN".into(), "turn-3".into()),
            ]
        );
        assert_eq!(events[9], vec![(t1.id.clone(), "STEER".into(), "turn-1".into())]);
        // take_next_turn 消费完毕后回调精确收到空快照 []
        assert!(events[10].is_empty());
    }

    #[test]
    fn on_change_skips_all_no_op_calls_and_overflow_rejections() {
        let count = Arc::new(std::sync::atomic::AtomicUsize::new(0));
        let count_cb = count.clone();
        let inbox = SessionInbox::with_on_change(move |_| {
            count_cb.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
        });

        // 空队列上的所有无副作用操作均不得触发回调
        assert!(!inbox.promote("missing"));
        assert!(!inbox.remove("missing"));
        assert!(inbox.take_by_id("missing").is_none());
        assert!(inbox.take_next_turn().is_none());
        inbox.confirm_steers(&[]);
        assert!(inbox.claim_receipts(&HashSet::new()).is_empty());
        let missing_set: HashSet<String> = ["rc-missing".into()].into_iter().collect();
        assert!(inbox.claim_receipts(&missing_set).is_empty());
        assert_eq!(count.load(std::sync::atomic::Ordering::SeqCst), 0);

        let steer = inbox.try_offer_steer(text_part("s1"), "user").unwrap();
        let receipt = inbox.offer_receipt("rc-1".into(), text_part("r1"), "external");
        assert_eq!(count.load(std::sync::atomic::Ordering::SeqCst), 2);

        // 反例：promote 作用于 Steer / Receipt / 不存在 ID 均无变化，零回调
        assert!(!inbox.promote(&steer.id));
        assert!(!inbox.promote(&receipt.id));
        assert!(!inbox.promote("nope"));
        // 反例：remove / take_by_id 不存在 ID，零回调
        assert!(!inbox.remove("nope"));
        assert!(inbox.take_by_id("nope").is_none());
        // 反例：claim_receipts 传不存在 ID 或传 Steer ID，零回调
        let non_receipt: HashSet<String> = [steer.id.clone(), "rc-other".into()].into_iter().collect();
        assert!(inbox.claim_receipts(&non_receipt).is_empty());
        assert_eq!(count.load(std::sync::atomic::Ordering::SeqCst), 2);

        // 确认移除 steer（+1 次回调），随后重复 confirm_steers 同一对象应零回调
        inbox.confirm_steers(std::slice::from_ref(&steer));
        assert_eq!(count.load(std::sync::atomic::Ordering::SeqCst), 3);
        inbox.confirm_steers(std::slice::from_ref(&steer));
        assert_eq!(count.load(std::sync::atomic::Ordering::SeqCst), 3);

        // 填满到 MAX_INBOX_ITEMS（当前已有 1 条 receipt，再加 63 条 turn）
        for i in 0..(MAX_INBOX_ITEMS - 1) {
            assert!(inbox.try_offer_turn(text_part(&format!("t-{i}")), "user").is_ok());
        }
        let full_count = count.load(std::sync::atomic::Ordering::SeqCst);
        assert_eq!(full_count, 3 + (MAX_INBOX_ITEMS - 1));

        // 反例：队列满 64 条时 try_offer_turn / try_offer_steer 被拒绝，零回调
        assert!(inbox.try_offer_turn(text_part("overflow-turn"), "user").is_err());
        assert!(inbox.try_offer_steer(text_part("overflow-steer"), "user").is_err());
        assert_eq!(
            count.load(std::sync::atomic::Ordering::SeqCst),
            full_count,
            "满队拒收不得触发伪变更回调"
        );
    }

    #[test]
    fn read_attached_doc_snippet_rejects_unsafe_outside_and_denied_files_and_allows_root() {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let root = std::env::temp_dir().join(format!("mio-inbox-root-{}-{nanos}", std::process::id()));
        let outside = std::env::temp_dir().join(format!("mio-inbox-out-{}-{nanos}", std::process::id()));
        std::fs::create_dir_all(&root).unwrap();
        std::fs::create_dir_all(&outside).unwrap();
        let allowed_doc = root.join("note.txt");
        let outside_doc = outside.join("host_secret.txt");
        let denied_doc = root.join(".env");
        std::fs::write(&allowed_doc, "ALLOWED_DOC_BODY").unwrap();
        std::fs::write(&outside_doc, "HOST_SECRET_BODY").unwrap();
        std::fs::write(&denied_doc, "DOTENV_SECRET").unwrap();

        let allowed = vec![root.clone()];
        // 正例：受控目录内普通文档正常内联
        let ok = read_attached_doc_snippet(allowed_doc.to_str().unwrap(), "note.txt", &allowed);
        assert!(ok.contains("ALLOWED_DOC_BODY"));

        // 反例：空白名单 Fail-Closed、根目录外文件、敏感黑名单文件、相对/UNC/ADS 路径均不得读盘
        for bad in [
            "Cargo.toml",
            "../../Cargo.toml",
            "file://attacker.local/share/secret.txt",
            "//attacker.local/share/secret.txt",
            r"\\attacker.local\share\secret.txt",
            r"C:\secret.txt:ads",
            outside_doc.to_str().unwrap(),
            denied_doc.to_str().unwrap(),
        ] {
            let rendered = read_attached_doc_snippet(bad, "doc.txt", &allowed);
            assert!(
                rendered.starts_with("<attached_document name=\"doc.txt\" uri="),
                "unsafe or unauthorized doc path must not be read from disk: {bad} -> {rendered}"
            );
        }
        let fail_closed = read_attached_doc_snippet(allowed_doc.to_str().unwrap(), "note.txt", &[]);
        assert!(fail_closed.starts_with("<attached_document name=\"note.txt\" uri="));

        let _ = std::fs::remove_dir_all(&root);
        let _ = std::fs::remove_dir_all(&outside);
    }

    #[test]
    fn claim_unsolicited_receipts_takes_background_receipts_without_touching_required_or_turns() {
        let inbox = SessionInbox::new();
        let t1 = inbox.offer_turn(text_part("queued-turn"), "user");
        let r_req = inbox.offer_receipt("sub-1".into(), text_part("required"), "subagent");
        let r_bg = inbox.offer_receipt("bgjob:proc_1".into(), text_part("bg done"), "system");

        let excluded: HashSet<String> = [r_req.id.clone()].into_iter().collect();
        let claimed = inbox.claim_unsolicited_receipts(&excluded);
        assert_eq!(claimed.len(), 1);
        assert_eq!(claimed[0].id, r_bg.id);

        // 其余项完整保留
        let remaining = inbox.snapshot_dtos();
        assert_eq!(remaining.len(), 2);
        assert_eq!(remaining[0].id, t1.id);
        assert_eq!(remaining[1].id, r_req.id);
    }
}
