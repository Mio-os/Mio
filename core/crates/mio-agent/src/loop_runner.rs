use crate::doom_loop::{DoomLoopAction, DoomLoopDetector};
use crate::inbox::SessionInbox;
use crate::ports::{
    AgentLoopError, AgentPorts, AgentRunResult, AgentSessionInfo, AgentStatus, AgentStepResult,
};
use mio_llm::PromptMessage;
use std::collections::HashSet;
use tokio_util::sync::CancellationToken;

/// 异步 Rust Agent 主循环（对齐 `docs/specs/agent-limits.md`）：
/// - 单回合 KV 静态前缀锁定（仅当 `prefix_revision` 变化且未被结构改写冻结时才重拼前缀）
/// - 步边界两段式 `Steer` 插话注入（先落库再确认移除，断电/异常不丢用户输入）
/// - 默认无硬步数上限（`max_steps = None`），由模型自然收口、死循环熔断或用户取消终止；
///   若调用方显式指定可选 `max_steps`，达限时禁用工具执行纯文字软着陆总结而不抛错中断
/// - `CancellationToken` 协作取消（中断后清晰返回 `Err(AgentLoopError::Cancelled)`，由宿主走非取消落盘路径保存半成品）
pub struct AgentLoop<P: AgentPorts> {
    ports: P,
    info: AgentSessionInfo,
    inbox: SessionInbox,
    max_steps: Option<u32>,
}

impl<P: AgentPorts> AgentLoop<P> {
    pub fn new(ports: P, info: AgentSessionInfo, inbox: SessionInbox) -> Self {
        Self {
            ports,
            info,
            inbox,
            max_steps: None,
        }
    }

    pub fn with_max_steps(mut self, max_steps: u32) -> Self {
        self.max_steps = Some(max_steps.max(1));
        self
    }

    pub fn with_optional_max_steps(mut self, max_steps: Option<u32>) -> Self {
        self.max_steps = max_steps.map(|n| n.max(1));
        self
    }

    pub fn info(&self) -> &AgentSessionInfo {
        &self.info
    }

    pub async fn run(&self, cancel: CancellationToken) -> Result<AgentRunResult, AgentLoopError> {
        if cancel.is_cancelled() {
            return Err(AgentLoopError::Cancelled);
        }

        let mut step: u32 = 0;
        let mut messages = self.ports.assemble(0).await?;
        let mut last_prefix_rev = self.ports.prefix_revision();
        let mut prefix_len = messages.len();
        let mut prefix_frozen = false;
        let mut defer_steer = false;
        let mut doom_loop = DoomLoopDetector::new();
        let mut required_receipts: HashSet<String> = HashSet::new();
        const MAX_CONSECUTIVE_PAUSE_TURNS: u32 = 8;
        let mut consecutive_pauses: u32 = 0;

        loop {
            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }

            // 1. 步边界检查立即插话（Steer）
            let steers = if defer_steer {
                Vec::new()
            } else {
                self.inbox.peek_steers()
            };
            defer_steer = false;

            if !steers.is_empty() {
                self.ports
                    .finish_segment(&AgentRunResult {
                        status: AgentStatus::Completed,
                        steps: step,
                    })
                    .await?;
                let injected = self.ports.on_step_inputs(&steers).await?;
                if injected {
                    self.inbox.confirm_steers(&steers);
                    for item in &steers {
                        messages.push(item.message.clone());
                    }
                    // 分段落库与插话均已写入持久化历史；推进 prefix_len 防止后续重拼前缀时将同一批已落库消息重复追加进 tail
                    prefix_len = messages.len();
                } else if step == 0 {
                    defer_steer = true;
                    continue;
                } else {
                    let done = AgentRunResult {
                        status: AgentStatus::Completed,
                        steps: step,
                    };
                    self.ports.finish(&done).await?;
                    return Ok(done);
                }
            }

            // 1.5 步边界拉取已就绪的子代理必需回执与后台作业自发完成回执
            if !required_receipts.is_empty() {
                let arrived = self.inbox.claim_receipts(&required_receipts);
                for item in arrived {
                    required_receipts.remove(&item.id);
                    messages.push(item.message);
                }
            }
            for item in self.inbox.claim_unsolicited_receipts(&required_receipts) {
                messages.push(item.message);
            }

            // 2. 单回合 KV 静态前缀锁定：仅当指纹变化或未提供指纹时重拼前缀，保留在飞尾巴
            if (step > 0 || !steers.is_empty()) && !prefix_frozen {
                let current_rev = self.ports.prefix_revision();
                if current_rev.is_none() || current_rev != last_prefix_rev {
                    let tail = if prefix_len <= messages.len() {
                        messages[prefix_len..].to_vec()
                    } else {
                        Vec::new()
                    };
                    let mut fresh = self.ports.assemble(step).await?;
                    prefix_len = fresh.len();
                    fresh.extend(tail);
                    messages = fresh;
                    last_prefix_rev = current_rev;
                }
            }

            step += 1;
            if let Some(limit) = self.max_steps {
                if step > limit {
                    messages.push(PromptMessage::text(
                        "user",
                        format!(
                            "[系统软着陆提示] 本次任务已达到设定的可选步数上限（{limit} 步）。工具调用已暂停，请直接用纯文字总结已完成进展、关键发现、未完成项与下一步建议。"
                        ),
                    ));
                    let _ = self
                        .ports
                        .request_final_summary(step, &messages, cancel.clone())
                        .await?;
                    let done = AgentRunResult {
                        status: AgentStatus::Completed,
                        steps: limit,
                    };
                    self.ports.finish(&done).await?;
                    return Ok(done);
                }
            }

            // 3. 发起一步流式模型请求
            let step_result = self.ports.request(step, &messages, cancel.clone()).await?;

            if let Some(rewritten) = step_result.rewritten_messages.clone() {
                messages = rewritten;
                prefix_frozen = true;
            }

            // 4. Claude pause_turn 续跑：把当前助手段原样回传继续推演（连续 pause_turn 硬封顶 8 次防死循环）
            if step_result.paused && !step_result.concludes_turn {
                consecutive_pauses += 1;
                if consecutive_pauses > MAX_CONSECUTIVE_PAUSE_TURNS {
                    return Err(AgentLoopError::Failed(format!(
                        "模型连续触发 pause_turn 超过上限（{MAX_CONSECUTIVE_PAUSE_TURNS} 次），已终止以防死循环"
                    )));
                }
                messages.push(assistant_message(&step_result));
                continue;
            }
            consecutive_pauses = 0;

            // 5. 无工具调用或显式要求收口 → 检查是否还有新插话或未到达的必需回执，否则完成回合
            if step_result.tool_calls.is_empty() || step_result.concludes_turn {
                if self.inbox.has_steer() {
                    messages.push(assistant_message(&step_result));
                    continue;
                }
                if !required_receipts.is_empty() {
                    messages.push(assistant_message(&step_result));
                    if !self
                        .inbox
                        .wait_for_receipt_or_steer(&required_receipts, &cancel)
                        .await
                    {
                        return Err(AgentLoopError::Cancelled);
                    }
                    continue;
                }
                let done = AgentRunResult {
                    status: AgentStatus::Completed,
                    steps: step,
                };
                self.ports.finish(&done).await?;
                return Ok(done);
            }

            // 5. 执行本步工具调用并追加历史，进入下一步
            if cancel.is_cancelled() {
                return Err(AgentLoopError::Cancelled);
            }
            let tool_batch = self
                .ports
                .execute_tools(step, &step_result.tool_calls, cancel.clone())
                .await?;

            messages.push(assistant_message(&step_result));
            messages.extend(tool_batch.messages);

            let mut spawned_required = false;
            for out in &tool_batch.outcomes {
                if let Some(rid) = out.required_receipt_id.as_ref().filter(|s| !s.is_empty()) {
                    required_receipts.insert(rid.clone());
                    spawned_required = true;
                }
            }
            if spawned_required {
                // 异步扇出屏障：允许同批多个 `agent_run(require_result=true)` 并发起飞后统一等待回执到达，
                // 且全程可被用户 `Steer` 或 `CancellationToken` 秒级打断，避免无意义空转步与单工具阻塞死锁。
                while !required_receipts.is_empty() && !self.inbox.has_steer() {
                    let arrived = self.inbox.claim_receipts(&required_receipts);
                    for item in arrived {
                        required_receipts.remove(&item.id);
                        messages.push(item.message);
                    }
                    if required_receipts.is_empty() {
                        break;
                    }
                    if !self
                        .inbox
                        .wait_for_receipt_or_steer(&required_receipts, &cancel)
                        .await
                    {
                        return Err(AgentLoopError::Cancelled);
                    }
                }
            }

            match doom_loop.observe_batch(&step_result.tool_calls, &tool_batch.outcomes) {
                DoomLoopAction::Continue => {}
                DoomLoopAction::Nudge { reason, prompt } => {
                    self.ports.on_doom_loop(step, true, &reason).await?;
                    messages.push(PromptMessage::text("user", prompt));
                }
                DoomLoopAction::Break { reason } => {
                    self.ports.on_doom_loop(step, false, &reason).await?;
                    let done = AgentRunResult {
                        status: AgentStatus::DoomLoopTripped,
                        steps: step,
                    };
                    self.ports.finish(&done).await?;
                    return Ok(done);
                }
            }

            if let Some(shrunk) = self.ports.before_next_step(step, &messages).await? {
                messages = shrunk;
                prefix_frozen = true;
            }
        }
    }
}

fn assistant_message(step: &AgentStepResult) -> PromptMessage {
    if let Some(msg) = &step.assistant_message {
        return msg.clone();
    }
    let texts = if step.text.trim().is_empty() {
        Vec::new()
    } else {
        vec![step.text.clone()]
    };
    PromptMessage {
        role: "assistant".to_string(),
        texts,
        tool_calls: step.tool_calls.clone(),
        ..PromptMessage::default()
    }
}
