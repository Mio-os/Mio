import { useState } from "react";
import type { SavedCustomTheme } from "@/designsystem";
import { PreferenceBackgroundCard } from "./PreferenceBackgroundCard";
import { PreferenceColorCard, PreferenceColorEditor } from "./PreferenceColorCard";
import { PreferenceFontPanel } from "./PreferenceFontPanel";
import { PreferenceUiStyleCard } from "./PreferenceUiStyleCard";

/**
 * 偏好设置 · 外观分区（与安卓外观页 1:1 对齐）：
 * 1. UI 风格（骨架预览卡，颜色模式收口至「通用与布局」首项）；
 * 2. 主题配色（外置全风格共用：7 层实体层叠色卡 + 唯一「我的配色」收藏 + 文字墨水）；
 * 3. 聊天背景（外置个人画布，默认单行收拢）；
 * 4. 字体排版（外置个人阅读习惯：字号 / 字重；字体家族由激活风格包统一决定）。
 */
export function PreferenceVisualPanel() {
  const [colorEditor, setColorEditor] = useState<{ item: SavedCustomTheme | null } | null>(null);

  if (colorEditor) {
    return (
      <PreferenceColorEditor
        initialTheme={colorEditor.item}
        onDone={() => setColorEditor(null)}
      />
    );
  }

  return (
    <div className="flex flex-col gap-5">
      <PreferenceUiStyleCard />
      <PreferenceColorCard
        onCreateColor={() => setColorEditor({ item: null })}
        onEditColor={(item) => setColorEditor({ item })}
      />
      <PreferenceBackgroundCard />
      <PreferenceFontPanel />
    </div>
  );
}
