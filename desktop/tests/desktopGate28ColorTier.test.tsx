import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
import * as gates from "../scripts/check-gates.mjs";

const desktopRoot = path.resolve(__dirname, "..");
const srcRoot = path.join(desktopRoot, "src");

type GateExports = typeof gates & {
  findColorAndStyleTierLeaks?: (rel: string, rawText: string) => string[];
  runDesktopGates?: (options?: {
    srcDir?: string;
    baselineFilePath?: string;
  }) => {
    ok: boolean;
    results: Record<string, string[]>;
  };
};

const gateApi = gates as GateExports;

function withTempWorkspace(
  setup: (dirs: { root: string; srcDir: string; baselineFile: string }) => void,
  fn: (dirs: { root: string; srcDir: string; baselineFile: string }) => void,
) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "mio-gates-tg04-"));
  const srcDir = path.join(root, "src");
  const baselineFile = path.join(root, "style-pack-baseline.json");
  fs.mkdirSync(srcDir, { recursive: true });
  try {
    setup({ root, srcDir, baselineFile });
    fn({ root, srcDir, baselineFile });
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
}

describe("T-G04 (Gate #28a/28b/28c & Gate #9/#12 收紧): 三层色彩/风格包无环隔离与零静默兜底", () => {
  it("T-G04 (Gate #28a/28b/28c & Gate #9/#12 收紧)：三层导入方向、相对路径穿透、getColorSource/Facade 白名单与全仓非 packs CSS 零静默兜底正反例", () => {
    expect(typeof gateApi.findColorAndStyleTierLeaks).toBe("function");

    // ─── 负向用例（删掉任一子规则必红） ───
    const forbiddenTierCases: Array<[string, string, string]> = [
      // 28a：业务层穿透 color/、packs/、core/、components/、icons/（含别名、相对路径与 import() 类型节点）
      [
        "features/chat/BadColorImport.tsx",
        'import { THEME_PRESETS } from "@/designsystem/color/presets"; export const x = THEME_PRESETS;',
        "features/chat 穿透导入 @/designsystem/color/presets",
      ],
      [
        "features/chat/BadPackImport.tsx",
        'import { fluidPack } from "@/designsystem/packs/fluid"; export const x = fluidPack;',
        "features/chat 穿透导入 @/designsystem/packs/fluid",
      ],
      [
        "features/chat/BadRelImport.tsx",
        'import { fluidPack } from "../../designsystem/packs/fluid"; export const x = fluidPack;',
        "features/chat 相对路径穿透导入 packs/fluid",
      ],
      [
        "features/chat/BadRelCoreImport.tsx",
        'import { getColorSource } from "../../designsystem/core/colorCatalog"; export const x = getColorSource;',
        "features/chat 相对路径穿透导入 ../../designsystem/core/colorCatalog",
      ],
      [
        "shell/BadRelCompImport.tsx",
        'import { Button } from "../designsystem/components/Button"; export const x = Button;',
        "shell 相对路径穿透导入 ../designsystem/components/Button",
      ],
      [
        "features/chat/BadImportTypeNode.tsx",
        'export type Leaked = import("../../designsystem/core/colorCatalog").ColorSource;',
        "features/chat 通过 import() 类型节点穿透 core/colorCatalog",
      ],
      // 28a：core/ 禁引 color/ 或 packs/（含动态 import("../packs/dev") 与 import() 类型节点，无任何特例）
      [
        "designsystem/core/BadCoreToPack.ts",
        'import { fluidPack } from "../packs/fluid"; export const p = fluidPack;',
        "core 导入 ../packs/fluid",
      ],
      [
        "designsystem/core/devStylePackBridge.ts",
        'export const load = () => import("../packs/dev");',
        "core/devStylePackBridge.ts 动态导入 ../packs/dev（I3 撤除特例后必拦）",
      ],
      [
        "designsystem/core/BadCoreToColor.ts",
        'import { THEME_PRESETS } from "../color/presets"; export const p = THEME_PRESETS;',
        "core 导入 ../color/presets",
      ],
      [
        "designsystem/core/BadCoreTypeToColor.ts",
        'import type { MioPalette } from "../color/presets"; export type P = MioPalette;',
        "core import type ../color/presets",
      ],
      [
        "designsystem/core/BadCoreImportTypeNode.ts",
        'export type P = import("../color/presets").MioPalette;',
        "core 通过 import() 类型节点引用 ../color/presets",
      ],
      // 28a：components/ 与 index.ts 禁引 color/ 或 packs/
      [
        "designsystem/components/BadCompToColor.tsx",
        'import { THEME_PRESETS } from "../color/presets"; export const x = THEME_PRESETS;',
        "components 导入 ../color/presets",
      ],
      [
        "designsystem/components/BadCompToPack.tsx",
        'import { fluidPack } from "../packs/fluid"; export const x = fluidPack;',
        "components 导入 ../packs/fluid",
      ],
      [
        "designsystem/index.ts",
        'export { fluidPack } from "./packs/fluid";',
        "designsystem/index.ts 重导出 packs/fluid",
      ],
      [
        "designsystem/index.ts",
        'export { THEME_PRESETS } from "./color/presets";',
        "designsystem/index.ts 重导出 color/presets",
      ],
      // 28a：packs/ 禁引 color/（含 import type 与 import() 类型节点）
      [
        "designsystem/packs/fluid/BadPackToColor.ts",
        'import { THEME_PRESETS } from "../../color/presets"; export const x = THEME_PRESETS;',
        "packs/fluid 导入 ../../color/presets",
      ],
      [
        "designsystem/packs/fluid/BadPackTypeToColor.ts",
        'import type { MioPalette } from "../../color/presets"; export type X = MioPalette;',
        "packs/fluid import type ../../color/presets",
      ],
      [
        "designsystem/packs/fluid/BadPackImportTypeNode.ts",
        'export type X = import("../../color/presets").MioPalette;',
        "packs/fluid 通过 import() 类型节点引用 ../../color/presets",
      ],
      // 28a：color/ 禁运行时导入 core/ 与任何导入 packs/
      [
        "designsystem/color/presets.ts",
        'import { applyResolvedStylePackToDocument } from "../core/stylePackApplier"; export const f = applyResolvedStylePackToDocument;',
        "color/presets.ts 运行时导入 ../core/stylePackApplier",
      ],
      [
        "designsystem/color/presets.ts",
        'export const f = () => import("../core/stylePackApplier");',
        "color/presets.ts 动态导入 ../core/stylePackApplier",
      ],
      [
        "designsystem/color/presets.ts",
        'import type { fluidPack } from "../packs/fluid"; export type T = typeof fluidPack;',
        "color/presets.ts 导入 ../packs/fluid",
      ],
      // 28b：getColorCatalogFacade / getColorSource / setRegisteredColorSystem 非白名单访问
      [
        "features/chat/BadCatalogDirect.tsx",
        'import { getColorCatalogFacade } from "@/designsystem"; export const f = () => getColorCatalogFacade();',
        "features/chat 直接调用 getColorCatalogFacade",
      ],
      [
        "features/chat/BadCatalogAlias.tsx",
        'import { getColorCatalogFacade as getCat } from "@/designsystem"; export const f = () => getCat();',
        "features/chat 别名导入 getColorCatalogFacade",
      ],
      [
        "features/chat/BadCatalogNs.tsx",
        'import * as ds from "@/designsystem"; export const f = () => ds.getColorCatalogFacade();',
        "features/chat 命名空间访问 ds.getColorCatalogFacade",
      ],
      [
        "features/chat/BadCatalogBracket.tsx",
        'import * as ds from "@/designsystem"; export const f = () => ds["getColorCatalog" + "Facade"]();',
        "features/chat 字符串拼接括号访问 getColorCatalogFacade",
      ],
      [
        "shell/BadShellCatalog.tsx",
        'import { getColorCatalogFacade } from "@/designsystem"; export const c = getColorCatalogFacade();',
        "shell/ 调用 getColorCatalogFacade",
      ],
      [
        "designsystem/index.ts",
        'export { getColorSource } from "./core/colorCatalog";',
        "designsystem/index.ts 公开重导出 getColorSource",
      ],
      [
        "features/settings/PreferenceColorCard.tsx",
        'import { getColorSource } from "@/designsystem"; export const s = getColorSource();',
        "settings 调用 getColorSource（仅限 designsystem/core/）",
      ],
      [
        "features/chat/BadSetColorSystem.tsx",
        'import * as ds from "@/designsystem"; export const f = () => ds.setRegisteredColorSystem();',
        "features/chat 调用 setRegisteredColorSystem",
      ],
      // 28c：tokens.css + 全仓非 packs/ CSS 禁静态兜底与 var(--mio-*, fallback) 回退
      [
        "designsystem/core/styles/tokens.css",
        ":root { --mio-bg: #faf9f5; }",
        "tokens.css 写入 --mio-bg 静态底色",
      ],
      [
        "designsystem/core/styles/tokens.css",
        ":root { --mio-flow-active: #2563eb; }",
        "tokens.css 写入 --mio-flow-active 静态流色",
      ],
      [
        "designsystem/core/styles/tokens.css",
        ":root { --mio-radius-md: 12px; }",
        "tokens.css 写入 --mio-radius-md 风格默认几何",
      ],
      [
        "designsystem/core/styles/tokens.css",
        ':root:where([data-mode="dark"]) { --mio-z-content: 10; }',
        'tokens.css 写入 [data-mode="dark"] 块',
      ],
      [
        "designsystem/core/styles/tokens.css",
        ":root { --mio-touch-min: #ffffff; }",
        "tokens.css 夹带十六进制色值",
      ],
      [
        "designsystem/core/styles/base.css",
        ":root { --mio-bg: #faf9f5; }",
        "base.css 偷渡 --mio-bg 声明",
      ],
      [
        "designsystem/core/styles/base.css",
        ":root { --mio-motion-fast: 0ms; }",
        "base.css 在非 [data-motion-mode=instant] 块声明 --mio-motion-fast",
      ],
      [
        "designsystem/core/styles/surfaces.css",
        ".mio-slot-card { background: var(--mio-slot-card-bg, #ffffff); }",
        "surfaces.css 使用 var(--mio-slot-card-bg, ...) 静态回退",
      ],
      [
        "designsystem/core/styles/surfaces.css",
        ".mio-ink-heading { color: var(--mio-ink-heading-color, #262624); }",
        "surfaces.css 使用 var(--mio-ink-heading-color, ...) 静态回退",
      ],
      [
        "designsystem/core/styles/surfaces.css",
        ".mio-bg-canvas { background: var(--mio-canvas-bg, var(--mio-bg)); }",
        "surfaces.css 使用 var(--mio-canvas-bg, ...) 回退",
      ],
      [
        "designsystem/core/styles/fallback.css",
        ":root { --mio-bg: #faf9f5; --mio-accent: #c96442; }",
        "非 packs 新建 fallback.css 偷渡 --mio-* 声明",
      ],
      [
        "features/chat/BadAliasDotColor.tsx",
        'import { THEME_PRESETS } from "@/./designsystem/color/presets"; export const x = THEME_PRESETS;',
        "features/chat 通过 @/./designsystem/color/presets 绕过规范化",
      ],
      [
        "features/chat/BadAliasDotDotPack.tsx",
        'import { fluidPack } from "@/store/../designsystem/packs/fluid"; export const x = fluidPack;',
        "features/chat 通过 @/store/../designsystem/packs/fluid 绕过规范化",
      ],
      [
        "features/chat/BadRelAssetsImport.tsx",
        'import { resolveFaviconUrl } from "../../designsystem/assets/assetRegistry"; export const x = resolveFaviconUrl;',
        "features/chat 相对路径穿透 ../../designsystem/assets/assetRegistry",
      ],
      [
        "designsystem/core/BadCoreAliasDotDotPack.ts",
        'import { fluidPack } from "@/designsystem/core/../packs/fluid"; export const p = fluidPack;',
        "core 通过 @/designsystem/core/../packs/fluid 绕过规范化",
      ],
      [
        "designsystem/packs/fluid/BadPackAliasDotDotColor.ts",
        'import { THEME_PRESETS } from "@/designsystem/packs/../color/presets"; export const x = THEME_PRESETS;',
        "packs 通过 @/designsystem/packs/../color/presets 绕过规范化",
      ],
      [
        "features/chat/BadComputedDestructure.tsx",
        'import * as ds from "@/designsystem"; const { ["getColorCatalogFacade"]: f } = ds; const { ["getColorCatalog" + "Facade"]: g } = ds; export const x = [f, g];',
        "features/chat 通过计算属性解构绕过 Gate #28b",
      ],
      [
        "designsystem/core/styles/overlays.css",
        ".mio-modal-backdrop { background: var(--mio-scrim, rgba(0, 0, 0, 0.5)); }",
        "overlays.css 使用 var(--mio-scrim, ...) 静态回退",
      ],
      [
        "designsystem/core/styles/controlSockets.css",
        ".mio-btn-primary { background: var(--mio-btn-primary-bg, #C96442); border-color: var(--mio-hairline, #e5e1d6); }",
        "controlSockets.css 使用 var(--mio-btn-primary-bg / --mio-hairline, ...) 静态回退",
      ],
      [
        "features/tools/BadInlineCssFallback.tsx",
        'export const css = "--mio-surface-2:var(--mio-surface-container,var(--mio-surface));";',
        "TSX 内联 CSS 字符串使用 var(--mio-surface-container, ...) 静态回退",
      ],
      [
        "shared/render/markdown.css",
        ".mio-md pre { background: var(--mio-surface-low, #f4f4f4); border-color: var(--mio-flow-active, #2563eb); }",
        "markdown.css 使用 var(--mio-surface-low / --mio-flow-active, ...) 静态回退",
      ],
      // T13：外部配色 JSON 解析器仅归属 L1 designsystem/color/，严禁在 core/、packs/ 或业务层复辟/定义/导入
      [
        "designsystem/core/externalStylePackValidator.ts",
        "export function validateExternalStylePackPayload(x: unknown) { return x; }",
        "T13: core/ 复辟 externalStylePackValidator.ts",
      ],
      [
        "designsystem/core/sneakyPresetImport.ts",
        "export function parseExternalColorPresetJson(raw: string) { return JSON.parse(raw); }",
        "T13: core/ 偷写 parseExternalColorPresetJson",
      ],
      [
        "designsystem/packs/fluid/sneakyPackImport.ts",
        'export const bad = (raw: string) => parseExternalColorPresetJson(raw);',
        "T13: packs/ 偷调 parseExternalColorPresetJson",
      ],
      [
        "features/settings/BadDirectCodecImport.tsx",
        'import { parseExternalColorPresetJson } from "@/designsystem/color/colorPresetJsonCodec"; export const f = parseExternalColorPresetJson;',
        "T13: settings 直接穿透导入 colorPresetJsonCodec",
      ],
      [
        "designsystem/core/renamedJsonLoader.ts",
        'export function decodeTheme(raw: string) { return JSON.parse(raw); }',
        "T13: core/ 改名函数直调 JSON.parse 绕过",
      ],
      [
        "designsystem/packs/fluid/renamedPackLoader.ts",
        'export const SCHEMA = "mio.color.preset.v1"; export const parse = (raw: string) => JSON.parse(raw);',
        "T13: packs/ 改名函数直调 JSON.parse 及引用 mio.color.preset.v1 绕过",
      ],
      [
        "features/settings/BadSchemaLiteral.tsx",
        'export const VERSION = "mio.color.preset.v1";',
        "T13: 业务层偷写 mio.color.preset.v1 协议字面量",
      ],
      // T12 (Wave 2): Pack 间零互引 + tokens.css 禁偷写已迁入 baselines 的变量
      [
        "designsystem/packs/m3e/BadCrossPack.ts",
        'import { fluidPack } from "../fluid"; export const leak = fluidPack;',
        "T12: packs/m3e/ 跨包导入 packs/fluid/",
      ],
      [
        "designsystem/packs/liquid_glass/BadCrossPackAlias.ts",
        'import { monolithPalette } from "@/designsystem/packs/neumorphism/monolithPalette"; export const x = monolithPalette;',
        "T12: packs/liquid_glass/ 通过别名跨包导入 packs/neumorphism/",
      ],
      [
        "designsystem/packs/dev/einkPalette.ts",
        'import type { LockedPackPaletteBundle } from "./brutalistPalette"; export type X = LockedPackPaletteBundle;',
        "T12: packs/dev/einkPalette.ts 跨包引用 ./brutalistPalette",
      ],
      [
        "designsystem/packs/dev/brutalist.tsx",
        'import { einkPack } from "./eink"; export const leak = einkPack;',
        "T12: packs/dev/brutalist.tsx 跨包引用 ./eink",
      ],
      [
        "designsystem/core/styles/tokens.css",
        ":root { --mio-touch-min: 44px; }",
        "T12: tokens.css 偷写已迁入 OS baselines 的 --mio-touch-min",
      ],
      [
        "designsystem/core/styles/tokens.css",
        ":root { --mio-viewport-edge-gap: 12px; }",
        "T12: tokens.css 偷写已迁入 OS baselines 的 --mio-viewport-edge-gap",
      ],
    ];

    for (const [rel, code, desc] of forbiddenTierCases) {
      expect(
        gateApi.findColorAndStyleTierLeaks!(rel, code).length,
        `Gate #28 漏拦负例 (${desc})`,
      ).toBeGreaterThan(0);
    }

    // ─── 正向防误报用例（全部必绿） ───
    const allowedTierCases: Array<[string, string, string]> = [
      [
        "bootstrapStyleSystem.ts",
        [
          'import { createDesktopColorCatalogFacade, createDesktopColorSource } from "@/designsystem/color/colorCatalogAdapter";',
          'import { bootstrapStyleSystem } from "@/designsystem/core/stylePackRegistry";',
          'import { fluidPack } from "@/designsystem/packs/fluid";',
          "export const init = () => bootstrapStyleSystem({ colorSource: createDesktopColorSource(), colorCatalog: createDesktopColorCatalogFacade(), primaryPackId: fluidPack.id, builtInPacks: [fluidPack] });",
        ].join("\n"),
        "bootstrapStyleSystem.ts 合法装配三层",
      ],
      [
        "features/settings/PreferenceColorCard.tsx",
        'import { getColorCatalogFacade } from "@/designsystem"; export const C = () => getColorCatalogFacade().presets();',
        "PreferenceColorCard.tsx 合法调用 getColorCatalogFacade",
      ],
      [
        "features/settings/PreferenceUiStyleCard.tsx",
        'import { getColorCatalogFacade } from "@/designsystem"; export const C = () => getColorCatalogFacade().presets();',
        "PreferenceUiStyleCard.tsx 合法调用 getColorCatalogFacade",
      ],
      [
        "store/themeStore.ts",
        'import { getColorCatalogFacade } from "@/designsystem"; export const C = () => getColorCatalogFacade().presets();',
        "themeStore.ts 合法调用 getColorCatalogFacade",
      ],
      [
        "designsystem/color/colorCatalogAdapter.ts",
        'import type { BaseColorInput } from "../core/colorCatalog"; export type T = BaseColorInput;',
        "color/ 合法 import type 引用 core/ 契约",
      ],
      [
        "features/chat/GoodCommentOnly.tsx",
        '// 严禁调用 getColorCatalogFacade()\nexport const label = "getColorCatalogFacade";',
        "注释或纯说明字符串不误报 getColorCatalogFacade",
      ],
      [
        "main.tsx",
        'import "@/designsystem/core/styles/index.css";\nimport "./bootstrapStyleSystem";\nexport const ok = true;',
        "main.tsx 合法副作用导入 core/styles/index.css",
      ],
    ];

    for (const [rel, code, desc] of allowedTierCases) {
      expect(
        gateApi.findColorAndStyleTierLeaks!(rel, code),
        `Gate #28 误杀正例 (${desc})`,
      ).toEqual([]);
    }

    // 真实 core/styles/tokens.css、base.css、surfaces.css、swatchDeck.css 均必须绿灯
    for (const cssRel of [
      "designsystem/core/styles/tokens.css",
      "designsystem/core/styles/base.css",
      "designsystem/core/styles/surfaces.css",
      "designsystem/core/styles/swatchDeck.css",
      "shared/render/markdown.css",
    ]) {
      const cssContent = fs.readFileSync(path.join(srcRoot, cssRel), "utf8");
      expect(
        gateApi.findColorAndStyleTierLeaks!(cssRel, cssContent),
        `合法 CSS ${cssRel} 不得被 Gate #28c 误杀`,
      ).toEqual([]);
    }

    // 端到端 runDesktopGates：Gate #9 收紧（core/ 禁硬编码 hex）+ Gate #12 放行 bootstrapStyleSystem.ts & main.tsx
    withTempWorkspace(
      ({ srcDir }) => {
        const coreDir = path.join(srcDir, "designsystem/core");
        fs.mkdirSync(coreDir, { recursive: true });
        fs.writeFileSync(
          path.join(coreDir, "BadCoreHex.ts"),
          'export const FALLBACK = "#C96442";\n',
          "utf8",
        );
      },
      ({ srcDir, baselineFile }) => {
        const report = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(report.ok).toBe(false);
        expect(report.results.hardcodedColorLeaks).toContain("designsystem/core/BadCoreHex.ts");
      },
    );

    withTempWorkspace(
      ({ srcDir }) => {
        fs.writeFileSync(
          path.join(srcDir, "main.tsx"),
          'import "@/designsystem/core/styles/index.css";\nimport "./bootstrapStyleSystem";\nexport const booted = true;\n',
          "utf8",
        );
        fs.writeFileSync(
          path.join(srcDir, "bootstrapStyleSystem.ts"),
          'import { x } from "@/designsystem/color/presets";\nimport { y } from "@/designsystem/core/stylePackRegistry";\nimport { z } from "@/designsystem/packs/fluid";\nexport const init = () => [x, y, z];\n',
          "utf8",
        );
      },
      ({ srcDir, baselineFile }) => {
        const report = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(report.ok).toBe(true);
        expect(report.results.dsBarrelLeaks).toEqual([]);
        expect(report.results.colorAndStyleTierLeaks).toEqual([]);
      },
    );

    // T12 (Wave 2): 21 表面槽与 7 baseline 变量零 Write-Only 门禁实仓必绿、死槽/死变量必红
    const zeroWriteOnlyFn = (gateApi as {
      findDesktopSurfaceAndBaselineZeroWriteOnlyLeaks?: (dir: string) => string[];
    }).findDesktopSurfaceAndBaselineZeroWriteOnlyLeaks;
    expect(typeof zeroWriteOnlyFn).toBe("function");
    expect(zeroWriteOnlyFn!(srcRoot)).toEqual([]);

    withTempWorkspace(
      ({ srcDir }) => {
        const engineDir = path.join(srcDir, "designsystem/core");
        fs.mkdirSync(engineDir, { recursive: true });
        fs.writeFileSync(
          path.join(engineDir, "surfaceEngine.ts"),
          fs.readFileSync(path.join(srcRoot, "designsystem/core/surfaceEngine.ts"), "utf8"),
          "utf8",
        );
        // 仅在注释或 packs 定义表(*Surface.ts/*Pins.ts)中假写消费必须依然判为死槽/死变量；真实包渲染器则计为合法消费
        const fakeFeat = path.join(srcDir, "features/chat");
        fs.mkdirSync(fakeFeat, { recursive: true });
        fs.writeFileSync(
          path.join(fakeFeat, "CommentOnlyFake.tsx"),
          '// slot="thinking" surfaceSlotClass("thinking") var(--mio-dialog-min-w) var(--mio-anchor-gap)\n/* mio-slot-thinking var(--mio-touch-min) */\nexport const noop = 1;\n',
          "utf8",
        );
        const packDefDir = path.join(srcDir, "designsystem/packs/fluid");
        fs.mkdirSync(packDefDir, { recursive: true });
        fs.writeFileSync(
          path.join(packDefDir, "fluidSurface.ts"),
          'export const fakeDef = { a: "mio-slot-thinking", b: "var(--mio-dialog-min-w)" };\n',
          "utf8",
        );
        const packRendererDir = path.join(srcDir, "designsystem/packs/fluid/chatStage");
        fs.mkdirSync(packRendererDir, { recursive: true });
        fs.writeFileSync(
          path.join(packRendererDir, "FluidChatStage.tsx"),
          'export const C = () => <Surface slot="composer" style={{ minWidth: "var(--mio-avatar-size)" }} />;\n',
          "utf8",
        );
        // packs/dev/** 将在生产裁剪，仅由开发试金石包消费不得满足生产 Gate #28c
        const devPackRendererDir = path.join(srcDir, "designsystem/packs/dev/brutalist/controls");
        fs.mkdirSync(devPackRendererDir, { recursive: true });
        fs.writeFileSync(
          path.join(devPackRendererDir, "DevOnly.tsx"),
          'export const DevOnly = () => <Surface slot="badge" style={{ minHeight: "var(--mio-touch-min)" }} />;\n',
          "utf8",
        );
      },
      ({ srcDir }) => {
        const emptyLeaks = zeroWriteOnlyFn!(srcDir);
        expect(emptyLeaks.some((h) => h.includes("surfaceSlot:thinking"))).toBe(true);
        expect(emptyLeaks.some((h) => h.includes("baseline:--mio-dialog-min-w"))).toBe(true);
        expect(emptyLeaks.some((h) => h.includes("baseline:--mio-anchor-gap"))).toBe(true);
        expect(emptyLeaks.some((h) => h.includes("surfaceSlot:badge"))).toBe(true);
        expect(emptyLeaks.some((h) => h.includes("baseline:--mio-touch-min"))).toBe(true);
        expect(emptyLeaks.some((h) => h.includes("surfaceSlot:composer"))).toBe(false);
        expect(emptyLeaks.some((h) => h.includes("baseline:--mio-avatar-size"))).toBe(false);
      },
    );

    // T12 (Wave 2): PreferenceSuspensions / 旧槽类在 designsystem/ 复辟 & 业务层裸写 21 槽必红
    for (const [rel, snippet] of [
      ["designsystem/core/stylePack.ts", "export interface PreferenceSuspensions { suspendWallpaper: boolean; }"],
      ["store/preferencesStore.ts", "export const x = useStyleSuspensions();"],
      ["designsystem/core/styles/surfaces.css", ':root[data-suspends-wallpaper="true"] .x { opacity: 0; }'],
      ["designsystem/components/ModalDialog.tsx", 'export const x = "mio-slot-float";'],
      ["designsystem/core/styles/surfaces.css", ".mio-slot-panel { background: var(--mio-slot-panel-bg); }"],
    ] as const) {
      expect(
        gates.findDesktopStyleSocketLeaks(rel, snippet).length,
        `T12 退役符号/旧槽类复辟漏拦: ${rel}`,
      ).toBeGreaterThan(0);
    }

    withTempWorkspace(
      ({ srcDir }) => {
        const featDir = path.join(srcDir, "features/chat");
        fs.mkdirSync(featDir, { recursive: true });
        fs.writeFileSync(
          path.join(featDir, "BadRaw21Slot.tsx"),
          'export function Bad() { return <div className="mio-slot-composer mio-slot-card-selected" />; }\n',
          "utf8",
        );
      },
      ({ srcDir, baselineFile }) => {
        const report = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(report.ok).toBe(false);
        expect(
          report.results.legacyDispatchLeaks.some((h) => h.includes("BadRaw21Slot.tsx")),
        ).toBe(true);
      },
    );
  }, 30_000);
});
