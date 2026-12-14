import { useState } from "react";
import type { SavedCustomTheme } from "@/designsystem";
import { PreferenceBackgroundCard } from "./PreferenceBackgroundCard";
import { PreferenceColorCard, PreferenceColorEditor } from "./PreferenceColorCard";
import { PreferenceFontPanel } from "./PreferenceFontPanel";
import { PreferenceUiStyleCard } from "./PreferenceUiStyleCard";

/**
 * 偏好设置 · 外观分区（严格 4 层正交层次：独立归风格，共用归外置）：
 * 1. UI 风格（含顶右独立明暗开关 + 迷你骨架预览 + 当前风格专属材质子级微调）；
 * 2. 主题配色（外置全风格共用：7 层实体层叠色卡 + 唯一「我的配色」收藏 + 文字墨水）；
 * 3. 聊天背景（外置个人画布，默认单行收拢）；
 * 4. 字体排版（外置个人阅读习惯：家族 / 字号 / 字重）。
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
