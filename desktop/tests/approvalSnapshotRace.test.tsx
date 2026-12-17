import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type {
  ChatSession,
  ModelInfo,
  PendingMessageItem,
  SessionSnapshot,
  TodoItemInfo,
  ToolApprovalInfo,
} from "@/api/types";
import { ChatInteractionDock } from "@/features/chat/composer/ChatInteractionDock";
import { dispatchServerEvent } from "@/store/chatServerEvents";
import { resetStreamLifecycle } from "@/store/chatStreamLifecycle";
import { useChatStore } from "@/store/chatStore";

const TEST_MODEL: ModelInfo = {
  id: "m-mock",
  wireId: "mio-mock-chat",
  name: "Mio Mock Chat",
  providerId: "p-mock",
  providerName: "Mock",
  type: "CHAT",
};

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function sendSse(client: MioBackendClient | null, event: Record<string, unknown>, seq = 1) {
  dispatchServerEvent(
    useChatStore.setState,
    useChatStore.getState,
    client,
    { seq, timestampMs: Date.now(), event } as never,
    () => {},
    () => 0,
  );
}

function makeApproval(id: string, sessionId: string, command = "echo hello_mio"): ToolApprovalInfo {
  return {
    id,
    sessionId,
    toolName: "workenv_shell",
    displayText: `执行工作区命令\n$ ${command}`,
  };
}

function makePending(id: string, preview: string): PendingMessageItem {
  return {
    id,
    preview,
    kind: "STEER",
    source: "USER",
    parts: [{ type: "text", content: preview }],
    texts: [preview],
  };
}

afterEach(() => {
  cleanup();
  resetStreamLifecycle();
  useChatStore.getState().resetForNodeSwitch();
});

describe("BUG-0007: watchSession 慢快照与实时 SSE 竞态隔离（全 5 域版本守卫 + 空键裁剪）", () => {
  it("反例（runSendMessage 竞态）：SSE interactions/liveReply/todos/permission 早于 Promise.all 抵达时，迟到 watchSession 绝不抹掉审批卡或回退 rev", async () => {
    useChatStore.setState({
      activeSessionId: null,
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      sessions: [],
      messages: [],
      versions: {},
      generatingSessions: {},
      liveReply: null,
      liveView: null,
      todos: [],
      pendingQueue: [],
      approvalsBySession: {},
      questionsBySession: {},
      pendingApprovals: [],
      pendingQuestions: [],
      sessionPermission: "GUARDED",
      permissionChallengeId: null,
      bannerError: null,
    });

    const listSessionsGate = deferred<ChatSession[]>();
    let capturedReqId = "";

    const fakeClient = {
      updateSelection: vi.fn().mockResolvedValue(undefined),
      sendMessage: vi.fn(async (req: { requestId?: string }) => {
        capturedReqId = req.requestId || "req-shell-1";
        return {
          accepted: true,
          sessionId: "s-shell-1",
          runId: "run-shell-1",
          queued: false,
        };
      }),
      // watchSession 在服务端刚启动、尚未进入 check_and_approve 时拍下旧快照（approvals: []）
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-shell-1",
        running: true,
        live: { runId: "run-shell-1", replyId: capturedReqId, phase: "ASSEMBLING" },
        liveReplyId: capturedReqId,
        liveReplyParts: [],
        liveReplyRev: 0,
        approvals: [],
        questions: [],
        todos: [],
        pending: [],
        permission: { mode: "GUARDED", challengeId: null },
      })),
      listSessions: vi.fn(() => listSessionsGate.promise),
      getTimeline: vi.fn(async () => ({
        messages: [
          {
            id: `user_${capturedReqId}`,
            role: "User" as const,
            parts: [{ type: "text" as const, content: "请运行 echo hello_mio" }],
            createdAt: 1000,
          },
        ],
        versions: {},
      })),
    } as unknown as MioBackendClient;

    const sendPromise = useChatStore.getState().sendMessage(fakeClient, "请运行 echo hello_mio");

    await vi.waitFor(() => {
      expect(useChatStore.getState().activeSessionId).toBe("s-shell-1");
      expect(fakeClient.watchSession).toHaveBeenCalledWith("s-shell-1");
    });

    // 在 Promise.all 尚未结算前，5ms Mock LLM 已返回 workenv_shell 工具调用并经 SSE 推送完整运行态与审批卡
    const liveApproval = makeApproval("apr-1", "s-shell-1", "echo hello_mio");
    const liveTodos: TodoItemInfo[] = [{ text: "执行 echo hello_mio", status: "in_progress", priority: "high" }];

    sendSse(fakeClient, { type: "display_started", sessionId: "s-shell-1", replyId: capturedReqId }, 1);
    sendSse(
      fakeClient,
      {
        type: "display_parts_delta",
        sessionId: "s-shell-1",
        replyId: capturedReqId,
        baseRev: 0,
        rev: 1,
        ops: [
          {
            type: "reset",
            parts: [{ type: "tool", name: "workenv_shell", toolCallId: "tc-1", running: true }],
          },
        ],
      },
      2,
    );
    sendSse(
      fakeClient,
      {
        type: "live_state",
        sessionId: "s-shell-1",
        running: true,
        live: { runId: "run-shell-1", replyId: capturedReqId, phase: "TOOL_EXECUTING" },
      },
      3,
    );
    sendSse(
      fakeClient,
      {
        type: "interactions",
        sessionId: "s-shell-1",
        approvals: [liveApproval],
        questions: [],
      },
      4,
    );
    sendSse(fakeClient, { type: "todo_state", sessionId: "s-shell-1", items: liveTodos }, 5);
    sendSse(
      fakeClient,
      {
        type: "permission_state",
        sessionId: "s-shell-1",
        state: { mode: "FULL", challengeId: null },
      },
      6,
    );

    // 放行 Promise.all（内含旧 watchSession 空 approvals / rev=0 / GUARDED 快照）
    listSessionsGate.resolve([
      {
        id: "s-shell-1",
        title: "请运行 echo hello_mio",
        modelId: TEST_MODEL.id,
        assistantId: "",
        updatedAt: Date.now(),
        pinned: false,
      },
    ]);
    await sendPromise;

    const st = useChatStore.getState();
    expect(st.pendingApprovals).toEqual([liveApproval]);
    expect(st.approvalsBySession["s-shell-1"]).toEqual([liveApproval]);
    expect(st.liveReply?.rev).toBe(1);
    expect(st.liveReply?.parts).toEqual([
      { type: "tool", name: "workenv_shell", toolCallId: "tc-1", running: true },
    ]);
    expect(st.liveView?.phase).toBe("TOOL_EXECUTING");
    expect(st.todos).toEqual(liveTodos);
    expect(st.sessionPermission).toBe("FULL");

    // 验证渲染层无需 F5 刷新即可直接呈现审批卡全要素
    render(
      <ChatInteractionDock
        activeSessionId={st.activeSessionId}
        approvals={st.pendingApprovals}
        questions={st.pendingQuestions}
        onResolveApproval={async () => {}}
        onAnswerQuestion={async () => {}}
      />,
    );
    expect(screen.getByText("允许执行命令？")).toBeInTheDocument();
    expect(screen.getByText("workenv_shell")).toBeInTheDocument();
    expect(screen.getByText(/echo hello_mio/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "允许本次" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "拒绝" })).toBeInTheDocument();
  });

  it("反例（乐观审批 + 并发 watchSession + 空键裁剪）：点击允许本次后绝不被在途 watchSession 复活，且清理空键不伤子代理审批", async () => {
    const parentApr = makeApproval("apr-parent", "s-parent", "echo hello_mio");
    const childApr = makeApproval("apr-child", "s-child", "ls -la");

    const watchGate = deferred<SessionSnapshot>();
    const fakeClient = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      watchSession: vi.fn(() => watchGate.promise),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      resolveApproval: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    const selectPromise = useChatStore.getState().selectSession(fakeClient, "s-parent");
    await vi.waitFor(() => {
      expect(fakeClient.watchSession).toHaveBeenCalledWith("s-parent");
    });

    // watchSession 在途期间收到父会话与子代理审批
    sendSse(fakeClient, { type: "interactions", sessionId: "s-parent", approvals: [parentApr], questions: [] }, 10);
    useChatStore.setState({
      activeSubagents: [
        {
          id: "s-child",
          title: "子代理",
          parentSessionId: "s-parent",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: Date.now(),
          pinned: false,
        },
      ],
    });
    sendSse(fakeClient, { type: "interactions", sessionId: "s-child", approvals: [childApr], questions: [] }, 11);
    expect(useChatStore.getState().pendingApprovals.map((a) => a.id)).toEqual(["apr-parent", "apr-child"]);

    // 用户点击「允许本次」乐观消掉父审批
    await useChatStore.getState().resolveApproval(fakeClient, "apr-parent", true);
    expect(Object.prototype.hasOwnProperty.call(useChatStore.getState().approvalsBySession, "s-parent")).toBe(false);
    expect(useChatStore.getState().approvalsBySession["s-child"]).toEqual([childApr]);
    expect(useChatStore.getState().pendingApprovals).toEqual([childApr]);

    // 迟到的 watchSession 携带旧 approvals=[parentApr] 返回，绝不能复活已消掉的父审批
    watchGate.resolve({
      sessionId: "s-parent",
      running: true,
      approvals: [parentApr],
      questions: [],
    });
    await selectPromise;

    expect(Object.prototype.hasOwnProperty.call(useChatStore.getState().approvalsBySession, "s-parent")).toBe(false);
    expect(useChatStore.getState().approvalsBySession["s-child"]).toEqual([childApr]);
    expect(useChatStore.getState().pendingApprovals).toEqual([childApr]);

    // 反例：resolveApproval 失败前若已有更新鲜 SSE，绝不误回滚旧审批
    sendSse(fakeClient, { type: "interactions", sessionId: "s-parent", approvals: [parentApr], questions: [] }, 12);
    const failGate = deferred<void>();
    const failClient = {
      resolveApproval: vi.fn(() => failGate.promise),
    } as unknown as MioBackendClient;
    const pResolve = useChatStore.getState().resolveApproval(failClient, "apr-parent", false);
    sendSse(fakeClient, { type: "interactions", sessionId: "s-parent", approvals: [], questions: [] }, 13);
    failGate.reject(new Error("网络超时"));
    await pResolve;
    expect(Object.prototype.hasOwnProperty.call(useChatStore.getState().approvalsBySession, "s-parent")).toBe(false);
    expect(useChatStore.getState().bannerError).toContain("网络超时");
  });

  it("反例（终态不复活 + display_parts_delta resync 单调防倒退）：terminal 后迟到快照绝不复活 generatingSessions/liveReply/approvals", async () => {
    const staleApr = makeApproval("apr-dead", "s-term", "echo dead");
    const watchGate = deferred<SessionSnapshot>();
    const fakeClient = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      watchSession: vi.fn(() => watchGate.promise),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      listPendingMessages: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    const selectPromise = useChatStore.getState().selectSession(fakeClient, "s-term");
    await vi.waitFor(() => {
      expect(fakeClient.watchSession).toHaveBeenCalledWith("s-term");
    });

    // 在途期间回合先进入终态
    sendSse(
      fakeClient,
      { type: "terminal", sessionId: "s-term", runId: "run-term", replyId: "rep-term", kind: "CANCELLED" },
      20,
    );

    // 迟到的 watchSession 返回旧 running=true 与旧审批卡
    watchGate.resolve({
      sessionId: "s-term",
      running: true,
      live: { runId: "run-term", replyId: "rep-term", phase: "TOOL_EXECUTING" },
      liveReplyId: "rep-term",
      liveReplyParts: [{ type: "tool", name: "workenv_shell", running: true }],
      liveReplyRev: 2,
      approvals: [staleApr],
    });
    await selectPromise;

    const afterTerm = useChatStore.getState();
    expect(afterTerm.generatingSessions["s-term"]).toBeUndefined();
    expect(afterTerm.liveReply).toBeNull();
    expect(afterTerm.pendingApprovals).toEqual([]);
    expect(Object.prototype.hasOwnProperty.call(afterTerm.approvalsBySession, "s-term")).toBe(false);

    // display_parts_delta resync 反例：resync 在途期间收到更新鲜 reset(rev=6) 与审批卡，旧快照(rev=2, approvals=[]) 不得回退或清空
    const resyncGate = deferred<SessionSnapshot>();
    const resyncClient = {
      watchSession: vi.fn(() => resyncGate.promise),
    } as unknown as MioBackendClient;
    useChatStore.setState({
      activeSessionId: "s-resync",
      generatingSessions: { "s-resync": true },
      liveReply: {
        sessionId: "s-resync",
        replyId: "rep-sync",
        parts: [{ type: "text", content: "开头" }],
        rev: 1,
        startedAt: 1000,
      },
      approvalsBySession: {},
      pendingApprovals: [],
    });

    // baseRev=4 跳号触发 watchSession 自愈
    sendSse(
      resyncClient,
      {
        type: "display_parts_delta",
        sessionId: "s-resync",
        replyId: "rep-sync",
        baseRev: 4,
        rev: 5,
        ops: [{ type: "append_text", index: 0, delta: "跳号片段" }],
      },
      30,
    );
    expect(resyncClient.watchSession).toHaveBeenCalledWith("s-resync");

    // resync 在途期间 SSE 推送了更新的 reset(rev=6) 和审批卡
    const freshApr = makeApproval("apr-fresh", "s-resync", "echo fresh");
    sendSse(
      resyncClient,
      {
        type: "display_parts_delta",
        sessionId: "s-resync",
        replyId: "rep-sync",
        baseRev: 5,
        rev: 6,
        ops: [{ type: "reset", parts: [{ type: "text", content: "最新第6版" }] }],
      },
      31,
    );
    sendSse(
      resyncClient,
      { type: "interactions", sessionId: "s-resync", approvals: [freshApr], questions: [] },
      32,
    );

    resyncGate.resolve({
      sessionId: "s-resync",
      running: true,
      live: { runId: "run-sync", replyId: "rep-sync", phase: "STREAMING" },
      liveReplyId: "rep-sync",
      liveReplyParts: [{ type: "text", content: "过期第2版" }],
      liveReplyRev: 2,
      approvals: [],
    });
    await Promise.resolve();
    await Promise.resolve();

    expect(useChatStore.getState().liveReply?.rev).toBe(6);
    expect(useChatStore.getState().liveReply?.parts).toEqual([{ type: "text", content: "最新第6版" }]);
    expect(useChatStore.getState().pendingApprovals).toEqual([freshApr]);
  });

  it("正例边界（F5 刷新水合 + 无冲突 delta 自愈 + 空父审批键裁剪保留子代理）：无竞态 watchSession 准确水合全部 5 域", async () => {
    const hydratedApr = makeApproval("apr-f5", "s-f5", "echo hello_mio");
    const hydratedTodos: TodoItemInfo[] = [{ text: "确认命令", status: "pending", priority: "medium" }];
    const hydratedPending = [makePending("p-1", "后续插话")];

    const reloadClient = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-f5",
        running: true,
        live: { runId: "run-f5", replyId: "rep-f5", phase: "TOOL_EXECUTING" },
        liveReplyId: "rep-f5",
        liveReplyParts: [{ type: "tool", name: "workenv_shell", toolCallId: "tc-f5", running: true }],
        liveReplyRev: 3,
        approvals: [hydratedApr],
        questions: [],
        todos: hydratedTodos,
        pending: hydratedPending,
        permission: { mode: "GUARDED", challengeId: null },
      })),
    } as unknown as MioBackendClient;

    await useChatStore.getState().selectSession(reloadClient, "s-f5");
    const st = useChatStore.getState();
    expect(st.generatingSessions["s-f5"]).toBe(true);
    expect(st.liveReply?.rev).toBe(3);
    expect(st.pendingApprovals).toEqual([hydratedApr]);
    expect(st.todos).toEqual(hydratedTodos);
    expect(st.pendingQueue).toEqual(hydratedPending);
    expect(st.sessionPermission).toBe("GUARDED");
    expect(Object.prototype.hasOwnProperty.call(st.questionsBySession, "s-f5")).toBe(false);

    // 无冲突 delta 跳号自愈：rev=3 -> 收到 baseRev=5/rev=6 触发 watchSession 返回 rev=5，后续 rev=6 正常单调续接
    const resyncOkClient = {
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-f5",
        running: true,
        live: { runId: "run-f5", replyId: "rep-f5", phase: "STREAMING" },
        liveReplyId: "rep-f5",
        liveReplyParts: [{ type: "text", content: "已同步到第5版" }],
        liveReplyRev: 5,
        approvals: [],
        questions: [],
      })),
    } as unknown as MioBackendClient;

    // 先挂一条子代理审批，验证父会话 watchSession 返回 approvals=[] 时删空父键但不清子代理键
    const subApr = makeApproval("apr-sub-keep", "s-sub-1", "pwd");
    useChatStore.setState({
      activeSubagents: [
        {
          id: "s-sub-1",
          title: "后台子代理",
          parentSessionId: "s-f5",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: Date.now(),
          pinned: false,
        },
      ],
      approvalsBySession: { "s-f5": [hydratedApr], "s-sub-1": [subApr] },
      pendingApprovals: [hydratedApr, subApr],
    });

    sendSse(
      resyncOkClient,
      {
        type: "display_parts_delta",
        sessionId: "s-f5",
        replyId: "rep-f5",
        baseRev: 5,
        rev: 6,
        ops: [{ type: "append_text", index: 0, delta: "！" }],
      },
      40,
    );
    await vi.waitFor(() => {
      expect(useChatStore.getState().liveReply?.rev).toBe(5);
    });
    expect(useChatStore.getState().liveReply?.parts).toEqual([{ type: "text", content: "已同步到第5版" }]);
    expect(Object.prototype.hasOwnProperty.call(useChatStore.getState().approvalsBySession, "s-f5")).toBe(false);
    expect(useChatStore.getState().approvalsBySession["s-sub-1"]).toEqual([subApr]);
    expect(useChatStore.getState().pendingApprovals).toEqual([subApr]);

    // 紧接着续接 rev 5 -> 6 单调递增
    sendSse(
      resyncOkClient,
      {
        type: "display_parts_delta",
        sessionId: "s-f5",
        replyId: "rep-f5",
        baseRev: 5,
        rev: 6,
        ops: [{ type: "append_text", index: 0, delta: "！" }],
      },
      41,
    );
    expect(useChatStore.getState().liveReply?.rev).toBe(6);
    expect(useChatStore.getState().liveReply?.parts).toEqual([{ type: "text", content: "已同步到第5版！" }]);
  });
});
