import { CardGroup, SegmentedPill, type SegmentedOption } from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { ColorMode } from "@/designsystem/theme/presets";
import { useThemeStore } from "@/store/themeStore";

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
];

const MODE_CARDS: readonly {
  mode: ColorMode;
  title: string;
  desc: string;
  icon: "System" | "Light" | "Dark";
}[] = [
  { mode: "system", title: "跟随系统", desc: "自动跟随 Windows 明暗切换", icon: "System" },
  { mode: "light", title: "浅色模式", desc: "柔和亮色纸面，适合日间阅读", icon: "Light" },
  { mode: "dark", title: "深色模式", desc: "低眩光深色表面，护眼专注", icon: "Dark" },
];

/**
 * 通用设置 · 第一项：颜色模式（1:1 对齐安卓通用设置首位入口，无弹窗原位即点即换）。
 */
export function ColorModeSection() {
  const colorMode = useThemeStore((s) => s.colorMode);
  const setColorMode = useThemeStore((s) => s.setColorMode);

  return (
    <div className="flex flex-col gap-4">
      <CardGroup
        title="外观明暗"
        titleAction={
          <SegmentedPill
            value={colorMode}
            options={COLOR_MODE_OPTIONS}
            onChange={setColorMode}
            size="sm"
          />
        }
        bodyClassName="grid grid-cols-1 gap-3 sm:grid-cols-3"
      >
        {MODE_CARDS.map((card) => {
          const Icon = AppIcons[card.icon];
          const active = colorMode === card.mode;
          return (
            <button
              key={card.mode}
              type="button"
              onClick={() => setColorMode(card.mode)}
              className={`mio-pressable flex cursor-pointer flex-col gap-2.5 rounded-[16px] border p-4 text-left transition-colors ${
                active
                  ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/55"
                  : "border-[var(--mio-border)]/80 bg-[var(--mio-surface-container)]/35"
              }`}
            >
              <div className="flex items-center justify-between">
                <span
                  className={`flex h-9 w-9 items-center justify-center rounded-full ${
                    active
                      ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                      : "bg-[var(--mio-surface-elevated)] text-[var(--mio-text-muted)]"
                  }`}
                >
                  <Icon className="h-[18px] w-[18px]" />
                </span>
                {active && <AppIcons.Copied className="h-4 w-4 text-[var(--mio-accent)]" />}
              </div>
              <div className="flex flex-col gap-0.5">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                  {card.title}
                </span>
                <span className="text-[11.5px] text-[var(--mio-text-muted)]">{card.desc}</span>
              </div>
            </button>
          );
        })}
      </CardGroup>
    </div>
  );
}
