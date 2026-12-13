import type { RefObject } from "react";
import { ColumnResizeHandles } from "@/designsystem";
import { PAGE_COLUMN_MAX_W, PAGE_COLUMN_MIN_W, useLayoutStore } from "@/store/layoutStore";

interface PageColumnResizeHandlesProps {
  stageRef: RefObject<HTMLDivElement | null>;
  scrollElementRef: RefObject<HTMLDivElement | null>;
  padClassName?: string;
  horizontalPadPx?: number;
}

/**
 * 设置 / 主页 / 创作库 / 伙伴 统一内容列外缘对称拖拽调宽手柄：
 * 共享 `layoutStore.pageColumnWidth`（`--mio-page-column`），双击任一侧即可恢复默认自适应宽距。
 */
export function PageColumnResizeHandles({
  stageRef,
  scrollElementRef,
  padClassName,
  horizontalPadPx,
}: PageColumnResizeHandlesProps) {
  return (
    <ColumnResizeHandles
      stageRef={stageRef}
      scrollElementRef={scrollElementRef}
      cssVar="--mio-page-column"
      minWidth={PAGE_COLUMN_MIN_W}
      maxWidth={PAGE_COLUMN_MAX_W}
      padClassName={padClassName}
      horizontalPadPx={horizontalPadPx}
      onChangeWidth={(w) => useLayoutStore.getState().setPageColumnWidth(w)}
      onResetWidth={() => useLayoutStore.getState().resetPageColumnWidth()}
      label="拖动调整页面内容宽距（双击恢复默认）"
      resetToast="已恢复默认页面内容宽距"
    />
  );
}
