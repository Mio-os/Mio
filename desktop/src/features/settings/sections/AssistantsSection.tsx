import { useEffect, useRef, useState } from "react";
import type { Assistant } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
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

interface AssistantsSectionProps {
  createSignal: number;
}

/**
 * 设置分区：角色卡（清爽列表 + 右上角 `+` 弹窗新建 + 点击项弹窗编辑）。
 */
export function AssistantsSection({ createSignal }: AssistantsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [list, setList] = useState<Assistant[]>([]);
  const [draft, setDraft] = useState<Assistant | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const data = await client.listAssistants();
    setList(data);
    useChatStore.setState({ assistants: data });
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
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
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  async function handleSave() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await client.upsertAssistant(draft);
      setDraft(null);
      await reload();
      setNotice("角色卡已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleCopy(id: string) {
    if (!client) return;
    setBusy(true);
    try {
      await client.copyAssistant(id);
      await reload();
      setNotice("已复制角色卡");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          角色卡（{list.length}）
        </div>
        {list.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {list.map((a) => (
              <div
                key={a.id}
                onClick={() => setDraft({ ...a })}
                className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
              >
                <div className="flex min-w-0 items-center gap-3">
                  <EntityIcon name={a.name || "A"} image={a.avatar} size={34} shape="circle" />
                  <div className="min-w-0">
                    <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                      {a.name || a.id}
                    </div>
                    {a.description && (
                      <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">
                        {a.description}
                      </div>
                    )}
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-1" onClick={(e) => e.stopPropagation()}>
                  <IconButton label="复制角色卡" size="sm" onClick={() => void handleCopy(a.id)}>
                    <AppIcons.Copy className="h-3.5 w-3.5" />
                  </IconButton>
                  <IconButton
                    label="删除角色卡"
                    size="sm"
                    danger
                    onClick={() => void client.deleteAssistant(a.id).then(() => reload())}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </div>
              </div>
            ))}
          </div>
        )}
      </EntityCard>

      <ModalDialog open={draft !== null} onClose={() => setDraft(null)} maxWidthClass="max-w-[540px]">
        {draft && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {list.some((x) => x.id === draft.id) ? "编辑角色卡" : "新建角色卡"}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setDraft(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex max-h-[72vh] flex-col gap-3 overflow-y-auto p-5">
              <FieldLabel label="角色名称">
                <input
                  autoFocus
                  value={draft.name}
                  onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <FieldLabel label="简介与设定">
                <textarea
                  rows={3}
                  value={draft.description}
                  onChange={(e) => setDraft({ ...draft, description: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <FieldLabel label="性格特征">
                <textarea
                  rows={2}
                  value={draft.personality ?? ""}
                  onChange={(e) => setDraft({ ...draft, personality: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <FieldLabel label="场景背景">
                <textarea
                  rows={2}
                  value={draft.scenario ?? ""}
                  onChange={(e) => setDraft({ ...draft, scenario: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <FieldLabel label="开场白">
                <textarea
                  rows={2}
                  value={draft.firstMessage ?? ""}
                  onChange={(e) => setDraft({ ...draft, firstMessage: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setDraft(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button type="button" disabled={busy} onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
                  保存角色卡
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>
    </div>
  );
}
