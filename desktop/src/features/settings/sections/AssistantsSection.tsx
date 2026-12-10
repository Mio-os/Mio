import { useEffect, useState } from "react";
import type { Assistant } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

/**
 * 设置分区：角色卡（原助手，仅承载可选提示词人格与开场白，直连 `/api/v1/assistants`）。
 */
export function AssistantsSection() {
  const client = useNodeStore((s) => s.client);
  const [list, setList] = useState<Assistant[]>([]);
  const [draft, setDraft] = useState<Assistant | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload(keepId?: string | null) {
    if (!client) return;
    const data = await client.listAssistants();
    setList(data);
    useChatStore.setState({ assistants: data });
    const target = data.find((a) => a.id === (keepId ?? draft?.id)) ?? data[0] ?? null;
    setDraft(target ? { ...target } : null);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;

  function handleCreate() {
    setDraft({
      id: `a-${Date.now()}`,
      name: "新角色卡",
      avatar: "",
      description: "",
      personality: "",
      scenario: "",
      firstMessage: "",
      mesExamples: "",
    });
  }

  async function handleSave() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await client.upsertAssistant(draft);
      await reload(draft.id);
      setNotice("角色卡已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleCopy() {
    if (!client || !draft) return;
    setBusy(true);
    try {
      const copied = await client.copyAssistant(draft.id);
      await reload(copied.id);
      setNotice("已复制角色卡");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleDelete(id: string) {
    if (!client) return;
    setBusy(true);
    try {
      await client.deleteAssistant(id);
      await reload(null);
      setNotice("已删除角色卡");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[210px_1fr]">
        <EntityCard padding="sm" className="flex flex-col gap-2">
          <div className="flex items-center justify-between px-1">
            <span className="text-[12.5px] font-semibold text-[var(--mio-text)]">角色卡</span>
            <button
              type="button"
              onClick={handleCreate}
              className="mio-tactile inline-flex h-7 cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)] px-2.5 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]"
            >
              <AppIcons.NewChat className="h-3.5 w-3.5" />
              <span>新增</span>
            </button>
          </div>
          {list.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            <div className="flex flex-col gap-1">
              {list.map((a) => (
                <button
                  key={a.id}
                  type="button"
                  onClick={() => setDraft({ ...a })}
                  className={`cursor-pointer truncate rounded-[10px] px-2.5 py-2 text-left text-[12.5px] transition-colors ${
                    draft?.id === a.id
                      ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                  }`}
                >
                  {a.name || a.id}
                </button>
              ))}
            </div>
          )}
        </EntityCard>

        {draft ? (
          <EntityCard className="flex flex-col gap-3">
            <div className="flex items-center justify-between">
              <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">角色卡编辑</span>
              <div className="flex items-center gap-1.5">
                {list.some((x) => x.id === draft.id) && (
                  <>
                    <button type="button" disabled={busy} onClick={() => void handleCopy()} className={GHOST_BTN_CLS}>
                      复制
                    </button>
                    <IconButton
                      label="删除角色卡"
                      size="sm"
                      danger
                      onClick={() => void handleDelete(draft.id)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </>
                )}
              </div>
            </div>

            <FieldLabel label="角色名称">
              <input
                value={draft.name}
                onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                className={FIELD_CLS}
              />
            </FieldLabel>
            <FieldLabel label="简介与设定（Description）">
              <textarea
                rows={3}
                value={draft.description}
                onChange={(e) => setDraft({ ...draft, description: e.target.value })}
                className={`${FIELD_CLS} resize-y`}
              />
            </FieldLabel>
            <FieldLabel label="性格特征（Personality）">
              <textarea
                rows={2}
                value={draft.personality ?? ""}
                onChange={(e) => setDraft({ ...draft, personality: e.target.value })}
                className={`${FIELD_CLS} resize-y`}
              />
            </FieldLabel>
            <FieldLabel label="场景背景（Scenario）">
              <textarea
                rows={2}
                value={draft.scenario ?? ""}
                onChange={(e) => setDraft({ ...draft, scenario: e.target.value })}
                className={`${FIELD_CLS} resize-y`}
              />
            </FieldLabel>
            <FieldLabel label="开场白（First Message）">
              <textarea
                rows={2}
                value={draft.firstMessage ?? ""}
                onChange={(e) => setDraft({ ...draft, firstMessage: e.target.value })}
                className={`${FIELD_CLS} resize-y`}
              />
            </FieldLabel>

            <div className="flex justify-end pt-1">
              <button type="button" disabled={busy} onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
                保存角色卡
              </button>
            </div>
          </EntityCard>
        ) : (
          <EntityCard className="flex items-center justify-center py-12">
            <EmptyState />
          </EntityCard>
        )}
      </div>
    </div>
  );
}
