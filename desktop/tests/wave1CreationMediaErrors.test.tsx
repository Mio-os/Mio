import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { MediaImageEntry } from "@/api/configTypes";
import { extractApiErrorMessage, HttpTransport, MioApiError } from "@/api/httpTransport";
import type { MioBackendClient } from "@/api/mioClient";
import type { ServerInfoResponse } from "@/api/types";
import { StatusBanner } from "@/designsystem";
import { CreationGallery } from "@/features/creation/CreationGallery";
import { useCreationStore } from "@/features/creation/creationStore";
import { MediaSection } from "@/features/data/MediaSection";
import { resetR2MediaDraftsForTest } from "@/features/data/R2MediaSettingsCard";
import { SettingsPage } from "@/shell/SettingsPage";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";

const FULL_SERVER_INFO: ServerInfoResponse = {
  name: "mio-test",
  version: "1.0.0",
  capabilities: [
    "core.chat",
    "creation",
    "voice",
    "knowledge",
    "skills",
    "memory",
    "automation",
    "workspace",
    "media",
    "web_search",
    "plugins",
  ],
};

describe("Wave 1 [P1 #20] HttpTransport 统一错误提取与防裸 JSON", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("提取后端 ApiError / 嵌套 error.message / detail / 202 VOICE_UNCONFIRMED 并保留结构化元数据", async () => {
    const mockFetch = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          code: "BAD_REQUEST",
          message: "R2 Endpoint 格式不合法，请填写包含 32 位 Account ID 的 *.r2.cloudflarestorage.com 地址",
          retryable: false,
        }),
        { status: 400, statusText: "Bad Request", headers: { "Content-Type": "application/json" } },
      ),
    );
    vi.stubGlobal("fetch", mockFetch);

    const transport = new HttpTransport("http://127.0.0.1:9999", "tok");
    let caught: unknown;
    try {
      await transport.requestJson("POST", "/media/settings/r2", {});
    } catch (e) {
      caught = e;
    }

    expect(caught).toBeInstanceOf(MioApiError);
    const err = caught as MioApiError;
    expect(err.status).toBe(400);
    expect(err.code).toBe("BAD_REQUEST");
    expect(err.retryable).toBe(false);
    expect(err.message).toBe(
      "R2 Endpoint 格式不合法，请填写包含 32 位 Account ID 的 *.r2.cloudflarestorage.com 地址",
    );
    expect(err.message).not.toContain("HTTP 400");
    expect(err.message).not.toContain('{"code"');

    // 正反例边界覆盖纯函数
    expect(
      extractApiErrorMessage(502, "Bad Gateway", '{"error":{"message":"上游生图超时","code":"UPSTREAM"}}'),
    ).toBe("上游生图超时");
    expect(extractApiErrorMessage(422, "Unprocessable", '{"detail":"模型参数缺失"}')).toBe(
      "模型参数缺失",
    );
    expect(
      extractApiErrorMessage(202, "Accepted", '{"code":"VOICE_UNCONFIRMED"}'),
    ).toContain("复刻结果尚未确认");
    expect(
      extractApiErrorMessage(502, "Bad Gateway", "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>"),
    ).toBe("服务暂时不可用（502），请稍后重试");
    expect(extractApiErrorMessage(404, "Not Found", "")).toBe("请求的资源不存在");
    expect(extractApiErrorMessage(400, "Bad Request", '{"code":"EMPTY_MSG"}')).toBe(
      "请求参数无效，请检查后重试",
    );

    // 正例：Gemini 数组错误、嵌套 detail/msg/error_description 与顶层 error_msg/msg/string error
    expect(
      extractApiErrorMessage(
        429,
        "Too Many Requests",
        '[{"error":{"code":429,"message":"Gemini quota exceeded"}}]',
      ),
    ).toBe("Gemini quota exceeded");
    expect(
      extractApiErrorMessage(500, "Internal Server Error", '{"error":{"detail":"上游内部 detail"}}'),
    ).toBe("上游内部 detail");
    expect(
      extractApiErrorMessage(400, "Bad Request", '{"error":{"msg":"参数 msg 错误"}}'),
    ).toBe("参数 msg 错误");
    expect(
      extractApiErrorMessage(
        401,
        "Unauthorized",
        '{"error":"invalid_client","error_description":"Client auth failed"}',
      ),
    ).toBe("Client auth failed");
    expect(
      extractApiErrorMessage(400, "Bad Request", '{"error_msg":"vendor error_msg"}'),
    ).toBe("vendor error_msg");
    expect(extractApiErrorMessage(400, "Bad Request", '{"msg":"vendor msg"}')).toBe("vendor msg");
    expect(
      extractApiErrorMessage(
        422,
        "Unprocessable Entity",
        '{"detail":[{"loc":["body","model"],"msg":"field required","type":"value_error.missing"}]}',
      ),
    ).toBe("field required");

    // 反例：无可读字段对象/数组、截断 JSON 与 XML 错误页均不得回落裸报文
    for (const bad of [
      '{"error":{"type":"mock_fault","code":500}}',
      '{"detail":[{"type":"value_error.missing"}]}',
      '[{"code":500}]',
      '{"error":{"type":"big"',
      '[{"error":',
      '<?xml version="1.0"?><Error><Code>AccessDenied</Code></Error>',
    ]) {
      const msg = extractApiErrorMessage(502, "Bad Gateway", bad);
      expect(msg).toBe("服务暂时不可用（502），请稍后重试");
      expect(msg).not.toMatch(/[{}\[\]<>]/);
    }
  });
});

describe("Wave 1 [P1 #19] SettingsPage 深链跳转子页签 CTA 首帧准确渲染", () => {
  const noopClient = {
    listProviders: vi.fn().mockResolvedValue([]),
    listModels: vi.fn().mockResolvedValue([]),
    listImageProfiles: vi.fn().mockResolvedValue([]),
    listPresets: vi.fn().mockResolvedValue([]),
    listRegexScripts: vi.fn().mockResolvedValue([]),
    listRegexGroups: vi.fn().mockResolvedValue([]),
    listToolCatalog: vi.fn().mockResolvedValue([]),
    listMcpServers: vi.fn().mockResolvedValue([]),
    listKnowledgeBases: vi.fn().mockResolvedValue([]),
  } as unknown as MioBackendClient;

  beforeEach(() => {
    vi.clearAllMocks();
    useNodeStore.setState({
      client: noopClient,
      activeNodeId: "node-1",
      serverInfo: FULL_SERVER_INFO,
    });
    useNavStore.setState({
      activePage: "creation",
      settingsSection: "preferences",
      settingsSubTab: null,
    });
  });

  it("深链跳转 providers_image 首帧即渲染「新建图像生成渠道」，且覆盖 prompts_regex / tools_mcp / knowledge 与重复深链", async () => {
    useNavStore.getState().openSettingsSection("providers_image");
    render(<SettingsPage onConnect={vi.fn()} />);

    const imageTab = await screen.findByRole("tab", { name: "图像生成" });
    expect(imageTab).toHaveAttribute("aria-selected", "true");
    await waitFor(() => {
      expect(screen.getAllByRole("button", { name: "新建图像生成渠道" }).length).toBeGreaterThan(0);
    });
    expect(screen.queryByRole("button", { name: "新建通用模型提供商" })).not.toBeInTheDocument();

    // 手动切到通用模型后再重复深链 providers_image，必须再次切回图像生成并保持正确 CTA
    fireEvent.click(screen.getByRole("tab", { name: "通用模型" }));
    await waitFor(() => {
      expect(screen.getAllByRole("button", { name: "新建通用模型提供商" }).length).toBeGreaterThan(0);
    });
    act(() => {
      useNavStore.getState().openSettingsSection("providers_image");
    });
    await waitFor(() => {
      expect(screen.getByRole("tab", { name: "图像生成" })).toHaveAttribute("aria-selected", "true");
      expect(screen.getAllByRole("button", { name: "新建图像生成渠道" }).length).toBeGreaterThan(0);
    });

    // 同类深链：prompts_regex -> 新建显示正则
    act(() => {
      useNavStore.getState().openSettingsSection("prompts_regex");
    });
    await waitFor(() => {
      expect(screen.getAllByRole("button", { name: "新建显示正则" }).length).toBeGreaterThan(0);
    });

    // 同类深链：tools_mcp -> 新建 MCP 服务
    act(() => {
      useNavStore.getState().openSettingsSection("tools_mcp");
    });
    await waitFor(() => {
      expect(screen.getAllByRole("button", { name: "新建 MCP 服务" }).length).toBeGreaterThan(0);
    });

    // 切回普通无子页签设置页 knowledge -> 新建知识库（不串台）
    act(() => {
      useNavStore.getState().setSettingsSection("knowledge", null);
    });
    await waitFor(() => {
      expect(screen.getAllByRole("button", { name: "新建知识库" }).length).toBeGreaterThan(0);
    });
  });
});

describe("Wave 1 [P2 #29 & #30] 破图 onError 兜底、媒体缩略图/高不透明弹窗与可关闭防滞留 StatusBanner", () => {
  const sampleImage: MediaImageEntry = {
    reference: "media://sha256/abc123456789",
    width: 1024,
    height: 1024,
    time: 1700000000000,
    creation: {
      mode: "SIMPLE",
      bindingId: "m1",
      origin: "LIBRARY",
      prompt: "蓝雾中的猫头鹰",
    },
  };

  beforeEach(() => {
    vi.clearAllMocks();
    resetR2MediaDraftsForTest();
    useCreationStore.getState().resetForNodeSwitch();
    vi.stubGlobal("URL", {
      ...URL,
      createObjectURL: vi.fn(() => "blob:mock-image-url"),
      revokeObjectURL: vi.fn(),
    });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("CreationGallery 卡片与灯箱图片触发 onError 时切换至可读破图占位而不留空白", async () => {
    useCreationStore.setState({
      blobUrls: { [`img:${sampleImage.reference}`]: "blob:mock-image-url" },
      failedBlobs: {},
    });
    const mockClient = {
      getMediaImageInfo: vi.fn().mockResolvedValue({
        reference: sampleImage.reference,
        mime: "image/png",
        width: 1024,
        height: 1024,
        sizeBytes: 2048,
        sha256: "abcdef1234567890",
      }),
    } as unknown as MioBackendClient;

    render(
      <CreationGallery
        mode="image"
        client={mockClient}
        images={[sampleImage]}
        completedVideos={[]}
        onDeleteImage={vi.fn().mockResolvedValue(undefined)}
        onDeleteVideo={vi.fn().mockResolvedValue(undefined)}
      />,
    );

    const tileImg = screen.getByAltText("蓝雾中的猫头鹰");
    fireEvent.click(tileImg);
    const lightboxImg = await screen.findByAltText("作品大图");

    // 触发灯箱大图 onError -> 切换破图兜底
    fireEvent.error(lightboxImg);
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();
    expect(screen.queryByAltText("作品大图")).not.toBeInTheDocument();

    // 触发画廊卡片 onError -> 同样切换破图兜底
    fireEvent.error(tileImg);
    expect(screen.getAllByText("图片加载或解码失败").length).toBeGreaterThanOrEqual(2);
    expect(screen.queryByAltText("蓝雾中的猫头鹰")).not.toBeInTheDocument();
  });

  it("MediaSection 渲染缩略图与高不透明弹窗操作栏、支持 onError 兜底、StatusBanner 可关闭且切页自动清零", async () => {
    const deleteMediaImages = vi.fn().mockResolvedValue(undefined);
    const listMediaImages = vi
      .fn()
      .mockResolvedValueOnce([sampleImage])
      .mockResolvedValue([]);
    const mockClient = {
      getMediaSettings: vi.fn().mockResolvedValue({
        cloudOutput: false,
        r2Endpoint: "",
        r2Bucket: "",
        connected: false,
      }),
      getMediaImageStorage: vi.fn().mockResolvedValue({ count: 1, localBytes: 2048 }),
      listMediaImages,
      fetchMediaBlob: vi.fn().mockResolvedValue(new Blob(["png"], { type: "image/png" })),
      getMediaImageInfo: vi.fn().mockResolvedValue({
        reference: sampleImage.reference,
        mime: "image/png",
        width: 1024,
        height: 1024,
        sizeBytes: 2048,
        sha256: "0123456789abcdef0123456789abcdef",
      }),
      deleteMediaImages,
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: mockClient,
      activeNodeId: "node-1",
      serverInfo: FULL_SERVER_INFO,
    });
    useNavStore.setState({
      activePage: "settings",
      settingsSection: "media",
      settingsSubTab: null,
    });

    render(<MediaSection />);

    // 1. 列表行呈现 40x40 缩略图，且支持 onError 破图图标兜底
    const thumbImg = await screen.findByAltText("蓝雾中的猫头鹰");
    fireEvent.error(thumbImg);
    expect(screen.getByLabelText("缩略图加载失败")).toBeInTheDocument();

    // 2. 点击条目打开详情弹窗：检查高不透明 .mio-modal-surface、下载/删除按钮以及大图 onError 兜底
    fireEvent.click(screen.getByText(sampleImage.reference));
    const detailImg = await screen.findByAltText(sampleImage.reference);
    expect(document.querySelector(".mio-slot-dialog-surface")).not.toBeNull();
    expect(screen.getByRole("button", { name: "下载媒体" })).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "删除媒体" }).length).toBeGreaterThanOrEqual(2);
    fireEvent.error(detailImg);
    expect(screen.getByText("图片加载或解码失败")).toBeInTheDocument();

    // 3. 在弹窗内点击删除 -> 触发顶部「已删除媒体条目」StatusBanner -> 点击关闭按钮立即消失
    const deleteButtons = screen.getAllByRole("button", { name: "删除媒体" });
    fireEvent.click(deleteButtons[deleteButtons.length - 1]);
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));
    expect(await screen.findByText("已删除媒体条目")).toBeInTheDocument();

    const dismissBtn = screen.getByRole("button", { name: "关闭提示" });
    fireEvent.click(dismissBtn);
    expect(screen.queryByText("已删除媒体条目")).not.toBeInTheDocument();

    // 4. 独立验证 StatusBanner onDismiss 行为与切页返回后自动清空滞留横幅
    const onDismiss = vi.fn();
    const { unmount } = render(<StatusBanner notice="待关闭通知" onDismiss={onDismiss} />);
    fireEvent.click(screen.getByRole("button", { name: "关闭提示" }));
    expect(onDismiss).toHaveBeenCalledTimes(1);
    unmount();

    // 触发刷新错误先确认横幅出现，再切至 creation 页并切回 settings，旧提示自动清空不再滞留
    mockClient.getMediaImageStorage = vi.fn().mockRejectedValueOnce(new Error("临时读取失败"));
    fireEvent.click(screen.getByRole("button", { name: "刷新" }));
    expect(await screen.findByText("临时读取失败")).toBeInTheDocument();
    act(() => {
      useNavStore.getState().setActivePage("creation");
    });
    act(() => {
      useNavStore.getState().setActivePage("settings");
    });
    expect(screen.queryByText("临时读取失败")).not.toBeInTheDocument();
  });
});
