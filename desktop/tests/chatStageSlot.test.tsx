import fs from "node:fs";
import path from "node:path";
import { useEffect } from "react";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import {
  applyResolvedStylePackToDocument,
  DefaultChatComposerChrome,
  DefaultChatMessageFrame,
  DefaultChatSidebarFrame,
  DefaultChatTurnProcessChrome,
  registerStylePack,
  resolveStylePack,
  THEME_PRESETS,
  unregisterStylePack,
  type ChatComposerChromeProps,
  type ChatMessageFrameProps,
  type ChatSidebarFrameProps,
  type ChatTurnProcessChromeProps,
  type StylePack,
} from "@/designsystem";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { TurnProcessHost } from "@/features/chat/process/TurnProcessHost";
import { TurnProcessStepRow } from "@/features/chat/process/TurnProcessStepRow";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { clearAllSavedScrolls } from "@/features/chat/timeline/chatScrollEngine";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { TurnProcessPill } from "@/features/chat/timeline/TurnProcessPill";
import {
  EMPTY_PROCESS_TIMELINE,
  type AssistantProcessTimeline,
} from "@/features/chat/timeline/turnProcessModel";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

let liveFrameMountCount = 0;

function DocFlowMessageFrame({
  role,
  messageId,
  showBubble,
  streaming,
  proseAnchor,
  headerSlot,
  footerSlot,
  style,
  children,
}: ChatMessageFrameProps) {
  useEffect(() => {
    if (messageId === "live-stream-d5") {
      liveFrameMountCount += 1;
    }
  }, [messageId]);

  return (
    <div
      data-testid="docflow-message-frame"
      data-frame-role={role}
      data-frame-message-id={messageId}
      data-frame-show-bubble={String(showBubble)}
      data-frame-streaming={String(Boolean(streaming))}
      data-prose-anchor={proseAnchor}
      style={style}
      className="w-full rounded-none border border-[var(--mio-border)] px-4 py-3"
    >
      {headerSlot}
      {children}
      {footerSlot}
    </div>
  );
}

function DocFlowComposerChrome({
  bleedsLiveContent,
  focused,
  draggingOver,
  disabled,
  containerRef,
  topSlot,
  attachmentsSlot,
  inputSlot,
  actionsSlot,
  bottomSlot,
}: ChatComposerChromeProps) {
  return (
    <div
      ref={containerRef}
      data-testid="docflow-composer-chrome"
      data-bleeds-live={String(bleedsLiveContent)}
      data-focused={String(Boolean(focused))}
      data-dragging={String(Boolean(draggingOver))}
      data-disabled={String(Boolean(disabled))}
      className="relative shrink-0 border-t border-[var(--mio-border)] px-4 py-3"
    >
      {topSlot}
      <div data-chat-composer="true" className="mx-auto w-full max-w-[var(--mio-chat-column)] rounded-none border border-[var(--mio-border)] p-3">
        {attachmentsSlot}
        {inputSlot}
        {actionsSlot}
      </div>
      {bottomSlot}
    </div>
  );
}

function DocFlowSidebarFrame({
  collapsed,
  mobile,
  floating,
  widthPx,
  resizeHandleSlot,
  headerSlot,
  searchSlot,
  contentSlot,
  footerSlot,
}: ChatSidebarFrameProps) {
  return (
    <aside
      data-testid="docflow-sidebar-frame"
      data-collapsed={String(Boolean(collapsed))}
      data-mobile={String(Boolean(mobile))}
      data-floating={String(Boolean(floating))}
      style={mobile ? { width: "100%" } : widthPx ? { width: `${widthPx}px` } : undefined}
      className="relative flex h-full shrink-0 flex-col rounded-none border-r border-[var(--mio-border)]"
    >
      {!mobile && resizeHandleSlot}
      {headerSlot}
      {searchSlot}
      {contentSlot}
      {footerSlot}
    </aside>
  );
}

function DocFlowTurnProcessChrome({
  variant = "pill",
  label,
  running,
  expanded,
  onToggle,
  testId,
  leadingSlot,
  trailingSlot,
  bodySlot,
}: ChatTurnProcessChromeProps) {
  return (
    <div
      data-testid="docflow-turn-process-chrome"
      data-docflow-process={variant}
      data-running={String(running)}
      data-expanded={String(expanded)}
      className="rounded-none border border-[var(--mio-border)]"
    >
      <button
        type="button"
        data-testid={testId}
        aria-pressed={variant === "pill" ? expanded : undefined}
        aria-expanded={variant === "step" ? expanded : undefined}
        onClick={onToggle}
        className="flex w-full cursor-pointer items-center gap-1.5 px-2 py-1 text-left"
      >
        {leadingSlot}
        <span>{label}</span>
        {trailingSlot}
      </button>
      {bodySlot}
    </div>
  );
}

function makeDocFlowPack(id = "custom_docflow_chat_stage_d5"): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    id,
    label: "DocFlow Test Pack",
    description: "0px hard-framed document stream StylePack for Task D5",
    chatStage: {
      MessageFrame: DocFlowMessageFrame,
      ComposerChrome: DocFlowComposerChrome,
      ChatSidebarFrame: DocFlowSidebarFrame,
      TurnProcessChrome: DocFlowTurnProcessChrome,
    },
  };
}

function makeMsg(
  id: string,
  role: "User" | "Assistant",
  text: string,
  parts?: ChatMessage["parts"],
): ChatMessage {
  return {
    id,
    role,
    parts: parts ?? [{ type: "text", content: text }],
    createdAt: 1_700_000_000_000,
    slotOrder: 0,
    versionIndex: 0,
    isSelected: true,
    source: role === "User" ? "user" : "assistant",
  };
}

function makeTrackedMsg(id: string, role: "User" | "Assistant", text: string) {
  const parts: ChatMessage["parts"] = [{ type: "text", content: text }];
  let partsReadCount = 0;
  const msg = makeMsg(id, role, text, parts);
  Object.defineProperty(msg, "parts", {
    configurable: true,
    enumerable: true,
    get() {
      partsReadCount += 1;
      return parts;
    },
  });
  return {
    msg,
    getReads: () => partsReadCount,
    resetReads: () => {
      partsReadCount = 0;
    },
  };
}

const noopTimelineHandlers = {
  onRegenerate: () => {},
  onEditMessage: async () => true,
  onResetAfter: () => {},
  onUnfoldSummary: () => {},
  onDelete: () => {},
  onSelectVersion: () => {},
  onA2uiAction: () => {},
};

const sampleTimeline: AssistantProcessTimeline = {
  ...EMPTY_PROCESS_TIMELINE,
  hasProcess: true,
  thinkingCount: 1,
  thinkingSeconds: 2.4,
  activity: {
    kind: "done",
    seconds: 2.4,
    thinkingCount: 1,
    tools: 0,
    hooks: 0,
    backgroundTools: 0,
    events: 0,
  },
  entries: [
    {
      kind: "step",
      key: "think-0",
      part: {
        type: "thinking",
        content: "验证自定义过程外壳",
        createdAt: 1_000,
        finishedAt: 3_400,
      },
      pairedImages: [],
    },
  ],
};

describe("Task D5 (T14): StylePack.chatStage 全 4 槽接入、60Hz React.memo、4 条 DOM 契约与热注销回退", () => {
  const registeredIds: string[] = [];

  function registerTempPack(pack: StylePack) {
    registeredIds.push(pack.id);
    registerStylePack(pack);
  }

  beforeEach(() => {
    liveFrameMountCount = 0;
    usePreferencesStore.setState({
      showMessageBubble: true,
      renderMarkdown: true,
      renderLatex: true,
      pinUserMessage: false,
      autoScroll: true,
      showMessageNav: false,
    });
    useThemeStore.getState().setStyleKitId("mio_fluid");
  });

  afterEach(() => {
    cleanup();
    clearAllSavedScrolls();
    while (registeredIds.length > 0) {
      unregisterStylePack(registeredIds.pop()!);
    }
    useThemeStore.getState().setStyleKitId("mio_fluid");
    vi.restoreAllMocks();
  });

  it("1. 自定义文档流 StylePack.chatStage 全 4 槽换骨：真实命中 MessageFrame / ComposerChrome / ChatSidebarFrame / TurnProcessChrome", async () => {
    const customPack = makeDocFlowPack("custom_docflow_slots_d5");
    registerTempPack(customPack);
    act(() => {
      applyResolvedStylePackToDocument(
        customPack,
        THEME_PRESETS.claude.light,
        false,
        null,
        "standard",
      );
    });

    const onOpenProcess = vi.fn();
    const onSend = vi.fn(async () => true);
    const onSelectSession = vi.fn();
    const onToggleStep = vi.fn();

    const userMsg = makeMsg("u-doc-1", "User", "请用文档流风格回答");
    const assistantMsg = makeMsg("a-doc-1", "Assistant", "", [
      { type: "thinking", content: "先整理结构", createdAt: 1_000, finishedAt: 2_500 },
      { type: "text", content: "第一段文档流正文" },
      {
        type: "tool",
        name: "read_file",
        arguments: '{"path":"a.ts"}',
        content: "ok",
        running: false,
        status: "SUCCEEDED",
      },
      { type: "text", content: "第二段文档流正文" },
    ]);

    const view = render(
      <div>
        <div data-testid="stage-timeline">
          <MessageTimeline
            sessionId="s-docflow"
            messages={[userMsg, assistantMsg]}
            models={[]}
            versions={{}}
            liveReply={null}
            loading={false}
            autoFollow={true}
            inspectedTurnHeadId="a-doc-1"
            onOpenProcess={onOpenProcess}
            {...noopTimelineHandlers}
          />
        </div>

        <div data-testid="stage-composer">
          <ComposerBar
            models={[]}
            selectedModelId=""
            generating={false}
            disabled={false}
            onSelectModel={() => {}}
            onSend={onSend}
            onStop={async () => {}}
          />
        </div>

        <div data-testid="stage-sidebar">
          <ChatSidebar
            workspaces={[{ id: "ws-1", name: "默认工作区", path: "/tmp" }]}
            activeWorkspaceId="ws-1"
            sessions={[{ id: "s-docflow", title: "文档流会话", updatedAt: Date.now(), pinned: false }]}
            activeSessionId="s-docflow"
            activePage="chat"
            generatingSessions={{}}
            connected={true}
            onSelectWorkspace={() => {}}
            onCreateWorkspace={async () => null}
            onRenameWorkspace={() => {}}
            onDeleteWorkspace={() => {}}
            onSelectSession={onSelectSession}
            onRenameSession={() => {}}
            onTogglePin={() => {}}
            onDeleteSession={() => {}}
          />
        </div>

        <div data-testid="stage-process-standalone">
          <TurnProcessPill
            timeline={sampleTimeline}
            turnHeadMessageId="a-standalone"
            inspected={false}
            onOpenProcess={onOpenProcess}
          />
          <TurnProcessStepRow
            entry={sampleTimeline.entries[0]}
            expanded={true}
            onToggle={onToggleStep}
            hasPrevStep={false}
            hasNextStep={false}
            isLiveStreaming={false}
            isMobile={false}
          />
          <TurnProcessHost
            open={true}
            visible={true}
            tier="docked"
            viewportWidth={1280}
            turn={{
              turnHeadMessageId: "a-doc-1",
              isLiveStreaming: false,
              timeline: sampleTimeline,
            }}
            turnIndex={0}
            turnCount={1}
            followLive={true}
            onToggleFollowLive={() => {}}
            onSelectRelativeTurn={() => {}}
            onClose={() => {}}
          />
        </div>
      </div>,
    );

    // 1) MessageFrame：用户消息与助手双批次均命中 0px 硬框文档流，零默认气泡类
    const timelineEl = screen.getByTestId("stage-timeline");
    const frames = timelineEl.querySelectorAll('[data-testid="docflow-message-frame"]');
    expect(frames).toHaveLength(3);
    expect(frames[0].getAttribute("data-frame-role")).toBe("User");
    expect(frames[1].getAttribute("data-frame-role")).toBe("Assistant");
    expect(frames[1].getAttribute("data-prose-anchor")).toBe("a-doc-1:batch:0");
    expect(frames[2].getAttribute("data-frame-role")).toBe("Assistant");
    expect(frames[2].getAttribute("data-prose-anchor")).toBe("a-doc-1:batch:1");
    expect(timelineEl.querySelector(".mio-slot-assistant-bubble")).toBeNull();
    expect(timelineEl.querySelector(".mio-slot-user-bubble")).toBeNull();

    // 2) ComposerChrome：真实命中并保持 focus 态与发送链路
    const composerChrome = screen.getByTestId("docflow-composer-chrome");
    expect(composerChrome.querySelector('[data-chat-composer="true"]')).not.toBeNull();
    const textarea = composerChrome.querySelector("textarea") as HTMLTextAreaElement;
    fireEvent.focus(textarea);
    expect(composerChrome.getAttribute("data-focused")).toBe("true");
    fireEvent.change(textarea, { target: { value: "测试发送" } });
    fireEvent.click(screen.getByRole("button", { name: "发送" }));
    expect(onSend).toHaveBeenCalledWith("测试发送", []);

    // 3) ChatSidebarFrame：真实命中并保持会话选择交互
    const sidebarFrame = screen.getByTestId("docflow-sidebar-frame");
    expect(sidebarFrame.tagName).toBe("ASIDE");
    fireEvent.click(screen.getByRole("button", { name: "文档流会话" }));
    expect(onSelectSession).toHaveBeenCalledWith("s-docflow");

    // 4) TurnProcessChrome：时间线内胶囊 + 独立胶囊 + 步骤行均真实命中
    const inlinePill = screen.getByTestId("turn-process-pill:a-doc-1");
    expect(inlinePill.closest('[data-docflow-process="pill"]')).not.toBeNull();
    fireEvent.click(inlinePill);
    expect(onOpenProcess).toHaveBeenCalledWith("a-doc-1");

    const standalonePill = screen.getByTestId("turn-process-pill:a-standalone");
    expect(standalonePill.closest('[data-docflow-process="pill"]')).not.toBeNull();
    fireEvent.click(standalonePill);
    expect(onOpenProcess).toHaveBeenCalledWith("a-standalone");

    const stepChrome = screen
      .getByTestId("stage-process-standalone")
      .querySelector('[data-docflow-process="step"]') as HTMLElement;
    expect(stepChrome).not.toBeNull();
    expect(stepChrome.textContent).toContain("验证自定义过程外壳");
    fireEvent.click(stepChrome.querySelector("button")!);
    expect(onToggleStep).toHaveBeenCalledTimes(1);

    // TurnProcessHost 停靠面板内的步骤同样通过 TurnProcessChrome 渲染
    const dockedHost = screen.getByTestId("turn-process-docked");
    expect(dockedHost.querySelector('[data-docflow-process="step"]')).not.toBeNull();

    view.unmount();
  });

  it("2. 自定义 chatStage 下 20 帧流式推进：历史 .parts 零重读、4 条 DOM 契约全在位且 ComposerBar 无 before:hidden 残留", () => {
    const customPack = makeDocFlowPack("custom_docflow_perf_d5");
    registerTempPack(customPack);
    act(() => {
      applyResolvedStylePackToDocument(
        customPack,
        THEME_PRESETS.claude.light,
        false,
        null,
        "standard",
      );
    });

    const h1 = makeTrackedMsg("hist-u1", "User", "历史提问一");
    const h2 = makeTrackedMsg("hist-a1", "Assistant", "历史回答一");
    const h3 = makeTrackedMsg("hist-a2", "Assistant", "历史回答二");
    const historyMsgs = [h1.msg, h2.msg, h3.msg];

    const onSelectModel = () => {};
    const onSend = async () => true;
    const onStop = async () => {};

    const renderScene = (chunkIdx: number) => (
      <div>
        <MessageTimeline
          sessionId="s-perf-d5"
          messages={historyMsgs}
          models={[]}
          versions={{}}
          liveReply={{
            replyId: "live-stream-d5",
            startedAt: 1_700_000_000_000,
            parts: [{ type: "text", content: `流式增量分片 #${chunkIdx}` }],
          }}
          loading={false}
          autoFollow={true}
          {...noopTimelineHandlers}
        />
        <ComposerBar
          models={[]}
          selectedModelId=""
          generating={true}
          disabled={false}
          onSelectModel={onSelectModel}
          onSend={onSend}
          onStop={onStop}
        />
      </div>
    );

    const view = render(renderScene(1));
    expect(h1.getReads()).toBeGreaterThan(0);
    expect(h2.getReads()).toBeGreaterThan(0);
    expect(h3.getReads()).toBeGreaterThan(0);
    expect(liveFrameMountCount).toBe(1);

    h1.resetReads();
    h2.resetReads();
    h3.resetReads();

    // 连续推进 20 帧流式增量
    for (let frame = 2; frame <= 21; frame++) {
      view.rerender(renderScene(frame));
    }

    // 60Hz React.memo 硬契约：历史消息 .parts 读取增量严格为 0，且流式帧稳定复用零卸载重建
    expect(h1.getReads()).toBe(0);
    expect(h2.getReads()).toBe(0);
    expect(h3.getReads()).toBe(0);
    expect(liveFrameMountCount).toBe(1);

    // 4 条聊天滚动 DOM 硬契约：
    // (1) .mio-message-row 必须保留直接子 <div>
    const rows = Array.from(view.container.querySelectorAll<HTMLElement>(".mio-message-row"));
    expect(rows.length).toBeGreaterThanOrEqual(4);
    for (const row of rows) {
      expect(row.firstElementChild?.tagName).toBe("DIV");
      // (2) data-message-id 在位
      expect(row.getAttribute("data-message-id")).toBeTruthy();
    }
    expect(view.container.querySelector('[data-message-id="hist-u1"]')).not.toBeNull();
    expect(view.container.querySelector('[data-message-id="hist-a1"]')).not.toBeNull();
    expect(view.container.querySelector('[data-message-id="hist-a2"]')).not.toBeNull();
    expect(view.container.querySelector('[data-message-id="live-stream-d5"]')).not.toBeNull();

    // (3) data-prose-anchor 在位（历史与实时流式批次均完整保留）
    expect(view.container.querySelector('[data-prose-anchor="hist-a1:batch:0"]')).not.toBeNull();
    expect(view.container.querySelector('[data-prose-anchor="hist-a2:batch:0"]')).not.toBeNull();
    expect(
      view.container.querySelector('[data-prose-anchor="live-stream-d5:batch:0"]'),
    ).not.toBeNull();

    // (4) data-chat-composer="true" 在位且回底按钮常驻 DOM（不因隐藏而条件卸载）
    expect(view.container.querySelector('[data-chat-composer="true"]')).not.toBeNull();
    const jumpBottomBtn = view.container.querySelector('button[aria-label="回到底部"]');
    expect(jumpBottomBtn).not.toBeNull();

    // ComposerBar.tsx 彻底清除遗留 before:hidden 硬补丁
    const composerSrc = fs.readFileSync(
      path.resolve(__dirname, "../src/features/chat/composer/ComposerBar.tsx"),
      "utf8",
    );
    expect(composerSrc).not.toContain("before:hidden");

    view.unmount();
  });

  it("3. 动态注册激活与热注销切换：全 4 槽实时响应并在热注销后无损回退 DefaultChatStage", () => {
    const customPack = makeDocFlowPack("custom_docflow_hot_toggle_d5");
    registerTempPack(customPack);

    const messages = [
      makeMsg("ht-u1", "User", "切换测试问题"),
      makeMsg("ht-a1", "Assistant", "", [
        { type: "thinking", content: "切换测试思考", createdAt: 1_000, finishedAt: 2_000 },
        { type: "text", content: "切换测试回答" },
      ]),
    ];

    const view = render(
      <div>
        <MessageTimeline
          sessionId="s-hot"
          messages={messages}
          models={[]}
          versions={{}}
          liveReply={null}
          loading={false}
          autoFollow={true}
          onOpenProcess={() => {}}
          {...noopTimelineHandlers}
        />
        <ComposerBar
          models={[]}
          selectedModelId=""
          generating={false}
          disabled={false}
          onSelectModel={() => {}}
          onSend={async () => true}
          onStop={async () => {}}
        />
        <ChatSidebar
          workspaces={[{ id: "ws-1", name: "工作区", path: "/tmp" }]}
          activeWorkspaceId="ws-1"
          sessions={[{ id: "s-hot", title: "热切会话", updatedAt: Date.now(), pinned: false }]}
          activeSessionId="s-hot"
          activePage="chat"
          generatingSessions={{}}
          connected={true}
          onSelectWorkspace={() => {}}
          onCreateWorkspace={async () => null}
          onRenameWorkspace={() => {}}
          onDeleteWorkspace={() => {}}
          onSelectSession={() => {}}
          onRenameSession={() => {}}
          onTogglePin={() => {}}
          onDeleteSession={() => {}}
        />
        <TurnProcessStepRow
          entry={sampleTimeline.entries[0]}
          expanded={false}
          onToggle={() => {}}
          hasPrevStep={false}
          hasNextStep={false}
          isLiveStreaming={false}
          isMobile={false}
        />
      </div>,
    );

    // 初始 mio_fluid -> 全部命中 DefaultChatStage（验证 4 个默认模块级稳定引用已导出）
    expect(DefaultChatMessageFrame).toBeTypeOf("function");
    expect(DefaultChatComposerChrome).toBeTypeOf("function");
    expect(DefaultChatSidebarFrame).toBeTypeOf("function");
    expect(DefaultChatTurnProcessChrome).toBeTypeOf("function");
    expect(view.container.querySelector('[data-testid="docflow-message-frame"]')).toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-composer-chrome"]')).toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-sidebar-frame"]')).toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-turn-process-chrome"]')).toBeNull();
    expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
    expect(view.container.querySelector(".mio-slot-user-bubble")).not.toBeNull();
    expect(view.container.querySelector(".mio-turn-process-pill")).not.toBeNull();
    expect(view.container.querySelector('[data-process-entry="step"]')).not.toBeNull();

    // 在输入框内保留草稿，验证热切换/热注销不破坏用户态与关键 DOM 契约
    const textareaBefore = view.container.querySelector("textarea") as HTMLTextAreaElement;
    fireEvent.change(textareaBefore, { target: { value: "保活草稿" } });
    expect(textareaBefore.value).toBe("保活草稿");

    // 热激活自定义 chatStage 包
    act(() => {
      applyResolvedStylePackToDocument(
        customPack,
        THEME_PRESETS.claude.light,
        false,
        null,
        "standard",
      );
    });

    expect(view.container.querySelectorAll('[data-testid="docflow-message-frame"]')).toHaveLength(2);
    expect(view.container.querySelector('[data-testid="docflow-composer-chrome"]')).not.toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-sidebar-frame"]')).not.toBeNull();
    expect(view.container.querySelector('[data-docflow-process="pill"]')).not.toBeNull();
    expect(view.container.querySelector('[data-docflow-process="step"]')).not.toBeNull();
    expect((view.container.querySelector("textarea") as HTMLTextAreaElement).value).toBe("保活草稿");

    // 热注销自定义包 -> 无损回退 DefaultChatStage
    act(() => {
      unregisterStylePack(customPack.id);
    });

    expect(view.container.querySelector('[data-testid="docflow-message-frame"]')).toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-composer-chrome"]')).toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-sidebar-frame"]')).toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-turn-process-chrome"]')).toBeNull();
    expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
    expect(view.container.querySelector(".mio-slot-user-bubble")).not.toBeNull();
    expect(view.container.querySelector(".mio-turn-process-pill")).not.toBeNull();
    expect(view.container.querySelector('[data-process-entry="step"]')).not.toBeNull();
    expect(view.container.querySelector('[data-prose-anchor="ht-a1:batch:0"]')).not.toBeNull();
    expect(view.container.querySelector('[data-chat-composer="true"]')).not.toBeNull();
    expect((view.container.querySelector("textarea") as HTMLTextAreaElement).value).toBe("保活草稿");

    view.unmount();
  });
});
