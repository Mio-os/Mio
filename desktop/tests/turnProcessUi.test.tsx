import { createRef } from "react";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import type { ProcessTurnSummary } from "@/features/chat/timeline/turnGrouping";
import { usePreferencesStore } from "@/store/preferencesStore";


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
  cleanup();
  vi.useRealTimers();
  usePreferencesStore.setState({ assistantHeaderMode: "model", showMessageBubble: true });
});

describe("TurnProcessPill, pure assistant batch bubbles & MessageTimeline integration", () => {
  const noopHandlers = {
    onEditMessage: async () => true,
    onResetAfter: () => {},
    onUnfoldSummary: () => {},
    onDelete: () => {},
    onSelectVersion: () => {},
    onA2uiAction: () => {},
  };

  it("hides thinking inline, renders TurnProcessPill in header, and calls onOpenProcess on click", () => {
    const onOpenProcess = vi.fn();
    const onProcessTurnsChange = vi.fn<(turns: ProcessTurnSummary[]) => void>();
    const assistantMsg = msg("a-proc", "Assistant", "", {
      parts: [
        { type: "thinking", content: "内部思考", createdAt: 1_000, finishedAt: 2_000 },
        { type: "text", content: "最终回答" },
      ],
    }).message;

    render(
      <MessageTimeline
        sessionId="s-pill"
        messages={[msg("u1", "User", "问题").message, assistantMsg]}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        inspectedTurnHeadId="a-proc"
        onOpenProcess={onOpenProcess}
        onProcessTurnsChange={onProcessTurnsChange}
        {...noopHandlers}
      />,
    );

    expect(screen.getByText("最终回答")).toBeTruthy();
    expect(screen.queryByText("内部思考")).toBeNull();
    const pill = screen.getByTestId("turn-process-pill:a-proc");
    expect(pill.getAttribute("aria-pressed")).toBe("true");
    fireEvent.click(pill);
    expect(onOpenProcess).toHaveBeenCalledTimes(1);
    expect(onOpenProcess).toHaveBeenCalledWith("a-proc");
    expect(onProcessTurnsChange).toHaveBeenCalled();
    expect(onProcessTurnsChange.mock.calls[0][0][0].turnHeadMessageId).toBe("a-proc");
  });

  it("still renders TurnProcessPill when assistantHeaderMode is hidden and message hasProcess", () => {
    usePreferencesStore.setState({ assistantHeaderMode: "hidden" });
    const onOpenProcess = vi.fn();
    const assistantMsg = msg("a-hidden", "Assistant", "", {
      parts: [
        { type: "thinking", content: "隐藏头像模式思考", createdAt: 1_000, finishedAt: 1_500 },
        { type: "text", content: "正文" },
      ],
    }).message;

    render(
      <MessageTimeline
        sessionId="s-hidden"
        messages={[assistantMsg]}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onOpenProcess={onOpenProcess}
        {...noopHandlers}
      />,
    );

    const pill = screen.getByTestId("turn-process-pill:a-hidden");
    expect(pill).toBeTruthy();
    expect(pill.getAttribute("aria-pressed")).toBe("false");
    fireEvent.click(pill);
    expect(onOpenProcess).toHaveBeenCalledWith("a-hidden");
  });

  it("renders a single unified assistant bubble with per-segment data-prose-anchor keys for interleaved thinking/text/tool/text", () => {
    const assistantMsg = msg("a-interleaved", "Assistant", "", {
      parts: [
        { type: "thinking", content: "分析", createdAt: 1_000, finishedAt: 1_500 },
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
        {
          type: "tool",
          name: "grep",
          arguments: "{}",
          content: "ok",
          running: false,
          status: "SUCCEEDED",
        },
        { type: "image", url: "https://example.com/tool-echo.png" },
        { type: "text", content: "第三段" },
      ],
    }).message;

    const { container } = render(
      <MessageTimeline
        sessionId="s-batches"
        messages={[assistantMsg]}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onOpenProcess={() => {}}
        {...noopHandlers}
      />,
    );

    const assistantBubbles = container.querySelectorAll(".mio-slot-assistant-bubble");
    expect(assistantBubbles).toHaveLength(1);
    expect(assistantBubbles[0].className).toContain("rounded-mio-xl");
    expect(assistantBubbles[0].className).toContain("rounded-tl-mio-xs");
    expect(assistantBubbles[0].className).not.toContain("rounded-b-mio-xs");

    const seg0 = assistantBubbles[0].querySelector('[data-prose-anchor="a-interleaved:batch:0"]');
    const seg1 = assistantBubbles[0].querySelector('[data-prose-anchor="a-interleaved:batch:1"]');
    const seg2 = assistantBubbles[0].querySelector('[data-prose-anchor="a-interleaved:batch:2"]');
    expect(seg0?.textContent).toContain("第一段");
    expect(seg1?.textContent).toContain("第二段");
    expect(seg2?.textContent).toContain("第三段");
    expect(container.textContent).not.toContain("read_file");
    expect(assistantBubbles[0].querySelector('img[src="https://example.com/tool-echo.png"]')).toBeNull();
  });

  it("keeps multi-message continuation bubbles separated while merging intra-message steps into one bubble each", () => {
    const messages = [
      msg("u1", "User", "开始").message,
      msg("a1", "Assistant", "", {
        modelId: "m1",
        parts: [
          { type: "text", content: "续跑前第一段" },
          { type: "tool", name: "read_file", arguments: "{}", content: "ok", running: false, status: "SUCCEEDED" },
          { type: "text", content: "续跑前第二段" },
        ],
      }).message,
      msg("ev_goal", "User", "目标续跑触发", { source: "goal" }).message,
      msg("a2", "Assistant", "", {
        modelId: "m1",
        parts: [
          { type: "text", content: "续跑后第一段" },
          { type: "tool", name: "grep", arguments: "{}", content: "ok", running: false, status: "SUCCEEDED" },
          { type: "text", content: "续跑后第二段" },
        ],
      }).message,
    ];

    const { container } = render(
      <MessageTimeline
        sessionId="s-multi-msg-single-bubble"
        messages={messages}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onOpenProcess={() => {}}
        {...noopHandlers}
      />,
    );

    const assistantBubbles = container.querySelectorAll(".mio-slot-assistant-bubble");
    expect(assistantBubbles).toHaveLength(2);
    expect(assistantBubbles[0].textContent).toContain("续跑前第一段");
    expect(assistantBubbles[0].textContent).toContain("续跑前第二段");
    expect(assistantBubbles[0].className).toContain("rounded-b-mio-xs");
    expect(assistantBubbles[1].textContent).toContain("续跑后第一段");
    expect(assistantBubbles[1].textContent).toContain("续跑后第二段");
    expect(assistantBubbles[1].className).toContain("rounded-t-mio-xs");
  });

  it("preserves first segment DOM node identity when a streaming message grows from 1 prose segment to 2 after a tool call", () => {
    const u1 = msg("u1", "User", "开始").message;
    const { container, rerender } = render(
      <MessageTimeline
        sessionId="s-stream-seg-stability"
        messages={[u1]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={{
          replyId: "live-seg",
          startedAt: 1_000,
          parts: [{ type: "text", content: "先检查一下代码。" }],
        }}
        loading={false}
        autoFollow={true}
        onOpenProcess={() => {}}
        {...noopHandlers}
      />,
    );

    const firstBubbleBefore = container.querySelector(".mio-slot-assistant-bubble");
    const firstParagraphBefore = screen.getByText("先检查一下代码。");
    expect(firstBubbleBefore?.getAttribute("data-prose-anchor")).toBe("live-seg:batch:0");

    rerender(
      <MessageTimeline
        sessionId="s-stream-seg-stability"
        messages={[u1]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={{
          replyId: "live-seg",
          startedAt: 1_000,
          parts: [
            { type: "text", content: "先检查一下代码。" },
            { type: "tool", name: "read_file", arguments: "{}", content: "ok", running: false, status: "SUCCEEDED" },
            { type: "text", content: "查完了，结论如下。" },
          ],
        }}
        loading={false}
        autoFollow={true}
        onOpenProcess={() => {}}
        {...noopHandlers}
      />,
    );

    const bubblesAfter = container.querySelectorAll(".mio-slot-assistant-bubble");
    expect(bubblesAfter).toHaveLength(1);
    expect(bubblesAfter[0]).toBe(firstBubbleBefore);
    expect(screen.getByText("先检查一下代码。")).toBe(firstParagraphBefore);
    expect(bubblesAfter[0].getAttribute("data-prose-anchor")).toBeNull();
    expect(bubblesAfter[0].querySelector('[data-prose-anchor="live-seg:batch:0"]')).toBeTruthy();
    expect(bubblesAfter[0].querySelector('[data-prose-anchor="live-seg:batch:1"]')).toBeTruthy();
  });

  it("suppresses folded EventTriggerCard, regenerates tail turn head directly, and deletes whole multi-message turn", () => {
    const onRegenerate = vi.fn();
    const onDeleteTurn = vi.fn();
    const messages = [
      msg("u1", "User", "开始").message,
      msg("a1", "Assistant", "前段", { modelId: "m1" }).message,
      msg("ev_goal", "User", "推进目标", { source: "goal" }).message,
      msg("a2", "Assistant", "尾段", { modelId: "m1" }).message,
    ];

    const { container } = render(
      <MessageTimeline
        sessionId="s-turn-actions"
        messages={messages}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onOpenProcess={() => {}}
        onRegenerate={onRegenerate}
        onDeleteTurn={onDeleteTurn}
        {...noopHandlers}
      />,
    );

    expect(screen.queryByText("目标推进")).toBeNull();
    expect(screen.queryByText("推进目标")).toBeNull();

    const tailRow = container.querySelector('[data-message-id="a2"]') as HTMLElement;
    expect(tailRow).toBeTruthy();

    // Regenerate on tail turn targets turn head "a1" directly with NO confirm dialog
    fireEvent.click(within(tailRow).getByRole("button", { name: "重新生成" }));
    expect(onRegenerate).toHaveBeenCalledTimes(1);
    expect(onRegenerate).toHaveBeenCalledWith("a1");
    expect(screen.queryByText("重新生成并清空后续对话")).toBeNull();

    // Delete on multi-message turn opens whole-turn confirm and calls onDeleteTurn(["a1", "ev_goal", "a2"])
    fireEvent.click(within(tailRow).getByRole("button", { name: "删除" }));
    expect(screen.getByText(/共 3 条内部记录/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "确认删除" }));
    expect(onDeleteTurn).toHaveBeenCalledTimes(1);
    expect(onDeleteTurn).toHaveBeenCalledWith(["a1", "ev_goal", "a2"]);
  });

  it("renders all non-text visible blocks in order inside one assistant bubble while keeping tool-echo images out", () => {
    const assistantMsg = msg("a-rich-single", "Assistant", "", {
      parts: [
        { type: "text", content: "第一段引导语" },
        {
          type: "tool",
          name: "screenshot",
          arguments: "{}",
          content: "ok",
          running: false,
          status: "SUCCEEDED",
        },
        { type: "image", url: "https://example.com/echo-hidden.png" },
        { type: "text", content: "第二段说明文字" },
        {
          type: "web_search",
          report: {
            queries: ["mio single bubble"],
            sources: [{ title: "Mio 检索来源", url: "https://example.com/mio" }],
            status: "done",
          },
        },
        {
          type: "a2ui",
          raw: JSON.stringify({
            createSurface: { surfaceId: "s1", catalogId: "mio.standard" },
            updateComponents: {
              surfaceId: "s1",
              components: [{ id: "root", component: "Text", text: "A2UI内嵌卡片正文" }],
            },
          }),
        },
        {
          type: "mcp_app",
          serverId: "srv-1",
          toolName: "open_chart",
          resourceUri: "ui://chart/1",
          title: "互动图表应用",
          arguments: "{}",
          resultJson: "{}",
        },
        { type: "document", url: "mio://doc/spec.pdf", fileName: "architecture-spec.pdf" },
        { type: "image", url: "https://example.com/prose-visible.png" },
      ],
    }).message;

    const { container } = render(
      <MessageTimeline
        sessionId="s-rich-single"
        messages={[assistantMsg]}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onOpenProcess={() => {}}
        {...noopHandlers}
      />,
    );

    const bubbles = container.querySelectorAll(".mio-slot-assistant-bubble");
    expect(bubbles).toHaveLength(1);
    const bubble = bubbles[0];
    expect(bubble.querySelector('img[src="https://example.com/echo-hidden.png"]')).toBeNull();

    const text1 = within(bubble as HTMLElement).getByText("第一段引导语");
    const text2 = within(bubble as HTMLElement).getByText("第二段说明文字");
    const searchEl = within(bubble as HTMLElement).getByText(/mio single bubble/);
    const a2uiEl = bubble.querySelector('[style*="--a2ui-color-background"]');
    expect(a2uiEl).toBeTruthy();
    const mcpEl = within(bubble as HTMLElement).getByText("互动图表应用");
    const docEl = within(bubble as HTMLElement).getByText("architecture-spec.pdf");
    const proseImg = bubble.querySelector('img[src="https://example.com/prose-visible.png"]');
    expect(proseImg).toBeTruthy();

    const ordered: Node[] = [text1, text2, searchEl, a2uiEl!, mcpEl, docEl, proseImg!];
    for (let i = 0; i < ordered.length - 1; i++) {
      expect(ordered[i].compareDocumentPosition(ordered[i + 1]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    }
  });

  it("wires jumpToProseRef to scrollIntoView and flash multiple segment anchors inside one bubble", () => {
    vi.useFakeTimers();
    const jumpToProseRef = createRef<((key: string) => void) | null>();
    const assistantMsg = msg("a-jump", "Assistant", "", {
      parts: [
        { type: "text", content: "第一段" },
        {
          type: "tool",
          name: "read_file",
          arguments: "{}",
          content: "ok",
          running: false,
          status: "SUCCEEDED",
        },
        { type: "text", content: "第二段" },
        {
          type: "tool",
          name: "grep",
          arguments: "{}",
          content: "ok",
          running: false,
          status: "SUCCEEDED",
        },
        { type: "text", content: "第三段" },
      ],
    }).message;

    const { container } = render(
      <MessageTimeline
        sessionId="s-jump"
        messages={[assistantMsg]}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        jumpToProseRef={jumpToProseRef}
        onOpenProcess={() => {}}
        {...noopHandlers}
      />,
    );

    const batch0 = container.querySelector('[data-prose-anchor="a-jump:batch:0"]') as HTMLElement;
    const batch1 = container.querySelector('[data-prose-anchor="a-jump:batch:1"]') as HTMLElement;
    const scroll0 = vi.fn();
    const scroll1 = vi.fn();
    batch0.scrollIntoView = scroll0;
    batch1.scrollIntoView = scroll1;

    expect(jumpToProseRef.current).toBeTypeOf("function");
    jumpToProseRef.current?.("a-jump:batch:0");
    expect(scroll0).toHaveBeenCalledTimes(1);
    expect(batch0.classList.contains("mio-prose-anchor-flash")).toBe(true);

    jumpToProseRef.current?.("a-jump:batch:1");
    expect(scroll1).toHaveBeenCalledTimes(1);
    expect(batch0.classList.contains("mio-prose-anchor-flash")).toBe(false);
    expect(batch1.classList.contains("mio-prose-anchor-flash")).toBe(true);

    vi.advanceTimersByTime(1200);
    expect(batch1.classList.contains("mio-prose-anchor-flash")).toBe(false);
  });

  it("renders no empty bubble shell for pure-process turn and suppresses bottom waiting spinner when tail pill is running", () => {
    const pureProc = msg("a-only-proc", "Assistant", "", {
      parts: [{ type: "thinking", content: "思考中", createdAt: 1_000 }],
    }).message;

    const { container } = render(
      <MessageTimeline
        sessionId="s-pure-proc"
        messages={[pureProc]}
        models={[]}
        versions={{}}
        liveReply={null}
        sessionBusy={true}
        loading={false}
        autoFollow={true}
        onOpenProcess={() => {}}
        {...noopHandlers}
      />,
    );

    expect(screen.getByTestId("turn-process-pill:a-only-proc")).toBeTruthy();
    expect(container.querySelector("[data-prose-anchor]")).toBeNull();
    expect(screen.queryByText("等待模型响应…")).toBeNull();
  });

  it("renders assistant summary card content, header, and unfold button", () => {
    const onUnfoldSummary = vi.fn();
    const summaryMsg: ChatMessage = {
      id: "sum-1",
      role: "Assistant",
      parts: [
        {
          type: "summary",
          content: "前 20 轮排查结论已压缩",
          foldedFromId: "u1",
          foldedToId: "a10",
          createdAt: 2_000,
        },
      ],
      slotOrder: 0,
      versionIndex: 0,
      isSelected: true,
      source: "user",
      createdAt: 2_000,
    };

    render(
      <MessageTimeline
        sessionId="s-summary"
        messages={[summaryMsg]}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        {...noopHandlers}
        onUnfoldSummary={onUnfoldSummary}
      />,
    );

    expect(screen.getByText("上下文压缩摘要")).toBeTruthy();
    expect(screen.getByText("前 20 轮排查结论已压缩")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "展开原文" }));
    expect(onUnfoldSummary).toHaveBeenCalledTimes(1);
    expect(onUnfoldSummary).toHaveBeenCalledWith("sum-1");
  });

  it("renders waiting and retry status for empty liveReply (parts: [])", () => {
    const emptyLive = {
      replyId: "live-empty",
      startedAt: 1_000,
      parts: [],
    };
    const { rerender } = render(
      <MessageTimeline
        sessionId="s1"
        messages={[msg("u1", "User", "你好").message]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={emptyLive}
        loading={false}
        autoFollow={true}
        {...noopHandlers}
      />,
    );
    expect(screen.getByText("等待模型响应…")).toBeTruthy();

    rerender(
      <MessageTimeline
        sessionId="s1"
        messages={[msg("u1", "User", "你好").message]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={emptyLive}
        liveView={{ retry: { attempt: 1, maxAttempts: 3, reason: "429" } }}
        loading={false}
        autoFollow={true}
        {...noopHandlers}
      />,
    );
    expect(screen.getByText("正在重试 1/3 · 429")).toBeTruthy();
  });

  it("re-emits onProcessTurnsChange when live thinking/tool step content grows, but not on pure trailing prose growth", () => {
    const onProcessTurnsChange = vi.fn<(turns: ProcessTurnSummary[]) => void>();
    const u1 = msg("u1", "User", "开始").message;
    const { rerender } = render(
      <MessageTimeline
        sessionId="s-live-sig"
        messages={[u1]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={{
          replyId: "live-sig",
          startedAt: 1_000,
          parts: [{ type: "thinking", content: "第一步", createdAt: 1_000 }],
        }}
        loading={false}
        autoFollow={true}
        onProcessTurnsChange={onProcessTurnsChange}
        {...noopHandlers}
      />,
    );
    expect(onProcessTurnsChange).toHaveBeenCalledTimes(1);

    rerender(
      <MessageTimeline
        sessionId="s-live-sig"
        messages={[u1]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={{
          replyId: "live-sig",
          startedAt: 1_000,
          parts: [{ type: "thinking", content: "第一步，补充分析", createdAt: 1_000 }],
        }}
        loading={false}
        autoFollow={true}
        onProcessTurnsChange={onProcessTurnsChange}
        {...noopHandlers}
      />,
    );
    expect(onProcessTurnsChange).toHaveBeenCalledTimes(2);

    rerender(
      <MessageTimeline
        sessionId="s-live-sig"
        messages={[u1]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={{
          replyId: "live-sig",
          startedAt: 1_000,
          parts: [
            { type: "thinking", content: "第一步，补充分析", createdAt: 1_000, finishedAt: 1_500 },
            { type: "tool", name: "read_file", arguments: "{}", content: "a", running: true, status: "RUNNING" },
          ],
        }}
        loading={false}
        autoFollow={true}
        onProcessTurnsChange={onProcessTurnsChange}
        {...noopHandlers}
      />,
    );
    expect(onProcessTurnsChange).toHaveBeenCalledTimes(3);

    rerender(
      <MessageTimeline
        sessionId="s-live-sig"
        messages={[u1]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={{
          replyId: "live-sig",
          startedAt: 1_000,
          parts: [
            { type: "thinking", content: "第一步，补充分析", createdAt: 1_000, finishedAt: 1_500 },
            { type: "tool", name: "read_file", arguments: "{}", content: "ab", running: true, status: "RUNNING" },
            { type: "text", content: "输出1" },
          ],
        }}
        loading={false}
        autoFollow={true}
        onProcessTurnsChange={onProcessTurnsChange}
        {...noopHandlers}
      />,
    );
    expect(onProcessTurnsChange).toHaveBeenCalledTimes(4);

    // Pure trailing prose growth after the last process step must NOT re-emit
    rerender(
      <MessageTimeline
        sessionId="s-live-sig"
        messages={[u1]}
        models={[]}
        versions={{}}
        sessionBusy={true}
        liveReply={{
          replyId: "live-sig",
          startedAt: 1_000,
          parts: [
            { type: "thinking", content: "第一步，补充分析", createdAt: 1_000, finishedAt: 1_500 },
            { type: "tool", name: "read_file", arguments: "{}", content: "ab", running: true, status: "RUNNING" },
            { type: "text", content: "输出12345" },
          ],
        }}
        loading={false}
        autoFollow={true}
        onProcessTurnsChange={onProcessTurnsChange}
        {...noopHandlers}
      />,
    );
    expect(onProcessTurnsChange).toHaveBeenCalledTimes(4);
  });

  it("copies full multi-message raw turn text even when display regex transforms the tail message", () => {
    const writeText = vi.fn(async () => {});
    const prevClipboard = Object.getOwnPropertyDescriptor(navigator, "clipboard");
    Object.defineProperty(navigator, "clipboard", {
      value: { writeText },
      configurable: true,
    });
    try {
      const messages = [
        msg("u1", "User", "问题").message,
        msg("a1", "Assistant", "前半原始文本", { modelId: "m1" }).message,
        msg("a2", "Assistant", "尾段RAW文本", { modelId: "m1" }).message,
      ];
      const { container } = render(
        <MessageTimeline
          sessionId="s-copy-regex"
          messages={messages}
          models={[]}
          versions={{}}
          displayRegexScripts={[
            {
              id: "rx-1",
              name: "replace-raw",
              scope: "GLOBAL",
              findRegex: "RAW",
              replaceString: "DISPLAY",
              trimStrings: [],
              placement: ["AI_OUTPUT"],
              disabled: false,
              sortOrder: 0,
            },
          ]}
          liveReply={null}
          loading={false}
          autoFollow={true}
          {...noopHandlers}
        />,
      );

      expect(screen.getByText("尾段DISPLAY文本")).toBeTruthy();
      const tailRow = container.querySelector('[data-message-id="a2"]') as HTMLElement;
      fireEvent.click(within(tailRow).getByRole("button", { name: "复制正文" }));
      expect(writeText).toHaveBeenCalledTimes(1);
      expect(writeText).toHaveBeenCalledWith("前半原始文本\n\n尾段RAW文本");
    } finally {
      if (prevClipboard) {
        Object.defineProperty(navigator, "clipboard", prevClipboard);
      } else {
        delete (navigator as { clipboard?: unknown }).clipboard;
      }
    }
  });
});
