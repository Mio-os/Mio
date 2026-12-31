import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import {
  AppIcons,
  Badge,
  Button,
  ChoiceChip,
  IconButton,
  StylePackProvider,
  SwitchRow,
  TextArea,
  TextInput,
  resolveStylePack,
  type AppIconKey,
} from "@/designsystem";
import {
  LIQUID_GLASS_CHAT_STAGE,
  LIQUID_GLASS_CHROME,
  LIQUID_GLASS_COMPOSITES,
  LIQUID_GLASS_CONTROLS,
  LIQUID_GLASS_ICON_PACK,
} from "../index";

describe("LiquidGlassStylePack: 148/148 self-supply, @layer components cascade, and 106 optical icons", () => {
  it("wires all 5 sockets (19 controls + 15 composites + 4 chrome + 4 chatStage + 106 icons = 148)", () => {
    const pack = resolveStylePack("mio_liquid_glass");
    expect(pack.controls).toBe(LIQUID_GLASS_CONTROLS);
    expect(pack.composites).toBe(LIQUID_GLASS_COMPOSITES);
    expect(pack.chrome).toBe(LIQUID_GLASS_CHROME);
    expect(pack.chatStage).toBe(LIQUID_GLASS_CHAT_STAGE);
    expect(pack.iconPack).toBe(LIQUID_GLASS_ICON_PACK);

    expect(Object.keys(LIQUID_GLASS_CONTROLS)).toHaveLength(19);
    expect(Object.keys(LIQUID_GLASS_COMPOSITES)).toHaveLength(15);
    expect(Object.keys(LIQUID_GLASS_CHROME)).toHaveLength(4);
    expect(Object.keys(LIQUID_GLASS_CHAT_STAGE)).toHaveLength(4);
    expect(Object.keys(LIQUID_GLASS_ICON_PACK)).toHaveLength(106);
  });

  it("renders all 106 optical 1.6px SVG icons without console.error or leaked absoluteStrokeWidth", () => {
    const errorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    try {
      const keys = Object.keys(LIQUID_GLASS_ICON_PACK) as AppIconKey[];
      const { container, unmount } = render(
        <StylePackProvider packId="mio_liquid_glass">
          <div>
            {keys.map((key) => {
              const Icon = AppIcons[key];
              return <Icon key={key} size={18} absoluteStrokeWidth data-icon-key={key} />;
            })}
          </div>
        </StylePackProvider>,
      );

      const svgs = container.querySelectorAll("svg");
      expect(svgs).toHaveLength(106);
      for (const svg of svgs) {
        expect(svg.getAttribute("viewBox")).toBe("0 0 24 24");
        expect(svg.getAttribute("width")).toBe("18");
        expect(svg.getAttribute("height")).toBe("18");
        expect(svg.getAttribute("stroke-width")).toBe("1.6");
        expect(svg.getAttribute("fill")).toBe("none");
        expect(svg.hasAttribute("absoluteStrokeWidth")).toBe(false);
        expect(svg.querySelectorAll("path, circle, rect").length).toBeGreaterThan(0);
      }
      expect(errorSpy).not.toHaveBeenCalled();
      unmount();
    } finally {
      errorSpy.mockRestore();
    }
  });

  it("preserves @layer components cascade on Button, IconButton, Badge, ChoiceChip, TextInput, TextArea, and SwitchRow", () => {
    render(
      <StylePackProvider packId="mio_liquid_glass">
        <Button className="rounded-t-mio-sm">光学按钮</Button>
        <Button pill>胶囊按钮</Button>
        <IconButton label="光学图标钮" className="h-8 w-8 rounded-mio-pill">
          x
        </IconButton>
        <Badge tone="neutral" size="sm" className="truncate text-mio-sm text-[var(--mio-text)]">
          光学徽标
        </Badge>
        <ChoiceChip selected shape="pill">
          光学芯片
        </ChoiceChip>
        <TextInput aria-label="光学输入框" className="py-1 text-mio-xs" />
        <TextArea aria-label="光学文本域" className="resize-none" />
        <SwitchRow label="光学开关行" checked={false} onChange={() => {}} className="gap-3 py-0" />
      </StylePackProvider>,
    );

    const btn = screen.getByRole("button", { name: "光学按钮" });
    expect(btn.className).toContain("mio-btn");
    expect(btn.className).toContain("mio-btn-md");
    expect(btn.className).not.toContain("active:rounded-mio-sm");
    expect(btn.className).not.toContain("font-medium");

    const pillBtn = screen.getByRole("button", { name: "胶囊按钮" });
    expect(pillBtn.className).toContain("mio-btn-pill");

    const iconBtn = screen.getByRole("button", { name: "光学图标钮" });
    expect(iconBtn.className).toContain("mio-icon-btn");
    expect(iconBtn.className).not.toContain("h-mio-control-");

    const badge = screen.getByText("光学徽标");
    expect(badge.className).toContain("mio-badge");
    expect(badge.className).toContain("truncate");
    expect(badge.className).not.toContain("whitespace-nowrap");

    const chip = screen.getByRole("button", { name: "光学芯片" });
    expect(chip.className).toContain("mio-choice-chip");
    expect(chip.className).toContain("mio-choice-chip-pill");
    expect(chip.className).not.toContain("active:rounded-mio-sm");

    const input = screen.getByLabelText("光学输入框");
    expect(input.className).toContain("mio-field");
    expect(input.className).toContain("py-1");

    const area = screen.getByLabelText("光学文本域");
    expect(area.className).toContain("mio-textarea");
    expect(area.className).toContain("resize-none");

    const switchRow = screen.getByText("光学开关行").closest(".mio-switch-row");
    expect(switchRow).not.toBeNull();
  });
});
