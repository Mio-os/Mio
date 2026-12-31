import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { useLayoutEffect, useRef } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { MediaImageEntry } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ModelInfo } from "@/api/types";
import { EntityIcon, ImageWithFallback } from "@/designsystem";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { InAppFilesModal } from "@/features/chat/composer/InAppFilesModal";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageImageAttachment } from "@/features/chat/timeline/MessageAttachmentView";
import { UserMessageBubble } from "@/features/chat/timeline/UserMessageBubble";
import { PreferenceBackgroundCard } from "@/features/settings/PreferenceBackgroundCard";
import { NodeFilePreviewModal } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { usePreferencesStore } from "@/store/preferencesStore";

const ANCHOR = {
  onManualExpand: vi.fn(),
  onManualCollapse: vi.fn(),
  enterReading: vi.fn(),
};

const SAMPLE_IMG: MediaImageEntry = {
  reference: "media_corrupt_001",
  width: 512,
  height: 512,
  time: 1700000000000,
};

const TEST_MODEL: ModelInfo = {
  id: "m-1",
  wireId: "gpt-test",
  name: "GPT Test",
  providerId: "p-1",
  providerName: "OpenAI",
  type: "CHAT",
};

beforeEach(() => {
  vi.clearAllMocks();
  vi.stubGlobal("URL", {
    ...URL,
    createObjectURL: vi.fn(() => "blob:mock-corrupt-png"),
    revokeObjectURL: vi.fn(),
  });
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  useNodeStore.setState({ client: null, serverInfo: null });
  usePreferencesStore.setState({
    bgMode: "default",
    bgImageUrl: "",
    bgLocalObjectUrl: null,
    bgImageSource: "url",
  });
});

describe("BUG-0002: ImageWithFallback 与全聊天/同类图片表面的损坏 PNG 兜底回归", () => {
  it("ImageWithFallback 遇破图立刻卸载 img 并展示兜底，切换 src 或 resetKey 后自动复位", () => {
    const { container, rerender } = render(
      <ImageWithFallback
        src="blob:bad-1"
        alt="测试图"
        resetKey={1}
        fallback={<span>图片加载或解码失败</span>}
      />,
    );

    const img = screen.getByAltText("测试图");
    fireEvent.error(img);
    expect(container.querySelector("img")).toBeNull();
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();

    // 切换 src -> 自动清错并重新挂载 <img>
    rerender(
      <ImageWithFallback
        src="blob:good-2"
        alt="测试图"
        resetKey={1}
        fallback={<span>图片加载或解码失败</span>}
      />,
    );
    expect(screen.getByAltText("测试图")).toHaveAttribute("src", "blob:good-2");
    expect(screen.queryByText("图片加载或解码失败")).not.toBeInTheDocument();

    // 再次报错后模拟弹窗关闭再重开（resetKey 变更）-> 自动重置
    fireEvent.error(screen.getByAltText("测试图"));
    expect(container.querySelector("img")).toBeNull();
    rerender(
      <ImageWithFallback
        src="blob:good-2"
        alt="测试图"
        resetKey={false}
        fallback={<span>图片加载或解码失败</span>}
      />,
    );
    rerender(
      <ImageWithFallback
        src="blob:good-2"
        alt="测试图"
        resetKey={true}
        fallback={<span>图片加载或解码失败</span>}
      />,
    );
    expect(screen.getByAltText("测试图")).toBeInTheDocument();

    // 空 src 直接渲染兜底且零 img
    rerender(
      <ImageWithFallback src="" alt="测试图" fallback={<span>空源兜底</span>} />,
    );
    expect(container.querySelector("img")).toBeNull();
    expect(screen.getByText("空源兜底")).toBeInTheDocument();
  });

  it("表面 1（InAppFilesModal）：覆盖 HTTP-200 损坏 PNG 解码失败与 HTTP 拉取失败，均无破图且仍可选中并添加", async () => {
    const onConfirm = vi.fn();
    const onClose = vi.fn();
    const mockClient = {
      listMediaImages: vi.fn().mockResolvedValue([SAMPLE_IMG]),
      listAttachmentDocuments: vi.fn().mockResolvedValue([]),
      fetchMediaBlob: vi.fn().mockResolvedValue(new Blob(["not-a-png"], { type: "image/png" })),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    render(<InAppFilesModal open onClose={onClose} onConfirm={onConfirm} />);

    // HTTP-200 损坏字节 -> <img> 触发 onError -> 卸载 <img> 并渲染「图片加载或解码失败」
    const tileImg = await screen.findByAltText(SAMPLE_IMG.reference);
    fireEvent.error(tileImg);
    expect(document.querySelectorAll("img")).toHaveLength(0);
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();

    // 仍允许点击选中并点击「添加 (1)」
    fireEvent.click(screen.getByText("图片加载或解码失败").closest("button")!);
    const addBtn = screen.getByRole("button", { name: "添加 (1)" });
    expect(addBtn).not.toBeDisabled();
    fireEvent.click(addBtn);
    await waitFor(() => {
      expect(onConfirm).toHaveBeenCalledTimes(1);
    });
    expect(onConfirm.mock.calls[0][0][0].kind).toBe("image");
    expect(onConfirm.mock.calls[0][0][0].previewUrl).toBeUndefined();
    expect(onConfirm.mock.calls[0][0][0].part).toEqual({ type: "image", url: SAMPLE_IMG.reference });

    // 场景 B：fetchMediaBlob HTTP 报错 -> 直接展示「图片加载或解码失败」且零 img
    cleanup();
    const failingClient = {
      listMediaImages: vi.fn().mockResolvedValue([SAMPLE_IMG]),
      listAttachmentDocuments: vi.fn().mockResolvedValue([]),
      fetchMediaBlob: vi.fn().mockRejectedValue(new Error("HTTP 500")),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: failingClient });

    render(<InAppFilesModal open onClose={vi.fn()} onConfirm={vi.fn()} />);
    expect(await screen.findByText("图片加载或解码失败")).toBeInTheDocument();
    expect(document.querySelectorAll("img")).toHaveLength(0);
  });

  it("表面 2（ComposerBar 附件芯片）：损坏 PNG 解码失败与无 previewUrl 均显示图片失败徽章，绝不回退 AppIcons.Code", async () => {
    const mockClient = {
      listMediaImages: vi.fn().mockResolvedValue([SAMPLE_IMG]),
      listAttachmentDocuments: vi.fn().mockResolvedValue([]),
      fetchMediaBlob: vi.fn().mockResolvedValue(new Blob(["bad-png"], { type: "image/png" })),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    render(
      <ComposerBar
        activeSessionId="s1"
        models={[TEST_MODEL]}
        selectedModelId={TEST_MODEL.id}
        generating={false}
        disabled={false}
        onSelectModel={() => {}}
        onSend={async () => {}}
        onStop={async () => {}}
      />,
    );

    // 通过「添加 -> 应用内」添加损坏 PNG
    fireEvent.click(screen.getByRole("button", { name: "添加图片、文件或应用内资源" }));
    fireEvent.click(screen.getByRole("button", { name: "应用内" }));
    const modalImg = await screen.findByAltText(SAMPLE_IMG.reference);
    fireEvent.error(modalImg);
    fireEvent.click(screen.getByText("图片加载或解码失败").closest("button")!);
    fireEvent.click(screen.getByRole("button", { name: "添加 (1)" }));

    // 缩略图已在选择器内解码失败，确认添加后不再透传损坏 data: URI，芯片直接显示「图片预览失败」徽章且零 <img>
    const badge = await screen.findByLabelText("图片预览失败");
    expect(screen.queryByAltText(SAMPLE_IMG.reference)).not.toBeInTheDocument();
    expect(badge).toHaveAttribute("title", "图片加载或解码失败");
    expect(badge.closest("div")?.querySelectorAll("img")).toHaveLength(0);
    expect(badge.querySelector("svg.lucide-file-code")).toBeNull();

    // 若 fetchMediaBlob 失败（无 previewUrl），添加后直接呈现图片预览失败徽章而非 AppIcons.Code
    cleanup();
    const failFetchClient = {
      listMediaImages: vi.fn().mockResolvedValue([SAMPLE_IMG]),
      listAttachmentDocuments: vi.fn().mockResolvedValue([]),
      fetchMediaBlob: vi.fn().mockRejectedValue(new Error("500")),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: failFetchClient });

    render(
      <ComposerBar
        activeSessionId="s1"
        models={[TEST_MODEL]}
        selectedModelId={TEST_MODEL.id}
        generating={false}
        disabled={false}
        onSelectModel={() => {}}
        onSend={async () => {}}
        onStop={async () => {}}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "添加图片、文件或应用内资源" }));
    fireEvent.click(screen.getByRole("button", { name: "应用内" }));
    const failTile = await screen.findByText("图片加载或解码失败");
    fireEvent.click(failTile.closest("button")!);
    fireEvent.click(screen.getByRole("button", { name: "添加 (1)" }));

    const noPreviewBadge = await screen.findByLabelText("图片预览失败");
    expect(noPreviewBadge).toHaveAttribute("title", "图片加载或解码失败");
    expect(screen.queryByAltText(SAMPLE_IMG.reference)).not.toBeInTheDocument();
    expect(noPreviewBadge.closest("div")?.querySelectorAll("img")).toHaveLength(0);
    expect(noPreviewBadge.querySelector("svg.lucide-file-code")).toBeNull();

    // 场景 C：即使通过本地图库上传损坏 PNG（直接生成 data: URI），芯片挂出 <img> 触发早到 onError 也立即卸载并显徽章
    cleanup();
    const origSetAttr = Element.prototype.setAttribute;
    const setAttrSpy = vi
      .spyOn(Element.prototype, "setAttribute")
      .mockImplementation(function (this: Element, name: string, value: string) {
        const ret = origSetAttr.call(this, name, value);
        if (this.tagName === "IMG" && name.toLowerCase() === "src" && value.startsWith("data:image/png;base64,")) {
          queueMicrotask(() => {
            this.dispatchEvent(new Event("error"));
          });
        }
        return ret;
      });
    try {
      const { container } = render(
        <ComposerBar
          activeSessionId="s1"
          models={[TEST_MODEL]}
          selectedModelId={TEST_MODEL.id}
          generating={false}
          disabled={false}
          onSelectModel={() => {}}
          onSend={async () => {}}
          onStop={async () => {}}
        />,
      );
      const imageInput = container.querySelector('input[type="file"][accept="image/*"]') as HTMLInputElement;
      const corruptFile = new File(["not-a-png"], "corrupt_local.png", { type: "image/png" });
      fireEvent.change(imageInput, { target: { files: [corruptFile] } });

      const localBadge = await screen.findByLabelText("图片预览失败");
      expect(localBadge).toHaveAttribute("title", "图片加载或解码失败");
      expect(screen.queryByAltText("corrupt_local.png")).not.toBeInTheDocument();
      expect(localBadge.closest("div")?.querySelectorAll("img")).toHaveLength(0);
      expect(localBadge.querySelector("svg.lucide-file-code")).toBeNull();
    } finally {
      setAttrSpy.mockRestore();
    }
  });

  it("表面 3 & 4（消息气泡与图片预览灯箱）：覆盖损坏 PNG 与拉取失败，点击预览打开灯箱并展示兜底，切换有效图恢复正常", async () => {
    const mockClient = {
      fetchMediaBlob: vi.fn().mockResolvedValue(new Blob(["corrupt"], { type: "image/png" })),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    const { rerender } = render(
      <ListAnchorProvider value={ANCHOR}>
        <MessageImageAttachment url="media_corrupt_001" />
      </ListAnchorProvider>,
    );

    const bubbleImg = await screen.findByAltText("图片附件");
    fireEvent.error(bubbleImg);
    expect(document.querySelectorAll("img")).toHaveLength(0);

    const previewBtn = screen.getByRole("button", { name: "预览图片附件" });
    expect(previewBtn).toHaveTextContent("图片加载或解码失败");

    // 点击预览按钮打开「图片预览」灯箱 -> 灯箱破图同样卸载 <img> 并渲染「图片加载或解码失败」
    fireEvent.click(previewBtn);
    expect(screen.getByText("图片预览")).toBeInTheDocument();
    const lightboxImg = screen.getByAltText("图片附件大图");
    fireEvent.error(lightboxImg);
    expect(document.querySelectorAll("img")).toHaveLength(0);
    expect(screen.getAllByText("图片加载或解码失败")).toHaveLength(2);

    // 关闭灯箱并切换为正常图片直链 -> 气泡与灯箱均清除错误态并正常挂载 <img>
    fireEvent.click(screen.getByRole("button", { name: "关闭预览" }));
    rerender(
      <ListAnchorProvider value={ANCHOR}>
        <MessageImageAttachment url="data:image/png;base64,iVBORw0KGgo=" />
      </ListAnchorProvider>,
    );
    expect(screen.getByAltText("图片附件")).toHaveAttribute(
      "src",
      "data:image/png;base64,iVBORw0KGgo=",
    );
    expect(screen.queryByText("图片加载或解码失败")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "预览图片附件" }));
    expect(screen.getByAltText("图片附件大图")).toHaveAttribute(
      "src",
      "data:image/png;base64,iVBORw0KGgo=",
    );

    // HTTP fetchMediaBlob 失败时：气泡与灯箱仍可点击预览且零 broken <img>
    cleanup();
    const errClient = {
      fetchMediaBlob: vi.fn().mockRejectedValue(new Error("404")),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: errClient });
    render(
      <ListAnchorProvider value={ANCHOR}>
        <MessageImageAttachment url="media_missing_404" />
      </ListAnchorProvider>,
    );
    const errBtn = await screen.findByRole("button", { name: "预览图片附件" });
    expect(errBtn).toHaveTextContent("图片加载或解码失败");
    expect(document.querySelectorAll("img")).toHaveLength(0);
    fireEvent.click(errBtn);
    expect(screen.getByText("图片预览")).toBeInTheDocument();
    expect(screen.getAllByText("图片加载或解码失败")).toHaveLength(2);
    expect(document.querySelectorAll("img")).toHaveLength(0);
  });

  it("同类表面（NodeFilePreviewModal / PreferenceBackgroundCard / UserMessageBubble / EntityIcon）破图兜底与 src 切换复位", async () => {
    // 1. EntityIcon：破图回退首字，换源恢复
    const { rerender: rerenderIcon } = render(
      <EntityIcon name="Alice" image="https://example.com/broken.png" size={36} />,
    );
    fireEvent.error(screen.getByAltText("Alice"));
    expect(document.querySelectorAll("img")).toHaveLength(0);
    expect(screen.getByText("A")).toBeInTheDocument();

    rerenderIcon(<EntityIcon name="Alice" image="https://example.com/valid.png" size={36} />);
    expect(screen.getByAltText("Alice")).toHaveAttribute("src", "https://example.com/valid.png");
    cleanup();

    // 2. UserMessageBubble 头像：破图回退 EntityIcon 首字，换源恢复
    const userMsg: ChatMessage = {
      id: "u-1",
      role: "User",
      parts: [{ type: "text", content: "hello" }],
      createdAt: 1000,
    };
    const { rerender: rerenderBubble } = render(
      <ListAnchorProvider value={ANCHOR}>
        <UserMessageBubble
          message={userMsg}
          plain="hello"
          copyableText="hello"
          copied={false}
          isOptimistic={false}
          sessionBusy={false}
          timeLabel={null}
          showUserAvatar
          showMessageBubble
          userName="Bob"
          userAvatarUrl="blob:bad-avatar"
          onCopy={() => {}}
          confirmDialogNode={null}
        />
      </ListAnchorProvider>,
    );
    fireEvent.error(screen.getByAltText("Bob"));
    expect(document.querySelectorAll("img")).toHaveLength(0);
    expect(screen.getByText("B")).toBeInTheDocument();

    rerenderBubble(
      <ListAnchorProvider value={ANCHOR}>
        <UserMessageBubble
          message={userMsg}
          plain="hello"
          copyableText="hello"
          copied={false}
          isOptimistic={false}
          sessionBusy={false}
          timeLabel={null}
          showUserAvatar
          showMessageBubble
          userName="Bob"
          userAvatarUrl="blob:good-avatar"
          onCopy={() => {}}
          confirmDialogNode={null}
        />
      </ListAnchorProvider>,
    );
    expect(screen.getByAltText("Bob")).toHaveAttribute("src", "blob:good-avatar");
    cleanup();

    // 3. PreferenceBackgroundCard 背景预览：破图切换「图片加载或解码失败」，改 URL 后恢复
    usePreferencesStore.setState({
      bgSourcePolicy: "local",
      bgMode: "image",
      bgImageSource: "url",
      bgImageUrl: "https://example.com/corrupt-bg.png",
      bgLocalObjectUrl: "",
    });
    render(<PreferenceBackgroundCard />);
    fireEvent.error(screen.getByAltText("当前背景预览"));
    expect(document.querySelectorAll("img")).toHaveLength(0);
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();

    fireEvent.change(screen.getByPlaceholderText("或填入图片链接（https://...）"), {
      target: { value: "https://example.com/valid-bg.png" },
    });
    expect(await screen.findByAltText("当前背景预览")).toHaveAttribute(
      "src",
      "https://example.com/valid-bg.png",
    );
    cleanup();

    // 4. NodeFilePreviewModal 图片交付预览：破图切换兜底，关开弹窗重置
    const nodeClient = {
      statNodeFile: vi.fn().mockResolvedValue({
        name: "chart.png",
        sizeBytes: 128,
        mimeType: "image/png",
        isText: false,
      }),
      fetchNodeFileRaw: vi.fn().mockResolvedValue(new Blob(["bad"], { type: "image/png" })),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: nodeClient });

    const { rerender: rerenderNodeModal } = render(
      <NodeFilePreviewModal open path="/tmp/chart.png" onClose={() => {}} />,
    );
    const previewImg = await screen.findByAltText("chart.png");
    fireEvent.error(previewImg);
    expect(document.querySelectorAll("img")).toHaveLength(0);
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();

    rerenderNodeModal(<NodeFilePreviewModal open={false} path="/tmp/chart.png" onClose={() => {}} />);
    rerenderNodeModal(<NodeFilePreviewModal open path="/tmp/chart.png" onClose={() => {}} />);
    expect(await screen.findByAltText("chart.png")).toBeInTheDocument();
  });

  it("反例回归（data: URI 首帧早到 onError）：在 passive useEffect 之前触发 error 绝不被重置回破图", () => {
    function ImmediateFailHarness({ src, resetKey }: { src: string; resetKey?: number }) {
      const boxRef = useRef<HTMLDivElement>(null);
      useLayoutEffect(() => {
        const img = boxRef.current?.querySelector("img");
        if (img && src.startsWith("data:image/png;base64,CORRUPT")) {
          img.dispatchEvent(new Event("error"));
        }
      }, [src, resetKey]);
      return (
        <div ref={boxRef}>
          <ImageWithFallback
            src={src}
            resetKey={resetKey}
            alt="损坏data图"
            fallback={<span>图片加载或解码失败</span>}
          />
        </div>
      );
    }

    // 1. 首次挂载即为损坏 data: URI，layout 阶段早到 onError 不得被任何挂载期 useEffect 覆盖
    const { container, rerender } = render(
      <ImmediateFailHarness src="data:image/png;base64,CORRUPT1" resetKey={1} />,
    );
    expect(container.querySelector("img")).toBeNull();
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();

    // 2. 切到有效图片（正例边界）-> 正常挂载 <img>，无报错兜底
    rerender(<ImmediateFailHarness src="data:image/png;base64,VALID" resetKey={1} />);
    expect(screen.getByAltText("损坏data图")).toHaveAttribute(
      "src",
      "data:image/png;base64,VALID",
    );
    expect(screen.queryByText("图片加载或解码失败")).not.toBeInTheDocument();

    // 3. 切到另一张损坏 data: URI -> 切换后首帧早到 onError 同样立刻卸载 <img>
    rerender(<ImmediateFailHarness src="data:image/png;base64,CORRUPT2" resetKey={2} />);
    expect(container.querySelector("img")).toBeNull();
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();
  });

  it("反例回归（InAppFilesModal 关开重进）：绝不向 DOM 挂载已 revoke 的旧 blob: URL，有效图添加仍携带 previewUrl", async () => {
    let seq = 0;
    const revoked: string[] = [];
    const assignedImgSrcs: string[] = [];
    vi.stubGlobal("URL", {
      ...URL,
      createObjectURL: vi.fn(() => `blob:inapp-open-${++seq}`),
      revokeObjectURL: vi.fn((u: string) => {
        revoked.push(u);
      }),
    });

    const origSetAttr = Element.prototype.setAttribute;
    const setAttrSpy = vi
      .spyOn(Element.prototype, "setAttribute")
      .mockImplementation(function (this: Element, name: string, value: string) {
        if (this.tagName === "IMG" && name.toLowerCase() === "src") {
          assignedImgSrcs.push(value);
        }
        return origSetAttr.call(this, name, value);
      });

    let resolveSecondFetch!: (blob: Blob) => void;
    const fetchMediaBlob = vi
      .fn<() => Promise<Blob>>()
      .mockResolvedValueOnce(new Blob(["valid-png"], { type: "image/png" }))
      .mockImplementationOnce(
        () =>
          new Promise<Blob>((resolve) => {
            resolveSecondFetch = resolve;
          }),
      );
    const mockClient = {
      listMediaImages: vi.fn().mockResolvedValue([SAMPLE_IMG]),
      listAttachmentDocuments: vi.fn().mockResolvedValue([]),
      fetchMediaBlob,
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    const onConfirm = vi.fn();
    try {
      // 首次打开：挂载 blob:inapp-open-1，验证正例（未报错图片添加时携带 data: previewUrl）
      const { rerender } = render(
        <InAppFilesModal open onClose={vi.fn()} onConfirm={onConfirm} />,
      );
      const firstImg = await screen.findByAltText(SAMPLE_IMG.reference);
      expect(firstImg).toHaveAttribute("src", "blob:inapp-open-1");

      fireEvent.click(firstImg.closest("button")!);
      fireEvent.click(screen.getByRole("button", { name: "添加 (1)" }));
      await waitFor(() => {
        expect(onConfirm).toHaveBeenCalledTimes(1);
      });
      expect(onConfirm.mock.calls[0][0][0].previewUrl).toMatch(/^data:image\/png;base64,/);

      // 关闭弹窗：必须 revoke blob:inapp-open-1
      rerender(<InAppFilesModal open={false} onClose={vi.fn()} onConfirm={onConfirm} />);
      expect(revoked).toContain("blob:inapp-open-1");

      // 清空观测记录后重新打开：首帧严禁向任何 <img> 写入已 revoke 的 blob:inapp-open-1
      assignedImgSrcs.length = 0;
      rerender(<InAppFilesModal open onClose={vi.fn()} onConfirm={onConfirm} />);
      expect(assignedImgSrcs).not.toContain("blob:inapp-open-1");
      expect(document.querySelectorAll("img")).toHaveLength(0);

      // 等待第二次 fetchMediaBlob 发出后放行 -> 应挂载新 blob:inapp-open-2，全程零 revoked URL
      await waitFor(() => {
        expect(fetchMediaBlob).toHaveBeenCalledTimes(2);
      });
      resolveSecondFetch(new Blob(["valid-png-2"], { type: "image/png" }));
      const secondImg = await screen.findByAltText(SAMPLE_IMG.reference);
      expect(secondImg).toHaveAttribute("src", "blob:inapp-open-2");
      expect(assignedImgSrcs).not.toContain("blob:inapp-open-1");
    } finally {
      setAttrSpy.mockRestore();
    }
  });

  it("反例回归（NodeFilePreviewModal 关开重进）：绝不挂载已 revoke 的旧 blob: URL", async () => {
    let seq = 0;
    const revoked: string[] = [];
    const assignedImgSrcs: string[] = [];
    vi.stubGlobal("URL", {
      ...URL,
      createObjectURL: vi.fn(() => `blob:node-preview-${++seq}`),
      revokeObjectURL: vi.fn((u: string) => {
        revoked.push(u);
      }),
    });

    const origSetAttr = Element.prototype.setAttribute;
    const setAttrSpy = vi
      .spyOn(Element.prototype, "setAttribute")
      .mockImplementation(function (this: Element, name: string, value: string) {
        if (this.tagName === "IMG" && name.toLowerCase() === "src") {
          assignedImgSrcs.push(value);
        }
        return origSetAttr.call(this, name, value);
      });

    let resolveSecondRaw!: (blob: Blob) => void;
    const fetchNodeFileRaw = vi
      .fn<() => Promise<Blob>>()
      .mockResolvedValueOnce(new Blob(["png-1"], { type: "image/png" }))
      .mockImplementationOnce(
        () =>
          new Promise<Blob>((resolve) => {
            resolveSecondRaw = resolve;
          }),
      );
    const nodeClient = {
      statNodeFile: vi.fn().mockResolvedValue({
        name: "chart.png",
        sizeBytes: 128,
        mimeType: "image/png",
        isText: false,
      }),
      fetchNodeFileRaw,
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: nodeClient });

    try {
      const { rerender } = render(
        <NodeFilePreviewModal open path="/tmp/chart.png" onClose={() => {}} />,
      );
      expect(await screen.findByAltText("chart.png")).toHaveAttribute("src", "blob:node-preview-1");

      rerender(<NodeFilePreviewModal open={false} path="/tmp/chart.png" onClose={() => {}} />);
      expect(revoked).toContain("blob:node-preview-1");

      // 重新打开后首帧绝不能向任何 <img> 写入已 revoke 的 blob:node-preview-1
      assignedImgSrcs.length = 0;
      rerender(<NodeFilePreviewModal open path="/tmp/chart.png" onClose={() => {}} />);
      expect(assignedImgSrcs).not.toContain("blob:node-preview-1");
      expect(document.querySelectorAll("img")).toHaveLength(0);

      await waitFor(() => {
        expect(fetchNodeFileRaw).toHaveBeenCalledTimes(2);
      });
      resolveSecondRaw(new Blob(["png-2"], { type: "image/png" }));
      expect(await screen.findByAltText("chart.png")).toHaveAttribute("src", "blob:node-preview-2");
      expect(assignedImgSrcs).not.toContain("blob:node-preview-1");
    } finally {
      setAttrSpy.mockRestore();
    }
  });
});
