import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  B_CLASS_TEMPLATE_FILES,
  findBClassTemplateStyleLeaks,
  findControlAndCompositeSlotLeaks,
  scanBClassTemplateFile,
} from "../scripts/wave3SlotAndTemplateGates.mjs";

const desktopRoot = path.resolve(__dirname, "..");
const srcRoot = path.join(desktopRoot, "src");

function withTempSrc(setup: (srcDir: string) => void, fn: (srcDir: string) => void) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "mio-w3-gates-"));
  const srcDir = path.join(root, "src");
  fs.mkdirSync(srcDir, { recursive: true });
  try {
    setup(srcDir);
    fn(srcDir);
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
}

describe("Wave 3 Desktop L0 门禁：Gate #29A (B 类模板零样式) / Gate #29B (A 类槽位零死槽零绕过) / T14", () => {
  it("T11 (Gate #29A): 实仓 14 份 B 类模板严格 0 违规；6 类违规注入与缺文件均 Fail-Closed，纯注释不误杀", () => {
    expect(B_CLASS_TEMPLATE_FILES).toHaveLength(14);
    expect(findBClassTemplateStyleLeaks(srcRoot)).toEqual([]);

    const badSnippets: Array<[string, string]> = [
      ['export const A = () => <div className="h-[52px] min-h-[260px] w-[16px]" />;', "numeric px/rem size"],
      ['export const A2 = () => <div className="min-h-[calc(100dvh-220px)] w-[0.5rem] size-[16px] ps-[12px] gap-x-[8px]" />;', "calc/rem/logical non-zero size"],
      ['export const B = () => <div className="border-b-mio-hairline bg-[var(--mio-danger-soft)]" />;', "hand-rolled border/bg"],
      ['export const B2 = () => <div className="border-mio-strong bg-background border-border" />;', "strong border / theme bg-border"],
      ['export const C = () => <div className="mio-slot-pill" />;', "raw mio-slot class"],
      ['export const D = () => <div className="rounded-mio-sm" />;', "raw rounded class"],
      ['export const E = () => <div style={{ backgroundColor: "red", borderRadius: 8 }} />;', "visual inline style"],
      ['export const E2 = () => <div style={{ background: "var(--mio-surface)" } as React.CSSProperties} />;', "as CSSProperties visual style"],
      ['export const E3 = () => { const s = { borderRadius: "var(--mio-radius-md)" } as React.CSSProperties; return <div style={s} />; };', "local const visual style variable"],
      ['export const F = () => <button type="button">raw</button>;', "raw HTML button"],
      ['export const G = () => <input type="text" />;', "raw HTML input"],
    ];

    for (const [snippet, label] of badSnippets) {
      expect(
        scanBClassTemplateFile("shared/components/ModelCapsule.tsx", snippet).length,
        `Gate #29A 漏拦 (${label})`,
      ).toBeGreaterThan(0);
    }

    // 纯注释、CSS calc 必需的 0px 零值与合法令牌/组件 props 不得误杀
    const cleanSnippet = [
      '// h-[52px] border-b-mio-hairline mio-slot-pill rounded-mio-sm <button>',
      '/* min-h-[260px] bg-[var(--mio-danger-soft)] */',
      'export const Ok = () => (',
      '  <div className="flex gap-mio-sm px-mio-compact md:max-h-[calc(100dvh-var(--mio-settings-sticky-top,0px))]" style={{ maxWidth: "var(--mio-dialog-w-lg)" }}>',
      '    <Surface slot="badge" radius="md">ok</Surface>',
      '  </div>',
      ');',
    ].join("\n");
    expect(scanBClassTemplateFile("shared/components/ModelCapsule.tsx", cleanSnippet)).toEqual([]);

    // 缺失任一受管 B 类文件必 Fail-Closed
    withTempSrc(
      (srcDir) => {
        for (const rel of B_CLASS_TEMPLATE_FILES.slice(1)) {
          const full = path.join(srcDir, rel);
          fs.mkdirSync(path.dirname(full), { recursive: true });
          fs.writeFileSync(full, "export const Ok = () => null;\n", "utf8");
        }
      },
      (srcDir) => {
        const leaks = findBClassTemplateStyleLeaks(srcDir);
        expect(leaks.some((h) => h.includes(B_CLASS_TEMPLATE_FILES[0]))).toBe(true);
      },
    );
  });

  it("T12 (Gate #29B): 实仓 19 Controls + 15 Composites 全派发零死槽零外部 Default*；未派发/仅注释死槽/外部直调 Default* 必红", () => {
    expect(findControlAndCompositeSlotLeaks(srcRoot)).toEqual([]);

    // 复制真实 core 契约 + components 并在临时目录制造 3 类绕过：1) 新增未派发/0 消费死槽；2) 仅注释假消费；3) 外部业务直调 DefaultConfirmDialog
    withTempSrc(
      (srcDir) => {
        const copyFile = (rel: string) => {
          const full = path.join(srcDir, rel);
          fs.mkdirSync(path.dirname(full), { recursive: true });
          fs.writeFileSync(full, fs.readFileSync(path.join(srcRoot, rel), "utf8"), "utf8");
        };
        copyFile("designsystem/core/stylePack.ts");
        const compSrc = fs
          .readFileSync(path.join(srcRoot, "designsystem/core/stylePackComposites.ts"), "utf8")
          .replace(
            "readonly ShimmerBox: ",
            "readonly DeadGhostComposite: unknown;\n  readonly ShimmerBox: ",
          )
          .replace('"ShimmerBox",', '"DeadGhostComposite",\n  "ShimmerBox",');
        const compOut = path.join(srcDir, "designsystem/core/stylePackComposites.ts");
        fs.mkdirSync(path.dirname(compOut), { recursive: true });
        fs.writeFileSync(compOut, compSrc, "utf8");

        // 仅在注释、import 路径、未用 import 或字符串字面量中伪造消费 + 业务层、components/ 与 packs/ 直调 Default* 均必拦截（Wave 6 零豁免）
        const badFeat = path.join(srcDir, "features/chat/BadBypass.tsx");
        fs.mkdirSync(path.dirname(badFeat), { recursive: true });
        fs.writeFileSync(
          badFeat,
          [
            '// <DeadGhostComposite />',
            'import { helper } from "./DeadGhostComposite";',
            'import { DeadGhostComposite } from "@/designsystem";',
            'const label = "DeadGhostComposite";',
            'export const X = () => { void helper; void label; return <DefaultConfirmDialog />; };',
          ].join("\n") + "\n",
          "utf8",
        );
        const badBTemplate = path.join(srcDir, "designsystem/components/MasterDetailLayout.tsx");
        fs.mkdirSync(path.dirname(badBTemplate), { recursive: true });
        fs.writeFileSync(
          badBTemplate,
          'export const BadMaster = () => <DefaultButton />;\n',
          "utf8",
        );
        const badComp = path.join(srcDir, "designsystem/components/Button.tsx");
        fs.writeFileSync(badComp, 'export const DefaultButton = () => null;\n', "utf8");
        const badPack = path.join(srcDir, "designsystem/packs/fluid/controls/BadFluid.tsx");
        fs.mkdirSync(path.dirname(badPack), { recursive: true });
        fs.writeFileSync(badPack, 'export const BadFluid = () => <DefaultSelect />;\n', "utf8");
      },
      (srcDir) => {
        const leaks = findControlAndCompositeSlotLeaks(srcDir);
        expect(leaks.some((h) => h.includes("DeadGhostComposite") && h.includes("missing useStylePackComposite"))).toBe(true);
        expect(leaks.some((h) => h.includes("DeadGhostComposite") && h.includes("Write-Only"))).toBe(true);
        expect(leaks.some((h) => h.includes("BadBypass.tsx") && h.includes("DefaultConfirmDialog"))).toBe(true);
        expect(leaks.some((h) => h.includes("MasterDetailLayout.tsx") && h.includes("DefaultButton"))).toBe(true);
        expect(leaks.some((h) => h.includes("components/Button.tsx") && h.includes("DefaultButton"))).toBe(true);
        expect(leaks.some((h) => h.includes("BadFluid.tsx") && h.includes("DefaultSelect"))).toBe(true);
      },
    );
  });

  it("T14: 0 消费死组件 SemanticPrimitives.tsx 与 LoadableContent.tsx 已物理清零且全仓零引用", () => {
    expect(fs.existsSync(path.join(srcRoot, "designsystem/components/SemanticPrimitives.tsx"))).toBe(false);
    expect(fs.existsSync(path.join(srcRoot, "designsystem/components/LoadableContent.tsx"))).toBe(false);
    expect(fs.existsSync(path.join(srcRoot, "designsystem/components/ShimmerBox.tsx"))).toBe(true);
    const indexSrc = fs.readFileSync(path.join(srcRoot, "designsystem/index.ts"), "utf8");
    expect(indexSrc).not.toMatch(/SemanticPrimitives|LoadableContent|SectionLabel|ReadOnlyFieldRow|CornerCountBadge/);
  });
});
