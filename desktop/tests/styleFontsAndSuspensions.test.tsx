import fs from "node:fs";
import path from "node:path";
import { Profiler } from "react";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { InstalledPlugin } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage } from "@/api/types";
import {
  applyResolvedStylePackToDocument,
  createPreferenceSuspensions,
  getColorCatalogFacade,
  registerStylePack,
  resolveStylePack,
  runGpuCompositorWarmup,
  StylePackValidationError,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { PreferenceFontPanel } from "@/features/settings/PreferenceFontPanel";
import { PluginUiPanel } from "@/features/tools/PluginUiPanel";
import { useNodeStore } from "@/store/nodeStore";
import {
  PREFERENCES_STORAGE_KEY,
  resolveEffectiveVisualPrefs,
  useEffectiveBackground,
  useEffectiveVisualPrefs,
  usePreferencesStore,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";

function makeCustomPack(overrides: Partial<StylePack> & { id: string }): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    label: overrides.label ?? overrides.id,
    description: overrides.description ?? "自定义测试风格包",
    ...overrides,
  };
}

describe("Task D2 (Part 2): 1 包 1 字体、非破坏性暂挂、窄订阅隔离与插件 iframe 加固 (T08-T09)", () => {
  const registeredCustomIds: string[] = [];

  function registerTempPack(pack: StylePack) {
    registeredCustomIds.push(pack.id);
    registerStylePack(pack);
  }

  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    while (registeredCustomIds.length > 0) {
      const id = registeredCustomIds.pop()!;
      unregisterStylePack(id);
    }
    localStorage.clear();
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
  });

  describe("T08: 1 风格包 = 1 字体家族 + 代码字体链路 + 阅读字号/字重保留 + gpuWarmup 真实预热", () => {
    it("派发 --mio-font-ui/mono 与 --mio-chat-font-family，打通代码字体 CSS 链路，PreferenceFontPanel 仅保留字号与字重", () => {
      const monoPack = makeCustomPack({
        id: "custom_mono_font_t08",
        label: "终端等宽包",
        tokens: {
          ...resolveStylePack("mio_fluid").tokens,
          typography: {
            ...resolveStylePack("mio_fluid").tokens.typography,
            fontFamily: '"JetBrains Mono", "Cascadia Code", monospace',
            monoFontFamily: '"JetBrains Mono", monospace',
          },
        },
      });
      registerTempPack(monoPack);

      const claudeDark = getColorCatalogFacade().resolveBaseColorInput(
        "claude",
        true,
        null,
        "tonal_spot",
        "standard",
      );
      applyResolvedStylePackToDocument(monoPack, claudeDark, {});
      const root = document.documentElement;
      expect(root.style.getPropertyValue("--mio-font-ui")).toBe(
        '"JetBrains Mono", "Cascadia Code", monospace',
      );
      expect(root.style.getPropertyValue("--mio-font-mono")).toBe('"JetBrains Mono", monospace');
      expect(root.style.getPropertyValue("--mio-chat-font-family")).toBe(
        '"JetBrains Mono", "Cascadia Code", monospace',
      );

      // CSS 字体链路防回归：Tailwind @theme、base.css、markdown.css 全部消费 --mio-font-ui / --mio-font-mono
      const srcDir = path.resolve(__dirname, "../src");
      const indexCss = fs.readFileSync(path.join(srcDir, "designsystem/core/styles/index.css"), "utf8");
      const baseCss = fs.readFileSync(path.join(srcDir, "designsystem/core/styles/base.css"), "utf8");
      const markdownCss = fs.readFileSync(path.join(srcDir, "shared/render/markdown.css"), "utf8");
      expect(indexCss).toContain("--font-sans: var(--mio-font-ui);");
      expect(indexCss).toContain("--font-mono: var(--mio-font-mono);");
      expect(baseCss).toMatch(/code,\s*kbd,\s*samp,\s*pre\s*\{[^}]*font-family:\s*var\(--mio-font-mono\)/);
      expect(markdownCss).toContain("font-family: var(--mio-font-mono);");
      expect(markdownCss).not.toContain('"Cascadia Code", "JetBrains Mono", Consolas, monospace');

      // 渲染真实 PreferenceFontPanel：不再出现字体家族选择或导入外部字体入口
      render(<PreferenceFontPanel />);
      expect(screen.queryByText("字体家族")).toBeNull();
      expect(screen.queryByText("微软雅黑")).toBeNull();
      expect(screen.queryByText("明朝 / 宋体")).toBeNull();
      expect(screen.queryByText(/导入.*字体/)).toBeNull();
      expect(screen.getByText(/字体家族由当前 UI 风格包统一决定/)).toBeTruthy();

      // 保留字号与字重调节且真实写入 CSS 变量，同时不覆写 --mio-chat-font-family
      const sizeSlider = screen.getByLabelText("字号大小") as HTMLInputElement;
      fireEvent.change(sizeSlider, { target: { value: "18" } });
      fireEvent.click(screen.getByRole("button", { name: "半粗 (600)" }));

      expect(root.style.getPropertyValue("--mio-chat-font-size")).toBe("18px");
      expect(root.style.getPropertyValue("--mio-chat-font-weight")).toBe("600");
      expect(root.style.getPropertyValue("--mio-chat-font-family")).toBe(
        '"JetBrains Mono", "Cascadia Code", monospace',
      );
    });

    it("runGpuCompositorWarmup 真实挂载已注册 StylePack 安全字体栈、过滤恶意 url(...) 字体并在 3 帧后清理宿主", async () => {
      const monoPack = makeCustomPack({
        id: "custom_warmup_mono_t08",
        tokens: {
          ...resolveStylePack("mio_fluid").tokens,
          typography: {
            ...resolveStylePack("mio_fluid").tokens.typography,
            fontFamily: '"Mio Warmup Sans", monospace',
            monoFontFamily: '"Mio Warmup Mono", monospace',
          },
        },
      });
      const maliciousFontPack = makeCustomPack({
        id: "custom_warmup_evil_t08",
        tokens: {
          ...resolveStylePack("mio_fluid").tokens,
          typography: {
            ...resolveStylePack("mio_fluid").tokens.typography,
            fontFamily: "url(https://evil.test/steal.woff2)",
            monoFontFamily: 'image-set("https://evil.test/m.png" 1x)',
          },
        },
      });
      registerTempPack(monoPack);
      // Fail-Closed：注册期直接拒绝含 url(...)/image-set(...) 的恶意字体栈包
      expect(() => registerStylePack(maliciousFontPack)).toThrow(StylePackValidationError);

      const rafQueue: FrameRequestCallback[] = [];
      let nextRaf = 1;
      vi.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => {
        rafQueue.push(cb);
        return nextRaf++;
      });
      vi.spyOn(window, "cancelAnimationFrame").mockImplementation(() => {});

      const warmupPromise = runGpuCompositorWarmup({ timeoutMs: 600 });
      const host = document.body.querySelector<HTMLDivElement>('[data-mio-gpu-warmup="true"]');
      expect(host).not.toBeNull();

      const spans = Array.from(host!.querySelectorAll("span"));
      const families = spans.map((el) => el.style.fontFamily);
      expect(families.some((f) => f.includes("Mio Warmup Sans"))).toBe(true);
      expect(families.some((f) => f.includes("Mio Warmup Mono"))).toBe(true);
      expect(families.some((f) => f.includes("evil.test") || f.includes("url("))).toBe(false);

      // 推进 3 帧 rAF 并断言宿主彻底卸载
      rafQueue.shift()!(16);
      rafQueue.shift()!(32);
      rafQueue.shift()!(48);
      const result = await warmupPromise;
      expect(result).toEqual({ timedOut: false });
      expect(document.body.querySelector('[data-mio-gpu-warmup="true"]')).toBeNull();
    });
  });

  describe("T09: PreferenceSuspensions 非破坏性暂挂（含 User/Assistant 气泡、data-rich-bg 与窄订阅零误重渲染）", () => {
    it("全暂挂测试包下有效视觉态、DOM（含 data-rich-bg）与 User/Assistant 气泡同步暂挂，原存档 100% 不变且切回恢复", () => {
      const prefs = usePreferencesStore.getState();
      prefs.update("bgSourcePolicy", "local");
      prefs.update("bgMode", "image");
      prefs.update("bgImageSource", "url");
      prefs.update("bgImageUrl", "https://example.com/preserved-wall.webp");
      prefs.update("avatarSurge", true);
      prefs.update("showMessageBubble", true);
      useThemeStore.getState().setInkPackId("jade_ink");

      const fullSuspendPack = makeCustomPack({
        id: "custom_full_suspend_t09",
        label: "全暂挂极简包",
        suspensions: createPreferenceSuspensions({
          suspendWallpaper: true,
          suspendInkPack: true,
          suspendAvatarSurge: true,
          suspendMessageBubble: true,
          suspendColorTransition: true,
        }),
      });
      registerTempPack(fullSuspendPack);

      function VisualPrefsProbe() {
        const eff = useEffectiveVisualPrefs();
        return (
          <div
            data-testid="effective-visual-probe"
            data-bg-mode={eff.background.bgMode}
            data-bg-url={eff.background.activeImageUrl}
            data-ink={eff.inkPackId}
            data-surge={String(eff.avatarSurge)}
            data-bubble={String(eff.showMessageBubble)}
            data-transition={String(eff.colorTransitionMs)}
          />
        );
      }

      const assistantMsg: ChatMessage = {
        id: "msg-t09-assistant",
        role: "Assistant",
        parts: [{ type: "text", content: "测试暂挂助手正文" }],
        slotOrder: 1,
        versionIndex: 0,
        isSelected: true,
        source: "assistant",
      };
      const userMsg: ChatMessage = {
        id: "msg-t09-user",
        role: "User",
        parts: [{ type: "text", content: "测试暂挂用户正文" }],
        slotOrder: 0,
        versionIndex: 0,
        isSelected: true,
        source: "user",
      };

      const view = render(
        <>
          <VisualPrefsProbe />
          <MessageBubble message={userMsg} />
          <MessageBubble message={assistantMsg} streaming={true} />
        </>,
      );

      const probe = screen.getByTestId("effective-visual-probe");
      expect(probe.getAttribute("data-bg-mode")).toBe("image");
      expect(probe.getAttribute("data-bg-url")).toBe("https://example.com/preserved-wall.webp");
      expect(probe.getAttribute("data-ink")).toBe("jade_ink");
      expect(probe.getAttribute("data-surge")).toBe("true");
      expect(probe.getAttribute("data-bubble")).toBe("true");
      expect(Number(probe.getAttribute("data-transition"))).toBeGreaterThan(0);
      expect(document.documentElement.dataset.richBg).toBe("true");
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-user-bubble")).not.toBeNull();

      act(() => {
        useThemeStore.getState().setStyleKitId(fullSuspendPack.id);
      });

      expect(probe.getAttribute("data-bg-mode")).toBe("default");
      expect(probe.getAttribute("data-bg-url")).toBe("");
      expect(probe.getAttribute("data-ink")).toBe("standard");
      expect(probe.getAttribute("data-surge")).toBe("false");
      expect(probe.getAttribute("data-bubble")).toBe("false");
      expect(probe.getAttribute("data-transition")).toBe("0");

      const root = document.documentElement;
      expect(root.dataset.inkHeadingMode).toBe("solid");
      expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toBe("none");
      expect(root.dataset.richBg).toBe("false");
      expect(root.dataset.suspendsWallpaper).toBe("true");
      expect(useThemeStore.getState().suspensions).toEqual({
        suspendWallpaper: true,
        suspendInkPack: true,
        suspendAvatarSurge: true,
        suspendMessageBubble: true,
        suspendColorTransition: true,
      });
      expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("0ms");
      expect(view.container.querySelector(".mio-avatar-surge")).toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).toBeNull();
      expect(view.container.querySelector(".mio-slot-user-bubble")).toBeNull();

      // 底层持久化 store 与 localStorage 原值 100% 不变
      const rawPrefs = usePreferencesStore.getState();
      expect(rawPrefs.bgMode).toBe("image");
      expect(rawPrefs.bgImageUrl).toBe("https://example.com/preserved-wall.webp");
      expect(rawPrefs.avatarSurge).toBe(true);
      expect(rawPrefs.showMessageBubble).toBe(true);
      expect(useThemeStore.getState().inkPackId).toBe("jade_ink");

      const persistedPrefs = JSON.parse(localStorage.getItem(PREFERENCES_STORAGE_KEY)!) as Record<
        string,
        unknown
      >;
      expect(persistedPrefs.bgMode).toBe("image");
      expect(persistedPrefs.bgImageUrl).toBe("https://example.com/preserved-wall.webp");
      expect(persistedPrefs.avatarSurge).toBe(true);
      expect(persistedPrefs.showMessageBubble).toBe(true);
      expect(localStorage.getItem(KEY_INK_PACK)).toBe("jade_ink");

      const pureSuspended = resolveEffectiveVisualPrefs(
        {
          background: {
            bgMode: "image",
            bgSolidColor: "#FFFFFF",
            bgGradientId: "aurora",
            bgOpacity: 0.5,
            activeImageUrl: "https://example.com/a.webp",
            isNodeManaged: false,
          },
          inkPackId: "jade_ink",
          avatarSurge: true,
          showMessageBubble: true,
          colorTransitionMs: 220,
        },
        fullSuspendPack.suspensions,
      );
      expect(pureSuspended.background.bgMode).toBe("default");
      expect(pureSuspended.inkPackId).toBe("standard");
      expect(pureSuspended.avatarSurge).toBe(false);
      expect(pureSuspended.showMessageBubble).toBe(false);
      expect(pureSuspended.colorTransitionMs).toBe(0);

      act(() => {
        useThemeStore.getState().setStyleKitId("mio_fluid");
      });

      expect(probe.getAttribute("data-bg-mode")).toBe("image");
      expect(probe.getAttribute("data-bg-url")).toBe("https://example.com/preserved-wall.webp");
      expect(probe.getAttribute("data-ink")).toBe("jade_ink");
      expect(probe.getAttribute("data-surge")).toBe("true");
      expect(probe.getAttribute("data-bubble")).toBe("true");
      expect(probe.getAttribute("data-transition")).toBe("220");
      expect(root.dataset.inkHeadingMode).toBe("gradient");
      expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toContain("linear-gradient(");
      expect(root.dataset.richBg).toBe("true");
      expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("220ms");
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-user-bubble")).not.toBeNull();
    });

    it("窄订阅隔离：修改 bgOpacity / viewportSlot / inkPackId 时已挂载 MessageBubble 渲染增量严格为 0，修改 avatarSurge/inkPackId 不触发 useEffectiveBackground 重渲染", () => {
      let bubbleRenders = 0;
      let bgProbeRenders = 0;

      const sampleMsg: ChatMessage = {
        id: "msg-narrow-sub",
        role: "Assistant",
        parts: [{ type: "text", content: "窄订阅隔离测试" }],
        slotOrder: 0,
        versionIndex: 0,
        isSelected: true,
        source: "assistant",
      };

      function BgProbe() {
        bgProbeRenders += 1;
        const bg = useEffectiveBackground();
        return <div data-testid="bg-narrow-probe" data-mode={bg.bgMode} />;
      }

      render(
        <>
          <Profiler
            id="message-bubble-narrow"
            onRender={() => {
              bubbleRenders += 1;
            }}
          >
            <MessageBubble message={sampleMsg} streaming={true} />
          </Profiler>
          <BgProbe />
        </>,
      );

      const bubbleBefore = bubbleRenders;
      act(() => {
        usePreferencesStore.getState().update("bgOpacity", 0.78);
        usePreferencesStore.getState().setViewportSlot("portrait");
        useThemeStore.getState().setInkPackId("sunset_silk");
      });
      expect(bubbleRenders - bubbleBefore).toBe(0);

      const bgBefore = bgProbeRenders;
      act(() => {
        usePreferencesStore.getState().update("avatarSurge", false);
        useThemeStore.getState().setInkPackId("jade_ink");
      });
      expect(bgProbeRenders - bgBefore).toBe(0);
    });
  });

  describe("PluginUiPanel: 同步 DOM 写先于 store 广播 + iframe CSS 值安全过滤", () => {
    it("调节风格包微调参数后同步重注入最新 CSS 变量，且拒绝向 iframe 写入恶意 CSS 注入载荷", async () => {
      const tuningReactivePack = makeCustomPack({
        id: "custom_plugin_iframe_pack",
        label: "插件联动测试包",
        tuningSchema: [
          {
            kind: "float_range",
            key: "panel_tint",
            label: "面板染色",
            min: 0,
            max: 1,
            step: 0.5,
            defaultValue: 0,
          },
        ],
        resolveColors: (baseInput, tuning) => {
          const base = resolveStylePack("mio_fluid").resolveColors(baseInput, tuning);
          return {
            ...base,
            bg: tuning.panel_tint === 1 ? "#112233" : base.bg,
          };
        },
      });
      registerTempPack(tuningReactivePack);
      useThemeStore.getState().setStyleKitId(tuningReactivePack.id);

      const prevClient = useNodeStore.getState().client;
      const fakeClient = {
        fetchPluginUiAsset: async () => new Blob(["<html><head></head><body>ok</body></html>"]),
        invokePluginUiAction: async () => ({}),
      } as unknown as MioBackendClient;
      useNodeStore.setState({ client: fakeClient });

      const fakePlugin: InstalledPlugin = {
        manifest: {
          id: "demo-ui-plugin",
          name: "Demo UI",
          version: "1.0.0",
          description: "test",
          author: "mio",
          tools: [],
        },
        enabled: true,
        parsedUi: { entry: "index.html" },
      } as unknown as InstalledPlugin;

      try {
        render(<PluginUiPanel plugin={fakePlugin} />);
        const iframe = (await screen.findByTitle("Demo UI")) as HTMLIFrameElement;
        expect(iframe.getAttribute("srcdoc")).toContain("--mio-font-ui:");
        expect(iframe.getAttribute("srcdoc")).not.toContain("#112233");

        // 触发微调：syncDom 先于 Zustand set，确保同步渲染的 iframe srcDoc 立即捕获 #112233
        act(() => {
          useThemeStore.getState().setStyleTuningValue("panel_tint", 1);
        });
        await waitFor(() => {
          expect(iframe.getAttribute("srcdoc")).toContain("#112233");
        });

        // 敌对注入测试：若计算样式返回含 </style> 或 url(...) 的脏值，buildThemeStyleTag 必须经 isSafeStyleKitCssValue 丢弃
        const origGetComputed = window.getComputedStyle.bind(window);
        vi.spyOn(window, "getComputedStyle").mockImplementation((el, pseudo) => {
          const style = origGetComputed(el, pseudo);
          return new Proxy(style, {
            get(target, prop, receiver) {
              if (prop === "getPropertyValue") {
                return (name: string) => {
                  if (name === "--mio-accent") return "red; } </style><script>alert(1)</script>";
                  if (name === "--mio-font-ui") return "url(https://evil.test/font.woff2)";
                  return target.getPropertyValue(name);
                };
              }
              return Reflect.get(target, prop, receiver);
            },
          });
        });

        act(() => {
          useThemeStore.getState().setColorMode("dark");
        });

        await waitFor(() => {
          const srcDoc = iframe.getAttribute("srcdoc") ?? "";
          expect(srcDoc).toContain("color-scheme:dark;");
          expect(srcDoc).not.toContain("--mio-accent:");
          expect(srcDoc).not.toContain("--mio-font-ui:");
          expect(srcDoc).not.toContain("<script>alert(1)</script>");
          expect(srcDoc).not.toContain("evil.test");
        });
      } finally {
        useNodeStore.setState({ client: prevClient });
      }
    });
  });
});
