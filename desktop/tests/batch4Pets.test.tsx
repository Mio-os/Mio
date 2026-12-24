import { act, render, renderHook, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { strToU8, zipSync } from "fflate";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { PetBehaviorEngine } from "@/features/pets/core/petBehaviorEngine";
import { BUILTIN_PACK_ID, parseMioPetManifest } from "@/features/pets/core/petPackSpec";
import { parsePetPackZipBuffer } from "@/features/pets/core/petPackStorage";
import { computePetPopupPlacement } from "@/features/pets/PetQuickPanels";
import { PetsPage } from "@/features/pets/PetsPage";
import { usePetAgentRuntime } from "@/features/pets/usePetAgentRuntime";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";

describe("批次4：桌宠动画包解析、物理引擎与防越界布局真数据测试", () => {
  it("mio-pet-v1 兼容安卓 spec.files、默认一次性动作不循环，并自动过滤 __MACOSX 垃圾目录", () => {
    const manifestJson = JSON.stringify({
      schema: "mio-pet-v1",
      id: "neko_v1",
      name: "小猫助手",
      clips: {
        idle: { files: ["frames/idle_0.png", "frames/idle_1.png"], fps: 6 },
        poke: { files: ["frames/poke_0.png"], fps: 8 },
        done: { files: ["frames/done_0.png"], fps: 10 },
      },
    });

    const zipped = zipSync({
      "__MACOSX/._manifest.json": strToU8("macos-resource-fork"),
      ".DS_Store": strToU8("ds-store"),
      "neko/manifest.json": strToU8(manifestJson),
      "neko/frames/idle_0.png": new Uint8Array([137, 80, 78, 71]),
      "neko/frames/idle_1.png": new Uint8Array([137, 80, 78, 71]),
      "neko/frames/poke_0.png": new Uint8Array([137, 80, 78, 71]),
      "neko/frames/done_0.png": new Uint8Array([137, 80, 78, 71]),
    });

    const { manifest } = parsePetPackZipBuffer(zipped.buffer.slice(zipped.byteOffset, zipped.byteOffset + zipped.byteLength));
    expect(manifest.id).toBe("neko_v1");
    expect(manifest.name).toBe("小猫助手");
    expect(manifest.clips.idle?.kind).toBe("frames");
    expect(manifest.clips.idle?.loop).toBe(true);
    expect(manifest.clips.poke?.loop).toBe(false);
    expect(manifest.clips.done?.loop).toBe(false);

    // 同时向后兼容历史 frames 数组写法
    const legacy = parseMioPetManifest(
      JSON.stringify({
        id: "legacy",
        name: "旧包",
        clips: { idle: { frames: ["a.png"], fps: 6 } },
      }),
      new Set(["a.png"]),
    );
    expect(legacy.clips.idle?.kind).toBe("frames");
  });

  it("Agent 回 idle 时绝不误删带过期的 done/error 结果气泡，但会立即清除持续态 thinking 气泡", () => {
    const engine = new PetBehaviorEngine(() => 0.5);
    engine.configure({
      viewW: 1200,
      viewH: 760,
      size: 148,
      autoRoam: false,
      hasClimbClip: false,
      hasPeekClip: false,
      insets: { left: 0.1, top: 0.1, right: 0.1, bottom: 0.1 },
      keepPosition: false,
      nowMs: 1000,
    });

    engine.setAgentMood("thinking", "思考中…", true, 1000);
    expect(engine.snapshot().bubble?.text).toBe("思考中…");
    expect(engine.snapshot().bubble?.expiresAtMs).toBeNull();

    // thinking 持续态切回 idle 应立刻清除
    engine.setAgentMood("idle", null, false, 1100);
    expect(engine.snapshot().bubble).toBeNull();

    // done 带过期气泡在下一帧收到 idle 信号时必须存活，直到过期时间才消失
    engine.setAgentMood("done", "任务已经搞定啦", true, 2000);
    engine.setAgentMood("idle", null, false, 2050);
    expect(engine.snapshot().bubble?.text).toBe("任务已经搞定啦");

    engine.tick(4000);
    expect(engine.snapshot().bubble?.text).toBe("任务已经搞定啦");

    engine.tick(9000);
    expect(engine.snapshot().bubble).toBeNull();
  });

  it("回复结束触发 done 爆发后自动回 idle 并恢复自主漫游，拖动松手不再卡死重播 done", () => {
    const engine = new PetBehaviorEngine(() => 0.5);
    engine.configure({
      viewW: 1200,
      viewH: 760,
      size: 148,
      autoRoam: true,
      hasClimbClip: false,
      hasPeekClip: false,
      insets: { left: 0.1, top: 0.1, right: 0.1, bottom: 0.1 },
      keepPosition: false,
      nowMs: 1000,
    });

    engine.setAgentMood("done", "回复完毕", true, 2000);
    expect(engine.snapshot().clipId).toBe("done");

    // 2.2s 爆发结束后应自动回到 idle，不再卡死在一次性 done 最后一帧
    engine.tick(4300);
    expect(engine.snapshot().clipId).toBe("idle");

    // 拖动松手后直接保持 idle，不再重播 done
    engine.beginDrag();
    engine.moveDrag(500, 300, 10);
    engine.endDrag(0, 0, 4500);
    expect(engine.snapshot().clipId).toBe("idle");

    // 等待空闲计时器到期后应能正常恢复自主漫游
    engine.tick(9500);
    expect(engine.snapshot().clipId).toBe("walk");
  });

  it("点播 walk 动作即使关闭自主漫游也会真实横向位移，且支持持久化位置恢复", () => {
    const engine = new PetBehaviorEngine(() => 0.5);
    engine.configure({
      viewW: 1200,
      viewH: 760,
      size: 148,
      autoRoam: false,
      hasClimbClip: true,
      hasPeekClip: true,
      insets: { left: 0.1, top: 0.1, right: 0.1, bottom: 0.1 },
      keepPosition: false,
      initialPosition: { x: 400, y: 300 },
      nowMs: 0,
    });

    expect(engine.snapshot().x).toBe(400);
    expect(engine.snapshot().y).toBe(300);

    engine.triggerAction("walk", "散个步~", 0, 2400);
    for (let t = 50; t <= 1000; t += 50) {
      engine.tick(t);
    }
    expect(engine.snapshot().clipId).toBe("walk");
    expect(Math.abs(engine.snapshot().x - 400)).toBeGreaterThan(20);
  });

  it("桌宠出生在右下角时，弹窗自动翻转至上方并夹紧不越出右边界", () => {
    const pos = computePetPopupPlacement({
      petX: 1080,
      petY: 610,
      petSize: 148,
      popupW: 268,
      popupH: 96,
      viewW: 1200,
      viewH: 740,
      prefer: "below",
    });

    expect(pos.side).toBe("above");
    expect(1080 + pos.left + 268).toBeLessThanOrEqual(1200 - 12);
    expect(610 + pos.top).toBeGreaterThanOrEqual(12);
  });
});

describe("批次4：PetsPage 浏览器禁用假开关、防误删与独立窗关闭同步测试", () => {
  beforeEach(() => {
    useChatStore.setState({ sessions: [], assistants: [] });
    usePetStore.setState({
      running: false,
      inAppEnabled: true,
      desktopOverlayEnabled: false,
      autoRoam: true,
      speechBubble: true,
      ttsAutoRead: false,
      sizePx: 148,
      selectedPackId: BUILTIN_PACK_ID,
      bindKind: "session",
      bindId: "",
      packs: [
        { id: BUILTIN_PACK_ID, name: "Mio 小团子", builtIn: true, clipCount: 12, format: "builtin" },
        { id: "pack-custom", name: "自定义猫猫", builtIn: false, clipCount: 8, format: "codex" },
      ],
      loadedPack: {
        entry: { id: BUILTIN_PACK_ID, name: "Mio 小团子", builtIn: true, clipCount: 12, format: "builtin" },
        frameWidth: 192,
        frameHeight: 192,
        anchor: { x: 0.5, y: 0.9 },
        defaultFacing: "right",
        clips: {},
        declaredClips: ["idle", "walk", "poke"],
        lines: {},
        contentInsets: { left: 0.12, top: 0.12, right: 0.12, bottom: 0.08 },
        dispose: () => {},
      },
      loadingPack: false,
      notice: null,
      error: null,
    });
  });

  it("非 Tauri 浏览器环境禁用系统桌面悬浮窗开关，空绑定显示准确，删除自定义包走二次确认", async () => {
    const user = userEvent.setup();
    const removeSpy = vi.fn().mockResolvedValue(undefined);
    const selectSpy = vi.fn().mockResolvedValue(undefined);
    usePetStore.setState({ removePack: removeSpy, selectPack: selectSpy });

    render(<PetsPage visible={false} />);

    // 1. 浏览器壳禁用独立桌面悬浮窗开关
    const overlaySwitch = screen.getByRole("switch", { name: "系统桌面悬浮窗" });
    expect(overlaySwitch).toBeDisabled();

    // 2. bindKind === "session" && bindId === "" 不再误报“跟随当前对话”
    expect(screen.getByText("未选择会话")).toBeInTheDocument();

    // 3. Tab 3 标题更正为“绑定与尺寸”
    expect(screen.getByRole("tab", { name: /绑定与尺寸/ })).toBeInTheDocument();

    // 4. 动画包列表采用无缩放 ListRow，整行单击即选用，绝不触发放大放小抖动或弹窗
    await user.click(screen.getByRole("tab", { name: /动画包/ }));
    expect(screen.getByText("内置")).toBeInTheDocument();
    expect(screen.getByText("Codex 精灵图")).toBeInTheDocument();
    const customRow = screen.getByText("自定义猫猫").closest("button, [role='button']");
    expect(customRow).not.toBeNull();
    expect(customRow?.className).not.toContain("mio-tactile");
    await user.click(customRow!);
    expect(selectSpy).toHaveBeenCalledWith("pack-custom");

    await user.click(screen.getByRole("button", { name: "删除动画包" }));
    expect(screen.getByText("删除动画包？")).toBeInTheDocument();
    expect(removeSpy).not.toHaveBeenCalled();

    await user.click(screen.getByRole("button", { name: "删除" }));
    expect(removeSpy).toHaveBeenCalledWith("pack-custom");
  });

  it("handleOverlayClosedByUser 在仅桌面宿主模式下关闭会同步停止 running，双开模式下保留应用内运行", () => {
    usePetStore.setState({ running: true, inAppEnabled: true, desktopOverlayEnabled: true });
    usePetStore.getState().handleOverlayClosedByUser();
    expect(usePetStore.getState().desktopOverlayEnabled).toBe(false);
    expect(usePetStore.getState().running).toBe(true);

    usePetStore.setState({ running: true, inAppEnabled: false, desktopOverlayEnabled: true });
    usePetStore.getState().handleOverlayClosedByUser();
    expect(usePetStore.getState().desktopOverlayEnabled).toBe(false);
    expect(usePetStore.getState().running).toBe(false);
  });

  it("usePetAgentRuntime 切会话/切节点不误触发假 done 信号，且自动语音播报严格受 voice 节点能力门控", () => {
    const listVoiceProfiles = vi.fn().mockResolvedValue([]);
    const mockClient = { listVoiceProfiles } as unknown as MioBackendClient;

    useNodeStore.setState({
      activeNodeId: "node-a",
      client: mockClient,
      serverInfo: { version: "1.0.0", os: "linux", arch: "x86_64", capabilities: ["chat"] },
    });
    usePetStore.setState({
      running: true,
      bindKind: "active",
      bindId: "",
      ttsAutoRead: true,
    });
    useChatStore.setState({
      sessions: [
        { id: "s-run", title: "生成中会话", assistantId: "a1", updatedAt: 1, pinned: false },
        { id: "s-idle", title: "空闲历史会话", assistantId: "a1", updatedAt: 2, pinned: false },
      ],
      activeSessionId: "s-run",
      generatingSessions: { "s-run": true },
      messages: [],
      bannerError: null,
    });

    const { result } = renderHook(() => usePetAgentRuntime());
    expect(result.current.signal.mood).toBe("thinking");

    // 1. 从生成中的 s-run 切到空闲的 s-idle：必须回到 idle，绝不把 s-idle 历史消息当成新完成的 done 播报
    act(() => {
      useChatStore.setState({
        activeSessionId: "s-idle",
        messages: [
          {
            id: "m-old",
            role: "Assistant",
            parts: [{ type: "text", content: "这是一条旧会话历史回复" }],
            createdAt: 1,
          },
        ],
      });
    });
    expect(result.current.signal.mood).toBe("idle");
    expect(listVoiceProfiles).not.toHaveBeenCalled();

    // 2. 在无 voice 能力的节点上真实完成 s-run：显示 done 气泡，但绝不越权请求 listVoiceProfiles
    act(() => {
      useChatStore.setState({
        activeSessionId: "s-run",
        generatingSessions: { "s-run": true },
        messages: [],
      });
    });
    expect(result.current.signal.mood).toBe("thinking");
    act(() => {
      useChatStore.setState({
        generatingSessions: {},
        messages: [
          {
            id: "m-done",
            role: "Assistant",
            parts: [{ type: "text", content: "本轮任务真实完成" }],
            createdAt: 2,
          },
        ],
      });
    });
    expect(result.current.signal.mood).toBe("done");
    expect(listVoiceProfiles).not.toHaveBeenCalled();

    // 3. 切到具备 voice 能力的节点后完成新一轮生成：正常触发自动 TTS
    act(() => {
      useNodeStore.setState({
        activeNodeId: "node-b",
        client: mockClient,
        serverInfo: { version: "1.0.0", os: "linux", arch: "x86_64", capabilities: ["chat", "voice"] },
      });
      useChatStore.setState({
        activeSessionId: "s-run",
        generatingSessions: { "s-run": true },
        messages: [],
      });
    });
    expect(result.current.signal.mood).toBe("thinking");
    act(() => {
      useChatStore.setState({
        generatingSessions: {},
        messages: [
          {
            id: "m-done-voice",
            role: "Assistant",
            parts: [{ type: "text", content: "带语音节点任务完成" }],
            createdAt: 3,
          },
        ],
      });
    });
    expect(result.current.signal.mood).toBe("done");
    expect(listVoiceProfiles).toHaveBeenCalledTimes(1);
  });
});
