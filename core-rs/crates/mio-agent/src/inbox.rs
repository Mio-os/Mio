use mio_llm::PromptMessage;
use mio_model::{ChatMessagePart, PendingMessageDto, RunSource};
use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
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

/// 会话级共享收件箱（跨 run 存活，由 `SessionActor` 与在飞 `AgentLoop` 共享）。
#[derive(Debug, Clone, Default)]
pub struct SessionInbox {
    inner: Arc<Mutex<VecDeque<PendingInput>>>,
}

impl SessionInbox {
    pub fn new() -> Self {
        Self::default()
    }

    /// 投递一条立即插话（当前回合步边界生效）。
    pub fn offer_steer(
        &self,
        parts: Vec<ChatMessagePart>,
        source: impl Into<String>,
    ) -> PendingInput {
        self.offer(PendingKind::Steer, parts, source.into(), None)
    }

    /// 投递一条排队消息（本轮结束后作为新回合送出）。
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

    fn offer(
        &self,
        kind: PendingKind,
        parts: Vec<ChatMessagePart>,
        source: String,
        explicit_id: Option<String>,
    ) -> PendingInput {
        let preview = ChatMessagePart::preview_text(&parts);
        let texts = extract_texts(&parts);
        let item = PendingInput {
            id: explicit_id.unwrap_or_else(|| Uuid::new_v4().to_string()),
            kind,
            source,
            preview,
            message: PromptMessage {
                role: "user".to_string(),
                texts,
                ..PromptMessage::default()
            },
            parts,
        };
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        q.push_back(item.clone());
        item
    }

    /// 把排队项升级为立即插话（下一步生效）。
    pub fn promote(&self, id: &str) -> bool {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if let Some(item) = q.iter_mut().find(|i| i.id == id && i.kind == PendingKind::Turn) {
            item.kind = PendingKind::Steer;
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

    /// 回合结束后取出下一条待发输入（`Steer` 优先于 `Turn`，保持 FIFO）。
    pub fn take_next_turn(&self) -> Option<PendingInput> {
        let mut q = self.inner.lock().expect("session inbox lock poisoned");
        if let Some(pos) = q.iter().position(|i| i.kind == PendingKind::Steer) {
            return q.remove(pos);
        }
        let pos = q.iter().position(|i| i.kind == PendingKind::Turn)?;
        q.remove(pos)
    }

    pub fn has_steer(&self) -> bool {
        let q = self.inner.lock().expect("session inbox lock poisoned");
        q.iter().any(|i| i.kind == PendingKind::Steer)
    }

    pub fn snapshot_dtos(&self) -> Vec<PendingMessageDto> {
        let q = self.inner.lock().expect("session inbox lock poisoned");
        q.iter().map(PendingInput::to_dto).collect()
    }
}

fn extract_texts(parts: &[ChatMessagePart]) -> Vec<String> {
    let mut texts = Vec::new();
    for p in parts {
        if let ChatMessagePart::Text { content } = p {
            if !content.is_empty() {
                texts.push(content.clone());
            }
        }
    }
    if texts.is_empty() {
        texts.push(String::new());
    }
    texts
}
