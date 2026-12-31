import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import {
  checkNoForbiddenPackageDeps,
  findAllPacksSelfSupplyLeaks,
  findDesktopStyleSocketLeaks,
  findForbiddenLegacyFilesOnDisk,
  findWave6L2aPurgeAndLockLeaks,
  runDesktopGates,
  scanStylePurityForFile,
} from "../scripts/check-gates.mjs";
import {
  APP_ICON_KEYS,
  AppIcons,
  buildStyleKitCssRule,
  getAllStylePacks,
  isStylePackId,
  registerStylePack,
  REQUIRED_STYLE_PACK_COMMON_PIN_KEYS,
  REQUIRED_STYLE_PACK_CSS_PIN_KEYS,
  REQUIRED_STYLE_PACK_MODE_PIN_KEYS,
  resolveStylePack,
  setDevStylePacksEnabled,
  StylePackValidationError,
  validateStylePackDefinition,
  type StylePack,
} from "@/designsystem";

const DESKTOP_ROOT = path.resolve(__dirname, "..");
const SRC_ROOT = path.join(DESKTOP_ROOT, "src");
const DS_ROOT = path.join(SRC_ROOT, "designsystem");

function parseCompiledKitModePins(
  css: string,
  kitId: string,
  mode: "light" | "dark",
): Map<string, string> {
  const cleaned = css.replace(/\/\*[\s\S]*?\*\//g, "");
  const out = new Map<string, string>();
  const baseSel = `:root[data-style-kit="${kitId}"]`;
  const modeSel = `:root[data-style-kit="${kitId}"][data-mode="${mode}"]`;

  for (const match of cleaned.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const sel = match[1].trim();
    if (sel !== baseSel && sel !== modeSel) continue;
    for (const decl of match[2].matchAll(/(--mio-[a-z0-9-]+)\s*:\s*([^;]+);/g)) {
      out.set(decl[1], decl[2].trim());
    }
  }
  return out;
}

describe("Wave 6 Desktop L2A 物理清零、121 引脚自主化与编译期非可选强锁 (T7 / T8 / T9)", () => {
  afterEach(async () => {
    await setDevStylePacksEnabled(false);
  });

  it("T7: 11 份退役 L2A 文件已物理删除、lucide-react 彻底退场、APP_ICON_KEYS 精确 106 键且 10 处生产调用点零 ?? Default*", () => {
    const retiredPaths = [
      "designsystem/core/defaults",
      "designsystem/icons/MioActionVectors.tsx",
      "designsystem/icons/MioSettingsVectors.tsx",
      "designsystem/icons/MioToolVectors.tsx",
      "designsystem/icons/MioVectors.tsx",
      "designsystem/components/iconButtonBase.tsx",
    ];
    for (const rel of retiredPaths) {
      expect(fs.existsSync(path.join(SRC_ROOT, rel)), `退役路径仍存在: ${rel}`).toBe(false);
    }

    const pkgJson = JSON.parse(
      fs.readFileSync(path.join(DESKTOP_ROOT, "package.json"), "utf8"),
    ) as { dependencies?: Record<string, string>; devDependencies?: Record<string, string> };
    expect(pkgJson.dependencies?.["lucide-react"]).toBeUndefined();
    expect(pkgJson.devDependencies?.["lucide-react"]).toBeUndefined();

    const viteConfigSrc = fs.readFileSync(path.join(DESKTOP_ROOT, "vite.config.ts"), "utf8");
    expect(viteConfigSrc).not.toContain("lucide-react");

    expect(APP_ICON_KEYS).toHaveLength(106);
    expect(new Set(APP_ICON_KEYS).size).toBe(106);
    expect(APP_ICON_KEYS).toContain("ToolWebFetch");
    for (const retiredIcon of ["ToolVercel", "ToolMoegirl", "ToolHanime", "ToolWebGrab"]) {
      expect(APP_ICON_KEYS).not.toContain(retiredIcon);
    }
    expect(Object.keys(AppIcons)).toEqual([...APP_ICON_KEYS]);

    const appIconsSrc = fs.readFileSync(path.join(DS_ROOT, "icons/AppIcons.tsx"), "utf8");
    expect(appIconsSrc).not.toContain("DEFAULT_APP_ICONS");
    expect(appIconsSrc).not.toContain("lucide-react");

    const compilerSrc = fs.readFileSync(
      path.join(DS_ROOT, "core/styleKitCssCompiler.ts"),
      "utf8",
    );
    expect(compilerSrc).not.toContain("NEUTRAL_COMMON_CONTROL_PINS");
    expect(compilerSrc).not.toContain("NEUTRAL_LIGHT_MODE_PINS");
    expect(compilerSrc).not.toContain("NEUTRAL_DARK_MODE_PINS");
    expect(compilerSrc).not.toContain("getNeutralPreviewShadowPins");

    const callers = [
      "shell/ShellFrameHost.tsx",
      "shell/AuthLockGate.tsx",
      "shell/useShellFrameModel.ts",
      "features/chat/composer/ComposerBar.tsx",
      "features/chat/process/TurnProcessStepRow.tsx",
      "features/chat/sidebar/ChatSidebar.tsx",
      "features/chat/timeline/AssistantBatchCards.tsx",
      "features/chat/timeline/MessageBubble.tsx",
      "features/chat/timeline/TurnProcessPill.tsx",
      "features/chat/timeline/UserMessageBubble.tsx",
    ];
    for (const rel of callers) {
      const src = fs.readFileSync(path.join(SRC_ROOT, rel), "utf8");
      expect(src, `${rel} 不得残留 Default* 壳体/舞台回退`).not.toMatch(
        /\bDefault(?:DesktopShell|MobileShell|LockscreenShell|ChatMessageFrame|ChatComposerChrome|ChatSidebarFrame|ChatTurnProcessChrome)\b/,
      );
    }
  });

  it("T8: 全 6 套风格包明/暗双态编译覆盖全部 121 条 CSS 引脚且零 NEUTRAL_* 兜底；缺任一引脚或整表必 Fail-Closed 抛错", async () => {
    expect(REQUIRED_STYLE_PACK_COMMON_PIN_KEYS).toHaveLength(94);
    expect(REQUIRED_STYLE_PACK_MODE_PIN_KEYS).toHaveLength(27);
    expect(REQUIRED_STYLE_PACK_CSS_PIN_KEYS).toHaveLength(121);

    await setDevStylePacksEnabled(true);
    const packs = getAllStylePacks();
    expect(packs).toHaveLength(6);

    for (const pack of packs) {
      expect(validateStylePackDefinition(pack), `${pack.id} 定义校验失败`).toEqual([]);
      const css = buildStyleKitCssRule(pack);
      for (const mode of ["light", "dark"] as const) {
        const compiled = parseCompiledKitModePins(css, pack.id, mode);
        for (const pin of REQUIRED_STYLE_PACK_CSS_PIN_KEYS) {
          const val = compiled.get(pin);
          expect(val, `${pack.id}[${mode}] 缺失必填引脚 ${pin}`).toBeTruthy();
        }
      }
    }

    const fluid = resolveStylePack("mio_fluid");

    // 1. 删除 1 条通用引脚（controlPins）导致明暗均缺失 -> Fail-Closed
    const { "--mio-btn-primary-bg": _rmCommon, ...missingCommon } = fluid.controlPins as Record<
      string,
      string
    >;
    const badCommonPack: StylePack = {
      ...fluid,
      id: "w6_missing_common_pin",
      controlPins: missingCommon,
    };
    const commonIssues = validateStylePackDefinition(badCommonPack);
    expect(
      commonIssues.some(
        (i) => i.code === "MISSING_PIN" && i.path === "lightPins.--mio-btn-primary-bg",
      ),
    ).toBe(true);
    expect(
      commonIssues.some(
        (i) => i.code === "MISSING_PIN" && i.path === "darkPins.--mio-btn-primary-bg",
      ),
    ).toBe(true);
    expect(() => buildStyleKitCssRule(badCommonPack)).toThrow(StylePackValidationError);
    expect(() => registerStylePack(badCommonPack)).toThrow(StylePackValidationError);
    expect(isStylePackId(badCommonPack.id)).toBe(false);

    // 2. 删除 1 条暗态模式引脚（darkPins） -> Fail-Closed
    const { "--mio-shadow-card": _rmDark, ...missingDark } = fluid.darkPins as Record<
      string,
      string
    >;
    const badDarkPack: StylePack = {
      ...fluid,
      id: "w6_missing_dark_pin",
      darkPins: missingDark,
    };
    const darkIssues = validateStylePackDefinition(badDarkPack);
    expect(
      darkIssues.some((i) => i.code === "MISSING_PIN" && i.path === "darkPins.--mio-shadow-card"),
    ).toBe(true);
    expect(() => buildStyleKitCssRule(badDarkPack)).toThrow(StylePackValidationError);
    expect(() => registerStylePack(badDarkPack)).toThrow(StylePackValidationError);

    // 3. 整表为 undefined -> MISSING_FIELD Fail-Closed
    for (const pinField of ["controlPins", "lightPins", "darkPins"] as const) {
      const badMapPack = {
        ...fluid,
        id: `w6_undef_${pinField}`,
        [pinField]: undefined,
      } as unknown as StylePack;
      const issues = validateStylePackDefinition(badMapPack);
      expect(issues.some((i) => i.code === "MISSING_FIELD" && i.path === pinField)).toBe(true);
      expect(() => registerStylePack(badMapPack)).toThrow(StylePackValidationError);
    }
  });

  it("T9: validateStylePackRenderers 全 5 槽（controls/composites/chrome/chatStage/iconPack）强制必填且缺任一键必 Fail-Closed", () => {
    const fluid = resolveStylePack("mio_fluid");

    const { Button: _b, ...missingControl } = fluid.controls;
    const { Popover: _p, ...missingComposite } = fluid.composites;
    const { WindowControls: _w, ...missingChrome } = fluid.chrome;
    const { MessageFrame: _m, ...missingStage } = fluid.chatStage;
    const { Send: _s, ...missingIcon } = fluid.iconPack;

    const cases: Array<{
      id: string;
      patch: Record<string, unknown>;
      expectedPath: string;
      expectedCode: string;
    }> = [
      { id: "w6_undef_controls", patch: { controls: undefined }, expectedPath: "controls", expectedCode: "MISSING_FIELD" },
      { id: "w6_miss_ctrl_btn", patch: { controls: missingControl }, expectedPath: "controls.Button", expectedCode: "MISSING_RENDERER" },
      { id: "w6_undef_composites", patch: { composites: undefined }, expectedPath: "composites", expectedCode: "MISSING_FIELD" },
      { id: "w6_miss_comp_pop", patch: { composites: missingComposite }, expectedPath: "composites.Popover", expectedCode: "MISSING_RENDERER" },
      { id: "w6_undef_chrome", patch: { chrome: undefined }, expectedPath: "chrome", expectedCode: "MISSING_FIELD" },
      { id: "w6_miss_chrome_wc", patch: { chrome: missingChrome }, expectedPath: "chrome.WindowControls", expectedCode: "MISSING_RENDERER" },
      { id: "w6_undef_stage", patch: { chatStage: undefined }, expectedPath: "chatStage", expectedCode: "MISSING_FIELD" },
      { id: "w6_miss_stage_mf", patch: { chatStage: missingStage }, expectedPath: "chatStage.MessageFrame", expectedCode: "MISSING_RENDERER" },
      { id: "w6_undef_icons", patch: { iconPack: undefined }, expectedPath: "iconPack", expectedCode: "MISSING_FIELD" },
      { id: "w6_miss_icon_send", patch: { iconPack: missingIcon }, expectedPath: "iconPack.Send", expectedCode: "MISSING_RENDERER" },
    ];

    for (const tc of cases) {
      const badPack = { ...fluid, id: tc.id, ...tc.patch } as unknown as StylePack;
      const issues = validateStylePackDefinition(badPack);
      expect(
        issues.some((i) => i.path === tc.expectedPath && i.code === tc.expectedCode),
        `${tc.id} expected ${tc.expectedCode}@${tc.expectedPath}, got ${JSON.stringify(issues)}`,
      ).toBe(true);
      expect(() => registerStylePack(badPack)).toThrow(StylePackValidationError);
      expect(isStylePackId(tc.id)).toBe(false);
    }
  });

  it("T12 (G-W6-5..G-W6-8): 退役文件/符号/lucide-react/Default* 复辟、StylePack 放宽 ?/Partial<、与单引脚删除均必 Fail-Closed，实仓全门禁 0 泄漏", () => {
    const withTempRoot = (fn: (root: string, tmpSrc: string) => void) => {
      const root = fs.mkdtempSync(path.join(os.tmpdir(), "mio-w6-t12-"));
      const tmpSrc = path.join(root, "src");
      fs.mkdirSync(tmpSrc, { recursive: true });
      try {
        fn(root, tmpSrc);
      } finally {
        fs.rmSync(root, { recursive: true, force: true });
      }
    };

    const copyFiles = (dstSrc: string, rels: string[]) => {
      for (const rel of rels) {
        const dst = path.join(dstSrc, rel);
        fs.mkdirSync(path.dirname(dst), { recursive: true });
        fs.copyFileSync(path.join(SRC_ROOT, rel), dst);
      }
    };

    // 1) G-W6-5 & G-W6-6：磁盘复辟退役目录/文件、退役符号、lucide-react（含 icons/ 与 package.json）与收紧后的裸按钮/输入框
    withTempRoot((root, tmpSrc) => {
      const resurrectedFiles = [
        "designsystem/core/defaults/DefaultDesktopShell.tsx",
        "designsystem/icons/MioVectors.tsx",
        "designsystem/icons/MioActionVectors.tsx",
        "designsystem/components/iconButtonBase.tsx",
      ];
      for (const rel of resurrectedFiles) {
        const full = path.join(tmpSrc, rel);
        fs.mkdirSync(path.dirname(full), { recursive: true });
        fs.writeFileSync(full, "export const Resurrected = () => null;\n", "utf8");
      }
      const diskHits = findForbiddenLegacyFilesOnDisk(tmpSrc);
      expect(diskHits.some((h) => h.includes("designsystem/core/defaults"))).toBe(true);
      expect(diskHits.some((h) => h.includes("MioVectors.tsx"))).toBe(true);
      expect(diskHits.some((h) => h.includes("MioActionVectors.tsx"))).toBe(true);
      expect(diskHits.some((h) => h.includes("iconButtonBase.tsx"))).toBe(true);

      const pkgPath = path.join(root, "package.json");
      fs.writeFileSync(
        pkgPath,
        JSON.stringify({ dependencies: { "lucide-react": "^0.500.0" } }),
        "utf8",
      );
      expect(
        checkNoForbiddenPackageDeps(pkgPath).some((h) => h.includes("lucide-react")),
      ).toBe(true);

      const badIconFile = path.join(tmpSrc, "designsystem/icons/SneakyLucide.tsx");
      fs.writeFileSync(badIconFile, 'import { Send } from "lucide-react"; export const S = Send;\n', "utf8");

      const report = runDesktopGates({
        srcDir: tmpSrc,
        baselineFilePath: path.join(root, "no-baseline.json"),
        packageJsonPath: pkgPath,
      });
      expect(report.ok).toBe(false);
      expect(report.results.iconLeaks.some((h) => h.includes("SneakyLucide.tsx"))).toBe(true);
      expect(report.results.iconLeaks.some((h) => h.includes("package.json"))).toBe(true);
      expect(report.results.styleSocketLeaks.some((h) => h.includes("designsystem/core/defaults"))).toBe(true);
    });

    for (const sym of [
      "NEUTRAL_COMMON_CONTROL_PINS",
      "NEUTRAL_LIGHT_MODE_PINS",
      "NEUTRAL_DARK_MODE_PINS",
      "getNeutralPreviewShadowPins",
      "DEFAULT_APP_ICONS",
      "WindowControlsCluster",
      "DefaultDesktopShell",
      "DefaultMobileShell",
      "DefaultLockscreenShell",
      "DefaultChatMessageFrame",
      "DefaultChatComposerChrome",
      "DefaultChatSidebarFrame",
      "DefaultChatTurnProcessChrome",
      "buildButtonClass",
    ]) {
      expect(
        findDesktopStyleSocketLeaks("designsystem/core/Sneaky.ts", `export const x = ${sym};`).length,
        `G-W6-5 漏拦退役符号 ${sym}`,
      ).toBeGreaterThan(0);
    }

    expect(
      scanStylePurityForFile(
        "designsystem/components/ChoiceChip.tsx",
        "export const C = () => <button type=\"button\">x</button>;",
      ).some((h) => h.includes("[raw-button]")),
    ).toBe(true);
    expect(
      scanStylePurityForFile(
        "designsystem/components/buttonBase.tsx",
        "export const NativeButton = () => <button type=\"button\">x</button>;",
      ),
    ).toEqual([]);

    // 2) G-W6-8 (Gate #31)：AST 编译期强锁 — 给 StylePack/4 槽加 ? 或给 StylePackIconPack 加 Partial< 或复辟中性引脚/DEFAULT_APP_ICONS 必红
    expect(findWave6L2aPurgeAndLockLeaks(SRC_ROOT)).toEqual([]);

    const gate31BaseFiles = [
      "designsystem/core/stylePack.ts",
      "designsystem/core/stylePackComposites.ts",
      "designsystem/core/styleKitCssCompiler.ts",
      "designsystem/icons/AppIcons.tsx",
    ];
    const gate31Mutations: Array<{
      rel: string;
      mutate: (s: string) => string;
      expectSub: string;
    }> = [
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) => s.replace("readonly controls: StylePackControls;", "readonly controls?: StylePackControls;"),
        expectSub: "StylePack.controls must not be optional",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) => s.replace("readonly controlPins: CssPinMap;", "readonly controlPins?: CssPinMap;"),
        expectSub: "StylePack.controlPins must not be optional",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) => s.replace("readonly Button: ComponentType<ButtonProps>;", "readonly Button?: ComponentType<ButtonProps>;"),
        expectSub: "StylePackControls.Button must not be optional",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) => s.replace("readonly DesktopShell: ComponentType<ShellFrameModel>;", "readonly DesktopShell?: ComponentType<ShellFrameModel>;"),
        expectSub: "StylePackChrome.DesktopShell must not be optional",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) => s.replace("readonly MessageFrame: ComponentType<ChatMessageFrameProps>;", "readonly MessageFrame?: ComponentType<ChatMessageFrameProps>;"),
        expectSub: "StylePackChatStage.MessageFrame must not be optional",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) =>
          s.replace(
            "Record<AppIconKey, ComponentType<AppIconSlotProps>>",
            "Partial<Record<AppIconKey, ComponentType<AppIconSlotProps>>>",
          ),
        expectSub: "StylePackIconPack must not use Partial<>",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) =>
          s.replace(
            "Record<AppIconKey, ComponentType<AppIconSlotProps>>",
            "{ [K in AppIconKey]?: ComponentType<AppIconSlotProps> }",
          ),
        expectSub: "StylePackIconPack must not use Partial<>",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) =>
          s.replace(
            "readonly controls: StylePackControls;",
            'readonly controls: Pick<StylePackControls, "Button">;',
          ),
        expectSub: "StylePack.controls must not allow undefined/null/Partial/Pick/Omit",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) =>
          s.replace(
            "readonly controls: StylePackControls;",
            'readonly controls: Omit<StylePackControls, "Slider">;',
          ),
        expectSub: "StylePack.controls must not allow undefined/null/Partial/Pick/Omit",
      },
      {
        rel: "designsystem/core/stylePack.ts",
        mutate: (s) =>
          s.replace(
            "Record<AppIconKey, ComponentType<AppIconSlotProps>>",
            "Record<string, ComponentType<AppIconSlotProps>>",
          ),
        expectSub: "StylePackIconPack must explicitly bind AppIconKey",
      },
      {
        rel: "designsystem/core/stylePackComposites.ts",
        mutate: (s) => s.replace("readonly Popover: ComponentType<PopoverProps>;", "readonly Popover?: ComponentType<PopoverProps>;"),
        expectSub: "StylePackComposites.Popover must not be optional",
      },
      {
        rel: "designsystem/core/styleKitCssCompiler.ts",
        mutate: (s) => `${s}\nconst NEUTRAL_COMMON_CONTROL_PINS = {};\nvoid NEUTRAL_COMMON_CONTROL_PINS;\n`,
        expectSub: "NEUTRAL_COMMON_CONTROL_PINS",
      },
      {
        rel: "designsystem/icons/AppIcons.tsx",
        mutate: (s) => `${s}\nexport const DEFAULT_APP_ICONS = {};\n`,
        expectSub: "DEFAULT_APP_ICONS",
      },
    ];

    for (const mut of gate31Mutations) {
      withTempRoot((_root, tmpSrc) => {
        copyFiles(tmpSrc, gate31BaseFiles);
        const target = path.join(tmpSrc, mut.rel);
        const orig = fs.readFileSync(target, "utf8");
        const next = mut.mutate(orig);
        expect(next, `Gate #31 mutation did not modify ${mut.rel}`).not.toBe(orig);
        fs.writeFileSync(target, next, "utf8");
        const leaks = findWave6L2aPurgeAndLockLeaks(tmpSrc);
        expect(
          leaks.some((h) => h.includes(mut.expectSub)),
          `Gate #31 missed ${mut.expectSub}; got: ${leaks.join("; ")}`,
        ).toBe(true);
      });
    }

    // 3) G-W6-7 (Gate #30)：从 fluidPins.ts 删除 1 条暗态引脚必 Fail-Closed
    withTempRoot((_root, tmpSrc) => {
      copyFiles(tmpSrc, [
        "designsystem/core/stylePack.ts",
        "designsystem/core/stylePackComposites.ts",
        "designsystem/icons/appIconKeys.ts",
        "designsystem/icons/AppIcons.tsx",
      ]);
      const copyTree = (src: string, dst: string) => {
        fs.mkdirSync(dst, { recursive: true });
        for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
          const s = path.join(src, entry.name);
          const d = path.join(dst, entry.name);
          if (entry.isDirectory()) {
            if (entry.name !== "__tests__") copyTree(s, d);
          } else {
            fs.copyFileSync(s, d);
          }
        }
      };
      copyTree(path.join(DS_ROOT, "packs"), path.join(tmpSrc, "designsystem/packs"));
      const fluidPinsPath = path.join(tmpSrc, "designsystem/packs/fluid/fluidPins.ts");
      const origPins = fs.readFileSync(fluidPinsPath, "utf8");
      const lastShadowIdx = origPins.lastIndexOf('"--mio-shadow-card"');
      expect(lastShadowIdx).toBeGreaterThan(0);
      const mutatedPins =
        origPins.slice(0, lastShadowIdx) + origPins.slice(origPins.indexOf("\n", lastShadowIdx) + 1);
      fs.writeFileSync(fluidPinsPath, mutatedPins, "utf8");

      const gate30Leaks = findAllPacksSelfSupplyLeaks(tmpSrc);
      expect(gate30Leaks.some((h) => h.includes("fluid dark CSS pins(121)"))).toBe(true);
    });

    // 4) 实仓真入口全量门禁必须严格 0 泄漏通过
    const live = runDesktopGates();
    expect(live.ok, JSON.stringify(live.results)).toBe(true);
    for (const [k, v] of Object.entries(live.results)) {
      expect(v, `live gate ${k} has leaks`).toEqual([]);
    }
  }, 60_000);
});
