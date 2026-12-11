import { useEffect, useRef, useState } from "react";
import type { RegexScript, TavernPreset } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

interface PromptsSectionProps {
  mode: "presets" | "regex";
  createSignal: number;
}

/**
 * 提示注入子页簇：由左侧树形二级展开拆为「提示预设」与「显示正则」，统一列表 + 右上角 `+` 弹窗新建。
 */
export function PromptsSection({ mode, createSignal }: PromptsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [editingPreset, setEditingPreset] = useState<TavernPreset | null>(null);
  const [regexes, setRegexes] = useState<RegexScript[]>([]);
  const [regexCreateOpen, setRegexCreateOpen] = useState(false);
  const [newRegexName, setNewRegexName] = useState("");
  const [newFind, setNewFind] = useState("");
  const [newReplace, setNewReplace] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [p, r] = await Promise.all([client.listPresets(), client.listRegexScripts()]);
    setPresets(p);
    setRegexes(r);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (mode === "presets") {
        setEditingPreset({
          id: `preset-${Date.now()}`,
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
              mounted: true,
            },
          ],
        });
      } else {
        setNewRegexName("");
        setNewFind("");
        setNewReplace("");
        setRegexCreateOpen(true);
      }
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, mode]);

  if (!client) return <DisconnectedCard />;

  async function handleSavePreset() {
    if (!client || !editingPreset) return;
    try {
      await client.upsertPreset(editingPreset);
      setEditingPreset(null);
      await reload();
      setNotice("预设已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleAddRegex() {
    if (!client || !newRegexName.trim() || !newFind.trim()) return;
    try {
      await client.upsertRegexScript({
        id: `rx-${Date.now()}`,
        name: newRegexName.trim(),
        scope: "GLOBAL",
        findRegex: newFind,
        replaceString: newReplace,
        trimStrings: [],
        placement: ["AI_OUTPUT"],
        disabled: false,
        sortOrder: regexes.length,
      });
      setRegexCreateOpen(false);
      await reload();
      setNotice("正则脚本已添加");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  if (mode === "presets") {
    return (
      <div className="flex flex-col gap-4">
        <StatusBanner error={error} notice={notice} />
        <EntityCard className="flex flex-col gap-2.5">
          <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
            提示预设（{presets.length}）
          </div>
          {presets.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="flex flex-col gap-2">
              {presets.map((p) => (
                <div
                  key={p.id}
                  onClick={() =>
                    setEditingPreset({ ...p, entries: p.entries.map((e) => ({ ...e })) })
                  }
                  className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
                >
                  <div className="min-w-0">
                    <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                      {p.name}
                    </div>
                    <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                      {p.entries.length} 条目
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-1" onClick={(e) => e.stopPropagation()}>
                    <IconButton
                      label="删除预设"
                      size="sm"
                      danger
                      onClick={() => void client.deletePreset(p.id).then(() => reload())}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                </div>
              ))}
            </div>
          )}
        </EntityCard>

        <ModalDialog
          open={editingPreset !== null}
          onClose={() => setEditingPreset(null)}
          maxWidthClass="max-w-[620px]"
        >
          {editingPreset && (
            <>
              <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
                <span className="text-[15px] font-semibold text-[var(--mio-text)]">编辑提示预设</span>
                <IconButton label="关闭" size="sm" onClick={() => setEditingPreset(null)}>
                  <AppIcons.Close className="h-4 w-4" />
                </IconButton>
              </div>
              <div className="flex max-h-[70vh] flex-col gap-3.5 overflow-y-auto p-5">
                <FieldLabel label="预设名称">
                  <input
                    value={editingPreset.name}
                    onChange={(e) => setEditingPreset({ ...editingPreset, name: e.target.value })}
                    className={FIELD_CLS}
                  />
                </FieldLabel>

                <div className="flex items-center justify-between">
                  <span className="text-[12.5px] text-[var(--mio-text)]">合并连续 System 消息</span>
                  <TactileSwitch
                    checked={editingPreset.squashSystemMessages}
                    onChange={(v) => setEditingPreset({ ...editingPreset, squashSystemMessages: v })}
                    label="合并 System 消息"
                  />
                </div>

                <div className="flex flex-col gap-2">
                  {editingPreset.entries.map((entry, idx) => (
                    <div
                      key={entry.identifier}
                      className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/40 p-3"
                    >
                      <div className="mb-2 flex items-center justify-between gap-2">
                        <span className="text-[12.5px] font-medium text-[var(--mio-text)]">
                          {entry.name || entry.identifier}
                        </span>
                        <TactileSwitch
                          checked={entry.enabled}
                          onChange={(v) => {
                            const entries = editingPreset.entries.map((it, i) =>
                              i === idx ? { ...it, enabled: v } : it,
                            );
                            setEditingPreset({ ...editingPreset, entries });
                          }}
                          label={entry.name || entry.identifier}
                        />
                      </div>
                      {!entry.marker && (
                        <textarea
                          rows={3}
                          value={entry.content}
                          onChange={(e) => {
                            const entries = editingPreset.entries.map((it, i) =>
                              i === idx ? { ...it, content: e.target.value } : it,
                            );
                            setEditingPreset({ ...editingPreset, entries });
                          }}
                          className={`${FIELD_CLS} resize-y font-mono text-[12px]`}
                        />
                      )}
                    </div>
                  ))}
                </div>

                <div className="flex justify-end gap-2 pt-1">
                  <button type="button" onClick={() => setEditingPreset(null)} className={GHOST_BTN_CLS}>
                    取消
                  </button>
                  <button type="button" onClick={() => void handleSavePreset()} className={PRIMARY_BTN_CLS}>
                    保存预设
                  </button>
                </div>
              </div>
            </>
          )}
        </ModalDialog>
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />
      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          显示正则（{regexes.length}）
        </div>
        {regexes.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {regexes.map((r) => (
              <div
                key={r.id}
                className="flex items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
              >
                <div className="min-w-0">
                  <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                    {r.name}
                  </div>
                  <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {r.findRegex} → {r.replaceString || "(空)"}
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-2">
                  <TactileSwitch
                    checked={!r.disabled}
                    onChange={(enabled) =>
                      void client
                        .upsertRegexScript({ ...r, disabled: !enabled })
                        .then(() => reload())
                    }
                    label={r.name}
                  />
                  <IconButton
                    label="删除正则"
                    size="sm"
                    danger
                    onClick={() => void client.deleteRegexScript(r.id).then(() => reload())}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </div>
              </div>
            ))}
          </div>
        )}
      </EntityCard>

      <ModalDialog
        open={regexCreateOpen}
        onClose={() => setRegexCreateOpen(false)}
        maxWidthClass="max-w-[440px]"
      >
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建显示正则</span>
          <IconButton label="关闭" size="sm" onClick={() => setRegexCreateOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex flex-col gap-3.5 p-5">
          <FieldLabel label="名称">
            <input autoFocus value={newRegexName} onChange={(e) => setNewRegexName(e.target.value)} className={FIELD_CLS} />
          </FieldLabel>
          <FieldLabel label="查找正则">
            <input
              value={newFind}
              onChange={(e) => setNewFind(e.target.value)}
              placeholder="/pattern/g"
              className={`${FIELD_CLS} font-mono`}
            />
          </FieldLabel>
          <FieldLabel label="替换为">
            <input
              value={newReplace}
              onChange={(e) => setNewReplace(e.target.value)}
              className={`${FIELD_CLS} font-mono`}
            />
          </FieldLabel>
          <div className="flex justify-end gap-2 pt-1">
            <button type="button" onClick={() => setRegexCreateOpen(false)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={!newRegexName.trim() || !newFind.trim()}
              onClick={() => void handleAddRegex()}
              className={PRIMARY_BTN_CLS}
            >
              添加脚本
            </button>
          </div>
        </div>
      </ModalDialog>
    </div>
  );
}
