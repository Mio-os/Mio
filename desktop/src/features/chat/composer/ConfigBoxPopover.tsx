import { Popover } from "@/designsystem/components/Popover";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  THEME_PRESET_LIST,
  type ColorMode,
  type SurfaceStyle,
} from "@/designsystem/theme/presets";
import { useThemeStore } from "@/store/themeStore";

export type PermissionMode = "readonly" | "auto" | "full";

interface ConfigBoxPopoverProps {
  open: boolean;
  onClose: () => void;
  permissionMode: PermissionMode;
  onChangePermission: (mode: PermissionMode) => void;
  autoFollow: boolean;
  onChangeAutoFollow: (v: boolean) => void;
}

const COLOR_MODES: { id: ColorMode; label: string; Icon: typeof AppIcons.System }[] = [
  { id: "system", label: "跟随", Icon: AppIcons.System },
  { id: "light", label: "浅色", Icon: AppIcons.Light },
  { id: "dark", label: "深色", Icon: AppIcons.Dark },
];

const SURFACE_STYLES: { id: SurfaceStyle; label: string }[] = [
  { id: "glass", label: "毛玻璃" },
  { id: "grain", label: "柔和颗粒" },
  { id: "clean", label: "纯色" },
];

const PERMISSION_OPTIONS: {
  id: PermissionMode;
  label: string;
  desc: string;
  Icon: typeof AppIcons.ShieldReadOnly;
}[] = [
  { id: "readonly", label: "文件只读", desc: "放行只读查询，写入需审批", Icon: AppIcons.ShieldReadOnly },
  { id: "auto", label: "自主模式", desc: "放行常规操作，高敏命令审批", Icon: AppIcons.ShieldAuto },
  { id: "full", label: "完全访问", desc: "一次授权，连续执行全部工具", Icon: AppIcons.ShieldFull },
];

/**
 * 悬浮毛玻璃「会话配置与外观盒」（还原安卓 Mio ConfigBox + 主题四色圆块 + Pinterest 触感开关）。
 */
export function ConfigBoxPopover({
  open,
  onClose,
  permissionMode,
  onChangePermission,
  autoFollow,
  onChangeAutoFollow,
}: ConfigBoxPopoverProps) {
  const theme = useThemeStore();

  return (
    <Popover open={open} onClose={onClose} align="right" side="bottom" widthClass="w-[316px]">
      <div className="flex select-none flex-col gap-3 p-1.5">
        {/* 主题四色圆块（1:1 还原安卓 Mio Claude / 马卡龙 / 松烟绿 / 墨岩） */}
        <section className="flex flex-col gap-2">
          <div className="flex items-center justify-between px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
            <span className="flex items-center gap-1.5">
              <AppIcons.Theme className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
              <span>主题配色</span>
            </span>
          </div>
          <div className="grid grid-cols-4 gap-1.5">
            {THEME_PRESET_LIST.map((preset) => {
              const selected = theme.presetId === preset.id;
              return (
                <button
                  key={preset.id}
                  type="button"
                  onClick={() => theme.setPresetId(preset.id)}
                  className={`mio-tactile flex cursor-pointer flex-col items-center gap-1.5 rounded-[12px] border p-2 transition-colors ${
                    selected
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/55"
                      : "border-transparent bg-[var(--mio-surface-container)]/60 hover:bg-[var(--mio-surface-hover)]"
                  }`}
                >
                  <div className="relative grid h-8 w-8 grid-cols-2 grid-rows-2 overflow-hidden rounded-full border border-black/10 shadow-[0_1px_3px_rgba(0,0,0,0.12)]">
                    {preset.swatches.map((hex, i) => (
                      <span key={i} style={{ backgroundColor: hex }} />
                    ))}
                    {selected && (
                      <span className="absolute inset-0 flex items-center justify-center bg-black/22 text-white">
                        <AppIcons.Copied className="h-4 w-4 stroke-[2.5]" />
                      </span>
                    )}
                  </div>
                  <span className="text-[11px] font-medium text-[var(--mio-text)]">
                    {preset.label}
                  </span>
                </button>
              );
            })}
          </div>
        </section>

        {/* 明暗与材质两段物理滑槽 */}
        <section className="grid grid-cols-2 gap-2">
          <div className="flex flex-col gap-1">
            <span className="px-1 text-[11px] text-[var(--mio-text-muted)]">外观</span>
            <div
              style={{ boxShadow: "var(--mio-shadow-inset)" }}
              className="grid grid-cols-3 rounded-[10px] bg-[var(--mio-surface-container)] p-0.5"
            >
              {COLOR_MODES.map(({ id, label, Icon }) => {
                const active = theme.colorMode === id;
                return (
                  <button
                    key={id}
                    type="button"
                    onClick={() => theme.setColorMode(id)}
                    title={label}
                    className={`mio-tactile flex h-7 cursor-pointer items-center justify-center rounded-[8px] text-[11px] transition-all ${
                      active
                        ? "bg-[var(--mio-surface)] font-medium text-[var(--mio-accent)] shadow-[0_1px_3px_rgba(0,0,0,0.12)]"
                        : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                    }`}
                  >
                    <Icon className="h-3.5 w-3.5" />
                  </button>
                );
              })}
            </div>
          </div>

          <div className="flex flex-col gap-1">
            <span className="px-1 text-[11px] text-[var(--mio-text-muted)]">表面材质</span>
            <div
              style={{ boxShadow: "var(--mio-shadow-inset)" }}
              className="grid grid-cols-3 rounded-[10px] bg-[var(--mio-surface-container)] p-0.5"
            >
              {SURFACE_STYLES.map(({ id, label }) => {
                const active = theme.surfaceStyle === id;
                return (
                  <button
                    key={id}
                    type="button"
                    onClick={() => theme.setSurfaceStyle(id)}
                    className={`mio-tactile flex h-7 cursor-pointer items-center justify-center rounded-[8px] text-[10.5px] transition-all ${
                      active
                        ? "bg-[var(--mio-surface)] font-medium text-[var(--mio-accent)] shadow-[0_1px_3px_rgba(0,0,0,0.12)]"
                        : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                    }`}
                  >
                    {label}
                  </button>
                );
              })}
            </div>
          </div>
        </section>

        <div className="h-px bg-[var(--mio-border)]/70" />

        {/* Harness 会话权限三档（还原安卓盾牌档位） */}
        <section className="flex flex-col gap-1">
          <div className="px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
            会话权限档位
          </div>
          {PERMISSION_OPTIONS.map(({ id, label, desc, Icon }) => {
            const active = permissionMode === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => onChangePermission(id)}
                className={`mio-tactile flex cursor-pointer items-center justify-between gap-2 rounded-[10px] px-2.5 py-2 text-left transition-colors ${
                  active
                    ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                    : "hover:bg-[var(--mio-surface-hover)]/75"
                }`}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <Icon
                    className={`h-4 w-4 shrink-0 ${
                      active ? "text-[var(--mio-accent)]" : "text-[var(--mio-text-muted)]"
                    }`}
                  />
                  <span className="min-w-0">
                    <div className="text-[12.5px] font-medium leading-tight">{label}</div>
                    <div className="truncate text-[11px] opacity-75">{desc}</div>
                  </span>
                </span>
                {active && <AppIcons.Copied className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />}
              </button>
            );
          })}
        </section>

        <div className="h-px bg-[var(--mio-border)]/70" />

        {/* 物理触感开关区 */}
        <section className="flex items-center justify-between px-1 py-0.5">
          <div>
            <div className="text-[12.5px] font-medium text-[var(--mio-text)]">流式自动追底</div>
            <div className="text-[11px] text-[var(--mio-text-muted)]">生成期间自动贴合底部阅读</div>
          </div>
          <TactileSwitch
            checked={autoFollow}
            onChange={onChangeAutoFollow}
            label="流式自动追底"
          />
        </section>
      </div>
    </Popover>
  );
}
