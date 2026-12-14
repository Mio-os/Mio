import { useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Badge,
  BUILTIN_SURFACE_RECIPES,
  BUILTIN_UI_STYLE_PACKS,
  buildUiStyleSwatchDeck,
  Button,
  CardGroup,
  ConfirmDialog,
  describeUiStyleColor,
  describeUiStyleInk,
  EmptyState,
  INK_PACK_LIST,
  isBuiltinUiStylePackId,
  resolveStyleKit,
  SegmentedPill,
  STYLE_KIT_LIST,
  Surface,
  SURFACE_BASE_KIND_OPTIONS,
  THEME_PRESET_LIST,
  type BuiltinSurfacePackId,
  type ColorMode,
  type SegmentedOption,
  type UiStylePack,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { ThemeSwatchCard } from "./ThemeSwatchCard";

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
];

const SURFACE_QUICK_OPTIONS: readonly SegmentedOption<BuiltinSurfacePackId>[] =
  BUILTIN_SURFACE_RECIPES.map((r) => ({
    value: r.id as BuiltinSurfacePackId,
    label: r.name,
  }));

const BUILTIN_DECKS = BUILTIN_UI_STYLE_PACKS.map((pack) => ({
  pack,
  deck: buildUiStyleSwatchDeck(pack),
}));

interface PreferenceStylePackCardProps {
  onCreatePack: (template: UiStylePack) => void;
  onEditPack: (pack: UiStylePack) => void;
}

/**
 * 外观设置核心总控卡：
 * - 顶右独立控制「外观明暗」（跟随系统 / 浅色 / 深色）；
 * - 4 套出厂 UI 风格包与「我的风格」统一以 7 层实体层叠色卡呈现，点击即一键整套切换（形态+材质+配色+墨水）；
 * - 内置可折叠「当前风格子项微调」条，支持不新建整包直接单改任一子项，满意后一键存为我的风格。
 */
export function PreferenceStylePackCard({
  onCreatePack,
  onEditPack,
}: PreferenceStylePackCardProps) {
  const theme = useThemeStore(
    useShallow((s) => ({
      colorMode: s.colorMode,
      activeStylePackId: s.activeStylePackId,
      savedStylePacks: s.savedStylePacks,
      effectiveStylePack: s.effectiveStylePack,
      isStyleModified: s.isStyleModified,
      setColorMode: s.setColorMode,
      selectStylePack: s.selectStylePack,
      patchActiveStyle: s.patchActiveStyle,
      resetActiveStyleOverride: s.resetActiveStyleOverride,
      saveStylePack: s.saveStylePack,
      deleteStylePack: s.deleteStylePack,
    })),
  );

  const [subPanelOpen, setSubPanelOpen] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<{ id: string; name: string } | null>(null);

  const eff = theme.effectiveStylePack;
  const activeKit = resolveStyleKit(eff.styleKitId);
  const surfaceKindLabel =
    SURFACE_BASE_KIND_OPTIONS.find((k) => k.value === eff.surface.baseKind)?.label ??
    eff.surface.baseKind;
  const activeColorLabel = describeUiStyleColor(eff.color);
  const activeInkLabel = describeUiStyleInk(eff.inkPackId);
  const isCustomActive = !isBuiltinUiStylePackId(theme.activeStylePackId);

  const activeSurfaceQuickValue: BuiltinSurfacePackId | "" =
    eff.surface.baseKind === "glass"
      ? "glass"
      : eff.surface.baseKind === "grain"
        ? "grain"
        : "clean";

  function openNewPackFromCurrent() {
    onCreatePack({
      ...eff,
      id: "",
      name: `${eff.name} · 改版`,
      label: undefined,
      builtIn: false,
    });
  }

  return (
    <>
      <CardGroup
        title="UI 风格"
        titleAction={
          <SegmentedPill
            value={theme.colorMode}
            options={COLOR_MODE_OPTIONS}
            onChange={theme.setColorMode}
            size="sm"
          />
        }
        bodyClassName="flex flex-col gap-4"
      >
        {/* 出厂 4 套精品风格包：一键切换形态 + 材质 + 配色 + 墨水 */}
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          {BUILTIN_DECKS.map(({ pack, deck }) => (
            <ThemeSwatchCard
              key={pack.id}
              deck={deck}
              active={pack.id === theme.activeStylePackId}
              onSelect={() => theme.selectStylePack(pack.id)}
            />
          ))}
        </div>

        {/* 当前风格子项快捷微调条（默认紧凑单行，按需展开单改形态 / 材质 / 配色 / 墨水） */}
        <Surface slot="inset" radius="md" className="flex flex-col overflow-hidden">
          <div className="flex flex-wrap items-center justify-between gap-2 px-3.5 py-2.5">
            <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1 text-[12px]">
              <span className="font-medium text-[var(--mio-text)]">{eff.label ?? eff.name}</span>
              <span className="text-[var(--mio-text-muted)]">·</span>
              <span className="text-[var(--mio-text-muted)]">{activeKit.label}</span>
              <span className="text-[var(--mio-text-muted)]">·</span>
              <span className="text-[var(--mio-text-muted)]">{surfaceKindLabel}</span>
              <span className="text-[var(--mio-text-muted)]">·</span>
              <span className="text-[var(--mio-text-muted)]">{activeColorLabel}</span>
              <span className="text-[var(--mio-text-muted)]">·</span>
              <span className="text-[var(--mio-text-muted)]">{activeInkLabel}</span>
              {theme.isStyleModified && (
                <Badge tone="accent" size="xs">
                  已微调
                </Badge>
              )}
            </div>

            <div className="flex shrink-0 flex-wrap items-center gap-1.5">
              {theme.isStyleModified && (
                <>
                  <Button variant="ghost" size="xs" onClick={theme.resetActiveStyleOverride}>
                    还原
                  </Button>
                  {isCustomActive ? (
                    <Button
                      variant="secondary"
                      size="xs"
                      onClick={() => theme.saveStylePack({ ...eff, builtIn: false })}
                    >
                      更新风格
                    </Button>
                  ) : (
                    <Button variant="secondary" size="xs" onClick={openNewPackFromCurrent}>
                      存为我的风格
                    </Button>
                  )}
                </>
              )}
              <Button
                variant="secondary"
                size="xs"
                aria-expanded={subPanelOpen}
                onClick={() => setSubPanelOpen((v) => !v)}
              >
                <span>子项微调</span>
                <AppIcons.ChevronDown
                  className={`h-3 w-3 transition-transform duration-150 ${
                    subPanelOpen ? "rotate-180" : ""
                  }`}
                />
              </Button>
            </div>
          </div>

          {subPanelOpen && (
            <div className="mio-pop-in flex flex-col gap-3.5 border-t border-[var(--mio-hairline)] px-3.5 py-3">
              {/* 子项 1：表面材质 */}
              <div className="flex flex-wrap items-center justify-between gap-2.5">
                <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
                  表面材质
                </span>
                <div className="flex flex-wrap items-center gap-2">
                  <SegmentedPill
                    value={activeSurfaceQuickValue}
                    options={SURFACE_QUICK_OPTIONS}
                    onChange={(presetId) => {
                      const recipe = BUILTIN_SURFACE_RECIPES.find((r) => r.id === presetId);
                      if (recipe) theme.patchActiveStyle({ surface: { ...recipe } });
                    }}
                    size="sm"
                  />
                  <Button variant="ghost" size="xs" onClick={openNewPackFromCurrent}>
                    精调参数
                  </Button>
                </div>
              </div>

              {/* 子项 2：主题配色 */}
              <div className="flex flex-wrap items-center justify-between gap-2.5">
                <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
                  主题配色
                </span>
                <div className="flex flex-wrap items-center gap-1.5">
                  {THEME_PRESET_LIST.map((preset) => {
                    const active =
                      eff.color.kind === "preset" && eff.color.presetId === preset.id;
                    return (
                      <button
                        key={preset.id}
                        type="button"
                        onClick={() =>
                          theme.patchActiveStyle({
                            color: { kind: "preset", presetId: preset.id },
                          })
                        }
                        className={`mio-tactile inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-2.5 py-1 text-[12px] ${
                          active
                            ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                            : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                        }`}
                      >
                        <span
                          aria-hidden="true"
                          style={{ backgroundColor: preset.swatches[0] }}
                          className="h-2.5 w-2.5 rounded-full border border-[var(--mio-swatch-ring)]"
                        />
                        <span>{preset.label}</span>
                      </button>
                    );
                  })}
                  <Button variant="ghost" size="xs" onClick={openNewPackFromCurrent}>
                    M3 种子色
                  </Button>
                </div>
              </div>

              {/* 子项 3：文字墨水 */}
              <div className="flex flex-wrap items-center justify-between gap-2.5">
                <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
                  文字墨水
                </span>
                <div className="flex flex-wrap items-center gap-1.5">
                  {INK_PACK_LIST.map((ink) => {
                    const active = eff.inkPackId === ink.id;
                    return (
                      <button
                        key={ink.id}
                        type="button"
                        onClick={() => theme.patchActiveStyle({ inkPackId: ink.id })}
                        className={`mio-tactile inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-2.5 py-1 text-[12px] ${
                          active
                            ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                            : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                        }`}
                      >
                        <span
                          aria-hidden="true"
                          style={{ background: ink.previewCss }}
                          className="h-2 w-4 rounded-full"
                        />
                        <span>{ink.label}</span>
                      </button>
                    );
                  })}
                </div>
              </div>

              {/* 子项 4：界面形态（骨相） */}
              <div className="flex flex-wrap items-center justify-between gap-2.5">
                <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
                  界面形态
                </span>
                <div className="flex flex-wrap items-center gap-1.5">
                  {STYLE_KIT_LIST.map((kit) => {
                    const active = eff.styleKitId === kit.id;
                    return (
                      <button
                        key={kit.id}
                        type="button"
                        aria-pressed={active}
                        onClick={() => theme.patchActiveStyle({ styleKitId: kit.id })}
                        className={`mio-tactile inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-2.5 py-1 text-[12px] ${
                          active
                            ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                            : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                        }`}
                      >
                        <span>{kit.label}</span>
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>
          )}
        </Surface>

        {/* 唯一自建风格列表：我的风格（N） + 就近新建按钮 */}
        <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] pt-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
              我的风格（{theme.savedStylePacks.length}）
            </span>
            <Button
              variant="secondary"
              size="xs"
              aria-label="新建 UI 风格"
              title="新建 UI 风格"
              onClick={openNewPackFromCurrent}
            >
              <AppIcons.Add className="h-3 w-3" />
              <span>新建风格</span>
            </Button>
          </div>

          {theme.savedStylePacks.length === 0 ? (
            <EmptyState className="py-5" />
          ) : (
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              {theme.savedStylePacks.map((pack) => {
                const deck = buildUiStyleSwatchDeck(pack);
                return (
                  <ThemeSwatchCard
                    key={pack.id}
                    deck={deck}
                    active={pack.id === theme.activeStylePackId}
                    onSelect={() => theme.selectStylePack(pack.id)}
                    onEdit={() => onEditPack(pack)}
                    onDelete={() => setDeleteTarget({ id: pack.id, name: pack.name })}
                  />
                );
              })}
            </div>
          )}
        </div>
      </CardGroup>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除 UI 风格？"
        description={
          deleteTarget ? `确定删除自建风格「${deleteTarget.name}」？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (!deleteTarget) return;
          theme.deleteStylePack(deleteTarget.id);
          setDeleteTarget(null);
        }}
      />
    </>
  );
}
