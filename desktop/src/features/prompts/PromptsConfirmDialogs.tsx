import type { RegexGroupWithCount, RegexScript, TavernPreset } from "@/api/configTypes";
import { ConfirmDialog } from "@/designsystem";

interface PromptsConfirmDialogsProps {
  deletePresetTarget: TavernPreset | null;
  deleteGroupTarget: RegexGroupWithCount | null;
  deleteRegexTarget: RegexScript | null;
  onClosePreset: () => void;
  onCloseGroup: () => void;
  onCloseRegex: () => void;
  onConfirmDeletePreset: (target: TavernPreset) => Promise<void>;
  onConfirmDeleteGroup: (target: RegexGroupWithCount) => Promise<void>;
  onConfirmDeleteRegex: (target: RegexScript) => Promise<void>;
}

/** 提示注入模块破坏性删除二次确认弹窗组。 */
export function PromptsConfirmDialogs({
  deletePresetTarget,
  deleteGroupTarget,
  deleteRegexTarget,
  onClosePreset,
  onCloseGroup,
  onCloseRegex,
  onConfirmDeletePreset,
  onConfirmDeleteGroup,
  onConfirmDeleteRegex,
}: PromptsConfirmDialogsProps) {
  return (
    <>
      <ConfirmDialog
        open={deletePresetTarget !== null}
        title="删除提示预设？"
        description={
          deletePresetTarget
            ? `确定删除预设「${deletePresetTarget.name}」？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={onClosePreset}
        onConfirm={async () => {
          if (!deletePresetTarget) return;
          await onConfirmDeletePreset(deletePresetTarget);
        }}
      />

      <ConfirmDialog
        open={deleteGroupTarget !== null}
        title="删除正则分组？"
        description={
          deleteGroupTarget ? `确定删除正则分组「${deleteGroupTarget.name}」？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={onCloseGroup}
        onConfirm={async () => {
          if (!deleteGroupTarget) return;
          await onConfirmDeleteGroup(deleteGroupTarget);
        }}
      />

      <ConfirmDialog
        open={deleteRegexTarget !== null}
        title="删除显示正则？"
        description={
          deleteRegexTarget ? `确定删除显示正则脚本「${deleteRegexTarget.name}」？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={onCloseRegex}
        onConfirm={async () => {
          if (!deleteRegexTarget) return;
          await onConfirmDeleteRegex(deleteRegexTarget);
        }}
      />
    </>
  );
}
