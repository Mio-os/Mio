import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { applyPartPatches } from "@/api/partPatch";
import type { ChatMessagePart } from "@/api/types";
import { TurnProcessContent } from "@/features/chat/process/TurnProcessContent";
import { ProcessFoldRow, resolveToolCallStatus } from "@/features/chat/timeline/ProcessFoldRow";
import type { ProcessTurnSummary } from "@/features/chat/timeline/turnGrouping";
import {
  extractTurnProcessTimeline,
  type TurnTimelineSource,
} from "@/features/chat/timeline/turnProcessModel";

function makeTurn(
  turnHeadMessageId: string,
  sources: TurnTimelineSource[],
  isLiveStreaming: boolean,
): ProcessTurnSummary {
  return {
    turnHeadMessageId,
    timeline: extractTurnProcessTimeline(sources, isLiveStreaming),
    isLiveStreaming,
  };
}

function makeBaseContentProps(turn: ProcessTurnSummary) {
  return {
    turn,
    turnIndex: 1,
    turnCount: 3,
    isMobile: false,
    followLive: true,
    onToggleFollowLive: vi.fn(),
    onSelectRelativeTurn: vi.fn(),
    onJumpToProse: vi.fn(),
    onClose: vi.fn(),
  };
}

describe("tool execution semantics (PartPatch + ProcessFoldRow)", () => {
  it("applies append_tool_arguments incrementally without mutating unrelated parts", () => {
    const initial: ChatMessagePart[] = [
      { type: "text", content: "准备写文件" },
      {
        type: "tool",
        name: "workenv_write_file",
        arguments: '{"path":',
        content: "",
        running: true,
        status: "STREAMING_ARGS",
        toolCallId: "c-1",
      },
    ];
    const next = applyPartPatches(initial, [
      { type: "append_tool_arguments", index: 1, delta: '"demo.txt",' },
      { type: "append_tool_arguments", index: 1, delta: '"content":"hi"}' },
    ]);
    expect(next[0]).toBe(initial[0]);
    expect(next[1]).toEqual({
      type: "tool",
      name: "workenv_write_file",
      arguments: '{"path":"demo.txt","content":"hi"}',
      content: "",
      running: true,
      status: "STREAMING_ARGS",
      toolCallId: "c-1",
    });
  });

  it("shows live byte count while STREAMING_ARGS and preserves partial args on INTERRUPTED", () => {
    const streamingPart: Extract<ChatMessagePart, { type: "tool" }> = {
      type: "tool",
      name: "workenv_write_file",
      arguments: '{"path":"big.ts","content":"' + "a".repeat(1400),
      content: "",
      running: true,
      status: "STREAMING_ARGS",
      toolCallId: "c-stream",
    };
    const { rerender } = render(<ProcessFoldRow parts={[streamingPart]} streaming />);
    expect(screen.getByText(/正在准备 workenv_write_file 参数 · 1\.4 KB/)).toBeInTheDocument();

    // 流式中断：绝不洗白成空白成功，明确标「已中断」且展开可见残缺入参
    const interruptedPart: Extract<ChatMessagePart, { type: "tool" }> = {
      ...streamingPart,
      running: false,
      status: "INTERRUPTED",
    };
    rerender(<ProcessFoldRow parts={[interruptedPart]} streaming={false} />);
    fireEvent.click(screen.getByRole("button", { expanded: false }));
    expect(screen.getByText("已中断")).toBeInTheDocument();
    fireEvent.click(screen.getByText("workenv_write_file"));
    expect(screen.getByText(/参数生成中途中断，该工具未执行/)).toBeInTheDocument();
    expect(screen.getByText(/big\.ts/)).toBeInTheDocument();
  });

  it("keeps BACKGROUNDED status alive after turn streaming finishes and shows jobId hint", () => {
    const bgPart: Extract<ChatMessagePart, { type: "tool" }> = {
      type: "tool",
      name: "workenv_shell",
      arguments: '{"command":"cargo test"}',
      content: "命令已转后台运行：process_id=proc_99",
      running: true,
      status: "BACKGROUNDED",
      jobId: "proc_99",
      toolCallId: "c-bg",
    };
    expect(resolveToolCallStatus(bgPart, false)).toBe("BACKGROUNDED");

    render(<ProcessFoldRow parts={[bgPart]} streaming={false} />);
    expect(screen.getByText(/1 项后台运行中/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { expanded: false }));
    expect(screen.getByText("后台运行中")).toBeInTheDocument();
    fireEvent.click(screen.getByText("workenv_shell"));
    expect(screen.getByText(/后台作业 proc_99 · 完成后自动回传结果/)).toBeInTheDocument();
  });
});

describe("TurnProcessContent & TurnProcessStepRow", () => {
  it("shows live 1.4 KB STREAMING_ARGS badge/summary, preserves INTERRUPTED args & hint, and keeps BACKGROUNDED jobId hint after turn ends", () => {
    const streamingPart: Extract<ChatMessagePart, { type: "tool" }> = {
      type: "tool",
      name: "workenv_write_file",
      arguments: '{"path":"big.ts","content":"' + "a".repeat(1400),
      content: "",
      running: true,
      status: "STREAMING_ARGS",
      toolCallId: "c-stream",
    };

    const streamingTurn = makeTurn(
      "t-1",
      [{ kind: "assistant", messageId: "a-1", parts: [streamingPart] }],
      true,
    );
    const { rerender, unmount } = render(
      <TurnProcessContent {...makeBaseContentProps(streamingTurn)} />,
    );
    expect(screen.getByText("正在准备 workenv_write_file 参数 · 1.4 KB")).toBeInTheDocument();
    expect(screen.getByText("准备参数 · 1.4 KB")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /workenv_write_file/ })).toHaveAttribute(
      "aria-expanded",
      "true",
    );
    expect(screen.getByText(/big\.ts/)).toBeInTheDocument();

    const interruptedTurn = makeTurn(
      "t-1",
      [
        {
          kind: "assistant",
          messageId: "a-1",
          parts: [{ ...streamingPart, running: false, status: "INTERRUPTED" }],
        },
      ],
      false,
    );
    rerender(<TurnProcessContent {...makeBaseContentProps(interruptedTurn)} />);
    expect(screen.getByText("已中断")).toBeInTheDocument();
    const interruptedBtn = screen.getByRole("button", { name: /workenv_write_file/ });
    expect(interruptedBtn).toHaveAttribute("aria-expanded", "false");
    fireEvent.click(interruptedBtn);
    expect(interruptedBtn).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText(/参数生成中途中断，该工具未执行/)).toBeInTheDocument();
    expect(screen.getByText(/big\.ts/)).toBeInTheDocument();

    // 历史记录全新挂载的 INTERRUPTED 工具：默认折叠，手动展开后可见提示与残缺入参
    unmount();
    const freshInterrupted = render(
      <TurnProcessContent {...makeBaseContentProps(interruptedTurn)} />,
    );
    const freshBtn = screen.getByRole("button", { name: /workenv_write_file/ });
    expect(freshBtn).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByText(/参数生成中途中断，该工具未执行/)).toBeNull();
    fireEvent.click(freshBtn);
    expect(freshBtn).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText(/参数生成中途中断，该工具未执行/)).toBeInTheDocument();
    expect(screen.getByText(/big\.ts/)).toBeInTheDocument();

    const bgTurn = makeTurn(
      "t-2",
      [
        {
          kind: "assistant",
          messageId: "a-2",
          parts: [
            {
              type: "tool",
              name: "workenv_shell",
              arguments: '{"command":"cargo test"}',
              content: "命令已转后台运行：process_id=proc_99",
              running: true,
              status: "BACKGROUNDED",
              jobId: "proc_99",
              toolCallId: "c-bg",
            },
          ],
        },
      ],
      false,
    );
    freshInterrupted.rerender(<TurnProcessContent {...makeBaseContentProps(bgTurn)} />);
    expect(screen.getByText(/1 项后台运行中/)).toBeInTheDocument();
    expect(screen.getByText("后台运行中")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /workenv_shell/ }));
    expect(screen.getByText(/后台作业 proc_99 · 完成后自动回传结果/)).toBeInTheDocument();
  });

  it("auto-expands single-step pure thinking, collapses multi-step history, and auto-expands only live running step", () => {
    const singleThink = makeTurn(
      "t-single",
      [
        {
          kind: "assistant",
          messageId: "a-single",
          parts: [
            {
              type: "thinking",
              content: "单步思考正文",
              createdAt: 1000,
              finishedAt: 3200,
            },
          ],
        },
      ],
      false,
    );
    const { container, rerender } = render(
      <TurnProcessContent {...makeBaseContentProps(singleThink)} />,
    );
    expect(screen.getByRole("button", { name: /^思考 · 2\.2s/ })).toHaveAttribute(
      "aria-expanded",
      "true",
    );
    expect(screen.getByText("单步思考正文")).toBeInTheDocument();

    const completedMulti = makeTurn(
      "t-hist",
      [
        {
          kind: "assistant",
          messageId: "a-hist",
          parts: [
            { type: "thinking", content: "历史思考", createdAt: 1000, finishedAt: 2000 },
            {
              type: "tool",
              name: "read_file",
              arguments: '{"path":"a.ts"}',
              content: "done",
              running: false,
              status: "SUCCEEDED",
            },
          ],
        },
      ],
      false,
    );
    rerender(<TurnProcessContent {...makeBaseContentProps(completedMulti)} />);
    expect(screen.getByRole("button", { name: /^思考 · 1\.0s/ })).toHaveAttribute(
      "aria-expanded",
      "false",
    );
    // 跨回合共享 entry.key="think:0" 时因 key={overrideKey} 隔离，不复用上一回合已展开的 ContentReveal 实例
    expect(screen.queryByText("历史思考")).toBeNull();
    expect(screen.getByRole("button", { name: /read_file/ })).toHaveAttribute("aria-expanded", "false");
    expect(container.querySelectorAll('[data-step-connector="true"]')).toHaveLength(1);

    const liveMulti = makeTurn(
      "t-live",
      [
        {
          kind: "assistant",
          messageId: "a-live",
          parts: [
            { type: "thinking", content: "已完成思考", createdAt: 1000, finishedAt: 2000 },
            {
              type: "tool",
              name: "workenv_shell",
              arguments: '{"command":"ls"}',
              content: "",
              running: true,
              status: "RUNNING",
            },
          ],
        },
      ],
      true,
    );
    rerender(<TurnProcessContent {...makeBaseContentProps(liveMulti)} />);
    expect(screen.getByRole("button", { name: /^思考 · 1\.0s/ })).toHaveAttribute(
      "aria-expanded",
      "false",
    );
    expect(screen.getByRole("button", { name: /workenv_shell/ })).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText("执行中")).toBeInTheDocument();
  });

  it("renders prose_marker as jump button on desktop and non-button divider on mobile, and expands event_marker inline", () => {
    const onJumpToProse = vi.fn();
    const mixedTurn = makeTurn(
      "t-mixed",
      [
        {
          kind: "assistant",
          messageId: "a-mixed",
          parts: [
            { type: "thinking", content: "先看看", createdAt: 1000, finishedAt: 1500 },
            { type: "text", content: "这是中间插播的正文段落" },
            {
              type: "tool",
              name: "read_file",
              arguments: '{"path":"README.md"}',
              content: "ok",
              running: false,
              status: "SUCCEEDED",
            },
          ],
        },
        {
          kind: "intra_turn_event",
          message: {
            id: "ev-1",
            role: "User",
            source: "subagent",
            receiptPlacement: "SAME_RUN",
            createdAt: 2000,
            parts: [{ type: "text", content: "子代理汇报完整正文内容\n第二行详情" }],
          },
        },
      ],
      false,
    );

    const { container, rerender } = render(
      <TurnProcessContent
        {...makeBaseContentProps(mixedTurn)}
        isMobile={false}
        onJumpToProse={onJumpToProse}
      />,
    );

    // 桌面端 prose_marker 是可点击按钮，触发 onJumpToProse(proseAnchorKey)
    const proseBtn = screen.getByRole("button", { name: /正文 · 这是中间插播的正文段落/ });
    expect(within(proseBtn).getByText("定位")).toBeInTheDocument();
    fireEvent.click(proseBtn);
    expect(onJumpToProse).toHaveBeenCalledWith("a-mixed:batch:0");

    // 竖线连接轨道在 prose_marker 处断开：思考步骤后紧跟 prose_marker，不应渲染向下连接线
    expect(container.querySelectorAll('[data-step-connector="true"]')).toHaveLength(0);

    // event_marker 默认折叠，点击后在原地展开全文
    const eventBtn = screen.getByRole("button", { name: /子代理报告 · 同一轮继续/ });
    expect(eventBtn).toHaveAttribute("aria-expanded", "false");
    fireEvent.click(eventBtn);
    expect(eventBtn).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByText(/第二行详情/)).toBeInTheDocument();

    // 移动端 prose_marker 为非按钮分隔条，且不展示「定位」操作
    rerender(
      <TurnProcessContent
        {...makeBaseContentProps(mixedTurn)}
        isMobile={true}
        onJumpToProse={onJumpToProse}
      />,
    );
    expect(screen.queryByRole("button", { name: /正文 · 这是中间插播的正文段落/ })).toBeNull();
    expect(screen.getByText("正文 · 这是中间插播的正文段落")).toBeInTheDocument();
    expect(screen.queryByText("定位")).toBeNull();
  });

  it("handles turn switcher bounds, follow toggle, close button, and renders zero pulse/spin on stale non-live turns", () => {
    const staleTurn = makeTurn(
      "t-stale",
      [
        {
          kind: "assistant",
          messageId: "a-stale",
          parts: [
            { type: "thinking", content: "未结束的旧思考", createdAt: 1000 },
            {
              type: "tool",
              name: "workenv_shell",
              arguments: '{"command":"sleep 10"}',
              content: "",
              running: true,
              status: "RUNNING",
            },
            {
              type: "hook",
              hookId: "h-1",
              stage: "pre",
              title: "安全检查",
              running: true,
              status: "running",
            },
          ],
        },
      ],
      false,
    );

    const onSelectRelativeTurn = vi.fn();
    const onToggleFollowLive = vi.fn();
    const onClose = vi.fn();

    const { container, rerender } = render(
      <TurnProcessContent
        turn={staleTurn}
        turnIndex={0}
        turnCount={2}
        isMobile={false}
        followLive={true}
        onToggleFollowLive={onToggleFollowLive}
        onSelectRelativeTurn={onSelectRelativeTurn}
        onClose={onClose}
      />,
    );

    // Review Focus #3：非实时回合即使含未收尾的陈旧步骤，也绝不渲染旋转或脉冲指示器
    expect(container.querySelector(".animate-spin")).toBeNull();
    expect(container.querySelector(".animate-pulse")).toBeNull();
    expect(screen.getAllByText("已中断").length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText("已取消")).toBeInTheDocument();

    // 首回合禁用上一回合，点击下一回合传 +1
    expect(screen.getByRole("button", { name: "上一回合" })).toBeDisabled();
    const nextBtn = screen.getByRole("button", { name: "下一回合" });
    expect(nextBtn).not.toBeDisabled();
    fireEvent.click(nextBtn);
    expect(onSelectRelativeTurn).toHaveBeenCalledWith(1);
    expect(screen.getByText("1/2")).toBeInTheDocument();

    // 跟随切换与关闭
    fireEvent.click(screen.getByRole("button", { name: "跟随中" }));
    expect(onToggleFollowLive).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole("button", { name: "关闭执行过程" }));
    expect(onClose).toHaveBeenCalledTimes(1);

    // 末回合禁用下一回合，点击上一回合传 -1
    rerender(
      <TurnProcessContent
        turn={staleTurn}
        turnIndex={1}
        turnCount={2}
        isMobile={false}
        followLive={false}
        onToggleFollowLive={onToggleFollowLive}
        onSelectRelativeTurn={onSelectRelativeTurn}
        onClose={onClose}
      />,
    );
    expect(screen.getByRole("button", { name: "已暂停跟随" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "下一回合" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "上一回合" }));
    expect(onSelectRelativeTurn).toHaveBeenCalledWith(-1);
    expect(screen.getByText("2/2")).toBeInTheDocument();
  });

  it("applies mio-process-step-mobile (>=48px) to mobile step and event rows and moves switcher/follow controls out of mobile title row", () => {
    const mobileTurn = makeTurn(
      "t-mobile",
      [
        {
          kind: "assistant",
          messageId: "a-mobile",
          parts: [
            { type: "thinking", content: "移动思考", createdAt: 1000, finishedAt: 2500 },
            {
              type: "tool",
              name: "read_file",
              arguments: '{"path":"a.ts"}',
              content: "ok",
              running: false,
              status: "SUCCEEDED",
            },
          ],
        },
        {
          kind: "intra_turn_event",
          message: {
            id: "ev-mobile",
            role: "User",
            source: "subagent",
            receiptPlacement: "SAME_RUN",
            createdAt: 3000,
            parts: [{ type: "text", content: "移动端事件说明" }],
          },
        },
      ],
      false,
    );

    const { rerender } = render(
      <TurnProcessContent
        {...makeBaseContentProps(mobileTurn)}
        isMobile={true}
      />,
    );

    const heading = screen.getByText("执行过程");
    const titleRow = heading.parentElement as HTMLElement;
    expect(within(titleRow).getByRole("button", { name: "关闭执行过程" })).toBeInTheDocument();
    expect(within(titleRow).queryByRole("button", { name: "上一回合" })).toBeNull();
    expect(within(titleRow).queryByRole("button", { name: "下一回合" })).toBeNull();
    expect(within(titleRow).queryByRole("button", { name: "跟随中" })).toBeNull();

    const secondRow = titleRow.nextElementSibling as HTMLElement;
    expect(within(secondRow).getByRole("button", { name: "上一回合" })).toBeInTheDocument();
    expect(within(secondRow).getByRole("button", { name: "下一回合" })).toBeInTheDocument();
    expect(within(secondRow).getByText("2/3")).toBeInTheDocument();
    const mobileFollowBtn = within(secondRow).getByRole("button", { name: "跟随中" });
    expect(mobileFollowBtn).toHaveClass("min-h-mio-control-sm");

    expect(screen.getByRole("button", { name: /^思考 · 1\.5s/ })).toHaveClass(
      "mio-process-step-mobile",
    );
    expect(screen.getByRole("button", { name: /read_file/ })).toHaveClass(
      "mio-process-step-mobile",
    );
    expect(screen.getByRole("button", { name: /子代理报告 · 同一轮继续/ })).toHaveClass(
      "mio-process-step-mobile",
    );

    rerender(
      <TurnProcessContent
        {...makeBaseContentProps(mobileTurn)}
        isMobile={false}
      />,
    );
    expect(screen.getByRole("button", { name: /^思考 · 1\.5s/ })).not.toHaveClass(
      "mio-process-step-mobile",
    );
    expect(screen.getByRole("button", { name: /子代理报告 · 同一轮继续/ })).not.toHaveClass(
      "mio-process-step-mobile",
    );
  });

  it("renders 已中断 badge for stale non-live hooks with empty or in_progress status", () => {
    const staleHookTurn = makeTurn(
      "t-stale-hook",
      [
        {
          kind: "assistant",
          messageId: "a-stale-hook",
          parts: [
            {
              type: "hook",
              hookId: "h-empty",
              stage: "pre",
              title: "空状态钩子",
              detail: "",
              status: "",
              running: true,
            },
            {
              type: "hook",
              hookId: "h-progress",
              stage: "post",
              title: "进行中钩子",
              detail: "",
              status: "in_progress",
              running: true,
            },
          ],
        },
      ],
      false,
    );

    const { container } = render(
      <TurnProcessContent {...makeBaseContentProps(staleHookTurn)} />,
    );
    expect(container.querySelector(".animate-spin")).toBeNull();
    expect(container.querySelector(".animate-pulse")).toBeNull();
    expect(screen.getAllByText("已中断")).toHaveLength(2);
  });
});
