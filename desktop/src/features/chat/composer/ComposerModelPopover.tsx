import type { ModelInfo } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";

interface ComposerModelPopoverProps {
  open: boolean;
  onClose: () => void;
  modelList: ModelInfo[];
  activeModel: ModelInfo | null;
  onSelectModel: (modelId: string) => void;
}

/** 输入舱左下角纯模型切换浮层（1:1 对齐安卓 `ModelSelectMenu.kt`；思考档位统一归右上配置盒）。 */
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
      widthClass="w-[min(300px,calc(100vw-48px))]"
    >
      <div className="mio-scroll-hidden flex max-h-[260px] flex-col gap-0.5 overflow-y-auto p-1">
        <div className="px-1 pb-0.5 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
          切换模型
        </div>
        {modelList.length === 0 ? (
          <EmptyState className="px-2 py-2" />
        ) : (
          modelList.map((m) => {
            const selected = m.id === activeModel?.id;
            return (
              <button
                key={m.id}
                type="button"
                onClick={() => {
                  onSelectModel(m.id);
                  onClose();
                }}
                className={`mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[10px] px-2.5 py-2 text-left transition-colors ${
                  selected
                    ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                    : ""
                }`}
              >
                <div className="flex min-w-0 items-center gap-2">
                  <ModelBrandIcon
                    wireId={m.wireId}
                    name={m.name}
                    className="h-4 w-4 shrink-0"
                  />
                  <div className="min-w-0">
                    <div className="truncate text-[12.5px] font-medium">
                      {m.name || m.wireId}
                    </div>
                    {m.providerName && (
                      <div className="truncate text-[11px] opacity-70">
                        {m.providerName}
                      </div>
                    )}
                  </div>
                </div>
                {selected && (
                  <AppIcons.Copied className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                )}
              </button>
            );
          })
        )}
      </div>
    </Popover>
  );
}
