import { describe, expect, it } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import { applyPartPatches } from "@/api/partPatch";
import type { ChatMessagePart } from "@/api/types";
import { ProcessFoldRow, resolveToolCallStatus } from "@/features/chat/timeline/ProcessFoldRow";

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
