import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/socketContract";
import type { ChatMessage } from "@/api/types";
import { useChatStore } from "@/store/chatStore";
import {
  DesktopTurnPresentationCache,
  computeDesktopTurnPresentations,
} from "@/features/chat/timeline/turnGrouping";
import {
  extractAssistantContentBatches,
  extractTurnProcessTimeline,
  formatByteSize,
  formatTurnPillLabel,
  formatTurnSummaryLabel,
  hasVisibleAssistantBody,
  resolveToolCallStatus,
  utf8ByteLength,
} from "@/features/chat/timeline/turnProcessModel";


function msg(
  id: string,
  role: "User" | "Assistant",
  text: string,
  extra: Partial<ChatMessage> = {},
): { message: ChatMessage; streaming: boolean } {
  return {
    streaming: false,
    message: {
      id,
      role,
      parts: text ? [{ type: "text", content: text }] : [],
      slotOrder: 0,
      versionIndex: 0,
      isSelected: true,
      source: "user",
      createdAt: 1_000,
      ...extra,
    },
  };
}

afterEach(() => {
  useChatStore.setState({
    activeSessionId: null,
    messages: [],
    versions: {},
    bannerError: null,
    bannerErrorRetry: null,
  });
});

describe("turnProcessModel, computeDesktopTurnPresentations & deleteTurnMessages", () => {
  it("splits single-message interleaved thinking/text/tool/text into two batches and one non-trailing prose_marker", () => {
    const m1 = msg("m1", "Assistant", "", {
      parts: [
        { type: "thinking", content: "先分析", createdAt: 1_000, finishedAt: 2_500 },
        { type: "text", content: "第一段" },
        {
          type: "tool",
          name: "read_file",
          arguments: '{"path":"a.ts"}',
          content: "ok",
          running: false,
          status: "SUCCEEDED",
        },
        { type: "text", content: "第二段" },
      ],
    });

    const batches = extractAssistantContentBatches("m1", m1.message.parts);
    expect(batches).toHaveLength(2);
    expect(batches[0]).toMatchObject({
      batchKey: "batch:0",
      proseAnchorKey: "m1:batch:0",
      copyableText: "第一段",
    });
    expect(batches[1]).toMatchObject({
      batchKey: "batch:1",
      proseAnchorKey: "m1:batch:1",
      copyableText: "第二段",
    });

    const { rows, processTurns } = computeDesktopTurnPresentations([m1], "model", "m-default", false);
    expect(rows[0].contentBatches).toHaveLength(2);
    expect(rows[0].batchPositions).toEqual(["first", "last"]);
    expect(rows[0].turnCopyableText).toBe("第一段\n\n第二段");

    const proseMarkers = rows[0].turnTimeline.entries.filter((e) => e.kind === "prose_marker");
    expect(proseMarkers).toEqual([
      {
        kind: "prose_marker",
        key: "prose:0",
        preview: "第一段",
        proseAnchorKey: "m1:batch:0",
      },
    ]);
    expect(processTurns).toHaveLength(1);
    expect(processTurns[0].turnHeadMessageId).toBe("m1");
    expect(processTurns[0].isLiveStreaming).toBe(false);
    expect(formatTurnPillLabel(rows[0].turnTimeline)).toBe("1.5s · 1 工具");
    expect(formatTurnSummaryLabel(rows[0].turnTimeline)).toBe("已思考 1.5 秒 · 1 次工具");
  });

  it("folds GOAL and SAME_RUN events, hides non-head pure-process row, merges turnCopyableText and aggregates turnStats across multi-message turn", () => {
    const a1 = msg("a1", "Assistant", "前半答复", {
      modelId: "mod-1",
      usage: { promptTokens: 100, cachedTokens: 20, completionTokens: 30 },
      stats: {
        requestCount: 1,
        modelTimeMs: 500,
        toolTimeMs: 100,
        ttftSumMs: 200,
        ttftCount: 1,
        interrupted: false,
      },
    });
    const evGoal = msg("ev_goal", "User", "目标推进说明", { source: "goal" });
    const a2ProcOnly = msg("a2_proc_only", "Assistant", "", {
      modelId: "mod-1",
      parts: [
        { type: "thinking", content: "二次思考", createdAt: 2_000, finishedAt: 3_000 },
        {
          type: "tool",
          name: "grep",
          arguments: "{}",
          content: "matched",
          running: false,
          status: "SUCCEEDED",
        },
        { type: "deliverable", path: "out/report.md", description: "报告" },
      ],
    });
    const evSameRun = msg("ev_same_run", "User", "子代理回执正文", {
      source: "subagent",
      receiptPlacement: "SAME_RUN",
    });
    const a3 = msg("a3", "Assistant", "最终答复", {
      modelId: "mod-1",
      usage: { promptTokens: 150, cachedTokens: 50, completionTokens: 40 },
      stats: {
        requestCount: 1,
        modelTimeMs: 700,
        toolTimeMs: 50,
        ttftSumMs: 300,
        ttftCount: 1,
        interrupted: true,
      },
    });

    const { rows, processTurns } = computeDesktopTurnPresentations(
      [a1, evGoal, a2ProcOnly, evSameRun, a3],
      "model",
      "mod-1",
      false,
    );

    expect(rows[0].showAssistantHeader).toBe(true);
    expect(rows[0].renderRow).toBe(true);
    expect(rows[0].batchPositions).toEqual(["first"]);
    expect(rows[0].turnMessageIds).toEqual(["a1", "ev_goal", "a2_proc_only", "ev_same_run", "a3"]);
    expect(rows[0].turnEndMessageId).toBe("a3");
    expect(rows[0].turnEndIndex).toBe(4);
    expect(rows[0].showBottomActions).toBe(false);

    const eventMarkers = rows[0].turnTimeline.entries.filter((e) => e.kind === "event_marker");
    expect(eventMarkers).toEqual([
      {
        kind: "event_marker",
        key: "event:ev_goal:0",
        source: "goal",
        receiptPlacement: undefined,
        preview: "目标推进说明",
        body: "目标推进说明",
      },
      {
        kind: "event_marker",
        key: "event:ev_same_run:1",
        source: "subagent",
        receiptPlacement: "SAME_RUN",
        preview: "子代理回执正文",
        body: "子代理回执正文",
      },
    ]);

    expect(rows[1].isEventTrigger).toBe(true);
    expect(rows[1].suppressStandaloneEventCard).toBe(true);
    expect(rows[1].renderRow).toBe(false);
    expect(rows[1].turnHeadMessageId).toBe("a1");

    expect(rows[2].renderRow).toBe(false);
    expect(rows[2].hasVisibleBody).toBe(false);
    expect(rows[2].turnHeadMessageId).toBe("a1");

    expect(rows[3].suppressStandaloneEventCard).toBe(true);
    expect(rows[3].renderRow).toBe(false);

    expect(rows[4].renderRow).toBe(true);
    expect(rows[4].showAssistantHeader).toBe(false);
    expect(rows[4].isTurnContinuation).toBe(true);
    expect(rows[4].batchPositions).toEqual(["last"]);
    expect(rows[4].showBottomActions).toBe(true);
    expect(rows[4].showDeliverables).toBe(true);
    expect(rows[4].turnDeliverables).toEqual([
      { type: "deliverable", path: "out/report.md", description: "报告" },
    ]);
    expect(rows[4].turnCopyableText).toBe("前半答复\n\n最终答复");
    expect(rows[4].turnStats).toEqual({
      usage: { promptTokens: 250, cachedTokens: 70, completionTokens: 70 },
      stats: {
        requestCount: 2,
        modelTimeMs: 1200,
        toolTimeMs: 150,
        ttftSumMs: 500,
        ttftCount: 2,
        interrupted: true,
      },
    });
    expect(processTurns).toHaveLength(1);
    expect(processTurns[0].timeline.eventCount).toBe(2);
    expect(processTurns[0].timeline.toolCount).toBe(1);
  });

  it("falls back an orphaned GOAL event at index 0 to a standalone EventTriggerCard", () => {
    const evGoal = msg("ev_orphan", "User", "孤立目标事件", { source: "goal" });
    const a1 = msg("a1", "Assistant", "后续回复");
    const { rows } = computeDesktopTurnPresentations([evGoal, a1], "model", "m1", false);
    expect(rows[0].isEventTrigger).toBe(true);
    expect(rows[0].suppressStandaloneEventCard).toBe(false);
    expect(rows[0].renderRow).toBe(true);
    expect(rows[1].showAssistantHeader).toBe(true);
  });

  it("freezes unfinished thinking and foreground-active tools when !isTurnActive while preserving BACKGROUNDED", () => {
    const runningTool = {
      type: "tool" as const,
      name: "shell",
      arguments: '{"cmd":"ls"}',
      content: "",
      running: true,
      status: "RUNNING" as const,
    };
    const streamingArgsTool = {
      type: "tool" as const,
      name: "write_file",
      arguments: '{"a":"中文"}',
      content: "",
      running: true,
      status: "STREAMING_ARGS" as const,
    };
    const bgTool = {
      type: "tool" as const,
      name: "bg_job",
      arguments: "{}",
      content: "running",
      running: true,
      status: "BACKGROUNDED" as const,
      jobId: "job-1",
    };

    expect(utf8ByteLength('{"a":"中文"}')).toBe(14);
    expect(formatByteSize(14)).toBe("14 B");
    expect(formatByteSize(1536)).toBe("1.5 KB");
    expect(resolveToolCallStatus(runningTool, false)).toBe("CANCELLED");
    expect(resolveToolCallStatus(streamingArgsTool, false)).toBe("INTERRUPTED");
    expect(resolveToolCallStatus(bgTool, false)).toBe("BACKGROUNDED");
    expect(resolveToolCallStatus({ ...runningTool, status: undefined }, false)).toBe("INTERRUPTED");
    expect(resolveToolCallStatus({ ...runningTool, status: undefined }, true)).toBe("RUNNING");

    const frozen = extractTurnProcessTimeline(
      [
        {
          kind: "assistant",
          messageId: "m_hist",
          parts: [
            { type: "thinking", content: "未完成思考", createdAt: 1_000, finishedAt: undefined },
            runningTool,
            bgTool,
          ],
        },
      ],
      false,
    );
    expect(frozen.hasRunningStep).toBe(false);
    expect(frozen.hasFailedStep).toBe(true);
    expect(frozen.activity.kind).toBe("done");
    if (frozen.activity.kind === "done") {
      expect(frozen.activity.backgroundTools).toBe(1);
    }
    expect(formatTurnSummaryLabel(frozen)).toContain("1 项后台运行中");

    const activeStreaming = extractTurnProcessTimeline(
      [
        {
          kind: "assistant",
          messageId: "m_live",
          parts: [streamingArgsTool],
        },
      ],
      true,
    );
    expect(activeStreaming.hasRunningStep).toBe(true);
    expect(formatTurnPillLabel(activeStreaming)).toBe("准备 write_file 参数…");
    expect(formatTurnSummaryLabel(activeStreaming)).toBe("正在准备 write_file 参数 · 14 B");
  });

  it("pairs tool-echo images out of visible body into pairedImages while keeping prose images in contentBatches", () => {
    const toolEchoParts = [
      { type: "thinking" as const, content: "看图", createdAt: 1_000, finishedAt: 1_200 },
      {
        type: "tool" as const,
        name: "screenshot",
        arguments: "{}",
        content: "ok",
        running: false,
        status: "SUCCEEDED" as const,
      },
      { type: "image" as const, url: "mio://img/tool-echo.png" },
    ];
    expect(hasVisibleAssistantBody(toolEchoParts)).toBe(false);
    expect(extractAssistantContentBatches("m_echo", toolEchoParts)).toEqual([]);

    const echoTimeline = extractTurnProcessTimeline(
      [{ kind: "assistant", messageId: "m_echo", parts: toolEchoParts }],
      false,
    );
    const toolEntry = echoTimeline.entries.find((e) => e.kind === "step" && e.part.type === "tool");
    expect(toolEntry?.kind).toBe("step");
    if (toolEntry?.kind === "step") {
      expect(toolEntry.pairedImages).toEqual([{ type: "image", url: "mio://img/tool-echo.png" }]);
    }

    const proseImgParts = [
      { type: "text" as const, content: "hi" },
      { type: "image" as const, url: "mio://img/reply.png" },
    ];
    expect(hasVisibleAssistantBody(proseImgParts)).toBe(true);
    const proseBatches = extractAssistantContentBatches("m_prose", proseImgParts);
    expect(proseBatches).toHaveLength(1);
    expect(proseBatches[0].parts).toEqual(proseImgParts);
    expect(proseBatches[0].copyableText).toBe("hi");
  });

  it("keeps historical prefix .parts reads at 0 across 5 live streaming frames in DesktopTurnPresentationCache", () => {
    let histPartsReads = 0;
    const histAssistant = msg("a_hist", "Assistant", "历史回答", { modelId: "m1" }).message;
    const realParts = histAssistant.parts;
    Object.defineProperty(histAssistant, "parts", {
      configurable: true,
      enumerable: true,
      get() {
        histPartsReads += 1;
        return realParts;
      },
    });
    const prefix = [
      msg("u1", "User", "问题1"),
      { message: histAssistant, streaming: false },
      msg("u2", "User", "问题2"),
    ];
    const cache = new DesktopTurnPresentationCache();
    // Cold frame primes cache
    cache.resolve([...prefix, { ...msg("live", "Assistant", "字1"), streaming: true }], "model", "m1", true);

    histPartsReads = 0;
    for (let step = 2; step <= 6; step++) {
      const result = cache.resolve(
        [...prefix, { ...msg("live", "Assistant", `字${step}`), streaming: true }],
        "model",
        "m1",
        true,
      );
      expect(result.rows).toHaveLength(4);
      expect(result.rows[3].turnEndIndex).toBe(3);
    }
    expect(histPartsReads).toBe(0);
  });

  it("deletes turn messages in reverse order, stops on error, sets bannerError, and still re-fetches timeline", async () => {
    const deleteOrder: string[] = [];
    const serverTimeline = { messages: [msg("a1", "Assistant", "存活").message], versions: {} };
    const getTimeline = vi.fn(async () => serverTimeline);
    const fakeClient = {
      deleteMessage: vi.fn(async (_sid: string, id: string) => {
        deleteOrder.push(id);
        if (id === "ev_goal") {
          throw new Error("delete ev_goal failed");
        }
      }),
      getTimeline,
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: "s-del-turn",
      messages: [
        msg("a1", "Assistant", "存活").message,
        msg("ev_goal", "User", "目标", { source: "goal" }).message,
        msg("a2", "Assistant", "尾段").message,
      ],
      versions: {},
      bannerError: null,
      bannerErrorRetry: null,
    });

    await useChatStore
      .getState()
      .deleteTurnMessages(fakeClient, ["a1", "ev_goal", "a2", "a2", "optimistic-123"]);

    expect(deleteOrder).toEqual(["a2", "ev_goal"]);
    expect(getTimeline).toHaveBeenCalledTimes(1);
    expect(getTimeline).toHaveBeenCalledWith("s-del-turn");
    expect(useChatStore.getState().bannerError).toBe("delete ev_goal failed");
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["a1"]);
  });

  it("preserves images without an immediately preceding tool step and pairs consecutive tool images", () => {
    const thinkThenImg = [
      { type: "thinking" as const, content: "思考", createdAt: 1_000, finishedAt: 1_100 },
      { type: "image" as const, url: "mio://img/after-think.png" },
    ];
    expect(hasVisibleAssistantBody(thinkThenImg)).toBe(true);
    expect(extractAssistantContentBatches("m_ti", thinkThenImg)).toEqual([
      {
        batchKey: "batch:0",
        proseAnchorKey: "m_ti:batch:0",
        parts: [{ type: "image", url: "mio://img/after-think.png" }],
        copyableText: "",
      },
    ]);

    const toolDocImg = [
      {
        type: "tool" as const,
        name: "fetch",
        arguments: "{}",
        content: "ok",
        running: false,
        status: "SUCCEEDED" as const,
      },
      { type: "document" as const, url: "mio://doc/a.pdf", fileName: "a.pdf" },
      { type: "image" as const, url: "mio://img/after-doc.png" },
    ];
    expect(hasVisibleAssistantBody(toolDocImg)).toBe(true);
    expect(extractAssistantContentBatches("m_tdi", toolDocImg)[0].parts).toEqual([
      { type: "document", url: "mio://doc/a.pdf", fileName: "a.pdf" },
      { type: "image", url: "mio://img/after-doc.png" },
    ]);

    const toolMultiImg = [
      {
        type: "tool" as const,
        name: "screenshot",
        arguments: "{}",
        content: "ok",
        running: false,
        status: "SUCCEEDED" as const,
      },
      { type: "image" as const, url: "mio://img/echo-1.png" },
      { type: "image" as const, url: "mio://img/echo-2.png" },
    ];
    expect(hasVisibleAssistantBody(toolMultiImg)).toBe(false);
    expect(extractAssistantContentBatches("m_tmi", toolMultiImg)).toEqual([]);
    const tl = extractTurnProcessTimeline(
      [{ kind: "assistant", messageId: "m_tmi", parts: toolMultiImg }],
      false,
    );
    const toolEntry = tl.entries.find((e) => e.kind === "step" && e.part.type === "tool");
    expect(toolEntry?.kind).toBe("step");
    if (toolEntry?.kind === "step") {
      expect(toolEntry.pairedImages).toEqual([
        { type: "image", url: "mio://img/echo-1.png" },
        { type: "image", url: "mio://img/echo-2.png" },
      ]);
    }
  });

  it("freezes stored entry.part on inactive turns for foreground tool and running hook while preserving BACKGROUNDED", () => {
    const runningTool = {
      type: "tool" as const,
      name: "shell",
      arguments: '{"cmd":"ls"}',
      content: "",
      running: true,
      status: "RUNNING" as const,
    };
    const bgTool = {
      type: "tool" as const,
      name: "bg_job",
      arguments: "{}",
      content: "running",
      running: true,
      status: "BACKGROUNDED" as const,
      jobId: "job-1",
    };
    const runningHook = {
      type: "hook" as const,
      hookId: "h1",
      stage: "pre",
      title: "预检",
      detail: "",
      status: "running",
      running: true,
    };
    const evOnly = msg("ev_only", "User", "事件", { source: "goal" }).message;
    const frozen = extractTurnProcessTimeline(
      [
        { kind: "assistant", messageId: "m_hist", parts: [runningTool, bgTool, runningHook] },
        { kind: "intra_turn_event", message: evOnly },
      ],
      false,
    );
    const stepEntries = frozen.entries.filter((e) => e.kind === "step");
    expect(stepEntries[0].part).toMatchObject({ type: "tool", status: "CANCELLED", running: false });
    expect(stepEntries[1].part).toMatchObject({ type: "tool", status: "BACKGROUNDED", running: true });
    expect(stepEntries[2].part).toMatchObject({ type: "hook", running: false });
    // Original objects remain unmutated
    expect(runningTool.status).toBe("RUNNING");
    expect(runningTool.running).toBe(true);
    expect(runningHook.running).toBe(true);
    expect(formatTurnPillLabel(frozen)).toBe("4 项过程");
  });

  it("normalizes stale running hooks with empty or in_progress status to interrupted and marks hasFailedStep", () => {
    const emptyHook = {
      type: "hook" as const,
      hookId: "h-empty",
      stage: "pre",
      title: "空状态钩子",
      detail: "",
      status: "",
      running: true,
    };
    const inProgressHook = {
      type: "hook" as const,
      hookId: "h-progress",
      stage: "post",
      title: "进行中钩子",
      detail: "",
      status: "in_progress",
      running: true,
    };
    const frozen = extractTurnProcessTimeline(
      [{ kind: "assistant", messageId: "m_stale_hook", parts: [emptyHook, inProgressHook] }],
      false,
    );
    expect(frozen.hasRunningStep).toBe(false);
    expect(frozen.hasFailedStep).toBe(true);
    const steps = frozen.entries.filter((e) => e.kind === "step");
    expect(steps[0].part).toMatchObject({ type: "hook", running: false, status: "interrupted" });
    expect(steps[1].part).toMatchObject({ type: "hook", running: false, status: "interrupted" });
    expect(emptyHook.status).toBe("");
    expect(emptyHook.running).toBe(true);
  });

  it("does not bleed bannerError or call getTimeline when activeSessionId switches mid-deleteTurnMessages", async () => {
    const getTimeline = vi.fn(async () => ({ messages: [], versions: {} }));
    const deleteOrder: string[] = [];
    const fakeClient = {
      deleteMessage: vi.fn(async (_sid: string, id: string) => {
        deleteOrder.push(id);
        useChatStore.setState({ activeSessionId: "s-other" });
        if (id === "a2") {
          throw new Error("stale session delete failed");
        }
      }),
      getTimeline,
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: "s-old",
      messages: [msg("a1", "Assistant", "旧1").message, msg("a2", "Assistant", "旧2").message],
      versions: {},
      bannerError: null,
      bannerErrorRetry: null,
    });

    await useChatStore.getState().deleteTurnMessages(fakeClient, ["a1", "a2"]);
    expect(deleteOrder).toEqual(["a2"]);
    expect(getTimeline).not.toHaveBeenCalled();
    expect(useChatStore.getState().bannerError).toBeNull();
    expect(useChatStore.getState().activeSessionId).toBe("s-other");
  });
});
