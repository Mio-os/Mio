interface TactileSwitchProps {
  checked: boolean;
  onChange: (next: boolean) => void;
  label: string;
  disabled?: boolean;
}

/**
 * Pinterest 级物理触感开关（Tactile Switch）：
 * 凹槽内阴影 + 顶部高光实心滑块 + 柔和投影 + 弹簧弹性位移。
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
          ? "inset 0 1px 2px rgba(0,0,0,0.22), 0 0 0 1px color-mix(in srgb, var(--mio-accent) 45%, transparent)"
          : "var(--mio-shadow-inset)",
      }}
      className={`relative inline-flex h-[24px] w-[42px] shrink-0 cursor-pointer select-none items-center rounded-full p-[3px] transition-colors duration-200 disabled:cursor-default disabled:opacity-45 ${
        checked ? "bg-[var(--mio-accent)]" : "bg-[var(--mio-surface-hover)]"
      }`}
    >
      <span
        style={{
          boxShadow:
            "0 2px 5px rgba(0,0,0,0.22), 0 1px 1px rgba(0,0,0,0.12), inset 0 1px 0 rgba(255,255,255,0.85)",
        }}
        className={`block h-[18px] w-[18px] rounded-full bg-[var(--mio-switch-thumb)] transition-transform duration-200 ease-[cubic-bezier(0.34,1.56,0.64,1)] ${
          checked ? "translate-x-[18px]" : "translate-x-0"
        }`}
      />
    </button>
  );
}
