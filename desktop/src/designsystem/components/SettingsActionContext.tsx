import { createContext, useContext, type ReactNode } from "react";

export interface SettingsCreateActionPayload {
  /** 完整操作文案（用于空态主按钮、列表顶栏无障碍标签与悬停提示） */
  label: string;
  /** 触发新建或安装回调 */
  onClick: () => void;
}

const SettingsCreateActionContext = createContext<SettingsCreateActionPayload | null>(null);

export function SettingsCreateActionProvider({
  value,
  children,
}: {
  value: SettingsCreateActionPayload | null;
  children: ReactNode;
}) {
  return (
    <SettingsCreateActionContext.Provider value={value}>
      {children}
    </SettingsCreateActionContext.Provider>
  );
}

/** 由就近承载实体列表的 `MasterDetailLayout` 消费，绝不由整栏顶部分段条截流。 */
export function useSettingsCreateAction(): SettingsCreateActionPayload | null {
  return useContext(SettingsCreateActionContext);
}
