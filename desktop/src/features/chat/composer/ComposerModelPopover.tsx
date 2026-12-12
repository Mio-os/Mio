import type { ModelInfo, ThinkingLevelItem } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";

interface ComposerModelPopoverProps {
  open: boolean;
  onClose: () => void;
  modelList: ModelInfo[];
  activeModel: ModelInfo | null;
  thinkingLevels: ThinkingLevelItem[];
  thinkingIndex: number;
  onSelectModel: (modelId: string) => void;
  onSelectThinking: (index: number) => void;
}

/** 输入舱左下角模型与思考档位弹出面板。 */
export function ComposerModelPopover({
  open,
  onClose,
  modelList,
  activeModel,
  thinkingLevels,
  thinkingIndex,
  onSelectModel,
  onSelectThinking,
}: ComposerModelPopoverProps) {
  return (
    <Popover
      open={open}
      onClose={onClose}
      align="left"
      side="top"
      widthClass="w-[min(300px,calc(100vw-48px))]"
    >
      <div className="flex flex-col gap-2.5 p-1">
        <div className="flex flex-col gap-1">
          <div className="flex items-center gap-1.5 px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
            <AppIcons.Thinking className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
            <span>思考档位</span>
          </div>
          <div
            style={{
              boxShadow: "var(--mio-shadow-inset)",
              gridTemplateColumns: `repeat(${Math.max(1, thinkingLevels.length)}, minmax(0, 1fr))`,
            }}
            className="grid rounded-[10px] bg-[var(--mio-surface-container)] p-0.5"
          >
            {thinkingLevels.map((lvl, idx) => {
              const active = thinkingIndex === idx;
              return (
                <button
                  key={`${lvl.label}-${idx}`}
                  type="button"
                  onClick={() => onSelectThinking(idx)}
                  className={`mio-tactile h-7 cursor-pointer rounded-[8px] text-[11.5px] transition-all ${
                    active
                      ? "bg-[var(--mio-surface)] font-medium text-[var(--mio-accent)] shadow-[0_1px_3px_rgba(0,0,0,0.12)]"
                      : "text-[var(--mio-text-muted)]"
                  }`}
                >
                  {lvl.label}
                </button>
              );
            })}
          </div>
        </div>

        <div className="h-px bg-[var(--mio-border)]/70" />

        <div className="mio-scroll-hidden flex max-h-[220px] flex-col gap-0.5 overflow-y-auto">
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
      </div>
    </Popover>
  );
}
