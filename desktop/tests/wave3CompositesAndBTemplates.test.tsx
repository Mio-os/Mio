import { forwardRef, memo } from "react";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ModelInfo } from "@/api/types";
import type { MioBackendClient } from "@/api/client";
import {
  ConfirmDialog,
  DetailPanelHeader,
  dismissToast,
  EmptyState,
  EntityIcon,
  ErrorBoundary,
  FieldLabel,
  InteractiveSurfaceCard,
  isStylePackId,
  MasterDetailLayout,
  MenuDivider,
  MenuSubHeader,
  OptionSectionHeader,
  Popover,
  registerStylePack,
  resolveStylePack,
  SettingRow,
  ShimmerBox,
  showToast,
  StatusBanner,
  StatusDot,
  STYLE_PACK_COMPOSITE_KEYS,
  StylePackProvider,
  StylePackValidationError,
  StyleTuningPanel,
  SwitchRow,
  ToastHost,
  unregisterStylePack,
  useStylePackComposite,
  validateStylePackDefinition,
  type StylePack,
  type StylePackComposites,
  type StyleTuningSchema,
  type ToastItem,
} from "@/designsystem";
import {
  computeTargetRect,
  parseCssDurationMs,
  stepCriticalSpring,
} from "@/designsystem/components/popoverMath";
import {
  DisconnectedCard,
  HostDirectoryBrowserPanel,
  ModelCapsule,
  ModelOptionList,
  NodeFilePreviewModal,
  PageStageShell,
  ThinkingLevelSelector,
} from "@/shared";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { useThemeStore } from "@/store/themeStore";

const EXPECTED_COMPOSITE_KEYS = [
  "Popover",
  "ToastHost",
  "ConfirmDialog",
  "DetailPanelHeader",
  "InteractiveSurfaceCard",
  "EntityIcon",
  "FieldLabel",
  "SettingRow",
  "SwitchRow",
  "StatusBanner",
  "StatusDot",
  "OptionSectionHeader",
  "MenuDivider",
  "MenuSubHeader",
  "ShimmerBox",
] as const;

function makeCustomPack(
  id: string,
  overrides: Partial<StylePack> = {},
): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    id,
    label: `Test ${id}`,
    description: `Wave 3 test pack ${id}`,
    ...overrides,
  };
}

function makeAllCustomComposites(tagPrefix = "probe"): StylePackComposites {
  return {
    Popover: (props) => (
      <div data-custom-composite="Popover" data-probe={tagPrefix} data-open={String(props.open)}>
        {props.open ? props.children : null}
      </div>
    ),
    ToastHost: ({ items, onDismiss }) => (
      <div data-custom-composite="ToastHost" data-probe={tagPrefix}>
        {items.map((item) => (
          <div key={item.id} data-custom-toast-id={item.id} data-custom-toast-tone={item.tone}>
            <span>{item.message}</span>
            <button type="button" onClick={() => onDismiss(item.id)}>
              dismiss-custom-{item.id}
            </button>
          </div>
        ))}
      </div>
    ),
    ConfirmDialog: (props) => (
      <div data-custom-composite="ConfirmDialog" data-probe={tagPrefix}>
        {props.title}
      </div>
    ),
    DetailPanelHeader: (props) => (
      <div data-custom-composite="DetailPanelHeader" data-probe={tagPrefix}>
        {props.title}
      </div>
    ),
    InteractiveSurfaceCard: (props) => (
      <button
        type="button"
        data-custom-composite="InteractiveSurfaceCard"
        data-probe={tagPrefix}
        onClick={props.onClick}
      >
        {props.children}
      </button>
    ),
    EntityIcon: (props) => (
      <span data-custom-composite="EntityIcon" data-probe={tagPrefix}>
        {props.name}
      </span>
    ),
    FieldLabel: (props) => (
      <div data-custom-composite="FieldLabel" data-probe={tagPrefix}>
        <span>{props.label}</span>
        {props.children}
      </div>
    ),
    SettingRow: (props) => (
      <div data-custom-composite="SettingRow" data-probe={tagPrefix}>
        <span>{props.label}</span>
        {props.children}
      </div>
    ),
    SwitchRow: (props) => (
      <div data-custom-composite="SwitchRow" data-probe={tagPrefix}>
        {props.label}
      </div>
    ),
    StatusBanner: (props) => (
      <div data-custom-composite="StatusBanner" data-probe={tagPrefix}>
        {props.error ?? props.notice}
      </div>
    ),
    StatusDot: (props) => (
      <span data-custom-composite="StatusDot" data-probe={tagPrefix} data-tone={props.tone} />
    ),
    OptionSectionHeader: (props) => (
      <div data-custom-composite="OptionSectionHeader" data-probe={tagPrefix}>
        {props.label}
      </div>
    ),
    MenuDivider: () => <hr data-custom-composite="MenuDivider" data-probe={tagPrefix} />,
    MenuSubHeader: (props) => (
      <button
        type="button"
        data-custom-composite="MenuSubHeader"
        data-probe={tagPrefix}
        onClick={props.onBack}
      >
        {props.title}
      </button>
    ),
    ShimmerBox: () => <div data-custom-composite="ShimmerBox" data-probe={tagPrefix} />,
  };
}

const SAMPLE_MODELS: ModelInfo[] = [
  {
    id: "m1",
    wireId: "claude-sonnet-4",
    name: "Claude Sonnet 4",
    providerId: "p-anthropic",
    providerName: "Anthropic",
    type: "CHAT",
  },
  {
    id: "m2",
    wireId: "gpt-4.1",
    name: "GPT-4.1",
    providerId: "p-openai",
    providerName: "OpenAI",
    type: "CHAT",
  },
];

describe("Wave 3 Track D1: StylePackComposites 15 槽、渲染器校验、ToastHost 热切与 B 类模板纯化", () => {
  const registeredIds: string[] = [];

  afterEach(() => {
    useThemeStore.getState().setStyleKitId("mio_fluid");
    for (const id of registeredIds.splice(0)) {
      unregisterStylePack(id);
    }
    useNodeStore.setState({ client: null });
  });

  describe("T5: StylePackComposites 精确 15 槽契约与全量门面覆写派发", () => {
    it("STYLE_PACK_COMPOSITE_KEYS 精确锁定 15 键，且 15/15 公开门面全部命中自定义 OS 实现并支持热切", () => {
      expect([...STYLE_PACK_COMPOSITE_KEYS]).toEqual([...EXPECTED_COMPOSITE_KEYS]);
      expect(STYLE_PACK_COMPOSITE_KEYS).toHaveLength(15);

      const packA = makeCustomPack("wave3_probe_a", {
        composites: makeAllCustomComposites("pack-a"),
      });
      const packB = makeCustomPack("wave3_probe_b", {
        composites: makeAllCustomComposites("pack-b"),
      });

      function CompositeHookProbe() {
        const fn = useStylePackComposite("ConfirmDialog");
        return <span data-testid="hook-has-override">{String(typeof fn === "function")}</span>;
      }

      function AllCompositesHarness() {
        return (
          <div>
            <CompositeHookProbe />
            <Popover open={true} onClose={vi.fn()}>
              <span>pop-body</span>
            </Popover>
            <ToastHost />
            <ConfirmDialog open={true} title="确认标题" onConfirm={vi.fn()} onClose={vi.fn()} />
            <DetailPanelHeader title="详情顶栏" />
            <InteractiveSurfaceCard>交互卡片</InteractiveSurfaceCard>
            <EntityIcon name="Mio" />
            <FieldLabel label="字段标签">
              <span>child</span>
            </FieldLabel>
            <SettingRow label="设置行">
              <span>ctrl</span>
            </SettingRow>
            <SwitchRow label="开关行" checked={true} onChange={vi.fn()} />
            <StatusBanner notice="提示横幅" />
            <StatusDot tone="success" />
            <OptionSectionHeader label="分组头" />
            <MenuDivider />
            <MenuSubHeader title="二级返回" onBack={vi.fn()} />
            <ShimmerBox />
          </div>
        );
      }

      const view = render(
        <StylePackProvider pack={packA}>
          <AllCompositesHarness />
        </StylePackProvider>,
      );

      act(() => {
        showToast("T5 探针消息", "info", 60_000);
      });

      expect(screen.getByTestId("hook-has-override")).toHaveTextContent("true");

      for (const key of EXPECTED_COMPOSITE_KEYS) {
        const el = view.container.querySelector(`[data-custom-composite="${key}"]`);
        expect(el, `Composite slot "${key}" must dispatch to custom StylePack override`).not.toBeNull();
        expect(el).toHaveAttribute("data-probe", "pack-a");
      }

      // 热切到 packB：全部 15 个槽立刻切换为 pack-b，无过期缓存
      view.rerender(
        <StylePackProvider pack={packB}>
          <AllCompositesHarness />
        </StylePackProvider>,
      );

      for (const key of EXPECTED_COMPOSITE_KEYS) {
        const el = view.container.querySelector(`[data-custom-composite="${key}"]`);
        expect(el, `Composite slot "${key}" must hot-swap to pack-b`).toHaveAttribute(
          "data-probe",
          "pack-b",
        );
      }

      // 清理队列
      const dismissBtn = view.container.querySelector("button[type='button']") as HTMLElement | null;
      if (dismissBtn && dismissBtn.textContent?.startsWith("dismiss-custom-")) {
        fireEvent.click(dismissBtn);
      }
      const toastEl = view.container.querySelector("[data-custom-toast-id]");
      if (toastEl) {
        const id = Number(toastEl.getAttribute("data-custom-toast-id"));
        act(() => dismissToast(id));
      }
    });
  });

  describe("T6: validateStylePackDefinition + registerStylePack 拒绝非法 controls/composites 且零脏注册", () => {
    it("拒绝非对象、非函数值与未知键（含 FakeComposite / FakeControl / 原型污染键），零脏注册", () => {
      const protoPollutedComposites = Object.defineProperty({}, "__proto__", {
        value: () => null,
        enumerable: true,
      });

      const invalidCases: Array<{ id: string; patch: Record<string, unknown>; expectedPath: string }> = [
        {
          id: "wave3_bad_comp_num",
          patch: { composites: { Popover: 42 } },
          expectedPath: "composites.Popover",
        },
        {
          id: "wave3_bad_comp_str",
          patch: { composites: { StatusDot: "span" } },
          expectedPath: "composites.StatusDot",
        },
        {
          id: "wave3_bad_comp_obj",
          patch: { composites: { ShimmerBox: {} } },
          expectedPath: "composites.ShimmerBox",
        },
        {
          id: "wave3_bad_comp_spoof_memo",
          patch: { composites: { ShimmerBox: { $$typeof: Symbol.for("react.memo"), type: "div" } } },
          expectedPath: "composites.ShimmerBox",
        },
        {
          id: "wave3_bad_comp_unknown",
          patch: { composites: { FakeComposite: () => null } },
          expectedPath: "composites.FakeComposite",
        },
        {
          id: "wave3_bad_comp_constructor",
          patch: { composites: { constructor: () => null } },
          expectedPath: "composites.constructor",
        },
        {
          id: "wave3_bad_comp_proto",
          patch: { composites: protoPollutedComposites },
          expectedPath: "composites.__proto__",
        },
        {
          id: "wave3_bad_comp_non_obj",
          patch: { composites: ["bad"] },
          expectedPath: "composites",
        },
        {
          id: "wave3_bad_ctrl_unknown",
          patch: { controls: { FakeControl: () => null } },
          expectedPath: "controls.FakeControl",
        },
        {
          id: "wave3_bad_ctrl_non_fn",
          patch: { controls: { Button: "not-a-component" } },
          expectedPath: "controls.Button",
        },
      ];

      for (const tc of invalidCases) {
        const badPack = makeCustomPack(tc.id, tc.patch as Partial<StylePack>);
        const issues = validateStylePackDefinition(badPack);
        expect(
          issues.some((i) => i.path === tc.expectedPath),
          `Expected validation issue at "${tc.expectedPath}" for ${tc.id}, got: ${JSON.stringify(issues)}`,
        ).toBe(true);

        expect(() => registerStylePack(badPack)).toThrow(StylePackValidationError);
        expect(isStylePackId(tc.id)).toBe(false);
      }

      // 正例：合法函数组件、React.memo 与 React.forwardRef 覆写均可正常通过校验并注册
      const MemoShimmer = memo(function MemoShimmer() {
        return <div data-testid="valid-memo-shimmer" />;
      });
      const ForwardedCard = forwardRef<HTMLButtonElement, { children?: React.ReactNode }>(
        function ForwardedCard(props, ref) {
          return (
            <button ref={ref} type="button">
              {props.children}
            </button>
          );
        },
      );
      const validId = "wave3_valid_comp_pack";
      registeredIds.push(validId);
      const baseComposites = resolveStylePack("mio_fluid").composites;
      const validPack = makeCustomPack(validId, {
        composites: {
          ...baseComposites,
          ShimmerBox: MemoShimmer,
          InteractiveSurfaceCard: ForwardedCard,
        },
      });
      expect(validateStylePackDefinition(validPack)).toEqual([]);
      expect(() => registerStylePack(validPack)).not.toThrow();
      expect(isStylePackId(validId)).toBe(true);
    });
  });

  describe("T7: ToastHost 无头队列热切风格包保真与 onDismiss 清除", () => {
    it("showToast 入队后热切带自定义 ToastHost 槽的风格包，队列不丢且 onDismiss 可正常清除", () => {
      const receivedItems: Array<readonly ToastItem[]> = [];
      const baseComposites = resolveStylePack("mio_fluid").composites;
      const customToastPack = makeCustomPack("wave3_toast_custom", {
        composites: {
          ...baseComposites,
          ToastHost: ({ items, onDismiss }) => {
            receivedItems.push(items);
            return (
              <div data-testid="custom-bottom-toast-host" data-position="bottom">
                {items.map((item) => (
                  <div key={item.id} data-testid={`toast-item-${item.id}`} data-tone={item.tone}>
                    <span>{item.message}</span>
                    <button
                      type="button"
                      aria-label={`关闭-${item.message}`}
                      onClick={() => onDismiss(item.id)}
                    >
                      x
                    </button>
                  </div>
                ))}
              </div>
            );
          },
        },
      });

      const defaultPack = resolveStylePack("mio_fluid");
      const view = render(
        <StylePackProvider pack={defaultPack}>
          <ToastHost />
        </StylePackProvider>,
      );

      // 1. 在默认包下入队
      act(() => {
        showToast("hi-hot-swap", "success", 60_000);
      });
      expect(screen.getByText("hi-hot-swap")).toBeInTheDocument();

      // 2. 热切为自定义 ToastHost 风格包：同一条消息无缝保留并传给自定义宿主
      view.rerender(
        <StylePackProvider pack={customToastPack}>
          <ToastHost />
        </StylePackProvider>,
      );

      const customHost = screen.getByTestId("custom-bottom-toast-host");
      expect(customHost).toHaveAttribute("data-position", "bottom");
      expect(customHost).toHaveTextContent("hi-hot-swap");
      expect(
        receivedItems.at(-1)?.some((t) => t.message === "hi-hot-swap" && t.tone === "success"),
      ).toBe(true);

      // 3. 通过自定义宿主传入的 onDismiss 清除
      fireEvent.click(screen.getByRole("button", { name: "关闭-hi-hot-swap" }));
      expect(screen.queryByText("hi-hot-swap")).not.toBeInTheDocument();
      view.unmount();

      // 4. 无 Provider 时通过 useThemeStore.setStyleKitId 全局热切，队列同样保真且 onDismiss 可清除
      registeredIds.push(customToastPack.id);
      registerStylePack(customToastPack);
      const globalView = render(<ToastHost />);
      act(() => {
        showToast("global-hot-swap", "error", 60_000);
      });
      expect(screen.getByText("global-hot-swap")).toBeInTheDocument();

      act(() => {
        useThemeStore.getState().setStyleKitId(customToastPack.id);
      });
      expect(screen.getByTestId("custom-bottom-toast-host")).toHaveTextContent("global-hot-swap");
      fireEvent.click(screen.getByRole("button", { name: "关闭-global-hot-swap" }));
      expect(screen.queryByText("global-hot-swap")).not.toBeInTheDocument();
      globalView.unmount();
    });
  });

  describe("T8: 14 份纯化后的 B 类业务/布局模板与 ErrorBoundary 交互回归", () => {
    it("MasterDetailLayout + EmptyState + StyleTuningPanel 渲染与交互正常", () => {
      const onChange = vi.fn();
      const onReset = vi.fn();
      const schema: StyleTuningSchema = [
        { kind: "boolean", key: "dense", label: "紧凑模式", section: "display", defaultValue: false },
        {
          kind: "enum",
          key: "shape",
          label: "形态",
          section: "surface",
          defaultValue: "soft",
          options: [
            { value: "soft", label: "柔和" },
            { value: "crisp", label: "利落" },
          ],
        },
      ];

      render(
        <div>
          <MasterDetailLayout
            listTitle="测试列表"
            listEmpty={true}
            listContent={null}
            emptyIcon="Assistant"
            emptyLabel="列表为空"
          />
          <EmptyState size="panel" icon="Model" label="模型空态" />
          <StyleTuningPanel
            schema={schema}
            values={{ dense: false, shape: "soft" }}
            isCustomized={true}
            onChange={onChange}
            onReset={onReset}
            defaultExpanded={true}
          />
        </div>,
      );

      expect(screen.getByText("列表为空")).toBeInTheDocument();
      expect(screen.getByText("模型空态")).toBeInTheDocument();
      // EmptyState panel icon 走 Surface slot="badge"
      expect(document.querySelector(".mio-slot-badge")).not.toBeNull();

      fireEvent.click(screen.getByText("紧凑模式"));
      expect(onChange).toHaveBeenCalledWith("dense", true);
      fireEvent.click(screen.getByRole("button", { name: "利落" }));
      expect(onChange).toHaveBeenCalledWith("shape", "crisp");
      fireEvent.click(screen.getByRole("button", { name: "恢复默认" }));
      expect(onReset).toHaveBeenCalledTimes(1);
    });

    it("ModelCapsule + ModelOptionList + ThinkingLevelSelector + DisconnectedCard 交互回归", () => {
      const onSelectModel = vi.fn();
      const onSelectThinking = vi.fn();
      const openSettingsSpy = vi.fn();
      useNavStore.setState({ openSettingsSection: openSettingsSpy } as never);

      render(
        <div>
          <ModelCapsule modelName="Claude Sonnet 4" wireId="claude-sonnet-4" />
          <ModelCapsule modelName="" noneText="未选择模型" />
          <ModelOptionList
            models={SAMPLE_MODELS}
            selectedModelId="m1"
            onSelect={onSelectModel}
            searchable={true}
          />
          <ThinkingLevelSelector
            levels={[
              { label: "自动", value: "auto" },
              { label: "深度", value: "high" },
            ]}
            selectedIndex={0}
            onSelect={onSelectThinking}
          />
          <DisconnectedCard />
        </div>,
      );

      expect(screen.getAllByText("Claude Sonnet 4").length).toBeGreaterThanOrEqual(2);
      expect(screen.getByText("未选择模型")).toBeInTheDocument();

      // 搜索过滤并选中
      fireEvent.change(screen.getByRole("textbox", { name: "搜索模型或提供商" }), {
        target: { value: "GPT" },
      });
      fireEvent.click(screen.getByRole("option", { name: /GPT-4\.1/ }));
      expect(onSelectModel).toHaveBeenCalledWith("m2");

      fireEvent.click(screen.getByRole("option", { name: "深度" }));
      expect(onSelectThinking).toHaveBeenCalledWith(1);

      fireEvent.click(screen.getByRole("button", { name: "去连接" }));
      expect(openSettingsSpy).toHaveBeenCalledWith("nodes");
    });

    it("HostDirectoryBrowserPanel + NodeFilePreviewModal 错误态走 StatusBanner 且顶栏走 DetailPanelHeader", async () => {
      const onBrowse = vi.fn();
      const onRefresh = vi.fn();
      const onCreate = vi.fn(async () => {});

      const baseComposites = resolveStylePack("mio_fluid").composites;
      const probePack = makeCustomPack("wave3_b_a_check", {
        composites: {
          ...baseComposites,
          DetailPanelHeader: (props) => (
            <div data-testid="probe-detail-header">
              <span>{props.title}</span>
              {props.actions}
            </div>
          ),
          StatusBanner: (props) => (
            <div data-testid="probe-status-banner" data-status={props.error ? "error" : "info"}>
              {props.error ?? props.notice}
            </div>
          ),
        },
      });

      const fakeClient = {
        statNodeFile: vi.fn(async () => {
          throw new Error("权限不足：无法读取目标文件");
        }),
        readNodeFileText: vi.fn(),
        fetchNodeFileRaw: vi.fn(),
      } as unknown as MioBackendClient;
      useNodeStore.setState({ client: fakeClient });

      render(
        <StylePackProvider pack={probePack}>
          <HostDirectoryBrowserPanel
            title="选择工作区目录"
            loaded={true}
            loading={false}
            creating={false}
            roots={{ defaultPath: "/home/mio", roots: [{ id: "r1", label: "主目录", path: "/home/mio" }] }}
            listing={{
              currentPath: "/home/mio/projects",
              parentPath: "/home/mio",
              canCreate: true,
              entries: [],
            }}
            errorText="目录读取超时"
            onBrowse={onBrowse}
            onRefresh={onRefresh}
            onCreateDirectory={onCreate}
          />
          <NodeFilePreviewModal open={true} path="/tmp/secret.txt" onClose={vi.fn()} />
        </StylePackProvider>,
      );

      // HostDirectoryBrowserPanel 与 NodeFilePreviewModal 顶栏均走 DetailPanelHeader
      expect(screen.getAllByTestId("probe-detail-header").length).toBeGreaterThanOrEqual(2);
      // 错误展示均走 StatusBanner
      expect(screen.getByText("目录读取超时")).toBeInTheDocument();
      fireEvent.click(screen.getByRole("button", { name: "重试" }));
      expect(onRefresh).toHaveBeenCalledTimes(1);

      fireEvent.click(screen.getByRole("button", { name: "主目录" }));
      expect(onBrowse).toHaveBeenCalledWith("/home/mio");

      await waitFor(() => {
        expect(screen.getByText("权限不足：无法读取目标文件")).toBeInTheDocument();
      });
      expect(screen.getAllByTestId("probe-status-banner").length).toBeGreaterThanOrEqual(2);
    });

    it("ErrorBoundary 兜底 UI 走 Surface(card) 与 Button 重试", () => {
      const consoleErrorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
      let shouldThrow = true;
      function FlakyChild() {
        if (shouldThrow) throw new Error("渲染崩溃探针");
        return <div>恢复成功</div>;
      }

      render(
        <ErrorBoundary compact>
          <FlakyChild />
        </ErrorBoundary>,
      );

      expect(screen.getByText("页面渲染发生异常")).toBeInTheDocument();
      expect(screen.getByText("渲染崩溃探针")).toBeInTheDocument();
      expect(document.querySelector(".mio-slot-card")).not.toBeNull();

      shouldThrow = false;
      fireEvent.click(screen.getByRole("button", { name: "重试" }));
      expect(screen.getByText("恢复成功")).toBeInTheDocument();
      consoleErrorSpy.mockRestore();
    });

    it("PageStageShell 在 bleedUnderTopChrome=true 时剥离自定义 scrollClassName 中的 pt-* / sm:pt-* 并保留非顶部内边距", () => {
      render(
        <PageStageShell
          bleedUnderTopChrome={true}
          scrollClassName="px-mio-base pb-mio-lg pt-mio-sm sm:pt-mio-lg"
        >
          <div data-testid="bleed-stage-content">stage</div>
        </PageStageShell>,
      );

      const scroller = screen.getByTestId("bleed-stage-content").parentElement!.parentElement!;
      expect(scroller.className).toContain("px-mio-base");
      expect(scroller.className).toContain("pb-mio-lg");
      expect(scroller.className).toContain("pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]");
      expect(scroller.className).not.toMatch(/(?:^|\s)pt-mio-sm(?:\s|$)/);
      expect(scroller.className).not.toMatch(/(?:^|\s)sm:pt-mio-lg(?:\s|$)/);
    });
  });

  describe("T13: Popover 拆分 popoverMath.ts 与 FormComposites 导出及定位回归", () => {
    it("popoverMath 纯数学函数（临界阻尼弹簧、视口碰撞钳位、时长解析）稳定精确", () => {
      expect(parseCssDurationMs("140ms")).toBe(140);
      expect(parseCssDurationMs("0.25s")).toBe(250);
      expect(parseCssDurationMs("")).toBeNull();

      // 临界阻尼弹簧（ζ=1）从 0 向 1 演进，单调逼近且无超调
      let pos = 0;
      let vel = 0;
      for (let i = 0; i < 60; i++) {
        [pos, vel] = stepCriticalSpring(pos, vel, 1, 520, 1 / 60);
        expect(pos).toBeGreaterThanOrEqual(0);
        expect(pos).toBeLessThanOrEqual(1.0001);
      }
      expect(pos).toBeGreaterThan(0.99);

      // 目标矩形靠近右边界时自动钳位防溢出
      const target = computeTargetRect(
        { left: 980, top: 40, right: 1010, bottom: 72, width: 30, height: 32 },
        260,
        200,
        "left",
        "bottom",
      );
      expect(target.right).toBeLessThanOrEqual(1024);
      expect(target.left).toBeGreaterThanOrEqual(0);
      expect(target.top).toBeGreaterThan(72);
    });

    it("FormComposites 四大复合组件（FieldLabel / SettingRow / SwitchRow / StatusBanner）公开导出与交互完好", () => {
      const onToggle = vi.fn();
      const onDismiss = vi.fn();
      render(
        <div>
          <FieldLabel label="接口地址" hint="支持 HTTP/HTTPS">
            <span>input-slot</span>
          </FieldLabel>
          <SettingRow label="自动保存" description="变更后立即落盘">
            <span>row-ctrl</span>
          </SettingRow>
          <SwitchRow label="启用同步" checked={false} onChange={onToggle} />
          <StatusBanner notice="已保存" noticeTone="success" onDismiss={onDismiss} />
        </div>,
      );

      expect(screen.getByText("接口地址")).toBeInTheDocument();
      expect(screen.getByText("支持 HTTP/HTTPS")).toBeInTheDocument();
      expect(screen.getByText("自动保存")).toBeInTheDocument();
      fireEvent.click(screen.getByText("启用同步"));
      expect(onToggle).toHaveBeenCalledWith(true);
      fireEvent.click(screen.getByRole("button", { name: "关闭提示" }));
      expect(onDismiss).toHaveBeenCalledTimes(1);
    });
  });
});
