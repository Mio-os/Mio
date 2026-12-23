interface TactileSwitchProps {
  checked: boolean;
  onChange: (next: boolean) => void;
  label: string;
  disabled?: boolean;
}

/**
 * 桌面级精炼触感开关（22×38px 紧凑比例 + 干练 ease-out 位移，无廉价过冲弹跳）。
 */
export function TactileSwitch({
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
      className={`mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-full transition-[background-color,box-shadow] duration-150 disabled:cursor-default disabled:opacity-45 ${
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
        className="mio-tactile-switch-thumb block rounded-full bg-[var(--mio-switch-thumb)] transition-transform duration-150"
      />
    </button>
  );
}
