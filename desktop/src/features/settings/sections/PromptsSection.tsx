import { useEffect, useState } from "react";
import type { RegexScript, TavernPreset } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

type PromptTab = "presets" | "regex";
const TAB_OPTIONS: readonly SegmentedOption<PromptTab>[] = [
  { value: "presets", label: "提示预设" },
  { value: "regex", label: "显示正则" },
];

/**
 * 设置分区：提示注入（预设管理 + 显示正则脚本，直连 `/api/v1/presets` & `/api/v1/regex`）。
 */
export function PromptsSection() {
  const client = useNodeStore((s) => s.client);
  const [tab, setTab] = useState<PromptTab>("presets");
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [draftPreset, setDraftPreset] = useState<TavernPreset | null>(null);
  const [regexes, setRegexes] = useState<RegexScript[]>([]);
  const [newRegexName, setNewRegexName] = useState("");
  const [newFind, setNewFind] = useState("");
  const [newReplace, setNewReplace] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload(keepPresetId?: string | null) {
    if (!client) return;
    const [p, r] = await Promise.all([client.listPresets(), client.listRegexScripts()]);
    setPresets(p);
    setRegexes(r);
    const target = p.find((x) => x.id === (keepPresetId ?? draftPreset?.id)) ?? p[0] ?? null;
    setDraftPreset(target ? { ...target, entries: target.entries.map((e) => ({ ...e })) } : null);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;

  function handleNewPreset() {
    setDraftPreset({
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
  }

  async function handleSavePreset() {
    if (!client || !draftPreset) return;
    try {
      await client.upsertPreset(draftPreset);
      await reload(draftPreset.id);
      setNotice("预设已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleAddRegex() {
    if (!client || !newRegexName.trim() || !newFind.trim()) return;
    try {
      const script: RegexScript = {
        id: `rx-${Date.now()}`,
        name: newRegexName.trim(),
        scope: "GLOBAL",
        findRegex: newFind,
        replaceString: newReplace,
        trimStrings: [],
        placement: ["AI_OUTPUT"],
        disabled: false,
        sortOrder: regexes.length,
      };
      await client.upsertRegexScript(script);
      setNewRegexName("");
      setNewFind("");
      setNewReplace("");
      await reload();
      setNotice("正则脚本已添加");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center justify-between">
        <SegmentedPill value={tab} options={TAB_OPTIONS} onChange={setTab} size="md" />
        {tab === "presets" && (
          <button
            type="button"
            onClick={handleNewPreset}
            className="mio-tactile inline-flex h-8 cursor-pointer items-center gap-1 rounded-[10px] bg-[var(--mio-accent-soft)] px-3 text-[12px] font-medium text-[var(--mio-accent-soft-fg)]"
          >
            <AppIcons.NewChat className="h-3.5 w-3.5" />
            <span>新建预设</span>
          </button>
        )}
      </div>

      <StatusBanner error={error} notice={notice} />

      {tab === "presets" ? (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-[200px_1fr]">
          <EntityCard padding="sm" className="flex flex-col gap-1">
            {presets.length === 0 ? (
              <EmptyState className="py-6" />
            ) : (
              presets.map((p) => (
                <button
                  key={p.id}
                  type="button"
                  onClick={() =>
                    setDraftPreset({ ...p, entries: p.entries.map((e) => ({ ...e })) })
                  }
                  className={`cursor-pointer truncate rounded-[10px] px-2.5 py-2 text-left text-[12.5px] ${
                    draftPreset?.id === p.id
                      ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                  }`}
                >
                  {p.name}
                </button>
              ))
            )}
          </EntityCard>

          {draftPreset ? (
            <EntityCard className="flex flex-col gap-3">
              <div className="flex items-center justify-between gap-2">
                <input
                  value={draftPreset.name}
                  onChange={(e) => setDraftPreset({ ...draftPreset, name: e.target.value })}
                  className={FIELD_CLS}
                />
                {presets.some((x) => x.id === draftPreset.id) && (
                  <IconButton
                    label="删除预设"
                    size="sm"
                    danger
                    onClick={() =>
                      void client.deletePreset(draftPreset.id).then(() => reload(null))
                    }
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                )}
              </div>

              <div className="flex items-center justify-between">
                <span className="text-[12.5px] text-[var(--mio-text)]">合并连续 System 消息</span>
                <TactileSwitch
                  checked={draftPreset.squashSystemMessages}
                  onChange={(v) => setDraftPreset({ ...draftPreset, squashSystemMessages: v })}
                  label="合并 System 消息"
                />
              </div>

              <div className="flex flex-col gap-2">
                {draftPreset.entries.map((entry, idx) => (
                  <div
                    key={entry.identifier}
                    className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/45 p-3"
                  >
                    <div className="mb-2 flex items-center justify-between gap-2">
                      <span className="text-[12.5px] font-medium text-[var(--mio-text)]">
                        {entry.name || entry.identifier}
                        {entry.marker && (
                          <span className="ml-1.5 text-[11px] text-[var(--mio-text-muted)]">
                            [占位槽]
                          </span>
                        )}
                      </span>
                      <TactileSwitch
                        checked={entry.enabled}
                        onChange={(v) => {
                          const entries = draftPreset.entries.map((it, i) =>
                            i === idx ? { ...it, enabled: v } : it,
                          );
                          setDraftPreset({ ...draftPreset, entries });
                        }}
                        label={entry.name || entry.identifier}
                      />
                    </div>
                    {!entry.marker && (
                      <textarea
                        rows={3}
                        value={entry.content}
                        onChange={(e) => {
                          const entries = draftPreset.entries.map((it, i) =>
                            i === idx ? { ...it, content: e.target.value } : it,
                          );
                          setDraftPreset({ ...draftPreset, entries });
                        }}
                        className={`${FIELD_CLS} resize-y font-mono text-[12px]`}
                      />
                    )}
                  </div>
                ))}
              </div>

              <div className="flex justify-end">
                <button type="button" onClick={() => void handleSavePreset()} className={PRIMARY_BTN_CLS}>
                  保存预设
                </button>
              </div>
            </EntityCard>
          ) : (
            <EntityCard className="flex items-center justify-center py-12">
              <EmptyState />
            </EntityCard>
          )}
        </div>
      ) : (
        <div className="flex flex-col gap-4">
          <EntityCard className="flex flex-col gap-3">
            <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">新建显示正则</div>
            <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
              <FieldLabel label="名称">
                <input
                  value={newRegexName}
                  onChange={(e) => setNewRegexName(e.target.value)}
                  className={FIELD_CLS}
                />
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
            </div>
            <div className="flex justify-end">
              <button
                type="button"
                disabled={!newRegexName.trim() || !newFind.trim()}
                onClick={() => void handleAddRegex()}
                className={PRIMARY_BTN_CLS}
              >
                添加脚本
              </button>
            </div>
          </EntityCard>

          <EntityCard className="flex flex-col gap-2">
            {regexes.length === 0 ? (
              <EmptyState className="py-6" />
            ) : (
              regexes.map((r) => (
                <div
                  key={r.id}
                  className="flex items-center justify-between gap-2 rounded-[10px] border border-[var(--mio-border)]/70 px-3 py-2"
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
              ))
            )}
          </EntityCard>
        </div>
      )}
    </div>
  );
}
