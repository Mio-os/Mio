import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import {
  DESKTOP_ALL_PACK_SPECS,
  findAllPacksSelfSupplyLeaks,
} from "../scripts/wave4M3eSelfSupplyGate.mjs";

const desktopRoot = path.resolve(__dirname, "..");
const srcRoot = path.join(desktopRoot, "src");

function copyTree(srcDir: string, dstDir: string) {
  fs.mkdirSync(dstDir, { recursive: true });
  for (const entry of fs.readdirSync(srcDir, { withFileTypes: true })) {
    const s = path.join(srcDir, entry.name);
    const d = path.join(dstDir, entry.name);
    if (entry.isDirectory()) {
      if (entry.name === "__tests__") continue;
      copyTree(s, d);
    } else {
      fs.copyFileSync(s, d);
    }
  }
}

describe("Wave 5 Desktop L0 Gate #30 (G-W5-2): 全 6 套 StylePack 888/888 零默认回落锁", () => {
  let fixtureRoot = "";
  let tmpSrc = "";

  beforeAll(() => {
    fixtureRoot = fs.mkdtempSync(path.join(os.tmpdir(), "mio-w5-gate30-"));
    tmpSrc = path.join(fixtureRoot, "src");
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
    copyTree(path.join(srcRoot, "designsystem/packs"), path.join(tmpSrc, "designsystem/packs"));
  });

  afterAll(() => {
    if (fixtureRoot) {
      fs.rmSync(fixtureRoot, { recursive: true, force: true });
    }
  });

  it("T12a: 实仓全 6 包严格 0 违规 (888/888)", () => {
    expect(DESKTOP_ALL_PACK_SPECS).toHaveLength(6);
    expect(findAllPacksSelfSupplyLeaks(srcRoot)).toEqual([]);
  }, 30_000);

  it.each(DESKTOP_ALL_PACK_SPECS)(
    "T12b ($id): 注入默认回落与 5 槽缺键/undefined/{} 均必 Fail-Closed",
    (spec) => {
      // 1) 静/动态默认回落绕过
      const badFile = path.join(tmpSrc, spec.scanDirs[0], "controls/BadWave5Fallback.tsx");
      fs.writeFileSync(
        badFile,
        [
          'import { Send } from "lucide-react";',
          'import { DefaultDesktopShell } from "../../../core/defaults";',
          "export const Bad = async (mod: Record<string, unknown>) => {",
          '  const d1 = await import("lucide-react");',
          '  const d2 = mod["DefaultButton"];',
          "  void Send; void DefaultDesktopShell; void d1; void d2;",
          "  void WindowControlsCluster; void DEFAULT_APP_ICONS;",
          "  return null;",
          "};",
        ].join("\n"),
        "utf8",
      );
      try {
        const leaks = findAllPacksSelfSupplyLeaks(tmpSrc);
        expect(leaks.some((e) => e.includes(`${spec.id} must not import lucide-react`)), spec.id).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.id} must not import core/defaults`)), spec.id).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.id} must not fallback to DefaultButton`)), spec.id).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.id} must not fallback to WindowControlsCluster`)), spec.id).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.id} must not fallback to DEFAULT_APP_ICONS`)), spec.id).toBe(true);
      } finally {
        fs.rmSync(badFile, { force: true });
      }

      // 2) 入口绑定置为 {} 与 5 槽缺键/undefined/空展开同时变异
      const backups: Array<[string, string]> = [];
      const mutateFile = (rel: string, transform: (orig: string) => string) => {
        const full = path.join(tmpSrc, rel);
        const orig = fs.readFileSync(full, "utf8");
        const next = transform(orig);
        expect(next, `mutation must modify ${rel}`).not.toBe(orig);
        backups.push([full, orig]);
        fs.writeFileSync(full, next, "utf8");
      };

      try {
        const [prop, ident] = spec.bindings[0];
        const [pinProp, pinIdent] = spec.pinBindings[0];
        mutateFile(spec.entryRel, (s) =>
          s
            .replace(new RegExp(`${prop}:\\s*${ident},`), `${prop}: {},`)
            .replace(new RegExp(`${pinProp}:\\s*${pinIdent},`), `${pinProp}: {},`),
        );
        mutateFile(spec.controlsFile, (s) => s.replace(/Slider:\s*[A-Za-z0-9_]+,/, "Slider: undefined as never,"));
        mutateFile(spec.compositesFile, (s) => s.replace(/ShimmerBox:\s*[A-Za-z0-9_]+,/, ""));
        mutateFile(spec.chromeFile, (s) => s.replace(/WindowControls:\s*[A-Za-z0-9_]+,/, ""));
        mutateFile(spec.chatStageFile, (s) => s.replace(/TurnProcessChrome:\s*[A-Za-z0-9_]+,/, ""));
        mutateFile(`${spec.iconsDir}/index.ts`, (s) => s.replace(/\.\.\.[A-Z0-9_]+_ICON_PATHS_CHAT,/, ""));
        mutateFile(spec.pinsFile, (s) => s.replace(/^\s*"--mio-btn-primary-bg":[^\n]*\r?\n/m, ""));

        const leaks = findAllPacksSelfSupplyLeaks(tmpSrc);
        expect(leaks.some((e) => e.includes(`${spec.packVar}(5 sockets)`)), `${spec.id} entry`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.packVar}(3 pin tables)`)), `${spec.id} pin bindings`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.bindings[0][1]}(19)`)), `${spec.id} controls`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.bindings[1][1]}(15)`)), `${spec.id} composites`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.bindings[2][1]}(4)`)), `${spec.id} chrome`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.bindings[3][1]}(4)`)), `${spec.id} chatStage`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.bindings[4][1]}(106)`)), `${spec.id} icons`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.id} light CSS pins(121)`)), `${spec.id} light pins`).toBe(true);
        expect(leaks.some((e) => e.includes(`${spec.id} dark CSS pins(121)`)), `${spec.id} dark pins`).toBe(true);
      } finally {
        for (const [full, orig] of backups) fs.writeFileSync(full, orig, "utf8");
      }
    },
    30_000,
  );

  it("T12c: packs/dev/ 根目录旁路、空 *_ICON_PACK 与空图标路径均必 Fail-Closed", () => {
    // 3) Top-level sibling file under `designsystem/packs/dev/` MUST NOT bypass Gate #30
    const devRootBad = path.join(tmpSrc, "designsystem/packs/dev/BadDevRootFallback.tsx");
    fs.writeFileSync(
      devRootBad,
      'import { DefaultButton } from "../../components/buttonBase";\nexport const leak = DefaultButton;\n',
      "utf8",
    );
    try {
      const leaks = findAllPacksSelfSupplyLeaks(tmpSrc);
      expect(
        leaks.some((e) => e.includes("BadDevRootFallback.tsx") && e.includes("DefaultButton")),
        `Gate #30 missed packs/dev/ root sibling fallback: ${leaks.join("; ")}`,
      ).toBe(true);
    } finally {
      fs.rmSync(devRootBad, { force: true });
    }

    // 4) Unwired `*_ICON_PACK = Object.freeze({})` (leaving `ALL_*_ICON_SPECS` dead) MUST fail closed
    const fluidIconIdx = path.join(tmpSrc, "designsystem/packs/fluid/icons/index.ts");
    const origFluidIconIdx = fs.readFileSync(fluidIconIdx, "utf8");
    try {
      fs.writeFileSync(
        fluidIconIdx,
        origFluidIconIdx.replace(
          "export const FLUID_ICON_PACK: Readonly<Record<AppIconKey, AppIconComponent>> =\n  Object.freeze(built);",
          "export const FLUID_ICON_PACK = Object.freeze({}) as never;",
        ),
        "utf8",
      );
      const leaks = findAllPacksSelfSupplyLeaks(tmpSrc);
      expect(
        leaks.some((e) => e.includes("FLUID_ICON_PACK(106)")),
        `Gate #30 missed empty FLUID_ICON_PACK bypass: ${leaks.join("; ")}`,
      ).toBe(true);
    } finally {
      fs.writeFileSync(fluidIconIdx, origFluidIconIdx, "utf8");
    }

    // 5) Empty icon path string (`""`) in a Wave 5 pack MUST fail closed
    const neuNavPath = path.join(tmpSrc, "designsystem/packs/neumorphism/icons/neumorphismIconPathsNav.ts");
    const origNeuNav = fs.readFileSync(neuNavPath, "utf8");
    const mutNeuNav = origNeuNav.replace(/^(\s*Back:\s*)"[^"]*"/m, '$1""');
    expect(mutNeuNav).not.toBe(origNeuNav);
    try {
      fs.writeFileSync(neuNavPath, mutNeuNav, "utf8");
      const leaks = findAllPacksSelfSupplyLeaks(tmpSrc);
      expect(
        leaks.some((e) => e.includes("NEUMORPHISM_ICON_PACK(106)")),
        `Gate #30 missed empty icon path in neumorphism: ${leaks.join("; ")}`,
      ).toBe(true);
    } finally {
      fs.writeFileSync(neuNavPath, origNeuNav, "utf8");
    }

    expect(findAllPacksSelfSupplyLeaks(tmpSrc)).toEqual([]);
  }, 30_000);
});
