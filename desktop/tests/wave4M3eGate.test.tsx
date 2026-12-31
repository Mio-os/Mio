import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { findM3eSelfSupplyLeaks } from "../scripts/wave4M3eSelfSupplyGate.mjs";

const desktopRoot = path.resolve(__dirname, "..");
const srcRoot = path.join(desktopRoot, "src");

function copyTree(srcDir: string, dstDir: string) {
  fs.mkdirSync(dstDir, { recursive: true });
  for (const entry of fs.readdirSync(srcDir, { withFileTypes: true })) {
    const s = path.join(srcDir, entry.name);
    const d = path.join(dstDir, entry.name);
    if (entry.isDirectory()) {
      copyTree(s, d);
    } else {
      fs.copyFileSync(s, d);
    }
  }
}

function withCopiedM3eFixture(fn: (tmpSrc: string) => void) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "mio-w4-gate30-"));
  const tmpSrc = path.join(root, "src");
  try {
    for (const rel of [
      "designsystem/core/stylePack.ts",
      "designsystem/core/stylePackComposites.ts",
      "designsystem/icons/appIconKeys.ts",
      "designsystem/icons/AppIcons.tsx",
    ]) {
      const dst = path.join(tmpSrc, rel);
      fs.mkdirSync(path.dirname(dst), { recursive: true });
      fs.copyFileSync(path.join(srcRoot, rel), dst);
    }
    copyTree(path.join(srcRoot, "designsystem/packs/m3e"), path.join(tmpSrc, "designsystem/packs/m3e"));
    fn(tmpSrc);
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
}

describe("Wave 4 Desktop L0 Gate #30 (G-W4-2): mio_m3e 148/148 零默认回落锁", () => {
  it("T12: 实仓 packs/m3e 严格 0 违规；静/动态默认回落、undefined/{} 伪装配、未展开图标与空路径必 Fail-Closed", () => {
    expect(findM3eSelfSupplyLeaks(srcRoot)).toEqual([]);

    // 1) 静/动态导入与属性下标回落绕过（DefaultButton / WindowControlsCluster / core/defaults / DEFAULT_APP_ICONS / lucide-react）
    withCopiedM3eFixture((tmpSrc) => {
      const badFile = path.join(tmpSrc, "designsystem/packs/m3e/controls/BadFallback.tsx");
      fs.writeFileSync(
        badFile,
        [
          'import { Send } from "lucide-react";',
          'import { DefaultDesktopShell } from "../../../core/defaults";',
          "export const Bad = async (mod: Record<string, unknown>) => {",
          '  const dynIcon = await import("lucide-react");',
          '  const dynDef = await import("../../../core/defaults/DefaultDesktopShell");',
          '  const computed = mod["DefaultButton"];',
          "  void Send; void DefaultDesktopShell; void dynIcon; void dynDef; void computed;",
          "  void WindowControlsCluster; void DEFAULT_APP_ICONS;",
          "  return null;",
          "};",
        ].join("\n"),
        "utf8",
      );
      const leaks = findM3eSelfSupplyLeaks(tmpSrc);
      expect(leaks.filter((e) => e.includes("lucide-react")).length).toBeGreaterThanOrEqual(2);
      expect(leaks.filter((e) => e.includes("core/defaults")).length).toBeGreaterThanOrEqual(2);
      expect(leaks.some((e) => e.includes("DefaultButton"))).toBe(true);
      expect(leaks.some((e) => e.includes("WindowControlsCluster"))).toBe(true);
      expect(leaks.some((e) => e.includes("DEFAULT_APP_ICONS"))).toBe(true);
    });

    // 2) 缺键、undefined / {} 伪装配、未展开图标字典、空路径均必 Fail-Closed
    const mutations: Array<{ rel: string; mutate: (orig: string) => string; expectSub: string }> = [
      {
        rel: "designsystem/packs/m3e/controls/index.ts",
        mutate: (s) => s.replace("Slider: M3eSlider,", ""),
        expectSub: "M3E_CONTROLS(19)",
      },
      {
        rel: "designsystem/packs/m3e/controls/index.ts",
        mutate: (s) => s.replace("Button: M3eButton,", "Button: undefined as never,"),
        expectSub: "M3E_CONTROLS(19)",
      },
      {
        rel: "designsystem/packs/m3e/composites/index.ts",
        mutate: (s) => s.replace("ShimmerBox: M3eShimmerBox,", ""),
        expectSub: "M3E_COMPOSITES(15)",
      },
      {
        rel: "designsystem/packs/m3e/chrome/index.ts",
        mutate: (s) => s.replace("WindowControls: M3eWindowControls,", ""),
        expectSub: "M3E_CHROME(4)",
      },
      {
        rel: "designsystem/packs/m3e/chatStage/M3eChatStage.tsx",
        mutate: (s) => s.replace("TurnProcessChrome: M3eTurnProcessChrome,", ""),
        expectSub: "M3E_CHAT_STAGE(4)",
      },
      {
        rel: "designsystem/packs/m3e/icons/m3eIconPathsNav.ts",
        mutate: (s) => s.replace(/^\s*Back:\s*"[^"]*",?\r?\n/m, ""),
        expectSub: "M3E_ICON_PACK(106)",
      },
      {
        rel: "designsystem/packs/m3e/icons/m3eIconPathsNav.ts",
        mutate: (s) => s.replace(/^(\s*Back:\s*)"[^"]*"/m, '$1""'),
        expectSub: "M3E_ICON_PACK(106)",
      },
      {
        rel: "designsystem/packs/m3e/icons/index.ts",
        mutate: (s) => s.replace("...M3E_ICON_PATHS_CHAT,", ""),
        expectSub: "M3E_ICON_PACK(106)",
      },
      {
        rel: "designsystem/packs/m3e/index.ts",
        mutate: (s) => s.replace("iconPack: M3E_ICON_PACK,", ""),
        expectSub: "m3ePack(5 sockets)",
      },
      {
        rel: "designsystem/packs/m3e/index.ts",
        mutate: (s) => s.replace("controls: M3E_CONTROLS,", "controls: undefined,"),
        expectSub: "m3ePack(5 sockets)",
      },
      {
        rel: "designsystem/packs/m3e/index.ts",
        mutate: (s) => s.replace("composites: M3E_COMPOSITES,", "composites: {},"),
        expectSub: "m3ePack(5 sockets)",
      },
      {
        rel: "designsystem/packs/m3e/index.ts",
        mutate: (s) => s.replace("controlPins: M3E_CONTROL_PINS,", "controlPins: {},"),
        expectSub: "m3ePack(3 pin tables)",
      },
      {
        rel: "designsystem/packs/m3e/m3ePins.ts",
        mutate: (s) => s.replace(/^\s*"--mio-btn-primary-bg":[^\n]*\r?\n/m, ""),
        expectSub: "m3e light CSS pins(121)",
      },
      {
        rel: "designsystem/packs/m3e/m3ePins.ts",
        mutate: (s) => {
          const idx = s.lastIndexOf('"--mio-shadow-card"');
          return idx === -1 ? s : s.slice(0, idx) + '"--mio-shadow-card": "", //' + s.slice(idx);
        },
        expectSub: "m3e dark CSS pins(121)",
      },
    ];

    withCopiedM3eFixture((tmpSrc) => {
      for (const mut of mutations) {
        const target = path.join(tmpSrc, mut.rel);
        const orig = fs.readFileSync(target, "utf8");
        const mutated = mut.mutate(orig);
        expect(mutated, `mutation must modify ${mut.rel}`).not.toBe(orig);
        try {
          fs.writeFileSync(target, mutated, "utf8");
          const leaks = findM3eSelfSupplyLeaks(tmpSrc);
          expect(
            leaks.some((e) => e.includes(mut.expectSub)),
            `Gate #30 missed mutation in ${mut.rel}: ${leaks.join("; ")}`,
          ).toBe(true);
        } finally {
          fs.writeFileSync(target, orig, "utf8");
        }
      }
    });
  }, 30_000);
});
