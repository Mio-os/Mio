import { useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { CardGroup, SwitchRow, type SurfacePackRecipe } from "@/designsystem";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { PreferenceBackgroundCard } from "./PreferenceBackgroundCard";
import { PreferenceFontPanel } from "./PreferenceFontPanel";
import { PreferenceStyleCard } from "./PreferenceStyleCard";
import { PreferenceSurfaceEditor } from "./PreferenceSurfaceEditor";
import { PreferenceThemeCard, PreferenceThemeCreatePanel } from "./PreferenceThemeCard";

interface PreferenceVisualPanelProps {
  /** 是否处于右侧原位「创建自定义主题」子视图 */
  creatingTheme: boolean;
  onCreatingThemeChange: (creating: boolean) => void;
}

/**
 * 偏好设置 · 外观分区（三层正交结构：界面风格骨相 × 表面材质包面料 × 主题配色与墨水）：
 * 全部采用原位子视图，严格零模态弹窗。
 */
export function PreferenceVisualPanel({
  creatingTheme,
  onCreatingThemeChange,
}: PreferenceVisualPanelProps) {
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      avatarSurge: s.avatarSurge,
      update: s.update,
    })),
  );
  const saveCustomSurfacePack = useThemeStore((s) => s.saveCustomSurfacePack);
  const [surfaceDraft, setSurfaceDraft] = useState<{
    recipe: SurfacePackRecipe;
    isEditing: boolean;
  } | null>(null);

  if (creatingTheme) {
    return <PreferenceThemeCreatePanel onDone={() => onCreatingThemeChange(false)} />;
  }

  if (surfaceDraft) {
    return (
      <PreferenceSurfaceEditor
        initialRecipe={surfaceDraft.recipe}
        isEditing={surfaceDraft.isEditing}
        onCancel={() => setSurfaceDraft(null)}
        onSave={(recipe) => {
          saveCustomSurfacePack(recipe);
          setSurfaceDraft(null);
        }}
      />
    );
  }

  return (
    <div className="flex flex-col gap-5">
      <PreferenceStyleCard
        onCreateSurfacePack={(template) =>
          setSurfaceDraft({ recipe: template, isEditing: false })
        }
        onEditSurfacePack={(recipe) => setSurfaceDraft({ recipe, isEditing: true })}
      />
      <PreferenceThemeCard />
      <PreferenceBackgroundCard />
      <PreferenceFontPanel />
      <CardGroup title="界面动效" bodyClassName="flex flex-col gap-3">
        <SwitchRow
          label="消息生成时的头像涌动"
          checked={prefs.avatarSurge}
          onChange={(v) => prefs.update("avatarSurge", v)}
        />
      </CardGroup>
    </div>
  );
}
