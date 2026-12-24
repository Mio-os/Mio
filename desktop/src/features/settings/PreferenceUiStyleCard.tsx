import { useMemo, useSyncExternalStore, type CSSProperties } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  buildComposedSlotCssVars,
  buildSurfaceMaterialPack,
  CardGroup,
  composeSurfacePack,
  defaultSurfaceRecipeForStyleKit,
  generateM3Palette,
  getAllStyleKits,
  resolveSemanticSurfaceVars,
  subscribeStyleKitRegistry,
  Surface,
  THEME_PRESETS,
  type StyleKitDefinition,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

/**
 * 迷你界面骨架示意图（纯声明式合成预览）：
 * - 直接由 `kit` 的默认 `SurfacePackRecipe` × `kit.slotTopology` × 当前激活主题色板实时编译局部 `--mio-slot-*` 与语义表面色；
 * - 顶栏形态按 `kit.shellVariant`、分组分割线按 `kit.groupCardVariant`、圆角按 `kit.chrome` / `kit.radii` 比例缩放渲染，
 *   零 `--mio-neu-*` / `--mio-lg-*` / `.mio-neu-*` / `.mio-lg-*` 硬编码，任何动态注册的自定义 `StyleKit` 自动生成精确缩略骨架。
 */
function StyleKitWireframePreview({ kit }: { kit: StyleKitDefinition }) {
  const paletteSnap = useThemeStore(
    useShallow((s) => ({
      isDark: s.resolvedMode === "dark",
      presetId: s.presetId,
      activeCustomColorId: s.activeCustomColorId,
      savedColorThemes: s.savedColorThemes,
    })),
  );

  const previewStyle = useMemo<CSSProperties>(() => {
    const activeCustom = paletteSnap.activeCustomColorId
      ? paletteSnap.savedColorThemes.find((t) => t.id === paletteSnap.activeCustomColorId) ?? null
      : null;
    const preset = THEME_PRESETS[paletteSnap.presetId] ?? THEME_PRESETS.claude;
    const palette = activeCustom
      ? generateM3Palette(activeCustom.seedHex, paletteSnap.isDark, activeCustom.variant)
      : paletteSnap.isDark
        ? preset.dark
        : preset.light;

    const recipe = defaultSurfaceRecipeForStyleKit(kit);
    const materialPack = buildSurfaceMaterialPack(recipe, paletteSnap.isDark);
    const composed = composeSurfacePack(materialPack, kit);
    const sem = resolveSemanticSurfaceVars(
      palette,
      paletteSnap.isDark,
      composed.canvasMode,
      kit.canvasThemeMode,
    );
    const slotVars = buildComposedSlotCssVars(composed);
    const outerR = Math.max(6, Math.round(kit.chrome.frameOuterRadiusPx * 0.55));

    return {
      ...slotVars,
      "--mio-bg": sem.bg,
      "--mio-surface": sem.surface,
      "--mio-surface-low": sem.surfaceLow,
      "--mio-surface-container": sem.surfaceContainer,
      "--mio-surface-elevated": sem.surfaceElevated,
      "--mio-assistant-bubble": paletteSnap.isDark ? sem.surfaceContainer : sem.surface,
      "--mio-user-bubble": palette.primaryContainer,
      "--mio-border": sem.border,
      "--mio-hairline": sem.border,
      borderRadius: `${outerR}px`,
      backgroundColor: sem.bg,
      borderColor: composed.frameBorder === "transparent" ? sem.border : composed.frameBorder,
    } as CSSProperties;
  }, [kit, paletteSnap]);

  const panelR = `${Math.max(4, Math.round(kit.radii.lg * 0.5))}px`;
  const bubbleR = `${Math.max(4, Math.round(kit.radii.md * 0.55))}px`;
  const isMonolithSlab = kit.shellVariant === "monolith_slab";
  const isFloatingIslands = kit.shellVariant === "floating_islands";

  return (
    <div
      aria-hidden="true"
      style={previewStyle}
      className="relative flex h-[112px] w-full flex-col overflow-hidden border p-mio-sm"
    >
      {/* 顶栏骨架：按 shellVariant 声明式展示双凸耳胶囊 / 内凹槽一体顶栏 / 分离悬浮三岛 */}
      <div className="mb-mio-sm flex h-4.5 shrink-0 items-center justify-between gap-mio-xs px-0.5">
        {isFloatingIslands ? (
          <Surface
            as="span"
            slot="pill"
            radius="pill"
            noBackdrop
            className="flex h-3.5 w-9 items-center justify-center px-1"
          >
            <span className="h-1.5 w-6 rounded-full bg-[var(--mio-text)]/45" />
          </Surface>
        ) : isMonolithSlab ? (
          <span className="flex items-center gap-1">
            <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-accent)]" />
            <span className="h-1.5 w-7 rounded-full bg-[var(--mio-text)]/45" />
          </span>
        ) : (
          <Surface
            as="span"
            slot="panel"
            radius="pill"
            noBackdrop
            className="h-2.5 w-10"
          />
        )}

        <Surface
          as="span"
          slot={isMonolithSlab ? "inset" : "pill"}
          radius="pill"
          noBackdrop
          className="flex items-center gap-1 px-1.5 py-0.5"
        >
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-accent)]" />
          <span className="h-1.5 w-3 rounded-full bg-[var(--mio-text-muted)]/35" />
        </Surface>

        <Surface
          as="span"
          slot="pill"
          radius="pill"
          noBackdrop
          className="flex items-center gap-0.5 px-1 py-0.5"
        >
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/40" />
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-accent)]/70" />
        </Surface>
      </div>

      {/* 主舞台骨架：左侧分组面板（按 groupCardVariant 展示分割线形态） + 右侧用户气泡与助手回复卡 */}
      <div className="flex min-h-0 flex-1 gap-mio-xs">
        <Surface
          slot={isMonolithSlab ? "card" : "panel"}
          noBackdrop
          style={{ borderRadius: panelR }}
          className="flex w-[32%] shrink-0 flex-col justify-between p-1.5"
        >
          <span className="h-1.5 w-4/5 rounded-full bg-[var(--mio-accent)]/80" />
          {kit.groupCardVariant === "single_etched" ? (
            <span className="flex w-full flex-col">
              <span className="h-px w-full bg-[var(--mio-border)]" />
              <span className="h-px w-full bg-[var(--mio-surface)]/45" />
            </span>
          ) : kit.groupCardVariant === "single_hairline_inset" ? (
            <span className="ml-2 h-px w-[calc(100%-8px)] bg-[var(--mio-border)]" />
          ) : (
            <span className="h-2 w-4/5 rounded-full bg-[var(--mio-surface-container)]" />
          )}
          <span className="h-1.5 w-3/5 rounded-full bg-[var(--mio-text-muted)]/35" />
        </Surface>

        <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5">
          <div className="flex justify-end">
            <Surface
              as="span"
              slot="userBubble"
              noBackdrop
              style={{ borderRadius: bubbleR }}
              className="h-3.5 w-[54%]"
            />
          </div>
          <Surface
            slot="assistantBubble"
            noBackdrop
            style={{ borderRadius: panelR }}
            className="flex flex-1 flex-col justify-center gap-1 p-1.5"
          >
            <span className="h-1.5 w-4/5 rounded-full bg-[var(--mio-text)]/40" />
            <Surface
              as="span"
              slot="codeBlock"
              noBackdrop
              className="h-3 w-full rounded-mio-xs"
            />
          </Surface>
        </div>
      </div>
    </div>
  );
}

/**
 * 外观设置第 1 块：UI 风格骨架卡片（与安卓外观页 1:1 对齐，自动枚举内置及运行期注册的全部 StyleKit）。
 */
export function PreferenceUiStyleCard() {
  const theme = useThemeStore(
    useShallow((s) => ({
      styleKitId: s.styleKitId,
      setStyleKitId: s.setStyleKitId,
    })),
  );
  const kits = useSyncExternalStore(subscribeStyleKitRegistry, getAllStyleKits, getAllStyleKits);

  return (
    <CardGroup title="UI 风格">
      <div className="grid grid-cols-1 gap-mio-base sm:grid-cols-3">
        {kits.map((kit) => {
          const active = kit.id === theme.styleKitId;
          return (
            <button
              key={kit.id}
              type="button"
              aria-pressed={active}
              onClick={() => theme.setStyleKitId(kit.id)}
              className={`mio-pressable flex cursor-pointer flex-col gap-mio-compact rounded-[var(--mio-radius-lg)] border bg-[var(--mio-slot-card-bg)] p-mio-base text-left ${
                active
                  ? "border-[var(--mio-accent)] ring-1 ring-[var(--mio-accent)]/20"
                  : "border-[var(--mio-hairline)]"
              }`}
            >
              <StyleKitWireframePreview kit={kit} />

              <div className="flex flex-col gap-mio-2xs px-0.5">
                <div className="flex items-center justify-between gap-mio-md">
                  <span className="truncate text-mio-base font-semibold text-[var(--mio-text)]">
                    {kit.label}
                  </span>
                  {active && (
                    <span
                      aria-label="当前启用"
                      className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent)]/14 text-[var(--mio-accent)]"
                    >
                      <AppIcons.Copied className="h-3 w-3" />
                    </span>
                  )}
                </div>
                <div className="text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
                  {kit.description}
                </div>
              </div>
            </button>
          );
        })}
      </div>
    </CardGroup>
  );
}
