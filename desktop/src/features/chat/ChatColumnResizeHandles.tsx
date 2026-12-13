import type { RefObject } from "react";
import { ColumnResizeHandles } from "@/designsystem";
import { CHAT_COLUMN_MAX_W, CHAT_COLUMN_MIN_W, useLayoutStore } from "@/store/layoutStore";

interface ChatColumnResizeHandlesProps {
  stageRef: RefObject<HTMLDivElement | null>;
  scrollElementRef: RefObject<HTMLDivElement | null>;
}

/** 聊天正文列左右外缘对称拖拽调宽手柄（委托至设计系统底座 `ColumnResizeHandles`）。 */
export function ChatColumnResizeHandles({
  stageRef,
  scrollElementRef,
}: ChatColumnResizeHandlesProps) {
  return (
    <ColumnResizeHandles
      stageRef={stageRef}
      scrollElementRef={scrollElementRef}
      cssVar="--mio-chat-column"
      minWidth={CHAT_COLUMN_MIN_W}
      maxWidth={CHAT_COLUMN_MAX_W}
      onChangeWidth={(w) => useLayoutStore.getState().setChatColumnWidth(w)}
      onResetWidth={() => useLayoutStore.getState().resetChatColumnWidth()}
      label="拖动调整聊天内容区宽度（双击恢复默认）"
      resetToast="已恢复默认聊天内容宽距"
    />
  );
}
