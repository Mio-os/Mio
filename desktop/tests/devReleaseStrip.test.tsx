import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  areDevStylePacksEnabled,
  getAllStylePacks,
  isDevStylePacksAvailable,
  setDevStylePacksEnabled,
} from "@/designsystem";
import * as devStylePackBridge from "@/designsystem/core/devStylePackBridge";
import {
  DevStylePackToggleCard,
  DevStylePackToggleCardGate,
} from "@/features/debug/DevStylePackToggleCard";
import { LogsSection } from "@/features/debug/LogsSection";
import { useThemeStore } from "@/store/themeStore";
// @ts-expect-error ESM Vite plugin without .d.ts
import {
  EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID,
  mioStripDevStylePacksPlugin,
} from "../scripts/devStylePackStripPlugin.mjs";
// @ts-expect-error ESM verification script without .d.ts
import {
  DEV_STYLE_PACK_FORBIDDEN_PATTERNS,
  scanDistForDevStylePacks,
} from "../scripts/verify-release-strip.mjs";

const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_COLOR_PRESET = "mio.desktop.theme.colorPreset.v3";
const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";

function collectPackInlineVars(root: HTMLElement): string[] {
  const found: string[] = [];
  for (let i = 0; i < root.style.length; i++) {
    const prop = root.style.item(i);
    if (prop.startsWith("--mio-pack-")) {
      found.push(prop);
    }
  }
  return found;
}

describe("Task D7 (T16): Release 物理裁剪插件矩阵、verify-release-strip 正反例、热卸载回落、竞态与 Dev 开关", () => {
  beforeEach(async () => {
    vi.clearAllMocks();
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setStyleKitId("mio_fluid");
  });

  afterEach(async () => {
    cleanup();
    vi.restoreAllMocks();
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    useThemeStore.getState().reloadFromStorage();
  });

  it("1. 未注册 dev_*（模拟 Release）读到遗留 dev_brutalist 安全回落 mio_fluid 且不破坏其他偏好", async () => {
    await setDevStylePacksEnabled(false);
    localStorage.setItem(KEY_STYLE_KIT, "dev_brutalist");
    localStorage.setItem(KEY_COLOR_PRESET, "indigo");
    localStorage.setItem(KEY_INK_PACK, "jade_ink");

    act(() => useThemeStore.getState().reloadFromStorage());

    const st = useThemeStore.getState();
    expect(st.styleKitId).toBe("mio_fluid");
    expect(st.presetId).toBe("indigo");
    expect(st.inkPackId).toBe("jade_ink");
    expect(document.documentElement.dataset.styleKit).toBe("mio_fluid");
    expect(localStorage.getItem(KEY_STYLE_KIT)).toBe("dev_brutalist");
    expect(collectPackInlineVars(document.documentElement)).toEqual([]);
  });

  it("2. 激活 dev_brutalist / dev_eink 时关闭开关热卸载：回落 mio_fluid、清零 --mio-pack-*、不覆写盘上 KEY_STYLE_KIT，重开平滑恢复", async () => {
    for (const devId of ["dev_brutalist", "dev_eink"] as const) {
      await setDevStylePacksEnabled(true);
      act(() => useThemeStore.getState().setStyleKitId(devId));
      expect(useThemeStore.getState().styleKitId).toBe(devId);
      expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(devId);
      expect(collectPackInlineVars(document.documentElement).length).toBeGreaterThan(0);

      await act(async () => {
        await setDevStylePacksEnabled(false);
      });
      expect(areDevStylePacksEnabled()).toBe(false);
      expect(useThemeStore.getState().styleKitId).toBe("mio_fluid");
      expect(document.documentElement.dataset.styleKit).toBe("mio_fluid");
      expect(collectPackInlineVars(document.documentElement)).toEqual([]);
      expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(devId);

      // 重新开启后平滑恢复原激活的试金石风格
      await act(async () => {
        await setDevStylePacksEnabled(true);
      });
      expect(useThemeStore.getState().styleKitId).toBe(devId);
      expect(document.documentElement.dataset.styleKit).toBe(devId);
    }
  });

  it("3. 并发开关竞态 Promise.all([enable, disable]) 最终稳定关闭且零残留注册包", async () => {
    await Promise.all([setDevStylePacksEnabled(true), setDevStylePacksEnabled(false)]);

    expect(areDevStylePacksEnabled()).toBe(false);
    const ids = getAllStylePacks().map((p) => p.id);
    expect(ids).not.toContain("dev_brutalist");
    expect(ids).not.toContain("dev_eink");
  });

  it("4. mioStripDevStylePacksPlugin 拦截矩阵：别名/子路径/相对路径/Windows 反斜杠/?query/#hash 必拦，无关模块放行 null", () => {
    const plugin = mioStripDevStylePacksPlugin();
    expect(plugin.apply).toBe("build");
    expect(plugin.enforce).toBe("pre");

    const bridgeImporter = "D:\\Mine\\MineChat\\desktop\\src\\designsystem\\core\\devStylePackBridge.ts";
    const fluidImporter = "/repo/desktop/src/designsystem/packs/fluid/index.ts";
    const legacyBridgeImporter = "D:\\Mine\\MineChat\\desktop\\src\\designsystem\\theme\\devStylePackBridge.ts";

    const blockedCases: Array<[string, string | undefined]> = [
      ["@/designsystem/packs/dev", bridgeImporter],
      ["@/designsystem/packs/dev/brutalist", bridgeImporter],
      ["@/designsystem/packs/dev/brutalist.tsx?raw", bridgeImporter],
      ["@/designsystem/packs/dev/eink?url#hash", bridgeImporter],
      ["../packs/dev", bridgeImporter],
      ["../packs/dev/index.ts?import", bridgeImporter],
      ["..\\packs\\dev\\brutalist.tsx", bridgeImporter],
      ["..\\packs\\dev\\eink?raw#frag", bridgeImporter],
      ["../dev", fluidImporter],
      ["../dev/brutalistChrome.tsx?raw", fluidImporter],
      ["D:\\Mine\\MineChat\\desktop\\src\\designsystem\\packs\\dev\\eink.tsx?raw", undefined],
      // 旧路径防复辟一并拦截
      ["@/designsystem/theme/packs/dev", legacyBridgeImporter],
      ["@/designsystem/packs/fluid/../dev", bridgeImporter],
      ["@/./designsystem/packs/dev/eink.tsx", bridgeImporter],
      ["./packs/dev", legacyBridgeImporter],
      ["D:\\Mine\\MineChat\\desktop\\src\\designsystem\\theme\\packs\\dev\\eink.tsx?raw", undefined],
    ];

    for (const [source, importer] of blockedCases) {
      expect(
        plugin.resolveId(source, importer),
        `应拦截 ${source} (from ${importer ?? "<none>"})`,
      ).toBe(EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID);
    }

    const allowedCases: Array<[string, string | undefined]> = [
      ["@/designsystem/core/stylePack", bridgeImporter],
      ["@/designsystem/packs/fluid", bridgeImporter],
      ["@/designsystem/packs/developer/tool", bridgeImporter],
      ["../packs/fluid", bridgeImporter],
      ["../packs/developer/index.ts", bridgeImporter],
      ["react", bridgeImporter],
    ];

    for (const [source, importer] of allowedCases) {
      expect(
        plugin.resolveId(source, importer),
        `不得误拦 ${source}`,
      ).toBeNull();
    }

    const loaded = plugin.load(EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID);
    expect(loaded).toContain("export const DEV_STYLE_PACKS = Object.freeze([]);");
    expect(loaded).toContain("export function registerDevStylePacks()");
    expect(loaded).toContain("export function unregisterDevStylePacks()");
    expect(plugin.load("other-id")).toBeNull();
  });

  it("5. scanDistForDevStylePacks 正反例：干净目录必绿，空/缺失目录及全部禁用特征词泄漏必红", () => {
    const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "mio-release-strip-test-"));
    try {
      expect(scanDistForDevStylePacks(path.join(tmpRoot, "does-not-exist")).ok).toBe(false);

      const emptyDir = path.join(tmpRoot, "empty");
      fs.mkdirSync(emptyDir, { recursive: true });
      const emptyRes = scanDistForDevStylePacks(emptyDir);
      expect(emptyRes.ok).toBe(false);
      expect(emptyRes.scannedFiles).toBe(0);

      const cleanDir = path.join(tmpRoot, "clean");
      fs.mkdirSync(path.join(cleanDir, "assets"), { recursive: true });
      fs.writeFileSync(path.join(cleanDir, "index.html"), "<!doctype html><html><body>Mio</body></html>");
      fs.writeFileSync(path.join(cleanDir, "assets", "index-a1b2.js"), 'export const kit="mio_fluid";');
      fs.writeFileSync(path.join(cleanDir, "assets", "index-a1b2.css"), ":root{--mio-bg:#fff}");
      const cleanRes = scanDistForDevStylePacks(cleanDir);
      expect(cleanRes.ok).toBe(true);
      expect(cleanRes.scannedFiles).toBe(3);
      expect(cleanRes.violations).toEqual([]);

      expect(DEV_STYLE_PACK_FORBIDDEN_PATTERNS.length).toBeGreaterThanOrEqual(14);
      for (const token of DEV_STYLE_PACK_FORBIDDEN_PATTERNS) {
        const safeName = Buffer.from(token).toString("hex").slice(0, 16);
        const leakDir = path.join(tmpRoot, `leak-${safeName}`);
        fs.mkdirSync(path.join(leakDir, "assets"), { recursive: true });
        fs.writeFileSync(path.join(leakDir, "assets", "chunk.js"), `/* ${token} */\nexport {};`);
        const leakRes = scanDistForDevStylePacks(leakDir);
        expect(leakRes.ok, `泄漏 ${token} 必须被拦截`).toBe(false);
        expect(
          leakRes.violations.some((v: { pattern: string }) => v.pattern === token),
          `violations 应记录 ${token}`,
        ).toBe(true);
      }
    } finally {
      fs.rmSync(tmpRoot, { recursive: true, force: true });
    }
  });

  it("6. LogsSection & DevStylePackToggleCard：正常注册/卸载、加载异常展示 StatusBanner、零静态 CSS 与桥接层纯净度", async () => {
    expect(isDevStylePacksAvailable()).toBe(true);

    const devDir = path.resolve(__dirname, "../src/designsystem/packs/dev");
    expect(fs.readdirSync(devDir).filter((f) => f.endsWith(".css"))).toEqual([]);

    const bridgeSrc = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/devStylePackBridge.ts"),
      "utf8",
    );
    const bootstrapSrc = fs.readFileSync(
      path.resolve(__dirname, "../src/bootstrapStyleSystem.ts"),
      "utf8",
    );
    expect(bridgeSrc).not.toContain("dev_brutalist");
    expect(bridgeSrc).not.toContain("dev_eink");
    expect(bridgeSrc).not.toContain("DevBrutalist");
    expect(bridgeSrc).not.toContain("DevEink");
    expect(bridgeSrc).not.toContain("packs/dev");
    expect(bridgeSrc).toMatch(/if\s*\(\s*__MIO_DEV_STYLE_PACKS__\s*\)\s*\{\s*subscribeStylePackRegistry/);
    expect(bootstrapSrc).not.toMatch(/^\s*import\s+[\s\S]*from\s+["']@\/designsystem\/packs\/dev/m);
    expect(bootstrapSrc).toMatch(
      /if\s*\(\s*__MIO_DEV_STYLE_PACKS__\s*\)\s*\{\s*registerDevStylePacksLoader\(\s*\(\)\s*=>\s*import\(\s*["']@\/designsystem\/packs\/dev["']\s*\)\s*\)/,
    );

    const view = render(<LogsSection />);
    const toggleSwitch = screen.getByRole("switch", { name: /启用开发试金石风格包/ });
    expect(toggleSwitch.getAttribute("aria-checked")).toBe("false");

    fireEvent.click(toggleSwitch);
    await waitFor(() => {
      expect(areDevStylePacksEnabled()).toBe(true);
      expect(toggleSwitch.getAttribute("aria-checked")).toBe("true");
      expect(toggleSwitch).not.toBeDisabled();
    });

    fireEvent.click(toggleSwitch);
    await waitFor(() => {
      expect(areDevStylePacksEnabled()).toBe(false);
      expect(toggleSwitch.getAttribute("aria-checked")).toBe("false");
      expect(toggleSwitch).not.toBeDisabled();
    });
    view.unmount();

    // 异常分支：加载失败展示 StatusBanner 且不卡死开关
    const spy = vi
      .spyOn(devStylePackBridge, "setDevStylePacksEnabled")
      .mockRejectedValueOnce(new Error("simulated chunk load failure"));
    const errView = render(<DevStylePackToggleCard />);
    const errSwitch = screen.getByRole("switch", { name: /启用开发试金石风格包/ });
    fireEvent.click(errSwitch);
    expect(await screen.findByText("simulated chunk load failure")).toBeInTheDocument();
    expect(errSwitch).not.toBeDisabled();
    spy.mockRestore();
    errView.unmount();
  });

  it("7. Release 不可用态分支：applyDevStylePacksEnabled(available=false) 短路拒载、ToggleCardGate 零渲染、顶层编译期常量守卫完好", async () => {
    const loader = vi.fn(async () => ({ registerDevStylePacks: () => ["dev_brutalist"] }));
    const res = await devStylePackBridge.applyDevStylePacksEnabled(true, false, loader);
    expect(res).toBe(false);
    expect(loader).not.toHaveBeenCalled();
    expect(areDevStylePacksEnabled()).toBe(false);
    expect(getAllStylePacks().map((p) => p.id)).not.toContain("dev_brutalist");

    // Release 不可用态开关卡渲染 null（0 节点，无试金石标题与开关）
    const releaseCard = render(<DevStylePackToggleCardGate available={false} />);
    expect(releaseCard.container.firstChild).toBeNull();
    expect(screen.queryByText(/UI 风格包开发试金石/)).toBeNull();
    releaseCard.unmount();

    // Dev 可用态开关卡正常渲染
    const devCard = render(<DevStylePackToggleCardGate available={true} />);
    expect(screen.getByRole("switch", { name: /启用开发试金石风格包/ })).toBeInTheDocument();
    devCard.unmount();

    // 源码顶层保留可被 Rollup 编译期常量折叠的 `if (!__MIO_DEV_STYLE_PACKS__)` / `if (__MIO_DEV_STYLE_PACKS__)` 守卫
    const bridgeSrc = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/devStylePackBridge.ts"),
      "utf8",
    );
    const bootstrapSrc = fs.readFileSync(
      path.resolve(__dirname, "../src/bootstrapStyleSystem.ts"),
      "utf8",
    );
    const cardSrc = fs.readFileSync(
      path.resolve(__dirname, "../src/features/debug/DevStylePackToggleCard.tsx"),
      "utf8",
    );
    expect(bridgeSrc).toMatch(/export (?:async )?function setDevStylePacksEnabled[\s\S]*?if\s*\(\s*!__MIO_DEV_STYLE_PACKS__\s*\)\s*return (?:Promise\.resolve\(false\)|false);/);
    expect(bootstrapSrc).toMatch(/if\s*\(\s*__MIO_DEV_STYLE_PACKS__\s*\)/);
    expect(cardSrc).toMatch(/export function DevStylePackToggleCard\(\)\s*\{\s*if\s*\(\s*!__MIO_DEV_STYLE_PACKS__\s*\)\s*return null;/);
  });
});
