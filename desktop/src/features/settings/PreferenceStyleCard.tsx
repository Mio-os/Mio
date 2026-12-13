import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Badge,
  BUILTIN_SURFACE_PACK_LIST,
  CardGroup,
  SegmentedPill,
  STYLE_KIT_LIST,
  type ColorMode,
  type SegmentedOption,
  type SurfacePackId,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
];

const SURFACE_PACK_OPTIONS: readonly SegmentedOption<SurfacePackId>[] =
  BUILTIN_SURFACE_PACK_LIST.map((pack) => ({
    value: pack.id,
    label: pack.label,
  }));

/**
 * 外观设置第 1、2 层独立入口：
 * - 界面风格（骨相）：控制窗口外壳形态、圆角刻度、动效与空间光影拓扑；
 * - 表面材质包（面料）与外观明暗：独立控制光学通透、细颗粒纸纹与浅/深色切换，绝不互相覆写。
 */
export function PreferenceStyleCard() {
  const theme = useThemeStore(
    useShallow((s) => ({
      styleKitId: s.styleKitId,
      surfacePackId: s.surfacePackId,
      colorMode: s.colorMode,
      setStyleKitId: s.setStyleKitId,
      setSurfacePackId: s.setSurfacePackId,
      setColorMode: s.setColorMode,
    })),
  );

  return (
    <div className="flex flex-col gap-5">
      <CardGroup title="界面风格" bodyClassName="flex flex-col gap-2.5">
        <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
          {STYLE_KIT_LIST.map((kit) => {
            const active = kit.id === theme.styleKitId;
            return (
              <button
                key={kit.id}
                type="button"
                aria-pressed={active}
                onClick={() => theme.setStyleKitId(kit.id)}
                className={`mio-pressable flex cursor-pointer flex-col gap-2 rounded-[var(--mio-radius-md)] border px-3.5 py-3 text-left ${
                  active
                    ? "border-[var(--mio-accent)]/70 bg-[var(--mio-accent-soft)]/50"
                    : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]"
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="text-[13px] font-medium text-[var(--mio-text)]">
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
                <div className="flex flex-wrap items-center gap-1.5 pt-0.5">
                  <Badge tone="outline" size="xs">
                    顶栏 {kit.chrome.topBarHeightPx}px
                  </Badge>
                  <Badge tone="outline" size="xs">
                    主圆角 {kit.radii.lg}px
                  </Badge>
                  <Badge tone="outline" size="xs">
                    动效 {kit.motion.pressDurationMs}ms
                  </Badge>
                </div>
              </button>
            );
          })}
        </div>
      </CardGroup>

      <CardGroup title="明暗与材质" divided bodyClassName="flex flex-col">
        <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">外观明暗</div>
            <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
              切换浅色、深色或跟随系统自动切换
            </div>
          </div>
          <SegmentedPill
            value={theme.colorMode}
            options={COLOR_MODE_OPTIONS}
            onChange={theme.setColorMode}
            size="sm"
          />
        </div>
        <div className="flex flex-wrap items-center justify-between gap-3 pt-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">表面材质包</div>
            <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
              独立控制侧边栏、卡片与聊天气泡的光学通透与颗粒质感
            </div>
          </div>
          <SegmentedPill
            value={theme.surfacePackId}
            options={SURFACE_PACK_OPTIONS}
            onChange={theme.setSurfacePackId}
            size="sm"
          />
        </div>
      </CardGroup>
    </div>
  );
}
