import { useEffect, useState } from "react";
import type { PresetEntry, TavernPreset } from "@/api/configTypes";
import {
  CardGroup,
  DANGER_BTN_CLS,
  DetailPanelHeader,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  IconButton,
  PRIMARY_BTN_CLS,
  SwitchRow,
  TactileSwitch,
} from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface PresetEditorPanelProps {
  preset: TavernPreset;
  isBuiltin: boolean;
  isSaved: boolean;
  onChange: (next: TavernPreset) => void;
  onSave: () => void;
  onRequestDelete?: () => void;
}

const ROLE_BADGE_CLS: Record<string, string> = {
  system: "bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]",
  user: "bg-[var(--mio-surface-elevated)] text-[var(--mio-text)]",
  assistant: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]",
};

/**
 * 提示预设右侧原位编辑器（渐进披露折叠行设计，彻底消除 15 条文本框叠框墙）：
 * 默认以紧凑发丝分隔单行展示全部条目（标题 / 角色标签 / 摘要 / 开关与排序），点开单条才展开原位编辑正文。
 */
export function PresetEditorPanel({
  preset,
  isBuiltin,
  isSaved,
  onChange,
  onSave,
  onRequestDelete,
}: PresetEditorPanelProps) {
  const [expandedKey, setExpandedKey] = useState<string | null>(null);

  useEffect(() => {
    setExpandedKey(null);
  }, [preset.id]);

  function updateEntries(nextEntries: PresetEntry[]) {
    onChange({
      ...preset,
      entries: nextEntries.map((e, idx) => ({ ...e, entryIndex: idx })),
    });
  }

  function addEntry() {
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
    setExpandedKey(id);
  }

  function moveEntry(idx: number, delta: -1 | 1) {
    const target = idx + delta;
    if (target < 0 || target >= preset.entries.length) return;
    const list = [...preset.entries];
    const [item] = list.splice(idx, 1);
    list.splice(target, 0, item);
    updateEntries(list);
  }

  function removeEntry(idx: number) {
    const removed = preset.entries[idx];
    if (removed && expandedKey === removed.identifier) {
      setExpandedKey(null);
    }
    updateEntries(preset.entries.filter((_, i) => i !== idx));
  }

  return (
    <CardGroup bodyClassName="flex flex-col gap-4">
      <DetailPanelHeader
        leading={<AppIcons.Preset className="h-5 w-5 text-[var(--mio-accent)]" />}
        title={preset.name.trim() || "新建提示预设"}
        subtitle={`${preset.entries.length} 条目${isBuiltin ? " · 系统内置（受保护）" : ""}`}
        actions={
          <div className="flex items-center gap-2">
            {!isBuiltin && isSaved && onRequestDelete && (
              <button type="button" onClick={onRequestDelete} className={DANGER_BTN_CLS}>
                删除预设
              </button>
            )}
            <button
              type="button"
              disabled={!preset.name.trim()}
              onClick={onSave}
              className={PRIMARY_BTN_CLS}
            >
              保存预设
            </button>
          </div>
        }
      />

      <div className="grid grid-cols-1 items-end gap-4 sm:grid-cols-[minmax(0,1fr)_auto]">
        <FieldLabel label="预设名称">
          <input
            value={preset.name}
            onChange={(e) => onChange({ ...preset, name: e.target.value })}
            className={FIELD_CLS}
          />
        </FieldLabel>
        <div className="pb-0.5">
          <SwitchRow
            label="合并连续 System 消息"
            checked={preset.squashSystemMessages}
            onChange={(v) => onChange({ ...preset, squashSystemMessages: v })}
            className="gap-3 py-1"
          />
        </div>
      </div>

      <div className="flex flex-col gap-2">
        <div className="flex items-center justify-between">
          <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
            提示条目（{preset.entries.length}）· 点击条目展开编辑正文
          </span>
          <button type="button" onClick={addEntry} className={GHOST_BTN_CLS}>
            + 新增条目
          </button>
        </div>

        <div className="divide-y divide-[var(--mio-hairline)] overflow-hidden rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]">
          {preset.entries.map((entry, idx) => {
            const rowKey = entry.identifier || `idx-${idx}`;
            const isOpen = !entry.marker && expandedKey === rowKey;
            const role = entry.role || "system";
            const preview = (entry.content || "").replace(/\s+/g, " ").trim();

            return (
              <div key={`${rowKey}-${idx}`} className={entry.enabled ? "" : "opacity-60"}>
                <div className="flex items-center gap-2 px-3 py-2">
                  {entry.marker ? (
                    <div className="flex min-w-0 flex-1 items-center gap-2 py-0.5 pl-1">
                      <span className="rounded-[6px] bg-[var(--mio-surface-container)] px-1.5 py-0.5 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                        占位
                      </span>
                      <span className="truncate text-[12.5px] text-[var(--mio-text-muted)]">
                        {entry.name || entry.identifier}
                      </span>
                    </div>
                  ) : (
                    <button
                      type="button"
                      aria-expanded={isOpen}
                      onClick={() => setExpandedKey(isOpen ? null : rowKey)}
                      className="mio-pressable flex min-w-0 flex-1 cursor-pointer items-center gap-2 rounded-[7px] px-1.5 py-1 text-left"
                    >
                      <AppIcons.ChevronRight
                        className={`h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)] transition-transform duration-150 ${
                          isOpen ? "rotate-90" : ""
                        }`}
                      />
                      <span className="shrink-0 truncate text-[13px] font-medium text-[var(--mio-text)] max-w-[180px]">
                        {entry.name || entry.identifier}
                      </span>
                      <span
                        className={`shrink-0 rounded-[6px] px-1.5 py-0.5 font-mono text-[10.5px] ${
                          ROLE_BADGE_CLS[role] ?? ROLE_BADGE_CLS.assistant
                        }`}
                      >
                        {role}
                      </span>
                      {!isOpen && preview && (
                        <span className="min-w-0 flex-1 truncate font-mono text-[11.5px] text-[var(--mio-text-muted)]/75">
                          {preview}
                        </span>
                      )}
                    </button>
                  )}

                  <div className="flex shrink-0 items-center gap-0.5">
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
                    <div className="px-1">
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
                    </div>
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

                {isOpen && (
                  <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] bg-[var(--mio-surface-container)]/25 px-4 py-3.5">
                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-[minmax(0,1fr)_140px]">
                      <FieldLabel label="条目名称">
                        <input
                          value={entry.name}
                          onChange={(e) => {
                            const entries = preset.entries.map((it, i) =>
                              i === idx ? { ...it, name: e.target.value } : it,
                            );
                            onChange({ ...preset, entries });
                          }}
                          placeholder={entry.identifier}
                          className={FIELD_CLS}
                        />
                      </FieldLabel>
                      <FieldLabel label="消息角色">
                        <select
                          value={role}
                          onChange={(e) => {
                            const entries = preset.entries.map((it, i) =>
                              i === idx ? { ...it, role: e.target.value } : it,
                            );
                            onChange({ ...preset, entries });
                          }}
                          className={FIELD_CLS}
                        >
                          <option value="system">system</option>
                          <option value="user">user</option>
                          <option value="assistant">assistant</option>
                        </select>
                      </FieldLabel>
                    </div>
                    <FieldLabel label="提示词正文">
                      <textarea
                        rows={5}
                        value={entry.content}
                        onChange={(e) => {
                          const entries = preset.entries.map((it, i) =>
                            i === idx ? { ...it, content: e.target.value } : it,
                          );
                          onChange({ ...preset, entries });
                        }}
                        className={`${FIELD_CLS} resize-y font-mono text-[12px] leading-relaxed`}
                      />
                    </FieldLabel>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      </div>
    </CardGroup>
  );
}
