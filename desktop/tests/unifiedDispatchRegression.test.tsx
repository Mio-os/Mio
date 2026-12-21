import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import {
  AppIcon,
  Badge,
  Button,
  Checkbox,
  Select,
  Slider,
  StatusDot,
  Surface,
  TextArea,
  TextInput,
  TOP_BAR_HEIGHT_PX,
  Z_CLASS,
  Z_LAYER,
  resolveModelIconUrl,
  resolvePetPackSpriteUrl,
  resolveProviderIconUrl,
} from "@/designsystem";
import { DisconnectedCard } from "@/shared";
import { sectionHasSubTabs } from "@/shell/routeRegistry";
import { SESSION_VIEW_ROUTES, useNavStore } from "@/store/navStore";
import { useThemeStore } from "@/store/themeStore";

describe("桌面端 UI 统一资源派发与 P0 逻辑修复回归测试", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    useNavStore.setState({ activePage: "chat", settingsSection: "preferences", settingsSubTab: null });
  });

  it("DisconnectedCard 在非设置页点击「去连接」时同步切页至设置 -> 服务器节点", () => {
    useNavStore.setState({ activePage: "creation", settingsSection: "preferences" });
    render(<DisconnectedCard />);

    fireEvent.click(screen.getByRole("button", { name: "去连接" }));

    const nav = useNavStore.getState();
    expect(nav.activePage).toBe("settings");
    expect(nav.settingsSection).toBe("nodes");
  });

  it("themeStore.resolvedMode 随浅深色切换与系统 prefers-color-scheme 变化即时同步", () => {
    const store = useThemeStore.getState();
    store.setColorMode("dark");
    expect(useThemeStore.getState().resolvedMode).toBe("dark");
    expect(document.documentElement.dataset.mode).toBe("dark");
    expect(document.documentElement.style.getPropertyValue("--mio-top-bar-inset")).toBe(
      `${TOP_BAR_HEIGHT_PX}px`,
    );

    store.setColorMode("light");
    expect(useThemeStore.getState().resolvedMode).toBe("light");
    expect(document.documentElement.dataset.mode).toBe("light");

    const origMatchMedia = window.matchMedia;
    vi.spyOn(window, "matchMedia").mockImplementation(
      (query: string) =>
        ({
          matches: query.includes("dark"),
          media: query,
          onchange: null,
          addListener: () => {},
          removeListener: () => {},
          addEventListener: () => {},
          removeEventListener: () => {},
          dispatchEvent: () => false,
        }) as MediaQueryList,
    );
    store.setColorMode("system");
    expect(useThemeStore.getState().resolvedMode).toBe("dark");
    window.matchMedia = origMatchMedia;
  });

  it("统一派发原语（Surface / FormControls / Badge / StatusDot / AppIcon）绑定统一材质与刻度 Token", () => {
    const onSlider = vi.fn();
    const onCheck = vi.fn();
    const { container } = render(
      <Surface as="section" slot="card" radius="lg" data-testid="surf">
        <AppIcon name="Settings" size="md" data-testid="ico" />
        <Badge tone="accent" size="sm">
          核心能力
        </Badge>
        <StatusDot tone="success" label="在线" />
        <TextInput aria-label="地址" mono defaultValue="http://127.0.0.1:8765" />
        <Select aria-label="协议" defaultValue="a">
          <option value="a">A</option>
        </Select>
        <TextArea aria-label="脚本" defaultValue="{}" />
        <Slider label="字号" min={12} max={20} value={14} onChange={onSlider} />
        <Checkbox label="启用" checked={false} onChange={onCheck} />
        <Button variant="primary" size="xs">
          新建
        </Button>
      </Surface>,
    );

    const surf = screen.getByTestId("surf");
    expect(surf.tagName).toBe("SECTION");
    expect(surf.className).toContain("mio-slot-card");
    expect(surf.className).toContain("rounded-[var(--mio-radius-lg)]");

    const ico = screen.getByTestId("ico");
    expect(ico.getAttribute("class")).toContain("h-[var(--mio-icon-md)]");

    expect(screen.getByLabelText("地址").className).toContain("mio-field");
    expect(screen.getByLabelText("协议").className).toContain("mio-select-field");
    expect(screen.getByLabelText("协议").tagName).toBe("BUTTON");
    expect(screen.getByLabelText("脚本").className).toContain("mio-field");

    fireEvent.change(screen.getByLabelText("字号"), { target: { value: "16" } });
    expect(onSlider).toHaveBeenCalledWith(16);

    fireEvent.click(screen.getByLabelText("启用"));
    expect(onCheck).toHaveBeenCalledWith(true);

    expect(container.querySelector(".mio-btn-primary")).not.toBeNull();
  });

  it("静态资源注册表、层级表与路由元数据保持单一真相源", () => {
    expect(resolveModelIconUrl("claude-color.svg")).toMatch(/\/icons\/model\/claude-color\.svg$/);
    expect(resolveProviderIconUrl("openai.svg")).toMatch(/\/icons\/provider\/openai\.svg$/);
    expect(resolvePetPackSpriteUrl("neon_cat.webp")).toMatch(/\/pet_packs\/neon_cat\.webp$/);

    expect(Z_LAYER.toast).toBeGreaterThan(Z_LAYER.modal);
    expect(Z_LAYER.modal).toBeGreaterThan(Z_LAYER.header);
    expect(Z_CLASS.toast).toBe("z-[60]");

    expect(sectionHasSubTabs("preferences")).toBe(true);
    expect(sectionHasSubTabs("providers")).toBe(true);
    expect(sectionHasSubTabs("prompts")).toBe(true);
    expect(sectionHasSubTabs("tools")).toBe(true);
    expect(sectionHasSubTabs("nodes")).toBe(false);
    expect(SESSION_VIEW_ROUTES.map((v) => v.id)).toEqual(["chat", "observer", "trace", "stats"]);
  });
});
