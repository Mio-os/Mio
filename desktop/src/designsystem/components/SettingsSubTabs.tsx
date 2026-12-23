import { useEffect, useRef, type ReactNode } from "react";
import type { SegmentedOption } from "./SegmentedPill";
import { Surface } from "./Surface";

export interface SettingsSubTabsProps<T extends string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  /** 右侧仅用于真正属于整栏全局的摘要或辅助操作（局部卡片/列表新建严禁上浮至此） */
  trailing?: ReactNode;
  className?: string;
}

/**
 * 设置二级页吸顶胶囊分段栏（用于偏好设置 5 分层、提供商 5 渠道、提示注入 2 页签、工具集合 4 分段）：
 * - 44px 视觉高度与左侧设置侧栏顶条严格齐平，滚动时平滑吸顶且消费全局 `pill` 材质槽；
 * - 选中页签采用与左侧导航激活项同源的浮起圆角胶囊语言，右侧保持纯净不杂糅局部新建按钮。
 */
export function SettingsSubTabs<T extends string>({
  value,
  options,
  onChange,
  trailing,
  className,
}: SettingsSubTabsProps<T>) {
  const tablistRef = useRef<HTMLDivElement>(null);
  const tabRefs = useRef<Record<string, HTMLButtonElement | null>>({});
  const activeValueRef = useRef(value);
  activeValueRef.current = value;

  useEffect(() => {
    const el = tabRefs.current[value];
    if (el && typeof el.scrollIntoView === "function") {
      el.scrollIntoView({ behavior: "auto", inline: "nearest", block: "nearest" });
    }
  }, [value, options.length]);

  useEffect(() => {
    const container = tablistRef.current;
    if (!container || typeof ResizeObserver === "undefined") return;
    let lastWidth = Math.round(container.clientWidth);
    let rafId = 0;
    const ro = new ResizeObserver((entries) => {
      const entry = entries[entries.length - 1];
      const nextWidth = Math.round(entry?.contentRect?.width ?? container.clientWidth);
      if (nextWidth === lastWidth) return;
      lastWidth = nextWidth;
      if (nextWidth <= 0) return;
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        const el = tabRefs.current[activeValueRef.current];
        if (el && typeof el.scrollIntoView === "function") {
          el.scrollIntoView({ behavior: "auto", inline: "nearest", block: "nearest" });
        }
      });
    });
    ro.observe(container);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, []);

  return (
    <div
      className={`sticky top-0 z-20 flex flex-wrap items-center justify-between gap-2.5 pb-1 ${className ?? ""}`.trim()}
    >
      <Surface
        ref={tablistRef}
        slot="pill"
        radius="pill"
        role="tablist"
        className="mio-scroll-hidden inline-flex h-mio-touch max-w-full items-center gap-1 overflow-x-auto p-mio-xs"
      >
        {options.map((opt) => {
          const active = opt.value === value;
          return (
            <button
              key={opt.value}
              ref={(el) => {
                if (el) tabRefs.current[opt.value] = el;
                else delete tabRefs.current[opt.value];
              }}
              type="button"
              role="tab"
              aria-selected={active}
              onClick={() => onChange(opt.value)}
              style={active ? { boxShadow: "var(--mio-shadow-nav-child)" } : undefined}
              className={`inline-flex h-[34px] shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-full border px-3.5 text-mio-sm font-medium ${
                active
                  ? "mio-tactile border-[var(--mio-nav-active-border)] bg-[var(--mio-nav-active-bg)] text-[var(--mio-text)]"
                  : "mio-pressable border-transparent text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              {opt.icon && (
                <span
                  className={`inline-flex shrink-0 items-center ${
                    active ? "text-[var(--mio-accent)]" : "opacity-75"
                  }`}
                >
                  {opt.icon}
                </span>
              )}
              <span>{opt.label}</span>
            </button>
          );
        })}
      </Surface>

      {trailing && <div className="flex shrink-0 items-center gap-2">{trailing}</div>}
    </div>
  );
}
