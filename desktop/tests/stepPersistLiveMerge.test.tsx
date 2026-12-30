import { act, cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession, ModelInfo, SessionSnapshot } from "@/api/types";
import { MessageStatsLine } from "@/features/chat/timeline/MessageStatsLine";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { resetChatServerEventState } from "@/store/chatServerEvents";
import { applySnapshotPatch } from "@/store/chatSnapshotSync";
import {
  bumpSessionDomain,
  captureSessionDomainVersions,
  isReplyTerminated,
  resetStreamLifecycle,
} from "@/store/chatStreamLifecycle";
import { useChatStore } from "@/store/chatStore";
import { shouldClearLiveReplyOnCommit } from "@/store/chatTimelineMerge";

const TEST_MODEL: ModelInfo = {
  id: "m-step-persist",
  wireId: "claude-sonnet-4-6",
  name: "Claude Sonnet 4.6",
  providerId: "p-anthropic",
  providerName: "Anthropic",
  type: "CHAT",
};

function sendStoreEvent(
  client: MioBackendClient | null,
  event: Record<string, unknown>,
  seq: number,
) {
  useChatStore.getState().handleServerEvent(
    client,
    {
      seq,
      timestampMs: 1_700_000_000_000 + seq,
      event,
    } as never,
    () => {},
  );
}

function StoreTimelineHarness() {
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const messages = useChatStore((s) => s.messages);
  const models = useChatStore((s) => s.models);
  const selectedModelId = useChatStore((s) => s.selectedModelId);
  const versions = useChatStore((s) => s.versions);
  const liveReply = useChatStore((s) => s.liveReply);
  const liveStats = useChatStore((s) => s.liveStats);
  const liveView = useChatStore((s) => s.liveView);
  const generatingSessions = useChatStore((s) => s.generatingSessions);
  const loadingTimeline = useChatStore((s) => s.loadingTimeline);
  const sessionBusy = Boolean(activeSessionId && generatingSessions[activeSessionId]);

  return (
    <MessageTimeline
      sessionId={activeSessionId}
      messages={messages}
      models={models}
      selectedModelId={selectedModelId}
      versions={versions}
      liveReply={liveReply}
      liveStats={liveStats}
      liveView={liveView}
      sessionBusy={sessionBusy}
      loading={loadingTimeline}
      autoFollow
      onRegenerate={() => {}}
      onEditMessage={async () => true}
      onResetAfter={() => {}}
      onUnfoldSummary={() => {}}
      onDelete={() => {}}
      onSelectVersion={() => {}}
      onA2uiAction={() => {}}
    />
  );
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  resetStreamLifecycle();
  resetChatServerEventState();
  useChatStore.getState().resetForNodeSwitch();
});

describe("T08: Desktop 步级持久化在飞快照单气泡合并、防提前结算守卫与 0req 早夭中断统计展示", () => {
  it("F5 / 切会话恢复：getTimeline 含 finishedAt=null 步级快照且 watchSession 返回同 replyId 实时流时仅渲染 1 个助手气泡，持续接收 delta 并在终态 invalidate 原位升格", async () => {
    const sid = "s-step-f5";
    const sessionMeta: ChatSession = {
      id: sid,
      title: "Step Persist F5",
      modelId: TEST_MODEL.id,
      assistantId: "",
      updatedAt: 1_700_000_010,
      pinned: false,
    };

    const userMsg: ChatMessage = {
      id: "user_1",
      role: "User",
      parts: [{ type: "text", content: "请分三步执行分析任务" }],
      slotOrder: 10_000,
      versionIndex: 0,
      isSelected: true,
      source: "user",
      createdAt: 1_700_000_001,
    };

    const step2PersistedReply: ChatMessage = {
      id: "reply_1",
      role: "Assistant",
      modelId: TEST_MODEL.id,
      parts: [
        {
          type: "thinking",
          content: "先规划前两步",
          createdAt: 1_700_000_012_345,
          finishedAt: 1_700_000_015_000,
        },
        { type: "text", content: "step1-2" },
        {
          type: "tool",
          name: "workenv_shell",
          arguments: '{"cmd":"echo ok"}',
          content: "ok",
          running: false,
          status: "SUCCEEDED",
          toolCallId: "tc_1",
        },
      ],
      slotOrder: 20_000,
      versionIndex: 0,
      isSelected: true,
      source: "user",
      createdAt: 1_700_000_012_345,
      finishedAt: null,
      stats: {
        requestCount: 2,
        modelTimeMs: 420,
        toolTimeMs: 80,
        ttftSumMs: 110,
        ttftCount: 2,
        interrupted: false,
      },
    };

    const client = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn().mockResolvedValue({
        messages: [userMsg, step2PersistedReply],
        versions: { user_1: ["user_1"], reply_1: ["reply_1"] },
      }),
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: sid,
        running: true,
        live: {
          runId: "run_1",
          replyId: "reply_1",
          phase: "STREAMING",
        },
        liveReplyId: "reply_1",
        liveReplyRev: 3,
        liveReplyParts: [
          ...step2PersistedReply.parts,
          { type: "text", content: "step3-live" },
        ],
      })),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: null,
      sessions: [sessionMeta],
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      messages: [],
      versions: {},
      generatingSessions: {},
      liveReply: null,
    });

    const { container } = render(<StoreTimelineHarness />);

    await act(async () => {
      await useChatStore.getState().selectSession(client, sid);
    });

    // 1. DOM 严格只存在 1 条用户消息行 + 1 条助手消息行（零双气泡），且 liveReply.startedAt 精确继承步级库行 createdAt
    const rowsAfterHydrate = container.querySelectorAll(".mio-message-row");
    expect(rowsAfterHydrate).toHaveLength(2);
    expect(container.querySelectorAll('[data-message-id="reply_1"]')).toHaveLength(1);
    expect(useChatStore.getState().liveReply?.startedAt).toBe(1_700_000_012_345);
    expect(screen.getByText("step3-live")).toBeInTheDocument();
    expect(container.querySelector('[data-streaming-footer-placeholder="true"]')).not.toBeNull();

    // 同步核验 applySnapshotPatch 在 liveState 版本已被 live_state 推进（prev.liveReply === null 补齐分支）时同样继承库行 createdAt
    const domainVersionsBeforeBump = captureSessionDomainVersions(sid);
    bumpSessionDomain(sid, "liveState");
    const catchUpPatch = applySnapshotPatch(
      {
        ...useChatStore.getState(),
        liveReply: null,
        generatingSessions: { [sid]: true },
      },
      sid,
      {
        sessionId: sid,
        running: true,
        liveReplyId: "reply_1",
        liveReplyRev: 3,
        liveReplyParts: [{ type: "text", content: "catchup" }],
      },
      { domainVersions: domainVersionsBeforeBump },
    );
    expect(catchUpPatch.liveReply?.startedAt).toBe(1_700_000_012_345);

    // 2. 继续推送第 3 步实时增量 display_parts_delta(baseRev=3, rev=4) 正常实时追加且保持原 startedAt
    act(() => {
      sendStoreEvent(
        client,
        {
          type: "display_parts_delta",
          sessionId: sid,
          replyId: "reply_1",
          baseRev: 3,
          rev: 4,
          ops: [{ type: "append_text", index: 3, delta: " + streaming-more" }],
        },
        1,
      );
    });

    expect(container.querySelectorAll('[data-message-id="reply_1"]')).toHaveLength(1);
    expect(useChatStore.getState().liveReply?.startedAt).toBe(1_700_000_012_345);
    expect(screen.getByText("step3-live + streaming-more")).toBeInTheDocument();

    // 3. 推送终态定稿 invalidate(messages, finishedAt=1700000099) 原位平滑升格并清空 liveReply
    const finalCommittedReply: ChatMessage = {
      ...step2PersistedReply,
      finishedAt: 1_700_000_099,
      parts: [
        ...step2PersistedReply.parts,
        { type: "text", content: "step3-live + streaming-more (done)" },
      ],
      stats: {
        requestCount: 3,
        modelTimeMs: 650,
        toolTimeMs: 80,
        ttftSumMs: 160,
        ttftCount: 3,
        interrupted: false,
      },
    };

    act(() => {
      sendStoreEvent(
        client,
        {
          type: "invalidate",
          scope: "messages",
          id: sid,
          replyId: "reply_1",
          message: finalCommittedReply,
          versions: ["reply_1"],
        },
        2,
      );
      sendStoreEvent(
        client,
        {
          type: "live_state",
          sessionId: sid,
          running: false,
          live: null,
        },
        3,
      );
    });

    const afterFinal = useChatStore.getState();
    expect(afterFinal.liveReply).toBeNull();
    expect(afterFinal.generatingSessions[sid]).toBeUndefined();
    expect(isReplyTerminated(sid, "reply_1")).toBe(true);
    expect(container.querySelectorAll(".mio-message-row")).toHaveLength(2);
    expect(container.querySelectorAll('[data-message-id="reply_1"]')).toHaveLength(1);
    expect(screen.getByText("step3-live + streaming-more (done)")).toBeInTheDocument();
    expect(container.querySelector('[data-streaming-footer-placeholder="true"]')).toBeNull();
    expect(screen.getByRole("button", { name: "复制正文" })).toBeInTheDocument();
  });

  it("敌对负向：流式进行中收到 finishedAt=null（及省略 finishedAt）的在飞助手 invalidate(messages) 绝不清空 liveReply、绝不终止 replyId、后续 delta 持续生效", () => {
    const sid = "s-inflight-guard";
    const userMsg: ChatMessage = {
      id: "user_guard_1",
      role: "User",
      parts: [{ type: "text", content: "运行多步后台工具" }],
      slotOrder: 10_000,
      versionIndex: 0,
      isSelected: true,
      source: "user",
      createdAt: 1_700_000_100,
    };

    useChatStore.setState({
      activeSessionId: sid,
      sessions: [
        {
          id: sid,
          title: "In-flight Guard",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: 1_700_000_100,
          pinned: false,
        },
      ],
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      messages: [userMsg],
      versions: { user_guard_1: ["user_guard_1"] },
      generatingSessions: {},
      liveReply: null,
    });

    const { container } = render(<StoreTimelineHarness />);

    // 启动流式 reply_1 并推入第 1-2 帧实时分片
    act(() => {
      sendStoreEvent(
        null,
        {
          type: "display_started",
          sessionId: sid,
          replyId: "reply_1",
        },
        1,
      );
      sendStoreEvent(
        null,
        {
          type: "display_parts_delta",
          sessionId: sid,
          replyId: "reply_1",
          baseRev: 0,
          rev: 1,
          ops: [{ type: "append_text", index: 0, delta: "实时流第1段" }],
        },
        2,
      );
    });

    expect(useChatStore.getState().generatingSessions[sid]).toBe(true);
    expect(useChatStore.getState().liveReply?.replyId).toBe("reply_1");
    expect(screen.getByText("实时流第1段")).toBeInTheDocument();

    // 注入敌对场景 A：finishedAt: null 的在飞步级快照通过 invalidate(messages) 到达
    const inFlightNullMsg: ChatMessage = {
      id: "reply_1",
      role: "Assistant",
      modelId: TEST_MODEL.id,
      parts: [{ type: "text", content: "步级落盘旧快照" }],
      slotOrder: 20_000,
      versionIndex: 0,
      isSelected: true,
      source: "user",
      createdAt: 1_700_000_101,
      finishedAt: null,
    };

    act(() => {
      sendStoreEvent(
        null,
        {
          type: "invalidate",
          scope: "messages",
          id: sid,
          replyId: "reply_1",
          message: inFlightNullMsg,
          versions: ["reply_1"],
        },
        3,
      );
    });

    // 底层 messages 已记录步级快照，但活跃流与生成态绝不能被提前结算！
    const midStateA = useChatStore.getState();
    expect(midStateA.messages.map((m) => m.id)).toEqual(["user_guard_1", "reply_1"]);
    expect(midStateA.messages[1].finishedAt).toBeNull();
    expect(midStateA.liveReply).not.toBeNull();
    expect(midStateA.liveReply?.replyId).toBe("reply_1");
    expect(midStateA.generatingSessions[sid]).toBe(true);
    expect(isReplyTerminated(sid, "reply_1")).toBe(false);

    // 注入敌对场景 B：模拟 Rust serde skip_serializing_if="Option::is_none" 省略 finishedAt（undefined）及小写 role
    const inFlightOmittedFinishedAt = {
      id: "reply_1",
      role: "assistant",
      modelId: TEST_MODEL.id,
      parts: [{ type: "text", content: "步级落盘省略finishedAt快照" }],
      createdAt: 1_700_000_101,
    } as unknown as ChatMessage;

    act(() => {
      sendStoreEvent(
        null,
        {
          type: "invalidate",
          scope: "messages",
          id: sid,
          replyId: "reply_1",
          message: inFlightOmittedFinishedAt,
        },
        4,
      );
    });

    expect(useChatStore.getState().liveReply).not.toBeNull();
    expect(useChatStore.getState().generatingSessions[sid]).toBe(true);
    expect(isReplyTerminated(sid, "reply_1")).toBe(false);

    // 紧随其后的 display_parts_delta 必须被正常接收并渲染到唯一助手气泡中
    act(() => {
      sendStoreEvent(
        null,
        {
          type: "display_parts_delta",
          sessionId: sid,
          replyId: "reply_1",
          baseRev: 1,
          rev: 2,
          ops: [{ type: "append_text", index: 0, delta: " -> 持续不断流第2段" }],
        },
        5,
      );
    });

    expect(useChatStore.getState().liveReply?.rev).toBe(2);
    expect(container.querySelectorAll('[data-message-id="reply_1"]')).toHaveLength(1);
    expect(screen.getByText("实时流第1段 -> 持续不断流第2段")).toBeInTheDocument();

    // 同步校核纯函数边界（兼容旧 4 参数调用 + 拦截显式 null / 未完结助手角色 + 放行定稿时间戳）
    expect(
      shouldClearLiveReplyOnCommit({ replyId: "reply_1" }, "reply_1", "reply_1", new Set()),
    ).toBe(true);
    expect(
      shouldClearLiveReplyOnCommit({ replyId: "reply_1" }, "reply_1", "reply_1", new Set(), null),
    ).toBe(false);
    expect(
      shouldClearLiveReplyOnCommit(
        { replyId: "reply_1", replacingMessageId: "old_a1" },
        "reply_1",
        "reply_1",
        new Set(["old_a1"]),
        undefined,
        "Assistant",
      ),
    ).toBe(false);
    expect(
      shouldClearLiveReplyOnCommit(
        { replyId: "u1" },
        "u1",
        "u1",
        new Set(),
        1_700_000_199,
        "User",
      ),
    ).toBe(false);
    expect(
      shouldClearLiveReplyOnCommit(
        { replyId: "reply_1" },
        "reply_1",
        "reply_1",
        new Set(),
        1_700_000_199,
        "Assistant",
      ),
    ).toBe(true);

    // 终态定稿到达（finishedAt != null）时才真正清空 liveReply 并拉黑该 replyId
    act(() => {
      sendStoreEvent(
        null,
        {
          type: "invalidate",
          scope: "messages",
          id: sid,
          replyId: "reply_1",
          message: {
            ...inFlightNullMsg,
            finishedAt: 1_700_000_199,
            parts: [{ type: "text", content: "实时流第1段 -> 持续不断流第2段（终态定稿）" }],
          },
          versions: ["reply_1"],
        },
        6,
      );
    });

    expect(useChatStore.getState().liveReply).toBeNull();
    expect(isReplyTerminated(sid, "reply_1")).toBe(true);
    expect(screen.getByText("实时流第1段 -> 持续不断流第2段（终态定稿）")).toBeInTheDocument();
  });

  it("边界：requestCount=0 且 interrupted=true 的早夭中断消息渲染可见「已中断」标识、不伪造「1req」且无动画转圈", () => {
    const sid = "s-zero-req-interrupted";
    const userMsg: ChatMessage = {
      id: "u_zero",
      role: "User",
      parts: [{ type: "text", content: "刚发出即被强杀" }],
      createdAt: 1_700_000_200,
    };
    const earlyInterruptedReply: ChatMessage = {
      id: "a_zero_interrupted",
      role: "Assistant",
      modelId: TEST_MODEL.id,
      parts: [
        {
          type: "thinking",
          content: "尚未完成首轮请求计数即遭中断",
          createdAt: 1_700_000_201,
          finishedAt: 1_700_000_202,
        },
        { type: "text", content: "[生成已中断]" },
      ],
      createdAt: 1_700_000_201,
      finishedAt: 1_700_000_202,
      stats: {
        requestCount: 0,
        modelTimeMs: 0,
        toolTimeMs: 0,
        ttftSumMs: 0,
        ttftCount: 0,
        interrupted: true,
      },
    };

    useChatStore.setState({
      activeSessionId: sid,
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      messages: [userMsg, earlyInterruptedReply],
      versions: { u_zero: ["u_zero"], a_zero_interrupted: ["a_zero_interrupted"] },
      generatingSessions: {},
      liveReply: null,
      loadingTimeline: false,
    });

    const { container, unmount } = render(<StoreTimelineHarness />);

    // 真实时间线中可见精确「已中断」统计标识，不拼出失真的「1req · 已中断」，且无任何转圈或流式占位
    expect(screen.getByText("已中断")).toBeInTheDocument();
    expect(screen.queryByText(/1req/)).not.toBeInTheDocument();
    expect(container.querySelector(".animate-spin")).toBeNull();
    expect(container.querySelector('[data-streaming-footer-placeholder="true"]')).toBeNull();
    unmount();

    // 回归对照：requestCount > 0 且 interrupted=true 时保持既有「1req · 已中断」展示格式；非中断 0req 有耗时回退「1req」
    const { unmount: unmountOneReq } = render(
      <MessageStatsLine
        stats={{
          requestCount: 1,
          modelTimeMs: 120,
          toolTimeMs: 0,
          ttftSumMs: 0,
          ttftCount: 0,
          interrupted: true,
        }}
      />,
    );
    expect(screen.getByText("1req · 已中断")).toBeInTheDocument();
    unmountOneReq();

    render(
      <MessageStatsLine
        stats={{
          requestCount: 0,
          modelTimeMs: 200,
          toolTimeMs: 0,
          ttftSumMs: 0,
          ttftCount: 0,
          interrupted: false,
        }}
      />,
    );
    expect(screen.getByText("1req")).toBeInTheDocument();
  });
});
