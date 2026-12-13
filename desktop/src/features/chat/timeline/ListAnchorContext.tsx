import { createContext, useContext, type ReactNode } from "react";

/**
 * 对齐安卓 `feature/chat/message/ListAnchor.kt`：
 * 气泡内部一切「手动展开」与「显式阅读」动作通过此唯一通道通知时间线滚动底座。
 */
export interface ListAnchorActions {
  /** 点开思考/工具/钩子折叠区前同步调用：立即刹停追底弹簧并挂免拽牌。 */
  onManualExpand: () => void;
  /** 收起思考/工具/钩子折叠区后通知：若已在底带内且非显式阅读，静默恢复跟随。 */
  onManualCollapse: () => void;
  /** 切版本 / 划词选字 / 展开摘要 / A2UI 聚焦交互 / 打开预览 / 编辑消息：锁入显式阅读态。 */
  enterReading: () => void;
}

const NOOP_ANCHOR: ListAnchorActions = {
  onManualExpand: () => {},
  onManualCollapse: () => {},
  enterReading: () => {},
};

const ListAnchorContext = createContext<ListAnchorActions>(NOOP_ANCHOR);

export function ListAnchorProvider({
  value,
  children,
}: {
  value: ListAnchorActions;
  children: ReactNode;
}) {
  return <ListAnchorContext.Provider value={value}>{children}</ListAnchorContext.Provider>;
}

export function useListAnchor(): ListAnchorActions {
  return useContext(ListAnchorContext);
}
