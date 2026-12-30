import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Button, ChoiceChip, StylePackProvider } from "@/designsystem";

describe("M3eStylePack: M3eButton default pill policy & ChoiceChip socket classes", () => {
  it("M3eButton defaults to mio-btn-pill for primary/secondary/danger, keeps ghost non-pill unless pill={true}, and lets utilities override", () => {
    render(
      <StylePackProvider packId="mio_m3e">
        <Button variant="primary">主要按钮</Button>
        <Button variant="secondary">次要按钮</Button>
        <Button variant="ghost">幽灵卡片</Button>
        <Button variant="ghost" pill>
          显式胶囊幽灵
        </Button>
        <Button variant="primary" className="rounded-mio-md">
          覆盖圆角
        </Button>
      </StylePackProvider>,
    );

    const primary = screen.getByRole("button", { name: "主要按钮" });
    const secondary = screen.getByRole("button", { name: "次要按钮" });
    const ghost = screen.getByRole("button", { name: "幽灵卡片" });
    const explicitPillGhost = screen.getByRole("button", { name: "显式胶囊幽灵" });
    const overridden = screen.getByRole("button", { name: "覆盖圆角" });

    expect(primary.className).toContain("mio-btn-pill");
    expect(primary.className).not.toContain("rounded-mio-pill");
    expect(secondary.className).toContain("mio-btn-pill");
    expect(ghost.className).not.toContain("mio-btn-pill");
    expect(ghost.className).not.toContain("rounded-mio-pill");
    expect(explicitPillGhost.className).toContain("mio-btn-pill");
    expect(overridden.className).toContain("mio-btn-pill");
    expect(overridden.className).toContain("rounded-mio-md");
  });

  it("ChoiceChip renders @layer components shape classes mio-choice-chip-pill / mio-choice-chip-rounded", () => {
    render(
      <StylePackProvider packId="mio_fluid">
        <ChoiceChip selected={false} shape="pill">
          胶囊芯片
        </ChoiceChip>
        <ChoiceChip selected={false} shape="rounded">
          圆角芯片
        </ChoiceChip>
      </StylePackProvider>,
    );

    const pillChip = screen.getByRole("button", { name: "胶囊芯片" });
    const roundedChip = screen.getByRole("button", { name: "圆角芯片" });

    expect(pillChip.className).toContain("mio-choice-chip");
    expect(pillChip.className).toContain("mio-choice-chip-pill");
    expect(pillChip.className).not.toContain("rounded-mio-pill");

    expect(roundedChip.className).toContain("mio-choice-chip");
    expect(roundedChip.className).toContain("mio-choice-chip-rounded");
  });
});
