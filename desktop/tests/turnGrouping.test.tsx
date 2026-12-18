import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import { EventTriggerCard, eventTriggerTitle } from "@/features/chat/timeline/EventTriggerCard";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { usePreferencesStore } from "@/store/preferencesStore";
import {
  computeDesktopTurnMeta,
  computeDesktopTurnStep,
  isDesktopEventTrigger,
  scanDesktopTurnMeta,
} from "@/features/chat/timeline/turnGrouping";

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

describe("computeDesktopTurnMeta & EventTriggerCard", () => {
  it("keeps a single assistant header across GOAL and SAME_RUN continuations and resets on Steer/SCHEDULE/NEW_RUN/Summary", () => {
    const items = [
      msg("u1", "User", "开始排查"),
      msg("a1", "Assistant", "第一步结论", { modelId: "m1" }),
      msg("ev_goal", "User", "继续第二步", { source: "goal" }),
      msg("a2", "Assistant", "第二步结论", { modelId: "m1" }),
      msg("ev_same", "User", "子代理回报", { source: "subagent", receiptPlacement: "SAME_RUN" }),
      msg("a3", "Assistant", "最终汇报", { modelId: "m1" }),
      msg("u_steer", "User", "顺便改样式", { source: "user" }),
      msg("a4", "Assistant", "收到", { modelId: "m1" }),
      msg("a5", "Assistant", "切模型继续", { modelId: "m2" }),
      {
        streaming: false,
        message: {
          id: "sum1",
          role: "Assistant",
          parts: [{ type: "summary", content: "摘要", foldedFromId: "u1", foldedToId: "a5", createdAt: 2_000 }],
          slotOrder: 0,
          versionIndex: 0,
          isSelected: true,
          source: "user",
          createdAt: 2_000,
        },
      },
      msg("a6", "Assistant", "摘要后新回合", { modelId: "m2" }),
      msg("ev_sched", "User", "定时任务", { source: "schedule" }),
      msg("a7", "Assistant", "定时完成", { modelId: "m2" }),
      msg("ev_new", "User", "空闲回执", { source: "subagent", receiptPlacement: "NEW_RUN" }),
      msg("a8", "Assistant", "处理空闲回执", { modelId: "m2" }),
    ];

    const meta = computeDesktopTurnMeta(items, "model", "m1");
    expect(meta[0]).toEqual({ isEventTrigger: false, showAssistantHeader: false, isTurnContinuation: false });
    expect(meta[1]).toEqual({ isEventTrigger: false, showAssistantHeader: true, isTurnContinuation: false });
    expect(meta[2].isEventTrigger).toBe(true);
    expect(meta[3]).toEqual({ isEventTrigger: false, showAssistantHeader: false, isTurnContinuation: true });
    expect(meta[4].isEventTrigger).toBe(true);
    expect(meta[5]).toEqual({ isEventTrigger: false, showAssistantHeader: false, isTurnContinuation: true });
    expect(meta[6].isEventTrigger).toBe(false);
    expect(meta[7]).toEqual({ isEventTrigger: false, showAssistantHeader: true, isTurnContinuation: false });
    expect(meta[8]).toEqual({ isEventTrigger: false, showAssistantHeader: true, isTurnContinuation: false });
    expect(meta[9]).toEqual({ isEventTrigger: false, showAssistantHeader: false, isTurnContinuation: false });
    expect(meta[10]).toEqual({ isEventTrigger: false, showAssistantHeader: true, isTurnContinuation: false });
    expect(meta[11].isEventTrigger).toBe(true);
    expect(meta[12]).toEqual({ isEventTrigger: false, showAssistantHeader: true, isTurnContinuation: false });
    expect(meta[13].isEventTrigger).toBe(true);
    expect(meta[14]).toEqual({ isEventTrigger: false, showAssistantHeader: true, isTurnContinuation: false });
  });

  it("supports assistant/hidden header modes, incremental liveReply step, pagination window slice, and Turn-head deletion", () => {
    const full = [
      msg("u1", "User", "hi"),
      msg("a1", "Assistant", "part 1", { modelId: "m1" }),
      msg("a2", "Assistant", "part 2", { modelId: "m2" }),
    ];
    // Assistant header mode groups across model switches
    const assistantMode = computeDesktopTurnMeta(full, "assistant", "m1");
    expect(assistantMode[1].showAssistantHeader).toBe(true);
    expect(assistantMode[2]).toEqual({ isEventTrigger: false, showAssistantHeader: false, isTurnContinuation: true });

    // Hidden header mode suppresses all headers while still flagging continuations
    const hiddenMode = computeDesktopTurnMeta(full, "hidden", "m1");
    expect(hiddenMode[1].showAssistantHeader).toBe(false);
    expect(hiddenMode[2].showAssistantHeader).toBe(false);
    expect(hiddenMode[2].isTurnContinuation).toBe(true);

    // Incremental scan + live step matches full scan without re-scanning persisted prefix
    const prefix = scanDesktopTurnMeta(full.slice(0, 2), "model", "m1");
    const liveStep = computeDesktopTurnStep(
      msg("live", "Assistant", "streaming", { modelId: undefined }).message,
      "model",
      "m1",
      prefix.endState,
    );
    expect(liveStep.row.showAssistantHeader).toBe(false);
    expect(liveStep.row.isTurnContinuation).toBe(true);

    // Pagination boundary / Turn-head deletion promotes top visible assistant item
    const slicedMeta = computeDesktopTurnMeta(full.slice(2), "model", "m1");
    expect(slicedMeta[0].showAssistantHeader).toBe(true);
    expect(slicedMeta[0].isTurnContinuation).toBe(false);
  });

  it("renders EventTriggerCard expand/collapse for non-empty body and non-interactive header for empty body", () => {
    const enterReading = vi.fn();
    const anchor = { enterReading, onManualExpand: vi.fn() };

    const { rerender } = render(
      <ListAnchorProvider value={anchor}>
        <EventTriggerCard
          message={msg("e1", "User", "定时巡检详细报告内容", { source: "schedule" }).message}
          showDateTime={false}
        />
      </ListAnchorProvider>,
    );

    const btn = screen.getByRole("button", { name: /定时唤醒/ });
    expect(btn.getAttribute("aria-expanded")).toBe("false");
    expect(screen.queryByText("定时巡检详细报告内容")).toBeNull();

    fireEvent.click(btn);
    expect(enterReading).toHaveBeenCalledTimes(1);
    expect(btn.getAttribute("aria-expanded")).toBe("true");
    expect(screen.getByText("定时巡检详细报告内容")).toBeTruthy();

    fireEvent.click(btn);
    expect(btn.getAttribute("aria-expanded")).toBe("false");
    expect(screen.queryByText("定时巡检详细报告内容")).toBeNull();

    // Negative: empty body renders static header without button / aria-expanded
    rerender(
      <ListAnchorProvider value={anchor}>
        <EventTriggerCard
          message={msg("e_empty", "User", "", { source: "memory" }).message}
          showDateTime={false}
        />
      </ListAnchorProvider>,
    );
    expect(screen.getByText("记忆触发")).toBeTruthy();
    expect(screen.queryByRole("button")).toBeNull();
  });

  it("never classifies real user messages as event triggers and formats event titles cleanly", () => {
    expect(isDesktopEventTrigger(msg("u1", "User", "hi", { source: "USER" }).message)).toBe(false);
    expect(isDesktopEventTrigger(msg("u2", "User", "hi", { source: "  " }).message)).toBe(false);
    expect(isDesktopEventTrigger(msg("e1", "User", "wake", { source: "SCHEDULE" }).message)).toBe(true);
    expect(eventTriggerTitle(msg("e1", "User", "wake", { source: "schedule" }).message)).toBe("定时唤醒");
    expect(
      eventTriggerTitle(msg("e2", "User", "sub", { source: "subagent", receiptPlacement: "SAME_RUN" }).message),
    ).toBe("子代理报告 · 同一轮继续");
    expect(
      eventTriggerTitle(msg("e3", "User", "sub", { source: "subagent", receiptPlacement: "NEW_RUN" }).message),
    ).toBe("子代理报告 · 本批另起一轮");
  });

  it("excludes EventTriggerCard from MessageTimeline userMessageIds nav pill and keeps historical .parts reads at 0 during live streaming", () => {
    usePreferencesStore.setState({ showMessageNav: true });
    let histPartsReads = 0;
    const histAssistant = msg("a_hist", "Assistant", "历史答复").message;
    const realParts = histAssistant.parts;
    Object.defineProperty(histAssistant, "parts", {
      configurable: true,
      enumerable: true,
      get() {
        histPartsReads += 1;
        return realParts;
      },
    });
    const schedOnlyMessages = [
      msg("ev_sched", "User", "定时唤醒巡检", { source: "schedule" }).message,
      histAssistant,
    ];
    const noop = {
      onEditMessage: async () => true,
      onResetAfter: () => {},
      onUnfoldSummary: () => {},
      onDelete: () => {},
      onSelectVersion: () => {},
      onA2uiAction: () => {},
    };
    const { rerender } = render(
      <MessageTimeline
        sessionId="s-event-nav"
        messages={schedOnlyMessages}
        models={[]}
        versions={{}}
        liveReply={{
          replyId: "live-1",
          startedAt: 2_000,
          parts: [{ type: "text", content: "块1" }],
        }}
        loading={false}
        autoFollow={true}
        {...noop}
      />,
    );
    // EventTriggerCard rendered (not user bubble), and userMessageIds is empty -> nav pill ("上一条提问") must NOT mount!
    expect(screen.getByText("定时唤醒")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "上一条提问" })).toBeNull();

    histPartsReads = 0;
    for (let step = 2; step <= 5; step++) {
      rerender(
        <MessageTimeline
          sessionId="s-event-nav"
          messages={schedOnlyMessages}
          models={[]}
          versions={{}}
          liveReply={{
            replyId: "live-1",
            startedAt: 2_000,
            parts: [{ type: "text", content: `块${step}` }],
          }}
          loading={false}
          autoFollow={true}
          {...noop}
        />,
      );
    }
    expect(histPartsReads).toBe(0);
  });
});
