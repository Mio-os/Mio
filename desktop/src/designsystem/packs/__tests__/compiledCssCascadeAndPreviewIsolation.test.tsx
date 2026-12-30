import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { render } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { applyResolvedStylePackToDocument, getColorCatalogFacade, resolveStylePack } from "@/designsystem";
import { FluidPreviewCard } from "@/designsystem/packs/fluid/FluidPreviewCard";
import { LiquidGlassPreviewCard } from "@/designsystem/packs/liquid_glass/LiquidGlassPreviewCard";
import { NeumorphismPreviewCard } from "@/designsystem/packs/neumorphism/NeumorphismPreviewCard";

const require = createRequire(import.meta.url);
const SRC_ROOT = path.resolve(__dirname, "../../..");
const CORE_STYLES_DIR = path.join(SRC_ROOT, "designsystem/core/styles");

async function compileRealDesignSystemCss(candidates: string[]): Promise<string> {
  const tw = require("tailwindcss") as {
    compile: (
      css: string,
      opts: {
        base?: string;
        loadStylesheet: (id: string, base: string) => Promise<{ content: string; base: string }>;
      },
    ) => Promise<{ build: (classes: string[]) => string }>;
  };
  const indexCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "index.css"), "utf8");
  const compiler = await tw.compile(indexCss, {
    base: CORE_STYLES_DIR,
    loadStylesheet: async (id, base) => {
      if (id === "tailwindcss") {
        const p = require.resolve("tailwindcss/index.css");
        return { content: fs.readFileSync(p, "utf8"), base: path.dirname(p) };
      }
      if (id.startsWith(".")) {
        const p = path.resolve(base || CORE_STYLES_DIR, id);
        return { content: fs.readFileSync(p, "utf8"), base: path.dirname(p) };
      }
      const resolved = require.resolve(id);
      return { content: fs.readFileSync(resolved, "utf8"), base: path.dirname(resolved) };
    },
  });
  return compiler.build(candidates);
}

describe("Track 6A: Compiled CSS Cascade Layers & Preview Isolation", () => {
  afterEach(() => {
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
  });

  it("compiled CSS exposes --default-transition-timing-function, @layer components button/chip pill ordering, and unlayered stepped override", async () => {
    const builtCss = await compileRealDesignSystemCss([
      "mio-btn",
      "mio-btn-md",
      "mio-btn-pill",
      "mio-choice-chip",
      "mio-choice-chip-pill",
      "mio-choice-chip-rounded",
      "rounded-mio-md",
      "rounded-mio-xs",
      "transition-colors",
    ]);

    expect(builtCss).toContain("transition-timing-function: var(--tw-ease, var(--mio-ease-out))");
    expect(builtCss).toContain("transition-duration: var(--tw-duration, var(--mio-motion-fast))");

    const idxBtnMd = builtCss.indexOf(".mio-btn-md");
    const idxBtnPill = builtCss.indexOf(".mio-btn-pill");
    const idxChipPill = builtCss.indexOf(".mio-choice-chip-pill");
    const idxExpressiveMorph = builtCss.indexOf(
      ':root[data-motion-mode="expressive"] :is(.mio-btn-pill, .mio-choice-chip):active:not(:disabled)',
    );
    const idxUtilitiesLayer = builtCss.indexOf("@layer utilities");
    const idxRoundedMd = builtCss.indexOf(".rounded-mio-md");

    expect(idxBtnMd).toBeGreaterThan(-1);
    expect(idxBtnPill).toBeGreaterThan(idxBtnMd);
    expect(idxChipPill).toBeGreaterThan(-1);
    expect(idxExpressiveMorph).toBeGreaterThan(idxBtnPill);
    expect(idxExpressiveMorph).toBeGreaterThan(idxChipPill);
    expect(idxUtilitiesLayer).toBeGreaterThan(-1);
    expect(idxRoundedMd).toBeGreaterThan(idxUtilitiesLayer);

    // Ensure stepped override in controls.css is NOT trapped inside @layer components
    const controlsCss = fs
      .readFileSync(path.join(CORE_STYLES_DIR, "controls.css"), "utf8")
      .replace(/\/\*[\s\S]*?\*\//g, "");
    const steppedIdx = controlsCss.indexOf(':root[data-motion-mode="stepped"]');
    expect(steppedIdx).toBeGreaterThan(-1);
    const lastClosingBraceOfLayer = controlsCss.lastIndexOf("}");
    // Verify stepped block appears after @layer components closes
    const layerStart = controlsCss.indexOf("@layer components");
    expect(layerStart).toBeGreaterThan(-1);
    // Find matching closing brace of @layer components
    let depth = 0;
    let layerEnd = -1;
    for (let i = controlsCss.indexOf("{", layerStart); i < controlsCss.length; i++) {
      if (controlsCss[i] === "{") depth++;
      else if (controlsCss[i] === "}") {
        depth--;
        if (depth === 0) {
          layerEnd = i;
          break;
        }
      }
    }
    expect(layerEnd).toBeGreaterThan(-1);
    expect(lastClosingBraceOfLayer).toBeGreaterThan(layerEnd);
    expect(steppedIdx).toBeGreaterThan(layerEnd);
  });

  it("surfaces.css excludes [data-style-pack-preview] from :root bleed rules, bans pack IDs, and supports capability preview attributes", () => {
    const surfacesCss = fs
      .readFileSync(path.join(CORE_STYLES_DIR, "surfaces.css"), "utf8")
      .replace(/\/\*[\s\S]*?\*\//g, "");

    expect(surfacesCss).not.toMatch(/\b(?:mio_fluid|mio_neumorphism|mio_liquid_glass|mio_m3e)\b/);
    expect(surfacesCss).toContain(":not(:where([data-style-pack-preview] *))");
    expect(surfacesCss).toContain('[data-style-pack-preview][data-preview-canvas="ambient"]');
    expect(surfacesCss).toContain('[data-style-pack-preview][data-preview-corner-curve="squircle"]');

    const catalog = getColorCatalogFacade();
    const lightInput = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    applyResolvedStylePackToDocument(resolveStylePack("mio_fluid"), lightInput, {});

    const fluidView = render(<FluidPreviewCard baseInput={lightInput} />);
    const lgView = render(<LiquidGlassPreviewCard baseInput={lightInput} />);
    const neuView = render(<NeumorphismPreviewCard baseInput={lightInput} />);

    expect(fluidView.container.firstElementChild?.getAttribute("data-preview-canvas")).toBe("ambient");
    expect(lgView.container.firstElementChild?.getAttribute("data-preview-corner-curve")).toBe("squircle");
    expect(neuView.container.firstElementChild?.getAttribute("data-style-pack-preview")).toBe("mio_neumorphism");

    fluidView.unmount();
    lgView.unmount();
    neuView.unmount();
  });
});
