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
          ? "inset 0 1px 1.5px rgba(0,0,0,0.18)"
          : "inset 0 1px 2px rgba(0,0,0,0.22), inset 0 0 0 1px var(--mio-hairline)",
      }}
      className={`relative inline-flex h-[22px] w-[38px] shrink-0 cursor-pointer select-none items-center rounded-full p-[3px] transition-[background-color,box-shadow] duration-150 disabled:cursor-default disabled:opacity-45 ${
        checked ? "bg-[var(--mio-accent)]" : "bg-[var(--mio-segment-track)]"
      }`}
    >
      <span
        style={{
          boxShadow: "0 1px 3px rgba(0,0,0,0.28), inset 0 1px 0 rgba(255,255,255,0.85)",
          transitionTimingFunction: "var(--mio-ease-out)",
        }}
        className={`block h-[16px] w-[16px] rounded-full bg-[var(--mio-switch-thumb)] transition-transform duration-150 ${
          checked ? "translate-x-[16px]" : "translate-x-0"
        }`}
      />
    </button>
  );
}
