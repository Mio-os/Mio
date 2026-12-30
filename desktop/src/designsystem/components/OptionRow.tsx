import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";
import { AppIcons } from "../icons/AppIcons";

export interface OptionRowProps {
  /** 左侧图标或品牌头像槽 */
  leading?: ReactNode;
  /** 主标题 */
  title: ReactNode;
  /** 次级说明行（单行截断） */
  subtitle?: ReactNode;
  /** 次级说明是否使用等宽字体（如模型 wireId / 路径） */
  subtitleMono?: boolean;
  /** 右侧附加文案或图标（位于选中对勾之前） */
  trailing?: ReactNode;
  /**
   * 全局统一高亮选择态（对齐安卓 `ModelSelectMenu` / `EntityOptionRow`）：
   * 选中项 = 主题色高亮文字 + 行尾小对勾，绝不额外套外层高亮底色框。
   */
  selected?: boolean;
  /** 是否在选中时自动渲染行尾主题色小对勾（默认 true） */
  showSelectedCheck?: boolean;
  /** 键盘导航聚焦态（仅在键盘移动或鼠标悬停时显示极轻中性底色） */
  active?: boolean;
  /** 处于分组段头下时增加左侧缩进，靠间距表达归属层级 */
  indented?: boolean;
  /** 禁用态 */
  disabled?: boolean;
  /** 危险动作行（如右键菜单删除，标题与图标使用危险色） */
  danger?: boolean;
  /** 可选 ARIA 语义角色 */
  role?: "option" | "menuitem" | "menuitemradio";
  /** 可选数据值属性（便于自动化测试精准定位） */
  dataValue?: string;
  /** 悬停原生提示 */
  titleAttr?: string;
  onClick?: () => void;
  onMouseEnter?: () => void;
  className?: string;
}

/**
 * `OptionRow` 默认实现（1:1 对齐安卓 `EntityOptionRow.kt`）：
 * - 选中态严格收口为「高亮主色文字 + 行尾对勾」，不套外层高亮底色盒；
 * - 悬停态统一由 `controls.css` 的 `.mio-option-row` 提供轻柔中性反馈。
 */
export function DefaultOptionRow({
  leading,
  title,
  subtitle,
  subtitleMono = false,
  trailing,
  selected = false,
  showSelectedCheck = true,
  active = false,
  indented = false,
  disabled = false,
  danger = false,
  role,
  dataValue,
  titleAttr,
  onClick,
  onMouseEnter,
  className = "",
}: OptionRowProps) {
  const indentCls = indented ? "pl-9 pr-3" : "px-3";

  return (
    <button
      type="button"
      role={role}
      disabled={disabled}
      title={titleAttr}
      aria-selected={role === "option" ? selected : undefined}
      aria-checked={role === "menuitemradio" ? selected : undefined}
      data-selected={selected ? "true" : "false"}
      data-value={dataValue}
      onClick={onClick}
      onMouseEnter={onMouseEnter}
      className={`mio-option-row ${indentCls} ${
        selected ? "mio-option-row-selected" : ""
      } ${active ? "mio-option-row-active" : ""} ${className}`.trim()}
    >
      <span className="flex min-w-0 flex-1 items-center gap-2.5">
        {leading && (
          <span
            className={`inline-flex shrink-0 items-center justify-center ${
              danger
                ? "text-[var(--mio-danger)]"
                : selected
                  ? "text-[var(--mio-accent)]"
                  : "text-[var(--mio-text-muted)]"
            }`}
          >
            {leading}
          </span>
        )}
        <span className="min-w-0 flex-1 text-left">
          <span
            className={`block truncate text-mio-base leading-[1.35] ${
              danger
                ? "font-medium text-[var(--mio-danger)]"
                : selected
                  ? "font-semibold text-[var(--mio-accent)]"
                  : "font-medium text-[var(--mio-text)]"
            }`}
          >
            {title}
          </span>
          {subtitle && (
            <span
              className={`block truncate text-mio-xs leading-[1.3] text-[var(--mio-text-muted)] ${
                subtitleMono ? "font-mono" : ""
              }`.trim()}
            >
              {subtitle}
            </span>
          )}
        </span>
      </span>
      {(trailing || (selected && showSelectedCheck)) && (
        <span className="flex shrink-0 items-center gap-1.5">
          {trailing}
          {selected && showSelectedCheck && (
            <AppIcons.Copied
              aria-hidden="true"
              className="h-4 w-4 shrink-0 text-[var(--mio-accent)]"
            />
          )}
        </span>
      )}
    </button>
  );
}

/** 全站唯一浮层 / 菜单 / 选择列表选项行原语（支持 `StylePack.controls.OptionRow` 覆写）。 */
export function OptionRow(props: OptionRowProps) {
  const Override = useStylePackControl("OptionRow");
  if (Override) return <Override {...props} />;
  return <DefaultOptionRow {...props} />;
}

export interface OptionSectionHeaderProps {
  /** 可选段头小图标（如提供商图标） */
  icon?: ReactNode;
  /** 分组标题文本 */
  label: ReactNode;
  /** 是否为列表首段（首段上边距更紧凑） */
  first?: boolean;
  className?: string;
}

/** 浮层与菜单内分组段头（靠缩进差与留白呼吸表达层级，不叠生硬粗框）。 */
export function OptionSectionHeader({
  icon,
  label,
  first = false,
  className = "",
}: OptionSectionHeaderProps) {
  return (
    <div
      className={`flex items-center gap-2 px-3 pb-1 ${
        first ? "pt-1.5" : "pt-3"
      } text-mio-xs font-semibold tracking-wide text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {icon && <span className="inline-flex shrink-0 items-center justify-center">{icon}</span>}
      <span className="truncate">{label}</span>
    </div>
  );
}

/** 浮层/弹出菜单内部极细分隔线。 */
export function MenuDivider({ className = "" }: { className?: string }) {
  return <div className={`my-1 h-px bg-[var(--mio-hairline)] ${className}`.trim()} />;
}

export interface MenuSubHeaderProps {
  title: ReactNode;
  onBack: () => void;
  className?: string;
}

/** 浮层二级子页统一返回顶栏。 */
export function MenuSubHeader({ title, onBack, className = "" }: MenuSubHeaderProps) {
  return (
    <button
      type="button"
      onClick={onBack}
      className={`mio-option-row mb-0.5 px-2 py-1.5 text-mio-sm font-semibold text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      <AppIcons.ChevronLeft className="h-4 w-4 shrink-0" />
      <span className="truncate">{title}</span>
    </button>
  );
}
