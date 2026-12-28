import { useEffect, useRef, useState, type ReactNode } from "react";
import { Z_CLASS } from "../theme/layers";
import { useStylePackControl } from "../theme/stylePackContext";
import type { SegmentedOption } from "./SegmentedPill";
import { Surface } from "./Surface";

export interface SettingsSubTabsProps<T extends string = string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  /** 右侧仅用于真正属于整栏全局的摘要或辅助操作（局部卡片/列表新建严禁上浮至此） */
  trailing?: ReactNode;
  className?: string;
}

/** `SettingsSubTabs` 默认实现。 */
export function DefaultSettingsSubTabs<T extends string>({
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
  const [overflowEdge, setOverflowEdge] = useState<{ left: boolean; right: boolean }>({
    left: false,
    right: false,
  });

  useEffect(() => {
    const el = tabRefs.current[value];
    if (el && typeof el.scrollIntoView === "function") {
      el.scrollIntoView({ behavior: "auto", inline: "nearest", block: "nearest" });
    }
  }, [value, options.length]);

  useEffect(() => {
    const container = tablistRef.current;
    if (!container) return;
    const syncEdges = () => {
      const maxScroll = Math.max(0, container.scrollWidth - container.clientWidth);
      const nextLeft = container.scrollLeft > 4;
      const nextRight = maxScroll > 4 && container.scrollLeft < maxScroll - 4;
      setOverflowEdge((prev) =>
        prev.left === nextLeft && prev.right === nextRight
          ? prev
          : { left: nextLeft, right: nextRight },
      );
    };
    syncEdges();
    container.addEventListener("scroll", syncEdges, { passive: true });
    if (typeof ResizeObserver === "undefined") {
      return () => container.removeEventListener("scroll", syncEdges);
    }
    let lastWidth = Math.round(container.clientWidth);
    let rafId = 0;
    const ro = new ResizeObserver((entries) => {
      const entry = entries[entries.length - 1];
      const nextWidth = Math.round(entry?.contentRect?.width ?? container.clientWidth);
      syncEdges();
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
        syncEdges();
      });
    });
    ro.observe(container);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
      container.removeEventListener("scroll", syncEdges);
    };
  }, [options.length]);

  const edgeMask =
    overflowEdge.left && overflowEdge.right
      ? "linear-gradient(to right, transparent 0%, black 18px, black calc(100% - 18px), transparent 100%)"
      : overflowEdge.left
        ? "linear-gradient(to right, transparent 0%, black 18px, black 100%)"
        : overflowEdge.right
          ? "linear-gradient(to right, black 0%, black calc(100% - 18px), transparent 100%)"
          : undefined;

  return (
    <div
      className={`sticky top-0 ${Z_CLASS.floating} flex flex-wrap items-center justify-between gap-2.5 pb-1 ${className ?? ""}`.trim()}
    >
      <Surface
        ref={tablistRef}
        slot="pill"
        radius="pill"
        role="tablist"
        style={edgeMask ? { WebkitMaskImage: edgeMask, maskImage: edgeMask } : undefined}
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
              className={`inline-flex h-full shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-mio-pill border-mio-hairline px-3.5 text-mio-sm font-medium ${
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

/**
 * 设置二级页吸顶胶囊分段栏（支持 `StylePack.controls.SettingsSubTabs` 覆写）：
 * - 44px 视觉高度与左侧设置侧栏顶条严格齐平，滚动时平滑吸顶且消费全局 `pill` 材质槽；
 * - 选中页签采用与左侧导航激活项同源的浮起圆角胶囊语言，右侧保持纯净不杂糅局部新建按钮；
 * - 窄屏溢出可横向滑动时自动呈现边缘柔光渐隐提示。
 */
export function SettingsSubTabs<T extends string>(props: SettingsSubTabsProps<T>) {
  const Override = useStylePackControl("SettingsSubTabs");
  if (Override) return <Override {...props} />;
  return <DefaultSettingsSubTabs {...props} />;
}
