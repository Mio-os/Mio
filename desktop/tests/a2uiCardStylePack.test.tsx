import fs from "node:fs";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { setDevStylePacksEnabled } from "@/designsystem";
import { A2uiCard } from "@/shared";
import { MIO_A2UI_CATALOG_V09, MIO_A2UI_CATALOG_V1 } from "@/shared/render/a2uiMioCatalog";
import { useThemeStore } from "@/store/themeStore";
// @ts-expect-error ESM 门禁扫描脚本无 .d.ts 声明
import { scanStylePurityForFile } from "../scripts/stylePurityScanner.mjs";

const SHARED_ROOT = path.resolve(__dirname, "../src/shared");
const SRC_ROOT = path.resolve(__dirname, "../src");

const V09_ALL_CONTROLS_RAW = `<a2ui-json>${JSON.stringify([
  {
    version: "v0.9",
    createSurface: {
      surfaceId: "s-v09",
      catalogId: "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json",
    },
  },
  {
    version: "v0.9",
    updateDataModel: {
      surfaceId: "s-v09",
      path: "/form",
      value: { note: "hello", agree: false, level: 40, tags: ["alpha"] },
    },
  },
  {
    version: "v0.9",
    updateComponents: {
      surfaceId: "s-v09",
      components: [
        { id: "root", component: "Card", child: "col" },
        { id: "col", component: "Column", children: ["field", "check", "slider", "picker", "divider", "tabs", "submit"] },
        { id: "field", component: "TextField", label: "备注说明", value: { path: "/form/note" } },
        { id: "check", component: "CheckBox", label: "启用通知", value: { path: "/form/agree" } },
        { id: "slider", component: "Slider", label: "音量等级", min: 0, max: 100, value: { path: "/form/level" } },
        {
          id: "picker",
          component: "ChoicePicker",
          label: "标签选择",
          variant: "multipleSelection",
          displayStyle: "chips",
          options: [
            { label: "Alpha", value: "alpha" },
            { label: "Beta", value: "beta" },
          ],
          value: { path: "/form/tags" },
        },
        { id: "divider", component: "Divider", axis: "horizontal" },
        {
          id: "tabs",
          component: "Tabs",
          tabs: [
            { title: "概览页", child: "tab1" },
            { title: "详情页", child: "tab2" },
          ],
        },
        { id: "tab1", component: "Text", text: "第一页内容" },
        { id: "tab2", component: "Text", text: "第二页内容" },
        {
          id: "submit",
          component: "Button",
          variant: "primary",
          child: "submit_label",
          action: {
            event: {
              name: "submit_v09",
              context: { note: { path: "/form/note" }, agree: { path: "/form/agree" } },
            },
          },
        },
        { id: "submit_label", component: "Text", text: "提交 v0.9" },
      ],
    },
  },
])}</a2ui-json>`;

const V10_ALL_CONTROLS_RAW = `<a2ui-json>${JSON.stringify([
  {
    version: "1.0",
    createSurface: {
      surfaceId: "s-v10",
      catalogId: "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json",
    },
  },
  {
    version: "1.0",
    updateDataModel: {
      surfaceId: "s-v10",
      path: "/v1",
      value: { title: "init", enabled: false, score: 25, mode: ["fast"] },
    },
  },
  {
    version: "1.0",
    updateComponents: {
      surfaceId: "s-v10",
      components: [
        { id: "root", component: "Card", child: "col" },
        { id: "col", component: "Column", children: ["field", "check", "slider", "picker", "divider", "tabs", "submit"] },
        { id: "field", component: "TextField", label: "任务标题", placeholder: "请输入任务标题", value: { "@path": "/v1/title" } },
        { id: "check", component: "CheckBox", label: "自动执行", value: { "@path": "/v1/enabled" } },
        { id: "slider", component: "Slider", label: "优先级", min: 0, max: 100, steps: 4, value: { "@path": "/v1/score" } },
        {
          id: "picker",
          component: "ChoicePicker",
          label: "运行模式",
          variant: "mutuallyExclusive",
          displayStyle: "checkbox",
          options: [
            { label: "极速", value: "fast" },
            { label: "精准", value: "accurate" },
          ],
          value: { "@path": "/v1/mode" },
        },
        { id: "divider", component: "Divider", axis: "horizontal" },
        {
          id: "tabs",
          component: "Tabs",
          tabs: [
            { title: "配置", child: "t1" },
            { title: "日志", child: "t2" },
          ],
        },
        { id: "t1", component: "Text", text: "v1 配置正文" },
        { id: "t2", component: "Text", text: "v1 日志正文" },
        {
          id: "submit",
          component: "Button",
          variant: "primary",
          child: "submit_txt",
          action: {
            event: {
              name: "submit_v10",
              context: {
                title: { "@path": "/v1/title" },
                enabled: { "@path": "/v1/enabled" },
                score: { "@path": "/v1/score" },
                mode: { "@path": "/v1/mode" },
              },
            },
          },
        },
        { id: "submit_txt", component: "Text", text: "提交 v1.0" },
      ],
    },
  },
])}</a2ui-json>`;

const V09_MINIMAL_BUTTON_RAW = `<a2ui-json>${JSON.stringify([
  { version: "v0.9", createSurface: { surfaceId: "s-min-09", catalogId: "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json" } },
  {
    version: "v0.9",
    updateComponents: {
      surfaceId: "s-min-09",
      components: [
        { id: "root", component: "Button", child: "lbl", action: { event: { name: "ping_09" } } },
        { id: "lbl", component: "Text", text: "Ping 0.9" },
      ],
    },
  },
])}</a2ui-json>`;

const V10_MINIMAL_BUTTON_RAW = `<a2ui-json>${JSON.stringify([
  { version: "1.0", createSurface: { surfaceId: "s-min-10", catalogId: "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json" } },
  {
    version: "1.0",
    updateComponents: {
      surfaceId: "s-min-10",
      components: [
        { id: "root", component: "Button", child: "lbl", action: { event: { name: "ping_10" } } },
        { id: "lbl", component: "Text", text: "Ping 1.0" },
      ],
    },
  },
])}</a2ui-json>`;

function collectSharedTsxFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...collectSharedTsxFiles(full));
    else if (entry.name.endsWith(".tsx")) out.push(full);
  }
  return out.sort();
}

describe("Task D3 (T07): A2uiCard Mio 单例目录覆写 + shared/ 20 条视觉纯度清零", () => {
  beforeEach(async () => {
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setColorMode("light");
    useThemeStore.getState().setStyleKitId("mio_fluid");
  });

  afterEach(async () => {
    cleanup();
    vi.restoreAllMocks();
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    useThemeStore.getState().reloadFromStorage();
  });

  it("v0.9 与 v1.0 全 8 类覆写控件在 dev_brutalist 下真实走 BrutalistButton 并响应交互、双向绑定与热切包", async () => {
    await setDevStylePacksEnabled(true);
    act(() => {
      useThemeStore.getState().setStyleKitId("dev_brutalist");
    });

    // 1. A2UI v0.9 全 8 类控件与热切包
    const onActionV09 = vi.fn();
    const view09 = render(<A2uiCard raw={V09_ALL_CONTROLS_RAW} onAction={onActionV09} />);

    const submitV09Btn = await waitFor(() => screen.getByRole("button", { name: "提交 v0.9" }));
    expect(submitV09Btn).toHaveAttribute("data-brutalist-control", "Button");
    expect(view09.container.querySelector(".mio-slot-card")).not.toBeNull();
    expect(view09.container.querySelector("hr[aria-orientation='horizontal']")).not.toBeNull();

    const rootCardEl = view09.container.firstElementChild as HTMLElement;
    expect(rootCardEl.style.getPropertyValue("--a2ui-color-primary")).toBe("var(--mio-accent)");
    expect(rootCardEl.style.getPropertyValue("--a2ui-color-surface")).toBe("var(--mio-surface)");

    const noteInput = screen.getByLabelText("备注说明") as HTMLInputElement;
    expect(noteInput.className).toContain("mio-field");
    fireEvent.change(noteInput, { target: { value: "updated-note" } });
    expect(noteInput.value).toBe("updated-note");

    const agreeSwitch = screen.getByRole("switch", { name: "启用通知" });
    expect(agreeSwitch).toHaveAttribute("aria-checked", "false");
    fireEvent.click(agreeSwitch);
    expect(agreeSwitch).toHaveAttribute("aria-checked", "true");

    const volumeSlider = screen.getByLabelText("音量等级") as HTMLInputElement;
    fireEvent.change(volumeSlider, { target: { value: "75" } });
    expect(volumeSlider.value).toBe("75");

    const betaChip = screen.getByRole("button", { name: "Beta" });
    expect(betaChip).toHaveAttribute("aria-pressed", "false");
    fireEvent.click(betaChip);
    expect(betaChip).toHaveAttribute("aria-pressed", "true");

    expect(await screen.findByText("第一页内容")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("tab", { name: "详情页" }));
    expect(await screen.findByText("第二页内容")).toBeInTheDocument();

    fireEvent.click(submitV09Btn);
    await waitFor(() => expect(onActionV09).toHaveBeenCalledTimes(1));
    expect(onActionV09.mock.calls[0][0]).toContain('"name":"submit_v09"');
    expect(onActionV09.mock.calls[0][0]).toContain('"note":"updated-note"');
    expect(onActionV09.mock.calls[0][0]).toContain('"agree":true');

    // 热切包：无需卸载重建即同步切换 BrutalistButton
    act(() => {
      useThemeStore.getState().setStyleKitId("mio_fluid");
    });
    expect(await screen.findByRole("button", { name: "提交 v0.9" })).not.toHaveAttribute(
      "data-brutalist-control",
    );
    act(() => {
      useThemeStore.getState().setStyleKitId("dev_brutalist");
    });
    expect(await screen.findByRole("button", { name: "提交 v0.9" })).toHaveAttribute(
      "data-brutalist-control",
      "Button",
    );
    view09.unmount();

    // 2. A2UI v1.0 全 8 类控件（placeholder / steps / mutuallyExclusive / @path 双向绑定）
    const onActionV10 = vi.fn();
    render(<A2uiCard raw={V10_ALL_CONTROLS_RAW} onAction={onActionV10} />);

    const submitV10Btn = await waitFor(() => screen.getByRole("button", { name: "提交 v1.0" }));
    expect(submitV10Btn).toHaveAttribute("data-brutalist-control", "Button");

    fireEvent.change(screen.getByPlaceholderText("请输入任务标题"), { target: { value: "release-d3" } });
    fireEvent.click(screen.getByRole("switch", { name: "自动执行" }));
    fireEvent.change(screen.getByLabelText("优先级"), { target: { value: "50" } });
    fireEvent.click(screen.getByRole("tab", { name: "精准" }));
    fireEvent.click(screen.getByRole("tab", { name: "日志" }));
    expect(await screen.findByText("v1 日志正文")).toBeInTheDocument();

    fireEvent.click(submitV10Btn);
    await waitFor(() => expect(onActionV10).toHaveBeenCalledTimes(1));
    const payload = onActionV10.mock.calls[0][0] as string;
    expect(payload).toContain('"name":"submit_v10"');
    expect(payload).toContain('"title":"release-d3"');
    expect(payload).toContain('"enabled":true');
    expect(payload).toContain('"score":50');
    expect(payload).toContain('"accurate"');
  });

  it("重复挂载/卸载 5 次并切包后，MIO_A2UI_CATALOG_V09/V1 Button 引用严格相等且 customElements.define 零泄漏", async () => {
    await setDevStylePacksEnabled(true);
    const defineSpy = vi.spyOn(window.customElements, "define");

    const warmup = render(
      <>
        <A2uiCard raw={V09_MINIMAL_BUTTON_RAW} />
        <A2uiCard raw={V10_MINIMAL_BUTTON_RAW} />
      </>,
    );
    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Ping 0.9" })).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Ping 1.0" })).toBeInTheDocument();
    });
    const initialBtnV09 = MIO_A2UI_CATALOG_V09.components.get("Button");
    const initialBtnV1 = MIO_A2UI_CATALOG_V1.components.get("Button");
    expect(initialBtnV09).toBeDefined();
    expect(initialBtnV1).toBeDefined();
    const defineCountAfterWarmup = defineSpy.mock.calls.length;
    warmup.unmount();

    const packCycle = ["dev_brutalist", "mio_fluid", "mio_neumorphism", "mio_liquid_glass", "dev_brutalist"] as const;
    for (const packId of packCycle) {
      act(() => {
        useThemeStore.getState().setStyleKitId(packId);
      });
      const view = render(
        <>
          <A2uiCard raw={V09_MINIMAL_BUTTON_RAW} />
          <A2uiCard raw={V10_MINIMAL_BUTTON_RAW} />
        </>,
      );
      const b09 = await waitFor(() => screen.getByRole("button", { name: "Ping 0.9" }));
      const b10 = screen.getByRole("button", { name: "Ping 1.0" });
      if (packId === "dev_brutalist") {
        expect(b09).toHaveAttribute("data-brutalist-control", "Button");
        expect(b10).toHaveAttribute("data-brutalist-control", "Button");
      } else {
        expect(b09).not.toHaveAttribute("data-brutalist-control");
        expect(b10).not.toHaveAttribute("data-brutalist-control");
      }
      view.unmount();
    }

    expect(MIO_A2UI_CATALOG_V09.components.get("Button")).toBe(initialBtnV09);
    expect(MIO_A2UI_CATALOG_V1.components.get("Button")).toBe(initialBtnV1);
    expect(defineSpy.mock.calls.length).toBe(defineCountAfterWarmup);
  });

  it("desktop/src/shared/ 全量生产 .tsx 零 Gate #26 违规（含裸 rounded / shadow-* / 可见裸文本 input / Surface-as-button 单源校验）", () => {
    const gate26Hits: string[] = [];

    for (const absPath of collectSharedTsxFiles(SHARED_ROOT)) {
      const rel = path.relative(SRC_ROOT, absPath).replace(/\\/g, "/");
      const content = fs.readFileSync(absPath, "utf8");
      gate26Hits.push(...(scanStylePurityForFile(rel, content) as string[]));
    }

    expect(gate26Hits, `shared/ 残留 Gate #26 违规:\n${gate26Hits.join("\n")}`).toEqual([]);

    const poisoned = `
      export function Bad() {
        return (
          <div className="rounded shadow-md hover:shadow-lg">
            <input type="text" />
            <Surface as="button" slot="card" />
          </div>
        );
      }
    `;
    const poisonedHits = scanStylePurityForFile("shared/Bad.tsx", poisoned) as string[];
    expect(poisonedHits).toHaveLength(5);
    expect(poisonedHits.some((h) => h.includes("[bare-rounded]"))).toBe(true);
    expect(poisonedHits.filter((h) => h.includes("[raw-shadow]"))).toHaveLength(2);
    expect(poisonedHits.some((h) => h.includes("[raw-text-input]"))).toBe(true);
    expect(poisonedHits.some((h) => h.includes("[surface-as-button]"))).toBe(true);

    const clean = `
      export function Good() {
        return (
          <div className="rounded-mio-xs shadow-none shadow-[var(--mio-shadow-card)]">
            <ChoiceChip shape="rounded" selected={false}>ok</ChoiceChip>
            <input type="file" />
          </div>
        );
      }
    `;
    expect(scanStylePurityForFile("shared/Good.tsx", clean)).toEqual([]);
  });
});
