import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { formatGoalProgress, normalizeActiveGoal } from "@/api/sessionGoal";
import type { SessionGoalInfo, SessionSnapshot } from "@/api/types";
import { Surface } from "@/designsystem";
import { ChatStatusStrip } from "@/features/chat/composer/ChatStatusStrip";
import { ObserverNodeInspector } from "@/features/chat/views/ObserverNodeInspector";
import { applySnapshotPatch, dispatchServerEvent } from "@/store/chatServerEvents";
import {
  bumpLifecycleTick,
  getLifecycleTick,
  markRunTerminated,
  resetStreamLifecycle,
} from "@/store/chatStreamLifecycle";
import { useChatStore } from "@/store/chatStore";
import { projectObserverEvent } from "@/store/observerProjector";
import { createEmptyObserverSession } from "@/store/observerTypes";

function makeActiveGoal(
  text: string,
  turnCount = 0,
  maxTurns = 0,
): SessionGoalInfo {
  return {
    text,
    status: "ACTIVE",
    turnCount,
    maxTurns,
    completedAt: null,
  };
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
  vi.restoreAllMocks();
});

describe("BUG-0016: SessionGoal 线协议归一化、非 ACTIVE 拦截、零幽灵收起与 TodoStatus 大小写统一", () => {
  it("正例：normalizeActiveGoal 与 formatGoalProgress 保留 maxTurns=0 无上限、支持有界轮次并清洗脏数值", () => {
    const unbounded = normalizeActiveGoal({
      text: "  整理项目测试矩阵  ",
      status: "ACTIVE",
      turnCount: 0,
      maxTurns: 0,
    });
    expect(unbounded).toEqual({
      text: "整理项目测试矩阵",
      status: "ACTIVE",
      turnCount: 0,
      maxTurns: 0,
      completedAt: null,
    });
    expect(unbounded?.maxTurns).toBe(0);
    expect(formatGoalProgress(unbounded!)).toBe("进行中 · 不限轮次");

    const bounded = normalizeActiveGoal({
      text: "多轮代码重构",
      status: "ACTIVE",
      turnCount: 2,
      maxTurns: 3,
    });
    expect(bounded).toEqual({
      text: "多轮代码重构",
      status: "ACTIVE",
      turnCount: 2,
      maxTurns: 3,
      completedAt: null,
    });
    expect(formatGoalProgress(bounded!)).toBe("进行中 · 续跑 2/3");

    const capped = normalizeActiveGoal({
      text: "超界计数保护",
      status: "ACTIVE",
      turnCount: 8,
      maxTurns: 3,
    });
    expect(formatGoalProgress(capped!)).toBe("进行中 · 续跑 3/3");

    // 脏数值（null / undefined / 负数 / NaN / Infinity）安全归零，绝不将 maxTurns=0 夹为 1
    const dirtySamples = [
      { text: "脏入参 A", status: "ACTIVE", turnCount: null, maxTurns: null },
      { text: "脏入参 B", status: "ACTIVE" },
      { text: "脏入参 C", status: "ACTIVE", turnCount: -5, maxTurns: -3 },
      { text: "脏入参 D", status: "ACTIVE", turnCount: Number.NaN, maxTurns: Number.NaN },
      { text: "脏入参 E", status: "ACTIVE", turnCount: Number.POSITIVE_INFINITY, maxTurns: Number.NEGATIVE_INFINITY },
    ];
    for (const sample of dirtySamples) {
      const normalized = normalizeActiveGoal(sample);
      expect(normalized).not.toBeNull();
      expect(normalized?.turnCount).toBe(0);
      expect(normalized?.maxTurns).toBe(0);
      const progress = formatGoalProgress(normalized!);
      expect(progress).toBe("进行中 · 不限轮次");
      expect(progress).not.toMatch(/ACTIVE|COMPLETED|STOPPED|EXHAUSTED/);
    }
  });

  it("反例：normalizeActiveGoal 对终态/非法状态/空文本/旧幻觉结构与非对象一律失败关闭返回 null", () => {
    const rejected: unknown[] = [
      null,
      undefined,
      "ACTIVE",
      42,
      [],
      { text: "已完成任务", status: "COMPLETED", turnCount: 1, maxTurns: 3, completedAt: 1700000000000 },
      { text: "已停止任务", status: "STOPPED", turnCount: 1, maxTurns: 3, completedAt: 1700000000000 },
      { text: "轮次耗尽", status: "EXHAUSTED", turnCount: 3, maxTurns: 3, completedAt: 1700000000000 },
      { text: "未知枚举", status: "UNKNOWN", turnCount: 0, maxTurns: 0 },
      { text: "空状态", status: "", turnCount: 0, maxTurns: 0 },
      { text: "小写非规范状态", status: "active", turnCount: 0, maxTurns: 0 },
      { text: "缺失状态", turnCount: 0, maxTurns: 0 },
      { text: "", status: "ACTIVE", turnCount: 0, maxTurns: 0 },
      { text: "   \n\t  ", status: "ACTIVE", turnCount: 0, maxTurns: 0 },
      { status: "ACTIVE", turnCount: 0, maxTurns: 0 },
      { text: 123, status: "ACTIVE", turnCount: 0, maxTurns: 0 },
      // 旧幻觉 schema（仅有 title / description / progress，缺真实 wire 字段 text）必须拒收
      { id: "g-legacy", title: "旧标题", description: "旧描述", status: "ACTIVE", progress: "1/3" },
    ];
    for (const bad of rejected) {
      expect(normalizeActiveGoal(bad)).toBeNull();
    }
  });

  it("正反例：applySnapshotPatch 仅保留 ACTIVE 目标，终态/幻觉目标清空，且过期 running 快照不复活已清目标", () => {
    const prev = {
      ...useChatStore.getState(),
      activeSessionId: "s-snap",
      activeGoal: makeActiveGoal("旧活跃目标", 1, 3),
    };

    // 正例：活跃目标正常水合
    const activeSnap: SessionSnapshot = {
      sessionId: "s-snap",
      running: true,
      goal: { text: "持续验证桌面端", status: "ACTIVE", turnCount: 1, maxTurns: 4 },
    };
    const p1 = applySnapshotPatch(prev, "s-snap", activeSnap);
    expect(p1.activeGoal).toEqual(makeActiveGoal("持续验证桌面端", 1, 4));

    // 反例：COMPLETED / STOPPED / EXHAUSTED / 幻觉对象 / null 快照全部清空 activeGoal
    for (const terminalGoal of [
      { text: "已完结", status: "COMPLETED", turnCount: 2, maxTurns: 4, completedAt: 100 },
      { text: "已停", status: "STOPPED", turnCount: 1, maxTurns: 4, completedAt: 100 },
      { text: "已耗尽", status: "EXHAUSTED", turnCount: 4, maxTurns: 4, completedAt: 100 },
      { title: "幻觉旧字段", status: "ACTIVE" } as unknown as SessionGoalInfo,
      null,
      undefined,
    ]) {
      const patch = applySnapshotPatch(prev, "s-snap", {
        sessionId: "s-snap",
        running: false,
        goal: terminalGoal,
      });
      expect(patch.activeGoal).toBeNull();
    }

    // 反例：已终结回合前的过期 running=true 快照不得覆盖已清空的 activeGoal
    const startedTick = getLifecycleTick();
    bumpLifecycleTick();
    markRunTerminated("s-snap", "run-old", "reply-old");
    const clearedState = { ...prev, activeGoal: null };
    const stalePatch = applySnapshotPatch(
      clearedState,
      "s-snap",
      {
        sessionId: "s-snap",
        running: true,
        live: { runId: "run-old", replyId: "reply-old", phase: "STREAMING" },
        goal: { text: "过期目标", status: "ACTIVE", turnCount: 0, maxTurns: 0 },
      },
      { startedAtTick: startedTick },
    );
    expect(stalePatch.activeGoal).toBeNull();
  });

  it("正反例：dispatchServerEvent 省略 goal 的重试帧与 Turn 1 terminal 保留活跃目标，显式终态或 null 立即清空", () => {
    useChatStore.setState({
      activeSessionId: "s-sse",
      activeGoal: null,
      generatingSessions: { "s-sse": true },
    });

    // 1. 正例：live_state 携带 ACTIVE 目标写入 store
    sendSse(null, {
      type: "live_state",
      sessionId: "s-sse",
      running: true,
      live: { runId: "r-1", phase: "STREAMING" },
      goal: { text: "跨轮巡检任务", status: "ACTIVE", turnCount: 0, maxTurns: 3 },
    }, 1);
    expect(useChatStore.getState().activeGoal).toEqual(makeActiveGoal("跨轮巡检任务", 0, 3));

    // 2. 正例：重试帧 live_state 未携带 goal 字段（ev.goal === undefined）必须保留现有活跃目标
    sendSse(null, {
      type: "live_state",
      sessionId: "s-sse",
      running: true,
      live: {
        runId: "r-1",
        phase: "AWAITING_FIRST",
        retry: { attempt: 1, maxAttempts: 3, reason: "429", delayMs: 500 },
      },
    }, 2);
    expect(useChatStore.getState().activeGoal).toEqual(makeActiveGoal("跨轮巡检任务", 0, 3));

    // 3. 正例：多轮目标第 1 轮正常结束 terminal(COMPLETED) 期间保留活跃目标，等待下一轮或服务端终态广播
    sendSse(null, {
      type: "terminal",
      sessionId: "s-sse",
      runId: "r-1",
      kind: "COMPLETED",
    }, 3);
    expect(useChatStore.getState().activeGoal).toEqual(makeActiveGoal("跨轮巡检任务", 0, 3));

    // 4. 反例：live_state 推送终态（COMPLETED / STOPPED / EXHAUSTED）或显式 null 必须立即清零
    sendSse(null, {
      type: "live_state",
      sessionId: "s-sse",
      running: false,
      live: null,
      goal: { text: "跨轮巡检任务", status: "COMPLETED", turnCount: 1, maxTurns: 3, completedAt: 999 },
    }, 4);
    expect(useChatStore.getState().activeGoal).toBeNull();

    // 再次激活后测试 STOPPED、EXHAUSTED 与显式 null
    for (const [idx, clearingGoal] of [
      { text: "目标 A", status: "STOPPED", turnCount: 1, maxTurns: 2, completedAt: 1000 },
      { text: "目标 B", status: "EXHAUSTED", turnCount: 2, maxTurns: 2, completedAt: 1001 },
      null,
    ].entries()) {
      sendSse(null, {
        type: "live_state",
        sessionId: "s-sse",
        running: true,
        goal: { text: `重激活-${idx}`, status: "ACTIVE", turnCount: 0, maxTurns: 2 },
      }, 10 + idx * 2);
      expect(useChatStore.getState().activeGoal?.text).toBe(`重激活-${idx}`);

      sendSse(null, {
        type: "live_state",
        sessionId: "s-sse",
        running: false,
        goal: clearingGoal,
      }, 11 + idx * 2);
      expect(useChatStore.getState().activeGoal).toBeNull();
    }
  });

  it("正反例：stopCurrent 在 !stopped 兜底分支立即清零 activeGoal，在 stopped=true 时由后端 STOPPED 事件清零", async () => {
    // 1. !stopped（后端已无活跃运行态，前端卡残留流态与目标）：立即清零 activeGoal
    useChatStore.setState({
      activeSessionId: "s-stop-idle",
      generatingSessions: { "s-stop-idle": true },
      activeGoal: makeActiveGoal("卡住的旧目标", 1, 0),
    });
    const idleClient = {
      stopSession: vi.fn().mockResolvedValue(false),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
    } as unknown as MioBackendClient;

    await useChatStore.getState().stopCurrent(idleClient);
    expect(idleClient.stopSession).toHaveBeenCalledWith("s-stop-idle");
    expect(useChatStore.getState().activeGoal).toBeNull();
    expect(useChatStore.getState().generatingSessions["s-stop-idle"]).toBeUndefined();

    // 2. stopped=true：收到后端 LiveState(STOPPED) 后清空 activeGoal
    useChatStore.setState({
      activeSessionId: "s-stop-live",
      generatingSessions: { "s-stop-live": true },
      activeGoal: makeActiveGoal("运行中目标", 1, 3),
    });
    const liveClient = {
      stopSession: vi.fn().mockResolvedValue(true),
      getTimeline: vi.fn(),
    } as unknown as MioBackendClient;

    await useChatStore.getState().stopCurrent(liveClient);
    sendSse(liveClient, {
      type: "live_state",
      sessionId: "s-stop-live",
      running: false,
      goal: { text: "运行中目标", status: "STOPPED", turnCount: 1, maxTurns: 3, completedAt: 2000 },
    }, 50);
    expect(useChatStore.getState().activeGoal).toBeNull();
  });

  it("UI 正反例：ChatStatusStrip 准确渲染活跃目标、零英文原词/旧占位，并在目标终结瞬间同步卸载胶囊与浮层且无 render 期 setState 警告", () => {
    const consoleErrorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    const noop = vi.fn().mockResolvedValue(undefined);

    // 反例：终态/空文本/旧幻觉对象直传 ChatStatusStrip 一律不渲染任何目标胶囊
    for (const badGoal of [
      { text: "已完成不该出现", status: "COMPLETED", turnCount: 1, maxTurns: 2 },
      { text: "已停止不该出现", status: "STOPPED", turnCount: 1, maxTurns: 2 },
      { text: "已耗尽不该出现", status: "EXHAUSTED", turnCount: 2, maxTurns: 2 },
      { text: "   ", status: "ACTIVE", turnCount: 0, maxTurns: 0 },
      { title: "旧幻觉标题", status: "ACTIVE" },
    ]) {
      const { container } = render(
        <ChatStatusStrip
          generating={false}
          hasLiveParts={false}
          liveView={null}
          activeGoal={badGoal as SessionGoalInfo}
          todos={[]}
          pendingQueue={[]}
          onStopAndSendPending={noop}
          onPromotePending={noop}
          onDeletePending={noop}
        />,
      );
      expect(container.firstChild).toBeNull();
      cleanup();
    }

    // 正例：无上限目标（maxTurns=0）→ 胶囊「目标 · 巡检全仓门禁」+ 浮层「进行中 · 不限轮次」
    const { rerender, container } = render(
      <ChatStatusStrip
        generating={true}
        hasLiveParts={false}
        liveView={null}
        activeGoal={makeActiveGoal("巡检全仓门禁", 0, 0)}
        todos={[]}
        pendingQueue={[]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );

    const pill = screen.getByRole("button", { name: /目标 · 巡检全仓门禁/ });
    expect(pill).toBeTruthy();
    expect(container.textContent).not.toContain("目标 · 进行中");
    expect(container.textContent).not.toContain("目标进行中");

    fireEvent.click(pill);
    expect(screen.getByText("长程目标")).toBeTruthy();
    expect(screen.getByText("巡检全仓门禁")).toBeTruthy();
    expect(screen.getByText("进行中 · 不限轮次")).toBeTruthy();
    expect(container.textContent).not.toMatch(/ACTIVE|COMPLETED|STOPPED|EXHAUSTED/);

    // 正例：有界目标（turnCount=1, maxTurns=3）更新浮层进度文案
    rerender(
      <ChatStatusStrip
        generating={true}
        hasLiveParts={false}
        liveView={null}
        activeGoal={makeActiveGoal("巡检全仓门禁", 1, 3)}
        todos={[]}
        pendingQueue={[]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );
    expect(screen.getByText("进行中 · 续跑 1/3")).toBeTruthy();
    expect(container.textContent).not.toMatch(/ACTIVE|COMPLETED|STOPPED|EXHAUSTED/);

    // 关键正反例：浮层展开状态下 activeGoal 变为 null（流式横幅仍在）→ 胶囊与「长程目标」浮层同帧立即双卸载
    rerender(
      <ChatStatusStrip
        generating={true}
        hasLiveParts={false}
        liveView={null}
        activeGoal={null}
        todos={[]}
        pendingQueue={[]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );
    expect(screen.queryByText("长程目标")).toBeNull();
    expect(screen.queryByRole("button", { name: /目标 ·/ })).toBeNull();
    expect(screen.getByText("等待模型响应…")).toBeTruthy();

    // 后续再出现新活跃目标时，openDetail 已被 useEffect 重置，浮层默认保持收起
    rerender(
      <ChatStatusStrip
        generating={false}
        hasLiveParts={false}
        liveView={null}
        activeGoal={makeActiveGoal("新一轮长程目标", 0, 2)}
        todos={[]}
        pendingQueue={[]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );
    expect(screen.getByRole("button", { name: /目标 · 新一轮长程目标/ })).toBeTruthy();
    expect(screen.queryByText("长程目标")).toBeNull();

    // 展开后直接转为 COMPLETED 且无其他元素：整条状态栏瞬间归 null
    fireEvent.click(screen.getByRole("button", { name: /目标 · 新一轮长程目标/ }));
    expect(screen.getByText("长程目标")).toBeTruthy();
    rerender(
      <ChatStatusStrip
        generating={false}
        hasLiveParts={false}
        liveView={null}
        activeGoal={{ text: "新一轮长程目标", status: "COMPLETED", turnCount: 1, maxTurns: 2 }}
        todos={[]}
        pendingQueue={[]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );
    expect(container.firstChild).toBeNull();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });

  it("同类横扫：ObserverNodeInspector 与 observerProjector 正确识别线协议大写 TodoStatus COMPLETED", () => {
    const base = createEmptyObserverSession();
    const projected = projectObserverEvent(base, {
      seq: 7,
      timestampMs: 5000,
      event: {
        type: "todo_state",
        sessionId: "s-todo",
        items: [
          { id: "t1", text: "大写完成项", status: "COMPLETED" },
          { id: "t2", text: "小写完成项", status: "completed" },
          { id: "t3", text: "进行中项", status: "IN_PROGRESS" },
        ],
      },
    } as never);
    expect(projected.nodes.tools.summary).toBe("任务清单 2/3");

    render(
      <ObserverNodeInspector
        selectedNode="tools"
        telemetry={projected}
        messages={[]}
        liveReply={null}
        activeModel={null}
        logs={[]}
        subagents={[]}
        jobs={[]}
        onOpenSubagent={() => {}}
      />,
    );

    const upperDone = screen.getByText("大写完成项");
    const lowerDone = screen.getByText("小写完成项");
    const inProgress = screen.getByText("进行中项");
    expect(upperDone.className).toContain("line-through");
    expect(lowerDone.className).toContain("line-through");
    expect(inProgress.className).not.toContain("line-through");
  });

  it("BUG-0021: ChatStatusStrip 悬浮详情卡与状态胶囊启用实底不透明表面防透字，且保留展开/收起/Escape 与无障碍语义", () => {
    const noop = vi.fn().mockResolvedValue(undefined);
    render(
      <>
        <Surface slot="dialogSurface" data-testid="default-glass-float">
          普通毛玻璃浮层
        </Surface>
        <ChatStatusStrip
          generating={true}
          hasLiveParts={false}
          liveView={null}
          activeGoal={makeActiveGoal("核对悬浮表面可读性", 1, 3)}
          todos={[
            { id: "t1", text: "检查状态胶囊", status: "COMPLETED" },
            { id: "t2", text: "检查悬浮详情卡", status: "IN_PROGRESS" },
          ]}
          pendingQueue={[
            { id: "q1", preview: "下一条待发指令", createdAt: 1700000000000, texts: ["下一条待发指令"] },
          ]}
          onStopAndSendPending={noop}
          onPromotePending={noop}
          onDeletePending={noop}
        />
      </>,
    );

    // 反例边界：未传 opaque 的默认 Surface 不应误带 mio-surface-opaque（保护全站默认毛玻璃）
    const defaultFloat = screen.getByTestId("default-glass-float");
    expect(defaultFloat.className).toContain("mio-slot-dialog-surface");
    expect(defaultFloat.className).not.toContain("mio-surface-opaque");
    expect(defaultFloat.getAttribute("data-surface-opaque")).toBeNull();

    // 正例：四类状态胶囊（运行态 / 我的待发 / 目标 / 任务清单）均绑定实底不透明表面类
    const livePill = screen.getByText("等待模型响应…").closest("[data-surface-opaque]");
    expect(livePill).not.toBeNull();
    expect(livePill!.className).toContain("mio-slot-pill");
    expect(livePill!.className).toContain("mio-surface-opaque");

    const queueBtn = screen.getByRole("button", { name: /我的待发 1/ });
    const goalBtn = screen.getByRole("button", { name: /目标 · 核对悬浮表面可读性/ });
    const todosBtn = screen.getByRole("button", { name: /任务清单 1\/2/ });
    for (const btn of [queueBtn, goalBtn, todosBtn]) {
      expect(btn.className).toContain("mio-slot-pill");
      expect(btn.className).toContain("mio-surface-opaque");
      expect(btn.getAttribute("data-surface-opaque")).toBe("true");
      expect(btn.getAttribute("aria-expanded")).toBe("false");
    }

    // 依次打开目标 / 任务清单 / 待发浮层，校验浮层使用实底不透明 slot="float" 且 aria-expanded 同步
    fireEvent.click(goalBtn);
    const goalPopover = screen.getByRole("region", { name: "长程目标详情" });
    expect(goalPopover.className).toContain("mio-slot-folded-box-dialog");
    expect(goalPopover.className).toContain("mio-surface-opaque");
    expect(goalPopover.getAttribute("data-surface-opaque")).toBe("true");
    expect(goalBtn.getAttribute("aria-expanded")).toBe("true");
    expect(todosBtn.getAttribute("aria-expanded")).toBe("false");

    // 点击「收起」按钮可关闭浮层
    fireEvent.click(screen.getByRole("button", { name: "收起" }));
    expect(screen.queryByRole("region", { name: "长程目标详情" })).toBeNull();
    expect(goalBtn.getAttribute("aria-expanded")).toBe("false");

    // 打开任务清单浮层后按 Escape 关闭
    fireEvent.click(todosBtn);
    const todosPopover = screen.getByRole("region", { name: "任务清单详情" });
    expect(todosPopover.className).toContain("mio-surface-opaque");
    expect(todosBtn.getAttribute("aria-expanded")).toBe("true");
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("region", { name: "任务清单详情" })).toBeNull();
    expect(todosBtn.getAttribute("aria-expanded")).toBe("false");

    // 打开待发浮层后再次点击同胶囊切换收起
    fireEvent.click(queueBtn);
    const queuePopover = screen.getByRole("region", { name: "排队待发详情" });
    expect(queuePopover.className).toContain("mio-surface-opaque");
    fireEvent.click(queueBtn);
    expect(screen.queryByRole("region", { name: "排队待发详情" })).toBeNull();
  });
});
