import { useState } from "react";
import type { PresetEntry, TavernPreset } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  DetailPanelHeader,
  FieldLabel,
  IconButton,
  Select,
  SwitchRow,
  TactileSwitch,
  TextArea,
  TextInput,
} from "@/designsystem";

interface PresetEditorPanelProps {
  preset: TavernPreset;
  isBuiltin: boolean;
  isSaved: boolean;
  saving?: boolean;
  onChange: (next: TavernPreset) => void;
  onSave: () => void | Promise<void>;
  onRequestDelete?: () => void;
}

let fallbackEntrySeq = 0;

function createUniqueEntryId(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `entry_${crypto.randomUUID()}`;
  }
  fallbackEntrySeq += 1;
  return `entry_${Date.now()}_${fallbackEntrySeq}`;
}

const ROLE_BADGE_CLS: Record<string, string> = {
  system: "bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]",
  user: "bg-[var(--mio-surface-elevated)] text-[var(--mio-text)]",
  assistant: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]",
};

/** 构造标准 `chatHistory` 结构性占位槽（与双核 `DefaultPresetFactory` 字段 1:1 对齐）。 */
export function createChatHistorySlotEntry(entryIndex: number): PresetEntry {
  return {
    entryIndex,
    identifier: "chatHistory",
    name: "对话历史",
    enabled: true,
    role: "system",
    content: "",
    injectionPosition: null,
    injectionDepth: null,
    injectionOrder: null,
    systemPrompt: true,
    marker: true,
    forbidOverrides: false,
    mounted: true,
  };
}

/** 构造桌面端新建预设草稿：必含 `main` 主指令与 `chatHistory` 结构槽位，绝不遗漏对话历史。 */
export function createNewPresetDraft(now = Date.now()): TavernPreset {
  return {
    id: `preset-${now}`,
    name: "新预设",
    squashSystemMessages: false,
    entries: [
      {
        entryIndex: 0,
        identifier: "main",
        name: "主指令",
        enabled: true,
        role: "system",
        content: "",
        systemPrompt: true,
        marker: false,
        forbidOverrides: false,
        mounted: true,
      },
      createChatHistorySlotEntry(1),
    ],
  };
}

/**
 * 提示预设右侧原位编辑器（渐进披露折叠行设计，彻底消除 15 条文本框叠框墙）：
 * 默认以紧凑发丝分隔单行展示全部条目（标题 / 角色标签 / 摘要 / 开关与排序），点开单条才展开原位编辑正文。
 */
export function PresetEditorPanel({
  preset,
  isBuiltin,
  isSaved,
  saving = false,
  onChange,
  onSave,
  onRequestDelete,
}: PresetEditorPanelProps) {
  const [expandedKey, setExpandedKey] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const [prevPresetId, setPrevPresetId] = useState(preset.id);
  if (prevPresetId !== preset.id) {
    setPrevPresetId(preset.id);
    setExpandedKey(null);
  }

  const effectiveSaving = saving || submitting;

  async function handleSaveClick() {
    if (effectiveSaving || !preset.name.trim()) return;
    const ret = onSave();
    if (ret && typeof (ret as Promise<void>).then === "function") {
      setSubmitting(true);
      try {
        await ret;
      } finally {
        setSubmitting(false);
      }
    }
  }

  const hasChatHistory = preset.entries.some((e) => e.identifier === "chatHistory");

  function updateEntries(nextEntries: PresetEntry[]) {
    onChange({
      ...preset,
      entries: nextEntries.map((e, idx) => ({ ...e, entryIndex: idx })),
    });
  }

  function insertChatHistorySlot() {
    if (hasChatHistory) return;
    updateEntries([...preset.entries, createChatHistorySlotEntry(preset.entries.length)]);
  }

  function addEntry() {
    const id = createUniqueEntryId();
    updateEntries([
      ...preset.entries,
      {
        entryIndex: preset.entries.length,
        identifier: id,
        name: `条目 ${preset.entries.length + 1}`,
        enabled: true,
        role: "system",
        content: "",
        systemPrompt: false,
        marker: false,
        forbidOverrides: false,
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
              <Button onClick={onRequestDelete} variant="danger">
                删除预设
              </Button>
            )}
            <Button
              disabled={effectiveSaving || !preset.name.trim()}
              onClick={() => void handleSaveClick()}
              variant="primary"
            >
              {effectiveSaving ? "保存中…" : "保存预设"}
            </Button>
          </div>
        }
      />

      <div className="grid grid-cols-1 items-end gap-4 sm:grid-cols-[minmax(0,1fr)_auto]">
        <FieldLabel label="预设名称">
          <TextInput
            value={preset.name}
            onChange={(e) => onChange({ ...preset, name: e.target.value })}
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
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            提示条目（{preset.entries.length}）· 点击条目展开编辑正文
          </span>
          <div className="flex items-center gap-2">
            {!hasChatHistory && (
              <Button onClick={insertChatHistorySlot} variant="secondary">
                + 插入对话历史槽位
              </Button>
            )}
            <Button onClick={addEntry} variant="secondary">
              + 新增条目
            </Button>
          </div>
        </div>
        {!hasChatHistory && (
          <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-accent)]/30 bg-[var(--mio-accent-soft)]/35 px-3 py-2 text-mio-sm text-[var(--mio-text-muted)]">
            当前预设未显式包含「对话历史（chatHistory）」槽位，发送时将兜底追加在末尾；建议插入槽位以精确控制历史注入位置。
          </div>
        )}

        <div className="divide-y-mio-hairline divide-[var(--mio-hairline)] overflow-hidden rounded-mio-md border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]">
          {preset.entries.map((entry, idx) => {
            const rowKey = entry.identifier || `idx-${idx}`;
            const isChatHistory = entry.identifier === "chatHistory";
            const isStructuralMarker = Boolean(entry.marker || isChatHistory);
            const isOpen = !isStructuralMarker && expandedKey === rowKey;
            const role = entry.role || "system";
            const preview = (entry.content || "").replace(/\s+/g, " ").trim();

            return (
              <div key={`${rowKey}-${idx}`} className={entry.enabled ? "" : "opacity-60"}>
                <div className="flex items-center gap-2 px-3 py-2">
                  {isStructuralMarker ? (
                    <div className="flex min-w-0 flex-1 items-center gap-2 py-0.5 pl-1">
                      <span
                        className={`shrink-0 rounded-mio-xs px-1.5 py-0.5 font-mono text-mio-2xs ${
                          isChatHistory
                            ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                            : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
                        }`}
                      >
                        {isChatHistory ? "槽位 · 对话历史" : "槽位"}
                      </span>
                      <span className="truncate text-mio-sm text-[var(--mio-text-muted)]">
                        {isChatHistory
                          ? "对话历史消息将在此位置注入"
                          : entry.name || entry.identifier}
                      </span>
                    </div>
                  ) : (
                    <Button
                      variant="ghost"
                      size="xs"
                      pressFeedback="pressable"
                      aria-expanded={isOpen}
                      onClick={() => setExpandedKey(isOpen ? null : rowKey)}
                      className="flex h-auto min-w-0 flex-1 justify-start gap-2 overflow-hidden rounded-mio-xs border-0 px-1.5 py-1 text-left font-normal"
                    >
                      <AppIcons.ChevronRight
                        className={`h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)] transition-transform duration-mio-fast ${
                          isOpen ? "rotate-90" : ""
                        }`}
                      />
                      <span className="min-w-0 truncate text-mio-base font-medium text-[var(--mio-text)] max-w-[180px]">
                        {entry.name || entry.identifier}
                      </span>
                      <span
                        className={`shrink-0 rounded-mio-xs px-1.5 py-0.5 font-mono text-mio-2xs ${
                          ROLE_BADGE_CLS[role] ?? ROLE_BADGE_CLS.assistant
                        }`}
                      >
                        {role}
                      </span>
                      {!isOpen && preview && (
                        <span className="min-w-0 flex-1 truncate font-mono text-mio-xs text-[var(--mio-text-muted)]/75">
                          {preview}
                        </span>
                      )}
                    </Button>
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
                    {!isStructuralMarker && (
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
                  <div className="flex flex-col gap-3 border-t-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-surface-container)]/25 px-4 py-3.5">
                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-[minmax(0,1fr)_140px]">
                      <FieldLabel label="条目名称">
                        <TextInput
                          value={entry.name}
                          onChange={(e) => {
                            const entries = preset.entries.map((it, i) =>
                              i === idx ? { ...it, name: e.target.value } : it,
                            );
                            onChange({ ...preset, entries });
                          }}
                          placeholder={entry.identifier}
                        />
                      </FieldLabel>
                      <FieldLabel label="消息角色">
                        <Select
                          value={role}
                          onChange={(e) => {
                            const entries = preset.entries.map((it, i) =>
                              i === idx ? { ...it, role: e.target.value } : it,
                            );
                            onChange({ ...preset, entries });
                          }}
                        >
                          <option value="system">system</option>
                          <option value="user">user</option>
                          <option value="assistant">assistant</option>
                        </Select>
                      </FieldLabel>
                    </div>
                    <FieldLabel label="提示词正文">
                      <TextArea
                        rows={5}
                        value={entry.content}
                        onChange={(e) => {
                          const entries = preset.entries.map((it, i) =>
                            i === idx ? { ...it, content: e.target.value } : it,
                          );
                          onChange({ ...preset, entries });
                        }}
                        mono className="text-mio-sm leading-relaxed"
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
