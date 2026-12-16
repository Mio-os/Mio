use mio_llm::{PromptImage, PromptMessage, PromptVideo};
use mio_model::{ChatMessagePart, PendingMessageDto, RunSource};
use std::collections::{HashSet, VecDeque};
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

/// 会话级共享收件箱（跨 run 存活，由 `SessionActor` 与在飞 `AgentLoop` 共享）。
#[derive(Debug, Clone, Default)]
pub struct SessionInbox {
    inner: Arc<Mutex<VecDeque<PendingInput>>>,
    notify: Arc<Notify>,
}

impl SessionInbox {
    pub fn new() -> Self {
        Self::default()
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
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if q.len() >= MAX_INBOX_ITEMS {
            return Err(format!(
                "当前会话待处理队列已满（上限 {MAX_INBOX_ITEMS} 条），请等待或撤回部分排队消息后再发送。"
            ));
        }
        let preview = ChatMessagePart::preview_text(&parts);
        let message = build_prompt_message(&parts);
        let item = PendingInput {
            id: explicit_id.unwrap_or_else(|| Uuid::new_v4().to_string()),
            kind,
            source,
            preview,
            message,
            parts,
        };
        q.push_back(item.clone());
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
        let message = build_prompt_message(&parts);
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
        drop(q);
        self.notify.notify_waiters();
        item
    }

    /// 把排队项升级为立即插话（下一步生效）。
    pub fn promote(&self, id: &str) -> bool {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if let Some(item) = q.iter_mut().find(|i| i.id == id && i.kind == PendingKind::Turn) {
            item.kind = PendingKind::Steer;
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
            return true;
        }
        false
    }

    /// 取出并删除指定条目（供 UI「撤回编辑」使用）。
    pub fn take_by_id(&self, id: &str) -> Option<PendingInput> {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        let pos = q.iter().position(|i| i.id == id)?;
        q.remove(pos)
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
        q.retain(|entry| !items.iter().any(|c| c.id == entry.id));
    }

    /// 回合结束后取出下一条待发输入（`Steer` → `Turn` → `Receipt`，保持 FIFO）。
    pub fn take_next_turn(&self) -> Option<PendingInput> {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if let Some(pos) = q.iter().position(|i| i.kind == PendingKind::Steer) {
            return q.remove(pos);
        }
        if let Some(pos) = q.iter().position(|i| i.kind == PendingKind::Turn) {
            return q.remove(pos);
        }
        let pos = q.iter().position(|i| i.kind == PendingKind::Receipt)?;
        q.remove(pos)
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

fn build_prompt_message(parts: &[ChatMessagePart]) -> PromptMessage {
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
                    texts.push(read_attached_doc_snippet(url, file_name));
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

fn read_attached_doc_snippet(url: &str, file_name: &str) -> String {
    let local = strip_file_uri(url);
    if let Ok(bytes) = std::fs::read(&local) {
        if let Ok(raw) = String::from_utf8(bytes) {
            let trimmed = raw.trim();
            if !trimmed.is_empty() {
                let max_chars = 12_000usize;
                let snippet: String = trimmed.chars().take(max_chars).collect();
                let trunc = if trimmed.chars().count() > max_chars {
                    "\n...(文档已截断)"
                } else {
                    ""
                };
                return format!(
                    "<attached_document name=\"{file_name}\">\n{snippet}{trunc}\n</attached_document>"
                );
            }
        }
    }
    format!("<attached_document name=\"{file_name}\" uri=\"{url}\" />")
}

fn strip_file_uri(raw: &str) -> String {
    if let Some(rest) = raw.strip_prefix("file:///") {
        let b = rest.as_bytes();
        if b.len() >= 2 && b[0].is_ascii_alphabetic() && b[1] == b':' {
            return rest.to_string();
        }
        return format!("/{rest}");
    }
    if let Some(rest) = raw.strip_prefix("file://") {
        return rest.to_string();
    }
    raw.to_string()
}
