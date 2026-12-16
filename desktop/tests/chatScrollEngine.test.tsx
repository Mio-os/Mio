import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import {
  FollowState,
  clearAllSavedScrolls,
  readSavedScroll,
  writeSavedScroll,
} from "@/features/chat/timeline/chatScrollEngine";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { ProcessFoldRow } from "@/features/chat/timeline/ProcessFoldRow";
import { TopStageAnchor } from "@/features/chat/timeline/topStageAnchor";
import { notifyNodeScopeReset } from "@/store/nodeScopeReset";
import { usePreferencesStore } from "@/store/preferencesStore";

function makeMsg(id: string, role: "User" | "Assistant", text: string): ChatMessage {
  return {
    id,
    role,
    parts: [{ type: "text", content: text }],
    createdAt: 1_700_000_000_000,
  };
}

describe("桌面端主聊天滚动底座与防跳约束（Phase 1 + Phase 2）", () => {
  afterEach(() => {
    clearAllSavedScrolls();
    usePreferencesStore.setState({ pinUserMessage: false, autoScroll: true });
    vi.restoreAllMocks();
  });

  it("FollowState 严格对齐安卓三态：点开暂停跟底 → 撑高保持 → 收起静默复跟，显式阅读绝不自动复跟", () => {
    const f = new FollowState(true);
    expect(f.isFollowing).toBe(true);

    // 1) 底部点开思考：立即暂停跟底，首帧尚未撑破视口（overhang=0）绝不提前复跟
    expect(f.pauseForExpansion()).toBe(true);
    expect(f.isFollowing).toBe(false);
    expect(f.onLayout(0)).toBe(false);
    expect(f.isFollowing).toBe(false);

    // 2) 思考内容撑破视口：清除 awaitingGrowth，仍保持脱离态
    expect(f.onLayout(260)).toBe(false);
    expect(f.isFollowing).toBe(false);

    // 3) 收起后高度缩回视口底带内：静默复跟
    expect(f.onLayout(0)).toBe(true);
    expect(f.isFollowing).toBe(true);

    // 4) 短会话内点开短思考（始终 overhang=0）再收起：onManualCollapse 干净复跟不卡死
    f.pauseForExpansion();
    expect(f.onLayout(0)).toBe(false);
    expect(f.onManualCollapse(0)).toBe(true);
    expect(f.isFollowing).toBe(true);

    // 5) 显式阅读态（切版本/选字/摘要/A2UI）：即使布局收缩或收起也绝不自动复跟
    f.holdRead();
    expect(f.isExplicitReading).toBe(true);
    expect(f.onLayout(0)).toBe(false);
    expect(f.onManualCollapse(0)).toBe(false);
    expect(f.isFollowing).toBe(false);

    // 6) 只有用户真实滚回底带（<=12px）或显式点回底才恢复跟随
    expect(f.onUserScroll(8, false)).toBe(true);
    expect(f.isFollowing).toBe(true);

    // 7) 滞回带防抖：上滑 <=28px 不误脱，超过 28px 立刻脱跟
    expect(f.onUserScroll(20, true)).toBe(false);
    expect(f.isFollowing).toBe(true);
    expect(f.onUserScroll(36, true)).toBe(true);
    expect(f.isFollowing).toBe(false);
  });

  it("TopStageAnchor 1:1 复现安卓 2×2 置顶舞台：超长截顶 120px、乐观 ID 接管、满屏交棒不塌底", () => {
    const stage = new TopStageAnchor();
    stage.beginPin("optimistic-u1", 640);
    expect(stage.isActive).toBe(true);
    expect(stage.lastRowMinHeightPx).toBe(640);
    expect(stage.holdsTailInStage(0)).toBe(true);

    // 乐观用户消息落库换真 ID，舞台不丢
    stage.adoptMessageId("u1");
    expect(stage.messageId).toBe("u1");

    // 超长用户消息（280px）计算顶出偏移 = 280 - 120 = 160px
    expect(stage.computeAnchorOffset(280)).toBe(160);
    stage.finishProgrammaticScroll("u1", false);
    expect(stage.pinned).toBe(true);

    // AI 首包入列（锚点顶到回复顶距 290px，回复目前自然高 180px）：扣减距离并继续托住舞台
    const r1 = stage.onLayout({
      viewportHeightPx: 760,
      bottomPaddingPx: 120,
      anchorTopPx: 100,
      anchorNaturalHeightPx: 280,
      lastRowTopPx: 390,
      lastRowNaturalHeightPx: 180,
      lastRowIsAnchor: false,
      overhangPx: 0,
    });
    expect(r1.overflowed).toBe(false);
    expect(stage.lastRowMinHeightPx).toBe(640 + 160 - 290);
    expect(stage.holdsTailInStage(0)).toBe(true);

    // AI 回复撑破舞台（自然高 620 > minHeight 510 且 overhang > 1.5）：释放 pinned 交棒跟底，同时保留 minHeight 防收起塌底
    const r2 = stage.onLayout({
      viewportHeightPx: 760,
      bottomPaddingPx: 120,
      anchorTopPx: 100,
      anchorNaturalHeightPx: 280,
      lastRowTopPx: 390,
      lastRowNaturalHeightPx: 620,
      lastRowIsAnchor: false,
      overhangPx: 110,
    });
    expect(r2.overflowed).toBe(true);
    expect(stage.pinned).toBe(false);
    expect(stage.lastRowMinHeightPx).toBe(510);
  });

  it("SavedScroll 按会话记忆位置并在切换节点时自动清空隔离", () => {
    writeSavedScroll("s1", { kind: "anchor", messageId: "m5", offsetPx: 24 });
    writeSavedScroll("s2", { kind: "bottom" });
    expect(readSavedScroll("s1")).toEqual({ kind: "anchor", messageId: "m5", offsetPx: 24 });
    expect(readSavedScroll("s2")).toEqual({ kind: "bottom" });

    notifyNodeScopeReset("node-b");
    expect(readSavedScroll("s1")).toBeNull();
    expect(readSavedScroll("s2")).toBeNull();
  });

  it("底部点开 ProcessFoldRow 思考折叠行时，展开前立即触发 onManualExpand 且显示实时/完成耗时文案", () => {
    const onManualExpand = vi.fn();
    const onManualCollapse = vi.fn();
    const enterReading = vi.fn();

    render(
      <ListAnchorProvider value={{ onManualExpand, onManualCollapse, enterReading }}>
        <ProcessFoldRow
          parts={[
            {
              type: "thinking",
              content: "先分析用户问题",
              createdAt: 1000,
              finishedAt: 4500,
            },
            {
              type: "tool",
              name: "web_search",
              arguments: '{"q":"mio"}',
              content: "ok",
              running: false,
            },
          ]}
          streaming={false}
        />
      </ListAnchorProvider>,
    );

    const headerBtn = screen.getByRole("button", { name: /已思考 3\.5 秒 · 1 次工具/ });
    expect(headerBtn).toHaveAttribute("aria-expanded", "false");

    fireEvent.click(headerBtn);
    expect(onManualExpand).toHaveBeenCalledTimes(1);
    expect(headerBtn).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText("先分析用户问题")).toBeInTheDocument();

    // 再次点击收起触发 onManualCollapse
    fireEvent.click(headerBtn);
    expect(onManualCollapse).toHaveBeenCalledTimes(1);
    expect(headerBtn).toHaveAttribute("aria-expanded", "false");
  });

  it("MessageBubble 流式期保留同高底栏占位防收尾跳动，且纯开场白切换版本 < 1/2 > 触发 enterReading", () => {
    const onManualExpand = vi.fn();
    const onManualCollapse = vi.fn();
    const enterReading = vi.fn();
    const onSelectVersion = vi.fn();

    const msg = makeMsg("a2", "Assistant", "第二版开场白");
    const { container, rerender } = render(
      <ListAnchorProvider value={{ onManualExpand, onManualCollapse, enterReading }}>
        <MessageBubble
          message={msg}
          versions={["a1", "a2"]}
          isGreeting={true}
          streaming={true}
          onSelectVersion={onSelectVersion}
        />
      </ListAnchorProvider>,
    );

    // 流式期存在等高占位行
    expect(container.querySelector('[data-streaming-footer-placeholder="true"]')).not.toBeNull();

    // 落库同帧切换为真实操作栏，点击上一版本必须先锁阅读态
    rerender(
      <ListAnchorProvider value={{ onManualExpand, onManualCollapse, enterReading }}>
        <MessageBubble
          message={msg}
          versions={["a1", "a2"]}
          isGreeting={true}
          streaming={false}
          onSelectVersion={onSelectVersion}
        />
      </ListAnchorProvider>,
    );
    expect(container.querySelector('[data-streaming-footer-placeholder="true"]')).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "上一版本" }));
    expect(enterReading).toHaveBeenCalledTimes(1);
    expect(onSelectVersion).toHaveBeenCalledWith("a1");
  });

  it("MessageTimeline 对超长会话按最近 80 条窗口分页并支持点击前插更早历史，且已彻底移除旧顶部浮条", () => {
    const msgs: ChatMessage[] = Array.from({ length: 95 }, (_, i) =>
      makeMsg(`m-${i}`, i % 2 === 0 ? "User" : "Assistant", `第 ${i} 条消息`),
    );

    render(
      <MessageTimeline
        sessionId="s-long"
        messages={msgs}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onRegenerate={() => {}}
        onEditMessage={async () => true}
        onResetAfter={() => {}}
        onUnfoldSummary={() => {}}
        onDelete={() => {}}
        onSelectVersion={() => {}}
        onA2uiAction={() => {}}
      />,
    );

    expect(screen.getByText("加载更早消息（剩余 15 条）")).toBeInTheDocument();
    expect(screen.queryByText("第 0 条消息")).not.toBeInTheDocument();
    expect(screen.getByText("第 94 条消息")).toBeInTheDocument();

    fireEvent.click(screen.getByText("加载更早消息（剩余 15 条）"));
    expect(screen.queryByText(/加载更早消息/)).not.toBeInTheDocument();
    expect(screen.getByText("第 0 条消息")).toBeInTheDocument();
  });
});
