import type { CSSProperties, ReactNode } from "react";
import { CardGroup } from "./CardGroup";
import { EmptyState } from "./EmptyState";

export interface MasterDetailLayoutProps {
  /** 左小栏标题（如 `助手（3）`、`提供商（4）`、`工具组（25）`） */
  listTitle: string;
  /** 左小栏标题右侧可选操作（如快捷新建或统计角标） */
  listTitleAction?: ReactNode;
  /** 左小栏顶部可选筛选/搜索区 */
  listTop?: ReactNode;
  /** 左小栏列表条目；为空时自动显示全站统一「暂无」 */
  listContent: ReactNode;
  /** 明确声明左小栏是否为空（true 时自动渲染 `<EmptyState />`） */
  listEmpty?: boolean;
  /** 右侧主工作区内容（直接铺开平级 `CardGroup`，避免双层毛玻璃套娃） */
  detailContent: ReactNode;
  /** 左小栏宽度（px），默认 236px，窄屏自动单列上下排布 */
  leftWidth?: number;
  /** 列表容器追加样式 */
  listBodyClassName?: string;
  className?: string;
}

/**
 * 全站唯一标准主从双栏骨架（对齐 Linear / Raycast / macOS Settings 双栏范式）：
 * - 左侧固定窄栏 sticky 展示可选列表；
 * - 右侧主工作区原位展示详情、表单、子页签或测试面板，彻底取代模态编辑弹窗。
 */
export function MasterDetailLayout({
  listTitle,
  listTitleAction,
  listTop,
  listContent,
  listEmpty = false,
  detailContent,
  leftWidth = 236,
  listBodyClassName,
  className,
}: MasterDetailLayoutProps) {
  const style = { "--mio-md-left": `${leftWidth}px` } as CSSProperties;
  return (
    <div
      style={style}
      className={`grid grid-cols-1 items-start gap-4 md:grid-cols-[var(--mio-md-left)_minmax(0,1fr)] ${className ?? ""}`}
    >
      <CardGroup
        title={listTitle}
        titleAction={listTitleAction}
        padding="list"
        className="md:sticky md:top-0"
        bodyClassName={`flex max-h-[calc(100vh-200px)] flex-col gap-1 overflow-y-auto mio-scroll-hidden ${listBodyClassName ?? ""}`}
      >
        {listTop && <div className="px-1.5 pb-1.5">{listTop}</div>}
        {listEmpty ? <EmptyState className="py-8" /> : listContent}
      </CardGroup>

      <div className="min-w-0">{detailContent}</div>
    </div>
  );
}
