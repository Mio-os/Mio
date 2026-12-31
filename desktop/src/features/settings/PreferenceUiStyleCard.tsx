import { useMemo, useState, useSyncExternalStore } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  CardGroup,
  getAllStylePacks,
  getColorCatalogFacade,
  InteractiveSurfaceCard,
  resolveStylePack,
  StyleTuningPanel,
  subscribeStylePackRegistry,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

/**
 * 外观设置第 1 块：UI 风格包选择与声明式微调（开放式 StylePack 架构）：
 * - 自动枚举内置与运行期注册的全部 `StylePack`，将完整 `BaseColorInput` 传入各包自持的 `pack.PreviewCard`；
 * - 统一以 `<StyleTuningPanel />` 原位折叠呈现当前包声明的微调项（当 `activePack.tuningSchema.length === 0` 时零渲染）。
 */
export function PreferenceUiStyleCard() {
  const colorCatalog = getColorCatalogFacade();
  const [tuningExpanded, setTuningExpanded] = useState(false);
  const theme = useThemeStore(
    useShallow((s) => ({
      styleKitId: s.styleKitId,
      resolvedMode: s.resolvedMode,
      presetId: s.presetId,
      activeCustomColorId: s.activeCustomColorId,
      savedColorThemes: s.savedColorThemes,
      inkPackId: s.inkPackId,
      activeTuning: s.activeTuning,
      isTuningCustomized: s.isTuningCustomized,
      setStyleKitId: s.setStyleKitId,
      setStyleTuningValue: s.setStyleTuningValue,
      resetStyleTuning: s.resetStyleTuning,
    })),
  );
  const packs = useSyncExternalStore(
    subscribeStylePackRegistry,
    getAllStylePacks,
    getAllStylePacks,
  );
  const isDark = theme.resolvedMode === "dark";

  const previewBaseInput = useMemo(() => {
    const activeCustom = theme.activeCustomColorId
      ? theme.savedColorThemes.find((t) => t.id === theme.activeCustomColorId) ?? null
      : null;
    return colorCatalog.resolveBaseColorInput(
      theme.presetId,
      isDark,
      activeCustom ? activeCustom.seedHex : null,
      activeCustom ? activeCustom.variant : "tonal_spot",
      theme.inkPackId,
      activeCustom ? (isDark ? activeCustom.darkScheme : activeCustom.lightScheme) : null,
    );
  }, [
    colorCatalog,
    theme.presetId,
    theme.activeCustomColorId,
    theme.savedColorThemes,
    theme.inkPackId,
    isDark,
  ]);

  const activePack = useMemo(
    () => resolveStylePack(theme.styleKitId, packs),
    [theme.styleKitId, packs],
  );

  return (
    <CardGroup title="UI 风格">
      <div className="grid grid-cols-1 gap-mio-base sm:grid-cols-2 lg:grid-cols-4">
        {packs.map((pack) => {
          const active = pack.id === activePack.id;
          const Preview = pack.PreviewCard;
          return (
            <InteractiveSurfaceCard
              key={pack.id}
              slot={active ? "cardSelected" : "card"}
              radius="lg"
              pressFeedback="pressable"
              aria-pressed={active}
              onClick={() => theme.setStyleKitId(pack.id)}
              className="flex h-auto flex-col items-stretch justify-start gap-mio-compact whitespace-normal p-mio-base text-left font-normal"
            >
              <Preview
                baseInput={previewBaseInput}
                tuning={active ? theme.activeTuning : undefined}
              />

              <div className="flex flex-col gap-mio-2xs px-0.5">
                <div className="flex items-center justify-between gap-mio-md">
                  <span className="truncate text-mio-base font-semibold text-[var(--mio-text)]">
                    {pack.label}
                  </span>
                  {active && (
                    <span
                      aria-label="当前启用"
                      className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-mio-pill bg-[var(--mio-accent)]/14 text-[var(--mio-accent)]"
                    >
                      <AppIcons.Copied className="h-3 w-3" />
                    </span>
                  )}
                </div>
                <div className="text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
                  {pack.description}
                </div>
              </div>
            </InteractiveSurfaceCard>
          );
        })}
      </div>

      <StyleTuningPanel
        schema={activePack.tuningSchema}
        values={theme.activeTuning}
        isCustomized={theme.isTuningCustomized}
        expanded={tuningExpanded}
        onExpandedChange={setTuningExpanded}
        onChange={theme.setStyleTuningValue}
        onReset={theme.resetStyleTuning}
      />
    </CardGroup>
  );
}
