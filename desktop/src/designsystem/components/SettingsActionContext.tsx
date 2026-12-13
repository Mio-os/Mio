import { createContext, useContext, type ReactNode } from "react";

export interface SettingsCreateActionPayload {
  /** 完整操作文案（用于空态主按钮、分段栏右侧主按钮与悬停提示） */
  label: string;
  /** 触发新建回调 */
  onClick: () => void;
  /**
   * 承接位置：
   * - `subtabs`：由 `SettingsSubTabs` 或页内顶部工具条在右侧承载；
   * - `masterdetail`：由 `MasterDetailLayout` 在列表顶栏（非空态）或中心空态卡（空态）承载。
   */
  target: "subtabs" | "masterdetail";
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

export function useSettingsCreateAction(
  expectedTarget?: SettingsCreateActionPayload["target"],
): SettingsCreateActionPayload | null {
  const ctx = useContext(SettingsCreateActionContext);
  if (!ctx) return null;
  if (expectedTarget && ctx.target !== expectedTarget) return null;
  return ctx;
}
