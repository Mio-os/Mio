import { useState } from "react";
import type { UiStylePack } from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { PreferenceBackgroundCard } from "./PreferenceBackgroundCard";
import { PreferenceFontPanel } from "./PreferenceFontPanel";
import { PreferenceStylePackCard } from "./PreferenceStylePackCard";
import { PreferenceStylePackEditor } from "./PreferenceStylePackEditor";

/**
 * 偏好设置 · 外观分区（极简 3 卡结构）：
 * 1. 明暗 + UI 风格包总控（一键整套切换形态/材质/配色/墨水 + 子项快捷微调 + 统一风格工坊）；
 * 2. 聊天背景（默认单行收拢，独立于 UI 风格）；
 * 3. 字体排版（家族 / 字号 / 字重，独立于 UI 风格）。
 */
export function PreferenceVisualPanel() {
  const saveStylePack = useThemeStore((s) => s.saveStylePack);
  const [editorDraft, setEditorDraft] = useState<{
    pack: UiStylePack;
    isEditing: boolean;
  } | null>(null);

  if (editorDraft) {
    return (
      <PreferenceStylePackEditor
        initialPack={editorDraft.pack}
        isEditing={editorDraft.isEditing}
        onCancel={() => setEditorDraft(null)}
        onSave={(pack) => {
          saveStylePack(pack);
          setEditorDraft(null);
        }}
      />
    );
  }

  return (
    <div className="flex flex-col gap-5">
      <PreferenceStylePackCard
        onCreatePack={(template) => setEditorDraft({ pack: template, isEditing: false })}
        onEditPack={(pack) => setEditorDraft({ pack, isEditing: true })}
      />
      <PreferenceBackgroundCard />
      <PreferenceFontPanel />
    </div>
  );
}
