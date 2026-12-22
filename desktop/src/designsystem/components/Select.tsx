import {
  Children,
  Fragment,
  isValidElement,
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent as ReactKeyboardEvent,
  type ReactElement,
  type ReactNode,
} from "react";
import { createPortal } from "react-dom";
import { AppIcons } from "../icons/AppIcons";
import { Z_CLASS } from "../theme/layers";
import { Surface } from "./Surface";

export type SelectVariant = "field" | "inline";

export interface SelectOption {
  value: string;
  label: string;
  description?: string;
  group?: string;
  /** 可选稳定分组键（如 providerId），确保重名分组绝不误合并 */
  groupKey?: string;
  /** 可选分组段头小图标 */
  groupIcon?: ReactNode;
  icon?: ReactNode;
  disabled?: boolean;
  keywords?: string;
}

export interface SelectChangeEvent {
  target: { value: string; name?: string };
  currentTarget: { value: string; name?: string };
}

export interface SelectProps {
  value?: string | number;
  defaultValue?: string | number;
  options?: readonly SelectOption[];
  children?: ReactNode;
  onValueChange?: (value: string) => void;
  onChange?: (event: SelectChangeEvent) => void;
  variant?: SelectVariant;
  placeholder?: string;
  searchable?: boolean;
  searchPlaceholder?: string;
  emptyLabel?: string;
  align?: "left" | "right";
  menuMinWidth?: number;
  disabled?: boolean;
  className?: string;
  id?: string;
  name?: string;
  title?: string;
  "aria-label"?: string;
  "aria-labelledby"?: string;
  "aria-describedby"?: string;
}

const VIEWPORT_MARGIN = 12;
const MENU_GAP = 6;
const ESTIMATED_MENU_MAX_H = 320;

function extractNodeText(node: ReactNode): string {
  if (node == null || typeof node === "boolean") return "";
  if (typeof node === "string" || typeof node === "number") return String(node);
  if (Array.isArray(node)) return node.map(extractNodeText).join("");
  if (isValidElement<{ children?: ReactNode }>(node)) {
    return extractNodeText(node.props.children);
  }
  return "";
}

function parseOptionsFromChildren(children: ReactNode, group?: string): SelectOption[] {
  const result: SelectOption[] = [];
  Children.forEach(children, (child) => {
    if (!isValidElement(child)) return;
    if (child.type === Fragment) {
      const frag = child as ReactElement<{ children?: ReactNode }>;
      result.push(...parseOptionsFromChildren(frag.props.children, group));
      return;
    }
    if (child.type === "optgroup") {
      const optgroup = child as ReactElement<{ label?: string; children?: ReactNode }>;
      result.push(...parseOptionsFromChildren(optgroup.props.children, optgroup.props.label));
      return;
    }
    if (child.type === "option") {
      const opt = child as ReactElement<{
        value?: string | number;
        disabled?: boolean;
        children?: ReactNode;
      }>;
      const label = extractNodeText(opt.props.children).trim();
      const rawValue = opt.props.value !== undefined ? String(opt.props.value) : label;
      result.push({
        value: rawValue,
        label: label || rawValue,
        group,
        disabled: Boolean(opt.props.disabled),
      });
    }
  });
  return result;
}

interface MenuCoords {
  top: number;
  left: number;
  width: number;
  placement: "bottom" | "top";
}

function computeMenuCoords(
  triggerRect: DOMRect,
  align: "left" | "right",
  minWidth: number,
  measuredH: number,
): MenuCoords {
  const vw = Math.max(window.innerWidth || 1024, 320);
  const vh = Math.max(window.innerHeight || 768, 320);
  const width = Math.min(Math.max(triggerRect.width, minWidth), vw - VIEWPORT_MARGIN * 2);

  const rawLeft = align === "right" ? triggerRect.right - width : triggerRect.left;
  const left = Math.max(VIEWPORT_MARGIN, Math.min(rawLeft, vw - VIEWPORT_MARGIN - width));

  const spaceBelow = vh - triggerRect.bottom - VIEWPORT_MARGIN - MENU_GAP;
  const spaceAbove = triggerRect.top - VIEWPORT_MARGIN - MENU_GAP;
  const neededH = Math.min(measuredH || ESTIMATED_MENU_MAX_H, ESTIMATED_MENU_MAX_H);
  const openAbove = spaceBelow < neededH && spaceAbove > spaceBelow;

  if (openAbove) {
    const top = Math.max(VIEWPORT_MARGIN, triggerRect.top - MENU_GAP - Math.min(neededH, spaceAbove));
    return { top, left, width, placement: "top" };
  }
  const top = Math.min(
    vh - VIEWPORT_MARGIN - Math.min(neededH, Math.max(120, spaceBelow)),
    triggerRect.bottom + MENU_GAP,
  );
  return { top: Math.max(VIEWPORT_MARGIN, top), left, width, placement: "bottom" };
}

/**
 * 全站唯一自定义下拉选择器（彻底取代丑陋的原生 `<select>`）：
 * - `variant="field"`：柔和圆角输入框触发器，适合堆叠表单与编辑面板；
 * - `variant="inline"`：无框悬停胶囊触发器，适合 macOS / Linear 风格横向设置行；
 * - 支持富结构 `options`（图标 / 副标题 / 分组 / 关键词）并无缝兼容既有 `<option>`/`<optgroup>` 子节点；
 * - 超过 8 项自动启用内置搜索过滤，支持全键盘导航与视口碰撞自动翻转。
 */
export function Select({
  value,
  defaultValue,
  options,
  children,
  onValueChange,
  onChange,
  variant = "field",
  placeholder = "请选择…",
  searchable,
  searchPlaceholder = "搜索选项…",
  emptyLabel = "暂无匹配项",
  align,
  menuMinWidth,
  disabled = false,
  className = "",
  id,
  name,
  title,
  "aria-label": ariaLabel,
  "aria-labelledby": ariaLabelledBy,
  "aria-describedby": ariaDescribedBy,
}: SelectProps) {
  const listboxId = useId();
  const triggerRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const searchRef = useRef<HTMLInputElement>(null);
  const optionElsRef = useRef<Map<number, HTMLButtonElement>>(new Map());

  const allOptions = useMemo<SelectOption[]>(
    () => (options ? [...options] : parseOptionsFromChildren(children)),
    [options, children],
  );

  const isControlled = value !== undefined;
  const [internalValue, setInternalValue] = useState<string>(
    () => (defaultValue !== undefined ? String(defaultValue) : allOptions[0]?.value ?? ""),
  );
  const currentValue = isControlled ? String(value) : internalValue;

  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [activeIndex, setActiveIndex] = useState(-1);
  const [coords, setCoords] = useState<MenuCoords>({
    top: 0,
    left: 0,
    width: menuMinWidth ?? (variant === "inline" ? 240 : 200),
    placement: "bottom",
  });

  const resolvedAlign = align ?? (variant === "inline" ? "right" : "left");
  const resolvedMinWidth = menuMinWidth ?? (variant === "inline" ? 240 : 196);
  const showSearch = searchable ?? allOptions.length > 8;

  const selectedOption = useMemo(
    () => allOptions.find((opt) => opt.value === currentValue) ?? null,
    [allOptions, currentValue],
  );

  const filteredOptions = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return allOptions;
    return allOptions.filter((opt) => {
      const hay = `${opt.label} ${opt.description ?? ""} ${opt.group ?? ""} ${opt.keywords ?? ""} ${opt.value}`.toLowerCase();
      return hay.includes(q);
    });
  }, [allOptions, query]);

  const groupedSections = useMemo(() => {
    const sections: Array<{
      key: string;
      group: string | null;
      groupIcon?: ReactNode;
      items: Array<{ opt: SelectOption; idx: number }>;
    }> = [];
    const map = new Map<string, number>();
    filteredOptions.forEach((opt, idx) => {
      const key = opt.groupKey ?? opt.group ?? "";
      let secIdx = map.get(key);
      if (secIdx === undefined) {
        secIdx = sections.length;
        map.set(key, secIdx);
        sections.push({ key, group: opt.group ?? null, groupIcon: opt.groupIcon, items: [] });
      }
      sections[secIdx].items.push({ opt, idx });
    });
    return sections;
  }, [filteredOptions]);

  const commitValue = useCallback(
    (nextVal: string) => {
      if (!isControlled) setInternalValue(nextVal);
      if (nextVal !== currentValue) {
        onValueChange?.(nextVal);
        onChange?.({
          target: { value: nextVal, name },
          currentTarget: { value: nextVal, name },
        });
      }
      setOpen(false);
      setQuery("");
      triggerRef.current?.focus();
    },
    [isControlled, currentValue, onValueChange, onChange, name],
  );

  const findNextEnabled = useCallback(
    (start: number, delta: 1 | -1): number => {
      const len = filteredOptions.length;
      if (len === 0) return -1;
      for (let step = 0; step < len; step++) {
        const idx = (start + delta * step + len) % len;
        if (!filteredOptions[idx].disabled) return idx;
      }
      return -1;
    },
    [filteredOptions],
  );

  const updatePosition = useCallback(() => {
    const trigger = triggerRef.current;
    if (!trigger) return;
    const rect = trigger.getBoundingClientRect();
    const measuredH = menuRef.current?.offsetHeight ?? ESTIMATED_MENU_MAX_H;
    setCoords(computeMenuCoords(rect, resolvedAlign, resolvedMinWidth, measuredH));
  }, [resolvedAlign, resolvedMinWidth]);

  useLayoutEffect(() => {
    if (!open) return;
    updatePosition();
  }, [open, filteredOptions.length, updatePosition]);

  useEffect(() => {
    if (!open) return;
    const onResizeOrScroll = (e: Event) => {
      if (e.type === "scroll" && menuRef.current?.contains(e.target as Node | null)) return;
      updatePosition();
    };
    const onPointerDown = (e: MouseEvent) => {
      const target = e.target as Node | null;
      if (!target) return;
      if (menuRef.current?.contains(target) || triggerRef.current?.contains(target)) return;
      setOpen(false);
      setQuery("");
    };
    window.addEventListener("resize", onResizeOrScroll);
    window.addEventListener("scroll", onResizeOrScroll, true);
    window.addEventListener("mousedown", onPointerDown, true);
    return () => {
      window.removeEventListener("resize", onResizeOrScroll);
      window.removeEventListener("scroll", onResizeOrScroll, true);
      window.removeEventListener("mousedown", onPointerDown, true);
    };
  }, [open, updatePosition]);

  // 打开时保持纯高亮无外框（鼠标悬停或键盘方向键才激活 neutral 悬停行），并滚动到已选项
  useEffect(() => {
    if (!open) return;
    const selIdx = filteredOptions.findIndex((o) => o.value === currentValue && !o.disabled);
    if (selIdx >= 0) {
      optionElsRef.current.get(selIdx)?.scrollIntoView?.({ block: "nearest" });
    }
    if (showSearch) {
      window.requestAnimationFrame(() => searchRef.current?.focus());
    }
  }, [open, showSearch]);

  // 搜索词变化后保持键盘聚焦首条匹配项；空搜索维持无外框态
  useEffect(() => {
    if (!open) return;
    if (!query.trim()) {
      setActiveIndex((prev) =>
        prev >= 0 && prev < filteredOptions.length && !filteredOptions[prev].disabled ? prev : -1,
      );
      return;
    }
    setActiveIndex((prev) => {
      if (prev >= 0 && prev < filteredOptions.length && !filteredOptions[prev].disabled) return prev;
      return findNextEnabled(0, 1);
    });
  }, [query, filteredOptions, open, findNextEnabled]);

  useEffect(() => {
    if (!open || activeIndex < 0) return;
    const el = optionElsRef.current.get(activeIndex);
    el?.scrollIntoView?.({ block: "nearest" });
  }, [open, activeIndex]);

  function openMenu(fromKeyboard = false) {
    if (disabled) return;
    setQuery("");
    if (fromKeyboard) {
      const selIdx = allOptions.findIndex((o) => o.value === currentValue && !o.disabled);
      setActiveIndex(selIdx >= 0 ? selIdx : findNextEnabled(0, 1));
    } else {
      setActiveIndex(-1);
    }
    setOpen(true);
  }

  function handleKeyNav(e: ReactKeyboardEvent) {
    if (disabled) return;
    if (!open) {
      if (e.key === "ArrowDown" || e.key === "ArrowUp" || e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        openMenu(true);
      }
      return;
    }
    if (e.key === "Escape") {
      e.preventDefault();
      setOpen(false);
      setQuery("");
      triggerRef.current?.focus();
    } else if (e.key === "Tab") {
      setOpen(false);
      setQuery("");
    } else if (e.key === "ArrowDown") {
      e.preventDefault();
      setActiveIndex((prev) => {
        if (prev >= 0) return findNextEnabled(prev + 1, 1);
        const selIdx = filteredOptions.findIndex((o) => o.value === currentValue && !o.disabled);
        return findNextEnabled(selIdx >= 0 ? selIdx + 1 : 0, 1);
      });
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      setActiveIndex((prev) => {
        if (prev >= 0) return findNextEnabled(prev - 1, -1);
        const selIdx = filteredOptions.findIndex((o) => o.value === currentValue && !o.disabled);
        return findNextEnabled(selIdx >= 0 ? selIdx - 1 : filteredOptions.length - 1, -1);
      });
    } else if (e.key === "Home") {
      e.preventDefault();
      setActiveIndex(findNextEnabled(0, 1));
    } else if (e.key === "End") {
      e.preventDefault();
      setActiveIndex(findNextEnabled(filteredOptions.length - 1, -1));
    } else if (e.key === "Enter") {
      e.preventDefault();
      if (activeIndex >= 0 && activeIndex < filteredOptions.length) {
        const chosen = filteredOptions[activeIndex];
        if (!chosen.disabled) commitValue(chosen.value);
      }
    }
  }

  const triggerVariantCls =
    variant === "inline"
      ? `mio-select-inline ${open ? "mio-select-inline-open" : ""}`
      : `mio-select-field ${open ? "mio-select-field-open" : ""}`;

  return (
    <>
      <button
        ref={triggerRef}
        id={id}
        name={name}
        type="button"
        role="combobox"
        disabled={disabled}
        title={title ?? selectedOption?.label}
        aria-label={ariaLabel}
        aria-labelledby={ariaLabelledBy}
        aria-describedby={ariaDescribedBy}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? listboxId : undefined}
        data-select-variant={variant}
        data-value={currentValue}
        onClick={() => (open ? (setOpen(false), setQuery("")) : openMenu())}
        onKeyDown={handleKeyNav}
        className={`${triggerVariantCls} ${className}`.trim()}
      >
        <span className="flex min-w-0 flex-1 items-center gap-2">
          {selectedOption?.icon && (
            <span className="inline-flex shrink-0 items-center justify-center">
              {selectedOption.icon}
            </span>
          )}
          <span
            className={`truncate ${
              selectedOption ? "text-[var(--mio-text)]" : "text-[var(--mio-text-muted)]"
            }`}
          >
            {selectedOption?.label ?? placeholder}
          </span>
        </span>
        <AppIcons.ChevronsUpDown
          aria-hidden="true"
          className={`h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)] transition-transform duration-150 ${
            open ? "text-[var(--mio-accent)]" : ""
          }`}
        />
      </button>

      {open &&
        createPortal(
          <div
            ref={menuRef}
            data-no-drag
            onKeyDown={handleKeyNav}
            style={{
              position: "fixed",
              top: coords.top,
              left: coords.left,
              width: coords.width,
            }}
            className={`${Z_CLASS.popover} ${
              coords.placement === "top" ? "mio-select-menu-up" : "mio-select-menu-down"
            }`}
          >
            <Surface
              slot="float"
              opaque
              radius="md"
              className="mio-select-surface overflow-hidden p-1.5"
            >
              {showSearch && (
                <div className="mb-1 flex items-center gap-2 border-b border-[var(--mio-hairline)] px-2 pb-1.5 pt-0.5">
                  <AppIcons.Search className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
                  <input
                    ref={searchRef}
                    type="text"
                    value={query}
                    onChange={(e) => setQuery(e.target.value)}
                    placeholder={searchPlaceholder}
                    aria-label={searchPlaceholder}
                    className="w-full border-0 bg-transparent text-[12.5px] text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]/70"
                  />
                  {query && (
                    <button
                      type="button"
                      aria-label="清空搜索"
                      onClick={() => {
                        setQuery("");
                        searchRef.current?.focus();
                      }}
                      className="mio-icon-btn inline-flex h-5 w-5 shrink-0 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                    >
                      <AppIcons.Close className="h-3 w-3" />
                    </button>
                  )}
                </div>
              )}

              <div
                id={listboxId}
                role="listbox"
                aria-label={ariaLabel}
                onMouseLeave={() => setActiveIndex(-1)}
                className="mio-scroll-hidden max-h-[268px] overflow-y-auto"
              >
                {filteredOptions.length === 0 ? (
                  <div className="px-3 py-5 text-center text-[12px] text-[var(--mio-text-muted)]">
                    {emptyLabel}
                  </div>
                ) : (
                  groupedSections.map((section, secIdx) => (
                    <div
                      key={section.key || `ungrouped-${secIdx}`}
                      className={secIdx > 0 ? "mt-1 border-t border-[var(--mio-hairline)] pt-1" : ""}
                    >
                      {section.group && (
                        <div className="flex items-center gap-1.5 px-2.5 pb-1 pt-1 text-[10.5px] font-semibold tracking-wide text-[var(--mio-text-muted)]/85">
                          {section.groupIcon && (
                            <span className="inline-flex shrink-0 items-center justify-center">
                              {section.groupIcon}
                            </span>
                          )}
                          <span className="truncate">{section.group}</span>
                        </div>
                      )}
                      {section.items.map(({ opt, idx }) => {
                        const isSelected = opt.value === currentValue;
                        const isActive = idx === activeIndex;
                        return (
                          <button
                            key={`${opt.value}-${idx}`}
                            ref={(el) => {
                              if (el) optionElsRef.current.set(idx, el);
                              else optionElsRef.current.delete(idx);
                            }}
                            type="button"
                            role="option"
                            disabled={opt.disabled}
                            aria-selected={isSelected}
                            data-value={opt.value}
                            onMouseEnter={() => {
                              if (!opt.disabled) setActiveIndex(idx);
                            }}
                            onClick={() => {
                              if (!opt.disabled) commitValue(opt.value);
                            }}
                            className={`mio-select-option ${
                              isSelected ? "mio-select-option-selected" : ""
                            } ${isActive ? "mio-select-option-active" : ""}`.trim()}
                          >
                            {opt.icon && (
                              <span className="inline-flex shrink-0 items-center justify-center">
                                {opt.icon}
                              </span>
                            )}
                            <span className="min-w-0 flex-1 text-left">
                              <span className="block truncate text-[13px] font-medium leading-[1.35]">
                                {opt.label}
                              </span>
                              {opt.description && (
                                <span className="block truncate font-mono text-[11px] leading-[1.3] text-[var(--mio-text-muted)]">
                                  {opt.description}
                                </span>
                              )}
                            </span>
                            {isSelected && (
                              <AppIcons.Copied className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
                            )}
                          </button>
                        );
                      })}
                    </div>
                  ))
                )}
              </div>
            </Surface>
          </div>,
          document.body,
        )}
    </>
  );
}
