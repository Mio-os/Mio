import "@/bootstrapStyleSystem";
import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { configureGlobal } from "fast-check";
import { afterEach, vi } from "vitest";
import { initializeDesktopStyleSystem } from "@/bootstrapStyleSystem";
import { isStyleSystemInitialized } from "@/designsystem";

const fcNumRunsRaw = Number(process.env.FAST_CHECK_NUM_RUNS ?? "256");
const fcSeedRaw = process.env.FAST_CHECK_SEED;
configureGlobal({
  numRuns: Number.isFinite(fcNumRunsRaw) && fcNumRunsRaw > 0 ? Math.floor(fcNumRunsRaw) : 256,
  ...(fcSeedRaw !== undefined && fcSeedRaw !== "" && Number.isFinite(Number(fcSeedRaw))
    ? { seed: Number(fcSeedRaw) }
    : {}),
});

afterEach(() => {
  cleanup();
  if (!isStyleSystemInitialized()) {
    initializeDesktopStyleSystem();
  }
});

if (typeof window !== "undefined") {
  if (!window.matchMedia) {
    Object.defineProperty(window, "matchMedia", {
      writable: true,
      value: vi.fn().mockImplementation((query: string) => ({
        matches: false,
        media: query,
        onchange: null,
        addListener: vi.fn(),
        removeListener: vi.fn(),
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
        dispatchEvent: vi.fn(),
      })),
    });
  }

  if (typeof window.ResizeObserver === "undefined") {
    class MockResizeObserver {
      observe() {}
      unobserve() {}
      disconnect() {}
    }
    Object.defineProperty(window, "ResizeObserver", {
      writable: true,
      value: MockResizeObserver,
    });
  }

  if (typeof URL.createObjectURL !== "function") {
    URL.createObjectURL = vi.fn(() => "blob:mock-object-url");
  }
  if (typeof URL.revokeObjectURL !== "function") {
    URL.revokeObjectURL = vi.fn();
  }
}
