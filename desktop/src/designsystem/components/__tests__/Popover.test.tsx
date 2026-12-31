import { useRef } from "react";
import { render } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { Popover, StylePackProvider } from "@/designsystem";

function PopoverTestHarness() {
  const anchorRef = useRef<HTMLButtonElement>(null);
  return (
    <div>
      <button
        type="button"
        ref={(el) => {
          anchorRef.current = el;
          if (!el) return;
          el.getBoundingClientRect = () => ({
            left: 300,
            top: 80,
            right: 336,
            bottom: 116,
            width: 36,
            height: 36,
            x: 300,
            y: 80,
            toJSON: () => ({}),
          });
        }}
      >
        Anchor
      </button>
      <Popover open={true} onClose={vi.fn()} anchorRef={anchorRef}>
        <div data-testid="popover-body">Popover Content</div>
      </Popover>
    </div>
  );
}

describe("Popover max-height token consumption", () => {
  it("consumes --mio-popover-max-h when sizing popover content container", () => {
    render(
      <StylePackProvider packId="mio_fluid">
        <PopoverTestHarness />
      </StylePackProvider>,
    );

    const shell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement | null;
    expect(shell).not.toBeNull();
    const content = shell!.querySelector(".mio-scroll-hidden") as HTMLElement | null;
    expect(content).not.toBeNull();
    expect(content!.style.maxHeight).toContain("var(--mio-popover-max-h)");
  });
});
