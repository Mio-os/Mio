import { afterEach, describe, expect, it, vi } from "vitest";
import { useLayoutStore } from "@/store/layoutStore";
import { hadPreviousNodeConnection, useNodeStore } from "@/store/nodeStore";
import { useObserverStore } from "@/store/observerStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

describe("Desktop stores survive localStorage QuotaExceeded / SecurityError", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("all 4 stores degrade cleanly to in-memory state when storage throws", () => {
    const warnSpy = vi.spyOn(console, "warn").mockImplementation(() => undefined);
    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new DOMException("blocked", "SecurityError");
    });
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new DOMException("quota exceeded", "QuotaExceededError");
    });
    vi.spyOn(Storage.prototype, "removeItem").mockImplementation(() => {
      throw new DOMException("blocked", "SecurityError");
    });

    expect(hadPreviousNodeConnection()).toBe(false);

    // layoutStore
    useLayoutStore.getState().setSidebarWidth(320);
    expect(useLayoutStore.getState().sidebarWidth).toBe(320);
    useLayoutStore.getState().resetChatColumnWidth();
    expect(useLayoutStore.getState().chatColumnWidth).toBeNull();

    // preferencesStore
    usePreferencesStore.getState().update("fontSize", 16);
    expect(usePreferencesStore.getState().fontSize).toBe(16);

    // themeStore
    useThemeStore.getState().setColorMode("dark");
    expect(useThemeStore.getState().colorMode).toBe("dark");
    useThemeStore.getState().selectPresetColor("pine_ink");
    expect(useThemeStore.getState().presetId).toBe("pine_ink");

    // nodeStore
    useNodeStore.getState().selectNode("node-mem-only");
    expect(useNodeStore.getState().activeNodeId).toBe("node-mem-only");
    useNodeStore.getState().disconnect();
    expect(useNodeStore.getState().status).toBe("disconnected");

    expect(warnSpy).toHaveBeenCalled();
  });

  it("observerStore caps tracked sessions to 32 with LRU eviction", () => {
    useObserverStore.getState().resetAll();
    for (let i = 0; i < 45; i += 1) {
      useObserverStore.getState().ingestServerEvent({
        seq: i + 1,
        timestampMs: 1000 + i,
        event: {
          type: "display_started",
          sessionId: `sess-${i}`,
          replyId: `r-${i}`,
        },
      });
    }
    const keys = Object.keys(useObserverStore.getState().bySession);
    expect(keys.length).toBe(32);
    expect(keys).not.toContain("sess-0");
    expect(keys).toContain("sess-44");
    useObserverStore.getState().resetAll();
  });
});
