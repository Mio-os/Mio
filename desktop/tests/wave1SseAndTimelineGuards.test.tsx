import { cleanup } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession, SessionSnapshot, ToolApprovalInfo } from "@/api/types";
import { isTrackedInteractionSession } from "@/store/chatEventHelpers";
import { resetChatServerEventState } from "@/store/chatServerEvents";
import { applySnapshotPatch } from "@/store/chatSnapshotSync";
import {
  bumpSessionDomain,
  captureSessionDomainVersions,
  markReplyTerminated,
  resetStreamLifecycle,
} from "@/store/chatStreamLifecycle";
import { resolveBannerRetryMessageId, useChatStore } from "@/store/chatStore";
import { mergeCommittedMessage } from "@/store/chatTimelineMerge";

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makeMsg(
  id: string,
  role: "User" | "Assistant",
  text: string,
  slotOrder = 0,
): ChatMessage {
  return {
    id,
    role,
    parts: [{ type: "text", content: text }],
    slotOrder,
    versionIndex: 0,
    isSelected: true,
    source: "user",
    createdAt: slotOrder || 1000,
  };
}

function makeSummaryMsg(id: string, foldedFromId: string, foldedToId: string, slotOrder: number): ChatMessage {
  return {
    id,
    role: "Assistant",
    parts: [{ type: "summary", content: "阶段摘要", foldedFromId, foldedToId, createdAt: 1500 }],
    slotOrder,
    versionIndex: 0,
    isSelected: true,
    source: "user",
    createdAt: 1500,
  };
}

function makeApproval(id: string, sessionId: string): ToolApprovalInfo {
  return {
    id,
    sessionId,
    toolName: "workenv_shell",
    displayText: `run ${id}`,
  };
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  resetStreamLifecycle();
  resetChatServerEventState();
  useChatStore.getState().resetForNodeSwitch();
});

describe("Wave 1 Cluster 2 [P0]: mid-timeline summary SSE ordering & retry button integrity", () => {
  it("反例：mergeCommittedMessage 按单调 slotOrder 或 foldedToId 插入中段摘要，绝不盲追加到尾部破坏重试按钮", () => {
    const u1 = makeMsg("u1", "User", "turn1", 1000);
    const a1 = makeMsg("a1", "Assistant", "ans1", 2000);
    const u2 = makeMsg("u2", "User", "turn2", 3000);
    const a2 = makeMsg("a2", "Assistant", "ans2", 4000);
    const summaryBySlot = makeSummaryMsg("sum-1", "u1", "a1", 2500);

    const res1 = mergeCommittedMessage([u1, a1, u2, a2], {}, summaryBySlot);
    expect(res1.messages.map((m) => m.id)).toEqual(["u1", "a1", "sum-1", "u2", "a2"]);

    // 重试按钮必须仍锁定真实尾部 a2（而非被摘要顶掉而失效）
    const retryTarget = resolveBannerRetryMessageId({
      connected: true,
      hasClient: true,
      activeSessionId: "s1",
      bannerError: "rate limited",
      bannerErrorRetry: { sessionId: "s1", error: "rate limited" },
      isGenerating: false,
      messages: res1.messages,
    });
    expect(retryTarget).toBe("a2");

    // DB slot_order 重排（例如 sum slotOrder > 旧缓存末尾，但 foldedToId 指向 a1）仍精准落位
    const rebalancedSummary = makeSummaryMsg("sum-2", "u1", "a1", 9999);
    const res2 = mergeCommittedMessage([u1, a1, u2, a2], {}, rebalancedSummary);
    expect(res2.messages.map((m) => m.id)).toEqual(["u1", "a1", "sum-2", "u2", "a2"]);
  });

  it("正反例：SSE invalidate(messages) 推送摘要时有 client 走全量 getTimeline 校准顺序；普通尾部消息正常追加", async () => {
    const u1 = makeMsg("u1", "User", "q1", 1000);
    const a1 = makeMsg("a1", "Assistant", "a1", 2000);
    const u2 = makeMsg("u2", "User", "q2", 3000);
    const sum = makeSummaryMsg("sum-sse", "u1", "a1", 2500);

    useChatStore.setState({
      activeSessionId: "s-sum",
      messages: [u1, a1, u2],
      versions: { u1: ["u1"], a1: ["a1"], u2: ["u2"] },
    });

    const client = {
      getTimeline: vi.fn().mockResolvedValue({
        messages: [u1, a1, sum, u2],
        versions: { u1: ["u1"], a1: ["a1"], "sum-sse": ["sum-sse"], u2: ["u2"] },
      }),
    } as unknown as MioBackendClient;

    useChatStore.getState().handleServerEvent(
      client,
      {
        seq: 1,
        timestampMs: 1,
        event: { type: "invalidate", scope: "messages", id: "s-sum", message: sum },
      } as never,
      () => {},
    );

    await vi.waitFor(() => {
      expect(client.getTimeline).toHaveBeenCalledWith("s-sum");
      expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1", "a1", "sum-sse", "u2"]);
    });

    // 正例：后续普通尾部助手消息直接合并追加，不额外触发全量 getTimeline
    const a2 = makeMsg("a2", "Assistant", "reply2", 4000);
    useChatStore.getState().handleServerEvent(
      client,
      {
        seq: 2,
        timestampMs: 2,
        event: { type: "invalidate", scope: "messages", id: "s-sum", message: a2 },
      } as never,
      () => {},
    );
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1", "a1", "sum-sse", "u2", "a2"]);
    expect(client.getTimeline).toHaveBeenCalledTimes(1);
  });
});

describe("Wave 1 Cluster 3 [P1]: watchSession dedupe, live_state fallback, reconcile seq, workspace guard, tracked interactions", () => {
  it("反例：baseRev 断档连发 20 帧只触发 1 次在途 watchSession，且 epoch 切换自动解除去重锁", async () => {
    const watchGate = deferred<SessionSnapshot>();
    const client = {
      watchSession: vi.fn(() => watchGate.promise),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: "s-storm",
      generatingSessions: { "s-storm": true },
      liveReply: { sessionId: "s-storm", replyId: "r1", parts: [{ type: "text", content: "a" }], rev: 1, startedAt: 100 },
    });

    for (let i = 0; i < 20; i++) {
      useChatStore.getState().handleServerEvent(
        client,
        {
          seq: i + 1,
          timestampMs: i + 1,
          event: {
            type: "display_parts_delta",
            sessionId: "s-storm",
            replyId: "r1",
            baseRev: 5 + i,
            rev: 6 + i,
            ops: [{ type: "append_text", index: 0, delta: "x" }],
          },
        } as never,
        () => {},
      );
    }
    expect(client.watchSession).toHaveBeenCalledTimes(1);

    // 切节点（resetForNodeSwitch）必须清空在途去重集合，允许新节点同名会话正常自愈
    useChatStore.getState().resetForNodeSwitch();
    useChatStore.setState({
      activeSessionId: "s-storm",
      generatingSessions: { "s-storm": true },
      liveReply: { sessionId: "s-storm", replyId: "r2", parts: [{ type: "text", content: "b" }], rev: 1, startedAt: 200 },
    });
    const client2 = {
      watchSession: vi.fn().mockResolvedValue({
        sessionId: "s-storm",
        running: true,
        liveReplyId: "r2",
        liveReplyParts: [{ type: "text", content: "b-synced" }],
        liveReplyRev: 4,
      }),
    } as unknown as MioBackendClient;

    useChatStore.getState().handleServerEvent(
      client2,
      {
        seq: 1,
        timestampMs: 1,
        event: {
          type: "display_parts_delta",
          sessionId: "s-storm",
          replyId: "r2",
          baseRev: 4,
          rev: 5,
          ops: [{ type: "append_text", index: 0, delta: "!" }],
        },
      } as never,
      () => {},
    );
    expect(client2.watchSession).toHaveBeenCalledTimes(1);
    watchGate.resolve({ sessionId: "s-storm", running: true });
    await vi.waitFor(() => {
      expect(useChatStore.getState().liveReply?.rev).toBe(4);
    });
  });

  it("正反例：live_state 推进 liveState 后，applySnapshotPatch 仍允许同 replyId 单调向前推进，绝不倒退或跨 replyId 覆盖", () => {
    const sid = "s-live-fallback";
    const domainVersions = captureSessionDomainVersions(sid);
    // 模拟 watchSession 在途期间收到 live_state 推进了 liveState 版本号
    bumpSessionDomain(sid, "liveState");

    const baseState = {
      ...useChatStore.getState(),
      activeSessionId: sid,
      generatingSessions: { [sid]: true },
      liveReply: {
        sessionId: sid,
        replyId: "rep-1",
        parts: [{ type: "text" as const, content: "old" }],
        rev: 2,
        startedAt: 12345,
        replacingMessageId: "m-orig",
      },
    };

    // 正例：同 replyId 且 snap.liveReplyRev (5) > prev.liveReply.rev (2) -> 正常推进解除冻结
    const pForward = applySnapshotPatch(
      baseState,
      sid,
      {
        sessionId: sid,
        running: true,
        liveReplyId: "rep-1",
        liveReplyParts: [{ type: "text", content: "advanced-5" }],
        liveReplyRev: 5,
      } as SessionSnapshot,
      { domainVersions },
    );
    expect(pForward.liveReply?.rev).toBe(5);
    expect(pForward.liveReply?.parts).toEqual([{ type: "text", content: "advanced-5" }]);
    expect(pForward.liveReply?.startedAt).toBe(12345);
    expect(pForward.liveReply?.replacingMessageId).toBe("m-orig");

    // 反例 1：旧快照 rev (1) <= prev.rev (2) 绝不倒退
    const pBackward = applySnapshotPatch(
      baseState,
      sid,
      {
        sessionId: sid,
        running: true,
        liveReplyId: "rep-1",
        liveReplyParts: [{ type: "text", content: "stale-1" }],
        liveReplyRev: 1,
      } as SessionSnapshot,
      { domainVersions },
    );
    expect(pBackward.liveReply).toBeUndefined();

    // 反例 2：不同 replyId 绝不覆写
    const pDiffReply = applySnapshotPatch(
      baseState,
      sid,
      {
        sessionId: sid,
        running: true,
        liveReplyId: "rep-other",
        liveReplyParts: [{ type: "text", content: "other" }],
        liveReplyRev: 9,
      } as SessionSnapshot,
      { domainVersions },
    );
    expect(pDiffReply.liveReply).toBeUndefined();

    // 反例 3：已终结 replyId 绝不复活
    markReplyTerminated(sid, "rep-1");
    const pTerm = applySnapshotPatch(
      baseState,
      sid,
      {
        sessionId: sid,
        running: true,
        liveReplyId: "rep-1",
        liveReplyParts: [{ type: "text", content: "zombie" }],
        liveReplyRev: 10,
      } as SessionSnapshot,
      { domainVersions },
    );
    expect(pTerm.liveReply).toBeUndefined();
  });

  it("反例：reconcileOptimisticIfNeeded 在途期间有新 SSE 落库或乐观消息已清除时，绝不擦除新消息", async () => {
    const tlGate = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const client = {
      getTimeline: vi.fn(() => tlGate.promise),
      listPendingMessages: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    const optUser = makeMsg("optimistic-1", "User", "hi", 0);
    useChatStore.setState({
      activeSessionId: "s-rec",
      messages: [optUser],
      versions: {},
    });

    // display_ended 触发 reconcileOptimisticIfNeeded（发出慢 getTimeline）
    useChatStore.getState().handleServerEvent(
      client,
      { seq: 1, timestampMs: 1, event: { type: "display_ended", sessionId: "s-rec", replyId: "r1" } } as never,
      () => {},
    );
    expect(client.getTimeline).toHaveBeenCalledTimes(1);

    // 在慢 getTimeline 返回前，SSE 推送真实用户消息和助手回复（清掉了 optimistic-1 并推进 timelineFetchSeq）
    const realUser = makeMsg("u-real", "User", "hi", 1000);
    const realReply = makeMsg("a-real", "Assistant", "fresh reply", 2000);
    useChatStore.getState().handleServerEvent(
      client,
      { seq: 2, timestampMs: 2, event: { type: "invalidate", scope: "messages", id: "s-rec", message: realUser } } as never,
      () => {},
    );
    useChatStore.getState().handleServerEvent(
      client,
      { seq: 3, timestampMs: 3, event: { type: "invalidate", scope: "messages", id: "s-rec", message: realReply } } as never,
      () => {},
    );

    // 慢 getTimeline 只含旧列表（缺少 a-real）-> 必须被 seq 守卫和无 optimistic 守卫双拦截
    tlGate.resolve({ messages: [realUser], versions: { "u-real": ["u-real"] } });
    await Promise.resolve();
    await Promise.resolve();
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u-real", "a-real"]);

    // 反例 2：即使没有新 SSE 推进 seq，但期间 s.messages 已无 optimistic-*（如 runSendMessage 已对账），set 内部仍必须放弃覆写
    const tlGate2 = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const client2 = {
      getTimeline: vi.fn(() => tlGate2.promise),
      listPendingMessages: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;
    useChatStore.setState({
      activeSessionId: "s-rec2",
      messages: [makeMsg("optimistic-2", "User", "hi2", 0)],
      versions: {},
    });
    useChatStore.getState().handleServerEvent(
      client2,
      { seq: 4, timestampMs: 4, event: { type: "display_ended", sessionId: "s-rec2", replyId: "r2" } } as never,
      () => {},
    );
    const alreadyReconciled = [makeMsg("u2", "User", "hi2", 1000), makeMsg("a2", "Assistant", "ok", 2000)];
    useChatStore.setState({ messages: alreadyReconciled });
    tlGate2.resolve({ messages: [makeMsg("u2", "User", "hi2", 1000)], versions: {} });
    await Promise.resolve();
    await Promise.resolve();
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u2", "a2"]);
  });

  it("反例：INVALIDATE_DISPATCH.workspace 不回写已删工作区配置，且异常通过 console.warn 留痕", async () => {
    const cfgGate = deferred<{ effective: Record<string, unknown>; overrides: Record<string, unknown> }>();
    const warnSpy = vi.spyOn(console, "warn").mockImplementation(() => {});
    const client = {
      listWorkspaces: vi.fn().mockResolvedValue([
        { id: "ws-keep", name: "Keep", path: "/keep", avatar: "", createdAt: 1, updatedAt: 1 },
        { id: "ws-temp", name: "Temp", path: "/temp", avatar: "", createdAt: 2, updatedAt: 2 },
      ]),
      getWorkspaceConfig: vi.fn(() => cfgGate.promise),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeWorkspaceId: "ws-keep",
      workspaces: [{ id: "ws-keep", name: "Keep", path: "/keep", avatar: "", createdAt: 1, updatedAt: 1 }],
    });

    useChatStore.getState().handleServerEvent(
      client,
      { seq: 1, timestampMs: 1, event: { type: "invalidate", scope: "workspace", id: "ws-temp" } } as never,
      () => {},
    );
    await vi.waitFor(() => {
      expect(client.getWorkspaceConfig).toHaveBeenCalledWith("ws-temp");
    });

    // 在 getWorkspaceConfig 返回前，ws-temp 已被删除
    useChatStore.setState({
      workspaces: [{ id: "ws-keep", name: "Keep", path: "/keep", avatar: "", createdAt: 1, updatedAt: 1 }],
    });
    cfgGate.resolve({ effective: { workspaceId: "ws-temp", localTools: ["browser"] }, overrides: {} });
    await Promise.resolve();
    await Promise.resolve();
    expect(useChatStore.getState().workspaceConfigs["ws-temp"]).toBeUndefined();

    // 验证 listWorkspaces 失败时通过 console.warn 诊断记录
    const failClient = {
      listWorkspaces: vi.fn().mockRejectedValue(new Error("ws-500")),
    } as unknown as MioBackendClient;
    useChatStore.getState().handleServerEvent(
      failClient,
      { seq: 2, timestampMs: 2, event: { type: "invalidate", scope: "workspace" } } as never,
      () => {},
    );
    await vi.waitFor(() => {
      expect(warnSpy).toHaveBeenCalled();
    });
  });

  it("正反例：isTrackedInteractionSession 严格拒接无关后台/自动化子代理审批，仅在 listSubagentSessions 核验为真实子代理后放行", async () => {
    const childSub: ChatSession = {
      id: "sub-real-child",
      title: "Real Child",
      assistantId: "",
      parentSessionId: "s-main",
      updatedAt: 1,
      createdAt: 1,
      pinned: false,
      sessionType: "SUBAGENT",
      depth: 1,
      dispatchedByAutomation: false,
    };
    const otherMain: ChatSession = {
      id: "s-other-main",
      title: "Other Main",
      assistantId: "",
      updatedAt: 1,
      createdAt: 1,
      pinned: false,
      sessionType: "MAIN",
      depth: 0,
      dispatchedByAutomation: false,
    };

    useChatStore.setState({
      activeSessionId: "s-main",
      generatingSessions: { "s-main": true },
      sessions: [
        { id: "s-main", title: "Main", assistantId: "", updatedAt: 1, createdAt: 1, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false },
        otherMain,
      ],
      activeSubagents: [],
    });

    // 静态判定：未知 sid 绝不放行
    expect(isTrackedInteractionSession(useChatStore.getState(), "auto-unrelated-999")).toBe(false);
    expect(isTrackedInteractionSession(useChatStore.getState(), "s-other-main")).toBe(false);
    expect(isTrackedInteractionSession(useChatStore.getState(), "s-main")).toBe(true);

    // 反例 1：无关后台自动化子代理推送审批 -> 核验后不在 activeSubagents -> 绝不污染当前会话审批槽
    const verifyUnrelatedClient = {
      listSubagentSessions: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;
    useChatStore.getState().handleServerEvent(
      verifyUnrelatedClient,
      {
        seq: 10,
        timestampMs: 10,
        event: {
          type: "interactions",
          sessionId: "auto-unrelated-999",
          approvals: [makeApproval("apr-auto", "auto-unrelated-999")],
          questions: [],
        },
      } as never,
      () => {},
    );
    expect(useChatStore.getState().pendingApprovals).toEqual([]);
    await vi.waitFor(() => {
      expect(verifyUnrelatedClient.listSubagentSessions).toHaveBeenCalledWith("s-main");
    });
    expect(useChatStore.getState().pendingApprovals).toEqual([]);

    // 正例：真实新派生的子代理推送审批 -> 刷新 activeSubagents 核验通过后立即呈现
    const verifyChildClient = {
      listSubagentSessions: vi.fn().mockResolvedValue([childSub]),
    } as unknown as MioBackendClient;
    const childApr = makeApproval("apr-child", "sub-real-child");
    useChatStore.getState().handleServerEvent(
      verifyChildClient,
      {
        seq: 11,
        timestampMs: 11,
        event: {
          type: "interactions",
          sessionId: "sub-real-child",
          approvals: [childApr],
          questions: [],
        },
      } as never,
      () => {},
    );
    await vi.waitFor(() => {
      expect(useChatStore.getState().pendingApprovals).toEqual([childApr]);
    });
  });
});
