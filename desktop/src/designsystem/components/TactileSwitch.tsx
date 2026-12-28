import { useStylePackControl } from "../theme/stylePackContext";

export interface TactileSwitchProps {
  checked: boolean;
  onChange: (next: boolean) => void;
  label: string;
  disabled?: boolean;
}

/** `TactileSwitch` 默认实现（供未覆写 `StylePack.controls.TactileSwitch` 时及风格包覆写复用）。 */
export function DefaultTactileSwitch({
  checked,
  onChange,
  label,
  disabled = false,
}: TactileSwitchProps) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      style={{
        boxShadow: checked
          ? "var(--mio-shadow-switch-track-checked)"
          : "var(--mio-shadow-switch-track)",
      }}
      className={`mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-mio-pill transition-[background-color,box-shadow] duration-mio-fast disabled:cursor-default disabled:opacity-45 ${
        checked
          ? "bg-[var(--mio-switch-track-checked-bg)]"
          : "bg-[var(--mio-switch-track-bg)]"
      }`}
    >
      <span
        style={{
          boxShadow: "var(--mio-shadow-switch-thumb)",
          transitionTimingFunction: "var(--mio-ease-out)",
        }}
        className="mio-tactile-switch-thumb block rounded-mio-pill bg-[var(--mio-switch-thumb)] transition-transform duration-mio-fast"
      />
    </button>
  );
}

/**
 * 桌面级精炼触感开关（22×38px 紧凑比例 + 干练 ease-out 位移，支持 `StylePack.controls.TactileSwitch` 覆写）。
 */
export function TactileSwitch(props: TactileSwitchProps) {
  const Override = useStylePackControl("TactileSwitch");
  if (Override) return <Override {...props} />;
  return <DefaultTactileSwitch {...props} />;
}
