import { useMemo, useState, type CSSProperties } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Badge,
  buildComposedSlotCssVars,
  buildSurfaceMaterialPack,
  BUILTIN_SURFACE_RECIPES,
  Button,
  CardGroup,
  composeSurfacePack,
  resolveStyleKit,
  SegmentedPill,
  Slider,
  STYLE_KIT_LIST,
  Surface,
  SURFACE_BASE_KIND_OPTIONS,
  type BuiltinSurfacePackId,
  type ColorMode,
  type SegmentedOption,
  type StyleKitDefinition,
  type SurfaceBaseKind,
  type SurfacePackRecipe,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
];

function presetIdForBaseKind(kind: SurfaceBaseKind): BuiltinSurfacePackId {
  if (kind === "glass") return "glass";
  if (kind === "grain") return "grain";
  return "clean";
}

function describeActiveSurface(recipe: SurfacePackRecipe): string {
  const kindLabel =
    SURFACE_BASE_KIND_OPTIONS.find((k) => k.value === recipe.baseKind)?.label ?? recipe.baseKind;
  const parts = [kindLabel, `不透明度 ${Math.round(recipe.opacity * 100)}%`];
  if (recipe.baseKind === "glass") parts.push(`模糊 ${recipe.blurPx}px`);
  if (recipe.baseKind === "grain") parts.push(`颗粒 ${(recipe.grainOpacity * 100).toFixed(1)}%`);
  parts.push(`描边 ${Math.round(recipe.borderOpacity * 100)}%`);
  return parts.join(" · ");
}

/**
 * 迷你界面骨架示意图（纯消费当前 Mio 语义色板，直观展示不同 UI 风格的窗口画框、侧栏与圆角层次）。
 */
function StyleKitWireframePreview({ kit }: { kit: StyleKitDefinition }) {
  const outerR = Math.max(6, Math.round(kit.chrome.frameOuterRadiusPx * 0.55));
  const panelR = Math.max(4, Math.round(kit.radii.lg * 0.5));
  const bubbleR = Math.max(4, Math.round(kit.radii.md * 0.55));

  return (
    <div
      aria-hidden="true"
      style={{ borderRadius: `${outerR}px` }}
      className="mio-bg-canvas relative flex h-[112px] w-full flex-col overflow-hidden border border-[var(--mio-border)] p-1.5"
    >
      {/* 顶部双凸耳画框与居中悬浮胶囊示意 */}
      <div className="mb-1.5 flex h-[18px] shrink-0 items-center justify-between px-1">
        <span className="h-2.5 w-10 rounded-full bg-[var(--mio-surface)]/85 border border-[var(--mio-hairline)]" />
        <span className="flex items-center gap-1 rounded-full border border-[var(--mio-hairline)] bg-[var(--mio-surface)]/90 px-2 py-0.5">
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-accent)]" />
          <span className="h-1.5 w-3 rounded-full bg-[var(--mio-text-muted)]/35" />
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/35" />
        </span>
        <span className="flex items-center gap-0.5">
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/35" />
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/35" />
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-accent)]/70" />
        </span>
      </div>

      {/* 左右双栏骨架：左侧导航面板 + 右侧气泡与内嵌代码槽 */}
      <div className="flex min-h-0 flex-1 gap-1.5">
        <div
          style={{ borderRadius: `${panelR}px` }}
          className="flex w-[30%] shrink-0 flex-col gap-1 border border-[var(--mio-hairline)] bg-[var(--mio-surface)]/80 p-1.5"
        >
          <span className="h-2.5 w-full rounded-full bg-[var(--mio-accent)]" />
          <div className="ml-1.5 flex flex-col gap-1 border-l border-[var(--mio-nav-guide)] pl-1.5">
            <span className="h-2 w-4/5 rounded-full bg-[var(--mio-surface)] border border-[var(--mio-hairline)]" />
            <span className="h-1.5 w-3/5 rounded-full bg-[var(--mio-text-muted)]/25" />
          </div>
          <span className="mt-auto h-1.5 w-2/3 rounded-full bg-[var(--mio-text-muted)]/20" />
        </div>

        <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5 px-0.5">
          <div className="flex justify-end">
            <span
              style={{ borderRadius: `${bubbleR}px` }}
              className="h-4 w-[54%] border border-[var(--mio-accent)]/25 bg-[var(--mio-user-bubble)]"
            />
          </div>
          <div
            style={{ borderRadius: `${panelR}px` }}
            className="flex flex-1 flex-col justify-center gap-1 border border-[var(--mio-hairline)] bg-[var(--mio-surface)]/85 p-1.5"
          >
            <span className="h-1.5 w-4/5 rounded-full bg-[var(--mio-text)]/35" />
            <span className="h-1.5 w-3/5 rounded-full bg-[var(--mio-text-muted)]/25" />
            <span className="mt-0.5 h-3 w-full rounded-[4px] border border-[var(--mio-hairline)] bg-[var(--mio-bg)]/70" />
          </div>
        </div>
      </div>
    </div>
  );
}

/**
 * 外观设置第 1 块：UI 风格（本体）+ 顶右全局明暗开关 + 当前风格专属「表面材质」子级配置。
 * - 风格卡片展示真实界面骨架与几何刻度，严禁拿颜色色卡充当 UI 风格；
 * - 每套 UI 风格独立记忆自身的表面材质档位与光学微调，互不污染、无需额外管理自定义材质包列表。
 */
export function PreferenceUiStyleCard() {
  const theme = useThemeStore(
    useShallow((s) => ({
      colorMode: s.colorMode,
      resolvedMode: s.resolvedMode,
      styleKitId: s.styleKitId,
      activeSurfaceRecipe: s.activeSurfaceRecipe,
      isSurfaceCustomized: s.isSurfaceCustomized,
      setColorMode: s.setColorMode,
      setStyleKitId: s.setStyleKitId,
      selectStyleSurfacePreset: s.selectStyleSurfacePreset,
      patchStyleSurface: s.patchStyleSurface,
      resetStyleSurface: s.resetStyleSurface,
    })),
  );

  const [tuningOpen, setTuningOpen] = useState(false);
  const activeKit = resolveStyleKit(theme.styleKitId);
  const recipe = theme.activeSurfaceRecipe;

  const surfaceOptions = useMemo<readonly SegmentedOption<BuiltinSurfacePackId>[]>(
    () =>
      BUILTIN_SURFACE_RECIPES.filter((r) =>
        activeKit.surfaceCapabilities.supportedKinds.includes(r.baseKind),
      ).map((r) => ({
        value: r.id as BuiltinSurfacePackId,
        label: r.name,
      })),
    [activeKit],
  );

  const liveSurfaceStyle = useMemo(() => {
    const isDark = theme.resolvedMode === "dark";
    const composed = composeSurfacePack(buildSurfaceMaterialPack(recipe, isDark), activeKit);
    return buildComposedSlotCssVars(composed) as CSSProperties;
  }, [recipe, theme.resolvedMode, activeKit]);

  return (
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
      {/* UI 风格骨架卡片列表（未来扩展第 2、第 3 套风格直接并排呈现） */}
      <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
        {STYLE_KIT_LIST.map((kit) => {
          const active = kit.id === theme.styleKitId;
          return (
            <button
              key={kit.id}
              type="button"
              aria-pressed={active}
              onClick={() => theme.setStyleKitId(kit.id)}
              className={`mio-pressable flex cursor-pointer flex-col gap-2.5 rounded-[var(--mio-radius-lg)] border p-3 text-left ${
                active
                  ? "border-[var(--mio-accent)]/75 bg-[var(--mio-accent-soft)]/35"
                  : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]"
              }`}
            >
              <StyleKitWireframePreview kit={kit} />

              <div className="flex flex-col gap-1 px-0.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                    {kit.label}
                  </span>
                  {active && (
                    <Badge tone="accent" size="xs">
                      当前启用
                    </Badge>
                  )}
                </div>
                <div className="text-[11.5px] leading-relaxed text-[var(--mio-text-muted)]">
                  {kit.description}
                </div>
                <div className="mt-1 flex flex-wrap items-center gap-1.5">
                  <Badge tone="outline" size="xs">
                    顶栏 {kit.chrome.topBarHeightPx}px
                  </Badge>
                  <Badge tone="outline" size="xs">
                    圆角 {kit.radii.lg}px
                  </Badge>
                  <Badge tone="outline" size="xs">
                    动效 {kit.motion.pressDurationMs}ms
                  </Badge>
                </div>
              </div>
            </button>
          );
        })}
      </div>

      {/* 当前 UI 风格专属子级配置：表面材质档位 + 按风格独立保存的光学微调 */}
      <Surface slot="inset" radius="md" className="flex flex-col overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 px-3.5 py-2.5">
          <div className="min-w-0">
            <div className="flex items-center gap-2 text-[12.5px] font-medium text-[var(--mio-text)]">
              <span>表面材质</span>
              {theme.isSurfaceCustomized && (
                <Badge tone="accent" size="xs">
                  已微调
                </Badge>
              )}
            </div>
            <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
              {describeActiveSurface(recipe)}
            </div>
          </div>

          <div className="flex shrink-0 flex-wrap items-center gap-2">
            <SegmentedPill
              value={presetIdForBaseKind(recipe.baseKind)}
              options={surfaceOptions}
              onChange={theme.selectStyleSurfacePreset}
              size="sm"
            />
            {theme.isSurfaceCustomized && (
              <Button variant="ghost" size="xs" onClick={theme.resetStyleSurface}>
                恢复默认
              </Button>
            )}
            <Button
              variant="secondary"
              size="xs"
              aria-expanded={tuningOpen}
              onClick={() => setTuningOpen((v) => !v)}
            >
              <span>微调</span>
              <AppIcons.ChevronDown
                className={`h-3 w-3 transition-transform duration-150 ${
                  tuningOpen ? "rotate-180" : ""
                }`}
              />
            </Button>
          </div>
        </div>

        {tuningOpen && (
          <div className="mio-pop-in flex flex-col gap-3.5 border-t border-[var(--mio-hairline)] px-3.5 py-3.5">
            {/* 实时材质预览条（内嵌代码槽始终锁死零模糊） */}
            <div
              style={liveSurfaceStyle}
              data-testid="style-surface-live-preview"
              className="mio-bg-canvas relative flex flex-col gap-2 overflow-hidden rounded-[var(--mio-radius-md)] border border-[var(--mio-border)] p-3"
            >
              <div className="relative z-10 flex justify-end">
                <Surface
                  slot="userBubble"
                  radius="md"
                  className="max-w-[76%] px-3 py-1.5 text-[12px] text-[var(--mio-user-bubble-fg)]"
                >
                  当前风格的表面材质参数即时生效并独立保存
                </Surface>
              </div>
              <Surface
                slot="assistantBubble"
                radius="md"
                className="relative z-10 flex max-w-[88%] flex-col gap-1.5 px-3 py-2 text-[12px] text-[var(--mio-text)]"
              >
                <span>卡片与气泡消费当前光学参数，内嵌代码块自动零模糊：</span>
                <Surface
                  slot="codeBlock"
                  radius="sm"
                  className="px-2.5 py-1 font-mono text-[11px] text-[var(--mio-text-muted)]"
                >
                  {recipe.baseKind} · opacity {Math.round(recipe.opacity * 100)}% · blur{" "}
                  {recipe.blurPx}px · border {Math.round(recipe.borderOpacity * 100)}%
                </Surface>
              </Surface>
            </div>

            <div className="flex items-center justify-between gap-3 text-[12.5px]">
              <span className="text-[var(--mio-text-muted)]">
                表面不透明度：{Math.round(recipe.opacity * 100)}%
              </span>
              <Slider
                label="表面不透明度"
                min={0.45}
                max={1}
                step={0.01}
                value={recipe.opacity}
                onChange={(val) => theme.patchStyleSurface({ opacity: val })}
                className="w-48"
              />
            </div>

            {recipe.baseKind === "glass" && (
              <div className="flex items-center justify-between gap-3 text-[12.5px]">
                <span className="text-[var(--mio-text-muted)]">
                  高斯模糊强度：{recipe.blurPx} px
                </span>
                <Slider
                  label="高斯模糊强度"
                  min={4}
                  max={32}
                  step={1}
                  value={recipe.blurPx}
                  onChange={(val) => theme.patchStyleSurface({ blurPx: Math.round(val) })}
                  className="w-48"
                />
              </div>
            )}

            {recipe.baseKind === "grain" && (
              <div className="flex items-center justify-between gap-3 text-[12.5px]">
                <span className="text-[var(--mio-text-muted)]">
                  纸纹颗粒强度：{(recipe.grainOpacity * 100).toFixed(1)}%
                </span>
                <Slider
                  label="纸纹颗粒强度"
                  min={0.01}
                  max={0.08}
                  step={0.002}
                  value={recipe.grainOpacity}
                  onChange={(val) => theme.patchStyleSurface({ grainOpacity: val })}
                  className="w-48"
                />
              </div>
            )}

            <div className="flex items-center justify-between gap-3 text-[12.5px]">
              <span className="text-[var(--mio-text-muted)]">
                发丝描边强度：{Math.round(recipe.borderOpacity * 100)}%
              </span>
              <Slider
                label="发丝描边强度"
                min={0}
                max={1}
                step={0.05}
                value={recipe.borderOpacity}
                onChange={(val) => theme.patchStyleSurface({ borderOpacity: val })}
                className="w-48"
              />
            </div>
          </div>
        )}
      </Surface>
    </CardGroup>
  );
}
