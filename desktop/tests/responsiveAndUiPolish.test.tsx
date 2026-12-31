import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { SkillSummary } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ModelInfo } from "@/api/types";
import { ContentReveal, SettingsSubTabs } from "@/designsystem";
import { ChatPage } from "@/features/chat/ChatPage";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { SkillFilesPanel } from "@/features/skill/SkillFilesPanel";
import { SkillsSection } from "@/features/skill/SkillsSection";
import { SettingsPage } from "@/shell/SettingsPage";
import { SettingsTreeNav } from "@/shell/SettingsTreeNav";
import { resetStreamLifecycle } from "@/store/chatStreamLifecycle";
import { useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";

const TEST_MODEL: ModelInfo = {
  id: "m-polish",
  wireId: "mio-mock-chat",
  name: "Mio Mock Chat",
  providerId: "p-mock",
  providerName: "Mock",
  type: "CHAT",
};

function makeFakeClient(overrides: Record<string, unknown> = {}): MioBackendClient {
  return {
    getUserProfile: vi.fn().mockResolvedValue({
      name: "Mio 用户",
      persona: "",
      hasAvatar: false,
      avatarVersion: "",
    }),
    getWorkspaceHooks: vi.fn().mockResolvedValue({ exists: false, trusted: true, hooks: [] }),
    getWorkspaceProjectSkills: vi.fn().mockResolvedValue([]),
    listWorkspaces: vi.fn().mockResolvedValue([]),
    regenerateMessage: vi.fn().mockResolvedValue("run-retry-polish"),
    listSkills: vi.fn().mockResolvedValue({ summaries: [], errorMessage: null }),
    listBundledSkills: vi.fn().mockResolvedValue([]),
    listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([]),
    listSkillTree: vi
      .fn()
      .mockResolvedValue([{ relPath: "SKILL.md", name: "SKILL.md", isDir: false, sizeBytes: 18 }]),
    readSkillText: vi.fn().mockResolvedValue("# skill body"),
    writeSkillText: vi.fn().mockResolvedValue(true),
    createSkillFolder: vi.fn().mockResolvedValue(true),
    deleteSkillEntry: vi.fn().mockResolvedValue(true),
    getGlobalConfig: vi.fn().mockResolvedValue({}),
    listModels: vi.fn().mockResolvedValue([TEST_MODEL]),
    listAssistants: vi.fn().mockResolvedValue([]),
    listProviders: vi.fn().mockResolvedValue([]),
    ...overrides,
  } as unknown as MioBackendClient;
}

class ControlledResizeObserver {
  static instances: ControlledResizeObserver[] = [];
  readonly callback: ResizeObserverCallback;
  readonly targets = new Set<Element>();

  constructor(cb: ResizeObserverCallback) {
    this.callback = cb;
    ControlledResizeObserver.instances.push(this);
  }

  observe(el: Element) {
    this.targets.add(el);
  }

  unobserve(el: Element) {
    this.targets.delete(el);
  }

  disconnect() {
    this.targets.clear();
  }

  static triggerWidth(el: Element, width: number) {
    for (const inst of ControlledResizeObserver.instances) {
      if (!inst.targets.has(el)) continue;
      inst.callback(
        [{ target: el, contentRect: { width, height: 40 } } as ResizeObserverEntry],
        inst as unknown as ResizeObserver,
      );
    }
  }

  static reset() {
    ControlledResizeObserver.instances = [];
  }
}

const originalResizeObserver = window.ResizeObserver;
const originalRaf = window.requestAnimationFrame;
const originalCancelRaf = window.cancelAnimationFrame;

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  ControlledResizeObserver.reset();
  Object.defineProperty(window, "ResizeObserver", {
    writable: true,
    value: originalResizeObserver,
  });
  window.requestAnimationFrame = originalRaf;
  window.cancelAnimationFrame = originalCancelRaf;
  resetStreamLifecycle();
  useChatStore.getState().resetForNodeSwitch();
  useNodeStore.setState({ client: null, status: "disconnected", serverInfo: null });
  useNavStore.setState({ sessionViewMode: "chat", settingsSection: "preferences" });
});

describe("BUG-0024: ComposerBar 隐藏挂载 scrollHeight===0 禁止锁死 0px，并在恢复可见/输入时正确测高", () => {
  it("反例 + 正例：隐藏态 scrollHeight=0 不写 0px；切回可见宽度后按真实高度测高并封顶 190px", () => {
    Object.defineProperty(window, "ResizeObserver", {
      writable: true,
      value: ControlledResizeObserver,
    });
    const rafQueue: FrameRequestCallback[] = [];
    window.requestAnimationFrame = vi.fn((cb: FrameRequestCallback) => {
      rafQueue.push(cb);
      return rafQueue.length;
    });
    window.cancelAnimationFrame = vi.fn();

    let mockScrollHeight = 0;
    const scrollHeightDesc = Object.getOwnPropertyDescriptor(
      HTMLElement.prototype,
      "scrollHeight",
    );
    Object.defineProperty(HTMLElement.prototype, "scrollHeight", {
      configurable: true,
      get() {
        return mockScrollHeight;
      },
    });

    try {
      render(
        <ComposerBar
          models={[TEST_MODEL]}
          selectedModelId={TEST_MODEL.id}
          generating={false}
          disabled={false}
          onSelectModel={vi.fn()}
          onSend={vi.fn().mockResolvedValue(undefined)}
          onStop={vi.fn().mockResolvedValue(undefined)}
        />,
      );

      const textarea = screen.getByPlaceholderText(/输入消息/) as HTMLTextAreaElement;

      // 1. 反例：display: none 下 scrollHeight === 0，绝对禁止写入 "0px"
      expect(textarea.style.height).not.toBe("0px");
      expect(textarea.style.height).toBe("");
      expect(textarea).toHaveAttribute("rows", "1");
      expect(textarea.className).toContain("min-h-[24px]");

      // 2. 正例：从隐藏切回可见（ResizeObserver 宽度 0 -> 420），立即按真实 scrollHeight=72 设高
      mockScrollHeight = 72;
      act(() => {
        ControlledResizeObserver.triggerWidth(textarea, 420);
        while (rafQueue.length > 0) rafQueue.shift()?.(16);
      });
      expect(textarea.style.height).toBe("72px");

      // 3. 正例边界：输入超长文本 scrollHeight=280 时封顶 190px
      mockScrollHeight = 280;
      fireEvent.change(textarea, { target: { value: "line1\nline2\nline3\nline4\nline5" } });
      expect(textarea.style.height).toBe("190px");

      // 4. 反例回归：再次切入隐藏态且草稿清空，scrollHeight=0 时清空 height 而非写入 "0px"
      mockScrollHeight = 0;
      fireEvent.change(textarea, { target: { value: "" } });
      expect(textarea.style.height).not.toBe("0px");
      expect(textarea.style.height).toBe("");
    } finally {
      if (scrollHeightDesc) {
        Object.defineProperty(HTMLElement.prototype, "scrollHeight", scrollHeightDesc);
      } else {
        delete (HTMLElement.prototype as unknown as Record<string, unknown>).scrollHeight;
      }
    }
  });
});

describe("BUG-0025: ChatPage 错误横幅改为常规文档流不透明条，严禁绝对定位遮挡首条用户气泡", () => {
  it("正反例：错误横幅无 absolute 重叠定位且具备实底不透明属性，同时保留重试与关闭交互", () => {
    const client = makeFakeClient();
    const u1: ChatMessage = {
      id: "u-top-1",
      role: "User",
      parts: [{ type: "text", content: "首条用户消息不可被错误横幅遮挡" }],
      createdAt: 1000,
    };
    const errText = "服务端错误（500）：上游临时故障";

    useNodeStore.setState({ client, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-banner",
      sessions: [
        {
          id: "s-banner",
          title: "Banner Test",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: 1000,
          pinned: false,
        },
      ],
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      messages: [u1],
      versions: { [u1.id]: [u1.id] },
      bannerError: errText,
      bannerErrorRetry: { sessionId: "s-banner", error: errText },
    });

    const { container } = render(<ChatPage connected={true} />);

    const alert = screen.getByRole("alert");
    // 1. 反例：横幅与包裹容器均不得使用 absolute 绝对定位覆压消息区
    expect(alert.className).not.toMatch(/\babsolute\b/);
    expect(alert.parentElement?.className ?? "").not.toMatch(/\babsolute\b/);
    // 2. 正例：实底不透明避免背景透字，且在 DOM 流中位于首条用户消息之前
    expect(alert).toHaveAttribute("data-surface-opaque", "true");
    expect(alert.className).toContain("mio-surface-opaque");

    const firstBubble = container.querySelector('[data-message-id="u-top-1"]') as HTMLElement;
    expect(firstBubble).not.toBeNull();
    expect(
      alert.compareDocumentPosition(firstBubble) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();

    // 3. 正例：点击「重试」正常触发 regenerateMessage 并清掉横幅
    fireEvent.click(within(alert).getByRole("button", { name: "重试" }));
    expect(client.regenerateMessage).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();

    // 4. 正例：重新出现错误后点击「关闭提示」可干净关闭
    act(() => {
      useChatStore.setState({
        bannerError: errText,
        bannerErrorRetry: { sessionId: "s-banner", error: errText },
      });
    });
    const alert2 = screen.getByRole("alert");
    fireEvent.click(within(alert2).getByRole("button", { name: "关闭提示" }));
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });
});

describe("BUG-0026: SettingsSubTabs 挂载、切换与窄屏缩放时自动将激活页签滚入可视区", () => {
  const OPTIONS = [
    { value: "general", label: "通用" },
    { value: "image", label: "图像" },
    { value: "video", label: "视频" },
    { value: "embedding", label: "嵌入" },
    { value: "voice", label: "语音" },
  ] as const;

  it("正例：首次挂载、切换 value 与容器缩窄均对激活页签调用 scrollIntoView；无实现环境安全降级", () => {
    Object.defineProperty(window, "ResizeObserver", {
      writable: true,
      value: ControlledResizeObserver,
    });
    const rafQueue: FrameRequestCallback[] = [];
    window.requestAnimationFrame = vi.fn((cb: FrameRequestCallback) => {
      rafQueue.push(cb);
      return rafQueue.length;
    });
    window.cancelAnimationFrame = vi.fn();

    const scrollSpy = vi.fn();
    const origScrollIntoView = Element.prototype.scrollIntoView;
    Object.defineProperty(Element.prototype, "scrollIntoView", {
      configurable: true,
      writable: true,
      value: scrollSpy,
    });

    try {
      const onChange = vi.fn();
      const { rerender } = render(
        <SettingsSubTabs value="voice" options={OPTIONS} onChange={onChange} />,
      );

      const voiceTab = screen.getByRole("tab", { name: "语音" });
      expect(scrollSpy).toHaveBeenCalledTimes(1);
      expect(scrollSpy.mock.instances[0]).toBe(voiceTab);
      expect(scrollSpy).toHaveBeenLastCalledWith({
        behavior: "auto",
        inline: "nearest",
        block: "nearest",
      });

      // 切换激活页签 -> 自动滚动新激活页签
      rerender(<SettingsSubTabs value="video" options={OPTIONS} onChange={onChange} />);
      const videoTab = screen.getByRole("tab", { name: "视频" });
      expect(scrollSpy).toHaveBeenCalledTimes(2);
      expect(scrollSpy.mock.instances[1]).toBe(videoTab);

      // 窄屏容器缩放（如 900px -> 360px）-> 触发 ResizeObserver 重新滚动激活页签入视野
      const tablist = screen.getByRole("tablist");
      act(() => {
        ControlledResizeObserver.triggerWidth(tablist, 360);
        while (rafQueue.length > 0) rafQueue.shift()?.(16);
      });
      expect(scrollSpy).toHaveBeenCalledTimes(3);
      expect(scrollSpy.mock.instances[2]).toBe(videoTab);

      // 反例兜底：jsdom 等缺少 scrollIntoView 时零异常
      Object.defineProperty(Element.prototype, "scrollIntoView", {
        configurable: true,
        writable: true,
        value: undefined,
      });
      expect(() =>
        rerender(<SettingsSubTabs value="general" options={OPTIONS} onChange={onChange} />),
      ).not.toThrow();
    } finally {
      Object.defineProperty(Element.prototype, "scrollIntoView", {
        configurable: true,
        writable: true,
        value: origScrollIntoView,
      });
    }
  });
});

describe("BUG-0027: 移动端滑出抽屉必须实底不透明，杜绝底层正文与 CTA 透字", () => {
  it("正例：mobile-settings-drawer 使用实底 Surface opaque 令牌", () => {
    useNavStore.setState({ settingsSection: "preferences" });
    render(<SettingsPage onConnect={vi.fn()} viewportWidth={390} />);

    fireEvent.click(screen.getByRole("button", { name: "展开设置目录" }));
    const drawerBackdrop = screen.getByTestId("mobile-settings-drawer");
    const drawerSurface = drawerBackdrop.firstElementChild as HTMLElement;
    expect(drawerSurface).not.toBeNull();
    expect(drawerSurface).toHaveAttribute("data-surface-opaque", "true");
    expect(drawerSurface.className).toContain("mio-surface-opaque");
    expect(drawerSurface.className).toContain("mio-slot-dialog-surface");
  });

  it("正反例（同源兄弟）：ChatSidebar 移动抽屉态 opaque=true 启用实底浮层，桌面常驻态保持 panel 材质", () => {
    const baseProps = {
      workspaces: [],
      activeWorkspaceId: null,
      sessions: [],
      activeSessionId: null,
      activePage: "chat" as const,
      generatingSessions: {},
      connected: false,
      onSelectWorkspace: vi.fn(),
      onCreateWorkspace: vi.fn().mockResolvedValue(null),
      onRenameWorkspace: vi.fn(),
      onDeleteWorkspace: vi.fn(),
      onSelectSession: vi.fn(),
      onRenameSession: vi.fn(),
      onTogglePin: vi.fn(),
      onDeleteSession: vi.fn(),
    };

    const { container, rerender } = render(<ChatSidebar {...baseProps} opaque={true} />);
    const mobileAside = container.querySelector("aside") as HTMLElement;
    expect(mobileAside).toHaveAttribute("data-surface-opaque", "true");
    expect(mobileAside.className).toContain("mio-surface-opaque");
    expect(mobileAside.className).toContain("mio-slot-dialog-surface");

    rerender(<ChatSidebar {...baseProps} opaque={false} />);
    const desktopAside = container.querySelector("aside") as HTMLElement;
    expect(desktopAside).not.toHaveAttribute("data-surface-opaque");
    expect(desktopAside.className).not.toContain("mio-surface-opaque");
    expect(desktopAside.className).toContain("mio-slot-control-raised");
  });
});

describe("BUG-0028: 技能文件保存仅展示唯一提示横幅，杜绝内外双条叠罗汉", () => {
  it("反例 + 正例：SkillsSection 托管 onSaved 时保存只渲染 1 条外层横幅；独立挂载无 onSaved 时回退 1 条本地横幅", async () => {
    const skill: SkillSummary = {
      name: "demo-skill",
      description: "测试技能",
      fileCount: 1,
      hasSkillMd: true,
      lastModifiedMillis: 1000,
    };
    const client = makeFakeClient({
      listSkills: vi.fn().mockResolvedValue({ summaries: [skill], errorMessage: null }),
    });
    useNodeStore.setState({ client, status: "connected", activeNodeId: "n1" });

    render(<SkillsSection createSignal={0} />);

    // 等待技能与 SKILL.md 加载完毕
    const saveBtn = await screen.findByRole("button", { name: "保存文件" });
    await waitFor(() => expect(saveBtn).not.toBeDisabled());

    // 先在子面板内新建一个文件，触发一次本地 notice；再保存，验证本地 notice 被清空、绝不叠两条
    fireEvent.click(screen.getByRole("button", { name: "新建文件" }));
    const nameInput = screen.getByPlaceholderText(/notes\.md/);
    fireEvent.change(nameInput, { target: { value: "extra.md" } });
    fireEvent.click(screen.getByRole("button", { name: "建" }));
    await waitFor(() =>
      expect(screen.getByRole("status")).toHaveTextContent("已新建文件：extra.md"),
    );

    // 点击「保存文件」：仅允许渲染 1 条外层状态横幅，禁止双条叠加
    await waitFor(() => expect(screen.getByRole("button", { name: "保存文件" })).not.toBeDisabled());
    fireEvent.click(screen.getByRole("button", { name: "保存文件" }));

    await waitFor(() => {
      const banners = screen.getAllByRole("status");
      expect(banners).toHaveLength(1);
      expect(banners[0]).toHaveTextContent("demo-skill/extra.md 已保存");
    });

    cleanup();

    // 正例回退：未传 onSaved 独立渲染 SkillFilesPanel 时，正常渲染 1 条本地保存横幅
    render(<SkillFilesPanel skillName="solo-skill" />);
    const soloSaveBtn = await screen.findByRole("button", { name: "保存文件" });
    await waitFor(() => expect(soloSaveBtn).not.toBeDisabled());
    fireEvent.click(soloSaveBtn);

    await waitFor(() => {
      const banners = screen.getAllByRole("status");
      expect(banners).toHaveLength(1);
      expect(banners[0]).toHaveTextContent("已保存 SKILL.md");
    });
  });
});

describe("BUG-0029: SettingsTreeNav 收起分组移出键盘焦点与无障碍树，展开后恢复可用", () => {
  it("正反例：收起分组带 aria-hidden/invisible/inert 且子项 tabIndex=-1；展开后恢复可见与 tabIndex=0", () => {
    const onSelectSection = vi.fn();
    const { container } = render(
      <SettingsTreeNav activeSection="preferences" onSelectSection={onSelectSection} />,
    );

    const generalToggle = screen.getByRole("button", { name: "通用设置" });
    const serviceToggle = screen.getByRole("button", { name: "服务配置" });
    expect(generalToggle).toHaveAttribute("aria-expanded", "true");
    expect(serviceToggle).toHaveAttribute("aria-expanded", "false");

    const generalPanel = generalToggle.nextElementSibling as HTMLElement;
    const servicePanel = serviceToggle.nextElementSibling as HTMLElement;

    // 1. 正例：展开态分组可见、非 inert、子按钮 tabIndex=0
    expect(generalPanel).toHaveAttribute("aria-hidden", "false");
    expect(generalPanel.className).toContain("visible");
    expect(generalPanel.className).not.toContain("invisible");
    expect(generalPanel.hasAttribute("inert")).toBe(false);
    const generalButtons = Array.from(generalPanel.querySelectorAll("button"));
    expect(generalButtons.length).toBeGreaterThan(0);
    for (const btn of generalButtons) {
      expect(btn).toHaveAttribute("tabindex", "0");
    }

    // 2. 反例：折叠态分组带 aria-hidden="true"、invisible、pointer-events-none、inert，子按钮 tabIndex=-1
    expect(servicePanel).toHaveAttribute("aria-hidden", "true");
    expect(servicePanel.className).toContain("invisible");
    expect(servicePanel.className).toContain("pointer-events-none");
    expect(servicePanel.hasAttribute("inert")).toBe(true);
    const serviceButtons = Array.from(servicePanel.querySelectorAll("button"));
    expect(serviceButtons.length).toBeGreaterThan(0);
    for (const btn of serviceButtons) {
      expect(btn).toHaveAttribute("tabindex", "-1");
    }

    // 3. 交互切换：点击展开「服务配置」、折叠「通用设置」后状态准确翻转
    fireEvent.click(serviceToggle);
    expect(serviceToggle).toHaveAttribute("aria-expanded", "true");
    expect(servicePanel).toHaveAttribute("aria-hidden", "false");
    expect(servicePanel.className).toContain("visible");
    expect(servicePanel.hasAttribute("inert")).toBe(false);
    for (const btn of Array.from(servicePanel.querySelectorAll("button"))) {
      expect(btn).toHaveAttribute("tabindex", "0");
    }

    fireEvent.click(generalToggle);
    expect(generalToggle).toHaveAttribute("aria-expanded", "false");
    expect(generalPanel).toHaveAttribute("aria-hidden", "true");
    expect(generalPanel.className).toContain("invisible");
    expect(generalPanel.hasAttribute("inert")).toBe(true);
    for (const btn of Array.from(generalPanel.querySelectorAll("button"))) {
      expect(btn).toHaveAttribute("tabindex", "-1");
    }

    // 确认无残留未收起的隐藏可聚焦按钮
    const collapsedFocusable = container.querySelectorAll(
      '[aria-hidden="true"] button:not([tabindex="-1"])',
    );
    expect(collapsedFocusable).toHaveLength(0);
  });

  it("同源兄弟：ContentReveal 在 visible=false 时同样标记 aria-hidden、invisible 与 inert", () => {
    const { container, rerender } = render(
      <ContentReveal visible={false}>
        <button type="button">折叠内按钮</button>
      </ContentReveal>,
    );
    // 初始 visible=false 且未展开时不挂载 DOM；先展开再收起（releaseWhenClosed=false）验证折叠容器属性
    rerender(
      <ContentReveal visible={true}>
        <button type="button">折叠内按钮</button>
      </ContentReveal>,
    );
    const revealOpen = container.firstElementChild as HTMLElement;
    expect(revealOpen).toHaveAttribute("aria-hidden", "false");
    expect(revealOpen.hasAttribute("inert")).toBe(false);

    rerender(
      <ContentReveal visible={false}>
        <button type="button">折叠内按钮</button>
      </ContentReveal>,
    );
    const revealClosed = container.firstElementChild as HTMLElement;
    expect(revealClosed).toHaveAttribute("aria-hidden", "true");
    expect(revealClosed.className).toContain("invisible");
    expect(revealClosed.hasAttribute("inert")).toBe(true);
  });
});
