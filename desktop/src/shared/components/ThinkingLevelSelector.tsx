import type { ThinkingLevelItem } from "@/api/types";
import { EmptyState, OptionRow } from "@/designsystem";

export interface ThinkingLevelSelectorProps {
  levels: readonly ThinkingLevelItem[];
  selectedIndex: number;
  onSelect: (index: number) => void;
  className?: string;
}

/**
 * 统一思考档位单选控件（对应安卓 `ThinkingLevelSlider.kt` 桌面端等效写法）：
 * 底层走全站唯一 `OptionRow`（高亮主色文字 + 对勾，零外层高亮底色框）。
 */
export function ThinkingLevelSelector({
  levels,
  selectedIndex,
  onSelect,
  className = "",
}: ThinkingLevelSelectorProps) {
  if (levels.length === 0) {
    return <EmptyState className="py-3" />;
  }

  return (
    <div
      role="listbox"
      aria-label="思考档位"
      className={`flex flex-col gap-0.5 ${className}`.trim()}
    >
      {levels.map((item, idx) => (
        <OptionRow
          key={`${item.label}-${idx}`}
          role="option"
          dataValue={String(idx)}
          selected={idx === selectedIndex}
          title={item.label}
          onClick={() => onSelect(idx)}
        />
      ))}
    </div>
  );
}
