import type { BackgroundJobSnapshot, SessionLogRecord } from "@/api/configTypes";
import type {
  ChatMessage,
  ChatSession,
  GenerationStats,
  LiveViewInfo,
  PendingQuestionInfo,
  ServerEventEnvelope,
  SessionPermission,
  SessionPermissionState,
  TodoItemInfo,
  TokenUsage,
  ToolApprovalInfo,
} from "@/api/types";
import {
  appendFeed,
  createEmptyObserverSession,
  MAX_HOOKS,
  MAX_NODE_EVENTS,
  pulseEdge,
  pushNodeEvent,
  settleActiveNodes,
  type ObserverHookRecord,
  type ObserverNodeId,
  type SessionObserverState,
} from "./observerTypes";

export function extractObserverSessionId(ev: ServerEventEnvelope["event"]): string | null {
  if ("sessionId" in ev && typeof ev.sessionId === "string" && ev.sessionId) {
    return ev.sessionId;
  }
  if (ev.type === "invalidate" && ev.scope === "messages" && typeof ev.id === "string" && ev.id) {
    return ev.id;
  }
  return null;
}

/** 将单条服务端 SSE 事件投影至目标会话的实时拓扑模块态与数据流连线脉冲。 */
export function projectObserverEvent(
  prev: SessionObserverState,
  env: ServerEventEnvelope,
): SessionObserverState {
  const ev = env.event;
  const ts = env.timestampMs || Date.now();
  const seq = env.seq || Date.now();
  let next = prev;

  switch (ev.type) {
    case "display_started": {
      next = { ...next, running: true, phase: "ASSEMBLING" };
      next = pushNodeEvent(
        next,
        "input",
        { status: "done", lastActiveAt: ts, summary: "已触发新一轮请求" },
        { id: `start-${seq}`, ts, kind: "turn", title: "新回合开始", status: "ok" },
      );
      next = pulseEdge(next, "input->context", ts, "进入回合");
      next = pushNodeEvent(next, "context", {
        status: "active",
        lastActiveAt: ts,
        summary: "组装上下文与系统提示…",
      });
      return appendFeed(next, { seq, ts, type: ev.type, nodeId: "context", summary: "回合启动，开始组装上下文" });
    }

    case "live_state":
      return projectLiveStateEvent(next, ev, seq, ts);

    case "hook_executed": {
      const hookId = String(ev.hookId || "hook");
      const hookEvent = String(ev.event || "stage");
      const outcome = String(ev.outcome || "ALLOW");
      const durationMs = typeof ev.durationMs === "number" ? ev.durationMs : 0;
      const detail = ev.detail ? String(ev.detail) : undefined;
      const isGuardHook = /perm|guard|approve|block|deny/i.test(`${hookId} ${outcome}`);
      const targetNode: ObserverNodeId = isGuardHook ? "guard" : "context";

      const hookRec: ObserverHookRecord = { id: `hook-${seq}`, ts, hookId, event: hookEvent, outcome, durationMs, detail };
      next = { ...next, hooks: [hookRec, ...next.hooks].slice(0, MAX_HOOKS) };
      if (isGuardHook) next = pulseEdge(next, "context->guard", ts, hookId);
      next = pushNodeEvent(
        next,
        targetNode,
        { status: next.running ? "active" : "done", lastActiveAt: ts, summary: `${hookId} · ${outcome} (${durationMs}ms)` },
        {
          id: hookRec.id,
          ts,
          kind: `hook/${hookEvent}`,
          title: `${hookId} → ${outcome}`,
          detail,
          durationMs,
          status: /deny|block|fail|error/i.test(outcome) ? "warn" : "ok",
        },
      );
      return appendFeed(next, { seq, ts, type: ev.type, nodeId: targetNode, summary: `钩子 ${hookId} [${hookEvent}] ${outcome} (${durationMs}ms)` });
    }

    case "display_parts_delta":
      return projectDisplayPartsDelta(next, ev, seq, ts);

    case "display_stats": {
      const usage = (ev.usage as TokenUsage | undefined) ?? null;
      const stats = (ev.stats as GenerationStats | undefined) ?? null;
      const cTok = usage?.completionTokens ?? 0;
      const tps =
        stats?.modelTimeMs && stats.modelTimeMs > 0 && cTok > 0
          ? cTok / (stats.modelTimeMs / 1000)
          : 0;
      const ttftMs =
        stats?.ttftSumMs && stats.ttftCount && stats.ttftCount > 0
          ? stats.ttftSumMs / stats.ttftCount
          : 0;
      const summary =
        [
          tps > 0 ? `${tps.toFixed(1)} tok/s` : "",
          ttftMs > 0 ? `首字 ${(ttftMs / 1000).toFixed(2)}s` : "",
        ]
          .filter(Boolean)
          .join(" · ") || "统计已更新";
      return pushNodeEvent({ ...next, liveUsage: usage, liveStats: stats }, "llm", { lastActiveAt: ts, summary });
    }

    case "permission_state": {
      const perm = ev.state as SessionPermissionState | undefined;
      if (!perm?.mode) return next;
      next = pulseEdge({ ...next, permissionMode: perm.mode }, "context->guard", ts, perm.mode);
      next = pushNodeEvent(
        next,
        "guard",
        { status: perm.challengeId ? "waiting" : "done", lastActiveAt: ts, summary: `模式 ${perm.mode}${perm.challengeId ? " · 待确认" : ""}` },
        { id: `perm-${seq}`, ts, kind: "permission", title: `权限模式 → ${perm.mode}`, status: "ok" },
      );
      return appendFeed(next, { seq, ts, type: ev.type, nodeId: "guard", summary: `权限策略切换为 ${perm.mode}` });
    }

    case "interactions":
      return projectInteractionsEvent(next, ev, seq, ts);

    case "todo_state": {
      const items = Array.isArray(ev.items) ? (ev.items as TodoItemInfo[]) : [];
      const done = items.filter((t) => {
        const st = (t.status ?? "").trim().toLowerCase();
        return st === "completed" || st === "done";
      }).length;
      return pushNodeEvent(
        { ...next, todos: items },
        "tools",
        { lastActiveAt: ts, summary: items.length > 0 ? `任务清单 ${done}/${items.length}` : next.nodes.tools.summary },
        items.length > 0 ? { id: `todo-${seq}`, ts, kind: "todo", title: `任务进度 ${done}/${items.length}`, status: "ok" } : undefined,
      );
    }

    case "pending_queue": {
      const items = Array.isArray(ev.items) ? (ev.items as unknown[]) : [];
      return pushNodeEvent({ ...next, pendingQueueCount: items.length }, "input", {
        status:
          items.length > 0
            ? "waiting"
            : next.nodes.input.status === "waiting"
              ? "done"
              : next.nodes.input.status,
        lastActiveAt: ts,
        summary: items.length > 0 ? `${items.length} 条消息排队中` : "输入通道空闲",
      });
    }

    case "display_ended":
    case "terminal": {
      const failed = ev.type === "terminal" && String(ev.kind || "").toUpperCase() === "FAILED";
      const termMsg = ev.type === "terminal" && typeof ev.message === "string" ? ev.message : undefined;
      next = settleActiveNodes(next, failed ? "error" : "done");
      next = pulseEdge({ ...next, running: false, phase: failed ? "FAILED" : "COMPLETED" }, "llm->storage", ts, failed ? "记录异常" : "落库收口");
      next = pushNodeEvent(
        next,
        "storage",
        { status: failed ? "error" : "done", lastActiveAt: ts, summary: failed ? termMsg || "回合异常结束" : "本轮结果已收口" },
        { id: `term-${seq}`, ts, kind: ev.type, title: failed ? "回合失败" : "回合完成并落库", detail: termMsg, status: failed ? "error" : "ok" },
      );
      return appendFeed(next, { seq, ts, type: ev.type, nodeId: "storage", summary: failed ? `异常终止：${termMsg ?? ""}` : "回合完成，状态已收口" });
    }

    case "display_failed": {
      const msg = String(ev.message || "执行失败");
      next = settleActiveNodes(next, "error");
      next = pushNodeEvent(
        { ...next, running: false, phase: "FAILED" },
        "llm",
        { status: "error", lastActiveAt: ts, summary: msg.slice(0, 40) },
        { id: `fail-${seq}`, ts, kind: "error", title: "生成失败", detail: msg, status: "error" },
      );
      return appendFeed(next, { seq, ts, type: ev.type, nodeId: "llm", summary: `失败：${msg}` });
    }

    case "invalidate": {
      if (ev.scope !== "messages") return next;
      const committed = ev.message as ChatMessage | null | undefined;
      const committedTotalTokens = committed?.usage
        ? (committed.usage.promptTokens ?? 0) + (committed.usage.completionTokens ?? 0)
        : 0;
      next = pulseEdge(next, "llm->storage", ts, "消息写入");
      return pushNodeEvent(
        next,
        "storage",
        { status: "done", lastActiveAt: ts, summary: committed ? `已写入 ${committed.role} 消息` : "时间线已同步" },
        {
          id: `commit-${committed?.id || seq}`,
          ts,
          kind: "commit",
          title: committed ? `落库 ${committed.role} 消息` : "消息表刷新",
          detail: committedTotalTokens > 0 ? `总 Token ${committedTotalTokens}` : undefined,
          status: "ok",
        },
      );
    }

    default:
      return next;
  }
}

/** 将历史消息、日志、子代理与后台作业回填到实况拓扑中，保证非流式查看也有真实链路。 */
export function hydrateHistoricalObserver(
  existing: SessionObserverState | undefined,
  sessionId: string,
  messages: ChatMessage[],
  logs: SessionLogRecord[],
  subagents: ChatSession[],
  jobs: BackgroundJobSnapshot[],
  permissionMode: SessionPermission,
): SessionObserverState {
  if (existing?.running) {
    return { ...existing, permissionMode };
  }

  let snap = existing ? { ...existing, permissionMode } : { ...createEmptyObserverSession(), permissionMode };
  const userMsgs = messages.filter((m) => m.role === "User");
  const assistantMsgs = messages.filter((m) => m.role === "Assistant");
  const lastUser = userMsgs[userMsgs.length - 1];
  const lastAssistant = assistantMsgs[assistantMsgs.length - 1];

  const promptLogs = logs.filter((r) => r.type === "prompt/assembled");
  const hookLogs = logs.filter((r) => r.type === "hook/run");
  const reqEndLogs = logs.filter((r) => r.type === "request/end");
  const toolCalls = logs.filter((r) => r.type === "tool/call");
  const toolResults = logs.filter((r) => r.type === "tool/result");

  if (hookLogs.length > 0 && snap.hooks.length === 0) {
    snap.hooks = hookLogs
      .slice(-MAX_HOOKS)
      .reverse()
      .map((h, i) => ({
        id: `hlog-${h.seq ?? i}`,
        ts: h.ts ?? 0,
        hookId: String(h.payload?.hookId || "hook"),
        event: String(h.payload?.event || "stage"),
        outcome: String(h.payload?.outcome || "completed"),
        durationMs: Number(h.payload?.durationMs ?? 0),
        detail: h.payload?.detail ? String(h.payload.detail) : undefined,
      }));
  }

  if (userMsgs.length > 0 && snap.nodes.input.count === 0) {
    snap = pushNodeEvent(snap, "input", {
      status: "done",
      count: userMsgs.length,
      lastActiveAt: lastUser?.createdAt ?? 0,
      summary: `共 ${userMsgs.length} 次用户输入`,
    });
  }

  if ((promptLogs.length > 0 || hookLogs.length > 0) && snap.nodes.context.count === 0) {
    const lastPrompt = promptLogs[promptLogs.length - 1];
    const bytes = Number(lastPrompt?.payload?.bytes ?? 0);
    const msgCount = Number(lastPrompt?.payload?.messageCount ?? 0);
    snap = pushNodeEvent(snap, "context", {
      status: "done",
      count: promptLogs.length + hookLogs.length,
      lastActiveAt: lastPrompt?.ts ?? hookLogs[hookLogs.length - 1]?.ts ?? 0,
      summary: lastPrompt
        ? `${hookLogs.length} 钩子 · ${msgCount} 条上下文 (${Math.max(1, Math.round(bytes / 1024))}KB)`
        : `执行 ${hookLogs.length} 次钩子`,
    });
    snap = pulseEdge(snap, "input->context", lastPrompt?.ts ?? 0, "历史请求");
  }

  snap = pushNodeEvent(snap, "guard", {
    status: snap.nodes.guard.status === "idle" ? "done" : snap.nodes.guard.status,
    summary: snap.nodes.guard.events.length > 0 ? snap.nodes.guard.summary : `策略 ${permissionMode}`,
  });

  if ((assistantMsgs.length > 0 || reqEndLogs.length > 0) && snap.nodes.llm.count === 0) {
    const lastReq = reqEndLogs[reqEndLogs.length - 1];
    const lastModelMs = lastAssistant?.stats?.modelTimeMs ?? 0;
    const lastCompTok = lastAssistant?.usage?.completionTokens ?? 0;
    const tps = lastModelMs > 0 && lastCompTok > 0 ? lastCompTok / (lastModelMs / 1000) : 0;
    const reqMs = Number(lastReq?.payload?.durationMs ?? 0);
    const firstMs = Number(lastReq?.payload?.firstMs ?? 0);
    snap = pushNodeEvent(snap, "llm", {
      status: lastReq?.payload?.error ? "error" : "done",
      count: Math.max(assistantMsgs.length, reqEndLogs.length),
      lastActiveAt: lastReq?.ts ?? lastAssistant?.finishedAt ?? lastAssistant?.createdAt ?? 0,
      summary: tps
        ? `${Math.max(assistantMsgs.length, reqEndLogs.length)} 轮推理 · ${tps.toFixed(1)} tok/s`
        : reqMs > 0
          ? `${reqEndLogs.length} 次请求 · 首字 ${firstMs}ms / 总 ${reqMs}ms`
          : `${assistantMsgs.length} 轮模型推理`,
      events: reqEndLogs
        .slice(-8)
        .reverse()
        .map((r, i) => ({
          id: `hreq-${r.seq ?? i}`,
          ts: r.ts ?? 0,
          kind: "request",
          title: `${String(r.payload?.model || "LLM")} · 入 ${Number(r.payload?.input ?? 0)} / 出 ${Number(r.payload?.output ?? 0)}`,
          detail: r.payload?.error
            ? String(r.payload.error)
            : `首字 ${Number(r.payload?.firstMs ?? 0)}ms · 解码 ${Number(r.payload?.decodeMs ?? 0)}ms`,
          durationMs: Number(r.payload?.durationMs ?? 0),
          status: r.payload?.error ? "error" : "ok",
        })),
    });
    snap = pulseEdge(snap, "context->llm", lastReq?.ts ?? lastAssistant?.createdAt ?? 0, "Prompt");
    if (lastAssistant?.usage) snap.liveUsage = lastAssistant.usage;
    if (lastAssistant?.stats) snap.liveStats = lastAssistant.stats;
  }

  const partTools = assistantMsgs.flatMap((m) =>
    m.parts.filter((p): p is Extract<typeof p, { type: "tool" }> => p.type === "tool"),
  );
  const totalTools = Math.max(toolCalls.length, partTools.length);
  if (totalTools > 0 && snap.nodes.tools.count === 0) {
    const errCount = toolResults.filter((r) => Boolean(r.payload?.isError)).length;
    snap = pushNodeEvent(snap, "tools", {
      status: errCount > 0 ? "error" : "done",
      count: totalTools,
      lastActiveAt: toolResults[toolResults.length - 1]?.ts ?? lastAssistant?.createdAt ?? 0,
      summary: errCount > 0 ? `${totalTools} 次调用 · ${errCount} 异常` : `${totalTools} 次工具调用`,
      events: partTools
        .slice(-12)
        .reverse()
        .map((t, idx) => ({
          id: `hist-tool-${t.toolCallId || idx}`,
          ts: lastAssistant?.createdAt ?? Date.now(),
          kind: "tool",
          title: t.name,
          detail: (t.arguments || t.content || "").slice(0, 160),
          status: "ok",
        })),
    });
    snap = pulseEdge(snap, "llm->tools", lastAssistant?.createdAt ?? 0, `${totalTools} 次调用`);
    snap = pulseEdge(snap, "tools->context", lastAssistant?.createdAt ?? 0, "结果回灌");
  }

  const scopedJobs = jobs.filter((j) => !j.sessionId || j.sessionId === sessionId);
  if (subagents.length > 0 || scopedJobs.length > 0) {
    const activeJobs = scopedJobs.filter((j) => /run|pend|start/i.test(j.state)).length;
    snap = pushNodeEvent(snap, "subagent", {
      status: activeJobs > 0 ? "active" : "done",
      count: subagents.length + scopedJobs.length,
      lastActiveAt: Date.now(),
      summary: `${subagents.length} 子代理 · ${scopedJobs.length} 后台作业`,
      events: [
        ...subagents.map((sa) => ({
          id: `sa-${sa.id}`,
          ts: sa.updatedAt || sa.createdAt,
          kind: "subagent",
          title: sa.title || "子代理会话",
          detail: `深度 ${sa.depth}`,
          status: "ok" as const,
        })),
        ...scopedJobs.map((j) => ({
          id: `job-${j.id}`,
          ts: j.startedAt ?? Date.now(),
          kind: "job",
          title: j.title || j.command || j.id,
          detail: j.state,
          status: (/run|pend/i.test(j.state) ? "running" : "ok") as "running" | "ok",
        })),
      ].slice(0, MAX_NODE_EVENTS),
    });
  }

  if (messages.length > 0 && snap.nodes.storage.count === 0) {
    snap = pushNodeEvent(snap, "storage", {
      status: "done",
      count: messages.length,
      lastActiveAt: lastAssistant?.finishedAt ?? lastUser?.createdAt ?? 0,
      summary: `已落库 ${messages.length} 条消息`,
    });
    snap = pulseEdge(snap, "llm->storage", lastAssistant?.finishedAt ?? 0, "已落库");
  }

  return snap;
}

function projectLiveStateEvent(
  prev: SessionObserverState,
  ev: { type: string; running?: unknown; live?: unknown },
  seq: number,
  ts: number,
): SessionObserverState {
  const running = Boolean(ev.running);
  const live = (ev.live as LiveViewInfo | null | undefined) ?? null;
  const phase = live?.phase || (running ? "STREAMING" : "COMPLETED");
  let next: SessionObserverState = { ...prev, running, phase, liveView: live };

  if (live?.awaitingConfirmation) {
    next = pulseEdge(next, "tools->guard", ts, "等待审批");
    next = pushNodeEvent(
      next,
      "guard",
      { status: "waiting", lastActiveAt: ts, summary: "等待人工确认权限" },
      { id: `confirm-${seq}`, ts, kind: "approval", title: "等待用户确认", status: "warn" },
    );
  } else if (phase === "ASSEMBLING") {
    next = pulseEdge(next, "input->context", ts, "上下文组装");
    next = pushNodeEvent(next, "context", {
      status: "active",
      lastActiveAt: ts,
      summary: live?.activity?.label || "组装提示词与记忆…",
    });
  } else if (phase === "AWAITING_FIRST" || phase === "STREAMING" || phase === "AWAITING_ROUND") {
    if (next.nodes.context.status === "active") {
      next = pushNodeEvent(next, "context", { status: "done", lastActiveAt: ts });
    }
    if (next.nodes.tools.status === "active") {
      next = pushNodeEvent(next, "tools", { status: "done", lastActiveAt: ts });
      next = pulseEdge(next, "tools->context", ts, "工具结果回灌");
    }
    next = pulseEdge(next, "context->llm", ts, "发送推理");
    const outLabel =
      live?.output === "THINKING"
        ? "深度思考中…"
        : live?.output === "TOOL"
          ? "生成工具调用…"
          : phase === "AWAITING_FIRST"
            ? "等待模型首字…"
            : "流式输出中…";
    next = pushNodeEvent(next, "llm", {
      status: "active",
      lastActiveAt: ts,
      summary: live?.retry ? `第 ${live.retry.attempt}/${live.retry.maxAttempts} 次重试` : outLabel,
    });
  } else if (phase === "TOOL_EXECUTING") {
    if (next.nodes.llm.status === "active") {
      next = pushNodeEvent(next, "llm", { status: "done", lastActiveAt: ts });
    }
    next = pulseEdge(next, "llm->tools", ts, "调用工具");
    next = pushNodeEvent(next, "tools", {
      status: "active",
      lastActiveAt: ts,
      summary: live?.activity?.label || "正在执行工具…",
    });
  } else if (!running) {
    next = settleActiveNodes(next, phase === "FAILED" ? "error" : "done");
  }

  if (live?.flowNode) {
    next = pulseEdge(next, "tools->subagent", ts, live.flowNode);
    next = pushNodeEvent(
      next,
      "subagent",
      { status: running ? "active" : "done", lastActiveAt: ts, summary: `编排节点 · ${live.flowNode}` },
      { id: `flow-${seq}`, ts, kind: "flow", title: `流程节点 ${live.flowNode}`, status: running ? "running" : "ok" },
    );
  }

  return appendFeed(next, {
    seq,
    ts,
    type: ev.type,
    nodeId: phase === "TOOL_EXECUTING" ? "tools" : phase === "ASSEMBLING" ? "context" : "llm",
    summary: `状态 → ${phase}${live?.output ? ` (${live.output})` : ""}${live?.activity?.label ? ` · ${live.activity.label}` : ""}`,
  });
}

function projectDisplayPartsDelta(
  prev: SessionObserverState,
  ev: { type: string; ops?: unknown },
  seq: number,
  ts: number,
): SessionObserverState {
  let next = prev;
  const ops = Array.isArray(ev.ops) ? (ev.ops as Record<string, unknown>[]) : [];
  for (const op of ops) {
    const opType = String(op.type || "");
    if (opType === "append_text" || opType === "append_thinking") {
      next = pulseEdge(next, "context->llm", ts, opType === "append_thinking" ? "思考流" : "文本流");
      next = pushNodeEvent(next, "llm", {
        status: "active",
        lastActiveAt: ts,
        summary: opType === "append_thinking" ? "深度思考生成中…" : "正文流式输出中…",
      });
    } else if (opType === "append_part" || opType === "replace_part") {
      const part = op.part as Record<string, unknown> | undefined;
      if (part?.type === "tool") {
        const name = String(part.name || "tool");
        const runningTool = Boolean(part.running);
        next = pulseEdge(next, runningTool ? "llm->tools" : "tools->context", ts, runningTool ? name : `${name} 返回`);
        next = pushNodeEvent(
          next,
          "tools",
          { status: runningTool ? "active" : "done", lastActiveAt: ts, summary: runningTool ? `执行 ${name}…` : `${name} 已返回` },
          {
            id: `tool-${String(part.toolCallId || seq)}`,
            ts,
            kind: runningTool ? "tool/call" : "tool/result",
            title: runningTool ? name : `${name} 完成`,
            detail: String((runningTool ? part.arguments : part.content) || "").slice(0, 180) || undefined,
            status: runningTool ? "running" : "ok",
          },
        );
      } else if (part?.type === "hook") {
        const title = String(part.title || part.hookId || "hook");
        next = pushNodeEvent(
          next,
          "context",
          { status: part.running ? "active" : "done", lastActiveAt: ts, summary: title },
          {
            id: `hpart-${String(part.hookId || seq)}-${seq}`,
            ts,
            kind: "hook",
            title,
            detail: typeof part.detail === "string" ? part.detail : undefined,
            durationMs: typeof part.durationMs === "number" ? part.durationMs : undefined,
            status: part.running ? "running" : "ok",
          },
        );
      }
    }
  }
  return { ...next, lastUpdatedAt: ts };
}

function projectInteractionsEvent(
  prev: SessionObserverState,
  ev: { type: string; approvals?: unknown; questions?: unknown },
  seq: number,
  ts: number,
): SessionObserverState {
  const approvals = Array.isArray(ev.approvals) ? (ev.approvals as ToolApprovalInfo[]) : [];
  const questions = Array.isArray(ev.questions) ? (ev.questions as PendingQuestionInfo[]) : [];
  const pending = approvals.length + questions.length;
  let next: SessionObserverState = { ...prev, approvals, questions };
  if (pending > 0) {
    next = pulseEdge(next, "tools->guard", ts, `${pending} 项待确认`);
    next = pushNodeEvent(
      next,
      "guard",
      { status: "waiting", lastActiveAt: ts, summary: `${approvals.length} 审批 · ${questions.length} 提问` },
      {
        id: `inter-${seq}`,
        ts,
        kind: "interaction",
        title: approvals[0] ? `等待审批：${approvals[0].toolName}` : "等待用户回答问题",
        detail: approvals[0]?.displayText || questions[0]?.question,
        status: "warn",
      },
    );
  } else if (next.nodes.guard.status === "waiting") {
    next = pulseEdge(next, "guard->llm", ts, "确认通过");
    next = pushNodeEvent(next, "guard", { status: "done", lastActiveAt: ts, summary: "交互已处理" });
  }
  return appendFeed(next, { seq, ts, type: ev.type, nodeId: "guard", summary: `待交互项：${pending}` });
}
