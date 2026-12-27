import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { render } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "@/App";
import {
  BRAND_SPRITE_FINGERPRINT,
  BrandSpriteHost,
  brandSymbolId,
  EntityIcon,
  ModelBrandIcon,
} from "@/designsystem";
import { compileBrandSprite } from "../scripts/brandSpritePlugin.mjs";

vi.mock("@/features/pets/PetOverlayWindowApp", () => ({
  PetOverlayWindowApp: () => <div data-testid="pet-overlay-stub" />,
}));

describe("brand SVG symbol sprite", () => {
  const initialUrl = window.location.href;

  afterEach(() => {
    window.history.replaceState({}, "", initialUrl);
  });

  it("bundles all 82 model+provider icons with namespaced defs/masks and deterministic fingerprint", () => {
    const { container } = render(<BrandSpriteHost />);
    const sprite = container.querySelector("[data-mio-brand-sprite='true']");
    expect(sprite).not.toBeNull();

    const symbols = sprite!.querySelectorAll("symbol[id^='mio-brand-']");
    expect(symbols.length).toBeGreaterThanOrEqual(82);
    expect(BRAND_SPRITE_FINGERPRINT).toMatch(/^[a-f0-9]{16}$/);

    const topDefs = sprite!.querySelector(":scope > defs");
    expect(topDefs).not.toBeNull();

    // Original un-namespaced ID must be gone
    expect(sprite!.querySelector("[id='lobe-icons-antigravity-0-_R_0_']")).toBeNull();

    const antigravityMask = topDefs!.querySelector(
      "mask[id='mio-brand-provider-antigravity-color--lobe-icons-antigravity-0-_R_0_']",
    );
    expect(antigravityMask).not.toBeNull();

    const antigravityFilter = topDefs!.querySelector(
      "filter[id='mio-brand-provider-antigravity-color--lobe-icons-antigravity-1-_R_0_']",
    );
    expect(antigravityFilter).not.toBeNull();

    const antigravitySymbol = sprite!.querySelector(
      `symbol[id='${brandSymbolId("provider", "antigravity-color.svg")}']`,
    );
    expect(antigravitySymbol).not.toBeNull();
    expect(antigravitySymbol!.querySelector("mask")).toBeNull();
    expect(antigravitySymbol!.querySelector("defs")).toBeNull();
    expect(
      antigravitySymbol!.querySelector(
        "g[mask='url(#mio-brand-provider-antigravity-color--lobe-icons-antigravity-0-_R_0_)']",
      ),
    ).not.toBeNull();
    expect(
      antigravitySymbol!.querySelector(
        "g[filter='url(#mio-brand-provider-antigravity-color--lobe-icons-antigravity-1-_R_0_)']",
      ),
    ).not.toBeNull();

    // Every ID in the compiled sprite must be unique and namespaced under mio-brand-
    const allIds = Array.from(sprite!.querySelectorAll("[id]")).map((el) => el.getAttribute("id")!);
    expect(allIds.every((id) => id.startsWith("mio-brand-"))).toBe(true);
    const idSet = new Set(allIds);
    expect(idSet.size).toBe(allIds.length);

    // Every url(#...) reference in attributes and inline style across the ENTIRE sprite must resolve
    const urlRefPattern = /url\(\s*['"]?#([^'")\s]+)['"]?\s*\)/g;
    const html = sprite!.innerHTML;
    const urlRefs: string[] = [];
    for (const match of html.matchAll(urlRefPattern)) {
      urlRefs.push(match[1]);
    }
    expect(urlRefs.length).toBeGreaterThan(0);
    for (const refId of urlRefs) {
      expect(idSet.has(refId), `Broken url(#${refId}) reference in sprite`).toBe(true);
    }

    // Presentation attributes on root <svg> are preserved onto <symbol>
    const openaiSymbol = sprite!.querySelector("symbol[id='mio-brand-model-openai']");
    expect(openaiSymbol).toHaveAttribute("fill", "currentColor");
    expect(openaiSymbol).toHaveAttribute("fill-rule", "evenodd");

    const lingSymbol = sprite!.querySelector("symbol[id='mio-brand-model-ling-color']");
    expect(lingSymbol).toHaveAttribute("fill", "#144DFF");
    expect(lingSymbol).toHaveAttribute("fill-rule", "evenodd");

    // Inline style url(#...) references (muse-color.svg) are rewritten and gradient is hoisted
    const museGradient = topDefs!.querySelector(
      "linearGradient[id='mio-brand-model-muse-color--_Linear1']",
    );
    expect(museGradient).not.toBeNull();
    const musePath = sprite!.querySelector("symbol[id='mio-brand-model-muse-color'] path");
    expect(musePath?.getAttribute("style")).toContain("url(#mio-brand-model-muse-color--_Linear1)");
  });

  it("renders ModelBrandIcon and EntityIcon via inline <svg><use> with zero <img> tags", () => {
    const { container } = render(
      <div>
        <ModelBrandIcon wireId="gpt-4o" name="GPT-4o" />
        <ModelBrandIcon wireId="kimi-k2" name="Kimi" />
        <EntityIcon name="Anthropic" brandType="provider" />
      </div>,
    );

    expect(container.querySelectorAll("img")).toHaveLength(0);

    const openaiUse = container.querySelector("svg.mio-monochrome-icon use[href='#mio-brand-model-openai']");
    expect(openaiUse).not.toBeNull();

    const kimiLightUse = container.querySelector(
      "svg.mio-light-only use[href='#mio-brand-model-kimi-on-light']",
    );
    expect(kimiLightUse).not.toBeNull();

    const kimiDarkUse = container.querySelector(
      "svg.mio-dark-only use[href='#mio-brand-model-kimi-on-dark']",
    );
    expect(kimiDarkUse).not.toBeNull();

    const anthropicUse = container.querySelector(
      "svg.mio-monochrome-icon use[href='#mio-brand-provider-anthropic']",
    );
    expect(anthropicUse).not.toBeNull();

    // Dynamic HTTP image URLs on EntityIcon still render via <img> (ImageWithFallback)
    const { container: avatarContainer } = render(
      <EntityIcon name="Custom" brandType="provider" image="https://example.com/avatar.png" />,
    );
    expect(avatarContainer.querySelector("img[src='https://example.com/avatar.png']")).not.toBeNull();
  });

  it("hoists unwrapped top-level gradients and filters into shared <defs> without leaving them inside <symbol>", () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "mio-brand-sprite-test-"));
    try {
      const modelDir = path.join(tmpDir, "model");
      fs.mkdirSync(modelDir, { recursive: true });
      fs.writeFileSync(
        path.join(modelDir, "custom-color.svg"),
        [
          '<svg viewBox="0 0 24 24">',
          '<linearGradient id="g1"><stop offset="0" stop-color="#111"/><stop offset="1" stop-color="#fff"/></linearGradient>',
          '<filter id="f1"><feGaussianBlur stdDeviation="1"/></filter>',
          '<path fill="url(#g1)" filter="url(#f1)" d="M0 0h24v24H0z"/>',
          "</svg>",
        ].join(""),
        "utf8",
      );

      const { spriteSvg } = compileBrandSprite(tmpDir);
      const host = document.createElement("svg");
      host.innerHTML = spriteSvg;

      const topDefs = host.querySelector(":scope > defs");
      expect(topDefs).not.toBeNull();
      expect(topDefs!.querySelector("linearGradient[id='mio-brand-model-custom-color--g1']")).not.toBeNull();
      expect(topDefs!.querySelector("filter[id='mio-brand-model-custom-color--f1']")).not.toBeNull();

      const symbol = host.querySelector("symbol[id='mio-brand-model-custom-color']");
      expect(symbol).not.toBeNull();
      expect(symbol!.querySelector("linearGradient")).toBeNull();
      expect(symbol!.querySelector("filter")).toBeNull();
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });

  it("does not mount BrandSpriteHost in pet_overlay window", () => {
    window.history.replaceState({}, "", "/?window=pet_overlay");
    const { container } = render(<App />);
    expect(container.querySelector("[data-testid='pet-overlay-stub']")).not.toBeNull();
    expect(document.querySelector("[data-mio-brand-sprite='true']")).toBeNull();
  });
});
