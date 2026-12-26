import type { ModelInfo } from "@/api/types";
import { Popover } from "@/designsystem";
import { ModelOptionList } from "@/shared";

interface ComposerModelPopoverProps {
  open: boolean;
  onClose: () => void;
  modelList: ModelInfo[];
  activeModel: ModelInfo | null;
  onSelectModel: (modelId: string) => void;
}

/** 输入舱左下角纯模型切换浮层（1:1 对齐安卓 `ModelSelectMenu.kt`，统一复用 `ModelOptionList`；思考档位归右上配置盒）。 */
export function ComposerModelPopover({
  open,
  onClose,
  modelList,
  activeModel,
  onSelectModel,
}: ComposerModelPopoverProps) {
  return (
    <Popover
      open={open}
      onClose={onClose}
      align="left"
      side="top"
      mobileCentered
      widthClass="w-[var(--mio-popover-w-md)]"
    >
      <ModelOptionList
        ariaLabel="切换模型"
        models={modelList}
        selectedModelId={activeModel?.id ?? ""}
        onSelect={(modelId) => {
          onSelectModel(modelId);
          onClose();
        }}
        maxHeightClass="max-h-[300px]"
      />
    </Popover>
  );
}
