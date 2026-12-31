import { useRef } from "react";
import { cleanup, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ModelInfo } from "@/api/types";
import { Popover } from "@/designsystem";
import { ComposerModelPopover } from "@/features/chat/composer/ComposerModelPopover";

const ORIGINAL_MATCH_MEDIA = window.matchMedia;

function mockMatchMedia(rules: Record<string, boolean>) {
  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    writable: true,
    value: vi.fn((query: string) => ({
      matches: Boolean(rules[query]),
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(() => false),
    })),
  });
}

describe("移动端居中悬浮模型弹窗契约（Popover mobileCentered & ComposerModelPopover）", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockMatchMedia({});
  });

  afterEach(() => {
    cleanup();
    Object.defineProperty(window, "matchMedia", {
      configurable: true,
      writable: true,
      value: ORIGINAL_MATCH_MEDIA,
    });
  });

  it("Popover mobileCentered 在窄屏（340px）水平居中、限宽 316px 且位于底部锚点上方", () => {
    const origInnerWidthDescriptor = Object.getOwnPropertyDescriptor(window, "innerWidth");
    const origVisualViewportDescriptor = Object.getOwnPropertyDescriptor(window, "visualViewport");
    Object.defineProperty(window, "innerWidth", {
      configurable: true,
      writable: true,
      value: 340,
    });
    Object.defineProperty(window, "visualViewport", {
      configurable: true,
      writable: true,
      value: {
        width: 340,
        height: 700,
        offsetLeft: 0,
        offsetTop: 0,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      },
    });
    mockMatchMedia({ "(prefers-reduced-motion: reduce)": true });

    function MobileCenteredHarness() {
      const anchorRef = useRef<HTMLButtonElement>(null);
      return (
        <div>
          <button
            type="button"
            ref={(el) => {
              anchorRef.current = el;
              if (!el) return;
              el.getBoundingClientRect = () => ({
                left: 16,
                top: 620,
                right: 52,
                bottom: 656,
                width: 36,
                height: 36,
                x: 16,
                y: 620,
                toJSON: () => ({}),
              });
            }}
          >
            锚点
          </button>
          <Popover open onClose={vi.fn()} anchorRef={anchorRef} align="left" side="top" mobileCentered>
            <div style={{ width: 320, height: 180 }}>内容</div>
          </Popover>
        </div>
      );
    }

    try {
      render(<MobileCenteredHarness />);

      const shell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement | null;
      expect(shell).not.toBeNull();
      expect(shell!.style.width).toBe("316px");
      expect(shell!.style.left).toBe("12px");
      expect(parseFloat(shell!.style.top)).toBeLessThan(620);
    } finally {
      if (origInnerWidthDescriptor) {
        Object.defineProperty(window, "innerWidth", origInnerWidthDescriptor);
      }
      if (origVisualViewportDescriptor) {
        Object.defineProperty(window, "visualViewport", origVisualViewportDescriptor);
      } else {
        delete (window as { visualViewport?: unknown }).visualViewport;
      }
    }
  });

  it("ComposerModelPopover 在窄屏粗指针下居中限宽 316px、不自动聚焦搜索框且长模型名正确截断", () => {
    const origInnerWidthDescriptor = Object.getOwnPropertyDescriptor(window, "innerWidth");
    const origVisualViewportDescriptor = Object.getOwnPropertyDescriptor(window, "visualViewport");
    Object.defineProperty(window, "innerWidth", {
      configurable: true,
      writable: true,
      value: 340,
    });
    Object.defineProperty(window, "visualViewport", {
      configurable: true,
      writable: true,
      value: {
        width: 340,
        height: 700,
        offsetLeft: 0,
        offsetTop: 0,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      },
    });
    mockMatchMedia({
      "(pointer: coarse)": true,
      "(prefers-reduced-motion: reduce)": true,
    });

    const longModelName = "minimaxai/minimax-m3.1-flash-ultra-long-model-identifier-preview";
    const models: ModelInfo[] = Array.from({ length: 10 }, (_, idx) => ({
      id: `m-${idx}`,
      wireId: idx === 0 ? longModelName : `model-${idx}`,
      name: idx === 0 ? longModelName : `模型 ${idx}`,
      providerId: idx < 5 ? "p-1" : "p-2",
      providerName: idx < 5 ? "MiniMax" : "Anthropic",
      type: "CHAT",
    }));

    try {
      const { rerender } = render(<div data-testid="composer-anchor" />);
      const anchorEl = screen.getByTestId("composer-anchor");
      anchorEl.getBoundingClientRect = () => ({
        left: 16,
        top: 620,
        right: 52,
        bottom: 656,
        width: 36,
        height: 36,
        x: 16,
        y: 620,
        toJSON: () => ({}),
      });
      rerender(
        <div data-testid="composer-anchor">
          <ComposerModelPopover
            open
            onClose={vi.fn()}
            modelList={models}
            activeModel={models[0]}
            onSelectModel={vi.fn()}
          />
        </div>,
      );

      const searchInput = screen.getByPlaceholderText("搜索模型或提供商…");
      expect(document.activeElement).not.toBe(searchInput);

      const shell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement | null;
      expect(shell).not.toBeNull();
      expect(shell!.style.width).toBe("316px");
      expect(shell!.style.left).toBe("12px");

      const selectedOpt = screen.getByRole("option", { name: new RegExp(longModelName) });
      const titleSpan = within(selectedOpt).getByText(longModelName);
      expect(titleSpan.className).toContain("truncate");
      const checkWrapper = Array.from(selectedOpt.children).find(
        (el) => el.className.includes("shrink-0") && el.querySelector("svg") !== null,
      );
      expect(checkWrapper).toBeDefined();
    } finally {
      if (origInnerWidthDescriptor) {
        Object.defineProperty(window, "innerWidth", origInnerWidthDescriptor);
      }
      if (origVisualViewportDescriptor) {
        Object.defineProperty(window, "visualViewport", origVisualViewportDescriptor);
      } else {
        delete (window as { visualViewport?: unknown }).visualViewport;
      }
    }
  });
});
