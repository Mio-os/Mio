import { EntityCard } from "@/designsystem/components/EntityCard";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  THEME_PRESETS,
  type ColorMode,
  type SurfaceStyle,
} from "@/designsystem/theme/presets";
import { useThemeStore } from "@/store/themeStore";

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
];

const MATERIAL_OPTIONS: readonly SegmentedOption<SurfaceStyle>[] = [
  { value: "glass", label: "毛玻璃" },
  { value: "grain", label: "细颗粒" },
  { value: "clean", label: "纯色" },
];

const PRESET_LIST = Object.values(THEME_PRESETS);

/**
 * 设置分区：外观与主题（实装，实时作用于全站 4 套 Mio 主题与材质引擎）。
 */
export function AppearanceSection() {
  const { presetId, colorMode, surfaceStyle, setPresetId, setColorMode, setSurfaceStyle } =
    useThemeStore();

  return (
    <div className="flex flex-col gap-4">
      <EntityCard className="flex flex-col gap-3.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">Mio 主题配色</div>
        <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
          {PRESET_LIST.map((p) => {
            const active = p.id === presetId;
            return (
              <button
                key={p.id}
                type="button"
                onClick={() => setPresetId(p.id)}
                className={`mio-tactile flex cursor-pointer flex-col gap-2 rounded-[13px] border px-3 py-2.5 text-left transition-colors ${
                  active
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/55"
                    : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/50 hover:bg-[var(--mio-surface-hover)]"
                }`}
              >
                <div className="flex items-center gap-1">
                  {p.swatches.map((hex, i) => (
                    <span
                      key={i}
                      style={{ backgroundColor: hex }}
                      className="h-3.5 w-3.5 rounded-full border border-black/10"
                    />
                  ))}
                </div>
                <span className="text-[12.5px] font-medium text-[var(--mio-text)]">{p.label}</span>
              </button>
            );
          })}
        </div>
      </EntityCard>

      <EntityCard className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13.5px] font-medium text-[var(--mio-text)]">色彩模式</span>
          <SegmentedPill
            value={colorMode}
            options={COLOR_MODE_OPTIONS}
            onChange={setColorMode}
            size="md"
          />
        </div>

        <div className="h-px bg-[var(--mio-border)]/70" />

        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13.5px] font-medium text-[var(--mio-text)]">界面材质</span>
          <SegmentedPill
            value={surfaceStyle}
            options={MATERIAL_OPTIONS}
            onChange={setSurfaceStyle}
            size="md"
          />
        </div>
      </EntityCard>
    </div>
  );
}
