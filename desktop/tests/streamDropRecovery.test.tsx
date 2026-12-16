import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession, ModelInfo, SessionSnapshot } from "@/api/types";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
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

afterEach(() => {
  cleanup();
  resetStreamLifecycle();
  useChatStore.getState().resetForNodeSwitch();
});

describe("BUG-0001: drop_mid_stream 流式防卡死、快失败不丢横幅、次轮正常流式与停止键恢复", () => {
  it("反例：watchSession 在 drop_mid_stream 前抓到旧 running=true 快照且 initialTl 偏旧，绝不回滚生成态或抹掉已中断半成品", async () => {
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
      liveStats: null,
      bannerError: null,
    });

    const listSessionsGate = deferred<ChatSession[]>();
    let capturedRequestId = "";

    const sessionMeta: ChatSession = {
      id: "s-drop-1",
      title: "Test drop_mid_stream fault",
      modelId: TEST_MODEL.id,
      assistantId: "",
      updatedAt: Date.now(),
      pinned: false,
    };
    const persistedUser: ChatMessage = {
      id: "user_placeholder",
      role: "User",
      parts: [{ type: "text", content: "Test drop_mid_stream fault" }],
      createdAt: 1000,
    };
    const persistedPartial: ChatMessage = {
      id: "reply-partial-1",
      role: "Assistant",
      modelId: TEST_MODEL.id,
      parts: [{ type: "text", content: "[Mio-Mock 回复] 已收到测试消息：Te" }],
      createdAt: 1001,
      stats: { requestCount: 1, modelTimeMs: 120, interrupted: true },
    };

    let timelineCalls = 0;
    const fakeClient = {
      updateSelection: vi.fn().mockResolvedValue(undefined),
      sendMessage: vi.fn(async (req: { requestId?: string }) => {
        capturedRequestId = req.requestId || "req-drop";
        persistedUser.id = `user_${capturedRequestId}`;
        persistedPartial.id = capturedRequestId;
        return {
          accepted: true,
          sessionId: "s-drop-1",
          runId: "run-drop-1",
          queued: false,
        };
      }),
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-drop-1",
        running: true,
        live: {
          runId: "run-drop-1",
          replyId: capturedRequestId,
          phase: "STREAMING",
        },
        liveReplyId: capturedRequestId,
        liveReplyParts: [{ type: "text", content: "[Mio-Mock 回复] 已收到测试消息：Te" }],
        liveReplyRev: 1,
      })),
      listSessions: vi.fn(() => listSessionsGate.promise),
      getTimeline: vi.fn(async () => {
        timelineCalls += 1;
        if (timelineCalls === 1) {
          return {
            messages: [persistedUser],
            versions: { [persistedUser.id]: [persistedUser.id] },
          };
        }
        return {
          messages: [persistedUser, persistedPartial],
          versions: {
            [persistedUser.id]: [persistedUser.id],
            [persistedPartial.id]: [persistedPartial.id],
          },
        };
      }),
    } as unknown as MioBackendClient;

    const sendPromise = useChatStore
      .getState()
      .sendMessage(fakeClient, "Test drop_mid_stream fault");

    // 等到 sendMessage 已落盘 activeSessionId 且 watchSession / listSessions 已发出
    await vi.waitFor(() => {
      expect(useChatStore.getState().activeSessionId).toBe("s-drop-1");
      expect(fakeClient.watchSession).toHaveBeenCalledTimes(1);
    });

    // 在 Promise.all 尚未返回前，后端推送 drop_mid_stream 整套终态事件
    sendSse(fakeClient, {
      type: "invalidate",
      scope: "messages",
      id: "s-drop-1",
      message: persistedUser,
    }, 1);
    sendSse(fakeClient, {
      type: "invalidate",
      scope: "messages",
      id: "s-drop-1",
      replyId: capturedRequestId,
      message: persistedPartial,
      versions: [persistedPartial.id],
    }, 2);
    sendSse(fakeClient, {
      type: "live_state",
      sessionId: "s-drop-1",
      running: false,
      live: null,
    }, 3);
    sendSse(fakeClient, {
      type: "display_failed",
      sessionId: "s-drop-1",
      runId: "run-drop-1",
      message: "连接提前断开，未收到生成结束标记",
    }, 4);
    sendSse(fakeClient, {
      type: "display_ended",
      sessionId: "s-drop-1",
      replyId: capturedRequestId,
    }, 5);
    sendSse(fakeClient, {
      type: "terminal",
      sessionId: "s-drop-1",
      runId: "run-drop-1",
      replyId: capturedRequestId,
      kind: "FAILED",
      message: "连接提前断开，未收到生成结束标记",
    }, 6);

    // 放行迟到的 Promise.all（内含旧 running=true 快照与不含助手回复的旧 initialTl）
    listSessionsGate.resolve([sessionMeta]);
    await sendPromise;

    const st = useChatStore.getState();
    expect(st.bannerError).toBe("连接提前断开，未收到生成结束标记");
    expect(st.generatingSessions["s-drop-1"]).toBeUndefined();
    expect(st.liveReply).toBeNull();
    expect(st.liveView).toBeNull();
    expect(st.liveStats).toBeNull();
    expect(st.activeRunId).toBeNull();
    expect(st.messages.map((m) => m.role)).toEqual(["User", "Assistant"]);
    expect(st.messages[1].stats?.interrupted).toBe(true);

    // 同步核验 UI 空闲 DOM 不变量（无转圈/占位、有已中断与操作栏、输入框回退发送态、侧边栏无运行绿点）
    const isBusy = Boolean(st.generatingSessions["s-drop-1"]);
    const { container } = render(
      <div>
        <ChatSidebar
          workspaces={[]}
          activeWorkspaceId={null}
          sessions={st.sessions}
          activeSessionId={st.activeSessionId}
          activePage="chat"
          generatingSessions={st.generatingSessions}
          connected
          onSelectWorkspace={() => {}}
          onCreateWorkspace={async () => null}
          onRenameWorkspace={() => {}}
          onDeleteWorkspace={() => {}}
          onSelectSession={() => {}}
          onRenameSession={() => {}}
          onTogglePin={() => {}}
          onDeleteSession={() => {}}
        />
        <MessageTimeline
          sessionId={st.activeSessionId}
          messages={st.messages}
          models={st.models}
          selectedModelId={st.selectedModelId}
          versions={st.versions}
          liveReply={st.liveReply}
          liveStats={st.liveStats}
          liveView={st.liveView}
          sessionBusy={isBusy}
          loading={false}
          autoFollow
          onRegenerate={() => {}}
          onEditMessage={async () => true}
          onResetAfter={() => {}}
          onUnfoldSummary={() => {}}
          onDelete={() => {}}
          onSelectVersion={() => {}}
          onA2uiAction={() => {}}
        />
        <ComposerBar
          activeSessionId={st.activeSessionId}
          models={st.models}
          selectedModelId={st.selectedModelId}
          generating={isBusy}
          liveView={st.liveView}
          disabled={false}
          onSelectModel={() => {}}
          onSend={async () => {}}
          onStop={async () => {}}
        />
      </div>,
    );

    expect(container.querySelector('[data-streaming-footer-placeholder="true"]')).toBeNull();
    expect(screen.queryByText("正在输出…")).not.toBeInTheDocument();
    expect(screen.queryByText("等待模型响应…")).not.toBeInTheDocument();
    expect(screen.getByText(/已中断/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "复制正文" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "重新生成" })).toBeInTheDocument();
    expect(screen.getByPlaceholderText("输入消息…（支持粘贴图片）")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "发送" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "停止" })).not.toBeInTheDocument();
    expect(screen.queryByLabelText("运行中")).not.toBeInTheDocument();
  });

  it("反例：新建会话 activeSessionId=null 时 SSE 在 sendMessage 响应返回前即落败，仍完整呈现错误横幅与已中断回复", async () => {
    useChatStore.setState({
      activeSessionId: null,
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      sessions: [],
      messages: [],
      versions: {},
      generatingSessions: {},
      bannerError: null,
    });

    const sendGate = deferred<{
      accepted: boolean;
      sessionId: string;
      runId: string;
      queued: boolean;
    }>();
    let capturedReqId = "";

    const fakeClient = {
      updateSelection: vi.fn().mockResolvedValue(undefined),
      sendMessage: vi.fn((req: { requestId?: string }) => {
        capturedReqId = req.requestId || "req-fast";
        return sendGate.promise;
      }),
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-fast",
        running: true,
        live: null,
      })),
      listSessions: vi.fn().mockResolvedValue([
        {
          id: "s-fast",
          title: "Fast drop",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: Date.now(),
          pinned: false,
        },
      ]),
      getTimeline: vi.fn(async () => ({
        messages: [
          {
            id: `user_${capturedReqId}`,
            role: "User" as const,
            parts: [{ type: "text" as const, content: "Fast drop" }],
            createdAt: 2000,
          },
          {
            id: capturedReqId,
            role: "Assistant" as const,
            modelId: TEST_MODEL.id,
            parts: [{ type: "text" as const, content: "半截回复" }],
            createdAt: 2001,
            stats: { requestCount: 1, modelTimeMs: 40, interrupted: true },
          },
        ],
        versions: {},
      })),
    } as unknown as MioBackendClient;

    const sendPromise = useChatStore.getState().sendMessage(fakeClient, "Fast drop");
    await vi.waitFor(() => {
      expect(fakeClient.sendMessage).toHaveBeenCalledTimes(1);
    });

    // 在 POST /sessions/send 尚未返回前（activeSessionId 仍为 null），SSE 已发完终态失败
    sendSse(fakeClient, {
      type: "display_started",
      sessionId: "s-fast",
      replyId: capturedReqId,
    }, 10);
    sendSse(fakeClient, {
      type: "display_failed",
      sessionId: "s-fast",
      runId: "run-fast-1",
      message: "连接提前断开，未收到生成结束标记",
    }, 11);
    sendSse(fakeClient, {
      type: "display_ended",
      sessionId: "s-fast",
      replyId: capturedReqId,
    }, 12);
    sendSse(fakeClient, {
      type: "terminal",
      sessionId: "s-fast",
      runId: "run-fast-1",
      replyId: capturedReqId,
      kind: "FAILED",
      message: "连接提前断开，未收到生成结束标记",
    }, 13);

    sendGate.resolve({
      accepted: true,
      sessionId: "s-fast",
      runId: "run-fast-1",
      queued: false,
    });
    await sendPromise;

    const st = useChatStore.getState();
    expect(st.activeSessionId).toBe("s-fast");
    expect(st.bannerError).toBe("连接提前断开，未收到生成结束标记");
    expect(st.generatingSessions["__new__"]).toBeUndefined();
    expect(st.generatingSessions["s-fast"]).toBeUndefined();
    expect(st.liveReply).toBeNull();
    expect(st.liveView).toBeNull();
    expect(st.activeRunId).toBeNull();
    expect(st.messages).toHaveLength(2);
    expect(st.messages[1].stats?.interrupted).toBe(true);
  });

  it("正例边界：同会话经历 drop_mid_stream 后再发第二轮消息可正常流式完成，且迟到旧 run 事件不会干扰新回合", async () => {
    useChatStore.setState({
      activeSessionId: "s-reuse",
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      sessions: [
        {
          id: "s-reuse",
          title: "Reuse Session",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: Date.now(),
          pinned: false,
        },
      ],
      messages: [],
      versions: {},
      generatingSessions: {},
      bannerError: null,
    });

    // 第一轮失败终结
    sendSse(null, {
      type: "display_failed",
      sessionId: "s-reuse",
      runId: "run-1-failed",
      message: "连接提前断开，未收到生成结束标记",
    }, 1);
    sendSse(null, {
      type: "terminal",
      sessionId: "s-reuse",
      runId: "run-1-failed",
      replyId: "reply-1-failed",
      kind: "FAILED",
    }, 2);

    // 迟到的旧 run LiveState(running=true) 与旧 reply delta 必须被拒绝
    sendSse(null, {
      type: "live_state",
      sessionId: "s-reuse",
      running: true,
      live: { runId: "run-1-failed", replyId: "reply-1-failed", phase: "STREAMING" },
    }, 3);
    sendSse(null, {
      type: "display_parts_delta",
      sessionId: "s-reuse",
      replyId: "reply-1-failed",
      rev: 2,
      ops: [{ type: "append_text", index: 0, delta: "stale" }],
    }, 4);
    expect(useChatStore.getState().generatingSessions["s-reuse"]).toBeUndefined();
    expect(useChatStore.getState().liveReply).toBeNull();

    // 第二轮发送必须正常进入流式并完结
    let req2 = "";
    const fakeClient = {
      updateSelection: vi.fn().mockResolvedValue(undefined),
      sendMessage: vi.fn(async (req: { requestId?: string }) => {
        req2 = req.requestId || "req-2";
        return { accepted: true, sessionId: "s-reuse", runId: "run-2-ok", queued: false };
      }),
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-reuse",
        running: true,
        live: { runId: "run-2-ok", replyId: req2, phase: "STREAMING" },
        liveReplyId: req2,
        liveReplyParts: [{ type: "text", content: "第二轮" }],
        liveReplyRev: 1,
      })),
      listSessions: vi.fn().mockResolvedValue(useChatStore.getState().sessions),
      getTimeline: vi.fn(async () => ({
        messages: [
          {
            id: `user_${req2}`,
            role: "User" as const,
            parts: [{ type: "text" as const, content: "第二轮提问" }],
            createdAt: 3000,
          },
        ],
        versions: {},
      })),
    } as unknown as MioBackendClient;

    await useChatStore.getState().sendMessage(fakeClient, "第二轮提问");
    expect(useChatStore.getState().generatingSessions["s-reuse"]).toBe(true);
    expect(useChatStore.getState().liveReply?.replyId).toBe(req2);
    expect(useChatStore.getState().bannerError).toBeNull();

    // 正常流式完成
    sendSse(fakeClient, {
      type: "invalidate",
      scope: "messages",
      id: "s-reuse",
      replyId: req2,
      message: {
        id: req2,
        role: "Assistant",
        modelId: TEST_MODEL.id,
        parts: [{ type: "text", content: "第二轮完整回答" }],
        createdAt: 3001,
      },
      versions: [req2],
    }, 20);
    sendSse(fakeClient, { type: "display_ended", sessionId: "s-reuse", replyId: req2 }, 21);
    sendSse(fakeClient, {
      type: "terminal",
      sessionId: "s-reuse",
      runId: "run-2-ok",
      replyId: req2,
      kind: "COMPLETED",
    }, 22);

    const after = useChatStore.getState();
    expect(after.generatingSessions["s-reuse"]).toBeUndefined();
    expect(after.liveReply).toBeNull();
    expect(after.messages.filter((m) => m.role === "Assistant")).toHaveLength(1);
    expect(after.messages[1].parts[0]).toEqual({ type: "text", content: "第二轮完整回答" });
  });

  it("停止键兜底：后端返回 ok=false 时立即清空本地残留生成态并对账时间线；ok=true 时交由正常取消终态收口", async () => {
    const recoveredTimeline: ChatMessage[] = [
      { id: "u1", role: "User", parts: [{ type: "text", content: "hi" }], createdAt: 100 },
      {
        id: "a1",
        role: "Assistant",
        parts: [{ type: "text", content: "已中断内容" }],
        createdAt: 101,
        stats: { requestCount: 1, modelTimeMs: 50, interrupted: true },
      },
    ];

    useChatStore.setState({
      activeSessionId: "s-stuck",
      activeRunId: "run-stale",
      generatingSessions: { "s-stuck": true },
      liveReply: {
        sessionId: "s-stuck",
        replyId: "reply-stale",
        parts: [{ type: "text", content: "残影" }],
        rev: 1,
        startedAt: 100,
      },
      liveView: { runId: "run-stale", phase: "STREAMING" },
      liveStats: { replyId: "reply-stale", usage: {}, stats: { requestCount: 1 } },
      messages: [recoveredTimeline[0]],
      versions: {},
    });

    const idleClient = {
      stopSession: vi.fn().mockResolvedValue(false),
      getTimeline: vi.fn().mockResolvedValue({
        messages: recoveredTimeline,
        versions: { u1: ["u1"], a1: ["a1"] },
      }),
    } as unknown as MioBackendClient;

    await useChatStore.getState().stopCurrent(idleClient);
    const cleared = useChatStore.getState();
    expect(idleClient.stopSession).toHaveBeenCalledWith("s-stuck");
    expect(idleClient.getTimeline).toHaveBeenCalledWith("s-stuck");
    expect(cleared.generatingSessions["s-stuck"]).toBeUndefined();
    expect(cleared.liveReply).toBeNull();
    expect(cleared.liveView).toBeNull();
    expect(cleared.liveStats).toBeNull();
    expect(cleared.activeRunId).toBeNull();
    expect(cleared.messages).toHaveLength(2);
    expect(cleared.messages[1].stats?.interrupted).toBe(true);

    // 正例：活跃生成期间 stopSession 返回 true -> 保持等待后端 Terminal(CANCELLED) 正常收口
    useChatStore.setState({
      activeSessionId: "s-active",
      activeRunId: "run-live",
      generatingSessions: { "s-active": true },
      liveReply: {
        sessionId: "s-active",
        replyId: "reply-live",
        parts: [{ type: "text", content: "生成中" }],
        rev: 1,
        startedAt: 200,
      },
    });
    const activeClient = {
      stopSession: vi.fn().mockResolvedValue(true),
      getTimeline: vi.fn(),
    } as unknown as MioBackendClient;

    await useChatStore.getState().stopCurrent(activeClient);
    expect(activeClient.getTimeline).not.toHaveBeenCalled();
    expect(useChatStore.getState().generatingSessions["s-active"]).toBe(true);

    sendSse(activeClient, {
      type: "terminal",
      sessionId: "s-active",
      runId: "run-live",
      replyId: "reply-live",
      kind: "CANCELLED",
    }, 30);
    expect(useChatStore.getState().generatingSessions["s-active"]).toBeUndefined();
    expect(useChatStore.getState().liveReply).toBeNull();
  });

  it("正例边界：流式切会话恢复、Steer 切段 display_ended→display_started 与首字节前重试 live_state 均正常", async () => {
    useChatStore.setState({
      activeSessionId: "s-other",
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      sessions: [
        {
          id: "s-stream",
          title: "Streaming",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: Date.now(),
          pinned: false,
        },
      ],
      messages: [],
      versions: {},
      generatingSessions: {},
    });

    const switchClient = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-stream",
        running: true,
        live: {
          runId: "run-seg",
          replyId: "seg-1",
          phase: "AWAITING_FIRST",
          retry: { attempt: 1, maxAttempts: 3, reason: "503", delayMs: 500 },
        },
        liveReplyId: "seg-1",
        liveReplyParts: [{ type: "text", content: "第一段" }],
        liveReplyRev: 1,
      })),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
    } as unknown as MioBackendClient;

    await useChatStore.getState().selectSession(switchClient, "s-stream");
    expect(useChatStore.getState().generatingSessions["s-stream"]).toBe(true);
    expect(useChatStore.getState().liveView?.retry?.attempt).toBe(1);
    expect(useChatStore.getState().liveReply?.replyId).toBe("seg-1");

    // Steer 切段：seg-1 结束并紧接着启动 seg-2（新 replyId 不应被 seg-1 拦截）
    sendSse(switchClient, { type: "display_ended", sessionId: "s-stream", replyId: "seg-1" }, 40);
    sendSse(switchClient, { type: "display_started", sessionId: "s-stream", replyId: "seg-2" }, 41);
    sendSse(switchClient, {
      type: "display_parts_delta",
      sessionId: "s-stream",
      replyId: "seg-2",
      rev: 1,
      ops: [{ type: "append_text", index: 0, delta: "第二段" }],
    }, 42);
    // 迟到的旧段 display_ended(seg-1) 绝不误清正在进行的 seg-2
    sendSse(switchClient, { type: "display_ended", sessionId: "s-stream", replyId: "seg-1" }, 43);

    expect(useChatStore.getState().generatingSessions["s-stream"]).toBe(true);
    expect(useChatStore.getState().liveReply?.replyId).toBe("seg-2");
    expect(useChatStore.getState().liveReply?.parts).toEqual([{ type: "text", content: "第二段" }]);
  });
});
