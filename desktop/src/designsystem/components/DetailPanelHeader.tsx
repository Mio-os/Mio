import type { ReactNode } from "react";
import { useStylePackComposite } from "../core/stylePackContext";

export interface DetailPanelHeaderProps {
  /** 左侧图标或头像（推荐走 `EntityIcon`） */
  leading?: ReactNode;
  /** 主标题 */
  title: ReactNode;
  /** 副标题（如地址、模型 ID 或状态摘要） */
  subtitle?: ReactNode;
  /** 二级子视图返回按钮回调（提供时自动在左侧渲染统一返回按钮） */
  onBack?: () => void;
  backLabel?: string;
  /** 右侧操作区（如 `SegmentedPill`、测试/删除按钮） */
  actions?: ReactNode;
  className?: string;
}

/** 右主区统一顶条纯派发门面（直调当前激活 `StylePack.composites.DetailPanelHeader`）。 */
export function DetailPanelHeader(props: DetailPanelHeaderProps) {
  const Impl = useStylePackComposite("DetailPanelHeader");
  return <Impl {...props} />;
}
