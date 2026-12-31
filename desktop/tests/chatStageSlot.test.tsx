import fs from "node:fs";
import path from "node:path";
import { useEffect } from "react";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import {
  applyResolvedStylePackToDocument,
  getColorCatalogFacade,
  registerStylePack,
  resolveStylePack,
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
    if (messageId === "live-stream-d5") liveFrameMountCount += 1;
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
      <div
        data-chat-composer="true"
        className="mx-auto w-full max-w-[var(--mio-chat-column)] rounded-none border border-[var(--mio-border)] p-3"
      >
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
  return { msg, getReads: () => partsReadCount, resetReads: () => { partsReadCount = 0; } };
}

/** 非安慰剂校验：发送/停止按钮的最近 data-chat-composer="true" 祖先必须存在、非 textarea 自身且同时包裹 textarea。 */
function expectUnifiedComposerShell(root: HTMLElement) {
  const actionBtn =
    root.querySelector<HTMLButtonElement>('button[aria-label="发送"]') ??
    root.querySelector<HTMLButtonElement>('button[aria-label="停止"]');
  const textarea = root.querySelector<HTMLTextAreaElement>("textarea");
  expect(actionBtn).not.toBeNull();
  expect(textarea).not.toBeNull();
  const shell = actionBtn!.closest('[data-chat-composer="true"]');
  expect(shell).not.toBeNull();
  expect(shell).not.toBe(textarea);
  expect(shell!.contains(textarea!)).toBe(true);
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

const noopSidebarHandlers = {
  onSelectWorkspace: () => {},
  onCreateWorkspace: async () => null,
  onRenameWorkspace: () => {},
  onDeleteWorkspace: () => {},
  onSelectSession: () => {},
  onRenameSession: () => {},
  onTogglePin: () => {},
  onDeleteSession: () => {},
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
      part: { type: "thinking", content: "验证自定义过程外壳", createdAt: 1_000, finishedAt: 3_400 },
      pairedImages: [],
    },
  ],
};

describe("Task D5 (T14): StylePack.chatStage 全 4 槽接入、60Hz 窄订阅、DOM 契约与热切换重绑", () => {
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
    while (registeredIds.length > 0) unregisterStylePack(registeredIds.pop()!);
    useThemeStore.getState().setStyleKitId("mio_fluid");
    vi.restoreAllMocks();
  });

  it("1. 自定义文档流 StylePack.chatStage 全 4 槽换骨（含等待气泡、移动抽屉侧栏与 TurnProcessHost）", () => {
    const customPack = makeDocFlowPack("custom_docflow_slots_d5");
    registerTempPack(customPack);
    act(() => {
      const lightInput = getColorCatalogFacade().resolveBaseColorInput(
        "claude",
        false,
        null,
        "tonal_spot",
        "standard",
      );
      applyResolvedStylePackToDocument(customPack, lightInput, null);
    });

    const onOpenProcess = vi.fn();
    const onSend = vi.fn(async () => true);
    const onSelectSession = vi.fn();
    const onCloseDrawer = vi.fn();
    const onToggleStep = vi.fn();

    const userMsg = makeMsg("u-doc-1", "User", "请用文档流风格回答");
    const assistantMsg = makeMsg("a-doc-1", "Assistant", "", [
      { type: "thinking", content: "先整理结构", createdAt: 1_000, finishedAt: 2_500 },
      { type: "text", content: "第一段文档流正文" },
      { type: "tool", name: "read_file", arguments: '{"path":"a.ts"}', content: "ok", running: false, status: "SUCCEEDED" },
      { type: "text", content: "第二段文档流正文" },
    ]);
    const userWaitMsg = makeMsg("u-doc-2", "User", "下一轮等待响应");

    const view = render(
      <div>
        <div data-testid="stage-timeline">
          <MessageTimeline
            sessionId="s-docflow"
            messages={[userMsg, assistantMsg, userWaitMsg]}
            models={[]}
            versions={{}}
            liveReply={{ replyId: "live-wait-d5", startedAt: 1_700_000_001_000, parts: [] }}
            sessionBusy={true}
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
            {...noopSidebarHandlers}
            onSelectSession={onSelectSession}
          />
        </div>
        <div data-testid="stage-sidebar-mobile">
          <ChatSidebar
            workspaces={[{ id: "ws-1", name: "默认工作区", path: "/tmp" }]}
            activeWorkspaceId="ws-1"
            sessions={[{ id: "s-mob", title: "移动抽屉会话", updatedAt: Date.now(), pinned: false }]}
            activeSessionId="s-mob"
            activePage="chat"
            generatingSessions={{}}
            connected={true}
            opaque={true}
            onCloseDrawer={onCloseDrawer}
            {...noopSidebarHandlers}
          />
        </div>
        <div data-testid="stage-process-standalone">
          <TurnProcessPill timeline={sampleTimeline} turnHeadMessageId="a-standalone" inspected={false} onOpenProcess={onOpenProcess} />
          <TurnProcessStepRow entry={sampleTimeline.entries[0]} expanded={true} onToggle={onToggleStep} hasPrevStep={false} hasNextStep={false} isLiveStreaming={false} isMobile={false} />
          <TurnProcessHost
            open={true}
            visible={true}
            tier="docked"
            viewportWidth={1280}
            turn={{ turnHeadMessageId: "a-doc-1", isLiveStreaming: false, timeline: sampleTimeline }}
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

    // 1) MessageFrame：用户消息 + 助手单泡（含两段内部正文锚点）+ 等待气泡全部命中 0px 硬框，零默认气泡类
    const timelineEl = screen.getByTestId("stage-timeline");
    const frames = timelineEl.querySelectorAll('[data-testid="docflow-message-frame"]');
    expect(frames).toHaveLength(4);
    expect(frames[0].getAttribute("data-frame-role")).toBe("User");
    expect(frames[1].getAttribute("data-frame-role")).toBe("Assistant");
    expect(frames[1].querySelector('[data-prose-anchor="a-doc-1:batch:0"]')).not.toBeNull();
    expect(frames[1].querySelector('[data-prose-anchor="a-doc-1:batch:1"]')).not.toBeNull();
    expect(frames[2].getAttribute("data-frame-role")).toBe("User");
    expect(frames[3].getAttribute("data-frame-role")).toBe("Assistant");
    expect(frames[3].getAttribute("data-frame-message-id")).toBe("live-wait-d5");
    expect(frames[3].getAttribute("data-frame-streaming")).toBe("true");
    expect(frames[3].textContent).toContain("等待模型响应…");
    expect(timelineEl.querySelector(".mio-slot-assistant-bubble")).toBeNull();
    expect(timelineEl.querySelector(".mio-slot-user-bubble")).toBeNull();

    // 2) ComposerChrome：非安慰剂外层 data-chat-composer="true" 契约 + focus 态与发送链路
    const composerChrome = screen.getByTestId("docflow-composer-chrome");
    expectUnifiedComposerShell(composerChrome);
    const textarea = composerChrome.querySelector("textarea") as HTMLTextAreaElement;
    fireEvent.focus(textarea);
    expect(composerChrome.getAttribute("data-focused")).toBe("true");
    fireEvent.change(textarea, { target: { value: "测试发送" } });
    fireEvent.click(screen.getByRole("button", { name: "发送" }));
    expect(onSend).toHaveBeenCalledWith("测试发送", []);

    // 3) ChatSidebarFrame：桌面与移动抽屉双态命中
    const desktopSidebar = screen.getByTestId("stage-sidebar").querySelector('[data-testid="docflow-sidebar-frame"]')!;
    expect(desktopSidebar.tagName).toBe("ASIDE");
    expect(desktopSidebar.getAttribute("data-mobile")).toBe("false");
    fireEvent.click(screen.getByRole("button", { name: "文档流会话" }));
    expect(onSelectSession).toHaveBeenCalledWith("s-docflow");

    const mobileSidebar = screen.getByTestId("stage-sidebar-mobile").querySelector('[data-testid="docflow-sidebar-frame"]')!;
    expect(mobileSidebar.getAttribute("data-mobile")).toBe("true");
    expect(mobileSidebar.getAttribute("data-floating")).toBe("true");
    fireEvent.click(screen.getByRole("button", { name: "关闭会话列表" }));
    expect(onCloseDrawer).toHaveBeenCalledTimes(1);

    // 4) TurnProcessChrome：时间线内胶囊 + 独立胶囊 + 步骤行 + TurnProcessHost 均真实命中
    const inlinePill = screen.getByTestId("turn-process-pill:a-doc-1");
    expect(inlinePill.closest('[data-docflow-process="pill"]')).not.toBeNull();
    fireEvent.click(inlinePill);
    expect(onOpenProcess).toHaveBeenCalledWith("a-doc-1");

    const standalonePill = screen.getByTestId("turn-process-pill:a-standalone");
    expect(standalonePill.closest('[data-docflow-process="pill"]')).not.toBeNull();
    fireEvent.click(standalonePill);
    expect(onOpenProcess).toHaveBeenCalledWith("a-standalone");

    const stepChrome = screen.getByTestId("stage-process-standalone").querySelector('[data-docflow-process="step"]') as HTMLElement;
    expect(stepChrome).not.toBeNull();
    expect(stepChrome.textContent).toContain("验证自定义过程外壳");
    fireEvent.click(stepChrome.querySelector("button")!);
    expect(onToggleStep).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("turn-process-docked").querySelector('[data-docflow-process="step"]')).not.toBeNull();

    view.unmount();
  });

  it("2. 自定义 chatStage 下 20 帧流式推进：历史 .parts 零重读、4 条 DOM 契约全在位且无 before:hidden 残留", () => {
    const customPack = makeDocFlowPack("custom_docflow_perf_d5");
    registerTempPack(customPack);
    act(() => {
      const lightInput = getColorCatalogFacade().resolveBaseColorInput(
        "claude",
        false,
        null,
        "tonal_spot",
        "standard",
      );
      applyResolvedStylePackToDocument(customPack, lightInput, null);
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
          liveReply={{ replyId: "live-stream-d5", startedAt: 1_700_000_000_000, parts: [{ type: "text", content: `流式增量分片 #${chunkIdx}` }] }}
          loading={false}
          autoFollow={true}
          {...noopTimelineHandlers}
        />
        <ComposerBar models={[]} selectedModelId="" generating={true} disabled={false} onSelectModel={onSelectModel} onSend={onSend} onStop={onStop} />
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

    for (let frame = 2; frame <= 21; frame++) view.rerender(renderScene(frame));

    expect(h1.getReads()).toBe(0);
    expect(h2.getReads()).toBe(0);
    expect(h3.getReads()).toBe(0);
    expect(liveFrameMountCount).toBe(1);

    const rows = Array.from(view.container.querySelectorAll<HTMLElement>(".mio-message-row"));
    expect(rows.length).toBeGreaterThanOrEqual(4);
    for (const row of rows) {
      expect(row.firstElementChild?.tagName).toBe("DIV");
      expect(row.getAttribute("data-message-id")).toBeTruthy();
    }
    expect(view.container.querySelector('[data-prose-anchor="hist-a1:batch:0"]')).not.toBeNull();
    expect(view.container.querySelector('[data-prose-anchor="hist-a2:batch:0"]')).not.toBeNull();
    expect(view.container.querySelector('[data-prose-anchor="live-stream-d5:batch:0"]')).not.toBeNull();
    expectUnifiedComposerShell(view.container);
    expect(view.container.querySelector('button[aria-label="回到底部"]')).not.toBeNull();

    const composerSrc = fs.readFileSync(path.resolve(__dirname, "../src/features/chat/composer/ComposerBar.tsx"), "utf8");
    expect(composerSrc).not.toContain("before:hidden");

    view.unmount();
  });

  it("3. 动态注册激活与热注销切换：全 4 槽实时响应、非安慰剂 Composer 外壳校验并无损回退主包 chatStage", () => {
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
        <MessageTimeline sessionId="s-hot" messages={messages} models={[]} versions={{}} liveReply={null} loading={false} autoFollow={true} onOpenProcess={() => {}} {...noopTimelineHandlers} />
        <ComposerBar models={[]} selectedModelId="" generating={false} disabled={false} onSelectModel={() => {}} onSend={async () => true} onStop={async () => {}} />
        <ChatSidebar
          workspaces={[{ id: "ws-1", name: "工作区", path: "/tmp" }]}
          activeWorkspaceId="ws-1"
          sessions={[{ id: "s-hot", title: "热切会话", updatedAt: Date.now(), pinned: false }]}
          activeSessionId="s-hot"
          activePage="chat"
          generatingSessions={{}}
          connected={true}
          {...noopSidebarHandlers}
        />
        <TurnProcessStepRow entry={sampleTimeline.entries[0]} expanded={false} onToggle={() => {}} hasPrevStep={false} hasNextStep={false} isLiveStreaming={false} isMobile={false} />
      </div>,
    );

    const primaryChatStage = resolveStylePack("mio_fluid").chatStage;
    expect(primaryChatStage.MessageFrame).toBeTypeOf("function");
    expect(primaryChatStage.ComposerChrome).toBeTypeOf("function");
    expect(primaryChatStage.ChatSidebarFrame).toBeTypeOf("function");
    expect(primaryChatStage.TurnProcessChrome).toBeTypeOf("function");
    expect(view.container.querySelector('[data-testid="docflow-message-frame"]')).toBeNull();
    expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
    expect(view.container.querySelector(".mio-slot-user-bubble")).not.toBeNull();
    expect(view.container.querySelector(".mio-turn-process-pill")).not.toBeNull();
    expect(view.container.querySelector('[data-process-entry="step"]')).not.toBeNull();
    expectUnifiedComposerShell(view.container);

    const textareaBefore = view.container.querySelector("textarea") as HTMLTextAreaElement;
    fireEvent.change(textareaBefore, { target: { value: "保活草稿" } });

    act(() => {
      const lightInput = getColorCatalogFacade().resolveBaseColorInput(
        "claude",
        false,
        null,
        "tonal_spot",
        "standard",
      );
      applyResolvedStylePackToDocument(customPack, lightInput, null);
    });
    expect(view.container.querySelectorAll('[data-testid="docflow-message-frame"]')).toHaveLength(2);
    expect(view.container.querySelector('[data-testid="docflow-composer-chrome"]')).not.toBeNull();
    expect(view.container.querySelector('[data-testid="docflow-sidebar-frame"]')).not.toBeNull();
    expect(view.container.querySelector('[data-docflow-process="pill"]')).not.toBeNull();
    expect(view.container.querySelector('[data-docflow-process="step"]')).not.toBeNull();
    expectUnifiedComposerShell(view.container);
    expect((view.container.querySelector("textarea") as HTMLTextAreaElement).value).toBe("保活草稿");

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
    expectUnifiedComposerShell(view.container);
    expect((view.container.querySelector("textarea") as HTMLTextAreaElement).value).toBe("保活草稿");

    view.unmount();
  });

  it("4. ComposerChrome 热切换/热注销后：ResizeObserver 自动重绑新节点、多行草稿高度即刻同步且不残留陈旧 focused", () => {
    const customPack = makeDocFlowPack("custom_docflow_rebind_d5");
    registerTempPack(customPack);

    const prevRO = window.ResizeObserver;
    const scrollHeightDesc = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "scrollHeight");
    const observedMap = new Map<Element, ResizeObserverCallback>();
    let currentWrapperHeight = 120;
    let currentScrollHeight = 96;

    class TrackedResizeObserver {
      private cb: ResizeObserverCallback;
      private targets = new Set<Element>();
      constructor(cb: ResizeObserverCallback) { this.cb = cb; }
      observe(target: Element) {
        this.targets.add(target);
        observedMap.set(target, this.cb);
      }
      unobserve(target: Element) {
        this.targets.delete(target);
        if (observedMap.get(target) === this.cb) observedMap.delete(target);
      }
      disconnect() {
        for (const t of this.targets) {
          if (observedMap.get(t) === this.cb) observedMap.delete(t);
        }
        this.targets.clear();
      }
    }

    window.ResizeObserver = TrackedResizeObserver as unknown as typeof ResizeObserver;
    vi.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => { cb(16); return 1; });
    vi.spyOn(window, "cancelAnimationFrame").mockImplementation(() => {});
    Object.defineProperty(HTMLTextAreaElement.prototype, "scrollHeight", {
      configurable: true,
      get() { return this.value.includes("\n") ? currentScrollHeight : 24; },
    });
    const origGetRect = HTMLElement.prototype.getBoundingClientRect;
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (this: HTMLElement) {
      if (this.querySelector?.('[data-chat-composer="true"]') && !this.hasAttribute("data-chat-composer")) {
        return { top: 0, bottom: currentWrapperHeight, left: 0, right: 720, width: 720, height: currentWrapperHeight, x: 0, y: 0, toJSON: () => ({}) } as DOMRect;
      }
      return origGetRect.call(this);
    });

    try {
      const onHeightChange = vi.fn();
      const view = render(
        <ComposerBar
          models={[]}
          selectedModelId=""
          generating={false}
          disabled={false}
          onHeightChange={onHeightChange}
          onSelectModel={() => {}}
          onSend={async () => true}
          onStop={async () => {}}
        />,
      );

      const defaultWrapper = view.container.firstElementChild as HTMLDivElement;
      const defaultTextarea = view.container.querySelector("textarea") as HTMLTextAreaElement;
      expect(onHeightChange).toHaveBeenLastCalledWith(120);
      expect(observedMap.has(defaultWrapper)).toBe(true);
      expect(observedMap.has(defaultTextarea)).toBe(true);

      fireEvent.change(defaultTextarea, { target: { value: "第一行\n第二行\n第三行" } });
      expect(defaultTextarea.style.height).toBe("96px");
      defaultTextarea.focus();
      fireEvent.focus(defaultTextarea);
      expect(defaultWrapper.getAttribute("data-composer-focused")).toBe("true");

      // 热切自定义 ComposerChrome：旧节点断开观测，新节点立即重绑并校准高度与焦点
      currentWrapperHeight = 168;
      act(() => {
        applyResolvedStylePackToDocument(
          customPack,
          getColorCatalogFacade().resolveBaseColorInput("claude", false, null, "tonal_spot", "standard"),
          null,
        );
      });

      const customWrapper = screen.getByTestId("docflow-composer-chrome");
      const customTextarea = customWrapper.querySelector("textarea") as HTMLTextAreaElement;
      expect(customWrapper).not.toBe(defaultWrapper);
      expect(customTextarea).not.toBe(defaultTextarea);
      expect(observedMap.has(defaultWrapper)).toBe(false);
      expect(observedMap.has(defaultTextarea)).toBe(false);
      expect(observedMap.has(customWrapper)).toBe(true);
      expect(observedMap.has(customTextarea)).toBe(true);
      expect(onHeightChange).toHaveBeenLastCalledWith(168);
      expect(customTextarea.style.height).toBe("96px");
      expect(customWrapper.getAttribute("data-focused")).toBe("false");

      // 触发新节点 ResizeObserver：高度回调与宽度重测持续生效
      currentWrapperHeight = 204;
      act(() => { observedMap.get(customWrapper)?.([], {} as ResizeObserver); });
      expect(onHeightChange).toHaveBeenLastCalledWith(204);

      currentScrollHeight = 132;
      act(() => {
        observedMap.get(customTextarea)?.([{ contentRect: { width: 420 } } as ResizeObserverEntry], {} as ResizeObserver);
      });
      expect(customTextarea.style.height).toBe("132px");

      // 聚焦新 textarea 后热注销回退默认壳：新默认节点同样重绑且清除陈旧 focused
      customTextarea.focus();
      fireEvent.focus(customTextarea);
      expect(customWrapper.getAttribute("data-focused")).toBe("true");

      currentWrapperHeight = 144;
      act(() => { unregisterStylePack(customPack.id); });

      const fallbackWrapper = view.container.firstElementChild as HTMLDivElement;
      const fallbackTextarea = view.container.querySelector("textarea") as HTMLTextAreaElement;
      expect(observedMap.has(customWrapper)).toBe(false);
      expect(observedMap.has(fallbackWrapper)).toBe(true);
      expect(observedMap.has(fallbackTextarea)).toBe(true);
      expect(onHeightChange).toHaveBeenLastCalledWith(144);
      expect(fallbackTextarea.style.height).toBe("132px");
      expect(fallbackWrapper.getAttribute("data-composer-focused")).toBeNull();

      currentWrapperHeight = 188;
      act(() => { observedMap.get(fallbackWrapper)?.([], {} as ResizeObserver); });
      expect(onHeightChange).toHaveBeenLastCalledWith(188);

      view.unmount();
    } finally {
      window.ResizeObserver = prevRO;
      if (scrollHeightDesc) Object.defineProperty(HTMLTextAreaElement.prototype, "scrollHeight", scrollHeightDesc);
      else delete (HTMLTextAreaElement.prototype as { scrollHeight?: unknown }).scrollHeight;
    }
  });

  it("5. useStylePackChatStage 窄订阅隔离：微调滑杆与共享同一 MessageFrame 引用的包互切期间历史 .parts 读取增量为 0", () => {
    const baseFluid = resolveStylePack("mio_fluid");
    const sharedStagePackA: StylePack = { ...baseFluid, id: "narrow_stage_a_d5", label: "窄订阅 A" };
    const sharedStagePackB: StylePack = { ...baseFluid, id: "narrow_stage_b_d5", label: "窄订阅 B" };
    registerStylePack(sharedStagePackA);
    registerStylePack(sharedStagePackB);
    try {
      act(() => { useThemeStore.getState().setStyleKitId(sharedStagePackA.id); });
      const h1 = makeTrackedMsg("narrow-u1", "User", "窄订阅历史提问");
      const h2 = makeTrackedMsg("narrow-a1", "Assistant", "窄订阅历史回答一");
      const h3 = makeTrackedMsg("narrow-a2", "Assistant", "窄订阅历史回答二");
      const view = render(
        <MessageTimeline
          sessionId="s-narrow-d5" messages={[h1.msg, h2.msg, h3.msg]} models={[]} versions={{}}
          liveReply={null} loading={false} autoFollow={true} {...noopTimelineHandlers}
        />,
      );
      expect(h1.getReads()).toBeGreaterThan(0);
      expect(h2.getReads()).toBeGreaterThan(0);
      expect(h3.getReads()).toBeGreaterThan(0);
      h1.resetReads(); h2.resetReads(); h3.resetReads();
      act(() => {
        useThemeStore.getState().setStyleTuningValue("surface_opacity", 0.72);
        useThemeStore.getState().setStyleTuningValue("surface_blur", 18);
        useThemeStore.getState().setStyleKitId(sharedStagePackB.id);
        useThemeStore.getState().setStyleKitId(sharedStagePackA.id);
      });
      expect([h1.getReads(), h2.getReads(), h3.getReads()]).toEqual([0, 0, 0]);
      view.unmount();
    } finally {
      unregisterStylePack(sharedStagePackA.id);
      unregisterStylePack(sharedStagePackB.id);
    }
  });
});
