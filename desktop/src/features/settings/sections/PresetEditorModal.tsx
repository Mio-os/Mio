import type { PresetEntry, TavernPreset } from "@/api/configTypes";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface PresetEditorModalProps {
  preset: TavernPreset | null;
  onChange: (next: TavernPreset | null) => void;
  onSave: () => void;
}

/**
 * 提示预设完整编辑弹窗：
 * 支持名称、合并 System 开关，以及条目的新增、删除、上下排序、角色切换、启停与内容编辑。
 */
export function PresetEditorModal({ preset, onChange, onSave }: PresetEditorModalProps) {
  function updateEntries(nextEntries: PresetEntry[]) {
    if (!preset) return;
    onChange({
      ...preset,
      entries: nextEntries.map((e, idx) => ({ ...e, entryIndex: idx })),
    });
  }

  function addEntry() {
    if (!preset) return;
    const id = `entry_${Date.now()}`;
    updateEntries([
      ...preset.entries,
      {
        entryIndex: preset.entries.length,
        identifier: id,
        name: `条目 ${preset.entries.length + 1}`,
        enabled: true,
        role: "system",
        content: "",
        mounted: true,
      },
    ]);
  }

  function moveEntry(idx: number, delta: -1 | 1) {
    if (!preset) return;
    const target = idx + delta;
    if (target < 0 || target >= preset.entries.length) return;
    const list = [...preset.entries];
    const [item] = list.splice(idx, 1);
    list.splice(target, 0, item);
    updateEntries(list);
  }

  function removeEntry(idx: number) {
    if (!preset) return;
    updateEntries(preset.entries.filter((_, i) => i !== idx));
  }

  return (
    <ModalDialog open={preset !== null} onClose={() => onChange(null)} maxWidthClass="max-w-[660px]">
      {preset && (
        <>
          <div className="flex h-[52px] shrink-0 items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="text-[15px] font-semibold text-[var(--mio-text)]">编辑提示预设</span>
            <IconButton label="关闭" size="sm" onClick={() => onChange(null)}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="mio-scroll-reserved flex min-h-0 flex-1 flex-col gap-3.5 py-4 pl-5 pr-[14px]">
            <FieldLabel label="预设名称">
              <input
                value={preset.name}
                onChange={(e) => onChange({ ...preset, name: e.target.value })}
                className={FIELD_CLS}
              />
            </FieldLabel>

            <div className="flex items-center justify-between">
              <span className="text-[12.5px] text-[var(--mio-text)]">合并连续 System 消息</span>
              <TactileSwitch
                checked={preset.squashSystemMessages}
                onChange={(v) => onChange({ ...preset, squashSystemMessages: v })}
                label="合并 System 消息"
              />
            </div>

            <div className="flex items-center justify-between pt-1">
              <span className="text-[12.5px] font-medium text-[var(--mio-text-muted)]">
                提示条目（{preset.entries.length}）
              </span>
              <button type="button" onClick={addEntry} className={GHOST_BTN_CLS}>
                + 新增条目
              </button>
            </div>

            <div className="flex flex-col gap-2.5">
              {preset.entries.map((entry, idx) => (
                <div
                  key={`${entry.identifier}-${idx}`}
                  className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/40 p-3"
                >
                  <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
                    <div className="flex min-w-0 flex-1 items-center gap-2">
                      {entry.marker ? (
                        <span className="truncate text-[12.5px] font-medium text-[var(--mio-text-muted)]">
                          [占位] {entry.name || entry.identifier}
                        </span>
                      ) : (
                        <>
                          <input
                            value={entry.name}
                            onChange={(e) => {
                              const entries = preset.entries.map((it, i) =>
                                i === idx ? { ...it, name: e.target.value } : it,
                              );
                              onChange({ ...preset, entries });
                            }}
                            placeholder={entry.identifier}
                            className={`${FIELD_CLS} max-w-[200px] py-1 text-[12.5px]`}
                          />
                          <select
                            value={entry.role || "system"}
                            onChange={(e) => {
                              const entries = preset.entries.map((it, i) =>
                                i === idx ? { ...it, role: e.target.value } : it,
                              );
                              onChange({ ...preset, entries });
                            }}
                            className={`${FIELD_CLS} w-[108px] py-1 text-[12px]`}
                          >
                            <option value="system">system</option>
                            <option value="user">user</option>
                            <option value="assistant">assistant</option>
                          </select>
                        </>
                      )}
                    </div>
                    <div className="flex shrink-0 items-center gap-1">
                      {idx > 0 && (
                        <IconButton label="上移条目" size="sm" onClick={() => moveEntry(idx, -1)}>
                          <AppIcons.Promote className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                      {idx < preset.entries.length - 1 && (
                        <IconButton label="下移条目" size="sm" onClick={() => moveEntry(idx, 1)}>
                          <AppIcons.Demote className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                      <TactileSwitch
                        checked={entry.enabled}
                        onChange={(v) => {
                          const entries = preset.entries.map((it, i) =>
                            i === idx ? { ...it, enabled: v } : it,
                          );
                          onChange({ ...preset, entries });
                        }}
                        label={entry.name || entry.identifier}
                      />
                      {!entry.marker && (
                        <IconButton
                          label="移除条目"
                          size="sm"
                          danger
                          onClick={() => removeEntry(idx)}
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                    </div>
                  </div>
                  {!entry.marker && (
                    <textarea
                      rows={3}
                      value={entry.content}
                      onChange={(e) => {
                        const entries = preset.entries.map((it, i) =>
                          i === idx ? { ...it, content: e.target.value } : it,
                        );
                        onChange({ ...preset, entries });
                      }}
                      className={`${FIELD_CLS} resize-y font-mono text-[12px]`}
                    />
                  )}
                </div>
              ))}
            </div>
          </div>
          <div className="flex shrink-0 justify-end gap-2 border-t border-[var(--mio-border)]/70 px-5 py-3">
            <button type="button" onClick={() => onChange(null)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={!preset.name.trim()}
              onClick={onSave}
              className={PRIMARY_BTN_CLS}
            >
              保存预设
            </button>
          </div>
        </>
      )}
    </ModalDialog>
  );
}
