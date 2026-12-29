import fs from "node:fs";
import path from "node:path";
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { ModelInfo } from "@/api/types";
import {
  buildStyleKitCssRule,
  ChoiceChip,
  CornerCountBadge,
  EntityIcon,
  IconButton,
  ListRow,
  LoadableContent,
  OptionRow,
  OptionSectionHeader,
  ReadOnlyFieldRow,
  resolveStylePack,
  SectionLabel,
  Select,
  ShimmerBox,
} from "@/designsystem";
import {
  ModelCapsule,
  ModelOptionList,
  ModelSelect,
  ThinkingLevelSelector,
  groupModelsByProvider,
} from "@/shared";
import { ComposerModelPopover } from "@/features/chat/composer/ComposerModelPopover";
import { ConfigBoxPopover } from "@/features/chat/composer/ConfigBoxPopover";
import { SessionViewPopover } from "@/features/chat/composer/SessionViewPopover";
import { SessionConfigModal } from "@/features/chat/composer/sessionConfig/SessionConfigModal";

const DUPLICATE_PROVIDER_NAME_MODELS: ModelInfo[] = [
  {
    id: "m-1",
    wireId: "minimaxai/minimax-m3.1-flash",
    name: "minimaxai/minimax-m3.1-flash",
    providerId: "prov-a",
    providerName: "n",
    type: "CHAT",
  },
  {
    id: "m-2",
    wireId: "qwen/qwen4-35b-a3b",
    name: "qwen/qwen4-35b-a3b",
    providerId: "prov-a",
    providerName: "n",
    type: "CHAT",
  },
  {
    id: "m-3",
    wireId: "claude-sonnet-4",
    name: "Claude Sonnet 4",
    providerId: "prov-b",
    providerName: "n",
    type: "CHAT",
  },
];

describe("PC 端公共组件体系收口与全局无外框高亮选择态回归测试", () => {
  it("OptionRow 选中态严格为「高亮主色文字 + 对勾」且绝不套外层 accent-soft 背景框", () => {
    const onSelect = vi.fn();
    render(
      <div role="listbox">
        <OptionRow role="option" selected title="已选模型" subtitle="wire-a" onClick={onSelect} />
        <OptionRow role="option" selected={false} title="未选模型" onClick={onSelect} />
      </div>,
    );

    const opts = screen.getAllByRole("option");
    expect(opts[0]).toHaveAttribute("data-selected", "true");
    expect(opts[0]).toHaveAttribute("aria-selected", "true");
    expect(opts[0].className).toContain("mio-option-row-selected");
    expect(opts[0].className).not.toContain("bg-[var(--mio-accent-soft)]");
    expect(opts[0].querySelector("svg")).not.toBeNull();

    expect(opts[1]).toHaveAttribute("data-selected", "false");
    expect(opts[1]).toHaveAttribute("aria-selected", "false");
    expect(opts[1].className).not.toContain("mio-option-row-selected");
    expect(opts[1].querySelector("svg")).toBeNull();
  });

  it("controls.css 与 Select 鼠标打开态：选中项背景透明无外框，键盘导航与搜索照常可用", () => {
    const controlsCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/controls.css"),
      "utf8",
    );
    const fluidCompiledCss = buildStyleKitCssRule(resolveStylePack("mio_fluid"));
    expect(controlsCss).toMatch(/\.mio-select-option-selected\s*\{[^}]*background:\s*transparent;/);
    expect(controlsCss).toMatch(/\.mio-option-row-selected\s*\{[^}]*background:\s*transparent;/);
    expect(controlsCss).toMatch(
      /\.mio-choice-chip-selected\s*\{[^}]*background:\s*(?:transparent|var\(--mio-chip-bg\));/,
    );
    expect(fluidCompiledCss).toMatch(/--mio-chip-bg:\s*transparent;/);
    expect(controlsCss).not.toMatch(
      /\.mio-(?:select-option-selected|option-row-selected|choice-chip-selected|select-inline-open)\s*\{[^}]*--mio-accent-soft/,
    );

    const onValueChange = vi.fn();
    render(
      <Select
        aria-label="测试单选"
        value="b"
        options={[
          { value: "a", label: "选项 A" },
          { value: "b", label: "选项 B" },
          { value: "c", label: "选项 C" },
        ]}
        onValueChange={onValueChange}
      />,
    );

    // 鼠标点开后：已选中的「选项 B」仅带 selected 类，不带 active 背景框类
    const trigger = screen.getByRole("combobox", { name: "测试单选" });
    fireEvent.click(trigger);
    const optB = screen.getByRole("option", { name: "选项 B" });
    expect(optB.className).toContain("mio-select-option-selected");
    expect(optB.className).not.toContain("mio-select-option-active");

    // 键盘向下从已选 B 移到 C 并回车提交
    fireEvent.keyDown(trigger, { key: "ArrowDown" });
    const optC = screen.getByRole("option", { name: "选项 C" });
    expect(optC.className).toContain("mio-select-option-active");
    fireEvent.keyDown(trigger, { key: "Enter" });
    expect(onValueChange).toHaveBeenCalledWith("c");
  });

  it("ModelOptionList / ModelSelect / ComposerModelPopover 按 providerId 分组不误合并重名提供商且零外框底色", () => {
    // 1. 重名但不同 providerId 的两个提供商绝不合并
    const groups = groupModelsByProvider(DUPLICATE_PROVIDER_NAME_MODELS);
    expect(groups).toHaveLength(2);
    expect(groups[0].models.map((m) => m.id)).toEqual(["m-1", "m-2"]);
    expect(groups[1].models.map((m) => m.id)).toEqual(["m-3"]);

    // 2. ComposerModelPopover 通过公共 ModelOptionList 渲染并触发切换+关闭
    const onSelect = vi.fn();
    const onClose = vi.fn();
    render(
      <ComposerModelPopover
        open={true}
        onClose={onClose}
        modelList={DUPLICATE_PROVIDER_NAME_MODELS}
        activeModel={DUPLICATE_PROVIDER_NAME_MODELS[1]}
        onSelectModel={onSelect}
      />,
    );

    expect(screen.queryByText("切换模型")).toBeNull();
    const listbox = screen.getByRole("listbox", { name: "切换模型" });
    expect(listbox).toBeInTheDocument();
    expect(listbox.className).not.toMatch(/\bp-1\b/);
    expect(listbox.querySelectorAll("[data-entity-icon-mode='flat-provider']")).toHaveLength(2);

    const selectedOpt = screen.getByRole("option", { name: /qwen\/qwen4-35b-a3b/ });
    expect(selectedOpt).toHaveAttribute("data-selected", "true");
    expect(selectedOpt.className).not.toContain("bg-[var(--mio-accent-soft)]");
    for (const opt of screen.getAllByRole("option")) {
      expect(opt.className).toContain("pl-9");
    }
    expect(screen.getAllByText("n")).toHaveLength(2);

    fireEvent.click(screen.getByRole("option", { name: /Claude Sonnet 4/ }));
    expect(onSelect).toHaveBeenCalledWith("m-3");
    expect(onClose).toHaveBeenCalledTimes(1);

    // 3. ModelOptionList 空列表统一回落「暂无」
    render(<ModelOptionList models={[]} selectedModelId="" onSelect={vi.fn()} />);
    expect(screen.getByText("暂无")).toBeInTheDocument();

    // 4. ModelSelect 共享相同按 providerId 分组结构
    render(
      <ModelSelect
        aria-label="共享模型下拉"
        models={DUPLICATE_PROVIDER_NAME_MODELS}
        value="m-2"
        onValueChange={vi.fn()}
      />,
    );
    fireEvent.click(screen.getByRole("combobox", { name: "共享模型下拉" }));
    expect(screen.getAllByText("n").length).toBeGreaterThanOrEqual(4);
  });

  it("ConfigBoxPopover / SessionViewPopover / SessionConfigModal 全部走公共 OptionRow 与 ThinkingLevelSelector", () => {
    const onSelectView = vi.fn();
    render(
      <SessionViewPopover
        open={true}
        onClose={vi.fn()}
        view="trace"
        onSelectView={onSelectView}
        workspacePath="D:/Mine/MineChat"
      />,
    );
    const traceOpt = screen.getByRole("button", { name: "轨迹" });
    expect(traceOpt).toHaveAttribute("data-selected", "true");
    expect(traceOpt.className).not.toContain("bg-[var(--mio-accent-soft)]");

    render(
      <ConfigBoxPopover
        open={true}
        onClose={vi.fn()}
        hasActiveSession={true}
        thinkingLabel="自动"
        enabledLocalToolCount={2}
        permissionMode="GUARDED"
        permissionChallengeId={null}
        onChangePermission={vi.fn()}
        onConfirmPermission={vi.fn()}
        workspaceName="默认工作区"
        onOpenSessionTab={vi.fn()}
        onCompressNow={vi.fn()}
      />,
    );
    fireEvent.click(screen.getByText("权限"));
    const guardedOpt = screen.getByRole("button", { name: /自动审批/ });
    expect(guardedOpt).toHaveAttribute("data-selected", "true");
    expect(guardedOpt.className).not.toContain("bg-[var(--mio-accent-soft)]");

    const onThinking = vi.fn();
    render(
      <SessionConfigModal
        openTab="thinking"
        onChangeTab={vi.fn()}
        workspaceId="default"
        workspaceName="默认"
        modelName="Claude Sonnet 4"
        thinkingLevels={[
          { label: "关闭", value: "" },
          { label: "深度思考", value: "high" },
        ]}
        thinkingIndex={1}
        onChangeThinking={onThinking}
      />,
    );
    const highOpt = screen.getByRole("option", { name: "深度思考" });
    expect(highOpt).toHaveAttribute("data-selected", "true");
    expect(highOpt.className).not.toContain("bg-[var(--mio-accent-soft)]");
    fireEvent.click(screen.getByRole("option", { name: "关闭" }));
    expect(onThinking).toHaveBeenCalledWith(0);

    // 独立 ThinkingLevelSelector 空列表回落「暂无」
    render(<ThinkingLevelSelector levels={[]} selectedIndex={0} onSelect={vi.fn()} />);
    expect(screen.getByText("暂无")).toBeInTheDocument();
  });

  it("LoadableContent 四态机与 SectionLabel / ReadOnlyFieldRow / CornerCountBadge / ModelCapsule 行为严谨", () => {
    const onRetry = vi.fn();

    // 1. loading 态显示骨架屏，不显示正文
    const { rerender } = render(
      <LoadableContent loading={true} error="不应显示" empty={true}>
        <div>正文内容</div>
      </LoadableContent>,
    );
    expect(screen.getByRole("status", { name: "加载中" })).toBeInTheDocument();
    expect(screen.queryByText("正文内容")).not.toBeInTheDocument();

    // 2. error 态显示报错与重试按钮，绝不伪装成「暂无」
    rerender(
      <LoadableContent loading={false} error="拉取列表超时" empty={true} onRetry={onRetry}>
        <div>正文内容</div>
      </LoadableContent>,
    );
    expect(screen.getByRole("alert")).toHaveTextContent("拉取列表超时");
    expect(screen.queryByText("暂无")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "重试" }));
    expect(onRetry).toHaveBeenCalledTimes(1);

    // 3. empty 态统一显示「暂无」
    rerender(
      <LoadableContent loading={false} error={null} empty={true}>
        <div>正文内容</div>
      </LoadableContent>,
    );
    expect(screen.getByText("暂无")).toBeInTheDocument();

    // 4. 正常渲染正文 + 辅助语义件
    rerender(
      <LoadableContent loading={false} error={null} empty={false}>
        <SectionLabel trailing={<CornerCountBadge count={120} />}>分组标题</SectionLabel>
        <CornerCountBadge count={0} />
        <ReadOnlyFieldRow label="协议" value="OpenAI" mono />
        <ReadOnlyFieldRow label="备注" value="" />
        <ModelCapsule modelName="Claude Sonnet 4" wireId="claude-sonnet-4" />
        <ModelCapsule modelName="" />
        <ShimmerBox />
      </LoadableContent>,
    );
    expect(screen.getByText("分组标题")).toBeInTheDocument();
    expect(screen.getByText("99+")).toBeInTheDocument();
    expect(screen.queryByText("0")).not.toBeInTheDocument();
    expect(screen.getByText("OpenAI")).toBeInTheDocument();
    expect(screen.getAllByText("暂无")).toHaveLength(2);
    expect(screen.getByText("Claude Sonnet 4")).toBeInTheDocument();
  });

  it("ChoiceChip / ListRow / IconButton 选中态全部去外层 accent-soft 背景框", () => {
    const onToggle = vi.fn();
    render(
      <div>
        <ChoiceChip selected showCheck onClick={onToggle}>
          图片输入
        </ChoiceChip>
        <ChoiceChip selected={false} onClick={onToggle}>
          音频输入
        </ChoiceChip>
        <ListRow active title="当前主从项" onClick={onToggle} />
        <IconButton active label="激活图标" onClick={onToggle}>
          <span>i</span>
        </IconButton>
      </div>,
    );

    const activeChip = screen.getByRole("button", { name: "图片输入" });
    expect(activeChip).toHaveAttribute("aria-pressed", "true");
    expect(activeChip).toHaveAttribute("data-selected", "true");
    expect(activeChip.className).toContain("mio-choice-chip-selected");
    expect(activeChip.className).not.toContain("mio-accent-soft");
    expect(activeChip.querySelector("svg")).not.toBeNull();

    const activeRow = screen.getByRole("button", { name: "当前主从项" });
    expect(activeRow).toHaveAttribute("data-selected", "true");
    expect(activeRow.className).not.toContain("mio-accent-soft");

    const activeIcon = screen.getByRole("button", { name: "激活图标" });
    expect(activeIcon.className).not.toContain("mio-accent-soft");
  });

  it("EntityIcon 小尺寸提供商图标自动平铺无边框无阴影", () => {
    const { container } = render(
      <div>
        <EntityIcon name="n" brandType="provider" size={16} />
        <EntityIcon name="Anthropic" brandType="provider" size={16} />
      </div>,
    );

    const nodes = container.querySelectorAll("[data-entity-icon-mode='flat-provider']");
    expect(nodes).toHaveLength(2);
    const fallbackEl = nodes[0] as HTMLElement;
    expect(fallbackEl.style.boxShadow).toBe("");
    expect(fallbackEl.className).not.toContain("border");
    expect(fallbackEl.className).toContain("bg-[var(--mio-surface-elevated)]");
    expect(fallbackEl.className).toContain("text-[var(--mio-text)]");

    const assetEl = nodes[1] as HTMLElement;
    expect(assetEl.style.boxShadow).toBe("");
    expect(assetEl.className).not.toContain("border");
  });

  it("OptionRow 缩进与 OptionSectionHeader 间距对齐纯两级无导轨规范", () => {
    render(
      <div>
        <OptionSectionHeader label="首组" first />
        <OptionRow title="缩进行" indented />
        <OptionRow title="顶级行" />
        <OptionSectionHeader label="次组" />
      </div>,
    );

    const firstHeader = screen.getByText("首组").parentElement!;
    const secondHeader = screen.getByText("次组").parentElement!;
    expect(firstHeader.className).toContain("px-3");
    expect(firstHeader.className).toContain("pb-1");
    expect(firstHeader.className).toContain("pt-1.5");
    expect(secondHeader.className).toContain("px-3");
    expect(secondHeader.className).toContain("pb-1");
    expect(secondHeader.className).toContain("pt-3");

    const indentedRow = screen.getByRole("button", { name: "缩进行" });
    expect(indentedRow.className).toContain("pl-9");
    expect(indentedRow.className).toContain("pr-3");
    const plainRow = screen.getByRole("button", { name: "顶级行" });
    expect(plainRow.className).toContain("px-3");
  });

  it("Select 分组选项使用 mio-select-option-indented，未分组项不缩进且组间无 border-t", () => {
    render(
      <Select
        aria-label="分组下拉"
        value="g1"
        options={[
          { value: "u1", label: "未分组项" },
          { value: "g1", label: "分组甲项", group: "分组甲" },
          { value: "g2", label: "分组乙项", group: "分组乙" },
        ]}
        onValueChange={vi.fn()}
      />,
    );

    fireEvent.click(screen.getByRole("combobox", { name: "分组下拉" }));
    const ungrouped = screen.getByRole("option", { name: "未分组项" });
    const groupedA = screen.getByRole("option", { name: "分组甲项" });
    const groupedB = screen.getByRole("option", { name: "分组乙项" });
    expect(ungrouped.className).not.toContain("mio-select-option-indented");
    expect(groupedA.className).toContain("mio-select-option-indented");
    expect(groupedB.className).toContain("mio-select-option-indented");

    const listbox = screen.getByRole("listbox", { name: "分组下拉" });
    expect(listbox.innerHTML).not.toContain("border-t");
    const headerA = screen.getByText("分组甲").parentElement!;
    expect(headerA.className).toContain("px-3");
    expect(headerA.className).toContain("pb-1");
    expect(headerA.className).toContain("pt-1");
  });

  it("controls.css 定义 .mio-select-option-indented 变量缩进与粗指针最小触控高", () => {
    const controlsCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/controls.css"),
      "utf8",
    );
    expect(controlsCss).toMatch(
      /\.mio-select-option-indented\s*\{[^}]*--_select-indent:\s*36px;[^}]*padding-left:\s*var\(--_select-indent\);/,
    );
    expect(controlsCss).toMatch(
      /@media\s*\(pointer:\s*coarse\)\s*\{[\s\S]*?\.mio-option-row\s*,\s*\.mio-select-option\s*\{[^}]*min-height:\s*var\(--mio-touch-min\);/,
    );
  });
});
