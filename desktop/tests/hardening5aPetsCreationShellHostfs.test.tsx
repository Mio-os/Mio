import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { createPortal } from "react-dom";
import { strToU8, zipSync } from "fflate";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { MediaImageEntry } from "@/api/configTypes";
import type { ComfyWorkflow } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { ComfyArgsForm } from "@/features/creation/ComfyArgsForm";
import { CreationGallery } from "@/features/creation/CreationGallery";
import { useCreationStore } from "@/features/creation/creationStore";
import {
  MAX_PET_CLIP_FRAMES,
  MAX_PET_ZIP_ENTRIES,
  parseMioPetManifest,
  type LoadedPetPack,
} from "@/features/pets/core/petPackSpec";
import { parsePetPackZipBuffer } from "@/features/pets/core/petPackStorage";
import * as petPackStorage from "@/features/pets/core/petPackStorage";
import {
  PET_TERMINAL_SIGNAL_DWELL_MS,
  usePetAgentRuntime,
} from "@/features/pets/usePetAgentRuntime";
import {
  HostDirectoryBrowserPanel,
  splitBreadcrumbs,
} from "@/shared/hostfs/HostDirectoryBrowserPanel";
import { NodeFilePreviewModal } from "@/shared/hostfs/NodeFilePreviewModal";
import { ToastHost } from "@/designsystem";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";
import { useState } from "react";

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makeFakeLoadedPack(id: string, dispose = vi.fn()): LoadedPetPack {
  return {
    entry: { id, name: id, builtIn: false, clipCount: 1, format: "mio-pet-v1" },
    frameWidth: 128,
    frameHeight: 128,
    anchor: { x: 0.5, y: 0.9 },
    defaultFacing: "right",
    clips: {},
    lines: {},
    contentInsets: { left: 0.1, top: 0.1, right: 0.1, bottom: 0.1 },
    dispose,
  };
}

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
  useCreationStore.getState().resetForNodeSwitch();
  useChatStore.getState().resetForNodeSwitch();
});

describe("5A-4 [P0]: Desktop Pets ZIP 炸弹流式熔断、spec.frames 上限、petStore 竞态与 done 滞留", () => {
  it("反例：流式 ZIP 解压在膨胀超 64 MiB 前立即熔断（含伪造小 originalSize 的 DEFLATE 炸弹）且限制文件数 ≤ 512", () => {
    // 1) 构造 70 MiB 全零高压缩比 ZIP 炸弹（压缩后仅 ~70 KiB，远小于 64 MiB 压缩包体积上限）
    const zeros70MiB = new Uint8Array(70 * 1024 * 1024);
    const bombZip = zipSync({ "bomb.bin": [zeros70MiB, { level: 9 }] });
    expect(bombZip.byteLength).toBeLessThan(200 * 1024);

    // 1a) 正常头部声明 originalSize=70MiB -> 头部即直接拒绝，零膨胀
    const ab1 = bombZip.buffer.slice(bombZip.byteOffset, bombZip.byteOffset + bombZip.byteLength);
    expect(() => parsePetPackZipBuffer(ab1)).toThrow(/64 MiB/);

    // 1b) 篡改本地文件头 uncompressedSize (offset 22..25) 为 16 字节，绕过头检查，验证流式 Inflate 运行期实时熔断！
    const forged = new Uint8Array(bombZip);
    new DataView(forged.buffer, forged.byteOffset, forged.byteLength).setUint32(22, 16, true);
    const ab2 = forged.buffer.slice(forged.byteOffset, forged.byteOffset + forged.byteLength);
    expect(() => parsePetPackZipBuffer(ab2)).toThrow(/64 MiB/);

    // 2) 超过 MAX_PET_ZIP_ENTRIES (512) 个文件立即熔断
    const tooMany: Record<string, Uint8Array> = {};
    for (let i = 0; i <= MAX_PET_ZIP_ENTRIES; i++) {
      tooMany[`f_${i}.txt`] = strToU8("x");
    }
    const manyZip = zipSync(tooMany, { level: 0 });
    const abMany = manyZip.buffer.slice(manyZip.byteOffset, manyZip.byteOffset + manyZip.byteLength);
    expect(() => parsePetPackZipBuffer(abMany)).toThrow(new RegExp(String(MAX_PET_ZIP_ENTRIES)));
  });

  it("正反例：parseMioPetManifest 严格拦截 spec.frames > 256 / 0 / 非整数 / null，允许 1..256 整数", () => {
    const files = new Set(["sheet.png"]);
    for (const badFrames of [MAX_PET_CLIP_FRAMES + 1, 1000000, 0, -1, 2.5, null, "8"]) {
      const raw = JSON.stringify({
        id: "p1",
        name: "P1",
        clips: { idle: { file: "sheet.png", cols: 8, rows: 8, frames: badFrames, fps: 8 } },
      });
      expect(() => parseMioPetManifest(raw, files)).toThrow(/frames/);
    }

    // [P2] frames 超出 (rows - startRow) * cols 越界精灵图采样也必须拒绝
    const oobRaw = JSON.stringify({
      id: "p-oob",
      name: "OOB",
      clips: { idle: { file: "sheet.png", cols: 4, rows: 3, startRow: 2, frames: 5, fps: 8 } },
    });
    expect(() => parseMioPetManifest(oobRaw, files)).toThrow(/超出精灵图可用格数/);

    const okRaw = JSON.stringify({
      id: "p-ok",
      name: "OK",
      clips: { idle: { file: "sheet.png", cols: 16, rows: 16, frames: MAX_PET_CLIP_FRAMES, fps: 8 } },
    });
    const parsed = parseMioPetManifest(okRaw, files);
    expect(parsed.clips.idle?.kind).toBe("spritesheet");
    if (parsed.clips.idle?.kind === "spritesheet") {
      expect(parsed.clips.idle.frames).toBe(MAX_PET_CLIP_FRAMES);
    }
  });

  it("反例：petStore 并发 selectPack 晚到的旧包必须立即 dispose 且绝不覆盖新选中的包", async () => {
    const gateA = deferred<LoadedPetPack>();
    const gateB = deferred<LoadedPetPack>();
    const disposeA = vi.fn();
    const disposeB = vi.fn();
    const packA = makeFakeLoadedPack("pack-a", disposeA);
    const packB = makeFakeLoadedPack("pack-b", disposeB);

    vi.spyOn(petPackStorage, "loadPetPack").mockImplementation((id: string) =>
      id === "pack-a" ? gateA.promise : gateB.promise,
    );

    const pA = usePetStore.getState().selectPack("pack-a");
    const pB = usePetStore.getState().selectPack("pack-b");

    gateB.resolve(packB);
    await pB;
    expect(usePetStore.getState().loadedPack?.entry.id).toBe("pack-b");

    // 迟到的 A 返回：必须立刻 disposeA 而不覆盖 packB
    gateA.resolve(packA);
    await pA;
    expect(disposeA).toHaveBeenCalledTimes(1);
    expect(disposeB).not.toHaveBeenCalled();
    expect(usePetStore.getState().loadedPack?.entry.id).toBe("pack-b");
  });

  it("反例 [P1-2]：removePack 抢占在途 selectPack 时必须复位 loadingPack=false（含非当前包与失败路径）且释放旧包", async () => {
    const slowSelectGate = deferred<LoadedPetPack>();
    const staleDispose = vi.fn();
    const stalePack = makeFakeLoadedPack("pack-slow", staleDispose);

    vi.spyOn(petPackStorage, "loadPetPack").mockImplementation(() => slowSelectGate.promise);
    vi.spyOn(petPackStorage, "deletePetPack").mockResolvedValue(undefined);
    vi.spyOn(petPackStorage, "listPetPacks").mockResolvedValue([
      { id: "builtin:mio_blob", name: "Mio 小团子", builtIn: true, clipCount: 12, format: "builtin" },
    ]);

    usePetStore.setState({ selectedPackId: "builtin:mio_blob", loadingPack: false });

    const pSelect = usePetStore.getState().selectPack("pack-slow");
    expect(usePetStore.getState().loadingPack).toBe(true);

    // removePack 删除非当前包抢占了在途 selectPack -> 完成后 loadingPack 必须复位为 false
    await usePetStore.getState().removePack("pack-other");
    expect(usePetStore.getState().loadingPack).toBe(false);

    // 迟到的 selectPack 返回 -> 必须释放并保持 loadingPack === false
    slowSelectGate.resolve(stalePack);
    await pSelect;
    expect(staleDispose).toHaveBeenCalledTimes(1);
    expect(usePetStore.getState().loadingPack).toBe(false);
  });

  it("正反例：usePetAgentRuntime 在滞留期内保留 done 信号不被后续 chat.messages 刷新抹回 idle，到期后回 idle", () => {
    vi.useFakeTimers();
    usePetStore.setState({
      running: true,
      inAppEnabled: true,
      desktopOverlayEnabled: false,
      bindKind: "active",
      bindId: "",
      ttsAutoRead: false,
    });
    useChatStore.setState({
      activeSessionId: "s1",
      sessions: [{ id: "s1", title: "S1", assistantId: "", updatedAt: 1, createdAt: 1, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false }],
      generatingSessions: { s1: true },
      messages: [],
      bannerError: null,
    });

    function Probe() {
      const rt = usePetAgentRuntime();
      return <div data-testid="mood">{rt.signal.mood}</div>;
    }

    render(<Probe />);
    expect(screen.getByTestId("mood").textContent).toBe("thinking");

    // 生成结束 -> 进入 done
    act(() => {
      useChatStore.setState({ generatingSessions: {} });
    });
    expect(screen.getByTestId("mood").textContent).toBe("done");

    // 紧接着 50ms 后时间线消息刷新 -> done 必须保留，不能被抹成 idle！
    act(() => {
      vi.advanceTimersByTime(50);
      useChatStore.setState({
        messages: [
          {
            id: "a1",
            role: "Assistant",
            parts: [{ type: "text", content: "完成啦" }],
            slotOrder: 1,
            versionIndex: 0,
            isSelected: true,
            source: "assistant",
            createdAt: 2000,
          },
        ],
      });
    });
    expect(screen.getByTestId("mood").textContent).toBe("done");

    // 滞留期结束后自动回到 idle
    act(() => {
      vi.advanceTimersByTime(PET_TERMINAL_SIGNAL_DWELL_MS);
    });
    expect(screen.getByTestId("mood").textContent).toBe("idle");
  });
});

describe("5A-5 [P0/P1]: creationStore 跨节点隔离/无负缓存、ComfyArgsForm 并发编辑保活与 CreationGallery 同步关灯箱", () => {
  beforeEach(() => {
    useCreationStore.getState().resetForNodeSwitch();
  });

  it("正反例：resetForNodeSwitch 重置忙碌标志；Node A 在途生图/视频绝不污染 Node B；getVideoWorkflow 失败不永久缓存 null", async () => {
    const genGateA = deferred<Blob>();
    const clientA = {
      generateSimpleImage: vi.fn(() => genGateA.promise),
      publishCreation: vi.fn().mockResolvedValue({ reference: "img-a" }),
      listMediaImages: vi.fn().mockResolvedValue([
        { reference: "img-a", width: 512, height: 512, time: 1, creation: { mode: "SIMPLE", bindingId: "m1", origin: "LIBRARY", prompt: "A" } },
      ]),
      listComfyImageJobs: vi.fn().mockResolvedValue([]),
      listVideoTasks: vi.fn().mockResolvedValue([]),
      getVideoWorkflow: vi
        .fn()
        .mockRejectedValueOnce(new Error("transient-500"))
        .mockResolvedValueOnce({ output: "9", parameters: [{ key: "steps", type: "integer" }] }),
    } as unknown as MioBackendClient;

    useCreationStore.setState({
      imageModels: [
        {
          id: "m1",
          wireId: "img-1",
          name: "Img1",
          providerId: "p1",
          providerName: "P1",
          type: "IMAGE",
          inputModalities: ["TEXT"],
          outputModalities: ["IMAGE"],
          contextTokens: 0,
          capabilityConfig: "",
        },
      ],
      providers: [
        {
          id: "p1",
          name: "P1",
          type: "OpenAI",
          baseUrl: "https://api.example",
          apiKey: "k",
          path: "",
          enabled: true,
        },
      ],
    });

    // 启动 Node A 生图 -> generatingImage=true；重复提交被拦截
    const pGen1 = useCreationStore
      .getState()
      .generateImage(clientA, { mode: "SIMPLE", id: "m1" }, "prompt A", "1:1", null);
    expect(useCreationStore.getState().generatingImage).toBe(true);
    await useCreationStore
      .getState()
      .generateImage(clientA, { mode: "SIMPLE", id: "m1" }, "dup", "1:1", null);
    expect(clientA.generateSimpleImage).toHaveBeenCalledTimes(1);

    // 切换节点 -> generatingImage/submittingVideo 立刻清零
    useCreationStore.setState({ submittingVideo: true });
    useCreationStore.getState().resetForNodeSwitch();
    expect(useCreationStore.getState().generatingImage).toBe(false);
    expect(useCreationStore.getState().submittingVideo).toBe(false);

    // Node A 生图晚到 resolve -> 绝不调用 publishCreation 也不污染 Node B 画廊
    genGateA.resolve(new Blob(["png"], { type: "image/png" }));
    await pGen1;
    expect(clientA.publishCreation).not.toHaveBeenCalled();
    expect(useCreationStore.getState().images).toEqual([]);
    expect(useCreationStore.getState().notice).toBeNull();

    // getVideoWorkflow 首次 500 报错 -> 不写入 videoWorkflows[pid]=null，二次调用可成功拉回
    const firstWf = await useCreationStore.getState().loadVideoWorkflow(clientA, "vp-1");
    expect(firstWf).toBeNull();
    expect("vp-1" in useCreationStore.getState().videoWorkflows).toBe(false);
    expect(useCreationStore.getState().error).toBe("transient-500");

    const secondWf = await useCreationStore.getState().loadVideoWorkflow(clientA, "vp-1");
    expect(secondWf?.output).toBe("9");
    expect(useCreationStore.getState().videoWorkflows["vp-1"]?.output).toBe("9");
  });

  it("正例：ComfyArgsForm 图片上传期间用户编辑其他字段，上传完成后使用函数式更新不覆盖并发编辑", async () => {
    const uploadGate = deferred<{ reference: string }>();
    const client = {
      uploadMediaImage: vi.fn(() => uploadGate.promise),
    } as unknown as MioBackendClient;
    const workflow: ComfyWorkflow = {
      output: "9",
      parameters: [
        { key: "ref_image", type: "image", description: "参考图" },
        { key: "steps", type: "integer", default: 20, description: "步数" },
      ],
    };

    function Harness() {
      const [fields, setFields] = useState<Record<string, string>>({ steps: "20" });
      return (
        <div>
          <ComfyArgsForm workflow={workflow} fields={fields} client={client} onChange={setFields} />
          <div data-testid="state">{JSON.stringify(fields)}</div>
        </div>
      );
    }

    const { container } = render(<Harness />);
    const fileInput = container.querySelector('input[type="file"]') as HTMLInputElement;
    const file = new File(["img-bytes"], "ref.png", { type: "image/png" });
    fireEvent.change(fileInput, { target: { files: [file] } });

    // 上传在途期间修改 steps 字段为 42
    await waitFor(() => expect(client.uploadMediaImage).toHaveBeenCalledTimes(1));
    fireEvent.change(screen.getByPlaceholderText("steps"), { target: { value: "42" } });
    expect(JSON.parse(screen.getByTestId("state").textContent!)).toEqual({ steps: "42" });

    // 上传完成 -> 必须同时保留 steps: "42" 与 ref_image: "mio-image://uploaded-1"
    await act(async () => {
      uploadGate.resolve({ reference: "mio-image://uploaded-1" });
    });
    await waitFor(() =>
      expect(JSON.parse(screen.getByTestId("state").textContent!)).toEqual({
        steps: "42",
        ref_image: "mio-image://uploaded-1",
      }),
    );
  });

  it("正例：CreationGallery 切换 client 时同步关闭灯箱", async () => {
    const sampleImg: MediaImageEntry = {
      reference: "media://img-1",
      width: 512,
      height: 512,
      time: 1000,
      creation: { mode: "SIMPLE", bindingId: "m1", origin: "LIBRARY", prompt: "星空" },
    };
    useCreationStore.setState({ blobUrls: { "img:media://img-1": "blob:img-1" } });
    const clientA = {
      getMediaImageInfo: vi.fn().mockResolvedValue({ reference: "media://img-1", mime: "image/png" }),
    } as unknown as MioBackendClient;
    const clientB = {
      getMediaImageInfo: vi.fn().mockResolvedValue(null),
    } as unknown as MioBackendClient;

    const { rerender } = render(
      <CreationGallery
        mode="image"
        client={clientA}
        images={[sampleImg]}
        completedVideos={[]}
        onDeleteImage={vi.fn().mockResolvedValue(undefined)}
        onDeleteVideo={vi.fn().mockResolvedValue(undefined)}
      />,
    );

    fireEvent.click(screen.getByAltText("星空"));
    expect(await screen.findByAltText("作品大图")).toBeInTheDocument();

    rerender(
      <CreationGallery
        mode="image"
        client={clientB}
        images={[]}
        completedVideos={[]}
        onDeleteImage={vi.fn().mockResolvedValue(undefined)}
        onDeleteVideo={vi.fn().mockResolvedValue(undefined)}
      />,
    );
    expect(screen.queryByAltText("作品大图")).not.toBeInTheDocument();
  });
});

describe("5A-8 [P1]: HostDirectoryBrowserPanel UNC 面包屑/新建报错、NodeFilePreviewModal 与 ShellFrameHost Portal 双击守卫", () => {
  it("正反例：splitBreadcrumbs 完整支持 Windows UNC (\\\\server\\share\\dir)、盘符与 POSIX；submitNewFolder 失败时展示错误并保留输入", async () => {
    expect(splitBreadcrumbs("\\\\fileserver\\shared\\projects\\mio")).toEqual([
      { label: "\\\\fileserver\\shared", path: "\\\\fileserver\\shared" },
      { label: "projects", path: "\\\\fileserver\\shared\\projects" },
      { label: "mio", path: "\\\\fileserver\\shared\\projects\\mio" },
    ]);
    expect(splitBreadcrumbs("//nas/media/photos")).toEqual([
      { label: "\\\\nas\\media", path: "\\\\nas\\media" },
      { label: "photos", path: "\\\\nas\\media\\photos" },
    ]);
    expect(splitBreadcrumbs("D:\\Mine\\MineChat")).toEqual([
      { label: "D:", path: "D:\\" },
      { label: "Mine", path: "D:\\Mine" },
      { label: "MineChat", path: "D:\\Mine\\MineChat" },
    ]);
    expect(splitBreadcrumbs("/var/log")).toEqual([
      { label: "/", path: "/" },
      { label: "var", path: "/var" },
      { label: "log", path: "/var/log" },
    ]);

    const onCreateDirectory = vi.fn().mockRejectedValue(new Error("权限不足，无法创建目录"));
    render(
      <HostDirectoryBrowserPanel
        title="选择目录"
        loaded={true}
        loading={false}
        creating={false}
        roots={{ osName: "Windows", defaultPath: "\\\\srv\\share", roots: [], hostAccessGranted: true }}
        listing={{ currentPath: "\\\\srv\\share\\sub", entries: [], canCreate: true }}
        onBrowse={vi.fn()}
        onRefresh={vi.fn()}
        onCreateDirectory={onCreateDirectory}
      />,
    );

    expect(screen.getByRole("button", { name: "\\\\srv\\share" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "新建文件夹" }));
    const input = screen.getByPlaceholderText("输入新文件夹名");
    fireEvent.change(input, { target: { value: "my-new-dir" } });
    fireEvent.click(screen.getByRole("button", { name: "创建" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("权限不足，无法创建目录");
    expect(screen.getByDisplayValue("my-new-dir")).toBeInTheDocument();
  });

  it("正例：NodeFilePreviewModal 下载延迟 revokeObjectURL，剪贴板失败不弹成功提示", async () => {
    vi.useFakeTimers();
    const revokeSpy = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => {});
    vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:dl-1");
    vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});

    const client = {
      statNodeFile: vi.fn().mockResolvedValue({
        name: "note.txt",
        sizeBytes: 12,
        mimeType: "text/plain",
        isText: true,
      }),
      readNodeFileText: vi.fn().mockResolvedValue({
        text: "hello world",
        totalBytes: 11,
        truncated: false,
      }),
      fetchNodeFileRaw: vi.fn().mockResolvedValue(new Blob(["hello world"], { type: "text/plain" })),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client });

    const writeText = vi.fn().mockRejectedValueOnce(new Error("clipboard denied"));
    Object.defineProperty(navigator, "clipboard", {
      configurable: true,
      value: { writeText },
    });

    render(
      <>
        <NodeFilePreviewModal open={true} path="/tmp/note.txt" onClose={vi.fn()} />
        <ToastHost />
      </>,
    );
    await vi.waitFor(() => expect(screen.getByText("hello world")).toBeInTheDocument());

    // 剪贴板写入失败 -> 弹错误提示，绝不弹「已复制文件内容」
    fireEvent.click(screen.getByRole("button", { name: "复制" }));
    await vi.waitFor(() => expect(screen.getByText(/复制文件内容失败/)).toBeInTheDocument());
    expect(screen.queryByText("已复制文件内容")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "下载" }));
    await vi.waitFor(() => expect(client.fetchNodeFileRaw).toHaveBeenCalledWith("/tmp/note.txt"));
    // 下载触发瞬间绝不立即 revokeObjectURL
    expect(revokeSpy).not.toHaveBeenCalled();
    act(() => {
      vi.advanceTimersByTime(10_000);
    });
    expect(revokeSpy).toHaveBeenCalledWith("blob:dl-1");
  });

  it("反例：ShellFrameHost 顶栏 slot 内的 React Portal 双击绝不冒泡触发全屏/最大化", () => {
    const reqFs = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(document.documentElement, "requestFullscreen", {
      configurable: true,
      value: reqFs,
    });

    const portalTarget = document.createElement("div");
    document.body.appendChild(portalTarget);
    try {
      render(
        <ShellFrameHost
          activePage="chat"
          onSelectPage={vi.fn()}
          fluid={computeWindowFluid(1200)}
          leftSlot={createPortal(<div data-testid="portal-inside-slot">Portal Content</div>, portalTarget)}
        >
          <div>body</div>
        </ShellFrameHost>,
      );

      fireEvent.doubleClick(screen.getByTestId("portal-inside-slot"));
      expect(reqFs).not.toHaveBeenCalled();
    } finally {
      portalTarget.remove();
    }
  });
});
