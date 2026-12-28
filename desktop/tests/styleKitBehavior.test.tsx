import fs from "node:fs";
import path from "node:path";
import { render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it } from "vitest";
import {
  applyMioThemeToDocument,
  applyResolvedStylePackToDocument,
  BUILTIN_STYLE_PACKS,
  buildStyleKitCssRule,
  CardGroup,
  SettingRow,
  THEME_PRESETS,
} from "@/designsystem";
import { ChatPage } from "@/features/chat/ChatPage";
import { MemoryExtractPolicyCard } from "@/features/memory/MemoryExtractPolicyCard";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { SessionStatsView } from "@/features/chat/views/SessionStatsView";
import { SessionTraceView } from "@/features/chat/views/SessionTraceView";
import { PageStageShell } from "@/shared";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

const THEME_DIR = path.resolve(__dirname, "../src/designsystem/theme");

describe("Task 7: StyleKit naming, Route A/B blur split, grain fallback, and hairline dividers", () => {
  beforeEach(() => {
    localStorage.clear();
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setStyleKitId("mio_fluid");
  });

  it("declares exactly 3 builtin packs with chrome bleed / wallpaper suspension semantics and removes iOS prefix from Liquid Glass", () => {
    expect(Object.keys(BUILTIN_STYLE_PACKS)).toEqual([
      "mio_fluid",
      "mio_neumorphism",
      "mio_liquid_glass",
    ]);
    expect(BUILTIN_STYLE_PACKS.mio_liquid_glass.label).toBe("液态玻璃");
    expect(BUILTIN_STYLE_PACKS.mio_liquid_glass.tokens.borders.hairline).toBe(0.5);

    for (const pack of Object.values(BUILTIN_STYLE_PACKS)) {
      expect(pack.label).not.toContain("iOS");
      expect(pack.description).not.toContain("iOS");
    }

    expect(BUILTIN_STYLE_PACKS.mio_fluid.chromeMeta.bleedsLiveContent).toBe(false);
    expect(BUILTIN_STYLE_PACKS.mio_fluid.suspensions.suspendWallpaper).toBe(false);
    expect(BUILTIN_STYLE_PACKS.mio_neumorphism.chromeMeta.bleedsLiveContent).toBe(false);
    expect(BUILTIN_STYLE_PACKS.mio_neumorphism.suspensions.suspendWallpaper).toBe(true);
    expect(BUILTIN_STYLE_PACKS.mio_liquid_glass.chromeMeta.bleedsLiveContent).toBe(true);
  });

  it("writes document.documentElement.dataset.chromeBlur for each pack", () => {
    applyResolvedStylePackToDocument(
      BUILTIN_STYLE_PACKS.mio_fluid,
      THEME_PRESETS.claude.light,
      false,
      null,
      "standard",
    );
    expect(document.documentElement.dataset.chromeBlur).toBe("background_only");

    applyResolvedStylePackToDocument(
      BUILTIN_STYLE_PACKS.mio_neumorphism,
      THEME_PRESETS.claude.light,
      false,
      null,
      "standard",
    );
    expect(document.documentElement.dataset.chromeBlur).toBe("none");

    applyResolvedStylePackToDocument(
      BUILTIN_STYLE_PACKS.mio_liquid_glass,
      THEME_PRESETS.claude.light,
      false,
      null,
      "standard",
    );
    expect(document.documentElement.dataset.chromeBlur).toBe("live_content");
  });

  it("compiles 0.5px hairline for mio_liquid_glass and suppresses duplicate SettingRow border inside CardGroup divided", () => {
    const lgCss = buildStyleKitCssRule(BUILTIN_STYLE_PACKS.mio_liquid_glass);
    const surfacesCss = fs.readFileSync(path.join(THEME_DIR, "surfaces.css"), "utf8");

    expect(lgCss).toContain("--mio-border-hairline: 0.5px;");
    expect(lgCss).not.toContain("iOS");
    expect(surfacesCss).toMatch(
      /\.mio-group-divided\s*>\s*\.mio-setting-row\s*\{[^}]*border-bottom-width\s*:\s*0\s*;/,
    );
    expect(surfacesCss).toContain(
      ':root:not([data-group-card="single_etched"]):not([data-group-card="single_hairline_inset"])',
    );

    const { container } = render(
      <div>
        <SettingRow label="Standalone">
          <span>A</span>
        </SettingRow>
        <CardGroup divided>
          <SettingRow label="Grouped 1">
            <span>B</span>
          </SettingRow>
          <SettingRow label="Grouped 2">
            <span>C</span>
          </SettingRow>
        </CardGroup>
        <MemoryExtractPolicyCard
          globalCfg={{}}
          chatModels={[]}
          presets={[]}
          disabled={false}
          onPatch={() => {}}
        />
      </div>,
    );

    const rows = container.querySelectorAll(".mio-setting-row");
    expect(rows).toHaveLength(5);
    expect(rows[0].className).toContain("border-b");
    expect(rows[1].parentElement?.className).toContain("mio-group-divided");
    expect(rows[2].parentElement?.className).toContain("mio-group-divided");
    expect(rows[3].parentElement?.className).toContain("mio-group-divided");
    expect(rows[4].parentElement?.className).toContain("mio-group-divided");

    const memorySection = screen.getByText("全局记忆提取策略").closest("section")!;
    const memoryDivided = memorySection.querySelector(".mio-group-divided");
    expect(memoryDivided).not.toBeNull();
    expect(memoryDivided!.querySelectorAll(":scope > .mio-setting-row")).toHaveLength(2);
    expect(memoryDivided!.querySelectorAll(":not(.mio-setting-row)[class~='border-b']")).toHaveLength(0);
  });

  it("disables backdrop-filter and applies --mio-fallback-grain-img under mio_fluid with no rich background", () => {
    const surfacesCss = fs.readFileSync(path.join(THEME_DIR, "surfaces.css"), "utf8");

    const slotKeyPairs = [
      [".mio-slot-panel", "panel"],
      [".mio-slot-card", "card"],
      [".mio-slot-float", "float"],
      [".mio-slot-assistant-bubble", "assistant-bubble"],
      [".mio-slot-user-bubble", "user-bubble"],
      [".mio-slot-pill", "pill"],
    ] as const;
    for (const [slot, key] of slotKeyPairs) {
      expect(surfacesCss).toContain(
        `:root[data-chrome-blur="background_only"]:not([data-rich-bg="true"]) ${slot}`,
      );
      expect(surfacesCss).toContain(
        `:root[data-chrome-blur="background_only"][data-surface-canvas="ambient"]:not([data-rich-bg="true"]) ${slot}`,
      );
      expect(surfacesCss).toMatch(
        new RegExp(
          `:root\\[data-chrome-blur="background_only"\\]\\[data-surface-canvas="ambient"\\]:not\\(\\[data-rich-bg="true"\\]\\)\\s+\\${slot}\\s*\\{[^}]*background-color\\s*:\\s*var\\(--mio-slot-${key}-opaque-bg\\)\\s*;`,
        ),
      );
    }
    expect(surfacesCss).toContain("backdrop-filter: none;");
    expect(surfacesCss).toContain("background-image: var(--mio-fallback-grain-img);");

    applyMioThemeToDocument("claude", "light", "glass", null, "tonal_spot", "standard", "mio_fluid");
    expect(document.documentElement.style.getPropertyValue("--mio-fallback-grain-img")).toContain(
      "data:image/svg+xml",
    );
    const floatOpaqueBg = document.documentElement.style.getPropertyValue("--mio-slot-float-opaque-bg");
    const pillOpaqueBg = document.documentElement.style.getPropertyValue("--mio-slot-pill-opaque-bg");
    expect(floatOpaqueBg).toBe("var(--mio-surface)");
    expect(pillOpaqueBg).toBe("var(--mio-surface-elevated)");
    for (const key of ["panel", "card", "float", "assistant-bubble", "user-bubble", "pill"]) {
      const val = document.documentElement.style.getPropertyValue(`--mio-slot-${key}-opaque-bg`);
      expect(val).toBeTruthy();
      expect(val).not.toContain("transparent");
      expect(val).not.toContain("color-mix");
    }

    // mio_fluid 锁定单基调毛玻璃，旧跨基底实参不再切换画布；非毛玻璃风格包无回退颗粒
    applyMioThemeToDocument("claude", "light", "grain", null, "tonal_spot", "standard", "mio_fluid");
    expect(document.documentElement.style.getPropertyValue("--mio-fallback-grain-img")).toContain(
      "data:image/svg+xml",
    );

    applyMioThemeToDocument(
      "claude",
      "light",
      null,
      null,
      "tonal_spot",
      "standard",
      "mio_neumorphism",
    );
    expect(document.documentElement.style.getPropertyValue("--mio-fallback-grain-img")).toBe("none");

    applyMioThemeToDocument(
      "claude",
      "light",
      null,
      null,
      "tonal_spot",
      "standard",
      "mio_liquid_glass",
    );
    expect(document.documentElement.style.getPropertyValue("--mio-fallback-grain-img")).toBe("none");
  });

  it("PageStageShell bleeds under top chrome by default on live_content and honors bleedUnderTopChrome={false}", () => {
    useThemeStore.getState().setStyleKitId("mio_liquid_glass");
    const bleedView = render(
      <PageStageShell>
        <div data-testid="stage-child">content</div>
      </PageStageShell>,
    );
    const bleedScroller = screen.getByTestId("stage-child").parentElement!.parentElement!;
    expect(bleedScroller.className).not.toContain("mt-[var(--mio-top-bar-inset)]");
    expect(bleedScroller.className).not.toContain("mio-scroll-top-fade");
    expect(bleedScroller.className).toContain("pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]");
    expect(bleedScroller.className).not.toMatch(/(?:^|\s)(?:sm:)?pt-(?:3|4)(?:\s|$)/);
    bleedView.unmount();

    const anchoredView = render(
      <PageStageShell bleedUnderTopChrome={false}>
        <div data-testid="stage-child-anchored">settings</div>
      </PageStageShell>,
    );
    const anchoredScroller = screen.getByTestId("stage-child-anchored").parentElement!.parentElement!;
    expect(anchoredScroller.className).toContain("mt-[var(--mio-top-bar-inset)]");
    expect(anchoredScroller.className).toContain("mio-scroll-top-fade");
    anchoredView.unmount();

    useThemeStore.getState().setStyleKitId("mio_fluid");
    const fluidView = render(
      <PageStageShell>
        <div data-testid="stage-child-fluid">fluid</div>
      </PageStageShell>,
    );
    const fluidScroller = screen.getByTestId("stage-child-fluid").parentElement!.parentElement!;
    expect(fluidScroller.className).toContain("mt-[var(--mio-top-bar-inset)]");
    expect(fluidScroller.className).toContain("mio-scroll-top-fade");
    fluidView.unmount();

    const settingsSource = fs.readFileSync(
      path.resolve(__dirname, "../src/shell/SettingsPage.tsx"),
      "utf8",
    );
    expect(settingsSource).toContain("bleedUnderTopChrome={false}");
  });

  it("splits chat timeline and composer layout between live_content and background_only", () => {
    const sampleMessages = [
      {
        id: "m1",
        role: "User" as const,
        parts: [{ type: "text" as const, content: "hello" }],
        slotOrder: 0,
        versionIndex: 0,
        isSelected: true,
        source: "user",
      },
    ];

    useThemeStore.getState().setStyleKitId("mio_liquid_glass");
    const lgTimeline = render(
      <MessageTimeline
        messages={sampleMessages}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        onEditMessage={async () => true}
        onResetAfter={() => {}}
        onUnfoldSummary={() => {}}
        onDelete={() => {}}
        onSelectVersion={() => {}}
        onA2uiAction={() => {}}
      />,
    );
    const lgOuter = lgTimeline.container.firstElementChild as HTMLElement;
    const lgScroll = lgOuter.querySelector(".mio-scroll-reserved") as HTMLElement;
    expect(lgOuter.className).not.toContain("pt-[var(--mio-top-bar-inset)]");
    expect(lgOuter.querySelector(".mio-scroll-top-fade-overlay")).toBeNull();
    expect(lgScroll.style.paddingTop).toBe("calc(var(--mio-top-bar-inset) + var(--mio-space-lg))");
    lgTimeline.unmount();

    const lgComposer = render(
      <ComposerBar
        models={[]}
        selectedModelId=""
        generating={false}
        disabled={false}
        onSelectModel={() => {}}
        onSend={async () => true}
        onStop={async () => {}}
      />,
    );
    const lgComposerRoot = lgComposer.container.firstElementChild as HTMLElement;
    expect(lgComposerRoot.className).toContain("absolute");
    expect(lgComposerRoot.className).toContain("bottom-0");
    lgComposer.unmount();

    const lgChat = render(<ChatPage connected={false} />);
    const lgComposerInChat = lgChat.container.querySelector("[data-chat-composer='true']")!;
    const lgStage = lgComposerInChat.parentElement!.parentElement!;
    expect(lgStage.className).not.toContain("flex-col");
    lgChat.unmount();

    useThemeStore.getState().setStyleKitId("mio_fluid");
    const fluidTimeline = render(
      <MessageTimeline
        messages={sampleMessages}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        onEditMessage={async () => true}
        onResetAfter={() => {}}
        onUnfoldSummary={() => {}}
        onDelete={() => {}}
        onSelectVersion={() => {}}
        onA2uiAction={() => {}}
      />,
    );
    const fluidOuter = fluidTimeline.container.firstElementChild as HTMLElement;
    const fluidScroll = fluidOuter.querySelector(".mio-scroll-reserved") as HTMLElement;
    expect(fluidOuter.className).toContain("pt-[var(--mio-top-bar-inset)]");
    expect(fluidOuter.querySelector(".mio-scroll-top-fade-overlay")).not.toBeNull();
    expect(fluidScroll.style.paddingBottom).toBe("var(--mio-space-xl)");
    fluidTimeline.unmount();

    const fluidComposer = render(
      <ComposerBar
        models={[]}
        selectedModelId=""
        generating={false}
        disabled={false}
        onSelectModel={() => {}}
        onSend={async () => true}
        onStop={async () => {}}
      />,
    );
    const fluidComposerRoot = fluidComposer.container.firstElementChild as HTMLElement;
    expect(fluidComposerRoot.className).toContain("relative");
    expect(fluidComposerRoot.className).toContain("shrink-0");
    expect(fluidComposerRoot.className).not.toContain("absolute");
    fluidComposer.unmount();

    const fluidChat = render(<ChatPage connected={false} />);
    const fluidComposerInChat = fluidChat.container.querySelector("[data-chat-composer='true']")!;
    const fluidStage = fluidComposerInChat.parentElement!.parentElement!;
    expect(fluidStage.className).toContain("flex-col");
    fluidChat.unmount();
  });

  it("bleeds SessionTraceView and SessionStatsView under top islands only on live_content", () => {
    useThemeStore.getState().setStyleKitId("mio_liquid_glass");
    const traceLg = render(<SessionTraceView sessionId={null} visible={false} />);
    const traceLgRoot = traceLg.container.firstElementChild as HTMLElement;
    expect(traceLgRoot.className).not.toContain("mt-[var(--mio-top-bar-inset)]");
    expect(traceLgRoot.className).not.toContain("mio-scroll-top-fade");
    expect(traceLgRoot.className).toContain("pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]");
    traceLg.unmount();

    const statsLg = render(
      <SessionStatsView sessionId={null} messages={[]} activeModel={null} visible={false} />,
    );
    const statsLgRoot = statsLg.container.firstElementChild as HTMLElement;
    expect(statsLgRoot.className).not.toContain("mt-[var(--mio-top-bar-inset)]");
    expect(statsLgRoot.className).not.toContain("mio-scroll-top-fade");
    expect(statsLgRoot.className).toContain("pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]");
    statsLg.unmount();

    useThemeStore.getState().setStyleKitId("mio_fluid");
    const traceFluid = render(<SessionTraceView sessionId={null} visible={false} />);
    const traceFluidRoot = traceFluid.container.firstElementChild as HTMLElement;
    expect(traceFluidRoot.className).toContain("mt-[var(--mio-top-bar-inset)]");
    expect(traceFluidRoot.className).toContain("mio-scroll-top-fade");
    traceFluid.unmount();

    const statsFluid = render(
      <SessionStatsView sessionId={null} messages={[]} activeModel={null} visible={false} />,
    );
    const statsFluidRoot = statsFluid.container.firstElementChild as HTMLElement;
    expect(statsFluidRoot.className).toContain("mt-[var(--mio-top-bar-inset)]");
    expect(statsFluidRoot.className).toContain("mio-scroll-top-fade");
    statsFluid.unmount();
  });
});
