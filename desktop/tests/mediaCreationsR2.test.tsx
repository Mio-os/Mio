import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { useCreationStore } from "@/features/creation/creationStore";
import {
  R2MediaSettingsCard,
  resetR2MediaDraftsForTest,
  validateR2ConnectInput,
} from "@/features/data/R2MediaSettingsCard";
import { startRealSidecar, type RunningSidecar } from "./helpers/sidecarHarness";

// 两张不同像素的合法 1x1 PNG（确保 SHA-256 内容寻址 reference 互不相同）
const CHAT_PHOTO_PNG_BASE64 =
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=";
const CREATION_ART_PNG_BASE64 =
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

describe("真实 Sidecar 端到端：创作画廊隔离与 Cloudflare R2 媒体设置契约", () => {
  let sidecar: RunningSidecar;

  beforeAll(async () => {
    sidecar = await startRealSidecar();
  }, 30_000);

  afterAll(async () => {
    if (sidecar) await sidecar.stop();
  });

  beforeEach(() => {
    useCreationStore.getState().resetForNodeSwitch();
  });

  it("普通上传与 publishCreation 严格隔离：creationStore.hydrate 仅收创作作品、不混入聊天附件", async () => {
    // 1. 普通聊天附件上传（不带 creation 元数据）
    const uploaded = await sidecar.client.uploadMediaImage(CHAT_PHOTO_PNG_BASE64, "chat-photo.png");
    expect(uploaded.reference).toBeTruthy();

    // 2. 通过 POST /api/v1/media/creations 发布创作作品（不同内容字节）
    const published = await sidecar.client.publishCreation({
      base64: CREATION_ART_PNG_BASE64,
      mime: "image/png",
      source: {
        mode: "SIMPLE",
        bindingId: "img-model-1",
        origin: "LIBRARY",
        prompt: "晨雾中的青色蝴蝶",
      },
    });
    expect(published.reference).toBeTruthy();
    expect(published.reference).not.toBe(uploaded.reference);

    // 3. 原始媒体列表同时包含两条，但只有发布作品带有完整 creation 元数据
    const rawList = await sidecar.client.listMediaImages();
    const plainEntry = rawList.find((e) => e.reference === uploaded.reference);
    const creationEntry = rawList.find((e) => e.reference === published.reference);
    expect(plainEntry).toBeDefined();
    expect(plainEntry?.creation ?? null).toBeNull();
    expect(creationEntry?.creation).toMatchObject({
      mode: "SIMPLE",
      bindingId: "img-model-1",
      origin: "LIBRARY",
      prompt: "晨雾中的青色蝴蝶",
    });

    // 4. 创作库 hydrate 必须只保留 creation != null 的作品，彻底隔离普通聊天附件
    await useCreationStore.getState().hydrate(sidecar.client, true);
    const galleryImages = useCreationStore.getState().images;
    expect(galleryImages.some((e) => e.reference === published.reference)).toBe(true);
    expect(galleryImages.some((e) => e.reference === uploaded.reference)).toBe(false);
  });

  it("R2 媒体设置接口真实校验：默认未连接、未连接禁止开云端中转、非法非 R2 域名被拒绝", async () => {
    const initial = await sidecar.client.getMediaSettings();
    expect(initial).toEqual({
      cloudOutput: false,
      r2Endpoint: "",
      r2Bucket: "",
      connected: false,
    });

    await expect(sidecar.client.setMediaCloudOutput(true)).rejects.toThrow();

    // 反例 1：缺少 32 位 Account ID 的伪 R2 域名必须返回可读中文格式提示，绝不复用空值提示或裸露原始 JSON
    let invalidFormatErr: unknown = null;
    try {
      await sidecar.client.connectMediaR2({
        endpoint: "https://example.r2.cloudflarestorage.com",
        bucket: "my-bucket",
        accessKey: "ak",
        secret: "sk",
      });
    } catch (err) {
      invalidFormatErr = err;
    }
    expect(invalidFormatErr).toBeInstanceOf(Error);
    const invalidMsg = (invalidFormatErr as Error).message;
    expect(invalidMsg).toContain("32 位 Account ID");
    expect(invalidMsg).toContain("r2.cloudflarestorage.com");
    expect(invalidMsg).not.toContain("请输入 R2 S3 API Endpoint");
    expect(invalidMsg).not.toContain("HTTP 400");
    expect(invalidMsg).not.toContain('{"code"');

    // 反例 2：空 Endpoint 返回「请输入 R2 S3 API Endpoint」
    await expect(
      sidecar.client.connectMediaR2({
        endpoint: "   ",
        bucket: "my-bucket",
        accessKey: "ak",
        secret: "sk",
      }),
    ).rejects.toThrow("请输入 R2 S3 API Endpoint");
  });
});

describe("R2MediaSettingsCard 组件交互与安全清密钥测试", () => {
  beforeEach(() => {
    resetR2MediaDraftsForTest();
  });

  it("未连接时禁用云端中转开关；连接成功后清空明文密钥并解锁测试与开关", async () => {
    const validEndpoint = "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com";
    const getMediaSettings = vi.fn().mockResolvedValue({
      cloudOutput: false,
      r2Endpoint: "",
      r2Bucket: "",
      connected: false,
    });
    const connectMediaR2 = vi.fn().mockResolvedValue({
      cloudOutput: false,
      r2Endpoint: validEndpoint,
      r2Bucket: "mio-media",
      connected: true,
    });
    const testMediaR2 = vi.fn().mockResolvedValue(true);
    const setMediaCloudOutput = vi.fn().mockResolvedValue({
      cloudOutput: true,
      r2Endpoint: validEndpoint,
      r2Bucket: "mio-media",
      connected: true,
    });

    const mockClient = {
      getMediaSettings,
      connectMediaR2,
      testMediaR2,
      setMediaCloudOutput,
    } as unknown as MioBackendClient;

    const onNotice = vi.fn();
    const onError = vi.fn();

    render(
      <R2MediaSettingsCard
        client={mockClient}
        nodeId="node-1"
        onNotice={onNotice}
        onError={onError}
      />,
    );

    await waitFor(() => expect(getMediaSettings).toHaveBeenCalledTimes(1));

    const cloudSwitch = screen.getByRole("switch", { name: "云端中转输出" });
    expect(cloudSwitch).toBeDisabled();
    expect(screen.getByRole("button", { name: "连接并保存" })).toBeDisabled();

    fireEvent.change(screen.getByPlaceholderText(/r2\.cloudflarestorage\.com/), {
      target: { value: validEndpoint },
    });
    fireEvent.change(screen.getByPlaceholderText("存储桶名称"), {
      target: { value: "mio-media" },
    });
    fireEvent.change(screen.getByPlaceholderText("R2 Access Key ID"), {
      target: { value: "ak_live_123" },
    });
    fireEvent.change(screen.getByPlaceholderText("R2 Secret Access Key"), {
      target: { value: "sk_secret_456" },
    });

    fireEvent.click(screen.getByRole("button", { name: "连接并保存" }));

    await waitFor(() =>
      expect(connectMediaR2).toHaveBeenCalledWith({
        endpoint: validEndpoint,
        bucket: "mio-media",
        accessKey: "ak_live_123",
        secret: "sk_secret_456",
      }),
    );

    // 连接成功后必须立刻清空界面与内存里的明文密钥，并启用测试与云端中转开关
    expect(screen.queryByDisplayValue("ak_live_123")).not.toBeInTheDocument();
    expect(screen.queryByDisplayValue("sk_secret_456")).not.toBeInTheDocument();
    expect(screen.getByText("已连接 · mio-media")).toBeInTheDocument();
    expect(cloudSwitch).not.toBeDisabled();

    fireEvent.click(screen.getByRole("button", { name: "测试连通性" }));
    await waitFor(() => expect(testMediaR2).toHaveBeenCalledTimes(1));

    fireEvent.click(cloudSwitch);
    await waitFor(() => expect(setMediaCloudOutput).toHaveBeenCalledWith(true));
  });

  it("提交非法 R2 Endpoint 时在前端即刻拦截并展示中文格式提示，不发出注定 400 的网络请求", async () => {
    const getMediaSettings = vi.fn().mockResolvedValue({
      cloudOutput: false,
      r2Endpoint: "",
      r2Bucket: "",
      connected: false,
    });
    const connectMediaR2 = vi.fn();
    const mockClient = {
      getMediaSettings,
      connectMediaR2,
    } as unknown as MioBackendClient;

    const onNotice = vi.fn();
    const onError = vi.fn();

    render(
      <R2MediaSettingsCard
        client={mockClient}
        nodeId="node-2"
        onNotice={onNotice}
        onError={onError}
      />,
    );

    await waitFor(() => expect(getMediaSettings).toHaveBeenCalledTimes(1));

    fireEvent.change(screen.getByPlaceholderText(/r2\.cloudflarestorage\.com/), {
      target: { value: "https://example.r2.cloudflarestorage.com" },
    });
    fireEvent.change(screen.getByPlaceholderText("存储桶名称"), {
      target: { value: "test-bucket" },
    });
    fireEvent.change(screen.getByPlaceholderText("R2 Access Key ID"), {
      target: { value: "AKIA_TEST" },
    });
    fireEvent.change(screen.getByPlaceholderText("R2 Secret Access Key"), {
      target: { value: "SECRET_TEST" },
    });

    fireEvent.click(screen.getByRole("button", { name: "连接并保存" }));

    expect(connectMediaR2).not.toHaveBeenCalled();
    expect(onError).toHaveBeenLastCalledWith(
      "R2 Endpoint 格式不合法，请填写包含 32 位 Account ID 的 *.r2.cloudflarestorage.com 地址",
    );

    // 正反例边界覆盖纯校验函数（与 Rust r2_media.rs 规则 1:1 对齐）
    expect(
      validateR2ConnectInput({
        endpoint: "   ",
        bucket: "mio-media",
        accessKey: "ak",
        secret: "sk",
      }),
    ).toBe("请输入 R2 S3 API Endpoint");
    expect(
      validateR2ConnectInput({
        endpoint: "http://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
        bucket: "mio-media",
        accessKey: "ak",
        secret: "sk",
      }),
    ).toBe("R2 Endpoint 必须使用 https://");
    expect(
      validateR2ConnectInput({
        endpoint: "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com:8443",
        bucket: "mio-media",
        accessKey: "ak",
        secret: "sk",
      }),
    ).toBe("R2 Endpoint 不能包含端口或查询参数");
    expect(
      validateR2ConnectInput({
        endpoint: "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com/other-bucket",
        bucket: "mio-media",
        accessKey: "ak",
        secret: "sk",
      }),
    ).toContain("与桶名 mio-media 不一致");
    expect(
      validateR2ConnectInput({
        endpoint: "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
        bucket: "BAD_BUCKET",
        accessKey: "ak",
        secret: "sk",
      }),
    ).toBe("R2 桶名称无效");
    // 正例边界：省略 https:// + 末尾带 /<bucket> 及区域后缀均应通过
    expect(
      validateR2ConnectInput({
        endpoint: "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com/mio-media",
        bucket: "mio-media",
        accessKey: "ak",
        secret: "sk",
      }),
    ).toBeNull();
    expect(
      validateR2ConnectInput({
        endpoint: "https://0123456789abcdef0123456789abcdef.eu.r2.cloudflarestorage.com",
        bucket: "mio-media",
        accessKey: "ak",
        secret: "sk",
      }),
    ).toBeNull();
  });
});
